package xyz.chromedao.smartssi.ring

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.view.MotionEvent
import android.view.VelocityTracker
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.filament.Camera
import com.google.android.filament.EntityManager
import com.google.android.filament.LightManager
import com.google.android.filament.TextureSampler
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan
import xyz.chromedao.smartssi.chrome.Easel
import xyz.chromedao.smartssi.chrome.Machine
import xyz.chromedao.smartssi.chrome.Model
import xyz.chromedao.smartssi.chrome.Shape
import xyz.chromedao.smartssi.chrome.Sky
import xyz.chromedao.smartssi.chrome.Stage
import xyz.chromedao.smartssi.chrome.Turn
import xyz.chromedao.smartssi.chrome.plain

/**
 * The Ring in polished chrome with its black clips (assets/ring/Ring.shape): iOS's RingStage. The code engraved inside
 * runs for as long as the Ring is the player's: faintly while it sleeps, in full light once it is awake, with the groove
 * round its waist. When it connects, RingShow plays.
 */
@SuppressLint("ViewConstructor")
class RingStage(context: Context, machine: Machine) : Stage(context, machine) {
    /** The show is on: the page makes room for it. */
    var showing by mutableStateOf(false)
        private set

    /** Someone looks at it from near: the words would be written on the metal. */
    var near by mutableStateOf(false)
        private set
    var calm = false

    enum class Light { OFF, ASLEEP, AWAKE }

    /** Goes up to its light softly. */
    var light = Light.OFF

    /** Touched, it plays its show again. */
    var tapped: () -> Unit = {}

    /** How lit it is, 0 to 1: the groove, and the code. */
    private var glow = 0f
    private var ink = 0f

    /** Seconds since it woke with less motion asked for; less than 0 when nothing happens. */
    private var flash = -1f

    /** The clock of the show; less than 0 when it is not on. */
    private var clock = -1f

    private val easel = Easel(engine, machine.materials, scene)
    private val ring = easel.node()
    private val inner = EntityManager.get().create()
    private var sky: Sky? = null
    private var model: Model? = null
    private var code: RingCode? = null
    private var sparks: RingSparks? = null
    private val hand = RingHand()
    private val feel = RingFeel(context)
    private var seconds = 0f

    init {
        thread(name = "ring") {
            feel.warm()
            try {
                val shape = Shape.read(context, "ring", "Ring")
                hands.post { if (!gone) build(shape) }
            } catch (e: Exception) { hands.post { fail(e) } }
        }
        contentDescription = "The Chrome Ring, in 3D"
    }

    private fun fail(e: Exception) {
        failed = true
        Log.e("ring", "could not load", e)
    }

