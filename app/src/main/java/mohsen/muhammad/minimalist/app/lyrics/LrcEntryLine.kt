package mohsen.muhammad.minimalist.app.lyrics

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/**
 * Lyrics entry representing a single line with timestamp
 * Adapted from RetroMusicPlayer
 *
 * @param text what's displayed
 * @param raw what the line looks like in the file (minus the timestamp)...this is what's written back when the lyrics are saved,
 * so that nothing is lost (leading spaces, party identifiers, word timings)
 */
open class LrcEntryLine(private val time: Long, private val text: String, private val raw: String = text) : LrcEntry {

    companion object {
        const val GRAVITY_CENTER = 0
        const val GRAVITY_LEFT = 1
        const val GRAVITY_RIGHT = 2

        fun alignment(gravity: Int): Layout.Alignment = when (gravity) {
            GRAVITY_LEFT -> Layout.Alignment.ALIGN_NORMAL
            GRAVITY_RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_CENTER
        }

        fun layout(text: CharSequence, paint: TextPaint, width: Int, gravity: Int): StaticLayout {
            // the layout holds on to the paint, and the view changes its paint as it draws (sizes, colors)...so each layout gets its own copy
            return StaticLayout.Builder.obtain(text, 0, text.length, TextPaint(paint), width.coerceAtLeast(0))
                .setAlignment(alignment(gravity))
                .setIncludePad(false)
                .build()
        }
    }

    private var staticLayout: StaticLayout? = null

    override fun init(paint: TextPaint, width: Int, gravity: Int) {
        staticLayout = layout(text, paint, width, gravity)
    }

    override fun getTime(): Long = time

    fun getStaticLayout(): StaticLayout? = staticLayout

    override fun getHeight(): Int = staticLayout?.height ?: 0

    fun getText(): String = text

    fun getRaw(): String = raw

    /** The same line at another time */
    open fun withTime(newTime: Long): LrcEntryLine = LrcEntryLine(newTime, text, raw)
}
