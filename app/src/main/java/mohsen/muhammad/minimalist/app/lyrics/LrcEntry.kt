package mohsen.muhammad.minimalist.app.lyrics

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/**
 * Lyrics entry representing a single line with timestamp
 * Adapted from RetroMusicPlayer
 */
open class LrcEntry(private val time: Long, private val text: String) : LrcEntryBase {
    
    companion object {
        const val GRAVITY_CENTER = 0
        const val GRAVITY_LEFT = 1
        const val GRAVITY_RIGHT = 2
    }
    
    private var staticLayout: StaticLayout? = null
    private var offset = Float.MIN_VALUE
    
    override fun init(paint: TextPaint, width: Int, gravity: Int) {
        val align = when (gravity) {
            GRAVITY_LEFT -> Layout.Alignment.ALIGN_NORMAL
            GRAVITY_RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_CENTER
        }
        staticLayout = StaticLayout(getShowText(), paint, width, align, 1f, 0f, false)
        offset = Float.MIN_VALUE
    }
    
    override fun getTime(): Long = time
    
    open fun getStaticLayout(): StaticLayout? = staticLayout
    
    override fun getHeight(): Int = staticLayout?.height ?: 0
    
    override fun getOffset(): Float = offset
    
    override fun setOffset(offset: Float) {
        this.offset = offset
    }
    
    override fun isWaitEntry(): Boolean = false
    
    fun getText(): String = text
    
    private fun getShowText(): String = text
    
    // compareTo is inherited from LrcEntryBase
}
