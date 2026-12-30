package xyz.chromedao.smartssi.ring

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import java.nio.ByteBuffer
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/** How much of each point is covered: white, seen through. */
internal class Mask(private val engine: Engine, val wide: Int, val high: Int) {
    val texture: Texture = Texture.Builder().width(wide).height(high).levels(32 - Integer.numberOfLeadingZeros(maxOf(wide, high)))
        .usage(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE).sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.R8)
        .swizzle(Texture.Swizzle.SUBSTITUTE_ONE, Texture.Swizzle.SUBSTITUTE_ONE, Texture.Swizzle.SUBSTITUTE_ONE, Texture.Swizzle.CHANNEL_0).build(engine)

    /** One stays with the engine while the next is drawn. */
    private val pages = arrayOfNulls<Texture.PixelBufferDescriptor>(4)
    private var page = 0

    fun draw(cover: ByteArray) {
        page = (page + 1) % pages.size
        val sheet = pages[page] ?: Texture.PixelBufferDescriptor(ByteBuffer.allocateDirect(wide * high), Texture.Format.R, Texture.Type.UBYTE).also { pages[page] = it }
        (sheet.storage as ByteBuffer).apply {
            clear()
            put(cover)
            flip()
        }
        texture.setImage(engine, 0, sheet)
        texture.generateMipmaps(engine)
    }

    fun destroy() = engine.destroyTexture(texture)

    companion object {
        fun smooth(over: TextureSampler.WrapMode) = TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR, over).apply { anisotropy = 8f }

        /** 26 letters then 10 digits, `across` on a row, each in a square of `px`. */
        fun glyphs(across: Int, px: Int, size: Float, wide: Float, high: Float): ByteArray {
            val rows = (36 + across - 1) / across
            val picture = Bitmap.createBitmap(across * px, rows * px, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(picture)
            val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textSize = size
                textAlign = Paint.Align.CENTER
                color = android.graphics.Color.WHITE
            }
            val tall = android.graphics.Rect().also { pen.getTextBounds("H", 0, 1, it) }.height()
            for ((i, glyph) in LETTERS.withIndex()) {
                canvas.save()
                canvas.translate((i % across + 0.5f) * px, (i / across + 0.5f) * px)
                canvas.scale(wide, high)
                canvas.drawText(glyph.toString(), 0f, tall / 2f, pen)
                canvas.restore()
            }
            val all = IntArray(picture.width * picture.height)
            picture.getPixels(all, 0, picture.width, 0, 0, picture.width, picture.height)
            picture.recycle()
            return ByteArray(all.size) { (all[it] ushr 24).toByte() }
        }

        const val LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    }
}

/** The code engraved inside the Ring, the Hub's own (lib/ring/code.ts): ten columns, twelve times round. Nothing slides:
 *  each glyph keeps its place and runs through the alphabet, or the digits, at its own pace, some backwards. */
internal class RingCode(engine: Engine) {
    private class Place(val at: Int, val glyph: Int, val pace: Float, val start: Float) { var now = -1 }

    // Wide and low once on the wall, as on the Ring's film.
    private val glyphs = Mask.glyphs(ACROSS, PX, 60f, 1.35f, 1.12f)
    private val sheet = ByteArray(COLUMNS.size * PX * ROWS * PX)
    private val mask = Mask(engine, COLUMNS.size * PX, ROWS * PX)
    val texture get() = mask.texture
    private val places = buildList {
        for (row in 0 until ROWS) for (column in COLUMNS.indices) {
            val glyph = COLUMNS[column][row]
            val i = row * COLUMNS.size + column
            if (glyph == ' ') continue
            val pace = ((12 + 98 * hash(i).pow(1.6)) / 10).toFloat()
            add(Place(row * PX * COLUMNS.size * PX + column * PX, Mask.LETTERS.indexOf(glyph), if (hash(i + 500) < 0.62) pace else -pace, hash(i + 900).toFloat()))
        }
    }.toTypedArray()
    private var run = 0f
    private var wait = 0f

    init { write() }

    /** `speed` 1 is the Hub's pace, 0 is still. Nothing is drawn unless a glyph has changed, thirty times a second at most. */
    fun step(dt: Float, speed: Float) {
        run += dt * speed
        wait -= dt
        if (speed <= 0.001f || wait > 0) return
        wait = 1 / 30f
        write()
    }

    private fun write() {
        var changed = false
        for (place in places) {
            val first = if (place.glyph < 26) 0 else 26
            val count = if (place.glyph < 26) 26 else 10
            val glyph = first + Math.floorMod(place.glyph - first + floor(run * place.pace + place.start).toInt(), count)
            if (glyph == place.now) continue
            place.now = glyph
            changed = true
            val from = glyph / ACROSS * PX * ACROSS * PX + glyph % ACROSS * PX
            for (line in 0 until PX) System.arraycopy(glyphs, from + line * ACROSS * PX, sheet, place.at + line * COLUMNS.size * PX, PX)
        }
        if (changed) mask.draw(sheet)
    }

    fun destroy() = mask.destroy()

    private companion object {
        val COLUMNS = arrayOf("QI XEHCXFZF OV", "171596 950602 ", "932 2962417 65", "698 88642480 7", "XEROMAVDDY KHU",
            "QBPOPETBCPY IW", "312850330 2 41", "876919999914 3", "TEARHZVEKXIC P", " 2585 454234 9")
        const val ROWS = 14
        const val PX = 64
        const val ACROSS = 6
        fun hash(n: Int) = (sin(n * 127.1 + 11.7) * 43758.5453).let { it - floor(it) }
    }
}
