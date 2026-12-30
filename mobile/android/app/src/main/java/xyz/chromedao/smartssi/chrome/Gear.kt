package xyz.chromedao.smartssi.chrome

import android.content.Context
import com.google.android.filament.Box
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import org.json.JSONException
import org.json.JSONObject

/**
 * What the game lends a Chrome to go further with, the same as iOS's Gear.swift. Models, pictures and poses are the
 * Hub's own, taken from its code by mobile/scripts/build-gear.mjs.
 */
enum class Gear(
    val title: String,
    /** Where to look, for a player who has not found it. The game does not name the bicycle before it is built. */
    val clue: String,
    val secret: Boolean,
    /** The side to see it from, and how wide it is (metres). */
    val spin: Float,
    val width: Float,
    /** How far to bring it on the turntable, so that its middle is on the axle. */
    val ahead: Float,
    /** From its lowest point to the top of a hat, and the middle of what there is to see. */
    val tall: Float,
    val middle: Float,
) {
    WINGSUIT("Wingsuit", "It waits for you in the Hub.", false, 0.42f, 1.76f, 0.06f, 1.96f, 1.04f),
    BICYCLE("Bicycle", "Something waits deep under the Hub.", true, 0.95f, 1.92f, -0.19f, 1.76f, 0.88f);

    /** As the Hub writes it. */
    val id = name.lowercase()
    val picture get() = "gear/gear-$id.webp"
}

/** How the game holds the body: each joint's turn from the rest pose, in the Hub's axes, seen from its parent. */
class Stance {
    val turns = FloatArray(joints.size * 4) { if (it % 4 == 3) 1f else 0f }

    /** Where the hips are, from where they are at rest. */
    val hips = FloatArray(3)
    private val from = FloatArray(4)
    private val out = FloatArray(4)

    /** A step from one pose to another, written over this one. */
    fun set(a: Stance, b: Stance, t: Float) {
        for (i in joints.indices) {
            val at = i * 4
            a.turns.copyInto(from, 0, at, at + 4)
            Turn.slerp(out, from, b.turns, at, t)
            out.copyInto(turns, at)
        }
        for (i in 0..2) hips[i] = a.hips[i] + (b.hips[i] - a.hips[i]) * t
    }

    companion object {
        val digits = listOf("L", "R").flatMap { side -> listOf("Thumb", "Index", "Middle", "Ring", "Little").flatMap { finger -> (1..3).map { "${finger}_${side}_0$it" } } }
        val joints = listOf("Pelvis", "Torso", "Neck", "Head") + listOf("_L", "_R").flatMap { side ->
            listOf("Thigh", "KneeHelp", "Shin", "Foot", "Arm", "ShoulderHelp", "Clavicle", "Forearm", "ForearmUpper", "ForearmMid", "ElbowHelp", "Hand").map { it + side }
        } + digits
        val index = joints.withIndex().associate { (i, name) -> name to i }
    }
}

/** Gear.json: how to fly and how to ride. */
class GearBook(page: JSONObject) {
    /** The hips at rest, where the game has them. */
    val rest = page.getJSONArray("rest").floats()

    /** Under the wings: turning right, straight on, turning left. */
    val glide: List<Stance>

    /** Through one turn of the cranks. */
    val ride: List<Stance>
    val links = page.getInt("links")
    val teeth = page.getInt("teeth")
    val chains = page.getInt("steps")

    init {
        fun stances(name: String, more: JSONObject?) = page.getJSONArray(name).let { all -> List(all.length(), all::getJSONObject) }.map { pose ->
            Stance().also { made ->
                for (turns in listOfNotNull(more, pose.getJSONObject("turns"))) for (joint in turns.keys()) {
                    val q = turns.getJSONArray(joint).floats()
                    val n = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3])
                    Stance.index[joint]?.let { for (i in 0..3) made.turns[it * 4 + i] = q[i] / n }
                }
                val hips = pose.getJSONArray("hips").floats()
                for (i in 0..2) made.hips[i] = hips[i] - rest[i]
            }
        }
        glide = stances("glide", null)
        ride = stances("ride", page.getJSONObject("digits"))
        if (glide.size != 3 || ride.isEmpty()) throw JSONException("Gear.json has no poses")
    }
}

