package xyz.chromedao.smartssi.chrome

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Between two numbers, at random. */
internal fun any(from: Float, to: Float) = from + Random.nextFloat() * (to - from)

/**
 * The Chrome's acting, ported from the Hub (lib/world/expression.ts and eyes.ts) like iOS's Expression.swift, with the
 * same numbers, so it is the same character on every phone: each expression is a handful of muscles on damped springs,
 * brows lead, the mouth follows, the left side trails the right. Pure numbers; ChromeFigure lays them on the mesh.
 */
enum class Muscle {
    Straight, Sad, Angry, CornerR, CornerL, Oh, Cheeks, Open,
    BrowUpR, BrowUpL, BrowDownR, BrowDownL, BrowAngryR, BrowAngryL, BrowSadR, BrowSadL,
    LidUp, LidAngry, LidSad,

    /** How far each upper lid comes down, 0...1 (a blink adds to it). */
    LidR, LidL,

    /** The head: a tilt toward its left shoulder, a nod down (radians). */
    Tilt, Nod,
}

/** `rate`: quick to startle, slow to settle, the springs' stiffness (1/s). */
enum class Expression(internal val rate: Float, vararg look: Pair<Muscle, Float>) {
    CALM(7f, Muscle.Straight to 0.97f, Muscle.CornerR to 0.22f, Muscle.CornerL to 0.22f),
    SMILE(11f, Muscle.Straight to 0.96f, Muscle.CornerR to 0.95f, Muscle.CornerL to 0.95f, Muscle.Cheeks to 0.7f, Muscle.BrowUpR to 0.18f, Muscle.BrowUpL to 0.18f, Muscle.LidR to 0.05f, Muscle.LidL to 0.05f),
    GRIN(11f, Muscle.Straight to 0.08f, Muscle.CornerR to 0.2f, Muscle.CornerL to 0.2f, Muscle.Cheeks to 0.9f, Muscle.BrowUpR to 0.3f, Muscle.BrowUpL to 0.3f, Muscle.LidR to 0.04f, Muscle.LidL to 0.04f),
    LAUGH(11f, Muscle.CornerR to 0.3f, Muscle.CornerL to 0.3f, Muscle.Cheeks to 1f, Muscle.Open to 0.85f, Muscle.BrowUpR to 0.5f, Muscle.BrowUpL to 0.5f, Muscle.LidR to 0.3f, Muscle.LidL to 0.3f, Muscle.Nod to -0.07f),
    SMIRK(11f, Muscle.Straight to 0.97f, Muscle.CornerL to 1f, Muscle.CornerR to 0.05f, Muscle.BrowUpL to 0.7f, Muscle.BrowDownR to 0.35f, Muscle.LidR to 0.14f, Muscle.Tilt to -0.05f),
    WINK(20f, Muscle.Straight to 0.3f, Muscle.CornerR to 0.6f, Muscle.CornerL to 0.3f, Muscle.Cheeks to 0.8f, Muscle.LidR to 1f, Muscle.BrowDownR to 0.4f, Muscle.BrowUpL to 0.6f, Muscle.Tilt to 0.07f),
    PROUD(11f, Muscle.Straight to 0.97f, Muscle.CornerR to 0.6f, Muscle.CornerL to 0.6f, Muscle.BrowUpR to 0.35f, Muscle.BrowUpL to 0.35f, Muscle.LidR to 0.2f, Muscle.LidL to 0.2f, Muscle.Nod to -0.09f),
    CURIOUS(11f, Muscle.Straight to 0.9f, Muscle.CornerL to 0.3f, Muscle.BrowUpL to 1f, Muscle.BrowDownR to 0.45f, Muscle.LidUp to 0.25f, Muscle.LidR to 0.08f, Muscle.Tilt to 0.1f, Muscle.Nod to 0.03f),
    SURPRISE(22f, Muscle.Oh to 0.9f, Muscle.Open to 0.9f, Muscle.BrowUpR to 1f, Muscle.BrowUpL to 1f, Muscle.LidUp to 1f, Muscle.Nod to -0.05f),
    FOCUS(11f, Muscle.Straight to 1f, Muscle.CornerR to -0.1f, Muscle.CornerL to -0.1f, Muscle.BrowDownR to 0.7f, Muscle.BrowDownL to 0.7f, Muscle.BrowAngryR to 0.25f, Muscle.BrowAngryL to 0.25f, Muscle.LidR to 0.2f, Muscle.LidL to 0.2f, Muscle.Nod to 0.05f),
    SLEEPY(3f, Muscle.Straight to 0.95f, Muscle.LidR to 0.42f, Muscle.LidL to 0.42f, Muscle.BrowUpR to 0.2f, Muscle.BrowUpL to 0.2f, Muscle.Nod to 0.06f),

