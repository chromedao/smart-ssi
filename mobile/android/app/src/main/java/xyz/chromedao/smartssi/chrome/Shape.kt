package xyz.chromedao.smartssi.chrome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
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
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONArray
import org.json.JSONObject

/** How a part looks, as its maker wrote it: linear light. */
internal class Paint(val color: FloatArray, val alpha: Float, val metal: Float, val rough: Float, val glow: FloatArray, val power: Float, val picture: String?, val relief: String?, val light: String?, val flat: Boolean) {
    val lit get() = glow.any { it > 0 }

    companion object {
        fun read(from: JSONObject) = Paint(from.getJSONArray("color").floats(), from.getDouble("alpha").toFloat(), from.getDouble("metal").toFloat(), from.getDouble("rough").toFloat(),
            from.getJSONArray("glow").floats(), from.getDouble("power").toFloat(), from.word("picture"), from.word("relief"), from.word("light"), from.optBoolean("flat"))

        private fun JSONObject.word(name: String) = optString(name).ifEmpty { null }
    }
}

internal fun JSONArray.floats() = FloatArray(length()) { getDouble(it).toFloat() }

/** Puts it on as it is. */
internal fun MaterialInstance.plain(paint: Paint) {
    setParameter("baseColorFactor", paint.color[0], paint.color[1], paint.color[2], paint.alpha)
    setParameter("metallicFactor", paint.metal)
    setParameter("roughnessFactor", maxOf(0.08f, paint.rough))
    setParameter("emissiveFactor", paint.glow[0], paint.glow[1], paint.glow[2])
    setParameter("emissiveStrength", paint.power)
}

/** A picture out of its file, ready for the graphics chip. */
internal class Sheet(val wide: Int, val high: Int, val pixels: ByteBuffer) {
    companion object {
        fun read(context: Context, path: String): Sheet {
            val picture = context.assets.open(path).use(BitmapFactory::decodeStream) ?: throw IOException(path)
            val plain = if (picture.config == Bitmap.Config.ARGB_8888) picture else picture.copy(Bitmap.Config.ARGB_8888, false)
            val pixels = ByteBuffer.allocateDirect(plain.width * plain.height * 4)
            plain.copyPixelsToBuffer(pixels)
            pixels.flip()
            return Sheet(plain.width, plain.height, pixels)
        }
    }
}

/** Something to wear or ride, read and unpacked away from the main thread (mobile/scripts/build-android-shapes.py). */
internal class Shape(val name: String, private val bytes: ByteBuffer, val parts: List<Part>, val paints: Map<String, Paint>, val nodes: Map<String, FloatArray>, val sheets: Map<String, Sheet>) {
    class Part(val node: String, val paint: String, val points: Int, val at: Int, val corners: Int, val order: Int, val wide: Boolean, val box: FloatArray)

    /** Bytes in memory. */
    val weight = bytes.capacity() + sheets.values.sumOf { it.pixels.capacity() }

    fun slice(from: Int, size: Int): ByteBuffer = bytes.duplicate().apply { position(from); limit(from + size) }.slice().order(ByteOrder.nativeOrder())

    companion object {
        /** `folder`: traits or gear. */
        fun read(context: Context, folder: String, name: String): Shape {
            val all = context.assets.open("$folder/$name.shape").use { it.readBytes() }
            val head = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN).getInt(0)
            val notes = JSONObject(String(all, 4, head))
            val body = ByteBuffer.allocateDirect(all.size - 4 - head).put(all, 4 + head, all.size - 4 - head).apply { flip() }
            val paints = notes.getJSONObject("paints").let { p -> p.keys().asSequence().associateWith { Paint.read(p.getJSONObject(it)) } }
            val nodes = notes.optJSONObject("nodes")?.let { n -> n.keys().asSequence().associateWith { n.getJSONArray(it).floats() } }.orEmpty()
            val parts = notes.getJSONArray("parts").let { p -> List(p.length(), p::getJSONObject) }.map {
                Part(it.getString("node"), it.getString("paint"), it.getInt("points"), it.getInt("at"), it.getInt("corners"), it.getInt("order"), it.getBoolean("wide"), it.getJSONArray("box").floats())
            }
            val sheets = paints.values.flatMap { listOfNotNull(it.picture, it.relief, it.light) }.distinct().associateWith { Sheet.read(context, "$folder/$it") }
            return Shape(name, body, parts, paints, nodes, sheets)
        }
    }
}

