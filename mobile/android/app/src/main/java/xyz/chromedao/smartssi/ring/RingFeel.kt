package xyz.chromedao.smartssi.ring

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import kotlin.math.roundToInt
import xyz.chromedao.smartssi.chrome.Take

/** What the player hears and feels while their Ring connects, on the clock of RingShow, and as they turn it. */
internal class RingFeel(private val context: Context) {
    private val motor = context.getSystemService(Vibrator::class.java)
    @Volatile private var takes: Map<String, Take> = emptyMap()
    @Volatile private var ticks: List<Take> = emptyList()
    @Volatile private var gone = false
    private var tick = 0
    private var playing: Take? = null

    /** The whole show in the hand, made once. */
    private val shaking = if (motor.hasVibrator()) shake(motor.hasAmplitudeControl()) else null

    /** Every sound ready. Slow: not on the main thread. */
    fun warm() = try {
        val all = listOf(SHOW, WAKE).associateWith { Take.read(context, "ring/$it.m4a", false) }
        // One after the other: a click never cuts the one before.
        val clicks = List(4) { Take.read(context, "ring/RingTick.m4a") }
        takes = all
        ticks = clicks
        if (gone) release()
        Unit
    } catch (e: Exception) {
        Log.w("ring", "no sound", e)
        Unit
    }

    /** One notch of the Ring as it is turned. */
    fun click(strength: Float) {
        if (motor.hasVibrator()) when {
            Build.VERSION.SDK_INT >= 30 && motor.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK) ->
                motor.vibrate(VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, strength.coerceIn(0.05f, 1f)).compose())
            motor.hasAmplitudeControl() -> motor.vibrate(VibrationEffect.createOneShot(8, (strength * 150).roundToInt().coerceIn(1, 255)))
            // Without a fine motor, a short pulse is a rattle: the phone's own tick is cleaner.
            Build.VERSION.SDK_INT >= 29 -> motor.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        }
        if (ticks.isEmpty()) return
        tick = (tick + 1) % ticks.size
        ticks[tick].play(strength * 0.35f)
    }

    /** The phone has read something: the player may let go. */
    fun touched() {
        if (!motor.hasVibrator()) return
        motor.vibrate(if (Build.VERSION.SDK_INT >= 29) VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK) else VibrationEffect.createOneShot(20, 180))
    }

    fun show() {
        play(SHOW)
        shaking?.let(motor::vibrate)
    }

    /** With less movement asked for, or once the player has seen enough. */
    fun wake() = play(WAKE)

    private fun play(name: String) {
        playing?.stop()
        playing = takes[name]?.also { it.play(1f) }
    }

    /** Straight to the last notes. */
    fun skip() {
        motor.cancel()
        wake()
    }

    /** At once: the page has gone. */
    fun hush() {
        motor.cancel()
        playing?.stop()
        playing = null
    }

    fun release() {
        gone = true
        hush()
        (takes.values + ticks).forEach(Take::release)
        takes = emptyMap()
        ticks = emptyList()
    }

    companion object {
        private const val SHOW = "RingShow"
        private const val WAKE = "RingWake"

        /** The motor's own way to tell it: how long each strength lasts. A motor that is only on or off keeps the strong parts. */
        fun beats(strengths: FloatArray, fine: Boolean): Pair<LongArray, IntArray> {
            val long = ArrayList<Long>()
            val strong = ArrayList<Int>()
            for (one in strengths) {
                val level = if (fine) (one * 24).roundToInt() * 255 / 24 else if (one >= 0.4f) 255 else 0
                if (strong.lastOrNull() == level) long[long.lastIndex] += RingShow.STEP.toLong() else {
                    long += RingShow.STEP.toLong()
                    strong += level
                }
            }
            return long.toLongArray() to strong.toIntArray()
        }

        private fun shake(fine: Boolean) = beats(RingShow.shaking(), fine).let { (long, strong) -> VibrationEffect.createWaveform(long, strong, -1) }
    }
}
