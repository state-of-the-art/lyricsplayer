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
    }

    private val lrcEntryList = mutableListOf<LrcEntry>()
    private val lrcPaint = TextPaint()
    private val timePaint = TextPaint()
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

    private val hideTimelineRunnable = Runnable {
        if (hasLrc() && isShowTimeline) {
            isShowTimeline = false
            smoothScrollTo(currentLine)
        }
    }

    private val simpleOnGestureListener = object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            if (hasLrc() && onPlayClickListener != null) {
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
            if (hasLrc() && onPlayClickListener != null) {
                val y = e.y - offset
                val tappedLine = getTappedLine(y)
                if (tappedLine >= 0 && tappedLine < lrcEntryList.size) {
                    val tappedLineTime = lrcEntryList[tappedLine].getTime()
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
            object : AsyncTask<File, Int, List<LrcEntry>?>() {
                override fun doInBackground(vararg params: File): List<LrcEntry>? {
                    return LrcUtils.parseLrc(params[0])
                }

                override fun onPostExecute(lrcEntries: List<LrcEntry>?) {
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
            if (!hasLrc()) {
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
            }
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) {
            initPlayDrawable()
            initEntryList()
            if (hasLrc()) {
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

        canvas.translate(0f, offset)

        var y = 0f
        for (i in lrcEntryList.indices) {
            if (i > 0) {
                y += ((lrcEntryList[i - 1].getHeight() + lrcEntryList[i].getHeight()) shr 1) + dividerHeight
            }
            lrcPaint.textSize = normalTextSize
            lrcPaint.color = if (i <= currentLine) currentTextColor else normalTextColor
            
            lrcEntryList[i].getStaticLayout()?.let { staticLayout ->
                drawText(canvas, staticLayout, y)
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

    private fun onLrcLoaded(entryList: List<LrcEntry>?) {
        if (!entryList.isNullOrEmpty()) {
            lrcEntryList.addAll(entryList)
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

        for (lrcEntry in lrcEntryList) {
            lrcEntry.init(lrcPaint, getLrcWidth().toInt(), textGravity)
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

    interface OnPlayClickListener {
        fun onPlayClick(time: Long): Boolean
    }
}

