package xyz.chromedao.smartssi.film

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import xyz.chromedao.smartssi.CardArt
import xyz.chromedao.smartssi.CardSize
import xyz.chromedao.smartssi.Figure
import xyz.chromedao.smartssi.chrome.Backdrop
import xyz.chromedao.smartssi.chrome.ChromeStage
import xyz.chromedao.smartssi.hub.Look

/** The player's card as a short upright film that loops, made on the phone, ready for Reels, TikTok or a message. */
class Reel(private val context: Context) {
    class Movie(val file: File, internal val key: Any)

    /** What the card says, as it was when the filming began. `wide` and `tall` in points, as on the page. */
    data class Card(val caption: String, val name: String, val figures: List<Figure>, val backdrop: Backdrop, val medals: List<String>, val wide: Float, val tall: Float)

    /** From 0 to 1 while it films. */
    var progress by mutableStateOf<Float?>(null)
        private set
    var failed by mutableStateOf(false)
        private set

    /** The film on screen, to look at and to send. */
    var shown by mutableStateOf<Movie?>(null)
    private var last: Movie? = null
    private var work: Work? = null
    private val hands = Handler(Looper.getMainLooper())
    private val folder = File(context.cacheDir, "film")

    fun make(card: Card, stage: ChromeStage, look: Look?) {
        if (work != null) return
        failed = false
        val key = card to look
        // Nothing changed: the same film.
        last?.takeIf { it.key == key && it.file.exists() }?.let {
            shown = it
            return
        }
        progress = 0f
        work = Work(card, key, stage)
    }

    fun stop() { work?.end(null, false) }

    /** The film, the player's name in it, leaves this phone. */
    fun forget() {
        stop()
        shown = null
        last = null
        folder.deleteRecursively()
    }

    /** One film under way: the stage takes the pictures on the main thread, the lab puts them together on its own. */
    private inner class Work(private val card: Card, private val key: Any, private val stage: ChromeStage) {
        private val thread = HandlerThread("film").apply { start() }
        private val desk = Handler(thread.looper)
        private val part = File(folder, "my-chrome.part")
        private val file = File(folder, "my-chrome.mp4")
        private val started = System.nanoTime()

        /** Pixels of the film in a point of the card. */
        private val dp = Lab.CARD / card.wide
        private val sheetWide = ceil((card.wide + 2 * CardSize.SIDE) * dp).toInt()
        private val sheetHigh = ceil((card.tall + CardSize.OUT + CardSize.HAT) * dp).toInt()

        // The Chrome's picture, as sharp as the film shows it when it comes nearest.
        private val points = card.tall + CardSize.OUT + CardSize.HAT - CardSize.HIDDEN
        private val high = (points * dp * 1.05f).toInt() / 2 * 2
        private val wide = (high * (card.wide + 2 * CardSize.SIDE) / points).toInt() / 2 * 2
        private var lab: Lab? = null
        private lateinit var art: CardArt
        private lateinit var sheet: Bitmap
        private lateinit var photo: Bitmap
        private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val place = RectF()
        private val eye = FloatArray(2)
        @Volatile private var over = false

        init {
            desk.post {
                attempt {
                    folder.mkdirs()
                    art = CardArt(card.caption, card.name, card.figures, card.backdrop, dp)
                    sheet = Bitmap.createBitmap(sheetWide, sheetHigh, Bitmap.Config.ARGB_8888)
                    photo = Bitmap.createBitmap(wide, high, Bitmap.Config.ARGB_8888)
                    lab = Lab(part, wall(context, card.medals), glow(card.backdrop))
                    hands.post { if (!over) stage.film(ChromeStage.Film(FRAMES, Lab.RATE, wide, high, points, ::spin, ::lean, ::take)) }
                }
            }
        }

        private fun attempt(what: () -> Unit) {
            if (over) return
            try { what() } catch (e: Exception) {
                Log.e("film", "stopped", e)
                hands.post { end(null, true) }
            }
        }

        private fun take(frame: Int, pixels: ByteBuffer, done: () -> Unit) {
            desk.post {
                attempt {
                    photo.copyPixelsFromBuffer(pixels)
                    done()
                    val at = frame / FRAMES.toFloat()
                    lean(at, eye)
                    draw()
                    val near = sin(PI.toFloat() * at)
                    lab?.add(sheet, card.wide * dp, card.tall * dp, eye[0], eye[1], 1 + 0.05f * near * near, frame)
                    if (frame < FRAMES - 1) hands.post { if (!over) progress = (frame + 1) / FRAMES.toFloat() } else {
                        lab?.finish()
                        if (!part.renameTo(file)) throw Exception("could not name the film")
                        Log.i("film", "made in ${(System.nanoTime() - started) / 1_000_000} ms")
                        hands.post { end(Movie(file, key), false) }
                    }
                }
            }
        }

        private fun draw() {
            sheet.eraseColor(Color.TRANSPARENT)
            val on = Canvas(sheet)
            val w = card.wide * dp
            val h = card.tall * dp
            on.translate(CardSize.SIDE * dp, sheetHigh - h)
            art.back(on, w, h, eye[0], eye[1])
            place.set(-CardSize.SIDE * dp, h - (CardSize.HIDDEN + points) * dp, w + CardSize.SIDE * dp, h - CardSize.HIDDEN * dp)
            on.drawBitmap(photo, null, place, smooth)
            art.foot(on, w, h)
        }

        /** On the main thread, once: with its film, or without. */
        fun end(movie: Movie?, trouble: Boolean) {
            if (over) return
            over = true
            stage.stop()
            work = null
            progress = null
            failed = trouble
            if (movie != null) {
                last = movie
                shown = movie
            }
            desk.post {
                try { lab?.close() } catch (e: Exception) { Log.w("film", "the lab", e) }
                // Whatever stops it, half a film stays nowhere.
                part.delete()
            }
            thread.quitSafely()
        }
    }

