package xyz.chromedao.smartssi.ring

import com.google.android.filament.Box
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import xyz.chromedao.smartssi.chrome.Easel
import xyz.chromedao.smartssi.chrome.Tone

/** A light of its own, in a colour as a picture keeps it. */
internal fun MaterialInstance.glow(r: Float, g: Float, b: Float, alpha: Float = 1f) = setParameter("baseColorFactor", Tone.light(r), Tone.light(g), Tone.light(b), alpha)

/**
 * All that is round the Ring while it connects: the loose glyphs, the waves of light, the glow, the tunnel of code and
 * the white. RingShow says where everything is; nothing is made or thrown away while it plays. The tunnel hangs from the
 * `ring` and turns with it.
 */
internal class RingSparks(private val easel: Easel, code: Texture, ring: Int) {
    /** Something flat and lit from within, shown and hidden. */
    private inner class Veil(val entity: Int, val paint: MaterialInstance, val r: Float, val g: Float, val b: Float) {
        private var on = false
        fun fade(level: Float) {
            show(level > 0.003f)
            if (on) paint.glow(r, g, b, min(1f, level))
        }

        fun show(now: Boolean) {
            if (on == now) return
            on = now
            if (now) easel.scene.addEntity(entity) else easel.scene.removeEntity(entity)
        }
    }

    private val engine = easel.engine
    private val paints = mutableListOf<MaterialInstance>()
    val materials get() = paints.map { it.material }
    private val masks = mutableListOf<Mask>()
    private val points = mutableListOf<VertexBuffer>()
    private val orders = mutableListOf<IndexBuffer>()
    private val nodes = mutableListOf<Int>()
    private val spark = RingShow.Spark()
    private val once = Mask.smooth(TextureSampler.WrapMode.CLAMP_TO_EDGE)

    /** Place and picture of each corner of each glyph. */
    private val corners = FloatArray(RingShow.GLYPHS * 4 * 5)
    private val pages = Array(4) { ByteBuffer.allocateDirect(corners.size * 4).order(ByteOrder.nativeOrder()) }
    private val written = Array(pages.size) { pages[it].asFloatBuffer() }
    private var page = 0
    private val loose: VertexBuffer
    private val cloud: Veil
    private val glow: Veil
    private val white: Veil
    private val waves: List<Veil>
    private val tube: List<Veil>
    private val tunnel = easel.node(ring).also(nodes::add)
    private val at = FloatArray(16)
    private var on = false

