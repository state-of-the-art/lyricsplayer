package mohsen.muhammad.minimalist.app.lyrics

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.AsyncTask
import android.os.Looper
import android.text.Layout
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
import java.io.File

/**
 * Synchronized lyrics view component
 * Adapted from RetroMusicPlayer for minimalist music player
 */
class LrcView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        private const val TIMELINE_KEEP_TIME = 4 * DateUtils.SECOND_IN_MILLIS
        private const val TXT_TEXT_SIZE_FACTOR = 0.7f // TXT mode uses 70% of normal text size
    }

    private val lrcEntryList = mutableListOf<LrcEntryBase>()
    private val lrcPaint = TextPaint()
    private val timePaint = TextPaint()
    private val waitPaint = TextPaint()
    private val progressPaint = Paint()
    private val progressBackgroundPaint = Paint()
    private val countdownPaint = TextPaint()
    private var timeFontMetrics: Paint.FontMetrics? = null
    private var playDrawable: Drawable? = null
    private var dividerHeight = 0f
    private var animationDuration = 0L
    private var normalTextColor = 0
    private var normalTextSize = 0f
    private var currentTextColor = 0
    private var currentTextSize = 0f
    private var timelineTextColor = 0
    private var timelineColor = 0
    private var timeTextColor = 0
    private var drawableWidth = 0
    private var timeTextWidth = 0
    private var defaultLabel = ""
    private var lrcPadding = 0f
    private var onPlayClickListener: OnPlayClickListener? = null
    private var animator: ValueAnimator? = null
    private var gestureDetector: GestureDetector? = null
    private var scroller: Scroller? = null
    private var offset = 0f
    private var currentLine = 0
    private var flag: Any? = null
    private var isShowTimeline = false
    private var isTouching = false
    private var isFling = false
    private var textGravity = 0
    private var currentPlayTime = 0L
    private var lyricsSettings: LyricsSettings? = null
    private var isTextMode = false
    private var totalLinesCount = 0
    private var trackDuration = 0L
    private var lyricsTypeIndicator = ""

    private val hideTimelineRunnable = Runnable {
        if (hasLrc() && isShowTimeline && !isTextMode) {
            // Only use smoothScrollTo for LRC mode
            isShowTimeline = false
            smoothScrollTo(currentLine)
        }
    }

    private val simpleOnGestureListener = object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            if (hasLrc() && onPlayClickListener != null) {
                // Only enable touch interactions for LRC mode
                scroller?.forceFinished(true)
                removeCallbacks(hideTimelineRunnable)
                isTouching = true
                isShowTimeline = true
                invalidate()
                return true
            }
            return super.onDown(e)
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (hasLrc()) {
                // Only allow manual scrolling for LRC mode
                this@LrcView.offset -= distanceY
                this@LrcView.offset = Math.min(this@LrcView.offset, getOffset(0))
                this@LrcView.offset = Math.max(this@LrcView.offset, getOffset(lrcEntryList.size - 1))
                invalidate()
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            return super.onScroll(e1, e2, distanceX, distanceY)
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (hasLrc()) {
                // Only allow fling gestures for LRC mode
                scroller?.fling(
                    0, offset.toInt(), 0, velocityY.toInt(),
                    0, 0,
                    getOffset(lrcEntryList.size - 1).toInt(),
                    getOffset(0).toInt()
                )
                isFling = true
                invalidate()
                return true
            }
            return super.onFling(e1, e2, velocityX, velocityY)
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (hasLrc() && onPlayClickListener != null && !isTextMode) {
                // Only allow tap-to-seek for LRC mode, not TXT mode
                val y = e.y - offset
                val tappedLine = getTappedLine(y)
                if (tappedLine >= 0 && tappedLine < lrcEntryList.size) {
                    val tappedEntry = lrcEntryList[tappedLine]
                    val tappedLineTime = if (tappedEntry.isWaitEntry()) {
                        (tappedEntry as WaitEntry).getEndTime() // Jump to end of wait
                    } else {
                        tappedEntry.getTime()
                    }
                    if (onPlayClickListener?.onPlayClick(tappedLineTime) == true) {
                        isShowTimeline = false
                        removeCallbacks(hideTimelineRunnable)
                        currentLine = tappedLine
                        smoothScrollTo(currentLine)
                        invalidate()
                        return true
                    }
                }
            }
            return super.onSingleTapConfirmed(e)
        }
    }

    init {
        init(attrs)
    }

    private fun init(attrs: AttributeSet?) {
        // Default values
        val defaultTextSize = resources.getDimension(R.dimen.textLarge) // Use app's standard text size
        val defaultDividerHeight = resources.getDimension(R.dimen.spacingLarge)
        val defaultAnimationDuration = 1000L
        val defaultNormalTextColor = ContextCompat.getColor(context, R.color.explorerForegroundLight)
        val defaultCurrentTextColor = ContextCompat.getColor(context, R.color.mainForegroundLrc)
        val defaultTimelineTextColor = ContextCompat.getColor(context, R.color.mainForeground)
        val defaultTimelineColor = ContextCompat.getColor(context, R.color.mainForeground)
        val defaultTimeTextColor = ContextCompat.getColor(context, R.color.mainForeground)
        val defaultLabel = context.getString(R.string.no_lyrics_found)
        val defaultPadding = resources.getDimension(R.dimen.spacingMedium)
        val defaultTimelineHeight = resources.getDimension(R.dimen.chapterIndicatorHeight)
        val defaultTimeTextSize = resources.getDimension(R.dimen.textMedium)
        val defaultDrawableWidth = resources.getDimension(R.dimen.spacingXLarge).toInt()
        val defaultTimeWidth = (resources.getDimension(R.dimen.spacingXXXLarge) * 1.5f).toInt()

        // Read attributes
        if (attrs != null) {
            val typedArray = context.obtainStyledAttributes(attrs, R.styleable.LrcView)
            
            currentTextSize = typedArray.getDimension(R.styleable.LrcView_lrcTextSize, defaultTextSize)
            normalTextSize = typedArray.getDimension(R.styleable.LrcView_lrcNormalTextSize, currentTextSize)
            dividerHeight = typedArray.getDimension(R.styleable.LrcView_lrcDividerHeight, defaultDividerHeight)
            animationDuration = typedArray.getInteger(R.styleable.LrcView_lrcAnimationDuration, defaultAnimationDuration.toInt()).toLong()
            normalTextColor = typedArray.getColor(R.styleable.LrcView_lrcNormalTextColor, defaultNormalTextColor)
            currentTextColor = typedArray.getColor(R.styleable.LrcView_lrcCurrentTextColor, defaultCurrentTextColor)
            timelineTextColor = typedArray.getColor(R.styleable.LrcView_lrcTimelineTextColor, defaultTimelineTextColor)
            timelineColor = typedArray.getColor(R.styleable.LrcView_lrcTimelineColor, defaultTimelineColor)
            timeTextColor = typedArray.getColor(R.styleable.LrcView_lrcTimeTextColor, defaultTimeTextColor)
            this.defaultLabel = typedArray.getString(R.styleable.LrcView_lrcLabel) ?: defaultLabel
            lrcPadding = typedArray.getDimension(R.styleable.LrcView_lrcPadding, defaultPadding)
            
            val gravity = typedArray.getInt(R.styleable.LrcView_lrcTextGravity, 0)
            textGravity = when (gravity) {
                1 -> LrcEntry.GRAVITY_LEFT
                2 -> LrcEntry.GRAVITY_RIGHT
                else -> LrcEntry.GRAVITY_CENTER
            }
            
            val timelineHeight = typedArray.getDimension(R.styleable.LrcView_lrcTimelineHeight, defaultTimelineHeight)
            val timeTextSize = typedArray.getDimension(R.styleable.LrcView_lrcTimeTextSize, defaultTimeTextSize)
            
            playDrawable = typedArray.getDrawable(R.styleable.LrcView_lrcPlayDrawable) 
                ?: ContextCompat.getDrawable(context, R.drawable.ic_play_arrow_24dp)
            
            drawableWidth = defaultDrawableWidth
            timeTextWidth = defaultTimeWidth
            
            typedArray.recycle()
            
            // Set up paints with the loaded values
            setupPaints(timelineHeight, timeTextSize)
        } else {
            // Fallback to defaults if no attributes
            currentTextSize = defaultTextSize
            normalTextSize = defaultTextSize
            dividerHeight = defaultDividerHeight
            animationDuration = defaultAnimationDuration
            normalTextColor = defaultNormalTextColor
            currentTextColor = defaultCurrentTextColor
            timelineTextColor = defaultTimelineTextColor
            timelineColor = defaultTimelineColor
            timeTextColor = defaultTimeTextColor
            this.defaultLabel = defaultLabel
            lrcPadding = defaultPadding
            textGravity = LrcEntry.GRAVITY_CENTER

            val timelineHeight = defaultTimelineHeight
            val timeTextSize = defaultTimeTextSize
            playDrawable = ContextCompat.getDrawable(context, R.drawable.ic_play_arrow_24dp)
            drawableWidth = defaultDrawableWidth
            timeTextWidth = defaultTimeWidth
            
            // Set up paints with the default values
            setupPaints(timelineHeight, timeTextSize)
        }
    }
    
    private fun setupPaints(timelineHeight: Float, timeTextSize: Float) {
        lrcPaint.isAntiAlias = true
        lrcPaint.textSize = currentTextSize
        lrcPaint.textAlign = Paint.Align.LEFT

        timePaint.isAntiAlias = true
        timePaint.textSize = timeTextSize
        timePaint.textAlign = Paint.Align.CENTER
        timePaint.strokeWidth = timelineHeight
        timePaint.strokeCap = Paint.Cap.ROUND
        timeFontMetrics = timePaint.fontMetrics
        
        // Setup wait indicator paints
        waitPaint.isAntiAlias = true
        waitPaint.textSize = normalTextSize * 0.8f
        waitPaint.textAlign = Paint.Align.CENTER
        waitPaint.color = normalTextColor
        
        progressPaint.isAntiAlias = true
        progressPaint.color = currentTextColor
        progressPaint.style = Paint.Style.FILL
        
        progressBackgroundPaint.isAntiAlias = true
        progressBackgroundPaint.color = normalTextColor
        progressBackgroundPaint.alpha = 60 // 25% opacity
        progressBackgroundPaint.style = Paint.Style.FILL
        
        countdownPaint.isAntiAlias = true
        countdownPaint.textSize = normalTextSize * 1.2f
        countdownPaint.textAlign = Paint.Align.CENTER
        countdownPaint.color = currentTextColor
        countdownPaint.typeface = android.graphics.Typeface.DEFAULT_BOLD

        gestureDetector = GestureDetector(context, simpleOnGestureListener)
        try {
            // Try to disable long press if the method is available
            gestureDetector?.setIsLongpressEnabled(false)
        } catch (e: Exception) {
            // Ignore if method is not available in this Android version
        }
        scroller = Scroller(context)
    }

    fun setCurrentColor(currentColor: Int) {
        currentTextColor = currentColor
        postInvalidate()
    }

    fun setTimelineTextColor(timelineTextColor: Int) {
        this.timelineTextColor = timelineTextColor
        postInvalidate()
    }

    fun setTimelineColor(timelineColor: Int) {
        this.timelineColor = timelineColor
        postInvalidate()
    }

    fun setTimeTextColor(timeTextColor: Int) {
        this.timeTextColor = timeTextColor
        postInvalidate()
    }

    fun setDraggable(draggable: Boolean, onPlayClickListener: OnPlayClickListener?) {
        if (draggable) {
            require(onPlayClickListener != null) { "if draggable == true, onPlayClickListener must not be null" }
            this.onPlayClickListener = onPlayClickListener
        } else {
            this.onPlayClickListener = null
        }
    }

    fun setLyricsSettings(settings: LyricsSettings) {
        this.lyricsSettings = settings
        postInvalidate()
    }

    fun setLabel(label: String) {
        runOnUi {
            defaultLabel = label
            invalidate()
        }
    }

    fun loadLrc(lrcFile: File) {
        runOnUi {
            reset()

            val flag = "file://${lrcFile.absolutePath}"
            setFlag(flag)

            @Suppress("DEPRECATION")
            object : AsyncTask<File, Int, List<LrcEntryBase>?>() {
                override fun doInBackground(vararg params: File): List<LrcEntryBase>? {
                    return LrcUtils.parseLrc(params[0])
                }

                override fun onPostExecute(lrcEntries: List<LrcEntryBase>?) {
                    if (getFlag() == flag) {
                        onLrcLoaded(lrcEntries)
                        setFlag(null)
                    }
                }
            }.execute(lrcFile)
        }
    }

    fun hasLrc(): Boolean = lrcEntryList.isNotEmpty()

    fun updateTime(time: Long) {
        runOnUi {
            currentPlayTime = time
            if (!hasLrc()) {
                return@runOnUi
            }
            
            // Use TXT mode scrolling logic if in text mode
            if (isTextMode) {
                // Calculate scroll offset based on track progress (not line-based)
                val scrollOffset = calculateTextScrollOffset(time)
                if (kotlin.math.abs(scrollOffset - offset) > 1f) { // Only update if significant change
                    offset = scrollOffset
                    invalidate()
                }
                return@runOnUi
            }

            val line = findShowLine(time)
            if (line != currentLine) {
                currentLine = line
                if (!isShowTimeline) {
                    smoothScrollTo(line)
                } else {
                    invalidate()
                }
            } else {
                // Still need to invalidate for wait entry progress updates
                invalidate()
            }
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) {
            initPlayDrawable()
            initEntryList()
            if (hasLrc() && !isTextMode) {
                // Only use smoothScrollTo for LRC mode, not TXT mode
                smoothScrollTo(currentLine, 0L)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val centerY = height / 2

        if (!hasLrc()) {
            lrcPaint.color = currentTextColor
            val staticLayout = StaticLayout(
                defaultLabel, lrcPaint, getLrcWidth().toInt(),
                Layout.Alignment.ALIGN_CENTER, 1f, 0f, false
            )
            drawText(canvas, staticLayout, centerY.toFloat())
            return
        }

        // Draw lyrics content with offset
        canvas.save()
        canvas.translate(0f, offset)

        var y = 0f
        for (i in lrcEntryList.indices) {
            if (i > 0) {
                y += ((lrcEntryList[i - 1].getHeight() + lrcEntryList[i].getHeight()) shr 1) + dividerHeight
            }
            
            val entry = lrcEntryList[i]
            
            if (entry.isWaitEntry()) {
                drawWaitEntry(canvas, entry as WaitEntry, y)
            } else if (entry is TxtEntry) {
                drawTxtEntry(canvas, entry, i, y)
            } else {
                drawLrcEntry(canvas, entry as LrcEntry, i, y)
            }
        }
        
        canvas.restore()

        // Draw lyrics type indicator in top right corner AFTER restoring canvas (fixed position)
        if (lyricsTypeIndicator.isNotEmpty()) {
            drawLyricsTypeIndicator(canvas)
        }
    }

    private fun drawLrcEntry(canvas: Canvas, entry: LrcEntry, index: Int, y: Float) {
        // Use full normal text size for LRC mode (timestamped lyrics)
        lrcPaint.textSize = normalTextSize

        // Handle EnhancedLrcEntry with party colors and word highlighting
        if (entry is EnhancedLrcEntry) {
            drawEnhancedLrcEntry(canvas, entry, index, y)
        } else {
            // Handle regular LrcEntry
            lrcPaint.color = if (index <= currentLine) currentTextColor else normalTextColor

            entry.getStaticLayout()?.let { staticLayout ->
                drawText(canvas, staticLayout, y)
            }
        }
    }

    private fun drawEnhancedLrcEntry(canvas: Canvas, entry: EnhancedLrcEntry, index: Int, y: Float) {
        val isCurrentLine = index == currentLine
        val settings = lyricsSettings
        val usePartyColors = settings?.partyColorsEnabled ?: true
        val partyColor = entry.getPartyColor()

        // Use party color if available and enabled, otherwise use default colors
        val textColor = if (usePartyColors && partyColor != 0xFFFFFFFF.toInt()) {
            if (isCurrentLine) partyColor else partyColor and 0x7FFFFFFF // Make non-current lines semi-transparent
        } else {
            if (isCurrentLine) currentTextColor else normalTextColor
        }

        lrcPaint.color = textColor

        if (entry.hasWordTiming() && (settings?.wordHighlightingEnabled ?: true)) {
            // Draw word-level highlighting
            drawWordLevelHighlighting(canvas, entry, index, y, textColor)
        } else {
            // Draw regular text with party color
            entry.getStaticLayout()?.let { staticLayout ->
                drawText(canvas, staticLayout, y)
            }
        }
    }

    private fun drawWordLevelHighlighting(canvas: Canvas, entry: EnhancedLrcEntry, index: Int, y: Float, textColor: Int) {
        val isCurrentLine = index == currentLine
        val settings = lyricsSettings

        // Always draw the base text first using StaticLayout for proper wrapping and centering
        entry.getStaticLayout()?.let { staticLayout ->
            drawText(canvas, staticLayout, y)
        }

        // Use word highlighting for current line if word timing is available
        if (isCurrentLine && entry.hasWordTiming() && (settings?.wordHighlightingEnabled ?: true)) {
            // Create highlight paint for word highlighting
            val highlightPaint = Paint().apply {
                color = currentTextColor
                alpha = settings?.getHighlightAlpha() ?: 100
                style = Paint.Style.FILL
            }

            // Draw word highlighting with configurable animation on top of the base text
            val animateFill = settings?.wordHighlightAnimationEnabled ?: true
            entry.drawWordHighlighting(
                canvas = canvas,
                currentTime = currentPlayTime,
                baseX = lrcPadding,
                baseY = y,
                highlightPaint = highlightPaint,
                textPaint = lrcPaint,
                animateFill = animateFill
            )
        }
    }
    
    private fun drawTxtEntry(canvas: Canvas, entry: TxtEntry, index: Int, y: Float) {
        // Use significantly smaller text size for TXT mode (non-timestamped lyrics)
        lrcPaint.textSize = normalTextSize * TXT_TEXT_SIZE_FACTOR
        
        // For text mode, use consistent color for all lines (no current line highlighting)
        lrcPaint.color = normalTextColor

        entry.getStaticLayout()?.let { staticLayout ->
            drawText(canvas, staticLayout, y)
        }
    }
    
    private fun drawLyricsTypeIndicator(canvas: Canvas) {
        // Set up paint for the indicator
        val indicatorPaint = TextPaint().apply {
            isAntiAlias = true
            textSize = normalTextSize * 0.7f
            textAlign = Paint.Align.RIGHT
            color = normalTextColor
            alpha = 180 // Semi-transparent
        }
        
        // Calculate position in top right corner
        val padding = lrcPadding
        val x = width - padding
        val y = padding + indicatorPaint.textSize
        
        // Draw the indicator
        canvas.drawText(lyricsTypeIndicator, x, y, indicatorPaint)
    }
    
    private fun drawWaitEntry(canvas: Canvas, waitEntry: WaitEntry, y: Float) {
        val isActive = waitEntry.isActive(currentPlayTime)
        val progress = waitEntry.getProgress(currentPlayTime)
        val remainingTime = waitEntry.getRemainingTime(currentPlayTime)
        
        // Draw wait text
        waitPaint.color = if (isActive) currentTextColor else normalTextColor
        waitEntry.getStaticLayout()?.let { staticLayout ->
            drawText(canvas, staticLayout, y - 30) // Offset up for progress bar space
        }
        
        if (isActive || progress > 0) {
            // Progress bar dimensions
            val progressBarWidth = getLrcWidth() - (lrcPadding * 2)
            val progressBarHeight = 8f
            val progressBarY = y + 10f
            val progressBarLeft = lrcPadding
            val progressBarRight = progressBarLeft + progressBarWidth
            
            // Draw progress bar background
            canvas.drawRoundRect(
                progressBarLeft,
                progressBarY - progressBarHeight / 2,
                progressBarRight,
                progressBarY + progressBarHeight / 2,
                progressBarHeight / 2,
                progressBarHeight / 2,
                progressBackgroundPaint
            )
            
            // Draw progress bar fill
            val fillWidth = progressBarWidth * progress
            if (fillWidth > 0) {
                canvas.drawRoundRect(
                    progressBarLeft,
                    progressBarY - progressBarHeight / 2,
                    progressBarLeft + fillWidth,
                    progressBarY + progressBarHeight / 2,
                    progressBarHeight / 2,
                    progressBarHeight / 2,
                    progressPaint
                )
            }
            
            // Draw vertical end line
            val endLineX = progressBarRight
            canvas.drawLine(
                endLineX,
                progressBarY - progressBarHeight * 2,
                endLineX,
                progressBarY + progressBarHeight * 2,
                progressPaint
            )
            
            // Draw countdown if active
            if (isActive && remainingTime > 0) {
                val countdownText = LrcUtils.formatCountdown(remainingTime)
                val countdownY = y + 45f
                canvas.drawText(
                    countdownText,
                    progressBarLeft + progressBarWidth / 2,
                    countdownY,
                    countdownPaint
                )
            }
        }
    }

    private fun drawText(canvas: Canvas, staticLayout: StaticLayout, y: Float) {
        canvas.save()
        canvas.translate(lrcPadding, y - (staticLayout.height shr 1))
        staticLayout.draw(canvas)
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP || event.action == MotionEvent.ACTION_CANCEL) {
            isTouching = false
            if (hasLrc() && !isFling) {
                postDelayed(hideTimelineRunnable, TIMELINE_KEEP_TIME)
            }
        }
        return gestureDetector?.onTouchEvent(event) ?: false
    }

    override fun computeScroll() {
        if (scroller?.computeScrollOffset() == true) {
            offset = scroller?.currY?.toFloat() ?: 0f
            invalidate()
        }

        if (isFling && scroller?.isFinished == true) {
            isFling = false
            if (hasLrc() && !isTouching) {
                postDelayed(hideTimelineRunnable, TIMELINE_KEEP_TIME)
            }
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(hideTimelineRunnable)
        super.onDetachedFromWindow()
    }

    private fun onLrcLoaded(entryList: List<LrcEntryBase>?) {
        if (!entryList.isNullOrEmpty()) {
            lrcEntryList.addAll(entryList)
            
            // Check if this is text mode (TxtEntry entries)
            isTextMode = entryList.firstOrNull() is TxtEntry
            
            if (isTextMode) {
                totalLinesCount = entryList.size
                lyricsTypeIndicator = "TXT"
                android.util.Log.d("LrcView", "Text mode detected: totalLines=$totalLinesCount")
            } else {
                lyricsTypeIndicator = "LRC"
                isTextMode = false
                android.util.Log.d("LrcView", "LRC mode detected")
            }
        }
        lrcEntryList.sort()
        initEntryList()
        invalidate()
    }

    private fun initPlayDrawable() {
        val l = (timeTextWidth - drawableWidth) / 2
        val t = height / 2 - drawableWidth / 2
        val r = l + drawableWidth
        val b = t + drawableWidth
        playDrawable?.setBounds(l, t, r, b)
    }

    private fun initEntryList() {
        if (!hasLrc() || width == 0) {
            return
        }

        // Ensure paint is at normal text size before initialization
        lrcPaint.textSize = normalTextSize

        for (lrcEntry in lrcEntryList) {
            // Use smaller text size for TxtEntry initialization
            if (lrcEntry is TxtEntry) {
                val originalSize = lrcPaint.textSize
                lrcPaint.textSize = normalTextSize * TXT_TEXT_SIZE_FACTOR // Same size as in drawTxtEntry
                lrcEntry.init(lrcPaint, getLrcWidth().toInt(), textGravity)
                lrcPaint.textSize = originalSize // Restore original size
                android.util.Log.d("LrcView", "initEntryList: TxtEntry initialized with size ${normalTextSize * TXT_TEXT_SIZE_FACTOR}")
            } else {
                // Ensure we're using normal size for LRC entries
                lrcPaint.textSize = normalTextSize
                lrcEntry.init(lrcPaint, getLrcWidth().toInt(), textGravity)
                android.util.Log.d("LrcView", "initEntryList: LrcEntry initialized with size $normalTextSize")
            }
        }

        offset = (height / 2).toFloat()
    }

    private fun reset() {
        endAnimation()
        scroller?.forceFinished(true)
        isShowTimeline = false
        isTouching = false
        isFling = false
        removeCallbacks(hideTimelineRunnable)
        lrcEntryList.clear()
        offset = 0f
        currentLine = 0
        isTextMode = false
        totalLinesCount = 0
        lyricsTypeIndicator = ""
        
        // Reset paint text size to ensure proper rendering for next lyrics
        lrcPaint.textSize = normalTextSize
        android.util.Log.d("LrcView", "reset: textSize reset to $normalTextSize")
    }

    private fun smoothScrollTo(line: Int) {
        smoothScrollTo(line, animationDuration)
    }

    private fun smoothScrollTo(line: Int, duration: Long) {
        val offset = getOffset(line)

        animator = ValueAnimator.ofFloat(this.offset, offset)
        animator?.duration = duration
        animator?.interpolator = AccelerateDecelerateInterpolator()
        animator?.addUpdateListener { animation ->
            this.offset = animation.animatedValue as Float
            invalidate()
        }
        animator?.start()
    }

    private fun endAnimation() {
        if (animator?.isRunning == true) {
            animator?.end()
        }
    }

    private fun findShowLine(time: Long): Int {
        var left = 0
        var right = lrcEntryList.size
        while (left <= right) {
            val middle = (left + right) / 2
            if (middle >= lrcEntryList.size) break
            
            val middleTime = lrcEntryList[middle].getTime()

            if (time < middleTime) {
                right = middle - 1
            } else {
                if (middle + 1 >= lrcEntryList.size || time < lrcEntryList[middle + 1].getTime()) {
                    return middle
                }
                left = middle + 1
            }
        }
        return 0
    }

    private fun getOffset(line: Int): Float {
        if (line >= lrcEntryList.size) return 0f
        
        if (lrcEntryList[line].getOffset() == Float.MIN_VALUE) {
            var offset = (height / 2).toFloat()
            for (i in 1..line) {
                offset -= ((lrcEntryList[i - 1].getHeight() + lrcEntryList[i].getHeight()) shr 1) + dividerHeight
            }
            lrcEntryList[line].setOffset(offset)
        }

        return lrcEntryList[line].getOffset()
    }

    private fun getLrcWidth(): Float = width - lrcPadding * 2

    private fun runOnUi(r: Runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run()
        } else {
            post(r)
        }
    }

    private fun getFlag(): Any? = flag

    private fun setFlag(flag: Any?) {
        this.flag = flag
    }

    private fun getTappedLine(y: Float): Int {
        var cumulativeHeight = 0f
        for (i in lrcEntryList.indices) {
            val entry = lrcEntryList[i]
            val lineHeight = entry.getHeight().toFloat()
            val lineCenter = cumulativeHeight + (lineHeight / 2)

            if (kotlin.math.abs(y - lineCenter) < lineHeight / 2) {
                return i
            }
            cumulativeHeight += lineHeight + dividerHeight
        }
        return -1
    }
    
    private fun calculateTextScrollOffset(time: Long): Float {
        val centerY = (height / 4).toFloat()
        
        if (totalLinesCount == 0 || trackDuration == 0L) {
            return centerY // Start showing first lines at center
        }
        
        if (trackDuration <= 0) {
            return centerY
        }
        
        // Calculate total content height
        val totalContentHeight = calculateTotalContentHeight()
        
        // Only scroll if content is larger than view height
        if (totalContentHeight <= height) {
            android.util.Log.d("LrcView", "calculateTextScrollOffset: Content fits in view - contentHeight=$totalContentHeight, viewHeight=$height")
            return centerY // No need to scroll
        }
        
        // Calculate how much we should scroll based on progress
        val progress = time.toFloat() / trackDuration.toFloat()
        
        // Maximum scroll distance: from showing first lines to showing last lines
        val maxScrollDistance = totalContentHeight - centerY
        val scrollAmount = progress * maxScrollDistance
        
        // Start from center position and gradually scroll up (negative offset)
        val result = centerY - scrollAmount

        return result
    }
    
    private fun calculateTotalContentHeight(): Float {
        var totalHeight = 0f
        for (i in lrcEntryList.indices) {
            totalHeight += lrcEntryList[i].getHeight()
            if (i < lrcEntryList.size - 1) {
                totalHeight += dividerHeight
            }
        }
        return totalHeight
    }
    
    fun setTrackDuration(duration: Long) {
        trackDuration = duration
    }

    interface OnPlayClickListener {
        fun onPlayClick(time: Long): Boolean
    }
}

