package mohsen.muhammad.minimalist.app.lyrics

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.format.DateUtils

/**
 * Enhanced lyrics entry supporting multi-part lyrics and word-level highlighting
 */
class EnhancedLrcEntry(
    time: Long,
    private val text: String,
    private val partyId: String? = null, // For multi-part lyrics (e.g., "v1", "v2", "c", "m")
    private val words: List<WordSegment>? = null // For word-level timing
) : LrcEntry(time, text) {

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

        private const val DEFAULT_PARTY_COLOR = 0xFFFFFFFF.toInt() // White for default
    }

    private var staticLayout: StaticLayout? = null
    private var offset = Float.MIN_VALUE
    private var wordLayouts = mutableListOf<WordLayout>()

    data class WordLayout(
        val word: WordSegment,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float
    )

    override fun init(paint: TextPaint, width: Int, gravity: Int) {
        val align = when (gravity) {
            GRAVITY_LEFT -> Layout.Alignment.ALIGN_NORMAL
            GRAVITY_RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_CENTER
        }

        // Create layout for the full text
        staticLayout = StaticLayout(getShowText(), paint, width, align, 1f, 0f, false)
        offset = Float.MIN_VALUE

        // If we have word-level timing, calculate positions
        if (words != null && words.isNotEmpty()) {
            calculateWordPositions(paint, width, align)
        }
    }

    private fun calculateWordPositions(paint: TextPaint, width: Int, align: Layout.Alignment) {
        wordLayouts.clear()

        if (words.isNullOrEmpty()) return

        var currentX = 0f
        val lineHeight = paint.fontMetrics.bottom - paint.fontMetrics.top
        val totalWidth = words.sumOf { paint.measureText(it.text).toDouble() }.toFloat() +
                        (words.size - 1) * paint.measureText(" ")

        // Calculate starting X based on alignment
        val startX = when (align) {
            Layout.Alignment.ALIGN_CENTER -> (width - totalWidth) / 2f
            Layout.Alignment.ALIGN_OPPOSITE -> width - totalWidth
            else -> 0f
        }

        currentX = startX

        for (word in words) {
            val wordWidth = paint.measureText(word.text)

            wordLayouts.add(WordLayout(
                word = word,
                x = currentX,
                y = 0f, // Will be set during rendering
                width = wordWidth,
                height = lineHeight
            ))

            currentX += wordWidth + paint.measureText(" ")
        }
    }

    override fun getStaticLayout(): StaticLayout? = staticLayout

    override fun getHeight(): Int = staticLayout?.height ?: 0

    override fun getOffset(): Float = offset

    override fun setOffset(offset: Float) {
        this.offset = offset
    }

    override fun isWaitEntry(): Boolean = false

    fun getPartyId(): String? = partyId

    fun getWords(): List<WordSegment>? = words

    fun hasWordTiming(): Boolean = !words.isNullOrEmpty()

    fun getPartyColor(): Int {
        return partyId?.let { PARTY_COLORS[it] } ?: DEFAULT_PARTY_COLOR
    }

    fun getCurrentWordIndex(currentTime: Long): Int {
        if (words.isNullOrEmpty()) return -1

        for (i in words.indices) {
            val word = words[i]
            if (currentTime >= word.startTime && currentTime <= word.endTime) {
                return i
            }
        }
        return -1
    }

    fun getWordProgress(currentTime: Long, wordIndex: Int): Float {
        if (words.isNullOrEmpty() || wordIndex < 0 || wordIndex >= words.size) return 0f

        val word = words[wordIndex]
        if (currentTime < word.startTime) return 0f
        if (currentTime >= word.endTime) return 1f

        val duration = word.endTime - word.startTime
        if (duration <= 0) return 1f

        return ((currentTime - word.startTime).toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    }

    fun drawWordHighlighting(
        canvas: Canvas,
        currentTime: Long,
        baseX: Float,
        baseY: Float,
        highlightPaint: Paint,
        textPaint: TextPaint,
        animateFill: Boolean = true
    ) {
        // Get clean text without timing markup
        val cleanText = text.replace(Regex("<[^>]+>"), "").trim()

        if (words.isNullOrEmpty()) {
            // No word timing, draw regular text
            canvas.drawText(cleanText, baseX, baseY, textPaint)
            return
        }

        // First, draw the full text line in normal color
        canvas.drawText(cleanText, baseX, baseY, textPaint)

        // Then draw highlights for active words
        // Find the actual positions of words in the clean text
        var searchStart = 0

        for (i in words.indices) {
            val word = words[i]

            // Find the word in the clean text starting from searchStart
            val wordIndex = cleanText.indexOf(word.text, searchStart)

            if (wordIndex == -1) {
                // Word not found, skip to next word
                searchStart += word.text.length + 1
                continue
            }

            // Measure the text up to this word to get its position
            val textBeforeWord = cleanText.substring(0, wordIndex)
            val wordWidth = textPaint.measureText(word.text)

            // Get position of this word
            val wordStartX = baseX + textPaint.measureText(textBeforeWord)

            // Check if this word should be highlighted (current or already sung)
            val isActive = currentTime >= word.startTime

            if (isActive) {
                val wordRect = RectF(
                    wordStartX,
                    baseY + textPaint.fontMetrics.ascent,
                    wordStartX + wordWidth,
                    baseY + textPaint.fontMetrics.descent
                )

                if (currentTime <= word.endTime) {
                    // Current word - apply progress-based highlighting
                    val progress = getWordProgress(currentTime, i)

                    if (animateFill && progress > 0) {
                        // Animate fill from left to right
                        val fillWidth = wordWidth * progress
                        val fillRect = RectF(
                            wordStartX,
                            baseY + textPaint.fontMetrics.ascent,
                            wordStartX + fillWidth,
                            baseY + textPaint.fontMetrics.descent
                        )
                        canvas.drawRect(fillRect, highlightPaint)
                    } else if (!animateFill) {
                        // Simple highlight for the entire current word
                        canvas.drawRect(wordRect, highlightPaint)
                    }
                } else {
                    // Previously sung word - keep highlighted
                    canvas.drawRect(wordRect, highlightPaint)
                }

                // Draw the word text in highlight color over the background
                canvas.drawText(word.text, wordStartX, baseY, highlightPaint)
            }

            // Move search position past this word
            searchStart = wordIndex + word.text.length
        }
    }

    private fun getShowText(): String = text
}