/** Each joint's move from the rest pose, in the Hub's axes. */
internal fun interface Moves {
    fun of(joint: String): FloatArray
}

/** A piece of gear on stage, and what it does to the one who uses it. */
internal abstract class Kit(val gear: Gear, val book: GearBook, protected val easel: Easel, model: Shape) {
    /** Where the figure puts it: on the floor for wheels, in the body's rest space for wings. */
    val base = easel.node()
    protected val model = Model(easel, model, base).apply { dress { _, paint, on -> on.plain(paint) } }
    val stance = Stance()

    /** How much of the pose is on: 0 stands as usual. */
    var hold = 0f
        protected set

    /** The whole of it: how far off the floor, leaning ahead, and to its side. */
    var lift = 0f
        protected set
    var tiltX = 0f
        protected set
    var tiltZ = 0f
        protected set

    /** How much of the head and the chest still follows the player. */
    abstract val head: Float
    abstract val chest: Float

    /** About to go. */
    var leaving = false
    open fun enter() = model.enter()
    abstract fun poke()

    /** Before the body is posed. */
    abstract fun step(dt: Float, calm: Boolean)

    /** Once it is. */
    open fun follow(moves: Moves) {}
    open fun destroy() {
        model.destroy()
        easel.drop(base)
    }

    protected fun node(name: String) = checkNotNull(model.nodes[name]) { "$gear has no $name" }
    protected val at = FloatArray(3)
    protected val turn = FloatArray(4)
    private val matrix = FloatArray(16)
    protected fun put(node: Int, size: FloatArray = ONE) {
        Turn.matrix(matrix, at, turn, size)
        easel.engine.transformManager.let { it.setTransform(it.getInstance(node), matrix) }
    }

    companion object {
        val ONE = floatArrayOf(1f, 1f, 1f)
        const val PI2 = 2 * PI.toFloat()
    }
}

/** The bicycle won under THE FALL, ridden on the spot. */
internal class Bicycle(easel: Easel, shape: Shape, book: GearBook) : Kit(Gear.BICYCLE, book, easel, shape) {
    override val head = 0.9f
    override val chest = 0f
    private val places = shape.nodes
    private val front = node("Front")
    private val rear = node("Rear")
    private val crank = node("Crank")
    private val pedals = IntArray(2) { node("Pedal$it") }
    private val chains = Array(book.chains) { "Chain$it".also(::node) }

    /** Turns of the cranks. */
    private var turned = 0.0
    private var pace = 0f
    private var push = 0f
    private var clock = 0f
    private var shown = 0
    private val round = FloatArray(4)

    /** Development: holds the cranks there. */
    var held = -1f

    init {
        for (i in 1 until chains.size) model.show(chains[i], false)
        show()
    }

    override fun poke() { push = 1f }

    override fun step(dt: Float, calm: Boolean) {
        hold = 1f
        clock += dt
        push *= exp(-1.1f * dt)
        val wish = if (calm) 0f else 0.5f + 0.06f * sin(clock * 0.5f) + 0.75f * push
        pace += (wish - pace) * (1 - exp(-1.8f * dt))
        turned = (turned + pace * dt) % 1
        if (held >= 0) turned = held.toDouble()
        // From one pedal to the other.
        tiltZ = if (calm) 0f else 0.014f * sin(turned.toFloat() * PI2 + 0.6f) * min(1f, pace * 2)
        show()
    }

