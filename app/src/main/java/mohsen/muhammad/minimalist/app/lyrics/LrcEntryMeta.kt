package mohsen.muhammad.minimalist.app.lyrics

import android.text.TextPaint

/**
 * Represents a metadata entry of the lyrics
 */
class LrcEntryMeta(
    private val key: String,
    private val value: String
) : LrcEntry {
    fun getKey(): String = key
    fun getValue(): String = value

    override fun getTime(): Long = 0
    override fun init(paint: TextPaint, width: Int, gravity: Int) {}
    override fun getHeight(): Int = 0
    override fun getOffset(): Float = 0f
    override fun setOffset(offset: Float) {}
}
