package mohsen.muhammad.minimalist.app.lyrics

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/**
 * Text entry representing a single line without timestamp for plain text lyrics
 */
class LrcEntryTxt(private val text: String, private val lineIndex: Int) : LrcEntry {
    
    private var staticLayout: StaticLayout? = null
    private var offset = Float.MIN_VALUE
    
    override fun init(paint: TextPaint, width: Int, gravity: Int) {
        val align = when (gravity) {
            LrcEntryLine.GRAVITY_LEFT -> Layout.Alignment.ALIGN_NORMAL
            LrcEntryLine.GRAVITY_RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_CENTER
        }
        staticLayout = StaticLayout(text, paint, width, align, 1f, 0f, false)
        offset = Float.MIN_VALUE
    }
    
    override fun getTime(): Long = lineIndex.toLong() // Use line index as pseudo-time for sorting
    
    fun getStaticLayout(): StaticLayout? = staticLayout
    
    override fun getHeight(): Int = staticLayout?.height ?: 0
    
    override fun getOffset(): Float = offset
    
    override fun setOffset(offset: Float) {
        this.offset = offset
    }
    
    fun getText(): String = text
    
    fun getLineIndex(): Int = lineIndex
}
