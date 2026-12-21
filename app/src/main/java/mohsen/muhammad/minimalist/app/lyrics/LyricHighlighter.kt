package mohsen.muhammad.minimalist.app.lyrics

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import android.text.StaticLayout
import kotlin.math.sin

/**
 * How the sung part of the current line stands out
 * @param isAnimated whether the style moves on its own (as opposed to only moving along with the singing), so it needs to be drawn every frame
 */
enum class HighlightStyle(val isAnimated: Boolean) {
    FILL(false), // a translucent box over what was sung
    UNDERLINE(false), // a line under it
    KARAOKE(false), // the text changes color
    FIRE(true), // the text burns (and what's left of the lines that were sung is charred)
    WATER(true), // a wave comes in over the text
    NEON(true), // ...glows
    RAINBOW(true); // or goes through all the colors

    companion object {
        fun fromKey(key: String?): HighlightStyle = entries.firstOrNull { it.name == key } ?: FILL
    }
}

/** A timed range of a line's text */
data class HighlightSpan(val charStart: Int, val charEnd: Int, val start: Long, val end: Long)

/**
 * Draws the highlight of a line's sung part, in the different styles
 */
class LyricHighlighter(private val density: Float) {

    /**
     * A piece of a span that's on one row of the text (a span is in several pieces when the text is wrapped in the middle of it)
     * @param before the width of the pieces of the span that come before this one
     * @param total the width of all the pieces of the span
     */
    class Part(val row: Int, val left: Float, val right: Float, val before: Float, var total: Float, val start: Long, val end: Long)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val innerPath = Path()
    private val foamPath = Path()
    private val matrix = Matrix()

    // what was sung of each row (from, and to)
    private var rowLeft = FloatArray(8)
    private var rowRight = FloatArray(8)

    private var fireShader: Shader? = null
    private var fireShaderHeight = 0
    private var waterShader: Shader? = null
    private var waterShaderHeight = 0

    // the water is at its deepest where the wave is, and thins out behind it
    private val waterTrail = 240 * density
    private val waterBodyShader = LinearGradient(0f, 0f, waterTrail, 0f, WATER_BODY_THIN, WATER_BODY, Shader.TileMode.CLAMP)
    private val rainbowPeriod = 420 * density
    private val rainbowShader = LinearGradient(0f, 0f, rainbowPeriod, 0f, RAINBOW_COLORS, null, Shader.TileMode.REPEAT)

    /**
     * Figures out where the spans are within the laid out text (done once per line, not per frame)
     */
    fun measure(layout: StaticLayout, spans: List<HighlightSpan>): Array<Part> {
        val text = layout.text
        val parts = ArrayList<Part>()

        for (span in spans) {
            val spanStart = span.charStart.coerceIn(0, text.length)
            val spanEnd = span.charEnd.coerceIn(spanStart, text.length)
            if (spanStart >= spanEnd) continue

            val firstPart = parts.size
            var total = 0f

            for (row in layout.getLineForOffset(spanStart)..layout.getLineForOffset(spanEnd - 1)) {
                val start = maxOf(spanStart, layout.getLineStart(row))
                val end = minOf(spanEnd, layout.getLineVisibleEnd(row))
                if (start >= end) continue

                val left = layout.getPrimaryHorizontal(start)
                val width = layout.paint.measureText(text, start, end)

                parts.add(Part(row, left, left + width, total, 0f, span.start, span.end))
                total += width
            }

            for (i in firstPart until parts.size) parts[i].total = total
        }

        return parts.toTypedArray()
    }

