package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.agent.provider.LiteRtLmAdapter
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.localruntime.resolvedEngineMaxTokens
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.repository.ModelCatalogRepository
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

open class ModelCapacityResolver(
    private val store: CompactionStore,
    private val modelCatalogRepository: ModelCatalogRepository,
    private val deviceSocModel: String,
    private val remoteLookup: RemoteContextWindowLookup = RemoteContextWindowLookup { null },
    private val localAccelerator: suspend (PlatformV2) -> String = { it.accelerator.orEmpty() }
) {
    private val hostedCache = ConcurrentHashMap<String, ModelCapacityResolution.Known>()
    private val resolveMutexes = ConcurrentHashMap<String, Mutex>()

    open suspend fun resolve(platform: PlatformV2): ModelCapacityResolution {
        if (!isLocal(platform)) {
            hostedCache[cacheKey(platform)]?.let { return it }
        }
        return mutexFor(platform).withLock {
            if (!isLocal(platform)) {
                hostedCache[cacheKey(platform)]?.let { return@withLock it }
            }
            val resolution = resolveUncached(platform)
            if (!isLocal(platform) && resolution is ModelCapacityResolution.Known) {
                hostedCache[cacheKey(platform)] = resolution
            }
            resolution
        }
    }

    private suspend fun resolveUncached(platform: PlatformV2): ModelCapacityResolution {
        val stored = store.getCapacity(platform.uid, platform.apiUrl, platform.model)
        // A saved window is enough to send. Remote detection fills the dialog later and must
        // not sit on the tap that shows the user's message.
        val detected = detect(
            platform,
            stored?.detectedContextWindowTokens,
            allowRemote = (stored?.overrideContextWindowTokens ?: 0) <= 0
        )
        if (!isLocal(platform) && detected != null && stored?.detectedContextWindowTokens != detected) {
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
        val capacity = ModelCapacity(
            platformUid = platform.uid,
            endpoint = platform.apiUrl,
            model = platform.model,
            detectedContextWindowTokens = detected,
            overrideContextWindowTokens = capOverride(
                platform,
                stored?.overrideContextWindowTokens,
                detected
            )
        )
        val effective = capacity.effectiveContextWindowTokens
        return if (effective != null && effective > 0) {
            ModelCapacityResolution.Known(capacity)
        } else {
            ModelCapacityResolution.Unknown(platform.uid, platform.apiUrl, platform.model)
        }
    }

    suspend fun saveOverride(platform: PlatformV2, overrideTokens: Int?) {
        mutexFor(platform).withLock {
            hostedCache.remove(cacheKey(platform))
            saveOverrideLocked(platform, overrideTokens)
        }
    }

    private suspend fun saveOverrideLocked(platform: PlatformV2, overrideTokens: Int?) {
        val stored = store.getCapacity(platform.uid, platform.apiUrl, platform.model)
        val detected = detect(platform, stored?.detectedContextWindowTokens, allowRemote = true)
        store.saveCapacity(
            ModelCapacity(
                platformUid = platform.uid,
                endpoint = platform.apiUrl,
                model = platform.model,
                detectedContextWindowTokens = detected,
                overrideContextWindowTokens = capOverride(platform, overrideTokens, detected)
            )
        )
    }

    private suspend fun detect(
        platform: PlatformV2,
        storedDetected: Int?,
        allowRemote: Boolean
    ): Int? {
        if (isLocal(platform)) return detectLocal(platform)
        storedDetected?.takeIf { it > 0 }?.let { return it }
        if (!allowRemote) return null
        return withTimeoutOrNull(REMOTE_CONTEXT_LOOKUP_TIMEOUT_MS) {
            withContext(Dispatchers.IO) { remoteLookup.lookup(platform) }
        }?.takeIf { it > 0 }
    }

    private fun mutexFor(platform: PlatformV2): Mutex = resolveMutexes.getOrPut(cacheKey(platform)) { Mutex() }

    private fun cacheKey(platform: PlatformV2): String = listOf(
        platform.uid,
        platform.compatibleType.name,
        platform.apiUrl.trimEnd('/'),
        platform.model
    ).joinToString("|")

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
        // A models-list lookup that never returns used to freeze the chat on the main thread.
        private const val REMOTE_CONTEXT_LOOKUP_TIMEOUT_MS = 5_000L

        // previous_response_id continues a response the server stored. Only the official OpenAI API is
        // known to store one, which is the same condition resumable replies depend on.
        fun supportsPreviousResponseChaining(platform: PlatformV2): Boolean = supportsResumableReplies(platform)

        fun supportsResumableReplies(platform: PlatformV2): Boolean = platform.compatibleType == ClientType.OPENAI &&
            platform.apiUrl.trimEnd('/') == ModelConstants.OPENAI_API_URL.trimEnd('/')
    }
}
