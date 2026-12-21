package mohsen.muhammad.minimalist.app.lyrics

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import android.text.format.DateUtils
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Scroller
import androidx.core.content.ContextCompat
import mohsen.muhammad.minimalist.R
import kotlin.math.abs

/**
 * Lyrics view component
 * Adapted from RetroMusicPlayer for minimalist music player
 *
 * It displays one of three things:
 * - synced lyrics (LRC): the current line is highlighted, and kept in the middle of the view. Tapping a line seeks to it.
 * - plain text lyrics (TXT): the text scrolls along with the track's progress
 * - sync mode: every line is listed with its timestamp, and tapping a line stamps it with the current playback position
 *
 * The view doesn't load anything, and doesn't keep time. It's given the entries to display ([setLyrics]),
 * and the playback position ([updateTime]).
 */
class LrcView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        private const val RESUME_AUTO_SCROLL_DELAY = 4 * DateUtils.SECOND_IN_MILLIS // how long the view stays where the user scrolled it to
        private const val TXT_TEXT_SIZE_FACTOR = 0.7f // TXT mode uses 70% of normal text size
        private const val SYNC_SCROLL_DURATION = 300L
        private const val SYNC_TIME_PRECISION = 10L // LRC timestamps are in hundredths of a second
        private const val UNSYNCED_LABEL = "--:--.--"
        private const val MAX_SWEEP_DURATION = 8 * DateUtils.SECOND_IN_MILLIS // lines without word timing are swept over until the next line (but not forever)
        private const val MIN_SWEEP_DURATION = 500L
        private const val WORD_TRACE_DELAY = 180L // holding a word for this long starts tracing (moving up/down before that scrolls)
        private const val MIN_FIT_TEXT_SIZE_SP = 11f // lines are made to fit in one row for tracing...as long as they can still be read

        private const val WORD_TOUCH_NONE = 0
        private const val WORD_TOUCH_PENDING = 1 // finger is on a word, but it's not clear what it's up to yet
        private const val WORD_TOUCH_TRACING = 2 // the finger is following the singing along the line
        private const val WORD_TOUCH_SCROLLING = 3
    }

    private val density = resources.displayMetrics.density

    private val lrcPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val timePaint = TextPaint(Paint.ANTI_ALIAS_FLAG) // the timestamps of sync mode
    private val countdownPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val progressBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val segmentPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // the highlight of the sung part of the current line
    private val highlighter = LyricHighlighter(density)
    private var highlightStyle = HighlightStyle.FILL
    private var highlightAlpha = 100
    private var highlightParts: Array<LyricHighlighter.Part>? = null // measured for one line at a time (the current one)
    private var highlightPartsLine = -1
    private var highlightEnd = 0L
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private val charredColor = highlighter.getCharredColor(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    )

    private var dividerHeight = 0f
    private var animationDuration = 0L
    private var normalTextColor = 0
    private var normalTextSize = 0f
    private var currentTextColor = 0
    private var lrcPadding = 0f
    private var textGravity = LrcEntryLine.GRAVITY_CENTER

    // settings (read once, they're consulted for every line of every frame)
    private var partyColorsEnabled = true
    private var wordHighlightingEnabled = true
    private var wordHighlightAnimationEnabled = true

    private var entries = ArrayList<LrcEntry>()
    private var centers = FloatArray(0) // the vertical center of each entry, relative to the center of the first one
    private var isTextMode = false

    private var offset = 0f // where the center of the first entry is on the screen
    private var currentLine = 0
    private var currentPlayTime = 0L
    private var trackDuration = 0L

    private var scrollAnimator: ValueAnimator? = null
    private val scroller = Scroller(context)
    private var isUserScrolling = false // the user scrolled away from the current line (auto-scrolling resumes after a while)
    private var isTouching = false
    private var isDragging = false
    private var isFling = false

    // tap feedback
    private var flashLineIndex = -1
    private var flashAnimator: ValueAnimator? = null
    private var flashAlpha = 0f

    // sync mode
    private var isSyncMode = false
    private val syncedLines = HashSet<Int>() // the lines that were stamped in this session
    private var lastSyncedLine = -1
    private var touchDownPosition = 0L // the playback position when the finger went down (that's when the user heard the line)
    private var timedLines = BooleanArray(0) // which lines have a time (plain text lines don't, until they're tapped)
    private var earlyBy = LongArray(0) // lines that were moved to before the beginning of the track wait there (at 00:00) to be moved back: this is by how much
    private var isSyncDirty = false
    private var playingLine = -1 // the line that's playing according to the times as they are now
    private val segmentedLines = HashMap<Int, SegmentedLine>()

    /** Tapping a line that already has a time moves the lines that follow it by the same amount */
    var rippleEnabled = true

    /**
     * Words are timed instead of lines: the finger goes down on a word when it starts, and follows the singing along the line (see [WordTrace]).
     * Lines are in one row each for that (in smaller text, if that's what it takes), so that following them is a matter of moving to the right.
     */
    var wordSyncEnabled = false
        set(value) {
            if (field == value) return

            field = value
            clearWordTouch()
            if (isSyncMode) relayoutInPlace()
        }

    /** By how much all the lines were moved with [shiftAll] */
    var totalShift = 0L
        private set

    // the word tracing gesture
    private var wordTouch = WORD_TOUCH_NONE
    private var traceLine = -1
    private var trace: WordTrace? = null
    private var traceGeometry: LineGeometry? = null
    private var traceFrom = 0f // where the first word that's traced starts
    private var touchDownX = 0f
    private var touchDownY = 0f
    private val minFitTextSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, MIN_FIT_TEXT_SIZE_SP, resources.displayMetrics)
    private val startTracing = Runnable {
        if (wordTouch != WORD_TOUCH_PENDING) return@Runnable

        wordTouch = WORD_TOUCH_TRACING
        cancelGestureDetector()
        invalidate()
    }

    /** Called when a line is tapped (in LRC mode) with the time of that line */
    var onSeekRequested: ((time: Long) -> Unit)? = null

    /** Called when a line is stamped in sync mode */
    var onSyncChanged: ((hasUnsavedChanges: Boolean) -> Unit)? = null

    /** The playback position, to the millisecond (sync mode asks for it at the moment of the tap) */
    var positionProvider: (() -> Long)? = null

    private val resumeAutoScrollRunnable = Runnable {
        if (!hasLrc() || !isUserScrolling || isSyncMode) return@Runnable

        isUserScrolling = false
        if (isTextMode) animateOffsetTo(calculateTextScrollOffset(currentPlayTime), animationDuration)
        else smoothScrollTo(currentLine)
    }

    private val gestureListener = object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            if (!hasLrc()) return false

            scroller.forceFinished(true)
            isFling = false
            removeCallbacks(resumeAutoScrollRunnable)
            isTouching = true
            isDragging = false
            touchDownPosition = positionProvider?.invoke() ?: currentPlayTime

            // Show immediate highlight for the tapped line (plain text lines don't do anything when tapped, and neither do lines when it's words that are timed)
            if (!isTextMode && !(isSyncMode && wordSyncEnabled)) showImmediateHighlight(getLineAt(e.y))

            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (!hasLrc()) return false

            if (!isDragging) {
                // horizontal swipes belong to the pager
                if (abs(distanceX) > abs(distanceY)) return false

                isDragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                scrollAnimator?.cancel()
                fadeOutHighlight() // the tap is cancelled
            }

            isUserScrolling = true
            offset = (offset - distanceY).coerceIn(getLineOffset(entries.size - 1), getLineOffset(0))
            invalidate()
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (!hasLrc() || !isDragging) return false

            scroller.fling(
                0, offset.toInt(), 0, velocityY.toInt(),
                0, 0,
                getLineOffset(entries.size - 1).toInt(),
                getLineOffset(0).toInt()
            )
            isFling = true
            invalidate()
            return true
        }

        // not onSingleTapConfirmed: that one waits to make sure that it isn't a double tap, which is a few hundred milliseconds too late for syncing
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (!hasLrc()) return false

            val tappedLine = getLineAt(e.y)
            fadeOutHighlight()
            if (tappedLine == -1) return true

            if (isSyncMode) {
                if (!wordSyncEnabled) assignTimestampToLine(tappedLine, touchDownPosition)

            } else if (!isTextMode) {
                // tap-to-seek
                val tappedEntry = entries[tappedLine]
                val time = if (tappedEntry is LrcEntryWait) tappedEntry.getEndTime() else tappedEntry.getTime() // waits jump to their end

                isUserScrolling = false
                currentLine = tappedLine
                currentPlayTime = time
                smoothScrollTo(tappedLine)
                onSeekRequested?.invoke(time)
            }
            return true
        }
    }

    private val gestureDetector = GestureDetector(context, gestureListener).apply {
        setIsLongpressEnabled(false)
    }

    init {
        val typedArray = context.obtainStyledAttributes(attrs, R.styleable.LrcView)

        val currentTextSize = typedArray.getDimension(R.styleable.LrcView_lrcTextSize, resources.getDimension(R.dimen.textLarge))
        normalTextSize = typedArray.getDimension(R.styleable.LrcView_lrcNormalTextSize, currentTextSize)
        dividerHeight = typedArray.getDimension(R.styleable.LrcView_lrcDividerHeight, resources.getDimension(R.dimen.spacingLarge))
        animationDuration = typedArray.getInteger(R.styleable.LrcView_lrcAnimationDuration, 1000).toLong()
        normalTextColor = typedArray.getColor(R.styleable.LrcView_lrcNormalTextColor, ContextCompat.getColor(context, R.color.explorerForegroundLight))
        currentTextColor = typedArray.getColor(R.styleable.LrcView_lrcCurrentTextColor, ContextCompat.getColor(context, R.color.mainForegroundLrc))
        lrcPadding = typedArray.getDimension(R.styleable.LrcView_lrcPadding, resources.getDimension(R.dimen.spacingMedium))
        val timeTextSize = typedArray.getDimension(R.styleable.LrcView_lrcTimeTextSize, resources.getDimension(R.dimen.textMedium))

        textGravity = when (typedArray.getInt(R.styleable.LrcView_lrcTextGravity, 0)) {
            1 -> LrcEntryLine.GRAVITY_LEFT
            2 -> LrcEntryLine.GRAVITY_RIGHT
            else -> LrcEntryLine.GRAVITY_CENTER
        }

        typedArray.recycle()

        lrcPaint.textSize = normalTextSize
        lrcPaint.density = density

        timePaint.textSize = timeTextSize
        timePaint.textAlign = Paint.Align.CENTER

        countdownPaint.textSize = normalTextSize * 0.6f
        countdownPaint.textAlign = Paint.Align.CENTER
        countdownPaint.color = currentTextColor
        countdownPaint.typeface = Typeface.DEFAULT_BOLD

        progressPaint.color = currentTextColor
        progressPaint.strokeWidth = density

        progressBackgroundPaint.color = normalTextColor
        progressBackgroundPaint.alpha = 60

        flashPaint.color = currentTextColor
        segmentPaint.color = currentTextColor
    }

    fun setLyricsSettings(settings: LyricsSettings) {
        partyColorsEnabled = settings.partyColorsEnabled
        wordHighlightingEnabled = settings.wordHighlightingEnabled
        wordHighlightAnimationEnabled = settings.wordHighlightAnimationEnabled
        highlightAlpha = settings.getHighlightAlpha()
        highlightStyle = settings.highlightStyle
        highlightPartsLine = -1
        invalidate()
    }

    fun setTrackDuration(duration: Long) {
        trackDuration = duration
    }

    fun hasLrc(): Boolean = entries.isNotEmpty()

    fun isSyncMode(): Boolean = isSyncMode

    /**
     * Displays the given lyrics (and leaves sync mode, if it was on)
     * @param textMode whether these are plain text lyrics (see the class doc)
     * @param time the current playback position
     */
    fun setLyrics(lyrics: List<LrcEntry>, textMode: Boolean, time: Long = 0L) {
        reset()

        entries = ArrayList(lyrics)
        isTextMode = textMode
        currentPlayTime = time

        layoutEntries()
        jumpToTime()
    }

    fun clear() {
        reset()
        invalidate()
    }

    /**
     * Tells the view where the playback is. Should be called regularly during playback.
     * @return whether the view is animating something that depends on the time (word highlighting),
     * in which case it should be called for every frame for things to look smooth
     */
    fun updateTime(time: Long): Boolean {
        currentPlayTime = time
        if (!hasLrc() || centers.isEmpty()) return false

        // in sync mode, the lines stay where the user put them...but the one that's playing is marked, so that it's easy to tell if the times are off
        if (isSyncMode) {
            val line = findPlayingSyncLine(time)
            if (line != playingLine) {
                playingLine = line
                followPlayingLine()
                invalidate()
            }
            return false
        }

        // TXT lyrics scroll with the track progress (not line-based)
        if (isTextMode) {
            if (isUserScrolling || isTouching || scrollAnimator?.isRunning == true) return false

            val scrollOffset = calculateTextScrollOffset(time)
            if (abs(scrollOffset - offset) >= 1f) { // Only update if significant change
                offset = scrollOffset
                invalidate()
            }
            return false
        }

        val line = findShowLine(time)
        if (line != currentLine) {
            currentLine = line
            if (!isUserScrolling && !isTouching) smoothScrollTo(line)
            else invalidate()
        }

        // the line that was just sung is still burning down
        val isSmoldering = isBurning && line > 0 && time - entries[line].getTime() < LyricHighlighter.EMBERS_DURATION

        // some entries change as time goes by
        if (entries[line] is LrcEntryWait) {
            invalidate()
            return isSmoldering
        }

        val parts = getHighlightParts(line)
        if (parts.isNullOrEmpty() || time < parts[0].start) {
            if (isSmoldering) invalidate()
            return isSmoldering
        }

        val isSweeping = time <= highlightEnd
        if (isSweeping || highlightStyle.isAnimated) invalidate()

        return (isSweeping && wordHighlightAnimationEnabled) || highlightStyle.isAnimated
    }

    // lines burn as they're sung, and they're charred after that
    private val isBurning: Boolean
        get() = highlightStyle == HighlightStyle.FIRE && wordHighlightingEnabled

    // where the timed parts of a line are on the screen (null if the line has nothing to highlight)
    private fun getHighlightParts(line: Int): Array<LyricHighlighter.Part>? {
        if (!wordHighlightingEnabled) return null
        if (line == highlightPartsLine) return highlightParts

        highlightPartsLine = line
        highlightParts = null
        highlightEnd = 0

        val entry = entries.getOrNull(line) as? LrcEntryLine ?: return null
        val layout = entry.getStaticLayout() ?: return null

        val spans = when {
            entry is LrcEntryLineExt && entry.hasWordTiming() -> entry.getSpans()

            // lines that aren't timed word by word are swept over at a steady pace until the next line starts
            // (the box of the default style stays out of this: it'd be in the way of what's essentially a guess)
            highlightStyle != HighlightStyle.FILL && entry.getText().isNotBlank() -> {
                val start = entry.getTime()
                val next = entries.getOrNull(line + 1)?.getTime() ?: Long.MAX_VALUE
                listOf(HighlightSpan(0, entry.getText().length, start, next.coerceIn(start + MIN_SWEEP_DURATION, start + MAX_SWEEP_DURATION)))
            }
            else -> return null
        }

        highlightParts = highlighter.measure(layout, spans)
        highlightEnd = spans.maxOfOrNull { it.end } ?: 0
        return highlightParts
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)

        if (w != oldw) layoutEntries()
        jumpToTime()
    }

    // lays out the entries (which depends on the width of the view), and figures out where each of them goes
    private fun layoutEntries() {
        val lrcWidth = getLrcWidth().toInt()
        if (!hasLrc() || lrcWidth <= 0) {
            centers = FloatArray(0)
            return
        }

        for (entry in entries) initEntry(entry, lrcWidth)
        highlightPartsLine = -1

        val gap = dividerHeight + if (isSyncMode) getTimeLabelHeight() else 0f
        centers = FloatArray(entries.size)
        for (i in 1 until entries.size) {
            centers[i] = centers[i - 1] + (entries[i - 1].getHeight() + entries[i].getHeight()) / 2f + gap
        }
    }

    private fun initEntry(entry: LrcEntry, lrcWidth: Int) {
        lrcPaint.textSize = if (entry is LrcEntryTxt) normalTextSize * TXT_TEXT_SIZE_FACTOR else normalTextSize

        // words are traced along a line, which takes the line being in one row
        if (isSyncMode && wordSyncEnabled && entry is LrcEntryLine) {
            val textWidth = lrcPaint.measureText(entry.getText())
            if (textWidth > lrcWidth) lrcPaint.textSize = maxOf(normalTextSize * lrcWidth / textWidth * 0.98f, minFitTextSize)
        }

        entry.init(lrcPaint, lrcWidth, textGravity)
        lrcPaint.textSize = normalTextSize
    }

    // lays the entries out again (their sizes changed), without what's in the middle of the screen going anywhere
    private fun relayoutInPlace() {
        if (!hasLrc() || centers.size != entries.size) {
            layoutEntries()
            invalidate()
            return
        }

        scrollAnimator?.cancel()
        scroller.forceFinished(true)

        var anchor = 0
        for (i in entries.indices) {
            if (abs(offset + centers[i] - height / 2f) < abs(offset + centers[anchor] - height / 2f)) anchor = i
        }
        val y = offset + centers[anchor]

        layoutEntries()
        if (centers.size == entries.size) offset = (y - centers[anchor]).coerceIn(getLineOffset(entries.size - 1), getLineOffset(0))
        invalidate()
    }

    // puts the view where it should be for the current time, right away
    private fun jumpToTime() {
        scrollAnimator?.cancel()
        scroller.forceFinished(true)
        isUserScrolling = false

        if (hasLrc() && centers.isNotEmpty()) {
            if (isTextMode && !isSyncMode) {
                offset = calculateTextScrollOffset(currentPlayTime)
            } else {
                if (!isSyncMode) currentLine = findShowLine(currentPlayTime)
                offset = getLineOffset(currentLine)
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasLrc() || centers.size != entries.size) return

        val labelHeight = if (isSyncMode) getTimeLabelHeight() else 0f

        for (i in entries.indices) {
            val entry = entries[i]
            val y = offset + centers[i]
            val halfHeight = entry.getHeight() / 2f

            // only what's on the screen is drawn
            if (y + halfHeight < 0) continue
            if (y - halfHeight - labelHeight > height) break

            // Draw flash background if this is the flashing line
            if (i == flashLineIndex && flashAlpha > 0f) drawFlashBackground(canvas, y, halfHeight)

            when {
                entry is LrcEntryWait -> drawWaitEntry(canvas, entry, y)
                entry is LrcEntryTxt -> drawText(canvas, entry.getStaticLayout(), y, normalTextColor)
                isSyncMode && entry is LrcEntryLine -> drawSyncEntry(canvas, entry, i, y)
                entry is LrcEntryLine -> drawLine(canvas, entry, i, y)
            }
        }
    }

    // sync mode: the line, and its timestamp above it. The line that's playing, and what was changed in this session stand out
    private fun drawSyncEntry(canvas: Canvas, entry: LrcEntryLine, index: Int, y: Float) {
        val isPlaying = index == playingLine
        val isSynced = syncedLines.contains(index)
        val layout = entry.getStaticLayout()

        if (wordSyncEnabled && layout != null) drawSegments(canvas, index, layout, y)
        drawText(canvas, layout, y, if (isPlaying) currentTextColor else normalTextColor)

        timePaint.color = if (isSynced || isPlaying) currentTextColor else normalTextColor
        timePaint.typeface = if (isSynced) Typeface.DEFAULT_BOLD else Typeface.DEFAULT

        val label = if (timedLines.getOrElse(index) { false }) LrcUtils.formatTime(entry.getTime()) else UNSYNCED_LABEL
        canvas.drawText(label, width / 2f, y - entry.getHeight() / 2f - timePaint.descent() - density, timePaint)
    }

    // word sync: the segments that are timed are underlined (so it's clear what's done, and where one ends and the next begins),
    // and what the finger went over so far is boxed
    private fun drawSegments(canvas: Canvas, index: Int, layout: StaticLayout, y: Float) {
        val line = getSegmentedLine(index) ?: return
        if (line.tokens.isEmpty()) return

        canvas.save()
        canvas.translate(lrcPadding, y - layout.height / 2f)

        val geometry = traceGeometry
        val frontier = trace?.frontier
        if (index == traceLine && geometry != null && frontier != null && (wordTouch == WORD_TOUCH_PENDING || wordTouch == WORD_TOUCH_TRACING)) {
            segmentPaint.alpha = if (wordTouch == WORD_TOUCH_TRACING) 90 else 50

            for (row in 0 until geometry.rowCount) {
                val from = maxOf(traceFrom, geometry.rowStart[row])
                val to = minOf(frontier, geometry.rowStart[row] + geometry.rowWidth[row])
                if (to < from) continue

                val left = geometry.rowLeft[row] + from - geometry.rowStart[row]
                val right = geometry.rowLeft[row] + to - geometry.rowStart[row]
                canvas.drawRoundRect(left - 2 * density, layout.getLineTop(row).toFloat(), right + 2 * density, layout.getLineBottom(row).toFloat(), 4 * density, 4 * density, segmentPaint)
            }
        }

        val thickness = 3 * density
        line.segments.forEachIndexed { i, segment ->
            segmentPaint.alpha = if (i % 2 == 0) 220 else 120 // alternating, so that neighbours can be told apart
            forEachRow(layout, line.tokenStart(segment.first), line.tokenEnd(segment.last)) { row, left, right ->
                val top = layout.getLineBaseline(row) + 5 * density
                canvas.drawRoundRect(left, top, right, top + thickness, thickness / 2, thickness / 2, segmentPaint)
            }
        }

        canvas.restore()
    }

    // goes through the rows that a range of the text is on
    private inline fun forEachRow(layout: StaticLayout, start: Int, end: Int, action: (row: Int, left: Float, right: Float) -> Unit) {
        val text = layout.text
        val from = start.coerceIn(0, text.length)
        val to = end.coerceIn(from, text.length)
        if (from >= to) return

        for (row in layout.getLineForOffset(from)..layout.getLineForOffset(to - 1)) {
            val rowStart = maxOf(from, layout.getLineStart(row))
            val rowEnd = minOf(to, layout.getLineVisibleEnd(row))
            if (rowStart >= rowEnd) continue

            val left = layout.getPrimaryHorizontal(rowStart)
            action(row, left, left + layout.paint.measureText(text, rowStart, rowEnd))
        }
    }

    // a line of synced lyrics: lines that were sung are in the "current" color, and what was sung of the current line is highlighted
    private fun drawLine(canvas: Canvas, entry: LrcEntryLine, index: Int, y: Float) {
        val layout = entry.getStaticLayout() ?: return
        val isCurrentLine = index == currentLine

        // Use party color if available and enabled, otherwise use default colors
        val partyColor = (entry as? LrcEntryLineExt)?.getPartyColor() ?: LrcEntryLineExt.DEFAULT_PARTY_COLOR
        val hasPartyColor = partyColorsEnabled && partyColor != LrcEntryLineExt.DEFAULT_PARTY_COLOR
        val activeColor = if (hasPartyColor) partyColor else currentTextColor
        val idleColor = if (hasPartyColor) partyColor and 0x7FFFFFFF else normalTextColor // Make non-current lines semi-transparent

        val parts = if (isCurrentLine) getHighlightParts(index) else null
        val isHighlighted = !parts.isNullOrEmpty()
        val isKaraoke = isHighlighted && highlightStyle == HighlightStyle.KARAOKE // the sung part changes color, so the rest of the line can't be in that color already

        val isBurnt = isBurning && index < currentLine

        val textColor = when {
            isBurnt -> charredColor
            isCurrentLine -> if (isKaraoke) idleColor else activeColor
            entry is LrcEntryLineExt -> idleColor
            else -> if (index < currentLine) currentTextColor else normalTextColor
        }
        drawText(canvas, layout, y, textColor)

        // what's left of the fire
        if (isBurnt) {
            val elapsed = currentPlayTime - (entries.getOrNull(index + 1)?.getTime() ?: Long.MAX_VALUE)
            if (elapsed >= 0 && elapsed < LyricHighlighter.EMBERS_DURATION) {
                canvas.save()
                canvas.translate(lrcPadding, y - layout.height / 2f)
                highlighter.drawBurnt(canvas, layout, elapsed)
                canvas.restore()
            }
        }

        if (parts != null && isHighlighted) {
            canvas.save()
            canvas.translate(lrcPadding, y - layout.height / 2f)
            highlighter.draw(canvas, layout, parts, currentPlayTime, highlightStyle, wordHighlightAnimationEnabled, if (highlightStyle == HighlightStyle.FILL) currentTextColor else activeColor, highlightAlpha)
            canvas.restore()
        }
    }

    // a progress bar, and a countdown to the next line
    private fun drawWaitEntry(canvas: Canvas, entry: LrcEntryWait, y: Float) {
        val isActive = entry.isActive(currentPlayTime)
        val progress = entry.getProgress(currentPlayTime)
        if (!isActive && progress <= 0) return

        val barHeight = 3 * density
        val barY = y - 8 * density
        val barLeft = lrcPadding * 2
        val barRight = width - lrcPadding * 2

        canvas.drawRoundRect(barLeft, barY - barHeight / 2, barRight, barY + barHeight / 2, barHeight / 2, barHeight / 2, progressBackgroundPaint)

        val fillWidth = (barRight - barLeft) * progress
        if (fillWidth > 0) {
            canvas.drawRoundRect(barLeft, barY - barHeight / 2, barLeft + fillWidth, barY + barHeight / 2, barHeight / 2, barHeight / 2, progressPaint)
        }

        // the line where the wait ends
        canvas.drawLine(barRight, barY - barHeight * 2, barRight, barY + barHeight * 2, progressPaint)

        if (isActive) {
            val countdown = LrcUtils.formatCountdown(entry.getRemainingTime(currentPlayTime))
            canvas.drawText(countdown, width / 2f, barY + barHeight * 2 - countdownPaint.ascent(), countdownPaint)
        }
    }

    private fun drawFlashBackground(canvas: Canvas, y: Float, halfHeight: Float) {
        flashPaint.alpha = (flashAlpha * 40).toInt() // subtle
        val cornerRadius = 4 * density
        canvas.drawRoundRect(lrcPadding, y - halfHeight, width - lrcPadding, y + halfHeight, cornerRadius, cornerRadius, flashPaint)
    }

    private fun drawText(canvas: Canvas, staticLayout: StaticLayout?, y: Float, color: Int) {
        if (staticLayout == null) return

        staticLayout.paint.color = color
        canvas.save()
        canvas.translate(lrcPadding, y - staticLayout.height / 2f)
        staticLayout.draw(canvas)
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isSyncMode && wordSyncEnabled && handleWordTouch(event)) return true

        val handled = gestureDetector.onTouchEvent(event)

        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            isTouching = false
            isDragging = false

            // Cancel highlight on touch up/cancel if not handled by single tap
            if (flashLineIndex != -1) fadeOutHighlight()

            if (isUserScrolling && !isFling) scheduleAutoScroll()
        }
        return handled
    }

    // region word tracing

    /**
     * Where the words of a line are along the line. Rows are put end to end (a line usually is in one row here, but a really long one may not be),
     * so that how far along the line something is, is a single number.
     */
    private class LineGeometry(layout: StaticLayout) {
        val rowCount = layout.lineCount
        val rowLeft = FloatArray(rowCount) { layout.getLineLeft(it) }
        val rowWidth = FloatArray(rowCount) { layout.getLineRight(it) - layout.getLineLeft(it) }
        val rowStart = FloatArray(rowCount)
        val height = layout.height
        private val rowBottom = IntArray(rowCount) { layout.getLineBottom(it) }

        val words: List<WordTrace.Word>

        init {
            for (row in 1 until rowCount) rowStart[row] = rowStart[row - 1] + rowWidth[row - 1]

            val text = layout.text.toString()
            val shift = text.length - text.trimStart().length // the words are located in the text of the line, which doesn't start with whitespace

            words = WORD.findAll(text).map { match ->
                val start = match.range.first
                val row = layout.getLineForOffset(start)
                val position = rowStart[row] + layout.getPrimaryHorizontal(start) - rowLeft[row]

                WordTrace.Word(start - shift, FloatArray(match.value.length + 1) { position + layout.paint.measureText(text, start, start + it) })
            }.toList()
        }

        /** How far along the line the given point is (in the coordinates of the layout) */
        fun positionOf(x: Float, y: Float): Float {
            val row = rowAt(y)
            return rowStart[row] + (x - rowLeft[row]).coerceIn(0f, rowWidth[row])
        }

        fun rowAt(y: Float): Int {
            var row = 0
            while (row < rowCount - 1 && y >= rowBottom[row]) row++
            return row
        }

        private companion object {
            val WORD = Regex("""\S+""")
        }
    }

    /**
     * The word sync gesture: the finger goes down on a word when it starts, and follows the singing along the line until it's lifted.
     * Where the finger is up/down doesn't matter once it's tracing (so it can get out of the way of the text).
     * Moving up/down right away is still a scroll.
     * @return whether the event was used up (otherwise, it goes on to the regular handling)
     */
    private fun handleWordTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                clearWordTouch()

                val line = getLineAt(event.y)
                val layout = (entries.getOrNull(line) as? LrcEntryLine)?.getStaticLayout() ?: return false
                val geometry = LineGeometry(layout)

                // is there a word under the finger?
                val slack = dividerHeight / 2
                val x = event.x - lrcPadding
                val y = event.y - (offset + centers[line] - layout.height / 2f)
                if (y < -slack || y > layout.height + slack) return false

                val position = geometry.positionOf(x, y)
                val word = geometry.words.firstOrNull { position >= it.left - slack && position <= it.right + slack } ?: return false
                val row = geometry.rowAt(y)
                if (x < geometry.rowLeft[row] - slack || x > geometry.rowLeft[row] + geometry.rowWidth[row] + slack) return false // off the text

                traceLine = line
                traceGeometry = geometry
                traceFrom = word.left
                trace = WordTrace(position.coerceIn(word.left, word.right), positionProvider?.invoke() ?: currentPlayTime)
                touchDownX = event.x
                touchDownY = event.y
                wordTouch = WORD_TOUCH_PENDING

                postDelayed(startTracing, WORD_TRACE_DELAY)
                invalidate()
                return false // it may still turn out to be a scroll
            }

            MotionEvent.ACTION_MOVE -> {
                if (wordTouch == WORD_TOUCH_PENDING) {
                    val dx = abs(event.x - touchDownX)
                    val dy = abs(event.y - touchDownY)

                    if (dy > touchSlop && dy >= dx) {
                        removeCallbacks(startTracing)
                        wordTouch = WORD_TOUCH_SCROLLING
                        invalidate()

                    } else if (dx > touchSlop) {
                        removeCallbacks(startTracing)
                        wordTouch = WORD_TOUCH_TRACING
                        cancelGestureDetector()
                    }
                }
                if (wordTouch != WORD_TOUCH_PENDING && wordTouch != WORD_TOUCH_TRACING) return false

                followFinger(event)
                if (wordTouch == WORD_TOUCH_PENDING) return false

                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_UP -> {
                val state = wordTouch
                if (state != WORD_TOUCH_PENDING && state != WORD_TOUCH_TRACING) {
                    clearWordTouch()
                    return false
                }

                // (a quick tap times the word that was tapped: it's sung for as long as the finger was down)
                if (state == WORD_TOUCH_PENDING) cancelGestureDetector()
                followFinger(event)

                val ranges = trace?.finish(positionProvider?.invoke() ?: currentPlayTime, traceGeometry?.words ?: emptyList())
                if (!ranges.isNullOrEmpty()) applyTrace(traceLine, ranges)

                clearWordTouch()
                isTouching = false
                isDragging = false
                return true
            }

            MotionEvent.ACTION_CANCEL -> clearWordTouch()
        }
        return false
    }

    private fun followFinger(event: MotionEvent) {
        val geometry = traceGeometry ?: return
        val trace = trace ?: return

        val y = event.y - (offset + centers[traceLine] - geometry.height / 2f)
        val before = trace.frontier

        // in a line that's in one row, only how far to the right the finger is matters
        trace.moveTo(geometry.positionOf(event.x - lrcPadding, if (geometry.rowCount == 1) 0f else y), positionProvider?.invoke() ?: currentPlayTime)
        if (trace.frontier != before) invalidate()
    }

    private fun clearWordTouch() {
        removeCallbacks(startTracing)
        if (wordTouch != WORD_TOUCH_NONE || traceLine != -1) invalidate()

        wordTouch = WORD_TOUCH_NONE
        traceLine = -1
        trace = null
        traceGeometry = null
    }

    // the finger is busy with something else now
    private fun cancelGestureDetector() {
        val cancel = MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        gestureDetector.onTouchEvent(cancel)
        cancel.recycle()
        clearHighlight()
    }

    private fun getSegmentedLine(index: Int): SegmentedLine? {
        segmentedLines[index]?.let { return it }

        val entry = entries.getOrNull(index) as? LrcEntryLine ?: return null
        return SegmentedLine.of(entry).also { segmentedLines[index] = it }
    }

    // times the words of a line the way they were traced
    private fun applyTrace(index: Int, ranges: List<SegmentedLine.TimedRange>) {
        val entry = entries.getOrNull(index) as? LrcEntryLine ?: return
        val line = getSegmentedLine(index)?.withTimedRanges(ranges) ?: return
        if (line.segments.isEmpty()) return

        // the line starts when its first word does
        val isTimed = timedLines.getOrElse(index) { false }
        val time = if (ranges.first().start == 0 || !isTimed) ranges.first().startTime else entry.getTime()

        replaceEntry(index, line.toEntry(time))
        segmentedLines[index] = line
        if (index < timedLines.size) {
            timedLines[index] = true
            earlyBy[index] = 0
        }

        syncedLines.add(index)
        isSyncDirty = true
        playingLine = findPlayingSyncLine(currentPlayTime)
        invalidate()
        onSyncChanged?.invoke(true)
    }

    // endregion

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            offset = scroller.currY.toFloat()
            invalidate()
        }

        if (isFling && scroller.isFinished) {
            isFling = false
            if (!isTouching) scheduleAutoScroll()
        }
    }

    private fun scheduleAutoScroll() {
        removeCallbacks(resumeAutoScrollRunnable)
        if (!isSyncMode) postDelayed(resumeAutoScrollRunnable, RESUME_AUTO_SCROLL_DELAY)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(resumeAutoScrollRunnable)
        scrollAnimator?.cancel()
        flashAnimator?.cancel()
        scroller.forceFinished(true)
        super.onDetachedFromWindow()
    }

    private fun reset() {
        scrollAnimator?.cancel()
        scroller.forceFinished(true)
        removeCallbacks(resumeAutoScrollRunnable)
        clearHighlight()

        isUserScrolling = false
        isTouching = false
        isDragging = false
        isFling = false
        isTextMode = false
        isSyncMode = false
        syncedLines.clear()
        lastSyncedLine = -1
        timedLines = BooleanArray(0)
        earlyBy = LongArray(0)
        isSyncDirty = false
        playingLine = -1
        totalShift = 0
        segmentedLines.clear()
        highlightPartsLine = -1
        clearWordTouch()

        entries = ArrayList()
        centers = FloatArray(0)
        offset = 0f
        currentLine = 0
    }

    private fun smoothScrollTo(line: Int, duration: Long = animationDuration) {
        animateOffsetTo(getLineOffset(line), duration)
    }

    private fun animateOffsetTo(target: Float, duration: Long) {
        scrollAnimator?.cancel() // otherwise, they'd fight over the offset

        if (duration <= 0 || !isShown || abs(target - offset) < 1f) {
            offset = target
            invalidate()
            return
        }

        scrollAnimator = ValueAnimator.ofFloat(offset, target).apply {
            this.duration = duration
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animation ->
                offset = animation.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    // the last line that starts at or before the given time (the first line, if there's no such line)
    private fun findShowLine(time: Long): Int {
        var left = 0
        var right = entries.size - 1
        var result = 0

        while (left <= right) {
            val middle = (left + right) / 2
            if (entries[middle].getTime() <= time) {
                result = middle
                left = middle + 1
            } else {
                right = middle - 1
            }
        }
        return result
    }

    // the offset at which the given line is in the middle of the view
    private fun getLineOffset(line: Int): Float {
        if (line < 0 || line >= centers.size) return height / 2f
        return height / 2f - centers[line]
    }

    private fun getLrcWidth(): Float = width - lrcPadding * 2

    private fun getTimeLabelHeight(): Float = timePaint.descent() - timePaint.ascent() + 2 * density

    // the line at the given y coordinate of the view (-1 if there isn't any)
    private fun getLineAt(y: Float): Int {
        if (centers.size != entries.size) return -1

        // a line's touch area extends half way to its neighbours, so there are no dead zones between lines
        val slack = dividerHeight / 2 + if (isSyncMode) getTimeLabelHeight() / 2 else 0f

        for (i in entries.indices) {
            val center = offset + centers[i]
            if (abs(y - center) <= entries[i].getHeight() / 2f + slack) return i
        }
        return -1
    }

    private fun calculateTextScrollOffset(time: Long): Float {
        val start = height / 3f // the text starts off a third of the way down

        if (trackDuration <= 0 || entries.isEmpty() || centers.isEmpty()) return start

        // Only scroll if content is larger than view height
        val contentHeight = centers.last() + (entries.first().getHeight() + entries.last().getHeight()) / 2f
        if (contentHeight <= height) return start

        // from showing the first lines to showing the last lines over the course of the track
        val progress = (time.toFloat() / trackDuration.toFloat()).coerceIn(0f, 1f)
        return start - progress * (contentHeight - start)
    }

    // region sync mode

    /**
     * Lists the given lines for syncing: tapping a line sets its timestamp to the playback position
     * @param timed whether the lines have times already (as opposed to plain text that's about to get them)
     */
    fun enterSyncMode(lines: List<LrcEntryLine>, timed: Boolean) {
        val time = currentPlayTime
        reset()

        entries = ArrayList<LrcEntry>(lines)
        timedLines = BooleanArray(lines.size) { timed }
        earlyBy = LongArray(lines.size)
        isSyncMode = true
        currentPlayTime = time

        playingLine = findPlayingSyncLine(time)
        currentLine = playingLine.coerceAtLeast(0) // lyrics that were never synced start at the top

        layoutEntries()
        jumpToTime()
    }

    // the times aren't necessarily in order while they're being worked on, so it's the latest one that's not in the future
    private fun findPlayingSyncLine(time: Long): Int {
        var line = -1
        var lineTime = -1L

        for (i in entries.indices) {
            if (!timedLines.getOrElse(i) { false }) continue

            val entryTime = entries[i].getTime()
            if (entryTime in lineTime..time) {
                line = i
                lineTime = entryTime
            }
        }
        return line
    }

    // keeps the playing line in sight, without moving things around every time the line changes (lines are tap targets here)
    private fun followPlayingLine() {
        if (playingLine == -1 || isUserScrolling || isTouching || height == 0) return

        val y = offset + centers[playingLine]
        if (y < height * 0.2f || y > height * 0.6f) smoothScrollTo(playingLine, SYNC_SCROLL_DURATION)
    }

    private fun replaceEntry(index: Int, entry: LrcEntryLine) {
        initEntry(entry, getLrcWidth().toInt())
        entries[index] = entry
        segmentedLines.remove(index)
    }

    // moves a line (that has a time) in time
    private fun shiftEntry(index: Int, delta: Long) {
        if (delta == 0L || !timedLines.getOrElse(index) { false }) return

        val entry = entries[index] as? LrcEntryLine ?: return

        // a line can't start before the track does...but it's not forgotten where it'd be, so that moving back and forth doesn't change anything
        val target = entry.getTime() - earlyBy[index] + delta
        val time = target.coerceAtLeast(0)
        earlyBy[index] = time - target

        if (time != entry.getTime()) replaceEntry(index, entry.withTime(time))
    }

    private fun assignTimestampToLine(lineIndex: Int, time: Long) {
        val entry = entries.getOrNull(lineIndex) as? LrcEntryLine ?: return

        val newTime = time / SYNC_TIME_PRECISION * SYNC_TIME_PRECISION
        val delta = newTime - entry.getTime()
        val wasTimed = timedLines.getOrElse(lineIndex) { false }

        replaceEntry(lineIndex, entry.withTime(newTime))
        if (lineIndex < timedLines.size) {
            timedLines[lineIndex] = true
            earlyBy[lineIndex] = 0
        }

        // what follows was off by as much as this line was
        if (rippleEnabled && wasTimed) {
            for (i in lineIndex + 1 until entries.size) shiftEntry(i, delta)
        }

        syncedLines.add(lineIndex)
        lastSyncedLine = lineIndex
        currentLine = lineIndex
        playingLine = lineIndex
        isSyncDirty = true

        // the tapped line goes to the middle, which leaves the next one right below it
        isUserScrolling = false
        smoothScrollTo(lineIndex, SYNC_SCROLL_DURATION)

        onSyncChanged?.invoke(true)
    }

    /**
     * Moves all the lines (that have times) by the given amount
     * @return false if there's nothing to move
     */
    fun shiftAll(delta: Long): Boolean {
        if (!isSyncMode || delta == 0L || !hasTimedLines()) return false

        for (i in entries.indices) shiftEntry(i, delta)

        totalShift += delta
        isSyncDirty = true
        playingLine = findPlayingSyncLine(currentPlayTime)
        invalidate()

        onSyncChanged?.invoke(true)
        return true
    }

    /** The lines of sync mode, with whatever timestamps they were given */
    fun getSyncLines(): List<LrcEntryLine> = entries.filterIsInstance<LrcEntryLine>()

    /** Whether the lines of sync mode have times (some of them, at least) */
    fun hasTimedLines(): Boolean = timedLines.any { it }

    fun hasUnsavedChanges(): Boolean = isSyncMode && isSyncDirty

    // endregion

    // region tap feedback

    private fun showImmediateHighlight(lineIndex: Int) {
        if (lineIndex < 0 || lineIndex >= entries.size) return

        // Cancel any existing flash animation
        flashAnimator?.cancel()

        flashLineIndex = lineIndex
        flashAlpha = 1f // Show immediately at full opacity
        invalidate()
    }

    private fun fadeOutHighlight() {
        if (flashLineIndex == -1 || flashAnimator?.isRunning == true) return

        flashAnimator = ValueAnimator.ofFloat(flashAlpha, 0f).apply {
            duration = 200L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animation ->
                flashAlpha = animation.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    flashLineIndex = -1
                    flashAlpha = 0f
                    invalidate()
                }
            })
            start()
        }
    }

    private fun clearHighlight() {
        flashAnimator?.cancel()
        flashLineIndex = -1
        flashAlpha = 0f
    }

    // endregion
}
