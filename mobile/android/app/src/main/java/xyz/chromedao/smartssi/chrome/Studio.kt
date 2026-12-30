package xyz.chromedao.smartssi.chrome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import java.nio.ByteBuffer

/** A picture as light, blurred beforehand for each roughness (mobile/scripts/build-android-sky.py): five sizes, six faces each. */
internal class Sky(context: Context, private val engine: Engine, path: String, intensity: Float) {
    private val reflections = Texture.Builder().width(SIZE).height(SIZE).levels(LEVELS).sampler(Texture.Sampler.SAMPLER_CUBEMAP).format(Texture.InternalFormat.SRGB8_A8).build(engine)
    val light: IndirectLight

    init {
        val sheet = context.assets.open(path).use(BitmapFactory::decodeStream)
        var left = 0
        for (level in 0 until LEVELS) {
            val size = SIZE shr level
            val faces = ByteBuffer.allocateDirect(size * size * 6 * 4)
            Bitmap.createBitmap(sheet, left, 0, size, size * 6).copyPixelsToBuffer(faces)
            faces.flip()
            reflections.setImage(engine, level, Texture.PixelBufferDescriptor(faces, Texture.Format.RGBA, Texture.Type.UBYTE), IntArray(6) { it * size * size * 4 })
            left += size
        }
        light = IndirectLight.Builder().reflections(reflections).intensity(intensity).build(engine)
    }

    fun destroy() {
        engine.destroyIndirectLight(light)
        engine.destroyTexture(reflections)
    }

    private companion object {
        const val SIZE = 256
        const val LEVELS = 5
    }
}

/** The Hub's portrait studio (lib/world/portrait.ts), as on iOS: a key from the front left, the brand's green and a
 *  cool blue from behind, and a sky at blue hour with soft boxes that the skin and the eyes reflect. */
internal class Studio(context: Context, private val engine: Engine, private val scene: Scene) {
    private val lamps = mutableListOf<Int>()
    private val sky = Sky(context, engine, "Sky.png", SKY)

    init {
        lamp(0.9f, 1f, 1f, KEY, 2.2f, 2.4f, 3f)
        lamp(0.073f, 1f, 0.205f, GREEN, -3f, 1.2f, -2.2f)
        lamp(0.342f, 0.694f, 1f, BLUE, 3f, 1.6f, -2.4f)
        scene.indirectLight = sky.light
    }

    /** Filament has one sun only: each lamp is a point so far away that its light comes in straight. */
    private fun lamp(r: Float, g: Float, b: Float, lux: Float, x: Float, y: Float, z: Float) {
        val entity = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.POINT).color(r, g, b).position(x * FAR, 0.9f + y * FAR, z * FAR)
            .intensityCandela(lux * FAR * FAR * (x * x + y * y + z * z)).falloff(FAR * 400).castShadows(false).build(engine, entity)
        scene.addEntity(entity)
        lamps += entity
    }

    fun destroy() {
        scene.indirectLight = null
        sky.destroy()
        for (lamp in lamps) {
            engine.destroyEntity(lamp)
            EntityManager.get().destroy(lamp)
        }
    }

    private companion object {
        const val FAR = 20f
        const val KEY = 2.9f
        const val GREEN = 4.2f
        const val BLUE = 2.6f
        const val SKY = 1.1f
    }
}