    private fun show() {
        val angle = turned.toFloat()
        val whole = angle * book.ride.size
        val step = whole.toInt() % book.ride.size
        stance.set(book.ride[step], book.ride[(step + 1) % book.ride.size], whole - whole.toInt())
        roll(crank, "Crank", angle * PI2)
        turn.copyInto(round)
        val wheels = angle * PI2 * book.links / book.teeth
        roll(front, "Front", wheels)
        roll(rear, "Rear", wheels)
        val axle = places.getValue("Crank")
        for (i in 0..1) {
            val from = places.getValue(PEDALS[i])
            Turn.act(at, round, from[0] - axle[0], from[1] - axle[1], from[2] - axle[2])
            for (k in 0..2) at[k] += axle[k]
            // The foot lets the pedal tip a little, as in the game.
            Turn.angles(turn, -0.24f + 0.17f * sin(angle * PI2 + 0.0466f) * (if (i == 0) 1 else -1), 0f, 0f)
            put(pedals[i])
        }
        val links = turned * book.links / 2
        val now = ((links - links.toInt()) * chains.size).toInt() % chains.size
        if (now != shown) {
            model.show(chains[shown], false)
            model.show(chains[now], true)
            shown = now
        }
    }

    private fun roll(node: Int, name: String, angle: Float) {
        places.getValue(name).copyInto(at)
        Turn.angles(turn, angle, 0f, 0f)
        put(node)
    }

    private companion object {
        val PEDALS = arrayOf("Pedal0", "Pedal1")
    }
}

/** The wingsuit, open in the wind: its hard parts sit on the joints, its cloth is stretched between them every frame
 *  (the Hub's lib/world/wings.ts). */
internal class Wingsuit(easel: Easel, shape: Shape, cloths: Cloths, book: GearBook) : Kit(Gear.WINGSUIT, book, easel, shape) {
    /** The pictures of its cloth. */
    class Cloths(val arm: Sheet, val armGlow: Sheet, val legs: Sheet, val legsGlow: Sheet) {
        companion object {
            fun read(context: Context) = Cloths(Sheet.read(context, "gear/WingArm.png"), Sheet.read(context, "gear/WingArmGlow.png"), Sheet.read(context, "gear/WingLegs.png"), Sheet.read(context, "gear/WingLegsGlow.png"))
        }
    }

    override val head = 0.8f
    override val chest = 0.3f
    private val parts = IntArray(BONES.size) { node(BONES[it].first) }
    private val pictures = listOf(cloths.arm, cloths.armGlow, cloths.legs, cloths.legsGlow).map { easel.texture(it, true) }
    private val paints = List(4) { i ->
        // The cloth, and the clear film along its edge; for the arms, then for the legs.
        val clear = i % 2 == 1
        easel.paint("Cloth", clear).apply {
            setParameter("baseColorFactor", 1f, 1f, 1f, if (clear) 0.36f else 1f)
            setParameter("roughnessFactor", if (clear) 0.2f else 0.42f)
            setParameter("metallicFactor", 0.04f)
            setParameter("emissiveFactor", 1f, 1f, 1f)
            // Filament dims the glow of what is clear; its edge shines in full.
            setParameter("emissiveStrength", if (clear) 1.1f / 0.36f else 1.1f)
            setParameter("baseColorMap", pictures[i / 2 * 2], easel.smooth)
            setParameter("baseColorIndex", 0)
            setParameter("emissiveMap", pictures[i / 2 * 2 + 1], easel.smooth)
            setParameter("emissiveIndex", 0)
        }
    }
    private val panels = listOf(
        Panel(easel, base, paints[0], paints[1], 48, 14, 8, 0.021f, 0.05f, 1f, false),
        Panel(easel, base, paints[0], paints[1], 48, 14, 8, 0.021f, 0.05f, -1f, false),
        Panel(easel, base, paints[2], paints[3], 36, 12, 6, 0.018f, 0.03f, 1f, true),
    )
    private val jets = Jets(easel, node("Pack"))
    private var open = 0f
    private var speed = 0f
    private var clock = 0f
    private var bank = 0f
    private var gust = 0f
    private var wait = 0.12f
    private var calm = false

    init { stance.set(book.glide[1], book.glide[1], 0f) }

    override fun enter() {
        super.enter()
        jets.enter()
    }

    override fun poke() { gust = 1f }

