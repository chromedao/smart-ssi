package xyz.chromedao.smartssi.chrome

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

// What the Chrome feels in the hand, in pure numbers, the same as iOS's Nerves.swift: ChromeFigure lays them on the body.
// Tested by NervesTest.

internal fun smooth(t: Float): Float {
    val u = t.coerceIn(0f, 1f)
    return u * u * (3 - 2 * u)
}

/** Where a finger lands on it. Left and right are the Chrome's own. */
enum class Zone { HEAD, BELLY, HAND_L, HAND_R, LEG_L, LEG_R }

/** On its feet, or not: the phone is the floor. `side` is how far it leans, radians, positive with the right edge low. */
class Balance {
    enum class State { STANDING, FALLING, DOWN, RISING }
    enum class Event { SLIPPED, LANDED, UP }

    var state = State.STANDING
        private set

    /** Radians toward the low side, metres toward it, and 0 on its feet to 1 on its bottom. */
    var lean = 0f
        private set
    var slide = 0f
        private set
    var sit = 0f
        private set

    /** How hard it fights for its balance, 0 to 1. */
    var panic = 0f
        private set

    /** The steps it takes on the way, in radians of a stride. */
    var stride = 0f
        private set
    private var leanSpeed = 0f
    private var slideSpeed = 0f
    private var clock = 0f
    private var over = 0f
    private var toward = 1f

    /** `reach`: how far it may go before the edge of the picture. `steady`: seen from close up, it only leans. */
    fun step(dt: Float, side: Float, reach: Float, steady: Boolean): Event? {
        val size = abs(side)
        val sign = if (side < 0) -1f else 1f
        var event: Event? = null
        clock += dt

        when (state) {
            State.STANDING -> {
                over = if (size > SPILL && !steady) over + dt else 0f
                if (over > 0.28f) event = topple(sign)
            }
            State.FALLING -> {
                sit = min(1f, clock / DROP)
                sit *= sit
                if (clock >= DROP) {
                    enter(State.DOWN)
                    sit = 1f
                    event = Event.LANDED
                }
            }
            State.DOWN -> {
                // One small bounce, then it waits for the floor to be a floor again.
                sit = 1 - 0.09f * abs(sin(clock * 11)) * exp(-7 * clock)
                if (clock > 1.5f && size < 0.42f) enter(State.RISING)
            }
            State.RISING -> {
                sit = 1 - smooth(clock / RISE)
                if (clock >= RISE) {
                    enter(State.STANDING)
                    sit = 0f
                    event = Event.UP
                }
            }
        }

        val feet = state == State.STANDING
        val push = max(0f, size - SLIP)
        var wantLean = sign * min(0.2f, size * 0.36f)
        var wantSlide = sign * min(reach, push * 1.15f)
        if (state == State.FALLING) wantLean = toward * 0.3f
        if (state == State.DOWN || state == State.RISING) wantLean = side * 0.12f
        if (steady) {
            wantLean *= 0.5f
            wantSlide = 0f
        }
        // Heavy and a little loose: it goes past, and comes back.
        val slices = max(1, ceil(dt * 120).toInt())
        val h = dt / slices
        repeat(slices) {
            leanSpeed += (52 * (wantLean - lean) - 6.4f * leanSpeed) * h
            lean += leanSpeed * h
            slideSpeed += (20 * (wantSlide - slide) - 7.5f * slideSpeed) * h
            slide += slideSpeed * h
        }
        if (abs(slide) > reach) {
            slide = slide.coerceIn(-reach, reach)
            slideSpeed = 0f
        }
        val fear = if (feet) min(1f, push / 0.3f + abs(slideSpeed) * 0.5f) else if (state == State.FALLING) 1f else 0f
        panic += (fear - panic) * (1 - exp(-9 * dt))
        if (feet) stride += (abs(slideSpeed) * 16 + panic * 6) * dt
        return event
    }

    /** Back on its feet and calm, at once. */
    fun rest() {
        enter(State.STANDING)
        lean = 0f; slide = 0f; sit = 0f; panic = 0f; stride = 0f; leanSpeed = 0f; slideSpeed = 0f; over = 0f
    }

    /** Down it goes, on that side. */
    fun topple(sign: Float): Event? {
        if (state != State.STANDING) return null
        enter(State.FALLING)
        over = 0f
        toward = sign
        return Event.SLIPPED
    }

    private fun enter(next: State) {
        state = next
        clock = 0f
    }

    /** Off its feet or not steady yet: no time for anything else. */
    val busy get() = state != State.STANDING

