package xyz.chromedao.smartssi.ring

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import xyz.chromedao.smartssi.chrome.Turn

/** The Ring in the player's hand, as iOS's RingHand: a finger turns it any way at all, it keeps its swing, and goes back
 *  to its place once it has been left alone. */
internal class RingHand {
    /** Added to how it stands. */
    val turn = floatArrayOf(0f, 0f, 0f, 1f)

    /** Radians a second, about the screen's own axes, sideways and up. */
    private var swingX = 0f
    private var swingY = 0f
    val swing get() = hypot(swingX, swingY)
    var held = false
        private set

    /** How far it has been turned in all, by the finger and its swing: it clicks as it goes, like a dial. */
    var travel = 0f
        private set
    private var alone = 100f

    /** How much nearer two fingers brought it, and what it was when they landed. */
    var zoom = 1f
        private set
    private var pinched = false
    private var fromZoom = 1f
    private var fromX = 0f
    private var fromY = 0f

    /** Where the eye looks, off the middle of the Ring: it is an unit across, or nearly. */
    var aimX = 0f
        private set
    var aimY = 0f
        private set

    /** Seconds before it goes back: someone looking at it from near is given longer. */
    private var wait = PATIENCE

    /** As near as it goes, or as far: one more step only stretches. */
    val stretched get() = zoom > NEAREST || zoom < 1
    val home get() = abs(turn[3]) > 0.99999f && swing < 0.01f && abs(zoom - 1) < 0.01f

    private val step = FloatArray(4)

    private fun roll(x: Float, y: Float) {
        val angle = hypot(x, y)
        if (angle < 1e-6f) return
        travel += angle
        Turn.about(step, angle, x / angle, y / angle, 0f)
        Turn.mul(turn, step, turn)
        val n = 1 / sqrt(turn[0] * turn[0] + turn[1] * turn[1] + turn[2] * turn[2] + turn[3] * turn[3])
        for (i in 0..3) turn[i] *= n
    }

    /** A finger moving right turns it about the vertical, moving down about the horizontal: what is under it follows,
     *  from near as from far. In points. */
    fun drag(x: Float, y: Float) {
        held = true
        swingX = 0f
        swingY = 0f
        alone = 0f
        val grip = GRIP / max(1f, zoom)
        roll(y * grip, x * grip)
    }

    /** Let go, that many points a second. */
    fun release(x: Float, y: Float) {
        held = false
        alone = 0f
        wait = if (zoom > 1.05f) STUDY else PATIENCE
        val grip = GRIP / max(1f, zoom)
        swingX = y * grip
        swingY = x * grip
        val speed = swing
        if (speed > FASTEST) {
            swingX *= FASTEST / speed
            swingY *= FASTEST / speed
        }
    }

    /** Two fingers, this many times further apart than when they landed, there: what is between them stays between them.
     *  `x` and `y` are measured as if nothing was near. Past either end it gives a little. */
    fun pinch(by: Float, x: Float = 0f, y: Float = 0f) {
        if (!pinched) {
            pinched = true
            fromZoom = zoom
            fromX = aimX
            fromY = aimY
        }
        held = true
        swingX = 0f
        swingY = 0f
        alone = 0f
        val asked = fromZoom * max(by, 0.01f)
        zoom = if (asked > NEAREST) NEAREST * (1.18f - 0.18f * exp(1 - asked / NEAREST)) else if (asked < 1) 1 - 0.25f * (1 - asked) else asked
        aimX = fromX + x * (1 / fromZoom - 1 / zoom)
        aimY = fromY + y * (1 / fromZoom - 1 / zoom)
        rein()
    }

    fun unpinch() {
        pinched = false
        release(0f, 0f)
    }

    /** Never further from the middle than coming nearer allows. */
    private fun rein() {
        val most = max(0f, 1 - 1 / zoom) * 1.3f
        val far = hypot(aimX, aimY)
        if (far > most) {
            aimX *= most / max(far, 1e-6f)
            aimY *= most / max(far, 1e-6f)
        }
    }

    private val across = FloatArray(3)
    private val along = FloatArray(3)

    /** From near, one could be left looking through its hole at nothing: the eye keeps some of the Ring before it.
     *  `stands` is how the Ring stands, `wide` half of what the screen shows of it across. */
    fun watch(dt: Float, stands: FloatArray, wide: Float) {
        rein()
        if (zoom <= 1.02f) return
        Turn.act(across, stands, 0.93f, 0f, 0f)
        Turn.act(along, stands, 0f, 0f, 0.93f)
        var least = Float.MAX_VALUE
        var bestX = 0f
        var bestY = 0f
        for (k in 0 until 48) {
            val s = SIN[k]
            val c = SIN[(k + 12) % 48]
            val x = across[0] * s + along[0] * c - aimX
            val y = across[1] * s + along[1] * c
            // The one facing us, and the lower one, when it is all the same.
            val cost = hypot(x, y - aimY) - (across[2] * s + along[2] * c) * 0.02f + y * 0.01f
            if (cost < least) {
                least = cost
                bestX = x
                bestY = y - aimY
            }
        }
        val gap = hypot(bestX, bestY)
        val free = wide * 0.45f
        if (gap > free) {
            val go = (gap - free) / gap * (1 - exp(-9 * dt))
            aimX += bestX * go
            aimY += bestY * go
        }
    }

    fun step(dt: Float) {
        if (held) return
        if (stretched) zoom += (zoom.coerceIn(1f, NEAREST) - zoom) * (1 - exp(-11 * dt))
        roll(swingX * dt, swingY * dt)
        val fade = exp(-1.7f * dt)
        swingX *= fade
        swingY *= fade
        alone += dt
        if (alone > wait) back(dt, 2.2f * RingShow.ease((alone - wait) / 1.2f))
    }

    /** Towards its place, by the shorter way. */
    fun back(dt: Float, rate: Float) {
        val fade = exp(-rate * dt)
        swingX *= fade
        swingY *= fade
        Turn.slerp(turn, turn, NOWHERE, 0, 1 - fade)
        zoom += (1 - zoom) * (1 - fade)
        aimX *= fade
        aimY *= fade
    }

    companion object {
        const val NOTCH = PI.toFloat() / 10
        const val NEAREST = 3.4f

        /** How far it turns under a finger, radians a point; seconds before it goes back. */
        const val GRIP = 0.0105f
        const val PATIENCE = 5f
        const val STUDY = 12f
        private const val FASTEST = 14f
        private val NOWHERE = floatArrayOf(0f, 0f, 0f, 1f)
        private val SIN = FloatArray(48) { sin(it / 24.0 * PI).toFloat() }
    }
}