    override fun step(dt: Float, calm: Boolean) {
        this.calm = calm
        if (!calm) clock += dt
        wait = max(0f, wait - dt)
        gust *= exp(-1.6f * dt)
        val wish = if (leaving || wait > 0) 0f else 1f
        // A spring with a little overshoot fills the cloth.
        for (i in 0..1) {
            val h = min(dt, 0.05f) / 2
            speed += ((wish - open) * 95 - speed * 13.5f) * h
            open += speed * h
        }
        if (open < 0) {
            open = 0f
            speed = max(0f, speed)
        }
        hold += (wish - hold) * (1 - exp(-(if (leaving) 11f else 6.5f) * dt))
        if (calm) {
            open = wish
            speed = 0f
            hold = wish
        }
        val drift = if (calm) 0f else 0.42f * sin(clock * 0.55f) + 0.16f * sin(clock * 1.27f + 1) + gust * 0.9f * sin(clock * 5)
        bank += (drift - bank) * (1 - exp(-4 * dt))
        val side = bank.coerceIn(-1f, 1f)
        stance.set(book.glide[1], book.glide[if (side < 0) 0 else 2], abs(side))
        lift = hold * (0.17f + if (calm) 0f else 0.028f * sin(clock * 1.15f) + 0.05f * gust)
        tiltX = hold * (0.30f + if (calm) 0f else 0.03f * sin(clock * 0.8f + 0.4f))
        tiltZ = hold * side * -0.2f
    }

    override fun follow(moves: Moves) {
        easel.engine.transformManager.let { for (i in parts.indices) it.setTransform(it.getInstance(parts[i]), moves.of(BONES[i].second)) }
        jets.burn(min(1f, max(0f, (open - 0.35f) * 1.8f)) * (0.8f + 0.3f * gust), clock)
        drape(moves)
    }

    private val across = FloatArray(3)
    private val down = FloatArray(3)
    private val behind = FloatArray(3)
    private fun way(out: FloatArray, m: FloatArray, column: Int, s: Float) {
        val x = m[column * 4]; val y = m[column * 4 + 1]; val z = m[column * 4 + 2]
        val n = s / sqrt(x * x + y * y + z * z)
        out[0] = x * n; out[1] = y * n; out[2] = z * n
    }

    /** `line[i]`: a point fixed to a joint, where that joint is now. */
    private fun on(line: FloatArray, i: Int, m: FloatArray, x: Float, y: Float, z: Float) {
        for (c in 0..2) line[i * 3 + c] = m[c] * x + m[4 + c] * y + m[8 + c] * z + m[12 + c]
    }

    /** `line[i]`: from one point toward another, then down, across and behind. */
    private fun off(line: FloatArray, i: Int, a: FloatArray, ai: Int, b: FloatArray, bi: Int, t: Float, d: Float, s: Float, e: Float) {
        for (c in 0..2) line[i * 3 + c] = a[ai * 3 + c] + (b[bi * 3 + c] - a[ai * 3 + c]) * t + down[c] * d + across[c] * s + behind[c] * e
    }

