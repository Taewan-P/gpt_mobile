package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.agent.provider.LiteRtLmAdapter
import dev.chungjungsoo.gptmobile.data.catalog.CatalogEntry
import dev.chungjungsoo.gptmobile.data.catalog.SocVariant
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.localruntime.LocalAccelerators
import dev.chungjungsoo.gptmobile.data.model.ClientType
import dev.chungjungsoo.gptmobile.data.repository.FakeModelCatalogRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCapacityResolverTest {
    @Test
    fun auto_npuTarget_clampsCapacityBeforeCompaction() = runBlocking {
        val resolver = ModelCapacityResolver(
            InMemoryCompactionStore(),
            FakeModelCatalogRepository(listOf(npuEntry())),
            "SM8750",
            localAccelerator = { LocalAccelerators.NPU }
        )
        val result = resolver.resolve(localPlatform(maxTokens = 4096, accelerator = "auto"))
            as ModelCapacityResolution.Known
        assertEquals(1280, result.capacity.detectedContextWindowTokens)
    }

    @Test
    fun `cpu local capacity uses configured engine maxTokens not npu catalog context`() = runBlocking {
        val resolution = resolver().resolve(
            localPlatform(maxTokens = 4096, accelerator = LocalAccelerators.CPU)
        ) as ModelCapacityResolution.Known

        assertEquals(4096, resolution.capacity.detectedContextWindowTokens)
        assertEquals(4096, resolution.capacity.effectiveContextWindowTokens)
        assertNull(resolution.capacity.overrideContextWindowTokens)
    }

    @Test
    fun `npu local capacity clamps configured maxTokens to soc variant context`() = runBlocking {
        val resolution = resolver().resolve(
            localPlatform(maxTokens = 4096, accelerator = LocalAccelerators.NPU)
        ) as ModelCapacityResolution.Known

        assertEquals(1280, resolution.capacity.detectedContextWindowTokens)
    }

    @Test
    fun `gpu local capacity does not use npu soc context`() = runBlocking {
        val resolution = resolver().resolve(
            localPlatform(maxTokens = 4096, accelerator = LocalAccelerators.GPU)
        ) as ModelCapacityResolution.Known

        assertEquals(4096, resolution.capacity.detectedContextWindowTokens)
    }

    @Test
    fun `local default engine maxTokens is used when profile omits maxTokens`() = runBlocking {
        val resolution = resolver().resolve(
            localPlatform(maxTokens = null, accelerator = LocalAccelerators.GPU)
        ) as ModelCapacityResolution.Known

        assertEquals(LiteRtLmAdapter.DEFAULT_MAX_TOKENS, resolution.capacity.detectedContextWindowTokens)
    }

    @Test
    fun `local accelerator and maxTokens changes do not reuse stale stored detected capacity`() = runBlocking {
        val store = InMemoryCompactionStore()
        val resolver = resolver(store)
        val npu = localPlatform(maxTokens = 4096, accelerator = LocalAccelerators.NPU)
        resolver.resolve(npu)
        store.saveCapacity(
            ModelCapacity(
                platformUid = npu.uid,
                endpoint = npu.apiUrl,
                model = npu.model,
                detectedContextWindowTokens = 1280,
                overrideContextWindowTokens = null
            )
        )

        val cpu = resolver.resolve(
            localPlatform(maxTokens = 4096, accelerator = LocalAccelerators.CPU)
        ) as ModelCapacityResolution.Known
        assertEquals(4096, cpu.capacity.detectedContextWindowTokens)

        val lowered = resolver.resolve(
            localPlatform(maxTokens = 512, accelerator = LocalAccelerators.NPU)
        ) as ModelCapacityResolution.Known
        assertEquals(512, lowered.capacity.detectedContextWindowTokens)
    }

    @Test
    fun `local override is capped by the active engine maximum`() = runBlocking {
        val store = InMemoryCompactionStore()
        val resolver = resolver(store)
        val platform = localPlatform(maxTokens = 4096, accelerator = LocalAccelerators.NPU)

        resolver.saveOverride(platform, 99999)
        val stored = store.getCapacity(platform.uid, platform.apiUrl, platform.model)
        assertEquals(1280, stored?.overrideContextWindowTokens)
        assertEquals(1280, stored?.detectedContextWindowTokens)

        val resolution = resolver.resolve(platform) as ModelCapacityResolution.Known
        assertEquals(1280, resolution.capacity.overrideContextWindowTokens)
        assertEquals(1280, resolution.capacity.detectedContextWindowTokens)
    }

    @Test
    fun `hosted override-only remains detected null`() = runBlocking {
        val store = InMemoryCompactionStore()
        val resolver = resolver(store)
        val platform = openaiPlatform()

        resolver.saveOverride(platform, 32000)
        val stored = store.getCapacity(platform.uid, platform.apiUrl, platform.model)
        assertEquals(32000, stored?.overrideContextWindowTokens)
        assertNull(stored?.detectedContextWindowTokens)

        val resolution = resolver.resolve(platform) as ModelCapacityResolution.Known
        assertEquals(32000, resolution.capacity.overrideContextWindowTokens)
        assertNull(resolution.capacity.detectedContextWindowTokens)
        assertEquals(32000, resolution.capacity.effectiveContextWindowTokens)
    }

    @Test
    fun `stored override does not wait on a remote context lookup`() = runBlocking {
        val store = InMemoryCompactionStore()
        var lookups = 0
        val resolver = ModelCapacityResolver(
            store,
            FakeModelCatalogRepository(),
            "SM8750",
            RemoteContextWindowLookup {
                lookups += 1
                delay(5_000)
                131072
            }
        )
        val platform = groqPlatform()
        store.saveCapacity(
            ModelCapacity(
                platformUid = platform.uid,
                endpoint = platform.apiUrl,
                model = platform.model,
                detectedContextWindowTokens = null,
                overrideContextWindowTokens = 32000
            )
        )

        val resolution = withTimeout(500) {
            resolver.resolve(platform) as ModelCapacityResolution.Known
        }

        assertEquals(32000, resolution.capacity.effectiveContextWindowTokens)
        assertNull(resolution.capacity.detectedContextWindowTokens)
        assertEquals(0, lookups)
    }

    @Test
    fun `hung provider lookup gives up at the limit`() = runTest {
        var lookups = 0
        val resolver = ModelCapacityResolver(
            InMemoryCompactionStore(),
            FakeModelCatalogRepository(),
            "SM8750",
            RemoteContextWindowLookup {
                lookups += 1
                awaitCancellation()
            },
            hostedCache = ModelCapacityCache { testScheduler.currentTime },
            lookupScope = backgroundScope
        )

        val resolution = resolver.resolve(groqPlatform())

        assertTrue(resolution is ModelCapacityResolution.Unknown)
        assertEquals(ModelCapacityResolver.REMOTE_LOOKUP_LIMIT_MS, testScheduler.currentTime)
        assertEquals(1, lookups)
    }

    @Test
    fun `slow provider lets the draft through and the reply reuses that lookup`() = runTest {
        var lookups = 0
        val resolver = ModelCapacityResolver(
            InMemoryCompactionStore(),
            FakeModelCatalogRepository(),
            "SM8750",
            RemoteContextWindowLookup {
                lookups += 1
                delay(8_000)
                131072
            },
            hostedCache = ModelCapacityCache { testScheduler.currentTime },
            lookupScope = backgroundScope
        )
        val platform = groqPlatform()

        assertNull(resolver.resolveForDraft(platform))
        assertEquals(ModelCapacityResolver.DRAFT_LOOKUP_WAIT_MS, testScheduler.currentTime)

        val resolution = resolver.resolve(platform) as ModelCapacityResolution.Known
        assertEquals(131072, resolution.capacity.effectiveContextWindowTokens)
        assertEquals(8_000L, testScheduler.currentTime)
        assertEquals(1, lookups)
    }

    @Test
    fun `a window the provider does not report is remembered briefly`() = runTest {
        var lookups = 0
        val resolver = ModelCapacityResolver(
            InMemoryCompactionStore(),
            FakeModelCatalogRepository(),
            "SM8750",
            RemoteContextWindowLookup {
                lookups += 1
                null
            },
            hostedCache = ModelCapacityCache { testScheduler.currentTime },
            lookupScope = backgroundScope
        )
        val platform = groqPlatform()

        assertTrue(resolver.resolveForDraft(platform) is ModelCapacityResolution.Unknown)
        // The context dialog that a failed send opens must not ask the provider again.
        assertNull(resolver.detectedWindow(platform))
        assertTrue(resolver.resolve(platform) is ModelCapacityResolution.Unknown)
        assertEquals(1, lookups)

        advanceTimeBy(ModelCapacityCache.UNKNOWN_TTL_MS + 1)
        assertTrue(resolver.resolve(platform) is ModelCapacityResolution.Unknown)
        assertEquals(2, lookups)
    }

    @Test
    fun `override saved while a lookup is running survives the lookup result`() = runTest {
        val store = InMemoryCompactionStore()
        val answer = CompletableDeferred<Int>()
        val resolver = ModelCapacityResolver(
            store,
            FakeModelCatalogRepository(),
            "SM8750",
            RemoteContextWindowLookup { answer.await() },
            hostedCache = ModelCapacityCache { testScheduler.currentTime },
            lookupScope = backgroundScope
        )
        val platform = groqPlatform()

        assertNull(resolver.resolveForDraft(platform))
        resolver.saveOverride(platform, 1000)
        answer.complete(131072)
        runCurrent()

        val stored = store.getCapacity(platform.uid, platform.apiUrl, platform.model)
        assertEquals(1000, stored?.overrideContextWindowTokens)
        assertEquals(131072, stored?.detectedContextWindowTokens)
        val resolution = resolver.resolve(platform) as ModelCapacityResolution.Known
        assertEquals(1000, resolution.capacity.effectiveContextWindowTokens)
    }

    @Test
    fun `a send after a profile edit starts a new lookup instead of joining the old one`() = runTest {
        var lookups = 0
        val staleAnswer = CompletableDeferred<Int?>()
        val cache = ModelCapacityCache { testScheduler.currentTime }
        val resolver = ModelCapacityResolver(
            InMemoryCompactionStore(),
            FakeModelCatalogRepository(),
            "SM8750",
            RemoteContextWindowLookup {
                lookups += 1
                if (lookups == 1) staleAnswer.await() else 131072
            },
            hostedCache = cache,
            lookupScope = backgroundScope
        )
        val platform = groqPlatform()

        assertNull(resolver.resolveForDraft(platform))
        // The user fixes the profile's token while the first lookup is still waiting.
        cache.invalidatePlatform(platform.uid)
        val fresh = resolver.resolveForDraft(platform) as ModelCapacityResolution.Known
        staleAnswer.complete(null)
        runCurrent()

        assertEquals(131072, fresh.capacity.effectiveContextWindowTokens)
        assertEquals(2, lookups)
        assertTrue(resolver.resolve(platform) is ModelCapacityResolution.Known)
    }

    @Test
    fun `a lookup from before a profile edit cannot overwrite the newer answer`() = runTest {
        var lookups = 0
        val staleAnswer = CompletableDeferred<Int?>()
        val cache = ModelCapacityCache { testScheduler.currentTime }
        val resolver = ModelCapacityResolver(
            InMemoryCompactionStore(),
            FakeModelCatalogRepository(),
            "SM8750",
            RemoteContextWindowLookup {
                lookups += 1
                if (lookups == 1) staleAnswer.await() else 131072
            },
            hostedCache = cache,
            lookupScope = backgroundScope
        )
        val platform = groqPlatform()

        assertNull(resolver.resolveForDraft(platform))
        cache.invalidatePlatform(platform.uid)
        assertTrue(resolver.resolveForDraft(platform) is ModelCapacityResolution.Known)
        // The lookup that started before the edit answers last, with a different window.
        staleAnswer.complete(8192)
        runCurrent()

        assertEquals(131072, resolver.detectedWindow(platform))
    }

    @Test
    fun `context dialog shows the detected window next to a saved override`() = runTest {
        val store = InMemoryCompactionStore()
        val resolver = ModelCapacityResolver(
            store,
            FakeModelCatalogRepository(),
            "SM8750",
            RemoteContextWindowLookup { 131072 },
            hostedCache = ModelCapacityCache { testScheduler.currentTime },
            lookupScope = backgroundScope
        )
        val platform = groqPlatform()
        store.saveCapacity(
            ModelCapacity(
                platformUid = platform.uid,
                endpoint = platform.apiUrl,
                model = platform.model,
                detectedContextWindowTokens = null,
                overrideContextWindowTokens = 32000
            )
        )

        assertEquals(32000, (resolver.resolve(platform) as ModelCapacityResolution.Known).capacity.effectiveContextWindowTokens)
        assertEquals(131072, resolver.detectedWindow(platform))
    }

    @Test
    fun `save override replaces a cached window`() = runBlocking {
        val store = InMemoryCompactionStore()
        val cache = ModelCapacityCache()
        val resolver = ModelCapacityResolver(
            store,
            FakeModelCatalogRepository(),
            "SM8750",
            RemoteContextWindowLookup { 131072 },
            hostedCache = cache
        )
        val platform = groqPlatform()
        store.saveCapacity(
            ModelCapacity(
                platformUid = platform.uid,
                endpoint = platform.apiUrl,
                model = platform.model,
                detectedContextWindowTokens = null,
                overrideContextWindowTokens = 32000
            )
        )
        val cached = resolver.resolve(platform) as ModelCapacityResolution.Known
        assertEquals(32000, cached.capacity.effectiveContextWindowTokens)

        resolver.saveOverride(platform, 1000)
        val updated = resolver.resolve(platform) as ModelCapacityResolution.Known

        assertEquals(1000, updated.capacity.overrideContextWindowTokens)
        assertEquals(1000, updated.capacity.effectiveContextWindowTokens)
    }

    @Test
    fun `platform invalidation drops a cached window`() = runBlocking {
        val store = InMemoryCompactionStore()
        val cache = ModelCapacityCache()
        var lookups = 0
        val resolver = ModelCapacityResolver(
            store,
            FakeModelCatalogRepository(),
            "SM8750",
            RemoteContextWindowLookup {
                lookups += 1
                131072
            },
            hostedCache = cache
        )
        val platform = groqPlatform()
        resolver.resolve(platform)
        assertEquals(1, lookups)
        resolver.resolve(platform)
        assertEquals(1, lookups)

        cache.invalidatePlatform(platform.uid)
        store.saveCapacity(
            ModelCapacity(
                platformUid = platform.uid,
                endpoint = platform.apiUrl,
                model = platform.model,
                detectedContextWindowTokens = 131072,
                overrideContextWindowTokens = 4000
            )
        )
        val refreshed = resolver.resolve(platform) as ModelCapacityResolution.Known

        assertEquals(4000, refreshed.capacity.overrideContextWindowTokens)
        assertEquals(1, lookups)
    }

    @Test
    fun `unknown hosted model does not guess a limit`() = runBlocking {
        val resolution = resolver().resolve(openaiPlatform())
        assertTrue(resolution is ModelCapacityResolution.Unknown)
    }

    @Test
    fun `non-positive overrides are ignored`() = runBlocking {
        val store = InMemoryCompactionStore()
        val resolver = resolver(store)
        val platform = openaiPlatform()

        resolver.saveOverride(platform, 0)
        assertNull(store.getCapacity(platform.uid, platform.apiUrl, platform.model)?.overrideContextWindowTokens)
        resolver.saveOverride(platform, -8)
        assertNull(store.getCapacity(platform.uid, platform.apiUrl, platform.model)?.overrideContextWindowTokens)
        assertTrue(resolver.resolve(platform) is ModelCapacityResolution.Unknown)
    }

    @Test
    fun `previous response chaining is limited to the official openai endpoint`() {
        listOf("https://api.openai.com/v1/", "https://api.openai.com/v1").forEach { apiUrl ->
            assertTrue(apiUrl, ModelCapacityResolver.supportsPreviousResponseChaining(openaiPlatform().copy(apiUrl = apiUrl)))
        }
        listOf(
            "https://integrate.api.nvidia.com/v1/",
            "https://example.openai.azure.com/openai/v1/",
            "https://eu.api.openai.com/v1/",
            "https://gateway.example.com/openai/v1/",
            "http://localhost:8000/v1/"
        ).forEach { apiUrl ->
            assertFalse(apiUrl, ModelCapacityResolver.supportsPreviousResponseChaining(openaiPlatform().copy(apiUrl = apiUrl)))
        }
        assertFalse(
            ModelCapacityResolver.supportsPreviousResponseChaining(openaiPlatform().copy(compatibleType = ClientType.CUSTOM))
        )
    }

    @Test
    fun `reliable hosted metadata is cached and not treated as an output limit`() = runBlocking {
        val store = InMemoryCompactionStore()
        var lookups = 0
        val resolver = ModelCapacityResolver(
            store,
            FakeModelCatalogRepository(),
            "SM8750",
            RemoteContextWindowLookup {
                lookups += 1
                131072
            }
        )
        val platform = groqPlatform()

        val first = resolver.resolve(platform) as ModelCapacityResolution.Known
        val second = resolver.resolve(platform) as ModelCapacityResolution.Known

        assertEquals(131072, first.capacity.detectedContextWindowTokens)
        assertEquals(131072, second.capacity.detectedContextWindowTokens)
        assertEquals(1, lookups)
        assertEquals(131072, store.getCapacity(platform.uid, platform.apiUrl, platform.model)?.detectedContextWindowTokens)
    }

    private fun resolver(
        store: InMemoryCompactionStore = InMemoryCompactionStore()
    ): ModelCapacityResolver = ModelCapacityResolver(
        store,
        FakeModelCatalogRepository(listOf(npuEntry())),
        "SM8750"
    )

    private fun npuEntry() = CatalogEntry(
        id = "gemma3-1b-it",
        supportedAccelerators = listOf("gpu", "cpu", "npu"),
        socToModelFiles = mapOf(
            "SM8750" to SocVariant(modelFile = "npu-sm8750.litertlm", contextSize = 1280)
        )
    )

    private fun localPlatform(
        maxTokens: Int?,
        accelerator: String
    ) = PlatformV2(
        uid = "local",
        name = "Local",
        compatibleType = ClientType.LITERT_LM,
        apiUrl = "",
        model = "gemma3-1b-it",
        maxTokens = maxTokens,
        accelerator = accelerator
    )

    private fun openaiPlatform() = PlatformV2(
        uid = "openai",
        name = "OpenAI",
        compatibleType = ClientType.OPENAI,
        apiUrl = "https://api.openai.com/v1/",
        model = "gpt-5.4"
    )

    private fun groqPlatform() = PlatformV2(
        uid = "groq",
        name = "Groq",
        compatibleType = ClientType.GROQ,
        apiUrl = "https://api.groq.com/openai/v1/",
        model = "llama-3.1-8b-instant",
        token = "gsk-test"
    )
}
