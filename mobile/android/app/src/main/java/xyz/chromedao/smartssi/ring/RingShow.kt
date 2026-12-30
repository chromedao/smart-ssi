package xyz.chromedao.smartssi.ring

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import xyz.chromedao.smartssi.chrome.Turn

/**
 * What happens when a Ring connects, second by second: iOS's RingShow, number for number. It draws the code in from all
 * round, goes dark, bursts, turns its hole to the player, swallows the camera into a tunnel of code, and comes back lit.
 * Only numbers here, written over what the caller keeps.
 */
internal object RingShow {
    /** When each part starts, in seconds. The sound (scripts/build-ring-show.py) and the vibration keep the same times. */
    const val HOLD = 1.3f
    const val BURST = 1.42f
    const val DIVE = 2.3f
    const val INSIDE = 2.95f
    const val OUT = 4.2f
    const val END = 6.6f

    /** The page's words come back a little before the last glyph has gone. */
    const val WORDS = 5.3f

    /** How the Ring leans when nobody touches it. */
    const val REST = 0.44f
    private const val FULL = 2 * PI.toFloat()

    class Frame {
        /** The Ring: where it is turned, and how big it is. */
        val turn = FloatArray(4)
        var scale = 1f

        /** Its light (1 is awake, more turns white), and the pace of its code. */
        var light = 1f
        var pace = 1f

        /** The camera: how far, as a share of its usual distance, then in units once it is through; its lens in degrees. */
        var far = 1f
        var past = 0f
        var lens = 22f
        var shake = 0f

        /** White over everything, the glow behind the Ring, and the tunnel, 0 to 1. */
        var white = 0f
        var glow = 0f
        var tunnel = 0f

        internal val a = FloatArray(4)
        internal val b = FloatArray(4)

        fun rest() {
            Turn.about(turn, REST, 1f, 0f, 0f)
            scale = 1f; light = 1f; pace = 1f
            far = 1f; past = 0f; lens = 22f; shake = 0f
            white = 0f; glow = 0f; tunnel = 0f
        }

        init { rest() }
    }

    fun ease(x: Float) = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    fun out(x: Float) = 1 - (1 - x.coerceIn(0f, 1f)).pow(3)
    private fun part(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)

    /** `t` is less than 0 when nothing plays. */
    fun at(t: Float, now: Frame) {
        now.rest()
        if (t < 0 || t >= END) return
        val charge = part(t, 0f, HOLD)
        val turns = 1.5f * FULL
        if (t < OUT) {
            // Faster and faster, then it runs on after the burst.
            var spin = turns * charge.pow(3)
            if (t > HOLD) spin += turns * 3 / HOLD * 0.55f * (1 - exp(-(t - HOLD) / 0.55f))
            val faces = ease(part(t, BURST + 0.1f, DIVE + 0.2f))
            Turn.about(now.a, FULL * out(part(t, BURST, DIVE + 0.2f)), TUMBLE_X, 0f, TUMBLE_Z)
            Turn.about(now.b, REST + (FULL / 4 - REST) * faces, 1f, 0f, 0f)
            Turn.mul(now.a, now.a, now.b)
            Turn.about(now.b, spin, 0f, 1f, 0f)
            Turn.mul(now.turn, now.a, now.b)
        }
        if (t < HOLD) {
            now.scale = 1 - 0.12f * ease(charge)
            // It strains: the light trembles more and more.
            now.light = 0.15f + 1.1f * charge * charge * (0.78f + 0.22f * sin(t * t * 38))
            now.pace = 0.4f + 5 * charge * charge
            now.far = 1 + 0.12f * ease(charge)
            now.shake = 0.05f * charge.pow(4)
            now.glow = 0.35f * charge * charge
        } else if (t < BURST) {
            now.scale = 0.86f
            now.light = 0f
            now.pace = 0f
            now.far = 1.12f
        } else if (t < OUT) {
            val since = t - BURST
            val down = ease(part(t, DIVE, INSIDE + 0.1f))
            now.scale = 1 + 0.2f * exp(-5 * since) * cos(since * 14)
            now.light = 1.05f + 3.4f * exp(-3.2f * since)
            now.pace = 2.2f + 3 * exp(-2 * since)
            now.glow = min(1f, exp(-1.9f * since) * 1.2f) * (1 - down)
            now.shake = 0.32f * exp(-4.5f * since) + 0.008f * down
            now.far = (1 + 0.12f * exp(-7 * since)) * (1 - part(t, DIVE, INSIDE)).pow(2.4f)
            now.past = 0.45f * down
            now.lens = 22 + 76 * down
            now.tunnel = ease(part(t, DIVE + 0.2f, DIVE + 0.5f))
            // The light at the end of it.
            now.white = max(0.85f * exp(-14 * since), part(t, OUT - 0.4f, OUT).pow(3))
        } else {
            val since = t - OUT
            val back = out(part(t, OUT, OUT + 1.5f))
            Turn.about(now.a, REST + 1.5f * (1 - back), 1f, 0f, 0f)
            Turn.about(now.b, -2 * FULL * (1 - out(part(t, OUT, OUT + 2.1f))), 0f, 1f, 0f)
            Turn.mul(now.turn, now.a, now.b)
            now.scale = 1 + 0.14f * exp(-4 * since) * cos(since * 11)
            now.light = 1 + 2.6f * exp(-2.2f * since)
            now.pace = 1 + 2.4f * exp(-1.6f * since)
            now.white = exp(-5.5f * since)
            now.glow = exp(-1.3f * since) * 0.9f * (1 - ease(part(t, END - 1, END)))
            now.shake = 0.12f * exp(-5 * since)
            now.far = 0.42f + 0.58f * back
            now.lens = 22 + 20 * (1 - back)
        }
    }