    /** Pins the cloth to the body as it stands now, and fills it. */
    private fun drape(moves: Moves) {
        val torso = moves.of("Torso")
        val pelvis = moves.of("Pelvis")
        way(across, pelvis, 0, 1f)
        way(down, pelvis, 1, -1f)
        way(behind, pelvis, 2, -1f)
        val tail = panels[2]
        for (k in 0..1) {
            val s = if (k == 0) 1f else -1f
            val wing = panels[k]
            val names = SIDES[k]
            val arm = moves.of(names[0])
            val thigh = moves.of(names[3])
            val shin = moves.of(names[4])
            val lead = wing.lead; val root = wing.root; val tip = wing.tip; val trail = wing.trail
            on(lead, 0, torso, s * 0.135f, 0.265f, -0.035f)
            on(lead, 1, arm, s * 0.163f, 0.233f, -0.036f)
            on(lead, 2, arm, s * 0.254f, 0.041f, -0.032f)
            on(lead, 3, moves.of(names[1]), s * 0.347f, -0.203f, -0.012f)
            on(lead, 4, moves.of(names[2]), s * 0.356f, -0.25f, -0.012f)
            on(root, 0, torso, s * 0.135f, 0.265f, -0.035f)
            on(root, 1, torso, s * 0.115f, 0.08f, -0.03f)
            on(root, 2, pelvis, s * 0.125f, -0.09f, -0.03f)
            on(root, 3, thigh, s * 0.1825f, -0.36f, -0.027f)
            on(root, 4, thigh, s * 0.177f, -0.55f, -0.042f)
            on(root, 5, shin, s * 0.184f, -0.723f, -0.042f)
            // Into a turn the outside wing takes more air.
            off(tip, 0, lead, 4, lead, 4, 0f, 0f, 0f, 0f)
            off(tip, 1, lead, 4, lead, 4, 0f, 0.17f, s * 0.055f, 0.02f)
            off(tip, 2, lead, 4, lead, 4, 0f, 0.45f + 0.05f * s * bank, s * 0.06f, 0.035f)
            off(trail, 0, root, 5, root, 5, 0f, 0f, 0f, 0f)
            off(trail, 1, root, 5, tip, 2, 0.34f, -0.135f, 0f, 0.02f)
            off(trail, 2, root, 5, tip, 2, 0.7f, -0.105f, 0f, 0.03f)
            off(trail, 3, tip, 2, tip, 2, 0f, 0f, 0f, 0f)
            val inside = if (k == 0) tail.tip else tail.root
            on(inside, 0, pelvis, s * 0.02f, -0.235f, -0.02f)
            on(inside, 1, thigh, s * 0.0525f, -0.36f, -0.025f)
            on(inside, 2, thigh, s * 0.08f, -0.55f, -0.04f)
            on(inside, 3, shin, s * 0.112f, -0.845f, -0.04f)
        }
        val right = tail.root
        val left = tail.tip
        off(tail.lead, 0, right, 0, right, 0, 0f, 0f, 0f, 0f)
        on(tail.lead, 1, pelvis, 0f, -0.241f, -0.02f)
        off(tail.lead, 2, left, 0, left, 0, 0f, 0f, 0f, 0f)
        off(tail.trail, 0, right, 3, right, 3, 0f, 0f, 0f, 0f)
        off(tail.trail, 1, right, 3, left, 3, 0.28f, -0.015f, 0f, 0.012f)
        off(tail.trail, 2, right, 3, left, 3, 0.5f, -0.105f, 0f, 0.02f)
        off(tail.trail, 3, right, 3, left, 3, 0.72f, -0.015f, 0f, 0.012f)
        off(tail.trail, 4, left, 3, left, 3, 0f, 0f, 0f, 0f)
        for (k in panels.indices) panels[k].fill(open, if (calm) 0f else 0.75f + 0.6f * gust, clock, k * 2.1f)
    }

    override fun destroy() {
        for (panel in panels) panel.destroy()
        jets.destroy()
        for (paint in paints) easel.engine.destroyMaterialInstance(paint)
        for (picture in pictures) easel.engine.destroyTexture(picture)
        super.destroy()
    }

    private companion object {
        val BONES = arrayOf("Pack" to "Torso", "ArmL" to "Arm_L", "ForeL" to "Forearm_L", "ShinL" to "Shin_L", "ArmR" to "Arm_R", "ForeR" to "Forearm_R", "ShinR" to "Shin_R")
        val SIDES = arrayOf(arrayOf("Arm_L", "Forearm_L", "Hand_L", "Thigh_L", "Shin_L"), arrayOf("Arm_R", "Forearm_R", "Hand_R", "Thigh_R", "Shin_R"))
    }
}

/** A wing stretched on four curves: lead and trail (u), root and tip (v). Its last row is the clear edge.
 *  The curves are points one after the other: x, y, z. */