    private fun build(shape: Shape) = try {
        sky = Sky(context, engine, "ring/Sky.png", SKY).also { scene.indirectLight = it.light }
        LightManager.Builder(LightManager.Type.POINT).color(0.01f, 1f, 0.133f).intensityCandela(0f).falloff(3f).castShadows(false).build(engine, inner)
        scene.addEntity(inner)
        val code = RingCode(engine).also { code = it }
        val made = Model(easel, shape, ring).also { model = it }
        made.dress { _, paint, on -> if (!paint.flat) on.plain(paint) }
        made.paints.getValue("Logo").run {
            val c = shape.paints.getValue("Logo").color
            setParameter("baseColorFactor", c[0], c[1], c[2], 1f)
        }
        made.paints.getValue("Code").run {
            setParameter("baseColorMap", code.texture, TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR,
                TextureSampler.WrapMode.REPEAT, TextureSampler.WrapMode.CLAMP_TO_EDGE, TextureSampler.WrapMode.CLAMP_TO_EDGE).apply { anisotropy = 8f })
            setParameter("baseColorIndex", 0)
        }
        val round = RingSparks(easel, code.texture, ring).also { sparks = it }
        val all = (made.paints.values.map { it.material } + round.materials).distinctBy { it.nativeObject }
        var left = all.size
        prepare(all) {
            left -= 1
            if (left == 0 && !gone) {
                made.enter()
                drawn = 0
            }
        }
    } catch (e: Exception) {
        fail(e)
    }

    /** It has just connected. With less motion asked for: a burst of light and three soft notes, and nothing moves. */
    fun connect() {
        if (!ready || !awake) return
        if (calm) {
            flash = 0f
            feel.wake()
            return
        }
        clock = 0f
        showing = true
        feel.show()
    }

    /** The player has seen enough: straight to the way out, behind its white. */
    private fun skip() {
        if (clock < 0 || clock >= RingShow.OUT - 0.1f) return
        clock = RingShow.OUT
        feel.skip()
    }

    /** The phone has read something. */
    fun touched() = feel.touched()

    override fun turned(on: Boolean) {
        if (on) return
        feel.hush()
        clock = -1f
        showing = false
        let()
    }

    override fun clear() {
        feel.release()
        sparks?.destroy()
        model?.destroy()
        code?.destroy()
        scene.indirectLight = null
        sky?.destroy()
        easel.drop(inner)
        easel.drop(ring)
    }

    // MARK: Time

    private val show = RingShow.Frame()
    private val a = FloatArray(4)
    private val b = FloatArray(4)
    private val stands = floatArrayOf(0f, 0f, 0f, 1f)
    private val place = FloatArray(3)
    private val size = FloatArray(3)
    private val at = FloatArray(16)

    /** The last notch that clicked, and how long before the next one may. */
    private var notches = 0
    private var quiet = 0f

    /** How much of its breathing is left while it is held. */
    private var calmed = 0f

    /** Development: holds the show at that second. */
    var stopped = -1f
        set(at) {
            field = at
            showing = at >= 0
            if (at < 0) clock = -1f
        }

    /** Half of what the screen shows, from top to bottom, when nothing is near. */
    private val tall get() = max(1.25f / aspect, 1.6f)

    override fun live(dt: Float) {
        val model = model ?: return
        // A slow frame must not skip the burst.
        val dt = min(dt, 0.05f)
        seconds += dt
        val soon = 1 - exp(-2.4f * dt)
        glow += ((if (light == Light.AWAKE) 1f else 0f) - glow) * soon
        ink += ((if (light == Light.AWAKE) 1f else if (light == Light.ASLEEP) 0.34f else 0f) - ink) * soon
        if (stopped >= 0) clock = stopped
        val on = clock >= 0
        RingShow.at(clock, show)

        // Where it stands, breathing a little; then what the hand made of it.
        if (on) hand.back(dt, 7f) else hand.step(dt)
        val notch = (hand.travel / RingHand.NOTCH).toInt()
        quiet -= dt
        if (notch != notches && quiet <= 0) {
            // Fainter as its swing dies.
            feel.click(if (hand.held) 0.8f else min(0.8f, 0.15f + hand.swing / 9))
            notches = notch
            quiet = 0.045f
        }
        calmed += ((if (calm || on || hand.held) 0f else 1f) - calmed) * (1 - exp(-3 * dt))
        Turn.about(a, sin(seconds * 0.55f) * 0.035f * calmed, 1f, 0f, 0f)
        Turn.mul(a, a, show.turn)
        Turn.about(b, sin(seconds * 0.4f) * 0.16f * calmed, 0f, 1f, 0f)
        Turn.mul(a, a, b)
        Turn.mul(stands, hand.turn, a)
        place[1] = sin(seconds * 0.8f) * 0.018f * calmed
        size.fill(show.scale)
        Turn.matrix(at, place, stands, size)
        engine.transformManager.let { it.setTransform(it.getInstance(ring), at) }

        if (on) {
            shine(model, show.light, show.light)
            code?.step(dt, show.pace)
        } else {
            val pulse = if (calm) 0.8f else 0.8f + 0.12f * sin(seconds * 1.7f)
            var burst = 0f
            if (flash >= 0) {
                flash += dt
                burst = 3.2f * min(1f, flash / 0.12f) * exp(-2.6f * max(0f, flash - 0.12f))
                if (flash > 5) flash = -1f
            }
            shine(model, glow * pulse + burst, ink * pulse + burst)
            // It dreams while it sleeps.
            code?.step(dt, if (ink < 0.02f) 0f else ink * if (calm) 0.3f else 1f)
        }

        // The whole Ring, whatever the shape of the screen; the show takes the camera nearer, and through it.
        val away = tall / tan(22 * PI.toFloat() / 360)
        if (!on) hand.watch(dt, stands, tall * aspect / hand.zoom)
        if (hand.zoom > 1.4f && !near) near = true else if (hand.zoom < 1.25f && near) near = false
        val still = ((show.far - 0.05f) / 0.5f).coerceIn(0f, 1f)
        val t = seconds * 60
        val x = hand.aimX + (sin(t * 0.9f) + sin(t * 1.7f)) * 0.5f * show.shake
        val y = hand.aimY - 0.12f * still + (sin(t * 1.3f) + sin(t * 2.1f)) * 0.5f * show.shake
        val z = away * show.far / hand.zoom - show.past
        camera.setProjection(show.lens.toDouble(), aspect.toDouble(), 0.02, 60.0, Camera.Fov.VERTICAL)
        camera.lookAt(x.toDouble(), y.toDouble(), z.toDouble(), x.toDouble(), y.toDouble(), z - 1.0, 0.0, 1.0, 0.0)
        sparks?.step(clock, show, x, y, z)

        if (!on || stopped >= 0) return
        clock += dt
        if (showing && clock > RingShow.WORDS) showing = false
        if (clock >= RingShow.END) clock = -1f
    }

    /** The light runs out of green before it runs out of strength: past 1 it turns white. */
    private fun shine(model: Model, level: Float, text: Float) {
        val over = max(0f, level - 1) * 0.28f
        val on = min(1f, level)
        model.paints.getValue("Light").glow(min(1f, over), min(1f, on + over), min(1f, 0.255f * on + over))
        engine.lightManager.let { it.setIntensityCandela(it.getInstance(inner), LAMP * max(level, text * 0.7f)) }
        val lit = min(1f, text)
        val more = max(0f, text - 1) * 0.28f
        model.paints.getValue("Code").glow(min(1f, 0.16f * (1 - lit) + 0.35f * lit + more), min(1f, 0.17f * (1 - lit) + lit + more), min(1f, 0.2f * (1 - lit) + 0.5f * lit + more))
    }

    // MARK: Fingers

    private val dp = resources.displayMetrics.density
    private var speed: VelocityTracker? = null
    private var pinching = false
    private var moved = false
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f

    /** How far apart two fingers were as they landed, and where. */
    private var apart = 1f
    private var pinchX = 0f
    private var pinchY = 0f

    /** Any way at all under one finger, nearer under two. In points, as on iOS: the numbers are the same. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x / dp
        val y = event.y / dp
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                let()
                moved = false
                startX = x; startY = y
                lastX = x; lastY = y
                speed = VelocityTracker.obtain().apply { addMovement(event) }
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount == 2 && clock < 0) {
                moved = true
                pinching = true
                apart = max(1f, hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0)))
                pinchX = ((event.getX(0) + event.getX(1)) / 2 / max(1, width) - 0.5f) * 2 * aspect * tall
                pinchY = (0.5f - (event.getY(0) + event.getY(1)) / 2 / max(1, height)) * 2 * tall
            }
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(event)
                if (clock >= 0) {
                    lastX = x; lastY = y
                } else if (pinching) {
                    if (event.pointerCount < 2) return true
                    val before = hand.stretched
                    hand.pinch(hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0)) / apart, pinchX, pinchY)
                    // It has come to the end of its run.
                    if (hand.stretched && !before) feel.click(0.6f)
                } else {
                    if (!moved && hypot(x - startX, y - startY) < 4) return true
                    moved = true
                    hand.drag(x - lastX, y - lastY)
                    lastX = x; lastY = y
                }
            }
            MotionEvent.ACTION_POINTER_UP -> if (pinching && event.pointerCount == 2) {
                pinching = false
                hand.unpinch()
                // Where the finger that stays stands is no movement.
                val stays = 1 - event.actionIndex
                lastX = event.getX(stays) / dp
                lastY = event.getY(stays) / dp
                speed?.clear()
            }
            MotionEvent.ACTION_UP -> {
                if (!moved) {
                    performClick()
                } else if (hand.held) speed?.let {
                    it.computeCurrentVelocity(1000)
                    hand.release(it.xVelocity / dp, it.yVelocity / dp)
                }
                let()
            }
            MotionEvent.ACTION_CANCEL -> let()
        }
        return true
    }

    /** Touched during the show, it goes to the end. */
    override fun performClick(): Boolean {
        super.performClick()
        if (clock >= 0) skip() else tapped()
        return true
    }

    private fun let() {
        if (hand.held) hand.unpinch()
        pinching = false
        speed?.recycle()
        speed = null
    }

    private companion object {
        const val SKY = 1.02f
        const val LAMP = 0.6f
    }
}
