package xyz.chromedao.smartssi

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import java.text.NumberFormat
import kotlin.math.max
import kotlin.math.min
import xyz.chromedao.smartssi.chrome.Backdrop

data class Figure(val value: Int, val label: String)

/** Everything on the player's card but the Chrome, the same on the page and in the film. `dp`: pixels in a point. Draws
 *  from one thread. */
class CardArt(val caption: String, val name: String, private val figures: List<Figure>, backdrop: Backdrop, private val dp: Float) {
    private val smooth = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val wall: Bitmap? = if (backdrop.plain) null else soft(backdrop)
    private val night = Paint()
    private val shine = Paint()
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * dp }
    private val dusk = Paint(Paint.ANTI_ALIAS_FLAG)
    private var glint: LinearGradient? = null
    private var colours: SweepGradient? = null
    private val move = Matrix()
    private val edge = Path()
    private val foot = Path()
    private val box = RectF()
    private var wide = 0f
    private var high = 0f

    private fun size(w: Float, h: Float) {
        if (w == wide && h == high) return
        wide = w
        high = h
        edge.rewind()
        edge.addRoundRect(0f, 0f, w, h, ROUND * dp, ROUND * dp, Path.Direction.CW)
        val inside = (ROUND - 2.5f) * dp
        foot.rewind()
        foot.addRoundRect(2.5f * dp, h - 2.5f * dp - deep(), w - 2.5f * dp, h - 2.5f * dp, floatArrayOf(0f, 0f, 0f, 0f, inside, inside, inside, inside), Path.Direction.CW)
        night.shader = LinearGradient(0f, 0f, 0f, h, 0xFF172B21.toInt(), 0xFF0D0D0D.toInt(), Shader.TileMode.CLAMP)
        glint = LinearGradient(-0.41f * w, -0.3f * h, 1.19f * w, 1.3f * h, intArrayOf(0x00FFFFFF, 0x66FFFFFF, 0x0FFFFFFF, 0x00FFFFFF), floatArrayOf(0.36f, 0.48f, 0.53f, 0.6f), Shader.TileMode.CLAMP)
        colours = SweepGradient(w / 2, h / 2, RIM, null)
        val top = h - 2.5f * dp - deep()
        dusk.shader = LinearGradient(0f, top, 0f, h - 2.5f * dp, intArrayOf(0x000E0F14, 0xD60E0F14.toInt(), 0xFF0E0F14.toInt()), floatArrayOf(0f, 0.38f, 0.64f), Shader.TileMode.CLAMP)
    }

    /** The Chrome's own background, or the app's night; a light over it and the colours of the medals round it, which slide as the phone leans. */
    fun back(on: Canvas, w: Float, h: Float, leanX: Float, leanY: Float) {
        size(w, h)
        on.save()
        on.clipPath(edge)
        if (wall != null) on.drawBitmap(wall, null, box.apply { set(0f, 0f, w, h) }, smooth) else on.drawRect(0f, 0f, w, h, night)
        move.setTranslate(leanX * 0.52f * w, leanY * 0.15f * h)
        glint?.setLocalMatrix(move)
        shine.shader = glint
        on.drawRect(0f, 0f, w, h, shine)
        on.restore()
        move.setRotate(210 + leanX * 70, w / 2, h / 2)
        colours?.setLocalMatrix(move)
        rim.shader = colours
        val half = 1.25f * dp
        on.drawRoundRect(half, half, w - half, h - half, ROUND * dp - half, ROUND * dp - half, rim)
    }

    // MARK: Who it is and what they did

    private val small = pen(12f, false, 0.85f)
    private val big = pen(28f, true, 1f)
    private val number = pen(20f, true, 1f)
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * dp; color = white(0.72f) }
    private val values = figures.map { NumberFormat.getIntegerInstance().format(it.value) }
    private fun pen(size: Float, bold: Boolean, alpha: Float) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
        textSize = size * dp
        color = white(alpha)
    }
    private fun white(alpha: Float) = ((alpha * 255 + 0.5f).toInt() shl 24) or 0xFFFFFF

    /** How tall the foot of the card is, with the dusk above its words. */
    private fun deep() = (if (figures.isEmpty()) 138 else 192) * dp

    /** A line of text in a box of that height, in points; and what is under it. */
    private fun Canvas.line(text: String, x: Float, top: Float, tall: Float, pen: Paint): Float {
        val m = pen.fontMetrics
        drawText(text, x, top + (tall * dp - (m.descent - m.ascent)) / 2 - m.ascent, pen)
        return top + tall * dp
    }

    fun foot(on: Canvas, w: Float, h: Float) {
        size(w, h)
        on.drawPath(foot, dusk)
        val left = 20.5f * dp
        val room = w - 2 * left
        var y = on.line(caption, left, h - 2.5f * dp - deep() + 70 * dp, 16f, small)
        big.textSize = 28 * dp
        // Smaller for a long name, then cut.
        big.textSize = 28 * dp * min(1f, max(0.55f, room / big.measureText(name)))
        y = on.line(TextUtils.ellipsize(name, big, room, TextUtils.TruncateAt.END).toString(), left, y, 34f, big)
        if (figures.isEmpty()) return
        y += 12 * dp
        // At their size, and smaller only when a great score takes the room.
        number.textSize = 20 * dp
        label.textSize = 12 * dp
        fun wide(i: Int) = max(number.measureText(values[i]), label.measureText(figures[i].label))
        var all = 0f
        for (i in figures.indices) all += wide(i)
        val gaps = 10 * dp * (figures.size - 1)
        if (all + gaps > room) {
            val less = max(0.6f, (room - gaps) / all)
            number.textSize *= less
            label.textSize *= less
            all *= less
        }
        val between = if (figures.size > 1) (room - all) / (figures.size - 1) else 0f
        var x = left
        for (i in figures.indices) {
            on.line(figures[i].label, x, on.line(values[i], x, y, 25f, number) + dp, 16f, label)
            x += wide(i) + between
        }
    }

    private companion object {
        const val ROUND = 30f
        val RIM = intArrayOf(0xFFFFFFFF.toInt(), 0xFF8CBFFF.toInt(), 0xFFC773FF.toInt(), 0xFFFFFFFF.toInt(), 0xFF66FFD9.toInt(), 0xFFFFDB99.toInt(), 0xFFFF99CC.toInt(), 0xFFFFFFFF.toInt())
    }
}
