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
        val layout = staticLayout
        if (layout == null || words.isNullOrEmpty()) {
            // No layout or word timing, let the normal drawing handle it
            return
        }

        // Get clean text without timing markup
        val cleanText = text.replace(Regex("<[^>]+>"), "").trim()

        // Save canvas state
        canvas.save()
        canvas.translate(baseX, baseY - (layout.height shr 1))

        // Draw highlights for active words by working with StaticLayout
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

            // Check if this word should be highlighted (current or already sung)
            val isActive = currentTime >= word.startTime

            if (isActive) {
                // Get the character positions for this word
                val wordStart = wordIndex
                val wordEnd = wordIndex + word.text.length

                // Get line and position information from StaticLayout
                val startLine = layout.getLineForOffset(wordStart)
                val endLine = layout.getLineForOffset(wordEnd.coerceAtMost(cleanText.length - 1))

                for (line in startLine..endLine) {
                    val lineStart = layout.getLineStart(line)
                    val lineEnd = layout.getLineEnd(line)
                    
                    // Calculate the portion of the word on this line
                    val segmentStart = maxOf(wordStart, lineStart)
                    val segmentEnd = minOf(wordEnd, lineEnd)
                    
                    if (segmentStart < segmentEnd) {
                        // Get the horizontal position of the word segment on this line
                        val segmentStartX = layout.getPrimaryHorizontal(segmentStart)
                        
                        // For the end position, we need to be careful with line wrapping
                        val segmentEndX = if (segmentEnd == lineEnd && segmentEnd < wordEnd) {
                            // This segment ends at the line end but the word continues on next line
                            // Measure the actual text segment to get accurate width
                            val segmentText = cleanText.substring(segmentStart, segmentEnd)
                            segmentStartX + textPaint.measureText(segmentText)
                        } else if (segmentEnd < cleanText.length) {
                            // Normal case - use layout's horizontal position, but ensure it's on the same line
                            val endX = layout.getPrimaryHorizontal(segmentEnd)
                            val endLine = layout.getLineForOffset(segmentEnd)
                            if (endLine == line) {
                                endX
                            } else {
                                // The end position is on a different line, measure the segment manually
                                val segmentText = cleanText.substring(segmentStart, segmentEnd)
                                segmentStartX + textPaint.measureText(segmentText)
                            }
                        } else {
                            // End of text case
                            val segmentText = cleanText.substring(segmentStart, segmentEnd)
                            segmentStartX + textPaint.measureText(segmentText)
                        }
                        
                        // Get line vertical position
                        val lineTop = layout.getLineTop(line).toFloat()
                        val lineBottom = layout.getLineBottom(line).toFloat()
                        
                        // Create highlight rectangle for this segment
                        val segmentWidth = segmentEndX - segmentStartX
                        
                        if (currentTime <= word.endTime) {
                            // Current word - apply progress-based highlighting
                            val progress = getWordProgress(currentTime, i)
                            
                            if (animateFill && progress > 0) {
                                // Animate fill from left to right
                                val fillWidth = segmentWidth * progress
                                val fillRect = RectF(
                                    segmentStartX,
                                    lineTop,
                                    segmentStartX + fillWidth,
                                    lineBottom
                                )
                                canvas.drawRect(fillRect, highlightPaint)
                            } else if (!animateFill) {
                                // Simple highlight for the entire current word segment
                                val segmentRect = RectF(
                                    segmentStartX,
                                    lineTop,
                                    segmentEndX,
                                    lineBottom
                                )
                                canvas.drawRect(segmentRect, highlightPaint)
                            }
                        } else {
                            // Previously sung word segment - keep highlighted
                            val segmentRect = RectF(
                                segmentStartX,
                                lineTop,
                                segmentEndX,
                                lineBottom
                            )
                            canvas.drawRect(segmentRect, highlightPaint)
                        }
                    }
                }
            }

            // Move search position past this word
            searchStart = wordIndex + word.text.length
        }

        // Restore canvas state
        canvas.restore()
    }

    private fun getShowText(): String = text
}