    /**
     * Draws the highlight. The canvas is expected to be positioned at the top left corner of the text.
     * @param time the playback position
     * @param sweep false to highlight words as a whole when they start (instead of gradually, as they're sung)
     * @param color the color of the current line
     * @param fillAlpha the opacity of the box of the FILL style
     */
    fun draw(canvas: Canvas, layout: StaticLayout, parts: Array<Part>, time: Long, style: HighlightStyle, sweep: Boolean, color: Int, fillAlpha: Int) {
        val rows = layout.lineCount
        if (rows == 0 || parts.isEmpty()) return

        if (rowLeft.size < rows) {
            rowLeft = FloatArray(rows)
            rowRight = FloatArray(rows)
        }
        for (i in 0 until rows) {
            rowLeft[i] = Float.MAX_VALUE
            rowRight[i] = -Float.MAX_VALUE
        }

        // how far along each row the singing is
        var frontRow = -1
        var frontX = 0f
        var isFrontMoving = false

        for (part in parts) {
            if (time < part.start || part.row >= rows) continue

            val progress = if (!sweep || part.end <= part.start || time >= part.end) 1f else (time - part.start).toFloat() / (part.end - part.start)
            val sung = (progress * part.total - part.before).coerceIn(0f, part.right - part.left)
            if (sung <= 0f) continue

            rowLeft[part.row] = minOf(rowLeft[part.row], part.left)
            rowRight[part.row] = maxOf(rowRight[part.row], part.left + sung)

            if (part.row > frontRow || (part.row == frontRow && part.left + sung >= frontX)) {
                frontRow = part.row
                frontX = part.left + sung
                isFrontMoving = progress < 1f
            }
        }
        if (frontRow == -1) return // nothing was sung yet

        val now = SystemClock.uptimeMillis()

        when (style) {
            HighlightStyle.FILL -> {
                paint.reset()
                paint.color = color
                paint.alpha = fillAlpha
                forEachSungRow(rows) { row, left, right -> canvas.drawRect(left, layout.getLineTop(row).toFloat(), right, layout.getLineBottom(row).toFloat(), paint) }
            }

            HighlightStyle.UNDERLINE -> {
                paint.reset()
                paint.isAntiAlias = true
                paint.color = color

                val thickness = 3 * density
                forEachSungRow(rows) { row, left, right ->
                    val top = layout.getLineBaseline(row) + 5 * density
                    canvas.drawRoundRect(left, top, right, top + thickness, thickness / 2, thickness / 2, paint)
                }
            }

            HighlightStyle.KARAOKE -> {
                layout.paint.color = color
                drawSungText(canvas, layout, rows, 0f)
            }

            HighlightStyle.RAINBOW -> {
                // the colors drift along the text
                matrix.setTranslate(-(now % RAINBOW_DURATION) / RAINBOW_DURATION.toFloat() * rainbowPeriod, 0f)
                rainbowShader.setLocalMatrix(matrix)

                layout.paint.color = Color.WHITE
                layout.paint.shader = rainbowShader
                drawSungText(canvas, layout, rows, 0f)
                layout.paint.shader = null
            }

            HighlightStyle.NEON -> {
                // the glow breathes
                val radius = (7 + 3 * sin(now * 0.005)).toFloat() * density

                layout.paint.color = NEON_COLOR
                layout.paint.setShadowLayer(radius, 0f, 0f, NEON_COLOR)
                val movingRow = if (isFrontMoving) frontRow else -1
                drawSungText(canvas, layout, rows, radius, movingRow)
                drawSungText(canvas, layout, rows, radius, movingRow) // twice, a single pass is too faint to pass for neon
                layout.paint.clearShadowLayer()
            }

            HighlightStyle.FIRE -> {
                val rowHeight = layout.getLineBottom(0) - layout.getLineTop(0)

                // the fire burns under the letters (behind them, so that they can still be read), with the biggest flame where the singing is...
                forEachSungRow(rows) { row, left, right ->
                    val isFront = row == frontRow
                    drawFlames(canvas, left, right, getFlameBase(layout, row), rowHeight.toFloat(), now, 1f, isFront, isFront && isFrontMoving)
                }

                // ...and the text glows from it
                layout.paint.color = Color.WHITE
                layout.paint.shader = getFireShader(rowHeight)
                drawSungText(canvas, layout, rows, 0f)
                layout.paint.shader = null
            }

            HighlightStyle.WATER -> {
                val rowHeight = layout.getLineBottom(0) - layout.getLineTop(0)

                forEachSungRow(rows) { row, left, right ->
                    val isMoving = row == frontRow && isFrontMoving
                    val top = layout.getLineTop(row).toFloat()
                    buildWave(left, right, top, layout.getLineBottom(row).toFloat(), now, isMoving)

                    // the water...
                    paint.reset()
                    paint.isAntiAlias = true
                    paint.color = Color.WHITE
                    matrix.setTranslate(right - waterTrail, 0f)
                    waterBodyShader.setLocalMatrix(matrix)
                    paint.shader = waterBodyShader
                    canvas.drawPath(path, paint)
                    paint.shader = null

                    // ...the text that's under it...
                    canvas.save()
                    canvas.clipPath(path)
                    layout.paint.color = Color.WHITE
                    layout.paint.shader = getWaterShader(rowHeight)
                    layout.draw(canvas)
                    layout.paint.shader = null
                    canvas.restore()

                    // ...its surface...
                    paint.style = Paint.Style.STROKE
                    paint.strokeCap = Paint.Cap.ROUND
                    paint.strokeJoin = Paint.Join.ROUND
                    paint.strokeWidth = 1.5f * density
                    paint.color = WATER_SURFACE
                    canvas.drawPath(innerPath, paint)

                    // ...and the foam of the wave
                    if (isMoving) {
                        paint.strokeWidth = 4.5f * density
                        canvas.drawPath(foamPath, paint)
                        paint.strokeWidth = 2.5f * density
                        paint.color = WATER_FOAM
                        canvas.drawPath(foamPath, paint)
                    }

                    if (isMoving) drawSpray(canvas, right, top, rowHeight.toFloat(), now)
                }
            }
        }
    }

