package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.agent.provider.LiteRtLmAdapter
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.localruntime.resolvedEngineMaxTokens
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.repository.ModelCatalogRepository
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

open class ModelCapacityResolver(
    private val store: CompactionStore,
    private val modelCatalogRepository: ModelCatalogRepository,
    private val deviceSocModel: String,
    private val remoteLookup: RemoteContextWindowLookup = RemoteContextWindowLookup { null },
    private val localAccelerator: suspend (PlatformV2) -> String = { it.accelerator.orEmpty() },
    private val hostedCache: ModelCapacityCache = ModelCapacityCache(),
    // Provider lookups outlive the caller that started them, so a send that stops waiting
    // still leaves the answer in the cache for the reply that follows.
    private val lookupScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val storeLocks = Array(STORE_LOCK_STRIPES) { Mutex() }
    private val lookups = ConcurrentHashMap<ModelCapacityCache.Key, PendingLookup>()

    // A lookup belongs to the cache generation it started in. After a profile edit a send starts a
    // new lookup instead of joining one that may still carry the old token.
    private class PendingLookup(val generation: Long, val result: Deferred<Int?>)

    // The newest generation whose detected window was stored, per model. Guarded by the store lock.
    // A lookup from before a profile edit can finish after the one that replaced it.
    private val storedDetectionGeneration = ConcurrentHashMap<ModelCapacityCache.Key, Long>()

    /** Waits for a provider lookup to finish, up to [REMOTE_LOOKUP_LIMIT_MS]. */
    open suspend fun resolve(platform: PlatformV2): ModelCapacityResolution = resolveWithin(platform, waitMillis = null) ?: unknown(platform)

    /**
     * Like [resolve], but stops waiting for a provider lookup after [DRAFT_LOOKUP_WAIT_MS].
     * Null means the provider has not answered yet. The lookup keeps running, and [resolve]
     * joins it instead of asking again.
     */
    open suspend fun resolveForDraft(platform: PlatformV2): ModelCapacityResolution? = resolveWithin(platform, DRAFT_LOOKUP_WAIT_MS)

    /**
     * The provider-reported window for the context dialog, even when an override is saved.
     * Waits at most [DRAFT_LOOKUP_WAIT_MS] and does not repeat a lookup that just found nothing.
     */
    suspend fun detectedWindow(platform: PlatformV2): Int? {
        if (isLocal(platform)) return detectLocal(platform)
        store.getCapacity(platform.uid, platform.apiUrl, platform.model)
            ?.detectedContextWindowTokens
            ?.takeIf { it > 0 }
            ?.let { return it }
        if (hostedCache.get(platform) is ModelCapacityResolution.Unknown) return null
        return withTimeoutOrNull(DRAFT_LOOKUP_WAIT_MS) { remoteLookupFor(platform).await() }
    }

    suspend fun saveOverride(platform: PlatformV2, overrideTokens: Int?) {
        val lookedUp = if (isLocal(platform)) detectLocal(platform) else detectedWindow(platform)
        storeLock(platform).withLock {
            val stored = store.getCapacity(platform.uid, platform.apiUrl, platform.model)
            val detected = if (isLocal(platform)) {
                lookedUp
            } else {
                stored?.detectedContextWindowTokens?.takeIf { it > 0 } ?: lookedUp
            }
            store.saveCapacity(
                ModelCapacity(
                    platformUid = platform.uid,
                    endpoint = platform.apiUrl,
                    model = platform.model,
                    detectedContextWindowTokens = detected,
                    overrideContextWindowTokens = capOverride(platform, overrideTokens, detected)
                )
            )
            // After the write, so a resolve that read the old row cannot cache it again.
            hostedCache.invalidate(platform)
        }
    }

    private suspend fun resolveWithin(platform: PlatformV2, waitMillis: Long?): ModelCapacityResolution? {
        if (isLocal(platform)) return resolveLocal(platform)
        hostedCache.get(platform)?.let { return it }
        val generation = hostedCache.generation()
        // A saved window is enough to send; the provider is only asked when nothing is saved.
        storedResolution(platform)?.let { return it.also { hostedCache.put(platform, it, generation) } }
        val lookup = remoteLookupFor(platform)
        val detected = if (waitMillis == null) lookup.await() else withTimeoutOrNull(waitMillis) { lookup.await() }
        if (detected == null && !lookup.isCompleted) return null
        return hostedCache.get(platform) ?: storedResolution(platform) ?: detected?.let { known(platform, it, null) } ?: unknown(platform)
    }

    private suspend fun storedResolution(platform: PlatformV2): ModelCapacityResolution.Known? {
        val stored = store.getCapacity(platform.uid, platform.apiUrl, platform.model) ?: return null
        val override = stored.overrideContextWindowTokens?.takeIf { it > 0 }
        val detected = stored.detectedContextWindowTokens?.takeIf { it > 0 }
        return if (override != null || detected != null) known(platform, detected, override) else null
    }

    private fun remoteLookupFor(platform: PlatformV2): Deferred<Int?> {
        val key = ModelCapacityCache.Key.of(platform)
        val generation = hostedCache.generation()
        lookups[key]?.takeIf { it.generation == generation }?.let { return it.result }
        val lookup = lookupScope.async(start = CoroutineStart.LAZY) {
            val detected = try {
                withTimeoutOrNull(REMOTE_LOOKUP_LIMIT_MS) { remoteLookup.lookup(platform) }?.takeIf { it > 0 }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            recordLookup(platform, detected, generation)
            detected
        }
        val pending = PendingLookup(generation, lookup)
        val shared = checkNotNull(lookups.compute(key) { _, existing -> existing?.takeIf { it.generation == generation } ?: pending })
        if (shared !== pending) {
            lookup.cancel()
            return shared.result
        }
        lookup.invokeOnCompletion { lookups.remove(key, pending) }
        lookup.start()
        return lookup
    }

    private suspend fun recordLookup(platform: PlatformV2, detected: Int?, generation: Long) {
        if (detected == null) {
            hostedCache.putUnknown(platform, generation)
            return
        }
        storeLock(platform).withLock {
            val key = ModelCapacityCache.Key.of(platform)
            if ((storedDetectionGeneration[key] ?: Long.MIN_VALUE) > generation) return@withLock
            storedDetectionGeneration[key] = generation
            val stored = store.getCapacity(platform.uid, platform.apiUrl, platform.model)
            if (stored?.detectedContextWindowTokens != detected) {
                store.saveCapacity(
                    ModelCapacity(
                        platformUid = platform.uid,
                        endpoint = platform.apiUrl,
                        model = platform.model,
                        detectedContextWindowTokens = detected,
                        overrideContextWindowTokens = stored?.overrideContextWindowTokens
                    )
                )
            }
            hostedCache.put(platform, known(platform, detected, stored?.overrideContextWindowTokens?.takeIf { it > 0 }), generation)
        }
    }

    private suspend fun resolveLocal(platform: PlatformV2): ModelCapacityResolution {
        val stored = store.getCapacity(platform.uid, platform.apiUrl, platform.model)
        val detected = detectLocal(platform)
        val capacity = ModelCapacity(
            platformUid = platform.uid,
            endpoint = platform.apiUrl,
            model = platform.model,
            detectedContextWindowTokens = detected,
            overrideContextWindowTokens = capOverride(platform, stored?.overrideContextWindowTokens, detected)
        )
        val effective = capacity.effectiveContextWindowTokens
        return if (effective != null && effective > 0) ModelCapacityResolution.Known(capacity) else unknown(platform)
    }

    private fun known(platform: PlatformV2, detected: Int?, override: Int?) = ModelCapacityResolution.Known(
        ModelCapacity(
            platformUid = platform.uid,
            endpoint = platform.apiUrl,
            model = platform.model,
            detectedContextWindowTokens = detected,
            overrideContextWindowTokens = override
        )
    )

    private fun unknown(platform: PlatformV2) = ModelCapacityResolution.Unknown(platform.uid, platform.apiUrl, platform.model)

    private fun storeLock(platform: PlatformV2): Mutex = storeLocks[Math.floorMod(ModelCapacityCache.Key.of(platform).hashCode(), storeLocks.size)]

    private suspend fun detectLocal(platform: PlatformV2): Int? {
        val entry = modelCatalogRepository.getCachedVisibleEntries().firstOrNull { it.id == platform.model }
        val requested = platform.maxTokens?.takeIf { it > 0 } ?: LiteRtLmAdapter.DEFAULT_MAX_TOKENS
        return resolvedEngineMaxTokens(
            requestedMaxTokens = requested,
            accelerator = localAccelerator(platform),
            entry = entry,
            deviceSocModel = deviceSocModel
        ).takeIf { it > 0 }
    }

    private fun capOverride(platform: PlatformV2, overrideTokens: Int?, detected: Int?): Int? {
        val override = overrideTokens?.takeIf { it > 0 } ?: return null
        return if (isLocal(platform) && detected != null) minOf(override, detected) else override
    }

    private fun isLocal(platform: PlatformV2): Boolean = platform.compatibleType == ClientType.LITERT_LM

    companion object {
        // How long a draft check waits for the provider before letting the send go ahead.
        const val DRAFT_LOOKUP_WAIT_MS = 5_000L

        // A models-list request that never returns must not hold a reply forever.
        const val REMOTE_LOOKUP_LIMIT_MS = 30_000L

        private const val STORE_LOCK_STRIPES = 16

        // previous_response_id continues a response the server stored. Only the official OpenAI API is
        // known to store one, which is the same condition resumable replies depend on.
        fun supportsPreviousResponseChaining(platform: PlatformV2): Boolean = supportsResumableReplies(platform)

        fun supportsResumableReplies(platform: PlatformV2): Boolean = platform.compatibleType == ClientType.OPENAI &&
            platform.apiUrl.trimEnd('/') == ModelConstants.OPENAI_API_URL.trimEnd('/')
    }
}