    /** One at each burst, and an echo. */
    const val WAVES = 3
    private fun waved(i: Int, t: Float) = (t - when (i) { 0 -> BURST; 1 -> BURST + 0.13f; else -> OUT + 0.04f }) / if (i == 1) 1.1f else 0.85f

    /** How open a wave of light is, in Ring radii. */
    fun wide(i: Int, t: Float) = 0.9f + 5.2f * out(waved(i, t))

    /** And how strong. */
    fun strong(i: Int, t: Float): Float {
        val way = waved(i, t)
        return if (t >= END || way <= 0 || way >= 1) 0f else (1 - way).pow(1.6f) * if (i == 1) 0.5f else 0.95f
    }

    // MARK: The glyphs around it

    const val GLYPHS = 460

    class Spark {
        var x = 0f
        var y = 0f
        var z = 0f
        var size = 0f
        var glyph = 0
    }

    /** Always the same number for the same glyph, 0 to 1. */
    private fun hash(i: Int, k: Int) = (sin(i * 127.1 + k * 311.7 + 11.7) * 43758.5453).let { (it - floor(it)).toFloat() }
    private val dice = FloatArray(GLYPHS * 6) { hash(it / 6, it % 6) }

    /** Nearly white, green, or a deeper green. */
    fun shade(i: Int) = dice[i * 6 + 5].let { if (it < 0.16f) 0 else if (it < 0.7f) 1 else 2 }

    private val LEAN_COS = cos(REST)
    private val LEAN_SIN = sin(REST)

    /** Round the Ring, as it leans. */
    private fun Spark.round(angle: Float, radius: Float, up: Float) {
        val deep = sin(angle) * radius
        x = cos(angle) * radius
        y = up * LEAN_COS - deep * LEAN_SIN
        z = up * LEAN_SIN + deep * LEAN_COS
    }