    /**
     * Draws what's left of the fire on a line that was sung: the flames die down, and the glow of the text fades away.
     * (the text itself is expected to be drawn already, charred)
     * @param elapsed how long ago the line was over (nothing's left after [EMBERS_DURATION])
     */
    fun drawBurnt(canvas: Canvas, layout: StaticLayout, elapsed: Long) {
        val rows = layout.lineCount
        if (rows == 0 || elapsed < 0 || elapsed >= EMBERS_DURATION) return

        val now = SystemClock.uptimeMillis()
        val rowHeight = layout.getLineBottom(0) - layout.getLineTop(0)

        val flames = 1f - elapsed.toFloat() / FLAMES_DURATION
        if (flames > 0f) {
            for (row in 0 until rows) {
                val left = layout.getLineLeft(row)
                val right = layout.getLineRight(row)
                if (right > left) drawFlames(canvas, left, right, getFlameBase(layout, row), rowHeight.toFloat(), now, flames, false, false)
            }
        }

        // embers: they flicker as they go out
        val glow = 1f - elapsed.toFloat() / EMBERS_DURATION
        val flicker = 0.85f + 0.15f * sin(now * 0.011).toFloat()

        layout.paint.color = Color.WHITE
        layout.paint.shader = getFireShader(rowHeight)
        layout.paint.alpha = (glow * glow * flicker * 255).toInt().coerceIn(0, 255)
        layout.draw(canvas)
        layout.paint.shader = null
        layout.paint.alpha = 255
    }

    /** The color of the text of a line that burned down */
    fun getCharredColor(isDarkTheme: Boolean): Int = if (isDarkTheme) CHARRED_ON_DARK else CHARRED_ON_LIGHT

    private inline fun forEachSungRow(rows: Int, action: (row: Int, left: Float, right: Float) -> Unit) {
        for (row in 0 until rows) {
            if (rowRight[row] > rowLeft[row]) action(row, rowLeft[row], rowRight[row])
        }
    }

    // draws the text again (with whatever the paint was set up with), but only the part that was sung
    // (bleed is how far what's drawn goes beyond the text, like a glow does...except at the edge that's moving along the text, that one's sharp)
    private fun drawSungText(canvas: Canvas, layout: StaticLayout, rows: Int, bleed: Float, movingRow: Int = -1) {
        forEachSungRow(rows) { row, left, right ->
            canvas.save()
            canvas.clipRect(left - bleed, layout.getLineTop(row) - bleed, if (row == movingRow) right else right + bleed, layout.getLineBottom(row) + bleed)
            layout.draw(canvas)
            canvas.restore()
        }
    }

    private fun getFireShader(rowHeight: Int): Shader {
        fireShader?.let { if (fireShaderHeight == rowHeight) return it }

        // rows are all the same height, so repeating the gradient gives each row its own
        val shader = LinearGradient(0f, 0f, 0f, rowHeight.toFloat(), FIRE_COLORS, FIRE_STOPS, Shader.TileMode.REPEAT)
        fireShader = shader
        fireShaderHeight = rowHeight
        return shader
    }

    private fun getWaterShader(rowHeight: Int): Shader {
        waterShader?.let { if (waterShaderHeight == rowHeight) return it }

        val shader = LinearGradient(0f, 0f, 0f, rowHeight.toFloat(), WATER_COLORS, WATER_STOPS, Shader.TileMode.REPEAT)
        waterShader = shader
        waterShaderHeight = rowHeight
        return shader
    }

