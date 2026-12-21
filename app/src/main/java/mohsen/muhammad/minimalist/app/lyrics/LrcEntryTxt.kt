package mohsen.muhammad.minimalist.app.lyrics

import android.text.StaticLayout
import android.text.TextPaint

/**
 * Text entry representing a single line without timestamp for plain text lyrics
 */
class LrcEntryTxt(private val text: String, private val lineIndex: Int) : LrcEntry {

    private var staticLayout: StaticLayout? = null

    override fun init(paint: TextPaint, width: Int, gravity: Int) {
        staticLayout = LrcEntryLine.layout(text, paint, width, gravity)
    }

    override fun getTime(): Long = lineIndex.toLong() // Use line index as pseudo-time for sorting

    fun getStaticLayout(): StaticLayout? = staticLayout

    override fun getHeight(): Int = staticLayout?.height ?: 0

    fun getText(): String = text

    fun getLineIndex(): Int = lineIndex
}
