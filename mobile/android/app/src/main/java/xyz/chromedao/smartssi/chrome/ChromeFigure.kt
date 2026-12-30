package xyz.chromedao.smartssi.chrome

import com.google.android.filament.Engine
import com.google.android.filament.gltfio.FilamentAsset
import java.text.Normalizer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The Hub's Chrome (assets/Chrome.glb), posed by hand every frame like iOS's ChromeFigure.swift, with the same numbers:
 * it breathes, shifts its weight, looks at the player and reacts to them.
 */
class ChromeFigure(private val engine: Engine, private val asset: FilamentAsset) {
    enum class Feel { SLIPPED, LANDED, TICKLED, TAPPED, CROSS }

    var onFeel: (Feel) -> Unit = {}

    /** Says it, in that take; how loud it is right now comes back, 0 to 1, or less than 0 once it is silent. */
    var onSay: (Voice.Line, Int) -> Unit = { _, _ -> }
    var heard: () -> Float = { -1f }

    /** The turntable: radians, positive toward the Chrome's left. */
    var spin = 0f

    /** Where the player's finger is, seen from the Chrome's face (yaw, pitch), while there is one. */
    var finger = false
        private set
    private var fingerX = 0f
    private var fingerY = 0f

    /** For whoever asked the phone for less movement. */
    var calm = false

    /** How far the phone leans (radians, right edge low), how far there is to go, and whether it is seen from too close to fall. */
    var side = 0f
    var reach = 0.25f
    var steady = false
    val balance = Balance()
    private val nerves = Nerves()
    private val voice = Voice()
    private val face = Face()
    private val eyes = Eyes()
    private var hummed = false
    private var giggled = 0f
    private var seconds = 0f
    private var lookX = 0f
    private var lookY = 0f
    private var hop = -1f

    private val transforms = engine.transformManager
    private val skins = engine.renderableManager
    private val animator = asset.instance.animator
    val height = TOP - SOLE

    private class Joint(val at: Int, val move: FloatArray, val turn: FloatArray, val size: FloatArray, val frame: FloatArray) {
        /** What comes after a turn in the Hub's axes, on the way to the joint's own. */
        val tail = FloatArray(4).also { Turn.mul(it, Turn.back(frame), turn) }

        /** Its place in the poses of the gear, or less than 0. */
        var stance = -1

        /** The joint's own axis that looks ahead. */
        val ahead = FloatArray(3).also { Turn.act(it, Turn.back(tail), 0f, 0f, 1f) }
    }

    private val joints = HashMap<String, Joint>()

    /** The joints that carry something: what undoes their rest pose, and what they did this frame. */
    private class Limb(val at: Int, val undo: FloatArray) { val move = FloatArray(16) }
    private val limbs = HashMap<String, Limb>()

    /** Where the hips are at rest, from the floor. */
    private val hips = FloatArray(3)

    /** A piece of the face with its own shapes: the mouth, the brows, the teeth, each eyelid. */
    private class Feature(val at: Int, val weights: FloatArray, val shapes: IntArray, val muscles: Array<Muscle>, val lid: IntArray?, val right: Boolean, val shutR: Int, val shutL: Int)

    private val features = mutableListOf<Feature>()

    /** The middle of its head, in the head joint's space. */
    private val brow = FloatArray(3)
    private val thigh: Float
    private val shin: Float

