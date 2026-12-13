package dev.chungjungsoo.gptmobile.data.context

import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Process-wide cache of hosted context windows. [ChatRepository] is a singleton and builds one
 * [ModelCapacityResolver] around this same instance, so settings edits and the chat screen share it.
 * Local LiteRT windows are not stored here; they depend on the accelerator and max tokens.
 */
@Singleton
class ModelCapacityCache @Inject constructor() {
    private val hosted = ConcurrentHashMap<String, ModelCapacityResolution.Known>()

    fun get(platform: PlatformV2): ModelCapacityResolution.Known? = hosted[key(platform)]

    fun put(platform: PlatformV2, resolution: ModelCapacityResolution.Known) {
        hosted[key(platform)] = resolution
    }

    fun invalidate(platform: PlatformV2) {
        hosted.remove(key(platform))
    }

    fun invalidatePlatform(uid: String) {
        val prefix = "$uid|"
        hosted.keys.filter { it.startsWith(prefix) }.forEach { hosted.remove(it) }
    }

    companion object {
        fun key(platform: PlatformV2): String = listOf(
            platform.uid,
            platform.compatibleType.name,
            platform.apiUrl.trimEnd('/'),
            platform.model
        ).joinToString("|")
    }
}
