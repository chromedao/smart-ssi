package xyz.chromedao.smartssi.film

import android.content.ClipData
import android.content.Intent
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.util.Log
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import xyz.chromedao.smartssi.Big
import xyz.chromedao.smartssi.Dim
import xyz.chromedao.smartssi.Mono
import xyz.chromedao.smartssi.Round
import xyz.chromedao.smartssi.Sign

/** Looking at the film, then sending it. */
@Composable
fun ReelPage(film: Reel.Movie, close: () -> Unit) {
    val context = LocalContext.current
    BackHandler(onBack = close)
    // Nothing behind it is touched.
    Column(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {}.systemBarsPadding().padding(20.dp, 12.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Mono("Your video", Color.White, 20, Modifier.weight(1f).semantics { heading() }, bold = true)
            Round(Sign.CROSS, "Close", touched = close)
        }
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            val shape = RoundedCornerShape(26.dp)
            Box(Modifier.aspectRatio(Lab.WIDE / Lab.HIGH.toFloat(), true).clip(shape).semantics { contentDescription = "Your card, turning" }) {
                AndroidView({ Loop(it, film.file) }, Modifier.fillMaxSize(), onRelease = Loop::release)
                Box(Modifier.fillMaxSize().border(1.dp, Color.White.copy(alpha = 0.14f), shape))
            }
        }
        Big("SHARE", false) {
            val link = FileProvider.getUriForFile(context, "${context.packageName}.film", film.file)
            val send = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, link).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // The phone shows it above the list of apps.
            send.clipData = ClipData.newUri(context.contentResolver, "My Chrome", link)
            context.startActivity(Intent.createChooser(send, "My Chrome"))
        }
        Text("Reels, TikTok, a message, or your photos. Nothing is sent until you choose.", color = Dim, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}

/** The film, again and again, without a sound. */
private class Loop(context: android.content.Context, private val file: File) : TextureView(context), TextureView.SurfaceTextureListener {
    private var player: MediaPlayer? = null

    init { surfaceTextureListener = this }

    override fun onSurfaceTextureAvailable(sheet: SurfaceTexture, width: Int, height: Int) {
        val one = MediaPlayer()
        player = one
        try {
            one.setDataSource(file.path)
            Surface(sheet).let {
                one.setSurface(it)
                it.release()
            }
            one.isLooping = true
            one.setVolume(0f, 0f)
            one.setOnPreparedListener { it.start() }
            one.prepareAsync()
        } catch (e: IOException) { Log.w("film", "does not play", e) }
    }

    override fun onSurfaceTextureSizeChanged(sheet: SurfaceTexture, width: Int, height: Int) {}
    override fun onSurfaceTextureUpdated(sheet: SurfaceTexture) {}
    override fun onSurfaceTextureDestroyed(sheet: SurfaceTexture): Boolean {
        release()
        return true
    }

    fun release() {
        player?.release()
        player = null
    }
}
