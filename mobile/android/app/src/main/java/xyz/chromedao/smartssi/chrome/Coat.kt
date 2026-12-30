package xyz.chromedao.smartssi.chrome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.android.filament.Engine
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.gltfio.FilamentAsset
import java.nio.ByteBuffer

/** The colours of a Chrome's body: its skin, its outfit from the neck to the wrists, and its circuits. */
data class Colours(val skin: String, val outfit: String, val accent: String)

/**
 * Paints the body like the Hub's lib/world/skins.ts and iOS's Wardrobe. The body's own colour is a small picture made
 * for each Chrome: where the skin shows is drawn once (Bare.png, mobile/scripts/build-android-skin.py).
 */
internal class Coat(private val context: Context, private val engine: Engine, made: FilamentAsset) {
    private val skin = made.instance.materialInstances.filter { !it.name.startsWith("Chrome - Painted") }
    private val body = skin.first { it.name == BODY }
    private val bare: ByteArray by lazy {
        val sheet = context.assets.open("Bare.png").use(BitmapFactory::decodeStream)
        val pixels = IntArray(SIDE * SIDE)
        Bitmap.createScaledBitmap(sheet, SIDE, SIDE, true).getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        ByteArray(pixels.size) { (pixels[it] and 255).toByte() }
    }
    private val sampler = TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.REPEAT).apply { anisotropy = 4f }

    /** How rough it is: satin skin, duller outfit. The same for every Chrome. */
    private var feel: Texture? = null
    private var worn: Texture? = null

    /** The body's picture in these colours. Takes a moment: away from the main thread. */
    fun mix(colours: Colours): ByteBuffer {
        val skin = Tone.linear(colours.skin)
        val outfit = Tone.linear(colours.outfit)
        val steps = Array(256) { i -> ByteArray(3) { c -> Tone.written(outfit[c] + (skin[c] - outfit[c]) * i / 255f).toByte() } }
        return picture { steps[it] }
    }

    /** Red is not read; green is how rough, blue how much of the metal. */
    fun roughness() = Array(256) { i -> byteArrayOf(0, ((0.6f - 0.18f * i / 255f) * 255).toInt().toByte(), 255.toByte()) }.let { steps -> picture { steps[it] } }

    private inline fun picture(colour: (Int) -> ByteArray): ByteBuffer {
        val out = ByteBuffer.allocateDirect(SIDE * SIDE * 4)
        for (b in bare) out.put(colour(b.toInt() and 255)).put(-1)
        out.flip()
        return out
    }

    private fun texture(pixels: ByteBuffer, format: Texture.InternalFormat) = Texture.Builder().width(SIDE).height(SIDE).levels(LEVELS)
        .usage(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE).sampler(Texture.Sampler.SAMPLER_2D).format(format).build(engine).also { it.paint(pixels) }

    private fun Texture.paint(pixels: ByteBuffer) {
        setImage(engine, 0, Texture.PixelBufferDescriptor(pixels, Texture.Format.RGBA, Texture.Type.UBYTE))
        generateMipmaps(engine)
    }

    fun wear(colours: Colours, mixed: ByteBuffer, roughness: ByteBuffer) {
        val light = Tone.linear(colours.accent)
        val own = Tone.linear(colours.skin)
        for (material in skin) {
            material.setParameter("metallicFactor", 0.22f)
            material.setParameter("roughnessFactor", 0.42f)
            material.setParameter("baseColorFactor", own[0], own[1], own[2], 1f)
            material.glow(light[0], light[1], light[2])
        }
        // One picture for good, painted over: Filament may still be drawing with the last one.
        val coat = worn?.also { it.paint(mixed) } ?: texture(mixed, Texture.InternalFormat.SRGB8_A8).also { worn = it }
        val rough = feel ?: texture(roughness, Texture.InternalFormat.RGBA8).also { feel = it }
        body.setParameter("baseColorFactor", 1f, 1f, 1f, 1f)
        body.setParameter("roughnessFactor", 1f)
        body.setParameter("baseColorMap", coat, sampler)
        body.setParameter("metallicRoughnessMap", rough, sampler)
        body.setParameter("baseColorIndex", 0)
        body.setParameter("metallicRoughnessIndex", 0)
    }

    /** The Hub's satin graphite and green markings; eyes and teeth keep their paint. */
    fun graphite() {
        for (material in skin) {
            // #3a3c42, in linear light.
            material.setParameter("baseColorFactor", 0.0423f, 0.0452f, 0.0545f, 1f)
            material.setParameter("metallicFactor", 0.28f)
            material.setParameter("roughnessFactor", 0.5f)
            // #00ff41, as the iPhone shows it.
            material.glow(0f, 1f, 0.075f)
        }
        body.setParameter("baseColorIndex", -1)
        body.setParameter("metallicRoughnessIndex", -1)
    }

    private fun MaterialInstance.glow(r: Float, g: Float, b: Float) {
        setParameter("emissiveFactor", r, g, b)
        setParameter("emissiveStrength", 1.7f)
    }

    /** Once the body is gone. */
    fun destroy() {
        worn?.let(engine::destroyTexture)
        feel?.let(engine::destroyTexture)
    }

    private companion object {
        const val BODY = "Skin - body circuit extension"
        const val SIDE = 256
        const val LEVELS = 9
    }
}
