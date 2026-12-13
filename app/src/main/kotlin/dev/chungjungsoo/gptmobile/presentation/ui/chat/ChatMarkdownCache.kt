package dev.chungjungsoo.gptmobile.presentation.ui.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Parses chat markdown away from the main thread and keeps a small cache.
 * Very large bodies are still parsed off the main thread, but only one of them is retained.
 */
internal object ChatMarkdownCache {
    private const val MAX_ENTRIES = 6
    private const val MAX_CACHED_CHARS = 64_000
    private val cache = object : LinkedHashMap<Long, ParsedChatMarkdown>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ParsedChatMarkdown>?): Boolean =
            size > MAX_ENTRIES
    }
    private val lock = Any()
    private var largeKey: Long = 0
    private var largeValue: ParsedChatMarkdown? = null

    fun cached(content: String): ParsedChatMarkdown? {
        val key = key(content)
        if (content.length > MAX_CACHED_CHARS) {
            return if (largeKey == key) largeValue else null
        }
        return synchronized(lock) { cache[key] }
    }

    fun store(content: String, parsed: ParsedChatMarkdown) {
        val key = key(content)
        if (content.length > MAX_CACHED_CHARS) {
            largeKey = key
            largeValue = parsed
            return
        }
        synchronized(lock) { cache[key] = parsed }
    }

    suspend fun parse(content: String): ParsedChatMarkdown = withContext(Dispatchers.Default) {
        cached(content)?.let { return@withContext it }
        val parsed = parseChatMarkdown(content)
        store(content, parsed)
        parsed
    }

    private fun key(content: String): Long {
        val hash = content.hashCode().toLong() and 0xffffffffL
        return (content.length.toLong() shl 32) or hash
    }
}