    init {
        val matrix = FloatArray(16)
        val named = HashMap<String, Int>()
        for (entity in asset.renderableEntities) skins.setCulling(skins.getInstance(entity), false)
        for (entity in asset.entities) {
            val name = Normalizer.normalize(asset.getName(entity) ?: continue, Normalizer.Form.NFC)
            jointName(name)?.let { named[it] = entity }
            feature(entity, name)
        }
        fun rest(name: String) = FloatArray(16).also { transforms.getWorldTransform(transforms.getInstance(named.getValue(name)), it) }
        fun place(name: String) = rest(name).copyOfRange(12, 15)
        fun way(a: FloatArray, b: FloatArray): FloatArray {
            val x = a[0] - b[0]; val y = a[1] - b[1]; val z = a[2] - b[2]
            val n = sqrt(x * x + y * y + z * z)
            return floatArrayOf(x / n, y / n, z / n, n)
        }
        fun cross(a: FloatArray, b: FloatArray) = floatArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
        // The Hub's axes (x left, y up, z ahead), read off the body.
        val left = way(place("Arm_L"), place("Arm_R"))
        val ahead = way(cross(left, way(place("Head"), place("Pelvis"))), FloatArray(3))
        val up = cross(ahead, left)
        val axes = Turn.axes(left[0], left[1], left[2], up[0], up[1], up[2], ahead[0], ahead[1], ahead[2])
        for ((name, entity) in named) {
            val at = transforms.getInstance(entity)
            transforms.getWorldTransform(transforms.getInstance(transforms.getParent(at)), matrix)
            val frame = FloatArray(4).also { Turn.mul(it, Turn.back(Turn.rotation(matrix)), axes) }
            transforms.getTransform(at, matrix)
            joints[name] = Joint(at, matrix.copyOfRange(12, 15), Turn.rotation(matrix), Turn.scale(matrix), frame).also { it.stance = Stance.index[name] ?: -1 }
        }
        for (name in LIMBED) limbs[name] = Limb(joints.getValue(name).at, Turn.undo(rest(name)))
        place("Pelvis").copyInto(hips)
        hips[1] -= SOLE
        thigh = way(place("Thigh_L"), place("Shin_L"))[3]
        shin = way(place("Shin_L"), place("Foot_L"))[3]

        // 0.68 above the middle the avatar was made around, back through the head's place at rest.
        val head = rest("Head")
        val size = Turn.scale(head)
        Turn.act(brow, Turn.back(Turn.rotation(head)), -head[12], 0.68f - head[13], -head[14])
        for (i in 0..2) brow[i] /= size[i]
    }

    private fun jointName(name: String): String? {
        BODY[name]?.let { return it }
        DIGIT.matchEntire(name)?.destructured?.let { (finger, side, n) -> return "${finger}_${side}_$n" }
        val right = name.startsWith("Droite ")
        if (right || name.startsWith("Gauche")) return PARTS[name.removePrefix("Droite ").removePrefix("Gauche")]?.plus(if (right) "_R" else "_L")
        return null
    }

    private fun feature(entity: Int, name: String) {
        val shapes = asset.getMorphTargetNames(entity)
        if (shapes.isEmpty()) return
        val moved = shapes.indices.mapNotNull { i -> Muscle.entries.find { it.name == shapes[i] }?.let { i to it } }
        val steps = intArrayOf(shapes.indexOf("Lid1"), shapes.indexOf("Lid2"), shapes.indexOf("LidShut"))
        features += Feature(
            skins.getInstance(entity), FloatArray(shapes.size), moved.map { it.first }.toIntArray(), moved.map { it.second }.toTypedArray(),
            steps.takeIf { it.none { i -> i < 0 } }, name.endsWith("R"), shapes.indexOf("ShutR"), shapes.indexOf("ShutL"),
        )
    }

    // MARK: What the player does

    fun point(yaw: Float, pitch: Float) {
        finger = true
        fingerX = yaw
        fingerY = pitch
    }

    fun release() { finger = false }

    /** The player touched beside it. */
    fun poke() {
        val look = POKED.random()
        face.react(look, if (look == Expression.WINK) 0.35f else 1.3f)
        kit?.poke()
        if (!calm && kit == null) hop = 0f
    }