    private companion object {
        /** Beyond this it slides, beyond that it cannot hold. */
        const val SLIP = 0.15f
        const val SPILL = 0.6f
        const val DROP = 0.46f
        const val RISE = 1.05f
    }
}

/** A finger that goes back and forth, not one that turns the Chrome round. */
class Rub {
    private var x = 0f
    private var y = 0f
    private var wayX = 0f
    private var wayY = 0f

    /** When it turned back, the last few times. */
    private val turns = DoubleArray(8)
    private var count = 0

    fun start(atX: Float, atY: Float) {
        x = atX
        y = atY
        wayX = 0f
        wayY = 0f
        count = 0
    }

    /** Points and seconds. True while it rubs. */
    fun move(atX: Float, atY: Float, time: Double): Boolean {
        val dx = atX - x
        val dy = atY - y
        val far = hypot(dx, dy)
        if (far > 9) {
            val nowX = dx / far
            val nowY = dy / far
            if (nowX * wayX + nowY * wayY < -0.3f) {
                if (count == turns.size) drop(1)
                turns[count++] = time
            }
            wayX = nowX
            wayY = nowY
            x = atX
            y = atY
        }
        var old = 0
        while (old < count && time - turns[old] > 0.8) old++
        drop(old)
        return count >= 2
    }

    private fun drop(n: Int) {
        turns.copyInto(turns, 0, n, count)
        count -= n
    }
}

/** What its body does about it, over the way it stands. */
class Posture {
    /** Forward, turned, sideways. */
    val torso = FloatArray(3)
    val head = FloatArray(3)

    /** Left, right. */
    val armOut = FloatArray(2)
    val armTwist = FloatArray(2)
    val armAhead = FloatArray(2)
    val elbow = FloatArray(2)
    val leg = FloatArray(2)
    var shrug = 0f
    var squat = 0f
    var roll = 0f

    fun clear() {
        torso.fill(0f); head.fill(0f)
        armOut.fill(0f); armTwist.fill(0f); armAhead.fill(0f); elbow.fill(0f); leg.fill(0f)
        shrug = 0f; squat = 0f; roll = 0f
    }
}

private fun FloatArray.add(much: Float, a: Float, b: Float) { this[0] += a * much; this[1] += b * much }
private fun FloatArray.add(much: Float, a: Float, b: Float, c: Float) { this[0] += a * much; this[1] += b * much; this[2] += c * much }

/** Tickles, strokes, taps and dizziness. */
class Nerves {
    /** 0 to 1. */
    var tickle = 0f
        private set
    var bliss = 0f
        private set
    var dizzy = 0f
        private set
    var rattle = 0f
        private set

    /** Seconds of laughing without a rest: too much, and its legs give way. */
    var laughing = 0f
        private set

    private var tickled = 0f
    private var stroked = 0f
    private var shaken = 0f
    private var from = 0f

    /** Seconds into each short act, or -1. */
    private var wave = -1f
    private var nose = -1f
    private var oof = -1f
    private var kick = -1f
    private var waveLeft = true
    private var kickLeft = true
    private var clock = 0f
    private var hits = 0f
    private val p = Posture()

    /** Rubbed there; `side` is where the finger is, -1 to 1. */
    fun rub(zone: Zone, side: Float) {
        from = side
        if (zone == Zone.HEAD) stroked = 0.3f else tickled = 0.3f
    }

    fun spin(much: Float) { dizzy = max(dizzy, min(1f, much)) }

    /** Shaken with the phone, in g. */
    fun shake(force: Float) { if (force > 0.9f) shaken = 0.25f }

    /** Tapped there. True when that was once too many. */
    fun tap(zone: Zone): Boolean {
        hits += 1
        when (zone) {
            Zone.HEAD -> nose = 0f
            Zone.BELLY -> oof = 0f
            Zone.HAND_L, Zone.HAND_R -> { wave = 0f; waveLeft = zone == Zone.HAND_L }
            Zone.LEG_L, Zone.LEG_R -> { kick = 0f; kickLeft = zone == Zone.LEG_L }
        }
        if (hits <= 5) return false
        hits = 2f
        return true
    }

    /** Its legs gave way: the count starts again. */
    fun collapse() {
        laughing = 0f
        dizzy = min(dizzy, 0.85f)
    }

    fun rest() {
        tickle = 0f; bliss = 0f; dizzy = 0f; rattle = 0f; laughing = 0f
        tickled = 0f; stroked = 0f; shaken = 0f; from = 0f
        wave = -1f; nose = -1f; oof = -1f; kick = -1f
        clock = 0f; hits = 0f
    }

