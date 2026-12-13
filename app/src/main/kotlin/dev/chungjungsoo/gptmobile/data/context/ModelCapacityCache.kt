package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.model.ClientType
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Process-wide cache of hosted context windows. [ChatRepository] is a singleton and builds one
 * [ModelCapacityResolver] around this same instance, so settings edits and the chat screen share it.
 * Local LiteRT windows are not stored here; they depend on the accelerator and max tokens.
 *
 * A provider that reports no window is remembered for a short time, so a failed send and the
 * context dialog it opens do not each ask the provider again.
 */
@Singleton
class ModelCapacityCache internal constructor(private val nowMillis: () -> Long) {
    @Inject constructor() : this(System::currentTimeMillis)

    internal data class Key(
        val profileUid: String,
        val compatibleType: ClientType,
        val endpoint: String,
        val model: String
    ) {
        companion object {
            fun of(platform: PlatformV2) = Key(platform.uid, platform.compatibleType, platform.apiUrl, platform.model)
        }
    }

    private val known = ConcurrentHashMap<Key, ModelCapacityResolution.Known>()
    private val unknownUntil = ConcurrentHashMap<Key, Long>()

    // Bumped by every invalidation. A lookup that started before an invalidation must not
    // write its now-stale answer back.
    @Volatile
    private var generation = 0L

    fun generation(): Long = generation

    fun get(platform: PlatformV2): ModelCapacityResolution? {
        val key = Key.of(platform)
        known[key]?.let { return it }
        val until = unknownUntil[key] ?: return null
        if (nowMillis() < until) return ModelCapacityResolution.Unknown(platform.uid, platform.apiUrl, platform.model)
        unknownUntil.remove(key, until)
        return null
    }

    @Synchronized
    fun put(platform: PlatformV2, resolution: ModelCapacityResolution.Known, generation: Long = this.generation) {
        if (generation != this.generation) return
        val key = Key.of(platform)
        known[key] = resolution
        unknownUntil.remove(key)
    }

    @Synchronized
    fun putUnknown(platform: PlatformV2, generation: Long, forMillis: Long = UNKNOWN_TTL_MS) {
        if (generation != this.generation) return
        val key = Key.of(platform)
        known.remove(key)
        unknownUntil[key] = nowMillis() + forMillis
    }

    @Synchronized
    fun invalidate(platform: PlatformV2) {
        generation += 1
        val key = Key.of(platform)
        known.remove(key)
        unknownUntil.remove(key)
    }

    @Synchronized
    fun invalidatePlatform(uid: String) {
        generation += 1
        known.keys.removeIf { it.profileUid == uid }
        unknownUntil.keys.removeIf { it.profileUid == uid }
    }

    companion object {
        const val UNKNOWN_TTL_MS = 60_000L
    }
}