    /** Tapped somewhere on its body. */
    fun tap(zone: Zone) {
        if (kit != null) return poke()
        if (!calm && nerves.tap(zone)) {
            face.react(Expression.CROSS, 2f)
            onFeel(Feel.CROSS)
            say(Voice.Line.HMPH)
            return
        }
        when (zone) {
            Zone.HEAD -> {
                face.react(NOSED.random(), 0.7f)
                say(Voice.Line.OH)
            }
            Zone.BELLY -> {
                val hurt = Math.random() < 0.5
                face.react(if (hurt) Expression.OUCH else Expression.LAUGH, 0.8f)
                say(if (hurt) Voice.Line.OUCH else Voice.Line.GIGGLE)
            }
            Zone.HAND_L, Zone.HAND_R -> face.react(Expression.GRIN, 2f)
            Zone.LEG_L, Zone.LEG_R -> {
                face.react(Expression.SURPRISE, 0.9f)
                say(Voice.Line.OH)
            }
        }
        onFeel(Feel.TAPPED)
    }

    /** Rubbed there, `x` metres from the middle of the stage: a stroke on the head, a tickle anywhere else. */
    fun rub(zone: Zone, x: Float) {
        if (calm || kit != null) return face.react(if (zone == Zone.HEAD) Expression.BLISS else Expression.LAUGH, 0.5f)
        nerves.rub(zone, ((x - balance.slide) / 0.18f).coerceIn(-1f, 1f))
    }

    /** Spun round and round, or shaken with the phone. */
    fun whirled() { if (!calm && kit == null) nerves.spin(0.9f) }
    fun shaken(force: Float) { if (!calm && kit == null) nerves.shake(force) }

    /** Goes from 0 to 1 while it whips round; less than 0 when it stands. */
    private var turning = -1f
    private var change: (() -> Unit)? = null

    /** Changes something of its looks: with its back turned, or at once. */
    fun change(turn: Boolean, how: () -> Unit) {
        if (!turn || calm) {
            change = null
            return how()
        }
        change = how
        if (turning < 0 || turning > 0.5f) turning = 0f
    }

    // MARK: What it carries

    /** Moves the accessories with the head (Wardrobe.head). */
    internal var hat = 0

    /** New ones spring out of the head. */
    private var grown = 1f
    fun pop() { if (!calm) grown = 0f }

    /** The wings it flies with, the bicycle it rides. */
    internal var kit: Kit? = null
        private set
    private var next: Kit? = null
    private var swapping = false

    /** Fingers round the grips open again once it is gone. */
    private var gripping = false

    /** Puts a piece of gear on, or away with null: it changes with the Chrome's back turned, like its looks. */
    internal fun take(kit: Kit?) {
        next?.destroy()
        next = kit
        swapping = true
        this.kit?.leaving = true
        if (calm) ride() else if (turning < 0 || turning > 0.5f) turning = 0f
    }

    private fun ride() {
        swapping = false
        kit?.destroy()
        kit = next
        next = null
        kit?.enter()
        if (kit == null) return
        balance.rest()
        nerves.rest()
    }

    internal fun drop() {
        next?.destroy()
        kit?.destroy()
        next = null
        kit = null
    }

    private val grow = FloatArray(16).also { it[15] = 1f }
    private val moves = Moves { limbs.getValue(it).move }

    /** The accessories and the suit go where the joints went. `root` undoes the body's own place. */
    private fun carry(dt: Float) {
        val head = limbs.getValue("Head")
        if (hat != 0) {
            grown = min(1f, grown + dt / 0.42f)
            val u = grown - 1
            val size = max(0.001f, 1 + 2.2f * u * u * u + 1.2f * u * u)
            grow[0] = size; grow[5] = size; grow[10] = size
            grow[13] = 0.68f * (1 - size)
            transforms.getWorldTransform(head.at, matrix)
            Turn.join(spot, matrix, head.undo)
            Turn.join(matrix, spot, grow)
            transforms.setTransform(transforms.getInstance(hat), matrix)
        }
        val kit = kit ?: return
        if (kit.gear != Gear.WINGSUIT) return
        transforms.getWorldTransform(transforms.getInstance(asset.root), matrix)
        Turn.unmove(unroot, matrix)
        for (limb in limbs.values) {
            transforms.getWorldTransform(limb.at, matrix)
            Turn.join(spot, matrix, limb.undo)
            Turn.join(limb.move, unroot, spot)
        }
        kit.follow(moves)
    }
    private val unroot = FloatArray(16)

