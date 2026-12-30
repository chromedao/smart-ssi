package xyz.chromedao.smartssi.chrome

import android.content.Context
import android.util.Log
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import java.io.IOException
import java.nio.ByteBuffer
import org.json.JSONException
import xyz.chromedao.smartssi.hub.Look

/**
 * The Hub's head accessories (mobile/scripts/build-android-shapes.py), painted like its lib/world/head-wear.ts and iOS's
 * Wardrobe. They hang from `head`, which the figure moves.
 */
internal class Wardrobe(private val context: Context, private val easel: Easel, private val stock: Stock) {
    val head = easel.node()
    private val worn = LinkedHashMap<String, Model>()

    /** The hairs of a lock: how dark it is between them, and their relief. */
    private var hairs: List<Texture> = emptyList()
    private val dark = lazy { easel.texture(Sheet(1, 1, ByteBuffer.allocateDirect(4)), false) }

    /** What the pieces need. */
    class Read(val shapes: Map<String, Shape>, val hairs: List<Sheet>)

    /** Away from the main thread. */
    fun read(pieces: List<Look.Piece>): Read {
        val shapes = pieces.mapNotNull { (model) ->
            try { stock.take("traits", model) } catch (e: IOException) {
                Log.w("chrome", "no accessory $model in this version")
                null
            } catch (e: JSONException) {
                Log.e("chrome", "accessory $model", e)
                null
            }
        }
        val combed = shapes.any { shape -> shape.paints.keys.any { it.startsWith(HAIR) } }
        return Read(shapes.associateBy { it.name }, if (combed) listOf("hair-shade", "hair-relief").map { Sheet.read(context, "traits/$it.png") } else emptyList())
    }

    /** In place of what it wears. Another colour of the same model is only painted again. */
    fun wear(pieces: List<Look.Piece>, read: Read) {
        if (hairs.isEmpty() && read.hairs.isNotEmpty()) hairs = listOf(easel.texture(read.hairs[0], true), easel.texture(read.hairs[1], false))
        val wanted = pieces.map { it.model }
        for (old in worn.keys.filter { it !in wanted }) worn.remove(old)?.destroy()
        for (piece in pieces) {
            val model = worn[piece.model] ?: read.shapes[piece.model]?.let { Model(easel, it, head).also { made ->
                made.enter()
                worn[piece.model] = made
            } } ?: continue
            model.dress { name, paint, on -> paint(name, paint, on, piece) }
        }
    }

    private fun paint(name: String, paint: Paint, on: MaterialInstance, piece: Look.Piece) {
        val tinted = name.startsWith("Tint")
        val color = Tone.repainted(if (tinted) Tone.linear(piece.tint) else paint.color, piece.mono)
        if (name.startsWith(HAIR)) {
            // Fine strands along each lock, and the shade between the locks.
            on.setParameter("baseColorFactor", color[0] * SHADE, color[1] * SHADE, color[2] * SHADE, 1f)
            on.setParameter("roughnessFactor", 0.56f)
            on.setParameter("metallicFactor", 0f)
            on.setParameter("baseColorMap", hairs[0], easel.smooth)
            on.setParameter("baseColorIndex", 0)
            on.setParameter("normalMap", hairs[1], easel.smooth)
            on.setParameter("normalIndex", 0)
            on.setParameter("normalScale", 0.3f)
            on.setParameter("occlusionMap", dark.value, easel.smooth)
            on.setParameter("aoIndex", 0)
            on.setParameter("aoStrength", 0.45f)
            return
        }
        on.plain(paint)
        on.setParameter("baseColorFactor", color[0], color[1], color[2], paint.alpha)
        if (!paint.lit) return
        val glow = Tone.repainted(if (tinted) Tone.neon(piece.tint) else paint.glow, piece.mono)
        on.setParameter("emissiveFactor", glow[0], glow[1], glow[2])
    }

    fun destroy() {
        for (model in worn.values) model.destroy()
        worn.clear()
        easel.drop(head)
        for (one in hairs) easel.engine.destroyTexture(one)
        if (dark.isInitialized()) easel.engine.destroyTexture(dark.value)
    }

    private companion object {
        const val HAIR = "Tint_Hair"
        const val SHADE = 1.35f
    }
}
