package xyz.chromedao.smartssi

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import xyz.chromedao.smartssi.chrome.Fitting
import xyz.chromedao.smartssi.hub.objects

/** A Chrome the player built from a blank one, with what their own Chromes unlock. */
data class Creation(val id: String = UUID.randomUUID().toString(), val fitting: Fitting = Fitting())

/** The Chromes the player built, the same as iOS's Workshop. They live on this phone: neither the Hub nor the game knows them. */
class Workshop(context: Context) {
    var made by mutableStateOf<List<Creation>>(emptyList())
        private set
    private val faces = mutableStateMapOf<String, ImageBitmap>()
    private val folder = File(context.noBackupFilesDir, "made")
    private val list = File(folder, "made.json")
    private val clerk = Executors.newSingleThreadExecutor()

    init {
        made = try {
            JSONArray(list.readText()).objects().map { Creation(it.getString("id"), Fitting.read(it.getJSONObject("fitting"))) }
        } catch (_: IOException) { emptyList() } catch (e: JSONException) {
            Log.w("chrome", "the creations", e)
            emptyList()
        }
        for (one in made) BitmapFactory.decodeFile(picture(one.id).path)?.let { faces[one.id] = it.asImageBitmap() }
    }

    private fun picture(id: String) = File(folder, "$id.png")

    /** A blank one to build on: the same one until it is touched. */
    fun add(): Creation = made.find { it.fitting.untouched } ?: Creation().also { made = made + it }

    fun keep(id: String, fitting: Fitting) {
        if (made.none { it.id == id && it.fitting != fitting }) return
        made = made.map { if (it.id == id) it.copy(fitting = fitting) else it }
        write()
    }

    fun remove(id: String) {
        made = made.filter { it.id != id }
        faces.remove(id)
        clerk.execute { picture(id).delete() }
        write()
    }

    /** The player is gone: so is what they built. */
    fun wipe() {
        made = emptyList()
        faces.clear()
        clerk.execute { folder.deleteRecursively() }
    }

    fun face(id: String): ImageBitmap? = faces[id]

    fun keep(id: String, face: Bitmap) {
        if (made.none { it.id == id }) return
        faces[id] = face.asImageBitmap()
        file { whole(picture(id)) { out -> face.compress(Bitmap.CompressFormat.PNG, 100, out) } }
    }

    private fun write() {
        // Left blank when the app closes: nothing to keep.
        val text = JSONArray(made.filter { !it.fitting.untouched }.map { JSONObject().put("id", it.id).put("fitting", it.fitting.json()) }).toString()
        file { whole(list) { it.write(text.toByteArray()) } }
    }

    private fun file(how: () -> Unit) = clerk.execute {
        try {
            folder.mkdirs()
            how()
        } catch (e: IOException) { Log.w("chrome", "a creation is not kept", e) }
    }

    /** Whole or not at all. */
    private fun whole(file: File, how: (java.io.OutputStream) -> Unit) {
        val part = File(folder, file.name + ".part")
        part.outputStream().use(how)
        if (!part.renameTo(file)) throw IOException("could not name ${file.name}")
    }
}