internal class Panel(private val easel: Easel, base: Int, cloth: MaterialInstance, film: MaterialInstance, private val nu: Int, rows: Int, cells: Int, puff: Float, private val bow: Float, private val turn: Float, legs: Boolean) {
    val lead = FloatArray((if (legs) 3 else 5) * 3)
    val trail = FloatArray((if (legs) 5 else 4) * 3)
    val root = FloatArray((if (legs) 4 else 6) * 3)
    val tip = FloatArray((if (legs) 4 else 3) * 3)
    private val nv = rows
    private val row = nv + 1
    private val count = (nu + 1) * row
    private val us = FloatArray(nu + 1) { it / nu.toFloat() }

    /** The clear edge starts on a row: it is cut there. */
    private val vs = FloatArray(row) { if (it == rows) 1f else it / (rows - 1f) * 0.935f }
    private val thick = FloatArray(count)
    private val curves = arrayOf(FloatArray(us.size * 3), FloatArray(us.size * 3), FloatArray(vs.size * 3), FloatArray(vs.size * 3))
    private val middle = FloatArray(count * 3)
    private val normals = FloatArray(count * 3)
    private val skin = FloatArray(count * 3)
    private val points: VertexBuffer = easel.points(count * 2)
    private val order: IndexBuffer
    private val pieces: IntArray
    private var shown = false

    /** The points as the graphics chip reads them, eight numbers each. Some stay with the engine while the next are written. */
    private val page = IntArray(count * 2 * 8)
    private val pages = Array(4) { ByteBuffer.allocateDirect(count * 2 * Easel.STRIDE).order(ByteOrder.nativeOrder()) }
    private var at = 0

    init {
        for (i in 0..nu) {
            val u = us[i]
            val cell = abs(sin(PI.toFloat() * cells * u)).pow(0.55f)
            val ends = min(1f, min(14 * u, 14 * (1 - u)))
            for (j in 0..nv) {
                // An aerofoil: fullest near the front, a blade at the back, shut all round.
                val v = vs[j]
                if (i != 0 && i != nu && j != rows) thick[i * row + j] = 0.0025f + puff * 2.6f * sqrt(v) * (1 - v).pow(1.25f) * (0.42f + 0.58f * cell) * ends
                for (face in 0..1) {
                    val k = (face * count + i * row + j) * 8
                    page[k + 5] = u.toRawBits()
                    page[k + 6] = v.toRawBits()
                    page[k + 7] = -1
                }
            }
        }
        val solid = nu * (rows - 1) * 12
        val corners = ByteBuffer.allocateDirect(nu * rows * 12 * 2).order(ByteOrder.nativeOrder())
        for (edge in 0..1) for (face in 0..1) {
            val out = (if (face == 0) 1 else -1) * turn > 0
            for (i in 0 until nu) for (j in if (edge == 0) 0 until rows - 1 else rows - 1 until rows) {
                val a = face * count + i * row + j
                val b = a + row
                for (c in if (out) intArrayOf(a, b, b + 1, a, b + 1, a + 1) else intArrayOf(a, b + 1, b, a, a + 1, b + 1)) corners.putShort(c.toShort())
            }
        }
        corners.flip()
        order = easel.order(nu * rows * 12, false, corners)
        // It never leaves the body's reach.
        val room = Box(0f, -0.1f, 0f, 1.4f, 1.5f, 1f)
        pieces = intArrayOf(easel.hang(base, points, order, cloth, room, 0, solid), easel.hang(base, points, order, film, room, solid, order.indexCount - solid))
    }

    /** Catmull-Rom through `through`, at the grid's own steps. */
    private fun sample(through: FloatArray, at: FloatArray, out: FloatArray) {
        val last = through.size / 3 - 1
        for (k in at.indices) {
            val x = at[k] * last
            val i = min(x.toInt(), last - 1)
            val f = x - i
            for (n in 0..2) {
                val b = through[i * 3 + n]
                val c = through[i * 3 + 3 + n]
                val a = if (i > 0) through[i * 3 - 3 + n] else 2 * b - c
                val d = if (i + 2 <= last) through[i * 3 + 6 + n] else 2 * c - b
                out[k * 3 + n] = 0.5f * (2 * b + (c - a) * f + (2 * a - 5 * b + 4 * c - d) * f * f + (3 * b - a - 3 * c + d) * f * f * f)
            }
        }
    }