    // the fire is under the letters: just below where they stand
    private fun getFlameBase(layout: StaticLayout, row: Int): Float = layout.getLineBaseline(row) + layout.paint.descent() * 0.55f

    /**
     * @param base where the flames come out of
     * @param intensity 1 for a proper fire, down to 0 as it dies
     */
    private fun drawFlames(canvas: Canvas, left: Float, right: Float, base: Float, rowHeight: Float, now: Long, intensity: Float, isFront: Boolean, isMoving: Boolean) {
        val step = 10 * density
        val width = 7 * density
        val t = now * 0.001

        path.rewind()
        innerPath.rewind()

        // a row of flickering tongues, licking at the letters from below
        var x = left + step / 2
        while (x < right) {
            val flicker = (0.5 + 0.5 * sin(t * 9.0 + x * 0.071)) * (0.5 + 0.5 * sin(t * 13.7 + x * 0.113 + 1.7))
            val height = rowHeight * (0.2f + 0.42f * flicker.toFloat()) * intensity
            val sway = (sin(t * 5.3 + x * 0.05) * width * 0.6).toFloat()

            addTongue(path, x, base, width, height, sway)
            addTongue(innerPath, x, base, width * 0.5f, height * 0.55f, sway * 0.5f)
            x += step
        }

        // the big one
        if (isFront) {
            val flicker = (0.75 + 0.25 * sin(t * 17.0)).toFloat()
            val height = rowHeight * (if (isMoving) 1f else 0.65f) * flicker * intensity
            val sway = (sin(t * 7.1) * width).toFloat()

            addTongue(path, right, base, width * 1.7f, height, sway)
            addTongue(innerPath, right, base, width * 0.9f, height * 0.6f, sway * 0.5f)
        }

        val alpha = intensity.coerceIn(0f, 1f)
        paint.reset()
        paint.isAntiAlias = true
        paint.color = FLAME_OUTER
        paint.alpha = (Color.alpha(FLAME_OUTER) * alpha).toInt()
        canvas.drawPath(path, paint)
        paint.color = FLAME_INNER
        paint.alpha = (Color.alpha(FLAME_INNER) * alpha).toInt()
        canvas.drawPath(innerPath, paint)

        // sparks fly off the front
        if (isFront && isMoving) {
            for (i in 0 until SPARKS) {
                val life = ((t * 1.3 + i * 0.37) % 1.0).toFloat()
                val sparkX = right + (sin(i * 12.9898 + life * 5.0) * width * 2.2).toFloat()
                val sparkY = base - life * rowHeight * 1.1f

                paint.color = FLAME_INNER
                paint.alpha = ((1 - life) * 230).toInt()
                canvas.drawCircle(sparkX, sparkY, density * (1.8f - life), paint)
            }
        }
    }

    /**
     * Shapes the water that's over the sung part of a row: [path] is the water, [innerPath] is its surface, and [foamPath] is where the foam is.
     * The surface is never still, and where the singing is, the water piles up into a wave that surges ahead, and falls back a little.
     */
    private fun buildWave(left: Float, right: Float, top: Float, bottom: Float, now: Long, isMoving: Boolean) {
        val rowHeight = bottom - top
        val t = now * 0.001
        val pad = 3 * density

        val start = left - pad
        val surge = if (isMoving) (sin(t * 4.2) * 3 * density).toFloat() else 0f
        val front = maxOf(start + density, if (isMoving) right + surge else right + pad)

        val level = top + rowHeight * 0.15f
        val ripple = rowHeight * 0.045f
        val crest = if (isMoving) rowHeight * (0.3f + 0.05f * sin(t * 4.2).toFloat()) else 0f
        val crestWidth = 15 * density
        val crestCenter = front - 7 * density
        val k1 = (2 * Math.PI / (46 * density)).toFloat()
        val k2 = (2 * Math.PI / (27 * density)).toFloat()

        fun surface(x: Float): Float {
            var y = level + ripple * sin(x * k1 - t * 3.1).toFloat() + ripple * 0.5f * sin(x * k2 + t * 4.7).toFloat()
            if (crest > 0f) {
                val distance = (crestCenter - x) / crestWidth
                y -= crest * kotlin.math.exp(-distance * distance)
            }
            return y
        }

        path.rewind()
        innerPath.rewind()
        foamPath.rewind()

        path.moveTo(start, bottom)
        path.lineTo(start, surface(start))
        innerPath.moveTo(start, surface(start))

        val foamStart = crestCenter - crestWidth
        var isFoaming = false

        var x = start
        while (x < front) {
            x = minOf(x + 4 * density, front)
            val y = surface(x)
            path.lineTo(x, y)
            innerPath.lineTo(x, y)

            if (isMoving && x >= foamStart) {
                if (isFoaming) foamPath.lineTo(x, y) else foamPath.moveTo(x, y)
                isFoaming = true
            }
        }

        if (isMoving) {
            // the face of the wave leans into where it's going
            val lean = 10 * density
            path.quadTo(front + lean, top + rowHeight * 0.4f, front + lean * 0.25f, bottom)
            innerPath.quadTo(front + lean, top + rowHeight * 0.4f, front + lean * 0.25f, bottom)

            // (the foam only goes so far down the face)
            if (!isFoaming) foamPath.moveTo(front, surface(front))
            foamPath.quadTo(front + lean * 0.7f, top + rowHeight * 0.3f, front + lean * 0.62f, top + rowHeight * 0.55f)

        } else {
            // still water: it just ends, without an edge to it
            path.quadTo(front + pad, (top + bottom) / 2, front, bottom)
        }
        path.close()
    }