    private fun after(at: Float, dt: Float, seconds: Float): Float = if (at < 0) -1f else (at + dt / seconds).let { if (it >= 1) -1f else it }

    /** The same posture comes back each time, with new numbers. */
    fun step(dt: Float): Posture {
        clock += dt
        tickled -= dt
        stroked -= dt
        shaken -= dt
        tickle += ((if (tickled > 0) 1f else 0f) - tickle) * (1 - exp(-(if (tickled > 0) 9f else 3.5f) * dt))
        bliss += ((if (stroked > 0) 1f else 0f) - bliss) * (1 - exp(-(if (stroked > 0) 5f else 2.5f) * dt))
        rattle += ((if (shaken > 0) 1f else 0f) - rattle) * (1 - exp(-(if (shaken > 0) 12f else 5f) * dt))
        laughing = if (tickled > 0) laughing + dt else max(0f, laughing - 1.5f * dt)
        dizzy = max(0f, if (shaken > 0) min(1f, dizzy + dt * 0.8f) else dizzy - dt / 3.2f)
        hits = max(0f, hits - dt * 0.9f)

        p.clear()
        // Bent over the finger, elbows in, wriggling away from it, on one foot then the other.
        val t = clock
        val giggle = sin(t * 23)
        p.torso.add(tickle, 0.24f + 0.05f * giggle, 0.12f * sin(t * 11), 0.1f * sin(t * 14) + 0.1f * from)
        p.head.add(tickle, -0.12f + 0.05f * giggle, 0.1f * sin(t * 9), 0.13f * sin(t * 12.5f))
        p.armAhead.add(tickle, -0.5f + 0.08f * giggle, -0.5f - 0.08f * giggle)
        p.elbow.add(tickle, -1.12f + 0.15f * sin(t * 19), -1.12f + 0.15f * sin(t * 17))
        // Over the belly, to guard it.
        p.armTwist.add(tickle, -0.85f, -0.85f)
        p.armOut.add(tickle, 0.1f + 0.05f * giggle, 0.1f + 0.05f * giggle)
        p.shrug += 0.24f * tickle
        p.squat += (0.3f + 0.07f * giggle) * tickle
        p.leg.add(0.4f * tickle, max(0f, sin(t * 10)), max(0f, -sin(t * 10)))
        p.roll += 0.05f * from * tickle

        // The head goes into the hand that strokes it.
        p.head.add(bliss, 0.1f, 0f, -0.17f * from + 0.05f * sin(t * 2.6f))
        p.torso.add(bliss, 0.03f, 0f, -0.04f * from + 0.025f * sin(t * 2.6f))
        p.shrug += 0.08f * bliss

        // The room goes round.
        val round = smooth(dizzy * 1.6f)
        p.head.add(round, 0.16f * cos(t * 4.6f) + 0.06f, 0f, 0.22f * sin(t * 4.6f))
        p.torso.add(round, 0.07f * cos(t * 4.6f - 0.7f), 0f, 0.1f * sin(t * 4.6f - 0.7f))
        p.roll += 0.05f * sin(t * 4.6f - 1.2f) * round
        p.armOut.add(round, 0.3f + 0.12f * sin(t * 4.6f), 0.3f - 0.12f * sin(t * 4.6f))

        // Everything loose flies about.
        p.armOut.add(rattle, 0.7f + 0.5f * sin(t * 31), 0.7f + 0.5f * sin(t * 27))
        p.elbow.add(rattle, -0.5f + 0.4f * sin(t * 25), -0.5f + 0.4f * sin(t * 29))
        p.head.add(rattle, 0.1f * sin(t * 33), 0.12f * sin(t * 21), 0.14f * sin(t * 28))
        p.squat += (0.22f + 0.16f * sin(t * 30)) * rattle

        nose = after(nose, dt, 0.75f)
        if (nose >= 0) {
            // Back from the finger at once, then home, a little past it.
            val back = exp(-5 * nose) * sin(min(1f, nose * 9) * PI.toFloat() / 2) * cos(nose * 7)
            p.head.add(back, -0.3f, 0f, 0.05f)
            p.torso.add(back, -0.09f, 0f, 0f)
            p.armOut.add(max(0f, back), 0.25f, 0.25f)
        }
        oof = after(oof, dt, 0.95f)
        if (oof >= 0) {
            val fold = sin(PI.toFloat() * oof.pow(0.45f))
            p.torso.add(fold, 0.36f, 0f, 0f)
            p.head.add(fold, -0.1f, 0f, 0f)
            p.elbow.add(fold, -1.35f, -1.35f)
            p.armAhead.add(fold, -0.42f, -0.42f)
            p.armTwist.add(fold, -0.85f, -0.85f)
            p.squat += 0.34f * fold
        }
        wave = after(wave, dt, 2.1f)
        if (wave >= 0) {
            val up = smooth(wave / 0.16f) * smooth((1 - wave) / 0.2f)
            val i = if (waveLeft) 0 else 1
            p.armOut[i] += 1.3f * up
            p.armTwist[i] += 1.45f * up
            p.elbow[i] += (-1.35f + 0.42f * sin(wave * 2.1f * 13)) * up
            p.torso[2] += (if (waveLeft) -0.05f else 0.05f) * up
            p.head[2] += (if (waveLeft) 0.08f else -0.08f) * up
        }
        kick = after(kick, dt, 1f)
        if (kick >= 0) {
            val up = smooth(kick / 0.18f) * smooth((1 - kick) / 0.35f)
            p.leg[if (kickLeft) 0 else 1] += (0.95f + 0.12f * sin(kick * 26)) * up
            p.armOut.add(up, 0.55f, 0.55f)
            p.torso[2] += (if (kickLeft) -0.1f else 0.1f) * up
            p.roll += (if (kickLeft) 0.035f else -0.035f) * up
        }
        return p
    }