    // In the player's hand only.
    GIGGLE(11f, Muscle.CornerR to 0.9f, Muscle.CornerL to 0.9f, Muscle.Cheeks to 1f, Muscle.Open to 0.9f, Muscle.BrowUpR to 0.8f, Muscle.BrowUpL to 0.8f, Muscle.LidR to 0.72f, Muscle.LidL to 0.72f, Muscle.Nod to -0.06f),
    BLISS(11f, Muscle.Straight to 0.9f, Muscle.CornerR to 0.9f, Muscle.CornerL to 0.9f, Muscle.Cheeks to 0.9f, Muscle.BrowUpR to 0.5f, Muscle.BrowUpL to 0.5f, Muscle.LidR to 1f, Muscle.LidL to 1f),
    DIZZY(11f, Muscle.Straight to 0.2f, Muscle.Oh to 0.35f, Muscle.Open to 0.25f, Muscle.BrowSadR to 0.7f, Muscle.BrowSadL to 0.7f, Muscle.BrowUpR to 0.6f, Muscle.LidR to 0.5f, Muscle.LidL to 0.2f),
    OUCH(22f, Muscle.Straight to 0.1f, Muscle.CornerR to -0.35f, Muscle.CornerL to -0.35f, Muscle.Cheeks to 0.8f, Muscle.BrowSadR to 0.8f, Muscle.BrowSadL to 0.8f, Muscle.BrowDownR to 0.4f, Muscle.BrowDownL to 0.4f, Muscle.LidR to 0.8f, Muscle.LidL to 0.8f),
    CROSS(11f, Muscle.Straight to 1f, Muscle.CornerR to -0.4f, Muscle.CornerL to -0.4f, Muscle.BrowDownR to 1f, Muscle.BrowDownL to 1f, Muscle.BrowAngryR to 0.9f, Muscle.BrowAngryL to 0.9f, Muscle.LidAngry to 0.7f, Muscle.LidR to 0.15f, Muscle.LidL to 0.15f, Muscle.Nod to 0.05f);

    internal val goals = FloatArray(Muscle.entries.size).also { for ((muscle, weight) in look) it[muscle.ordinal] = weight }
}

class Face {
    private var goals = Expression.CALM.goals
    private val now = goals.copyOf()
    private val speed = FloatArray(now.size)
    private var worn = Expression.CALM
    private var age = 1f
    private var passing: Expression? = null
    private var left = 0f
    private var next = any(2f, 5f)
    private var alone = 0f

    /** The jaw follows the voice: how much it leads, and where it is. */
    private var talk = 0f
    private var jaw = 0f

    /** Breathing phase, radians; the body breathes with it. */
    var breath = 0f
        private set

    operator fun get(muscle: Muscle) = now[muscle.ordinal]

    /** Wear this now, for a moment: a reaction to the player. */
    fun react(expression: Expression, seconds: Float) {
        passing = expression
        left = seconds
        next = any(4f, 8f)
        alone = 0f
    }

    /** `facing`: the Chrome and the player look at each other. */
    fun step(dt: Float, facing: Boolean, touched: Boolean) {
        breath = (breath + dt * TURN / BREATH_SECONDS) % TURN
        alone = if (touched) 0f else alone + dt
        if (passing != null) {
            left -= dt
            if (left <= 0) passing = null
        } else {
            next -= dt
            if (next <= 0) {
                val pick = (if (facing && alone < 12) FRIENDLY else IDLE).random()
                passing = if (pick == worn) Expression.SMILE else pick
                left = if (passing == Expression.WINK) 0.32f else any(1.1f, 2.6f)
                next = any(4f, 10f)
            }
        }
        val want = passing ?: if (alone > DROWSY) Expression.SLEEPY else Expression.CALM
        if (want != worn) {
            worn = want
            age = 0f
            goals = want.goals
        }
        age += dt
        val rate = want.rate
        val inhale = sin(breath)
        // Stable at any frame rate: the spring is stepped in slices no longer than a 120th of a second.
        val slices = max(1, ceil(dt * 120).toInt())
        val h = dt / slices
        for (i in now.indices) {
            if (age < DELAY[i]) continue
            var goal = goals[i]
            // Each breath parts the lips a little.
            if (i == Muscle.Straight.ordinal && goal > 0.5f) goal -= 0.035f + 0.035f * inhale
            repeat(slices) {
                speed[i] += (rate * rate * (goal - now[i]) - 1.7f * rate * speed[i]) * h
                now[i] += speed[i] * h
            }
        }
    }