    internal companion object {
        const val FRAMES = 180

        /** Ends as it began, so that the film loops without a seam. */
        fun lean(at: Float, out: FloatArray) {
            out[0] = sin(2 * PI * at).toFloat() * 0.9f
            out[1] = sin(4 * PI * at).toFloat() * 0.45f
        }

        /** One whole turn of the Chrome, in the middle of the film (radians). */
        fun spin(at: Float): Float {
            val x = ((at - 0.24f) / 0.46f).coerceIn(0f, 1f)
            return 2 * PI.toFloat() * x * x * x * (x * (x * 6 - 15) + 10)
        }

        /** What stands under the card, above where the social apps write. */
        private fun wall(context: Context, medals: List<String>): Bitmap {
            val made = Bitmap.createBitmap(Lab.WIDE, Lab.HIGH, Bitmap.Config.ARGB_8888)
            val on = Canvas(made)
            val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            fun picture(path: String) = context.assets.open(path).use { BitmapFactory.decodeStream(it) }
            var y = Lab.FOOT + 52
            if (medals.isNotEmpty()) {
                val side = min(136f, (Lab.WIDE - 220 - 24f * (medals.size - 1)) / medals.size)
                var x = (Lab.WIDE - side * medals.size - 24 * (medals.size - 1)) / 2
                for (one in medals) {
                    on.drawBitmap(picture("medals/$one.png"), null, RectF(x, y, x + side, y + side), smooth)
                    x += side + 24
                }
                y += side + 36
            }
            val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textSize = 42f
                color = Color.WHITE
            }
            val logo = picture("ring/RingLogo.png")
            val tall = 62f * logo.height / logo.width
            val left = (Lab.WIDE - 62 - 18 - pen.measureText(HOME)) / 2
            val line = max(tall, 50f)
            on.drawBitmap(logo, null, RectF(left, y + (line - tall) / 2, left + 62, y + (line + tall) / 2), smooth)
            on.drawText(HOME, left + 80, y + line / 2 - (pen.ascent() + pen.descent()) / 2, pen)
            return made
        }

        private const val HOME = "play.chromes.io"

        /** The light the card throws around it, in its own colours. */
        private fun glow(backdrop: Backdrop): Bitmap {
            val wide = Lab.WIDE + 2 * Lab.MORE.toInt()
            val high = Lab.HIGH + 2 * Lab.MORE.toInt()
            val made = Bitmap.createBitmap(wide, high, Bitmap.Config.ARGB_8888)
            val on = Canvas(made)
            on.drawColor(Color.BLACK)
            fun halo(corner: Int, most: Float, x: Float, y: Float, far: Float) {
                val tint = if (backdrop.plain) 0x006B21 else (backdrop.corner(corner, 0) shl 16) or (backdrop.corner(corner, 1) shl 8) or backdrop.corner(corner, 2)
                // Falls as a real light does: with two stops, its edge drew a circle on the black.
                val stops = IntArray(17) {
                    val fall = 0.5f + 0.5f * cos(PI.toFloat() * it / 16)
                    ((most * fall * fall * 255 + 0.5f).toInt() shl 24) or tint
                }
                on.drawPaint(Paint().apply { shader = RadialGradient(x * wide, y * high, far, stops, null, Shader.TileMode.CLAMP) })
            }
            halo(1, 0.8f, 0.24f, 0.3f, 1050f)
            halo(2, 0.7f, 0.8f, 0.58f, 1000f)
            // A hair of grain, the same for the three colours: without it the film cuts a smooth dark light into bands.
            val row = IntArray(wide)
            var seed = 2_463_534_242u
            for (j in 0 until high) {
                made.getPixels(row, 0, wide, 0, j, wide, 1)
                for (i in 0 until wide) {
                    seed = seed xor (seed shl 13)
                    seed = seed xor (seed shr 17)
                    seed = seed xor (seed shl 5)
                    val add = (seed % 6u).toInt() - 2
                    fun part(shift: Int) = ((row[i] shr shift and 255) + add).coerceIn(0, 255) shl shift
                    row[i] = (255 shl 24) or part(16) or part(8) or part(0)
                }
                made.setPixels(row, 0, wide, 0, j, wide, 1)
            }
            return made
        }
    }
}