    /** The middle of its head, on the stage. */
    fun face(out: FloatArray) {
        transforms.getWorldTransform(joints.getValue("Head").at, spot)
        for (i in 0..2) out[i] = spot[i] * brow[0] + spot[4 + i] * brow[1] + spot[8 + i] * brow[2] + spot[12 + i]
    }

    fun greet() = face.react(Expression.SMILE, 2.2f)
    fun wear(look: Expression) = face.react(look, 60f)

    private val spot = FloatArray(16)
    private val from = FloatArray(3)
    private val to = FloatArray(3)

    /** Where a joint is now, on the stage. */
    private fun place(name: String, out: FloatArray) {
        transforms.getWorldTransform(joints.getValue(name).at, spot)
        spot.copyInto(out, 0, 12, 15)
    }

    private fun far(a: String, b: String, x: Float, y: Float): Float {
        place(a, from)
        place(b, to)
        val dx = to[0] - from[0]; val dy = to[1] - from[1]
        val t = (((x - from[0]) * dx + (y - from[1]) * dy) / max(1e-5f, dx * dx + dy * dy)).coerceIn(0f, 1f)
        return hypot(x - from[0] - dx * t, y - from[1] - dy * t)
    }

    /** What a finger touches there: `x` and `y` in metres, on the stage. */
    fun zone(x: Float, y: Float): Zone? {
        face(from)
        if (hypot(x - from[0], y - from[1]) < 0.36f) return Zone.HEAD
        // What is under the finger, each with its own thickness.
        var best: Zone? = null
        var least = 0f
        fun see(zone: Zone, d: Float) { if (d < least) { least = d; best = zone } }
        see(Zone.BELLY, far("Pelvis", "Head", x, y) - 0.17f)
        see(Zone.HAND_L, far("Forearm_L", "Hand_L", x, y) - 0.12f)
        see(Zone.HAND_R, far("Forearm_R", "Hand_R", x, y) - 0.12f)
        see(Zone.LEG_L, min(far("Thigh_L", "Shin_L", x, y), far("Shin_L", "Foot_L", x, y)) - 0.12f)
        see(Zone.LEG_R, min(far("Thigh_R", "Shin_R", x, y), far("Shin_R", "Foot_R", x, y)) - 0.12f)
        return best
    }

    // MARK: Every frame

    private fun say(line: Voice.Line) = speak(voice.say(line))
    private fun speak(line: Voice.Line?) {
        if (line == null) return
        hummed = line.hummed
        onSay(line, voice.take)
    }

    /** The mood that goes with what the body feels. */
    private fun feel(dt: Float) {
        // On wheels or in the air it only leans.
        val afoot = kit == null
        val event = balance.step(dt, if (calm) 0f else if (afoot) side else side.coerceIn(-0.5f, 0.5f), if (afoot) reach else 0f, steady)
        if (nerves.tickle > 0.3f) {
            face.react(Expression.GIGGLE, 0.4f)
            giggled += dt
            if (giggled > 0.13f) {
                giggled = 0f
                onFeel(Feel.TICKLED)
            }
        } else if (nerves.bliss > 0.3f) face.react(Expression.BLISS, 0.35f)
        else if (nerves.dizzy > 0.25f && !balance.busy) face.react(Expression.DIZZY, 0.3f)
        else if (afoot && balance.panic > 0.55f) face.react(Expression.SURPRISE, 0.3f)
        var fell = event
        // Laughing too long, or shaken too much, its legs give way.
        if (!steady && (nerves.laughing > Nerves.HELPLESS || nerves.dizzy > 0.98f)) {
            fell = balance.topple(if (balance.lean < 0) -1f else 1f) ?: event
            nerves.collapse()
        }
        when (fell) {
            Balance.Event.SLIPPED -> onFeel(Feel.SLIPPED)
            Balance.Event.LANDED -> {
                if (nerves.tickle < 0.3f) {
                    face.react(Expression.OUCH, 0.9f)
                    say(Voice.Line.OUCH)
                }
                onFeel(Feel.LANDED)
            }
            Balance.Event.UP -> face.react(UP.random(), 1.5f)
            null -> {}
        }
        speak(voice.step(dt, nerves.tickle, nerves.laughing, nerves.bliss, nerves.dizzy, if (afoot) balance.panic else 0f, balance.busy))
    }