    companion object { const val HELPLESS = 3.2f }
}

/** How the phone is held: its lean, less the way it has been held for a while. */
class Hold {
    private var rest = 0f
    var side = 0f
        private set

    /** `pull`: gravity along the width of the phone, in g, positive with the right edge low. */
    fun feel(pull: Float, dt: Float) {
        val raw = asin(pull.coerceIn(-1f, 1f))
        // Lying on a sofa, a slanted phone becomes the floor again; held straight, straight is the floor at once.
        rest += (raw - rest) * (1 - exp(-dt / (if (abs(raw) < 0.14f) 0.8f else 9f)))
        side += (raw - rest - side) * (1 - exp(-14 * dt))
    }

    fun clear() {
        rest = 0f
        side = 0f
    }
}

/** What the Chrome says about it, without a word: Sounds plays it. */
class Voice {
    /** `takes` of it, Voice-giggle-1.m4a and on. `weight`: what may be cut short for what, it has only one mouth.
     *  Seconds of the longest take, then of silence before anything as light. `hummed`: said with the lips closed. */
    enum class Line(val takes: Int, internal val weight: Int, internal val sound: Float, internal val rest: Float, val hummed: Boolean = false) {
        GIGGLE(3, 2, 0.80f, 0.12f), LAUGH(2, 2, 1.28f, 0.10f), OH(2, 2, 0.43f, 0.25f), WHOA(2, 3, 0.87f, 0.5f),
        OUCH(2, 4, 0.38f, 0.3f), MMM(2, 1, 1.26f, 1.1f, true), HMPH(1, 3, 0.39f, 0.7f, true), DIZZY(1, 1, 1.35f, 0.8f);

        fun file(take: Int) = "Voice-${name.lowercase()}-$take"
    }

    private var line: Line? = null
    private var left = 0f
    private val last = IntArray(Line.entries.size)

    /** The take of the line just said. */
    var take = 0
        private set

    /** Said once each time it starts, not all along. */
    private var scared = false
    private var giddy = false

    /** The line to play now, in `take`, or null: something that matters more is being said. */
    fun say(new: Line): Line? {
        val now = line
        if (now != null && left > 0 && new.weight <= now.weight) return null
        line = new
        left = new.sound + new.rest
        // Never the same take twice in a row.
        take = 1 + (Math.random() * new.takes).toInt()
        if (take == last[new.ordinal]) take = take % new.takes + 1
        last[new.ordinal] = take
        return new
    }

    /** What goes on by itself while it is tickled, stroked, tilted or dizzy: each 0 to 1, and the seconds it has laughed. */
    fun step(dt: Float, tickle: Float = 0f, laughing: Float = 0f, bliss: Float = 0f, dizzy: Float = 0f, panic: Float = 0f, busy: Boolean = false): Line? {
        left = max(0f, left - dt)
        if (panic < 0.2f) scared = false
        if (dizzy < 0.1f) giddy = false
        if (tickle > 0.3f) return say(if (laughing > 1.8f) Line.LAUGH else Line.GIGGLE)
        if (panic > 0.55f && !scared) {
            scared = true
            return say(Line.WHOA)
        }
        if (bliss > 0.5f) return say(Line.MMM)
        if (dizzy > 0.4f && !busy && !giddy) return say(Line.DIZZY)?.also { giddy = true }
        return null
    }
}