/** The last shapes read stay at hand. */
internal class Stock(private val context: Context) {
    private val kept = object : LruCache<String, Shape>(48 shl 20) {
        override fun sizeOf(key: String, value: Shape) = value.weight
    }

    /** Away from the main thread. */
    fun take(folder: String, name: String): Shape {
        val key = "$folder/$name"
        return kept[key] ?: Shape.read(context, folder, name).also { kept.put(key, it) }
    }
}

/** Makes paints and drawings for what is not in the Chrome's own file, all of one kind of point. */
internal class Easel(val engine: Engine, private val materials: UbershaderProvider, val scene: Scene) {
    val smooth = TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.REPEAT).apply { anisotropy = 4f }

    fun texture(sheet: Sheet, colour: Boolean): Texture {
        val levels = 32 - Integer.numberOfLeadingZeros(maxOf(sheet.wide, sheet.high))
        return Texture.Builder().width(sheet.wide).height(sheet.high).levels(levels).usage(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE).sampler(Texture.Sampler.SAMPLER_2D)
            .format(if (colour) Texture.InternalFormat.SRGB8_A8 else Texture.InternalFormat.RGBA8).build(engine).also {
                it.setImage(engine, 0, Texture.PixelBufferDescriptor(sheet.pixels, Texture.Format.RGBA, Texture.Type.UBYTE))
                it.generateMipmaps(engine)
            }
    }

    /** `clear` lets what is behind through; `flat` is in no light but its own. */
    fun paint(name: String, clear: Boolean, flat: Boolean = false): MaterialInstance {
        val key = MaterialProvider.MaterialKey().apply {
            unlit = flat
            doubleSided = true
            hasVertexColors = true
            alphaMode = if (clear) 2 else 0
        }
        val places = IntArray(8)
        key.constrainMaterial(places)
        return checkNotNull(materials.createMaterialInstance(key, places, name, null)) { "no paint for $name" }.apply {
            setParameter("baseColorFactor", 1f, 1f, 1f, 1f)
            if (flat) return@apply
            setParameter("metallicFactor", 0f)
            setParameter("roughnessFactor", 1f)
            setParameter("normalScale", 1f)
            setParameter("aoStrength", 1f)
            setParameter("emissiveStrength", 1f)
            setParameter("emissiveFactor", 0f, 0f, 0f)
        }
    }

    fun points(count: Int) = VertexBuffer.Builder().vertexCount(count).bufferCount(1)
        .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, STRIDE)
        .attribute(VertexBuffer.VertexAttribute.TANGENTS, 0, VertexBuffer.AttributeType.SHORT4, 12, STRIDE).normalized(VertexBuffer.VertexAttribute.TANGENTS)
        .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 20, STRIDE)
        .attribute(VertexBuffer.VertexAttribute.UV1, 0, VertexBuffer.AttributeType.FLOAT2, 20, STRIDE)
        .attribute(VertexBuffer.VertexAttribute.COLOR, 0, VertexBuffer.AttributeType.UBYTE4, 28, STRIDE).normalized(VertexBuffer.VertexAttribute.COLOR).build(engine)

    fun order(count: Int, wide: Boolean, corners: ByteBuffer) = IndexBuffer.Builder().indexCount(count)
        .bufferType(if (wide) IndexBuffer.Builder.IndexType.UINT else IndexBuffer.Builder.IndexType.USHORT).build(engine).also { it.setBuffer(engine, corners) }

    /** An empty place, which moves what hangs from it. */
    fun node(from: Int = 0): Int = EntityManager.get().create().also { engine.transformManager.run { if (from == 0) create(it) else create(it, getInstance(from), IDENTITY) } }

    /** `turn`: 0 to 7, the last over the others. */
    fun hang(from: Int, points: VertexBuffer, order: IndexBuffer, paint: MaterialInstance, box: Box, first: Int = 0, count: Int = order.indexCount, turn: Int = 4): Int {
        val entity = node(from)
        RenderableManager.Builder(1).geometry(0, RenderableManager.PrimitiveType.TRIANGLES, points, order, first, count).material(0, paint)
            .boundingBox(box).priority(turn).culling(false).castShadows(false).receiveShadows(false).build(engine, entity)
        return entity
    }

    fun drop(entity: Int) {
        scene.removeEntity(entity)
        engine.destroyEntity(entity)
        EntityManager.get().destroy(entity)
    }

    companion object {
        const val STRIDE = 32
        private val IDENTITY = FloatArray(16).also { for (i in 0..3) it[i * 5] = 1f }
    }
}