    fun step(delta: Float) {
        val dt = min(delta, 0.1f)
        seconds += dt
        // The player is ahead of the turntable: turned away, the Chrome looks back over its shoulder, as far as it can.
        val away = atan2(sin(spin), cos(spin))
        val facing = abs(away) < 0.6f
        var wantX = 0f
        var wantY = 0f
        if (finger) {
            wantX = fingerX - away
            wantY = fingerY
        } else if (abs(away) < 1.9f) wantX = -away
        wantX = wantX.coerceIn(-0.62f, 0.62f)
        wantY = wantY.coerceIn(-0.35f, 0.3f)
        val follow = 1 - exp(-(if (finger) 7f else 3.2f) * dt)
        lookX += (wantX - lookX) * follow
        lookY += (wantY - lookY) * follow
        feel(dt)
        val felt = nerves.step(dt)
        val sit = balance.sit
        val panic = balance.panic
        val stride = balance.stride
        face.step(dt, facing, finger)
        face.speak(dt, if (hummed) -1f else heard())
        eyes.step(dt, wantX - lookX, wantY - lookY, finger)
        if (hop >= 0) {
            hop += dt / 0.55f
            if (hop >= 1) hop = -1f
        }

        val lively = if (calm) 0.25f else 1f
        val breath = sin(face.breath)
        // Weight goes from one leg to the other, slowly and never quite evenly.
        val sway = (sin(seconds * 0.62f) * 0.7f + sin(seconds * 0.37f + 1.3f) * 0.3f) * lively
        val drift = sin(seconds * 0.45f + 0.6f) * lively
        val lean = sway * 0.016f
        // A startle: up through the shoulders and back down, no more than the feet can hold.
        val jolt = if (hop < 0) 0f else sin(hop * PI.toFloat()) * exp(-2 * hop)

        // On its bottom the legs lie ahead; half-way there the knees fold.
        val buckle = sin(sit * PI.toFloat())
        val squat = felt.squat * (1 - sit)
        val thighs = -(squat + 1.42f * sit + 0.75f * buckle)
        val knees = 2 * squat + 1.6f * buckle
        // The hips come down as far as the legs let them, and back so that they stay over the feet.
        val drop = thigh * (1 - cos(thighs)) + shin * (1 - cos(thighs + knees))
        val back = (thigh * sin(-thighs) + shin * sin(-thighs - knees)) * 0.6f
        val upright = cos(away)

        transforms.openLocalTransformTransaction()
        kit?.step(dt, calm)
        val freeHead = kit?.head ?: 1f
        val freeChest = kit?.chest ?: 1f
        still(gaze)
        pose("Pelvis", 0f, drift * 0.02f, -lean * 0.8f, false, lean * 0.76f, -drop, -back)
        for (i in 0..1) {
            val s = if (i == 0) 1f else -1f
            val names = LIMBS[i]
            // The pelvis slides over the ankles: the legs lean back against it and the soles stay flat.
            // Little steps on the way to the low side.
            val lift = (felt.leg[i] + panic * 0.5f * max(0f, s * sin(stride))) * (1 - sit)
            pose(names[0], thighs - lift * 0.95f, -drift * 0.02f, lean * 0.8f - lean + s * 0.13f * sit)
            pose(names[1], (-thighs - knees) * (1 - sit) + lift * 0.2f, 0f, lean)
            // Straight, unless something bends them.
            val knee = knees + lift * 1.6f
            pose(names[2], knee, 0f, 0f)
            pose(names[3], knee, 0f, 0f, true)
            val swing = sin(seconds * 0.62f - 0.7f + s * 0.35f) * lively
            // They beat the air to hold on, and catch the floor behind.
            val beat = panic * (0.85f + 0.4f * sin(stride * 1.4f + s))
            val ahead = -0.05f + 0.018f * swing + 0.012f * breath + felt.armAhead[i] + panic * 0.45f * sin(stride * 1.4f + s * 1.4f) + 0.62f * sit
            val out = s * (0.012f * breath - 0.15f + 0.32f * jolt + felt.armOut[i] + beat + 0.42f * sit) + lean * 0.6f
            pose(names[4], ahead, s * felt.armTwist[i], out)
            pose(names[5], ahead, s * felt.armTwist[i], out, true)
            pose(names[6], 0f, 0f, s * (0.018f * breath + 0.16f * jolt + felt.shrug + 0.1f * panic))
            val forearm = min(0f, -0.2f - 0.02f * swing - 0.5f * jolt + felt.elbow[i] - 0.3f * panic + 0.2f * sit)
            pose(names[7], forearm, 0f, 0f)
            pose(names[8], forearm, 0f, 0f)
            pose(names[9], forearm, 0f, 0f)
            pose(names[10], forearm, 0f, 0f, true)
            pose(names[11], -0.05f * swing, 0f, -s * 0.05f)
            fold(names[12], closure(i == 1))
            pose(names[13], 0f, eyes.yaw, 0f)
            // Toward the nose the white bulges: the iris comes forward with it.
            pose(names[14], eyes.pitch, 0f, 0f, false, 0f, 0f, 0.03f * max(0f, -s * eyes.yaw))
        }
        Turn.angles(gaze, -0.012f * breath * freeChest, lookX * 0.14f * freeChest, 0f)
        pose("Torso", -0.012f * breath - 0.05f * jolt + felt.torso[0] - 0.2f * sit, lookX * 0.14f - drift * 0.02f + felt.torso[1],
            lean * 0.5f + felt.torso[2] + balance.lean * 0.4f * upright)
        Turn.angles(gaze, lookY * 0.35f * freeHead, lookX * 0.36f * freeHead, 0f)
        pose("Neck", 0.006f * breath + lookY * 0.35f, lookX * 0.36f, 0f)
        val headX = lookY * 0.65f + face[Muscle.Nod] + felt.head[0] + 0.1f * sit
        val headY = lookX * 0.5f + felt.head[1]
        val headZ = -face[Muscle.Tilt] + sway * 0.012f + felt.head[2] + balance.lean * 0.7f * upright
        Turn.angles(gaze, headX * freeHead, headY * freeHead, headZ * freeHead)
        pose("Head", headX, headY, headZ)
        still(gaze)
        if (kit != null || gripping) for (i in Stance.digits.indices) pose(Stance.digits[i], 0f, 0f, 0f)
        gripping = kit != null

        var whirl = 0f
        if (turning >= 0) {
            turning += dt / 0.95f
            if (turning >= 0.5f) change?.let {
                change = null
                it()
            }
            if (turning >= 0.5f && swapping) ride()
            if (turning >= 1) {
                turning = -1f
                face.react(Expression.SMILE, 1.8f)
            } else {
                // Winds up a little the other way, whips round, settles.
                val t = turning
                whirl = 2 * PI.toFloat() * t * t * (3 - 2 * t) - if (t < 0.25f) 0.35f * sin(PI.toFloat() * t * 4) else 0f
            }
        }

        // The whole of it tips toward the low side, about its feet.
        val kit = kit
        val tip = if (kit == null) felt.roll - balance.lean else if (kit.gear == Gear.BICYCLE) -balance.lean * 0.4f else 0f
        Turn.angles(turn, 0f, spin + whirl, tip)
        still(lent)
        lentAt.fill(0f)
        if (kit != null) {
            // Off the floor, leaning, and centred on the turntable. It flies where the phone leans.
            val wings = kit.gear == Gear.WINGSUIT
            Turn.angles(lent, kit.tiltX, 0f, kit.tiltZ + if (wings) -balance.lean * 1.6f * kit.hold else 0f)
            // Wings turn about the hips, wheels about the ground.
            if (wings) {
                Turn.act(lentAt, lent, hips[0], hips[1], hips[2])
                for (i in 0..2) lentAt[i] = hips[i] - lentAt[i]
            }
            lentAt[1] += kit.lift
            lentAt[2] += kit.gear.ahead * kit.hold
        }
        Turn.act(lentAt, turn, lentAt[0], lentAt[1], lentAt[2])
        lentAt[0] += balance.slide
        Turn.mul(turn, turn, lent)
        if (kit != null && kit.gear == Gear.BICYCLE) {
            Turn.act(move, turn, hips[0] - kit.book.rest[0], 0f, hips[2] - kit.book.rest[2])
            put(kit.base)
        }
        Turn.act(move, turn, 0f, -SOLE, 0f)
        put(asset.root)
        if (kit != null && kit.gear == Gear.WINGSUIT) transforms.setTransform(transforms.getInstance(kit.base), matrix)
        transforms.commitLocalTransformTransaction()
        carry(dt)
        animator.updateBoneMatrices()
        act()
    }