    private var nx = 0f
    private var ny = 0f
    private var nz = 0f
    private fun normal(from: FloatArray, i: Int, j: Int, sign: Float) {
        val a = (min(nu, i + 1) * row + j) * 3
        val b = (max(0, i - 1) * row + j) * 3
        val c = (i * row + min(nv, j + 1)) * 3
        val d = (i * row + max(0, j - 1)) * 3
        val ux = from[a] - from[b]; val uy = from[a + 1] - from[b + 1]; val uz = from[a + 2] - from[b + 2]
        val vx = from[c] - from[d]; val vy = from[c + 1] - from[d + 1]; val vz = from[c + 2] - from[d + 2]
        val x = uy * vz - uz * vy; val y = uz * vx - ux * vz; val z = ux * vy - uy * vx
        val size = sqrt(x * x + y * y + z * z)
        if (size > 1e-9f) { nx = x * sign / size; ny = y * sign / size; nz = z * sign / size } else { nx = 0f; ny = 0f; nz = sign }
    }

    fun fill(open: Float, wind: Float, beat: Float, phase: Float) {
        if (shown != open > 0.01f) {
            shown = !shown
            if (shown) easel.scene.addEntities(pieces) else easel.scene.removeEntities(pieces)
        }
        if (!shown) return
        val (top, low, near, far) = curves
        sample(lead, us, top)
        sample(trail, us, low)
        sample(root, vs, near)
        sample(tip, vs, far)
        val full = min(1f, open)
        val end = nu * 3
        for (i in 0..nu) {
            // It unrolls from the body out to the hand.
            val u = us[i]
            val out = smooth(full * 1.45f - 0.45f * u) * (1 + max(0f, open - 1) * 0.25f)
            val belly = bow * sin(PI.toFloat() * u) * full
            val wave = sin(PI.toFloat() * min(1f, u * 1.15f + 0.05f))
            val fine = 0.008f * sin(u * 19 + beat * 23 + phase * 2)
            for (j in 0..nv) {
                val v = vs[j]
                val k = (i * row + j) * 3
                for (n in 0..2) {
                    val from = top[i * 3 + n]
                    val corners = (1 - u) * (1 - v) * top[n] + u * (1 - v) * top[end + n] + (1 - u) * v * low[n] + u * v * low[end + n]
                    val p = (1 - v) * from + v * low[i * 3 + n] + (1 - u) * near[j * 3 + n] + u * far[j * 3 + n] - corners
                    middle[k + n] = from + (p - from) * out
                }
                // Back is -z in the figure's space; the ripple runs down the chord and grows to the free edge.
                middle[k + 2] -= belly * sin(PI.toFloat() * v) + wind * v * v * wave * (0.011f * sin(v * 9 + u * 5 - beat * 31 + phase) + fine)
            }
        }
        for (i in 0..nu) for (j in 0..nv) {
            normal(middle, i, j, turn)
            val k = (i * row + j) * 3
            normals[k] = nx; normals[k + 1] = ny; normals[k + 2] = nz
        }
        val air = 0.25f + 0.75f * full
        for (face in 0..1) {
            val side = if (face == 0) 1f else -1f
            for (k in 0 until count) for (n in 0..2) skin[k * 3 + n] = middle[k * 3 + n] + normals[k * 3 + n] * side * thick[k] * air
            for (i in 0..nu) for (j in 0..nv) {
                val k = i * row + j
                val to = (face * count + k) * 8
                normal(skin, i, j, turn * side)
                page[to] = skin[k * 3].toRawBits()
                page[to + 1] = skin[k * 3 + 1].toRawBits()
                page[to + 2] = skin[k * 3 + 2].toRawBits()
                // The shortest turn that brings z to it.
                val w = max(1e-3f, 1 + nz)
                val s = 32767 / sqrt(nx * nx + ny * ny + w * w)
                page[to + 3] = ((-ny * s).toInt() and 0xffff) or ((nx * s).toInt() shl 16)
                page[to + 4] = (w * s).toInt() shl 16
            }
        }
        val next = pages[at]
        at = (at + 1) % pages.size
        next.clear()
        next.asIntBuffer().put(page)
        points.setBufferAt(easel.engine, 0, next)
    }

