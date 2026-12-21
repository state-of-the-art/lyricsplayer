package mohsen.muhammad.minimalist.app.lyrics

/**
 * Enhanced lyrics entry supporting multi-part lyrics and word-level highlighting
 */
class LrcEntryLineExt(
    time: Long,
    text: String,
    raw: String = text,
    private val partyId: String? = null, // For multi-part lyrics (e.g., "v1", "v2", "c", "m")
    private val words: List<WordSegment>? = null // For word-level timing
) : LrcEntryLine(time, text, raw) {

    data class WordSegment(
        val text: String,
        val startTime: Long,
        val endTime: Long,
        val startOffset: Int = 0,
        val endOffset: Int = 0
    )

    companion object {
        // Color palette for different vocal parties
        private val PARTY_COLORS = mapOf(
            "v1" to 0xFF4285F4.toInt(), // Blue
            "v2" to 0xFFEA4335.toInt(), // Red
            "v3" to 0xFF34A853.toInt(), // Green
            "v4" to 0xFFFBBC05.toInt(), // Yellow
            "c" to 0xFF9C27B0.toInt(),  // Chorus - Purple
            "m" to 0xFFFF6B35.toInt(),  // Male - Orange
            "f" to 0xFFE91E63.toInt(),  // Female - Pink
            "g" to 0xFF607D8B.toInt()   // Group - Blue Grey
        )

        const val DEFAULT_PARTY_COLOR = 0xFFFFFFFF.toInt() // White for default
    }

    // where each word is within the displayed text, figured out once
    private val highlightSpans: List<HighlightSpan> by lazy {
        val result = ArrayList<HighlightSpan>()
        var searchStart = 0

        words?.forEach { word ->
            if (word.text.isEmpty()) return@forEach
            var length = word.text.length
            var index = getText().indexOf(word.text, searchStart)

            // words usually carry the space that follows them...which the last word of the (trimmed) line doesn't have
            if (index == -1 && word.text.isNotBlank()) {
                length = word.text.trim().length
                index = getText().indexOf(word.text.trim(), searchStart)
            }
            if (index == -1) return@forEach

            searchStart = index + length
            result.add(HighlightSpan(index, minOf(index + length, getText().length), word.startTime, word.endTime))
        }
        result
    }

    /** The timed parts of the line, as ranges of its text */
    fun getSpans(): List<HighlightSpan> = highlightSpans

    fun getPartyId(): String? = partyId

    fun getWords(): List<WordSegment>? = words

    fun hasWordTiming(): Boolean = !words.isNullOrEmpty()

    fun getPartyColor(): Int {
        return partyId?.let { PARTY_COLORS[it] } ?: DEFAULT_PARTY_COLOR
    }

    /** Whether the words of this line are still being sung at the given time (i.e. whether the highlight is still moving) */
    fun isAnimatingAt(currentTime: Long): Boolean {
        val words = words ?: return false
        if (words.isEmpty()) return false

        return currentTime >= words.first().startTime && currentTime <= words.last().endTime
    }

    // moving the line moves its words along with it
    override fun withTime(newTime: Long): LrcEntryLine {
        val delta = newTime - getTime()
        if (delta == 0L) return this

        val shiftedWords = words?.map { it.copy(startTime = it.startTime + delta, endTime = it.endTime + delta) }
        return LrcEntryLineExt(newTime, getText(), LrcUtils.shiftInlineTimes(getRaw(), delta), partyId, shiftedWords)
    }
}