    /** How far an eye is closed, 0 to 1: its own wink, and the blink of both. */
    private fun closure(right: Boolean): Float {
        val own = face[if (right) Muscle.LidR else Muscle.LidL].coerceIn(0f, 1f)
        return own + eyes.lid * (1 - own)
    }

    private val matrix = FloatArray(16)
    private val turn = FloatArray(4)
    private val move = FloatArray(3)
    private val size = FloatArray(3)

    /** What is left of the player's pull on a joint its gear holds. */
    private val gaze = FloatArray(4)
    private val goal = FloatArray(4)
    private val lent = FloatArray(4)
    private val lentAt = FloatArray(3)
    private fun still(q: FloatArray) { q[0] = 0f; q[1] = 0f; q[2] = 0f; q[3] = 1f }

    /** There, as the whole of it is turned. */
    private fun put(entity: Int) {
        for (i in 0..2) move[i] += lentAt[i]
        Turn.matrix(matrix, move, turn, ONE)
        transforms.setTransform(transforms.getInstance(entity), matrix)
    }

    /** Turns a joint by these angles in the Hub's axes, or half of it, and moves it. */
    private fun pose(name: String, x: Float, y: Float, z: Float, half: Boolean = false, dx: Float = 0f, dy: Float = 0f, dz: Float = 0f) {
        val joint = joints[name] ?: return
        Turn.angles(turn, x, y, z)
        if (half) Turn.half(turn)
        var mx = dx; var my = dy; var mz = dz
        val kit = kit
        if (kit != null && kit.hold > 0 && joint.stance >= 0) {
            kit.stance.turns.copyInto(goal, 0, joint.stance * 4, joint.stance * 4 + 4)
            Turn.mul(goal, gaze, goal)
            Turn.slerp(turn, turn, goal, 0, kit.hold)
            // The hips.
            if (joint.stance == 0) {
                val to = kit.stance.hips
                mx += (to[0] - mx) * kit.hold; my += (to[1] - my) * kit.hold; mz += (to[2] - mz) * kit.hold
            }
        }
        Turn.mul(turn, joint.frame, turn)
        Turn.mul(turn, turn, joint.tail)
        Turn.act(move, joint.frame, mx, my, mz)
        for (i in 0..2) move[i] += joint.move[i]
        Turn.matrix(matrix, move, turn, joint.size)
        transforms.setTransform(joint.at, matrix)
    }

