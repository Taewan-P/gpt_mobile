package dev.chungjungsoo.gptmobile.presentation.ui.chat

/**
 * A finite Compose [androidx.compose.ui.unit.Constraints] is packed into a Long.
 * The larger side can use 18 bits (262143 px) and the smaller side only 13 bits.
 * Measuring one text layout past that limit crashes with
 * "Can't represent a width of … and height of … in Constraints".
 */
internal const val COMPOSE_MAX_FINITE_CONSTRAINT_PX = 262_143

/** Direct text fields and markdown bodies stay under this so a single layout cannot reach the limit. */
internal const val DIRECT_FIELD_MAX_CHARS = 4_000

internal const val DIRECT_FIELD_MAX_NEWLINES = 40

/** Each lazy chunk stays short even if every character wraps at an extreme font scale. */
internal const val TEXT_CHUNK_MAX_CHARS = 160

internal const val TEXT_CHUNK_MAX_NEWLINES = 6

internal const val MESSAGE_PREVIEW_CHARS = 480

internal fun fitsDirectTextField(text: CharSequence): Boolean {
    if (text.length > DIRECT_FIELD_MAX_CHARS) return false
    var newlines = 0
    for (index in 0 until text.length) {
        if (text[index] != '\n') continue
        newlines++
        if (newlines > DIRECT_FIELD_MAX_NEWLINES) return false
    }
    return true
}

internal fun fitsTextChunk(text: CharSequence): Boolean {
    if (text.length > TEXT_CHUNK_MAX_CHARS) return false
    var newlines = 0
    for (index in 0 until text.length) {
        if (text[index] != '\n') continue
        newlines++
        if (newlines > TEXT_CHUNK_MAX_NEWLINES) return false
    }
    return true
}

/**
 * Exclusive end offsets. Every slice is at most [maxChars] characters and [maxNewlines] line breaks,
 * so its worst-case wrapped height stays under [COMPOSE_MAX_FINITE_CONSTRAINT_PX].
 */
internal fun chunkEndOffsets(
    text: CharSequence,
    maxChars: Int = TEXT_CHUNK_MAX_CHARS,
    maxNewlines: Int = TEXT_CHUNK_MAX_NEWLINES
): IntArray {
    if (text.isEmpty()) return IntArray(0)
    val ends = ArrayList<Int>((text.length / maxChars) + 1)
    var chunkStart = 0
    var newlines = 0
    var index = 0
    while (index < text.length) {
        if (text[index] == '\n') newlines++
        val size = index - chunkStart + 1
        if (size >= maxChars || newlines >= maxNewlines || index == text.lastIndex) {
            ends.add(index + 1)
            chunkStart = index + 1
            newlines = 0
        }
        index++
    }
    return ends.toIntArray()
}

/** One character per line at [lineHeightPx]. Used to prove a chunk cannot reach the constraint limit. */
internal fun worstCaseLaidOutHeightPx(text: CharSequence, lineHeightPx: Int): Int {
    if (text.isEmpty() || lineHeightPx <= 0) return 0
    val lines = maxOf(text.count { it == '\n' } + 1, text.length)
    val height = lines.toLong() * lineHeightPx.toLong()
    return height.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

/**
 * Editable document stored as one buffer plus chunk ends.
 * Keystrokes replace a single chunk. Only an oversized paste rebuilds the index.
 */
internal class DraftDocument(initial: CharSequence) {
    private val buffer = StringBuilder(initial.length).apply { append(initial) }
    private var ends: IntArray = chunkEndOffsets(buffer)

    val length: Int
        get() = buffer.length

    val chunkCount: Int
        get() = ends.size

    fun chunkStart(index: Int): Int = if (index <= 0) 0 else ends[index - 1]

    fun chunk(index: Int): String {
        val start = chunkStart(index)
        return buffer.substring(start, ends[index])
    }

    /**
     * Replaces chunk [index]. Returns the chunk that should keep the cursor.
     */
    fun replaceChunk(index: Int, newText: String): Int {
        val start = chunkStart(index)
        val end = ends[index]
        buffer.replace(start, end, newText)
        if (newText.isNotEmpty() && fitsTextChunk(newText)) {
            val delta = newText.length - (end - start)
            ends[index] = start + newText.length
            for (cursor in index + 1 until ends.size) {
                ends[cursor] += delta
            }
            return index
        }
        ends = chunkEndOffsets(buffer)
        if (ends.isEmpty()) return 0
        val cursor = (start + newText.length).coerceAtMost(buffer.length)
        return chunkIndexAt(cursor)
    }

    fun snapshot(): String = buffer.toString()

    fun isBlank(): Boolean {
        for (index in 0 until buffer.length) {
            if (!buffer[index].isWhitespace()) return false
        }
        return true
    }

    fun chunkIndexAt(offset: Int): Int {
        if (ends.isEmpty()) return 0
        val clamped = offset.coerceIn(0, buffer.length)
        if (clamped == buffer.length) return ends.lastIndex
        var low = 0
        var high = ends.lastIndex
        while (low < high) {
            val mid = (low + high) ushr 1
            if (ends[mid] <= clamped) {
                low = mid + 1
            } else {
                high = mid
            }
        }
        return low
    }
}