/** A shape on stage. `paint` finishes each paint from what its maker wrote. */
internal class Model(private val easel: Easel, private val shape: Shape, from: Int) {
    val name get() = shape.name
    val nodes = HashMap<String, Int>()
    val paints = HashMap<String, MaterialInstance>()
    private val hidden = HashSet<String>()
    private val points = mutableListOf<VertexBuffer>()
    private val orders = mutableListOf<IndexBuffer>()
    private val textures = HashMap<String, Texture>()
    private val drawn = IntArray(shape.parts.size)
    private val at = FloatArray(16).also { for (i in 0..3) it[i * 5] = 1f }

    init {
        val transforms = easel.engine.transformManager
        for ((name, place) in shape.nodes) nodes[name] = easel.node(from).also {
            place.copyInto(at, 12)
            transforms.setTransform(transforms.getInstance(it), at)
        }
        for ((name, paint) in shape.paints) paints[name] = easel.paint(name, paint.alpha < 1, paint.flat).also { made ->
            paint.picture?.let { made.draw("baseColor", texture(it, true)) }
            paint.relief?.let { made.draw("normal", texture(it, false)) }
            paint.light?.let { made.draw("emissive", texture(it, true)) }
        }
        for ((i, part) in shape.parts.withIndex()) {
            val dots = easel.points(part.points).also { it.setBufferAt(easel.engine, 0, shape.slice(part.at, part.points * Easel.STRIDE)) }
            val order = easel.order(part.corners, part.wide, shape.slice(part.order, part.corners * if (part.wide) 4 else 2))
            points += dots
            orders += order
            val b = part.box
            drawn[i] = easel.hang(nodes[part.node] ?: from, dots, order, paints.getValue(part.paint), Box(b[0], b[1], b[2], b[3], b[4], b[5]))
        }
    }

    /** On stage, but for what is hidden. */
    fun enter() { for (i in drawn.indices) if (shape.parts[i].node !in hidden) easel.scene.addEntity(drawn[i]) }

    private fun texture(name: String, colour: Boolean) = textures.getOrPut(name) { easel.texture(shape.sheets.getValue(name), colour) }
    private fun MaterialInstance.draw(what: String, picture: Texture) {
        setParameter("${what}Map", picture, easel.smooth)
        setParameter("${what}Index", 0)
    }

    /** `how` is told the paint's name, what its maker wrote, and what to put it on. */
    fun dress(how: (String, Paint, MaterialInstance) -> Unit) { for ((name, paint) in book) how(name, paint, paints.getValue(name)) }
    val book get() = shape.paints

    /** Shows or hides everything that hangs from that node. */
    fun show(node: String, on: Boolean) {
        if (on) hidden -= node else hidden += node
        for (i in drawn.indices) if (shape.parts[i].node == node) if (on) easel.scene.addEntity(drawn[i]) else easel.scene.removeEntity(drawn[i])
    }

    fun destroy() {
        for (entity in drawn) easel.drop(entity)
        for (node in nodes.values) easel.drop(node)
        // The paints go before the pictures they wear.
        for (paint in paints.values) easel.engine.destroyMaterialInstance(paint)
        for (texture in textures.values) easel.engine.destroyTexture(texture)
        for (one in points) easel.engine.destroyVertexBuffer(one)
        for (one in orders) easel.engine.destroyIndexBuffer(one)
    }
}