    init {
        // Covering, not adding, as on iOS.
        loose = VertexBuffer.Builder().vertexCount(RingShow.GLYPHS * 4).bufferCount(2)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 20)
            .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 12, 20)
            .attribute(VertexBuffer.VertexAttribute.UV1, 0, VertexBuffer.AttributeType.FLOAT2, 12, 20)
            .attribute(VertexBuffer.VertexAttribute.COLOR, 1, VertexBuffer.AttributeType.UBYTE4, 0, 4).normalized(VertexBuffer.VertexAttribute.COLOR).build(engine).also(points::add)
        loose.setBufferAt(engine, 1, bytes(RingShow.GLYPHS * 16) {
            for (i in 0 until RingShow.GLYPHS) for (k in 0..3) {
                for (c in 0..2) put((Tone.light(TONES[RingShow.shade(i)][c]) * 255 + 0.5f).toInt().toByte())
                put(-1)
            }
        })
        val order = order(RingShow.GLYPHS * 6) { for (i in 0 until RingShow.GLYPHS) for (k in SQUARE) putShort((i * 4 + k).toShort()) }
        fill(-1f)
        val letters = mask(ACROSS * PX, DOWN * PX, Mask.glyphs(ACROSS, PX, 54f, 1f, 1f))
        cloud = Veil(easel.hang(0, loose, order, paint("glyphs", letters.texture), Box(0f, 0f, 0f, 16f, 16f, 16f), turn = 6), paints.last(), 1f, 1f, 1f)

        val square = order(6) { for (k in SQUARE) putShort(k.toShort()) }
        val sheet = sheet(4) { for ((x, y) in CORNERS) point(x, y, 0f, (x + 1) / 2, (1 - y) / 2) }
        fun flat(name: String, light: Texture?, turn: Int) = easel.hang(0, sheet, square, paint(name, light), Box(0f, 0f, 0f, 1f, 1f, 0.01f), turn = turn)
        glow = Veil(flat("glow", round(0f to 0.62f, 0.25f to 0.34f, 0.55f to 0.1f, 1f to 0f), 4), paints.last(), 0.05f, 1f, 0.36f)
        place(glow.entity, 4.6f, 0f, 0f, 0f, -1.6f)
        val wave = round(0f to 0f, 0.7f to 0f, 0.9f to 0.22f, 0.965f to 1f, 0.985f to 0.5f, 1f to 0f)
        waves = List(RingShow.WAVES) { Veil(flat("wave", wave, 5), paints.last(), 0.45f, 1f, 0.65f) }
        white = Veil(flat("white", null, 7), paints.last(), 0.9f, 1f, 0.94f)

        // A length of tunnel, read from within like the wall of the Ring; darker and darker as it goes down.
        val length = sheet((AROUND + 1) * 2) {
            for (j in 0..1) for (i in 0..AROUND) {
                val a = -i / AROUND.toDouble() * 2 * PI
                point(cos(a).toFloat() * 0.86f, (j * 2 - 1) * LONG / 2, -sin(a).toFloat() * 0.86f, i / AROUND.toFloat() * 12, 4f - j * 4)
            }
        }
        val round = order(AROUND * 6) { for (i in 0 until AROUND) for (k in intArrayOf(i, i + 1, i + AROUND + 1, i + 1, i + AROUND + 2, i + AROUND + 1)) putShort(k.toShort()) }
        val over = Mask.smooth(TextureSampler.WrapMode.REPEAT)
        tube = List(BANDS) { i ->
            val near = (1 - i / BANDS.toFloat()).pow(1.5f)
            val entity = easel.hang(tunnel, length, round, paint("tunnel", code, over), Box(0f, 0f, 0f, 1f, LONG, 1f), turn = 5)
            place(entity, 1f, 0f, 0f, -0.25f - (i + 0.5f) * LONG, 0f)
            Veil(entity, paints.last(), 0.42f * near, near, 0.55f * near)
        }
    }

    private fun paint(name: String, light: Texture?, how: TextureSampler = once): MaterialInstance {
        return easel.paint(name, true, true).also {
            if (light != null) {
                it.setParameter("baseColorMap", light, how)
                it.setParameter("baseColorIndex", 0)
            }
            paints += it
        }
    }

    /** `t` is the show's own clock, less than 0 when nothing plays; the camera is where the player's eye is. */
    fun step(t: Float, now: RingShow.Frame, x: Float, y: Float, z: Float) {
        val on = t >= 0 && t < RingShow.END
        if (!on && !this.on) return
        this.on = on
        cloud.show(on)
        if (on) fill(t)
        glow.fade(if (on) now.glow else 0f)
        white.fade(if (on) now.white else 0f)
        if (now.white > 0) place(white.entity, 20f, 0f, x, y, z - 0.4f)
        for ((i, wave) in waves.withIndex()) {
            val strong = if (on) RingShow.strong(i, t) else 0f
            wave.fade(strong)
            // Flat round the Ring as it leans, but for the echo, which faces the player.
            if (strong > 0) place(wave.entity, RingShow.wide(i, t), if (i == 1) 0f else RingShow.REST - PI.toFloat() / 2, 0f, 0f, 0f)
        }
        for (band in tube) band.fade(if (on) now.tunnel else 0f)
        // The code repeats: sliding by one height of it, for ever, looks like going on.
        if (on && now.tunnel > 0) place(tunnel, 1f, 0f, 0f, (t - RingShow.DIVE) * 5.2f % STRIP, 0f)
    }

    /** That big, leaning that much towards the player, there. */
    private fun place(entity: Int, size: Float, lean: Float, x: Float, y: Float, z: Float) {
        at.fill(0f)
        at[0] = size
        at[5] = cos(lean) * size
        at[6] = sin(lean) * size
        at[9] = -sin(lean) * size
        at[10] = cos(lean) * size
        at[12] = x
        at[13] = y
        at[14] = z
        at[15] = 1f
        engine.transformManager.let { it.setTransform(it.getInstance(entity), at) }
    }

    private fun fill(t: Float) {
        val wide = 1f / ACROSS
        val tall = 1f / DOWN
        var k = 0
        for (i in 0 until RingShow.GLYPHS) {
            RingShow.spark(i, t, spark)
            val half = spark.size / 2
            val u = spark.glyph % ACROSS * wide
            val v = spark.glyph / ACROSS * tall
            for (c in 0..3) {
                val right = c == 1 || c == 2
                val up = c > 1
                corners[k++] = spark.x + if (right) half else -half
                corners[k++] = spark.y + if (up) half else -half
                corners[k++] = spark.z
                corners[k++] = if (right) u + wide else u
                corners[k++] = if (up) v else v + tall
            }
        }
        page = (page + 1) % pages.size
        written[page].apply { clear(); put(corners) }
        pages[page].clear()
        loose.setBufferAt(engine, 0, pages[page])
    }

    private fun mask(wide: Int, high: Int, cover: ByteArray) = Mask(engine, wide, high).also {
        it.draw(cover)
        masks += it
    }

    /** Light that changes from the middle to the edge. */
    private fun round(vararg stops: Pair<Float, Float>): Texture {
        val cover = ByteArray(ROUND * ROUND)
        for (j in 0 until ROUND) for (i in 0 until ROUND) {
            val far = hypot(i + 0.5f - ROUND / 2, j + 0.5f - ROUND / 2) / (ROUND / 2 - 1)
            val next = stops.indexOfFirst { it.first >= far }
            if (next < 0) continue
            val (to, light) = stops[next]
            val (from, before) = stops[maxOf(0, next - 1)]
            cover[j * ROUND + i] = ((if (to > from) before + (light - before) * (far - from) / (to - from) else light) * 255 + 0.5f).toInt().toByte()
        }
        return mask(ROUND, ROUND, cover).texture
    }

    private fun bytes(size: Int, fill: ByteBuffer.() -> Unit): ByteBuffer = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder()).apply { fill(); flip() }
    private fun order(count: Int, fill: ByteBuffer.() -> Unit) = easel.order(count, false, bytes(count * 2, fill)).also(orders::add)
    private fun sheet(count: Int, fill: ByteBuffer.() -> Unit) = easel.points(count).also {
        it.setBufferAt(engine, 0, bytes(count * Easel.STRIDE, fill))
        points += it
    }

    private fun ByteBuffer.point(x: Float, y: Float, z: Float, u: Float, v: Float) {
        putFloat(x).putFloat(y).putFloat(z)
        // Facing nowhere: it is in no light but its own.
        putShort(0).putShort(0).putShort(0).putShort(32767)
        putFloat(u).putFloat(v).putInt(-1)
    }

    fun destroy() {
        for (veil in waves + tube + listOf(cloud, glow, white)) easel.drop(veil.entity)
        nodes.forEach(easel::drop)
        paints.forEach(engine::destroyMaterialInstance)
        masks.forEach(Mask::destroy)
        points.forEach(engine::destroyVertexBuffer)
        orders.forEach(engine::destroyIndexBuffer)
    }

    private companion object {
        const val PX = 72
        const val ACROSS = 9
        const val DOWN = 4
        const val ROUND = 512
        const val AROUND = 96
        const val BANDS = 9

        /** The strip of code inside the Ring, one height of it: the tunnel repeats it. */
        const val STRIP = 1.48f * 0.25f
        const val LONG = 4 * STRIP
        val SQUARE = intArrayOf(0, 1, 2, 0, 2, 3)
        val CORNERS = listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)
        val TONES = arrayOf(floatArrayOf(0.85f, 1f, 0.9f), floatArrayOf(0.1f, 1f, 0.36f), floatArrayOf(0f, 0.66f, 0.22f))
    }
}
