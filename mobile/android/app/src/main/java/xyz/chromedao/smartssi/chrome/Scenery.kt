package xyz.chromedao.smartssi.chrome

import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import com.google.android.filament.gltfio.MaterialProvider
import com.google.android.filament.gltfio.UbershaderProvider
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * What the Chrome stands in. The wall, far away: the soft background of its own picture, which melts into the next one.
 * The floor is only the Chrome's shadow.
 */
internal class Scenery(private val engine: Engine, private val materials: UbershaderProvider, private val scene: Scene) {
    private val wall = EntityManager.get().create()
    private val floor = EntityManager.get().create()
    private val road = EntityManager.get().create()
    private val points: VertexBuffer
    private val order: IndexBuffer
    private val paint: MaterialInstance
    private val shade: MaterialInstance
    private val trace: MaterialInstance
    private val shadow = shadow(WIDE, DEEP) { x, y -> blot(x, y, 115f, 80f, 0.55f) * blot(x + 26, y - 4, 31f, 39f, 0.8f) * blot(x - 26, y - 4, 31f, 39f, 0.8f) }

    /** The bicycle's: a long one, and one where each wheel touches. */
    private val tracks = shadow(128, 313) { x, y ->
        var clear = blot(x, y, 52.5f, 150f, 0.6f)
        // Metres ahead and behind its middle, 142.5 points each; the picture's top is behind.
        for (z in floatArrayOf(0.556f, -0.559f)) clear *= blot(x, y - z * 142.5f, 13f, 35f, 0.9f) * blot(x, y - z * 142.5f, 30f, 60f, 0.4f)
        clear
    }
    private val picture = Texture.Builder().width(SIDE).height(SIDE).levels(1).sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.RGBA16F).build(engine)

    /** One stays with the engine while the next is drawn. */
    private val pages = Array(4) {
        ByteBuffer.allocateDirect(SIDE * SIDE * 16).order(ByteOrder.nativeOrder()).let { b -> Texture.PixelBufferDescriptor(b, Texture.Format.RGBA, Texture.Type.FLOAT) }
    }
    private var page = 0
    private val from = FloatArray(12)
    private val to = FloatArray(12)
    private val now = FloatArray(12)
    private var time = 1f

    init {
        // Place, two sets of texture places, colour: what Filament's ready-made paint reads.
        val corners = ByteBuffer.allocateDirect(4 * STRIDE).order(ByteOrder.nativeOrder())
        for ((x, y) in listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f)) {
            corners.putFloat(x).putFloat(y).putFloat(0f)
            for (i in 0..1) corners.putFloat((x + 1) / 2).putFloat((1 - y) / 2)
            for (i in 0..3) corners.putFloat(1f)
        }
        corners.flip()
        points = VertexBuffer.Builder().vertexCount(4).bufferCount(1)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, STRIDE)
            .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 12, STRIDE)
            .attribute(VertexBuffer.VertexAttribute.UV1, 0, VertexBuffer.AttributeType.FLOAT2, 20, STRIDE)
            .attribute(VertexBuffer.VertexAttribute.COLOR, 0, VertexBuffer.AttributeType.FLOAT4, 28, STRIDE).build(engine)
        points.setBufferAt(engine, 0, corners)
        order = IndexBuffer.Builder().indexCount(6).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine)
        order.setBuffer(engine, ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder()).apply {
            for (i in shortArrayOf(0, 1, 2, 2, 1, 3)) putShort(i)
            flip()
        })
        paint = hang(wall, picture, "wall", 0)
        shade = hang(floor, shadow, "floor", 2)
        trace = hang(road, tracks, "road", 2)
        draw()
        scene.addEntity(wall)
        scene.addEntity(floor)
    }

    /** A picture on a sheet, in no light but its own. `blend`: 0 hides what is behind, 2 lets it through. */
    private fun hang(sheet: Int, picture: Texture, name: String, blend: Int): MaterialInstance {
        val key = MaterialProvider.MaterialKey().apply {
            unlit = true
            doubleSided = true
            hasBaseColorTexture = true
            alphaMode = blend
        }
        val places = IntArray(8)
        key.constrainMaterial(places)
        val paint = checkNotNull(materials.createMaterialInstance(key, places, name, null)) { "no paint for the $name" }
        paint.setParameter("baseColorIndex", 0)
        paint.setParameter("baseColorFactor", 1f, 1f, 1f, 1f)
        paint.setParameter("baseColorMap", picture, TextureSampler(TextureSampler.MinFilter.LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.CLAMP_TO_EDGE))
        RenderableManager.Builder(1).geometry(0, RenderableManager.PrimitiveType.TRIANGLES, points, order).material(0, paint)
            .boundingBox(Box(0f, 0f, 0f, 1f, 1f, 0.01f)).culling(false).castShadows(false).receiveShadows(false).build(engine, sheet)
        engine.transformManager.create(sheet)
        // The portraits are taken without it.
        engine.renderableManager.let { it.setLayerMask(it.getInstance(sheet), 0xff, BEHIND_IT) }
        return paint
    }

    val paints get() = listOf(paint.material, shade.material)

    /** At once before anybody sees it; later with the Chrome's back turned. */
    fun show(backdrop: Backdrop, softly: Boolean) {
        now.copyInto(from)
        for (i in 0 until 12) to[i] = backdrop.corner(i / 3, i % 3).toFloat()
        time = if (softly) -DELAY / LENGTH else 1f
        if (!softly) {
            to.copyInto(now)
            draw()
        }
    }

    fun step(dt: Float) {
        if (time >= 1) return
        time = min(1f, time + dt / LENGTH)
        if (time <= 0) return
        val u = time * time * (3 - 2 * time)
        for (i in 0 until 12) now[i] = from[i] + (to[i] - from[i]) * u
        draw()
    }

    private fun draw() {
        val sheet = pages[page]
        page = (page + 1) % pages.size
        val out = sheet.storage as ByteBuffer
        out.clear()
        // In whole light, not in the 256 steps of a picture: so soft a background would show them.
        gradient(now, SIDE, { out.putFloat(Tone.light(it / 255)) }) { out.putFloat(1f) }
        out.flip()
        picture.setImage(engine, 0, sheet)
    }

    private val at = FloatArray(16)

    /** Right across the picture, whatever the camera does. */
    fun place(middle: Float, away: Float, tilt: Float, fov: Float, aspect: Float) {
        val far = away + BEHIND
        val half = far * tan(Math.toRadians(fov / 2.0)).toFloat() * 1.002f
        val c = cos(tilt)
        val s = sin(tilt)
        at.fill(0f)
        at[0] = half * aspect
        at[5] = half * c
        at[6] = -half * s
        at[9] = s
        at[10] = c
        at[13] = middle - s * BEHIND
        at[14] = -c * BEHIND
        at[15] = 1f
        engine.transformManager.let { it.setTransform(it.getInstance(wall), at) }
    }

    private val under = FloatArray(16).also { it[13] = 0.001f; it[14] = 0.02f; it[15] = 1f }

    private val along = FloatArray(16).also { it[9] = 1f; it[13] = 0.001f; it[15] = 1f }
    private var riding = false
    private var faded = 0f

    /** Where it stands or sits, metres to the side; on wheels turned that way, or that much off the floor. */
    fun shade(side: Float, sit: Float, wheels: Boolean, spin: Float, airborne: Float) {
        if (riding != wheels) {
            riding = wheels
            scene.removeEntity(if (wheels) floor else road)
            scene.addEntity(if (wheels) road else floor)
        }
        if (faded != airborne) {
            faded = airborne
            shade.setParameter("baseColorFactor", 1f, 1f, 1f, 1 - 0.55f * airborne)
        }
        if (wheels) {
            val c = cos(spin)
            val s = sin(spin)
            along[0] = 0.45f * c
            along[2] = -0.45f * s
            along[4] = -1.1f * s
            along[6] = -1.1f * c
            along[12] = side
            engine.transformManager.let { it.setTransform(it.getInstance(road), along) }
            return
        }
        val size = 1 + 0.2f * sit
        under[0] = 0.75f * size
        under[6] = -0.55f * size
        under[9] = 1f
        under[12] = side
        engine.transformManager.let { it.setTransform(it.getInstance(floor), under) }
    }

    /** `clear`: how much light is left at that point, from the middle of the picture. */
    private inline fun shadow(wide: Int, deep: Int, clear: (Float, Float) -> Float): Texture {
        val out = ByteBuffer.allocateDirect(wide * deep * 4)
        // Drawn as the iPhone sees it; Filament lays it over in linear light.
        for (j in 0 until deep) for (i in 0 until wide) {
            out.put(0).put(0).put(5).put(((1 - Tone.light(clear(i + 0.5f - wide / 2f, j + 0.5f - deep / 2f))) * 255 + 0.5f).toInt().toByte())
        }
        out.flip()
        return Texture.Builder().width(wide).height(deep).levels(1).sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.SRGB8_A8).build(engine)
            .also { it.setImage(engine, 0, Texture.PixelBufferDescriptor(out, Texture.Format.RGBA, Texture.Type.UBYTE)) }
    }

    fun destroy() {
        for (sheet in intArrayOf(wall, floor, road)) {
            engine.destroyEntity(sheet)
            EntityManager.get().destroy(sheet)
        }
        engine.destroyMaterialInstance(paint)
        engine.destroyMaterialInstance(shade)
        engine.destroyMaterialInstance(trace)
        engine.destroyTexture(shadow)
        engine.destroyTexture(tracks)
        engine.destroyVertexBuffer(points)
        engine.destroyIndexBuffer(order)
        engine.destroyTexture(picture)
    }

    companion object {
        const val SIDE = 32
        private const val STRIDE = 44
        private const val WIDE = 256
        private const val DEEP = 188
        private const val BEHIND = 12f
        private const val LENGTH = 0.55f
        private const val DELAY = 0.2f

        /** The layer of what is behind the Chrome. */
        const val BEHIND_IT = 2

        private fun blot(x: Float, y: Float, wide: Float, deep: Float, dark: Float): Float {
            val t = min(1f, hypot(x / wide, y / deep))
            return 1 - dark * (1 - t) * (1 - t)
        }

        /** `side` by `side` points between four corners (red, green, blue, 0 to 255): top left, top right, bottom left, bottom right.
         *  Each channel in turn, then the end of the point. */
        inline fun gradient(corners: FloatArray, side: Int, channel: (Float) -> Unit, end: () -> Unit) {
            for (j in 0 until side) for (i in 0 until side) {
                val x = i / (side - 1f)
                val y = j / (side - 1f)
                for (c in 0..2) {
                    val top = corners[c] + (corners[3 + c] - corners[c]) * x
                    val low = corners[6 + c] + (corners[9 + c] - corners[6 + c]) * x
                    channel(top + (low - top) * y)
                }
                end()
            }
        }
    }
}
