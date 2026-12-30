package xyz.chromedao.smartssi.chrome

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** How the phone is held, as the Chrome feels it. */
class Grip(context: Context) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val hold = Hold()
    private var last = 0L
    private var force = 0f
    private var on = false

    /** Development: a lean held by hand. */
    var held: Float? = null
    val side get() = held ?: hold.side

    /** The strongest jolt since last asked, in g. */
    fun jolt() = force.also { force = 0f }

    fun run(now: Boolean) {
        if (now == on) return
        on = now
        sensors.unregisterListener(this)
        hold.clear()
        last = 0
        force = 0f
        if (now) for (type in intArrayOf(Sensor.TYPE_GRAVITY, Sensor.TYPE_LINEAR_ACCELERATION)) {
            sensors.getDefaultSensor(type)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val a = event.values
        if (event.sensor.type == Sensor.TYPE_GRAVITY) {
            val dt = if (last == 0L) 0f else min(0.1f, (event.timestamp - last) / 1e9f)
            last = event.timestamp
            // Android measures what holds the phone up: the other way from the pull itself.
            hold.feel(-a[0] / SensorManager.GRAVITY_EARTH, dt)
        } else force = max(force, sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]) / SensorManager.GRAVITY_EARTH)
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
}

/** How the phone leans, from -1 to 1 each way, against how it has been held for the last seconds. */
class Sway(context: Context) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    var x by mutableFloatStateOf(0f)
        private set
    var y by mutableFloatStateOf(0f)
        private set
    private var restX = Float.NaN
    private var restY = 0f
    private var last = 0L
    private var on = false

    /** Development: a lean held by hand. */
    var held = 0f

    fun run(now: Boolean) {
        if (now && held != 0f) {
            x = held
            return
        }
        if (now == on) return
        on = now
        sensors.unregisterListener(this)
        restX = Float.NaN
        last = 0
        if (now) sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) } else {
            x = 0f
            y = 0f
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        // As the iPhone measures them, and in its sixtieths of a second.
        val nowX = -event.values[0] / SensorManager.GRAVITY_EARTH
        val nowY = -event.values[2] / SensorManager.GRAVITY_EARTH
        val steps = if (last == 0L) 1f else min(6f, (event.timestamp - last) / 1e9f * 60)
        last = event.timestamp
        if (restX.isNaN()) {
            restX = nowX
            restY = nowY
        }
        restX += (nowX - restX) * (1 - exp(-0.012f * steps))
        restY += (nowY - restY) * (1 - exp(-0.012f * steps))
        val soon = 1 - exp(-0.15f * steps)
        val nextX = x + (((nowX - restX) * 2.6f).coerceIn(-1f, 1f) - x) * soon
        val nextY = y + (((nowY - restY) * 2.6f).coerceIn(-1f, 1f) - y) * soon
        // A phone on a table draws nothing again.
        if (abs(nextX - x) + abs(nextY - y) <= 0.0008f) return
        x = nextX
        y = nextY
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
}

/** What the player's hand and ears get back. */
class Touch(private val context: Context) {
    private val motor = context.getSystemService(Vibrator::class.java)
    @Volatile private var takes: Map<String, Take> = emptyMap()
    private var speaking: Take? = null

    /** Every sound ready, so that the first one does not come late. Slow: not on the main thread. */
    fun warm() {
        val all = HashMap<String, Take>()
        for (file in context.assets.list("sounds").orEmpty()) {
            try {
                all[file.removeSuffix(".m4a")] = Take.read(context, "sounds/$file")
            } catch (e: Exception) { Log.w("chrome", "sound $file", e) }
        }
        takes = all
    }

    fun say(line: Voice.Line, take: Int) {
        // One mouth: what it was saying stops short.
        speaking?.stop()
        speaking = takes[line.file(take)]?.also { it.play(0.75f) }
    }

    /** How loud its voice is now, 0 to 1, or less than 0 when it is silent. */
    val heard get() = speaking?.now ?: -1f

    fun play(feel: ChromeFigure.Feel) = when (feel) {
        ChromeFigure.Feel.SLIPPED -> buzz(14, 90)
        ChromeFigure.Feel.LANDED -> {
            buzz(45, 255)
            takes["Thud"]?.play(0.8f) ?: Unit
        }
        ChromeFigure.Feel.TICKLED -> buzz(9, (60..120).random())
        ChromeFigure.Feel.TAPPED -> {
            buzz(16, 110)
            takes["Pop"]?.play(0.35f) ?: Unit
        }
        ChromeFigure.Feel.CROSS -> buzz(24, 210)
    }

    fun poke() = buzz(12, 80)

    private fun buzz(ms: Long, strength: Int) {
        if (!motor.hasVibrator()) return
        // Without a fine motor, a short pulse is a rattle: the phone's own tick is cleaner.
        if (Build.VERSION.SDK_INT >= 29 && !motor.hasAmplitudeControl()) {
            motor.vibrate(VibrationEffect.createPredefined(if (strength > 200) VibrationEffect.EFFECT_HEAVY_CLICK else VibrationEffect.EFFECT_TICK))
        } else motor.vibrate(VibrationEffect.createOneShot(ms, strength))
    }

    fun hush() { speaking?.stop() }

    fun release() {
        takes.values.forEach(Take::release)
        takes = emptyMap()
        speaking = null
    }
}
