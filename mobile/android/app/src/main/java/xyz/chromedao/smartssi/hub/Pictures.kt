package xyz.chromedao.smartssi.hub

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** The Chromes' small pictures. Art never changes: each is asked once, then kept with what the phone may clear. */
object Pictures {
    private val seen = LruCache<String, ImageBitmap>(80)
    private val lines = Semaphore(4)

    fun known(address: String): ImageBitmap? = seen[address]

    /** Null when it will not come: another time, perhaps. */
    suspend fun load(context: Context, address: String): ImageBitmap? = seen[address] ?: withContext(Dispatchers.IO) {
        lines.withPermit {
            val folder = File(context.cacheDir, "art").apply { mkdirs() }
            val file = File(folder, MessageDigest.getInstance("SHA-256").digest(address.toByteArray()).joinToString("") { "%02x".format(it) })
            try {
                val bytes = if (file.exists()) file.readBytes() else fetch(address)
                val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (picture == null) file.delete() else if (!file.exists()) {
                    // Whole or not at all.
                    val part = File.createTempFile("art", null, folder)
                    part.writeBytes(bytes)
                    part.renameTo(file)
                }
                picture?.asImageBitmap()?.also { seen.put(address, it) }
            } catch (_: IOException) {
                null
            }
        }
    }

    private fun fetch(address: String): ByteArray {
        val line = URL(address).openConnection() as HttpURLConnection
        try {
            line.connectTimeout = 20_000
            line.readTimeout = 20_000
            line.setRequestProperty("Accept", "image/webp,image/*")
            if (line.responseCode != 200) throw IOException("art answered ${line.responseCode}")
            return line.inputStream.use { it.readBytes() }
        } finally {
            line.disconnect()
        }
    }
}