    // droplets that the wave throws ahead of itself
    private fun drawSpray(canvas: Canvas, front: Float, top: Float, rowHeight: Float, now: Long) {
        val t = now * 0.001

        paint.reset()
        paint.isAntiAlias = true
        paint.color = WATER_SURFACE

        for (i in 0 until DROPLETS) {
            val life = ((t * 1.1 + i * 0.31) % 1.0).toFloat()
            val x = front + (4 + life * (10 + 4 * i)) * density
            val y = top - rowHeight * 0.05f - sin(life * Math.PI).toFloat() * rowHeight * 0.3f + life * rowHeight * 0.45f

            paint.alpha = ((1 - life) * 220).toInt()
            canvas.drawCircle(x, y, density * (1.7f - 0.7f * life), paint)
        }
    }

    // a flame: wide at the bottom, and coming to a (swaying) point at the top
    private fun addTongue(path: Path, x: Float, base: Float, width: Float, height: Float, sway: Float) {
        path.moveTo(x - width, base)
        path.quadTo(x - width * 0.8f, base - height * 0.45f, x + sway, base - height)
        path.quadTo(x + width * 0.8f, base - height * 0.45f, x + width, base)
        path.close()
    }

    companion object {
        private const val RAINBOW_DURATION = 6000L // how long the colors take to go around
        private const val SPARKS = 7
        private const val DROPLETS = 5

        const val EMBERS_DURATION = 4000L // how long a line that was sung keeps glowing
        private const val FLAMES_DURATION = 1300L // ...and how long its flames take to die

        private val NEON_COLOR = 0xFFFF2D95.toInt()

        // (top to bottom: the fire is below, so that's where the text is the hottest)
        private val FIRE_COLORS = intArrayOf(0xFFC62828.toInt(), 0xFFFF6D00.toInt(), 0xFFFFC107.toInt())
        private val FIRE_STOPS = floatArrayOf(0.1f, 0.5f, 0.9f)
        private val CHARRED_ON_LIGHT = 0xFF3A2F2A.toInt()
        private val CHARRED_ON_DARK = 0xFF54473F.toInt()

        private val WATER_COLORS = intArrayOf(0xFF4DD0E1.toInt(), 0xFF0097A7.toInt(), 0xFF006064.toInt())
        private val WATER_STOPS = floatArrayOf(0.1f, 0.55f, 0.95f)
        private val WATER_BODY = 0x5C26C6DA
        private val WATER_BODY_THIN = 0x1426C6DA
        private val WATER_SURFACE = 0xFF26C6DA.toInt()
        private val WATER_FOAM = 0xFFE0F7FA.toInt()
        private val FLAME_OUTER = 0x99FF6D00.toInt()
        private val FLAME_INNER = 0xCCFFD54F.toInt()

        private val RAINBOW_COLORS = intArrayOf(
            0xFFE53935.toInt(), 0xFFFB8C00.toInt(), 0xFFFDD835.toInt(), 0xFF43A047.toInt(),
            0xFF1E88E5.toInt(), 0xFF8E24AA.toInt(), 0xFFE53935.toInt()
        )
    }
}
