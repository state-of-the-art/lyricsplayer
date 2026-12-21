package mohsen.muhammad.minimalist.app.lyrics

import android.text.TextPaint

/**
 * Represents a waiting period between lyrics lines
 * Shows a progress bar and countdown timer
 */
class LrcEntryWait(
    private val startTime: Long,
    private val endTime: Long,
    private val reason: WaitReason
) : LrcEntry {
    
    companion object {
        private const val HEIGHT_DP = 56
    }

    enum class WaitReason {
        INTRO,      // Waiting for first lyrics line
        LONG_PAUSE  // Long pause between lyrics lines
    }
    
    private val duration = endTime - startTime

    // the room that the progress bar and the countdown take up (set by the view, since it depends on the display density)
    private var height = 0

    override fun init(paint: TextPaint, width: Int, gravity: Int) {
        height = (paint.density * HEIGHT_DP).toInt()
    }
    
    override fun getTime(): Long = startTime
    
    fun getEndTime(): Long = endTime
    
    fun getDuration(): Long = duration
    
    fun getReason(): WaitReason = reason
    
    override fun getHeight(): Int = height
    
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