    fun destroy() {
        for (piece in pieces) easel.drop(piece)
        easel.engine.destroyVertexBuffer(points)
        easel.engine.destroyIndexBuffer(order)
    }
}

/** The thrusters' breath: cones of light, bright at the nozzle. */
private class Jets(private val easel: Easel, pack: Int) {
    private val paint = easel.paint("Jet", clear = true, flat = true)
    private val points: VertexBuffer
    private val order: IndexBuffer
    private val cones: IntArray
    private val matrix = FloatArray(16)
    private val at = FloatArray(3)
    private val turns = Array(2) { i -> FloatArray(4).also { Turn.angles(it, 0f, 0f, if (i == 0) 0.06f else -0.06f) } }
    private val size = FloatArray(3)

    init {
        val dots = ByteBuffer.allocateDirect((SIDES + 1) * (RINGS + 1) * Easel.STRIDE).order(ByteOrder.nativeOrder())
        val corners = ByteBuffer.allocateDirect(SIDES * RINGS * 12).order(ByteOrder.nativeOrder())
        for (r in 0..RINGS) {
            val down = r / RINGS.toFloat()
            val wide = 0.018f - 0.016f * down
            val k = (1 - down) * (1 - down)
            for (i in 0..SIDES) {
                val a = i / SIDES.toFloat() * Kit.PI2
                dots.putFloat(wide * cos(a)).putFloat(-down).putFloat(wide * sin(a))
                dots.putShort(0).putShort(0).putShort(0).putShort(32767).putFloat(0f).putFloat(0f)
                for (c in floatArrayOf(Tone.light(0.85f * k), 1f, Tone.light(0.25f + 0.65f * k), 0.75f * k)) dots.put((c * 255 + 0.5f).toInt().toByte())
                if (r < RINGS && i < SIDES) {
                    val n = r * (SIDES + 1) + i
                    for (c in intArrayOf(n, n + SIDES + 1, n + SIDES + 2, n, n + SIDES + 2, n + 1)) corners.putShort(c.toShort())
                }
            }
        }
        dots.flip()
        corners.flip()
        points = easel.points((SIDES + 1) * (RINGS + 1)).also { it.setBufferAt(easel.engine, 0, dots) }
        order = easel.order(SIDES * RINGS * 6, false, corners)
        cones = IntArray(2) { easel.hang(pack, points, order, paint, Box(0f, -0.5f, 0f, 0.05f, 0.5f, 0.05f)) }
        burn(0f, 0f)
    }

    fun enter() = easel.scene.addEntities(cones)

    fun burn(thrust: Float, clock: Float) {
        for (i in 0..1) {
            size[0] = 0.8f + 0.25f * thrust
            size[1] = if (thrust < 0.02f) 1e-4f else thrust * (0.17f + 0.03f * sin(clock * 61 + i * 8) + 0.02f * sin(clock * 97))
            size[2] = size[0]
            at[0] = if (i == 0) 0.0908f else -0.0908f
            at[1] = 0.002f
            at[2] = -0.0953f
            Turn.matrix(matrix, at, turns[i], size)
            easel.engine.transformManager.let { it.setTransform(it.getInstance(cones[i]), matrix) }
        }
    }

    fun destroy() {
        for (cone in cones) easel.drop(cone)
        easel.engine.destroyMaterialInstance(paint)
        easel.engine.destroyVertexBuffer(points)
        easel.engine.destroyIndexBuffer(order)
    }

    private companion object {
        const val SIDES = 14
        const val RINGS = 16
    }
}