    /** `loud`: the voice right now, 0 to 1, or less than 0 when it says nothing. */
    fun speak(dt: Float, loud: Float) {
        talk += ((if (loud < 0) 0f else 1f) - talk) * (1 - exp(-14 * dt))
        val want = max(0f, loud)
        jaw += (want - jaw) * (1 - exp(-(if (want > jaw) 45f else 30f) * dt))
    }

    /** A shape's weight: overshoot stays within what the sculpt can do (a corner may also turn down). */
    fun weight(muscle: Muscle): Float {
        if (muscle == Muscle.Open && talk > 0.01f) return min(1.05f, max(0f, this[Muscle.Open] * (1 - 0.8f * talk) + 0.85f * jaw * talk))
        return min(1.05f, max(if (muscle == Muscle.CornerR || muscle == Muscle.CornerL) -0.4f else 0f, this[muscle]))
    }

    private companion object {
        const val TURN = 2 * PI.toFloat()
        const val BREATH_SECONDS = 4.5f

        /** Left alone this long, the lids grow heavy between two passing thoughts. */
        const val DROWSY = 45f
        val IDLE = arrayOf(Expression.SMILE, Expression.CURIOUS, Expression.SMIRK, Expression.SMILE, Expression.PROUD, Expression.FOCUS, Expression.GRIN)
        val FRIENDLY = arrayOf(Expression.GRIN, Expression.WINK, Expression.SMIRK, Expression.CURIOUS, Expression.LAUGH)
        val DELAY = FloatArray(Muscle.entries.size) { i -> (if (i < 8) 0.05f else 0f) + if (Muscle.entries[i].name.endsWith("L")) 0.035f else 0f }
    }
}

/** Living eyes: they rest on a point, jump to the next, tremble a little, and blink every few seconds. */
class Eyes {
    var yaw = 0f
        private set
    var pitch = 0f
        private set
    var lid = 0f
        private set
    private var targetYaw = 0f
    private var targetPitch = 0f
    private var hold = 0.8f
    private var micro = 0.3f
    private var blinkT = -1f
    private var nextBlink = 1.4f
    private var again = false

    private fun closure(t: Float): Float {
        if (t < 0) return 0f
        if (t < CLOSE) return (t / CLOSE) * (t / CLOSE)
        if (t < CLOSE + SHUT) return 1f
        val k = min(1f, (t - CLOSE - SHUT) / OPEN)
        return 1 - k * (2 - k)
    }

    /** `focusYaw`, `focusPitch`: something worth looking at, in the head's frame. `held`: follow it now, do not wander. */
    fun step(dt: Float, focusYaw: Float, focusPitch: Float, held: Boolean) {
        hold -= dt
        micro -= dt
        if (hold <= 0 || held) {
            var x: Float
            var y: Float
            if (held || Random.nextFloat() < 0.75f) {
                x = focusYaw
                y = focusPitch
                hold = any(0.6f, 2.2f)
            } else {
                x = any(-1f, 1f) * MAX_YAW * 0.7f
                y = any(-0.35f, 0.65f) * MAX_PITCH
                if (Random.nextFloat() < 0.3f) {
                    x *= 0.2f
                    y *= 0.2f
                }
                hold = any(0.5f, 2f)
            }
            x = x.coerceIn(-MAX_YAW, MAX_YAW)
            y = y.coerceIn(-MAX_PITCH, MAX_PITCH)
            // Often a blink rides on a large jump.
            if (!held && abs(x - targetYaw) > 0.12f && Random.nextFloat() < 0.35f) blink()
            targetYaw = x
            targetPitch = y
        } else if (micro <= 0) {
            targetYaw += any(-0.006f, 0.006f)
            targetPitch += any(-0.004f, 0.004f)
            micro = any(0.25f, 0.8f)
        }
        val k = 1 - exp(-55 * dt)
        yaw += (targetYaw - yaw) * k
        pitch += (targetPitch - pitch) * k

        nextBlink -= dt
        if (nextBlink <= 0) blink()
        if (blinkT >= 0) {
            blinkT += dt
            if (blinkT > CLOSE + SHUT + OPEN) {
                blinkT = if (again) 0f else -1f
                again = false
            }
        }
        lid = max(closure(blinkT), min(0.12f, max(0f, pitch * 1.4f)))
    }

    private fun blink() {
        if (blinkT >= 0) return
        blinkT = 0f
        again = Random.nextFloat() < 0.12f
        nextBlink = any(2.2f, 6f)
    }

    private companion object {
        const val MAX_YAW = 0.14f
        const val MAX_PITCH = 0.08f
        const val CLOSE = 0.07f
        const val SHUT = 0.03f
        const val OPEN = 0.13f
    }
}