    /** The lid lies down on the face as it closes: the eye flattens behind it, whole to Lid1, half at Lid2,
     *  and folds away once shut (the Hub's eyeDepth and foldEye). */
    private fun fold(name: String, closure: Float) {
        val joint = joints[name] ?: return
        val depth = if (closure * 3 < 1) 1f else max(0f, (3 - closure * 3) / 2)
        for (i in 0..2) size[i] = if (closure >= 0.96f) 0.001f else joint.size[i] * (1 - (1 - max(0.001f, depth)) * joint.ahead[i] * joint.ahead[i])
        Turn.act(move, joint.frame, 0f, 0f, -0.04f * (1 - depth))
        for (i in 0..2) move[i] += joint.move[i]
        Turn.matrix(matrix, move, joint.turn, size)
        transforms.setTransform(joint.at, matrix)
    }

    private fun act() {
        for (n in features.indices) {
            val feature = features[n]
            val weights = feature.weights
            var open = 1f
            if (feature.lid != null) {
                val closed = closure(feature.right)
                open = 1 - closed
                // Straight lines between three steps follow the eyeball instead of cutting through it.
                val at = closed * 3
                weights[feature.lid[0]] = if (at < 1) at else max(0f, 2 - at)
                weights[feature.lid[1]] = if (at < 1) 0f else if (at < 2) at - 1 else 3 - at
                weights[feature.lid[2]] = if (at < 2) 0f else at - 2
            }
            // On the head: the closed eye, smooth, over the hollow the open one sits in.
            if (feature.shutR >= 0) weights[feature.shutR] = max(0f, closure(true) * 3 - 2)
            if (feature.shutL >= 0) weights[feature.shutL] = max(0f, closure(false) * 3 - 2)
            for (i in feature.shapes.indices) weights[feature.shapes[i]] = face.weight(feature.muscles[i]) * open
            skins.setMorphWeights(feature.at, weights, 0)
        }
    }

