package mohsen.muhammad.minimalist.app.lyrics

import android.text.TextPaint

/**
 * Base interface for all types of entries in the lyrics view
 */
interface LrcEntry : Comparable<LrcEntry> {
    fun getTime(): Long
    fun init(paint: TextPaint, width: Int, gravity: Int)
    fun getHeight(): Int

    override fun compareTo(other: LrcEntry): Int {
        return getTime().compareTo(other.getTime())
    }
}