    /** Where glyph `i` is. Its place is worked out from the time alone: nothing to keep, nothing to go wrong. */
    fun spark(i: Int, t: Float, now: Spark) {
        now.x = 0f; now.y = 0f; now.z = 0f
        now.size = 0f
        now.glyph = 0
        if (t < 0 || t >= END) return
        val a = dice[i * 6]
        val b = dice[i * 6 + 1]
        val c = dice[i * 6 + 2]
        val d = dice[i * 6 + 3]
        // Letters and digits, each running at its own pace.
        now.glyph = (a * 36 + t * (6 + 16 * b)).toInt() % 36
        if (t < HOLD) {
            // Drawn in, each in its turn.
            val start = 0.62f * b * HOLD
            val way = part(t, start, start + 0.38f * HOLD + 0.12f * c)
            if (way <= 0 || way >= 1) return
            val near = way.pow(2.2f)
            now.round(FULL * a + 4.5f * near, 0.92f + (1.5f + 2.4f * d) * (1 - near), (c - 0.5f) * 3.4f * (1 - near))
            now.size = 0.17f * min(1f, way * 5) * (1 - 0.6f * near)
        } else if (t < BURST) {
            return
        } else if (t < DIVE + 0.4f) {
            // Thrown out in every direction, some of them at the player.
            val since = t - BURST
            val life = 0.75f + 0.5f * b
            if (since >= life) return
            val go = out(since / life)
            val flat = (c - 0.5f) * 2
            now.round(FULL * a + 0.7f * go, 0.95f + (1.2f + 3.8f * d) * go, flat * flat * flat * 3.6f * go)
            now.z += 5 * go * dice[i * 6 + 4]
            now.size = 0.19f * (1 - go * go) * (0.6f + 0.8f * b)
        } else if (t < OUT) {
            // In the tunnel, rushing past.
            if (i >= 150) return
            val z = -12 + (d * 12 + (t - DIVE) * (9 + 9 * b)) % 12
            now.x = cos(FULL * a) * (0.3f + 0.45f * c)
            now.y = sin(FULL * a) * (0.3f + 0.45f * c)
            now.z = z - 0.8f
            now.size = 0.05f * ease(part(t, INSIDE - 0.2f, INSIDE)) * ease((z + 12) / 4)
        } else {
            // Out again: a crown that turns round the Ring and goes back into it.
            val since = t - OUT
            val home = ease((since - 0.8f - b) / 0.55f)
            if (home >= 1) return
            val open = out(since / 0.7f)
            val radius = 0.95f + (0.32f + 0.85f * d * d) * open
            now.round(FULL * a + 5.5f * (1 - exp(-1.1f * since)) + 1.4f * home, radius + (0.97f - radius) * home, (c - 0.5f) * 0.62f * open * (1 - home))
            now.size = 0.1f * min(1f, since * 7) * (1 - home)
        }
    }

    private const val TUMBLE_X = 0.4819187f
    private const val TUMBLE_Z = 0.8762160f

    // MARK: What the hand feels

    /** One value for each of these, in milliseconds. */
    const val STEP = 10

    /** How strongly the phone shakes, 0 to 1. It strains, stops dead, bursts; the code ticks past in the tunnel; it lands. */
    fun shaking(): FloatArray {
        val out = FloatArray(((OUT + 0.4f) * 1000 / STEP).toInt())
        fun put(from: Float, to: Float, strength: (Float) -> Float) {
            for (i in (from * 1000 / STEP).toInt() until min(out.size, (to * 1000 / STEP).toInt())) out[i] = max(out[i], strength((i * STEP) / 1000f))
        }
        fun hit(at: Float, strength: Float, long: Float = 0.02f) = put(at, at + long) { strength }
        put(0f, HOLD) { t -> 0.75f * if (t < HOLD * 0.6f) 0.1f + 0.3f * t / (HOLD * 0.6f) else 0.4f + 0.6f * (t - HOLD * 0.6f) / (HOLD * 0.4f) }
        put(BURST, BURST + 0.5f) { t -> 0.7f * (1 - 0.5f * (t - BURST) / 0.5f) }
        hit(BURST, 1f, 0.09f)
        put(DIVE + 0.2f, OUT) { 0.2f }
        var at = INSIDE - 0.3f
        var gap = 0.16f
        while (at < OUT - 0.05f) {
            hit(at, 0.6f)
            at += gap
            gap = max(0.05f, gap * 0.9f)
        }
        hit(OUT, 1f, 0.05f)
        hit(OUT + 0.13f, 0.5f)
        hit(OUT + 0.3f, 0.35f)
        return out
    }
}
