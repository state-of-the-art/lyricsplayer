package mohsen.muhammad.minimalist.app.lyrics

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/**
 * Represents a waiting period between lyrics lines
 * Shows a progress bar and countdown timer
 */
class WaitEntry(
    private val startTime: Long,
    private val endTime: Long,
    private val reason: WaitReason
) : LrcEntryBase {
    
    enum class WaitReason {
        INTRO,      // Waiting for first lyrics line
        LONG_PAUSE  // Long pause between lyrics lines
    }
    
    private var staticLayout: StaticLayout? = null
    private var offset = Float.MIN_VALUE
    private val duration = endTime - startTime
    
    override fun init(paint: TextPaint, width: Int, gravity: Int) {
        val align = when (gravity) {
            LrcEntry.GRAVITY_LEFT -> Layout.Alignment.ALIGN_NORMAL
            LrcEntry.GRAVITY_RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_CENTER
        }
        
        staticLayout = StaticLayout("", paint, width, align, 1f, 0f, false)
        offset = Float.MIN_VALUE
    }
    
    override fun getTime(): Long = startTime
    
    fun getEndTime(): Long = endTime
    
    fun getDuration(): Long = duration
    
    fun getReason(): WaitReason = reason
    
    fun getStaticLayout(): StaticLayout? = staticLayout
    
    override fun getHeight(): Int {
        // Wait entries are taller to accommodate progress bar and countdown
        return (staticLayout?.height ?: 0) + 120 // Extra space for progress bar and countdown
    }
    
    override fun getOffset(): Float = offset
    
    override fun setOffset(offset: Float) {
        this.offset = offset
    }
    
    override fun isWaitEntry(): Boolean = true
    
    /**
     * Get remaining time from current playback position
     */
    fun getRemainingTime(currentTime: Long): Long {
        return maxOf(0, endTime - currentTime)
    }
    
    /**
     * Get progress percentage (0.0 to 1.0)
     */
    fun getProgress(currentTime: Long): Float {
        if (duration <= 0) return 1.0f
        val elapsed = currentTime - startTime
        return (elapsed.toFloat() / duration.toFloat()).coerceIn(0.0f, 1.0f)
    }
    
    /**
     * Check if this wait entry is currently active
     */
    fun isActive(currentTime: Long): Boolean {
        return currentTime >= startTime && currentTime < endTime
    }
}
