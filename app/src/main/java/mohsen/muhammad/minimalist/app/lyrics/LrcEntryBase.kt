package mohsen.muhammad.minimalist.app.lyrics

import android.text.TextPaint

/**
 * Base interface for all types of entries in the lyrics view
 */
interface LrcEntryBase : Comparable<LrcEntryBase> {
    fun getTime(): Long
    fun init(paint: TextPaint, width: Int, gravity: Int)
    fun getHeight(): Int
    fun getOffset(): Float
    fun setOffset(offset: Float)
    fun isWaitEntry(): Boolean
    
    override fun compareTo(other: LrcEntryBase): Int {
        return (getTime() - other.getTime()).toInt()
    }
}