    private companion object {
        val ONE = floatArrayOf(1f, 1f, 1f)

        /** Measured on the model at rest: gltfio's own box is wrong for a body with bones. */
        const val SOLE = -0.9512f
        const val TOP = 0.8546f
        val POKED = arrayOf(Expression.SURPRISE, Expression.LAUGH, Expression.WINK, Expression.GRIN)
        val NOSED = arrayOf(Expression.SURPRISE, Expression.WINK, Expression.GRIN)
        val UP = arrayOf(Expression.SMIRK, Expression.LAUGH, Expression.PROUD)

        val LIMBED = listOf("Pelvis", "Torso", "Head") + listOf("_L", "_R").flatMap { s -> listOf("Arm", "Forearm", "Hand", "Thigh", "Shin").map { it + s } }
        val DIGIT = Regex("""(Thumb|Index|Middle|Ring|Little)\W([LR])\W(0\d)""")

        /** The Hub's joints, under the names the iPhone's model gives them (mobile/scripts/build-chrome-usdz.py). */
        val BODY = mapOf("Haut du corps" to "Torso", "Cou" to "Neck", "Tête" to "Head", "Pelvis" to "Pelvis")
        val PARTS = mapOf(
            "Cuisse" to "Thigh", "Genou" to "KneeHelp", "Tibia" to "Shin", "Pied" to "Foot", "Paupière" to "White", "Œil" to "Eye",
            "Pupille" to "Pupil", "Bras" to "Arm", "Avant-bras" to "Forearm", "Main" to "Hand", "Avant-bras haut" to "ForearmUpper",
            "Avant-bras milieu" to "ForearmMid", "Coude" to "ElbowHelp", "Clavicule" to "Clavicle", "Epaule" to "ShoulderHelp",
        )
        val LIMBS = Array(2) { i ->
            arrayOf("Thigh", "Foot", "Shin", "KneeHelp", "Arm", "ShoulderHelp", "Clavicle", "Forearm", "ForearmUpper", "ForearmMid", "ElbowHelp", "Hand", "White", "Eye", "Pupil")
                .map { it + if (i == 0) "_L" else "_R" }.toTypedArray()
        }
    }
}
