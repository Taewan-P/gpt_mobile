package dev.chungjungsoo.gptmobile.presentation.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundedTextLayoutTest {
    @Test
    fun directFieldRejectsLongAndNewlineHeavyText() {
        assertTrue(fitsDirectTextField("short note"))
        assertFalse(fitsDirectTextField("a".repeat(DIRECT_FIELD_MAX_CHARS + 1)))
        assertFalse(fitsDirectTextField("\n".repeat(DIRECT_FIELD_MAX_NEWLINES + 1)))
    }

    @Test
    fun chunksRoundTripAndStayInsideConstraintLimit() {
        val text = paragraphBomb(1_000_000) + "\n".repeat(20_000) + "z".repeat(5_000)
        val ends = chunkEndOffsets(text)
        assertTrue(ends.isNotEmpty())
        assertEquals(text.length, ends.last())
        var start = 0
        val rebuilt = StringBuilder()
        ends.forEach { end ->
            val chunk = text.substring(start, end)
            assertTrue(chunk.length <= TEXT_CHUNK_MAX_CHARS)
            assertTrue(chunk.count { it == '\n' } <= TEXT_CHUNK_MAX_NEWLINES)
            // 200px per line is past any font scale this app lays out. One character per line is the wrap worst case.
            val height = worstCaseLaidOutHeightPx(chunk, lineHeightPx = 200)
            assertTrue(
                "chunk height $height exceeds ${COMPOSE_MAX_FINITE_CONSTRAINT_PX}",
                height < COMPOSE_MAX_FINITE_CONSTRAINT_PX
            )
            rebuilt.append(chunk)
            start = end
        }
        assertEquals(text, rebuilt.toString())
    }

    @Test
    fun replaceChunkKeepsSurroundingText() {
        val document = DraftDocument("alpha " + "b".repeat(500) + " omega")
        val original = document.snapshot()
        val first = document.chunk(0)
        document.replaceChunk(0, first + "X")
        val updated = document.snapshot()
        assertTrue(updated.startsWith(first + "X"))
        assertEquals(original.length + 1, updated.length)
        assertEquals(updated, document.chunksJoined())
    }

    @Test
    fun oversizedReplaceRebuildsChunksWithoutDroppingText() {
        val document = DraftDocument("hello")
        val pasted = "line\n".repeat(2_000)
        document.replaceChunk(0, pasted)
        assertEquals(pasted, document.snapshot())
        assertTrue(document.chunkCount > 1)
        assertEquals(pasted, document.chunksJoined())
    }

    @Test
    fun markdownCacheReturnsTheSameParseOffTheCaller() {
        val content = "plain paragraph without math"
        val first = parseChatMarkdown(content)
        ChatMarkdownCache.store(content, first)
        assertTrue(ChatMarkdownCache.cached(content) === first)
    }

    private fun DraftDocument.chunksJoined(): String {
        val builder = StringBuilder()
        for (index in 0 until chunkCount) {
            builder.append(chunk(index))
        }
        return builder.toString()
    }

    private fun paragraphBomb(targetChars: Int): String {
        val line = "Lorem ipsum dolor sit amet, consectetur adipiscing elit.\n"
        val builder = StringBuilder(targetChars + line.length)
        while (builder.length < targetChars) {
            builder.append(line)
        }
        return builder.substring(0, targetChars)
    }
}
