package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.model.ClientType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCapacityCacheTest {
    private var now = 0L
    private val cache = ModelCapacityCache { now }

    @Test
    fun `a lookup that started before an invalidation cannot write its answer back`() {
        val platform = platform()
        val generation = cache.generation()

        cache.invalidatePlatform(platform.uid)
        cache.put(platform, known(platform, 131072), generation)
        cache.putUnknown(platform, generation)

        assertNull(cache.get(platform))
    }

    @Test
    fun `endpoint and model never collide through a separator character`() {
        val first = platform(apiUrl = "https://a.example|b", model = "c")
        val second = platform(apiUrl = "https://a.example", model = "b|c")

        cache.put(first, known(first, 4096))

        assertNull(cache.get(second))
        assertEquals(4096, (cache.get(first) as ModelCapacityResolution.Known).capacity.effectiveContextWindowTokens)
    }

    @Test
    fun `an unreported window is remembered only for a short time`() {
        val platform = platform()

        cache.putUnknown(platform, cache.generation())
        assertTrue(cache.get(platform) is ModelCapacityResolution.Unknown)

        now += ModelCapacityCache.UNKNOWN_TTL_MS
        assertNull(cache.get(platform))
    }

    @Test
    fun `invalidating one profile keeps the others`() {
        val kept = platform(uid = "kept")
        val dropped = platform(uid = "dropped")
        cache.put(kept, known(kept, 8192))
        cache.put(dropped, known(dropped, 8192))

        cache.invalidatePlatform(dropped.uid)

        assertNull(cache.get(dropped))
        assertTrue(cache.get(kept) is ModelCapacityResolution.Known)
    }

    private fun known(platform: PlatformV2, tokens: Int) = ModelCapacityResolution.Known(
        ModelCapacity(
            platformUid = platform.uid,
            endpoint = platform.apiUrl,
            model = platform.model,
            detectedContextWindowTokens = tokens
        )
    )

    private fun platform(
        uid: String = "groq",
        apiUrl: String = "https://api.groq.com/openai/v1/",
        model: String = "llama-3.1-8b-instant"
    ) = PlatformV2(
        uid = uid,
        name = "Groq",
        compatibleType = ClientType.GROQ,
        apiUrl = apiUrl,
        model = model
    )
}
