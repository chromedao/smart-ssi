package xyz.chromedao.smartssi.skills

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import com.google.android.filament.Box
import com.google.android.filament.Camera
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import xyz.chromedao.smartssi.BuildConfig
import xyz.chromedao.smartssi.chrome.Easel
import xyz.chromedao.smartssi.chrome.Machine
import xyz.chromedao.smartssi.chrome.Shape
import xyz.chromedao.smartssi.chrome.Sky
import xyz.chromedao.smartssi.chrome.Stage
import xyz.chromedao.smartssi.chrome.Tone
import xyz.chromedao.smartssi.chrome.Turn
import xyz.chromedao.smartssi.ring.glow

/**
 * The medals of My Skills (assets/skills/Medals.shape), all on one stage laid under the page: iOS's MedalStage. Each
 * stands where its slot is, and comes forward when it is opened. Earned, a medal has the colours of the game's guide on
 * its rim and a scene of its own behind its symbol (MedalPaint); until then it is dark metal.
 */
@SuppressLint("ViewConstructor")
class MedalStage(context: Context, machine: Machine) : Stage(context, machine) {
    var calm = false

    // Where things are, in points. The stage and its slots share one space; its place on screen comes with it.
    /** How far the stage's top is above the screen's. */
    var above = 0f

    /** The middle of the open medal on the screen, and its side. */
    private val hero = FloatArray(3)
    fun hero(x: Float, y: Float, side: Float) { hero[0] = x; hero[1] = y; hero[2] = side }

    /** Development: every medal is lit. */
    var lit = false

    private class Slot { var x = 0f; var y = 0f; var side = 0f; var goal = 0f }
    private val slots = Skill.all.associate { it.id to Slot() }

    private inner class Medal(val skill: Skill, val slot: Slot, val body: Int, val sway: Float) {
        val dark = easel.paint("rim", false)
        val film = easel.paint("film", false, true)
        val scene = easel.paint("scene", false, true)
        val face = easel.paint("face", false)
        val line = easel.paint("line", false, true)

        /** All its parts, and those which come and go. */
        val parts = mutableListOf<Int>()
        var rim = 0
        var symbol = 0
        var mark = 0
        var glass = 0
        var edge = 0

        /** Its pictures on the wall, made when it is first lit, and those it wears now. */
        var small: MedalPaint.Pictures? = null
        var asked = false
        var worn: MedalPaint.Pictures? = null

        /** Its pictures have just been put on: they are painted at once. */
        var fresh = false
        var here = false

        /** How lit it is: 0 never earned, 1 earned. */
        var level = slot.goal
        var painted = -1f
        var spin = 0f
        var speed = 0f
        var tilt = 0f
        val turn = FloatArray(4)

        /** How it was turned and lit when it was last painted: with less motion asked for, nothing else repaints it. */
        val seen = FloatArray(5)
    }

    private val easel = Easel(engine, machine.materials, scene)
    private val medals = mutableListOf<Medal>()
    private val points = HashMap<String, VertexBuffer>()
    private val orders = HashMap<String, IndexBuffer>()
    private val shared = mutableListOf<MaterialInstance>()
    private var sky: Sky? = null
    private var paints: MedalPaint? = null

    /** Finer pictures, for the one that is open. */
    private var large: MedalPaint.Pictures? = null

    /** The wall goes dark behind the open medal. */
    private var veil: MaterialInstance? = null
    private var curtain = 0

    init {
        thread(name = "skills") {
            try {
                val shape = Shape.read(context, "skills", "Medals")
                hands.post { if (!gone) build(shape) }
            } catch (e: Exception) { hands.post { fail(e) } }
        }
    }

    private fun fail(e: Exception) {
        failed = true
        Log.e("skills", "could not load", e)
    }

    // MARK: What the page asks

    fun place(id: String, x: Float, y: Float, side: Float) = slots.getValue(id).let { it.x = x; it.y = y; it.side = side }

    fun light(id: String, earned: Boolean) { slots.getValue(id).goal = if (earned || (BuildConfig.DEBUG && lit)) 1f else 0f }

    private var open: Medal? = null

    /** How far the open medal is on its way, 0 in its slot, 1 in front. */
    private var way = 0f
    private var wayGoal = 0f
    private val shown = FloatArray(3)
    private var held = false

    fun show(id: String) {
        val medal = medals.find { it.skill.id == id } ?: return
        if (open !== medal) way = 0f
        open = medal
        wayGoal = 1f
        shown[2] = 0f
        held = false
    }

    fun hide() {
        wayGoal = 0f
        held = false
    }

    /** It turns under the finger: points, then points a second when the finger goes. */
    fun drag(x: Float, y: Float) {
        val medal = open ?: return
        held = true
        medal.speed = 0f
        medal.spin += x * 0.011f
        medal.tilt = (medal.tilt + y * 0.006f).coerceIn(-0.55f, 0.55f)
    }

    fun letGo(speed: Float) {
        held = false
        open?.speed = (speed * 0.011f).coerceIn(-12f, 12f)
    }

    // MARK: Building

    private fun metal(paint: MaterialInstance, tone: Float, rough: Float, metal: Float): MaterialInstance {
        paint.setParameter("baseColorFactor", Tone.light(tone * 0.97f), Tone.light(tone * 0.98f), Tone.light(tone), 1f)
        paint.setParameter("roughnessFactor", rough)
        paint.setParameter("metallicFactor", metal)
        return paint
    }

    private fun build(shape: Shape) = try {
        sky = Sky(context, engine, "skills/Sky.png", SKY).also { scene.indirectLight = it.light }
        for (part in shape.parts) {
            points[part.node] = easel.points(part.points).also { it.setBufferAt(engine, 0, shape.slice(part.at, part.points * Easel.STRIDE)) }
            orders[part.node] = easel.order(part.corners, part.wide, shape.slice(part.order, part.corners * if (part.wide) 4 else 2))
        }
        fun paint(tone: Float, rough: Float, metal: Float) = metal(easel.paint("part", false), tone, rough, metal).also { shared += it }
        val black = paint(0.012f, 0.42f, 0f)
        val clip = paint(0.03f, 0.34f, 0f)
        val satin = paint(0.42f, 0.36f, 1f)
        for ((i, skill) in Skill.all.withIndex()) {
            val medal = Medal(skill, slots.getValue(skill.id), easel.node(), i.toFloat())
            fun hang(what: String, paint: MaterialInstance): Int {
                val b = shape.parts.first { it.node == what }.box
                return easel.hang(medal.body, points.getValue(what), orders.getValue(what), paint, Box(b[0], b[1], b[2], b[3], b[4], b[5])).also { medal.parts += it }
            }
            metal(medal.dark, 0.36f, 0.34f, 1f)
            medal.rim = hang("Rim", medal.dark)
            hang("Clips", clip)
            hang("Dish", black)
            hang("Back", satin)
            medal.symbol = hang(skill.id, medal.face)
            if (skill.secret) medal.mark = hang("secret", medal.face)
            medal.glass = hang("Scene", medal.scene)
            medal.edge = hang("Line", medal.line)
            medals += medal
        }
        val dark = easel.paint("veil", true, true).also { veil = it }
        val b = shape.parts.first { it.node == "Scene" }.box
        curtain = easel.hang(0, points.getValue("Scene"), orders.getValue("Scene"), dark, Box(b[0], b[1], b[2], b[3], b[4], b[5]))
        val brush = machine.brush
        // Without it the medals are lit all the same, in plain metal.
        if (brush != null) MedalPaint(engine, brush, shape, hands) { paints = null }.also { paints = it; brushed = it }.pictures(1024) { large = it }
        val all = (shared + dark + medals[0].run { listOf(dark, film, face) }).map { it.material }.distinctBy { it.nativeObject }
        var left = all.size
        prepare(all) {
            left -= 1
            if (left == 0 && !gone) drawn = 0
        }
    } catch (e: Exception) {
        fail(e)
    }

    /** Whoever has to be sent home at the end, even when it could not paint. */
    private var brushed: MedalPaint? = null

    override fun turned(on: Boolean) {
        last = Float.NaN
        if (!on) held = false
    }

    override fun clear() {
        for (medal in medals) {
            for (part in medal.parts) easel.drop(part)
            easel.drop(medal.body)
            for (paint in listOf(medal.dark, medal.film, medal.scene, medal.face, medal.line)) engine.destroyMaterialInstance(paint)
        }
        if (curtain != 0) easel.drop(curtain)
        veil?.let(engine::destroyMaterialInstance)
        for (paint in shared) engine.destroyMaterialInstance(paint)
        for (one in points.values) engine.destroyVertexBuffer(one)
        for (one in orders.values) engine.destroyIndexBuffer(one)
        // Last: the paints above wore its pictures.
        brushed?.destroy()
        scene.indirectLight = null
        sky?.destroy()
    }

    // MARK: Time

    private val dp = resources.displayMetrics.density
    private var seconds = 0f
    private var time = 0f
    private var lean = 0f
    private var last = Float.NaN
    private var beat = 0
    private val a = FloatArray(4)
    private val place = FloatArray(3)
    private val size = FloatArray(3)
    private val at = FloatArray(16)
    private val flat = floatArrayOf(0f, 0f, 0f, 1f)

    override fun live(dt: Float) {
        val dt = min(dt, 0.05f)
        val wide = width / dp
        val tall = height / dp
        // The camera is so far that a medal at the edge of the page looks as straight as one in the middle. One unit is a hundred points.
        camera.setProjection(2 * atan(tall / UNIT / 2 / AWAY) * 180.0 / PI, aspect.toDouble(), 1.0, 100.0, Camera.Fov.VERTICAL)
        camera.lookAt(0.0, 0.0, AWAY.toDouble(), 0.0, 0.0, 0.0, 0.0, 1.0, 0.0)

        seconds += dt
        if (!calm) time += dt
        way += (wayGoal - way) * (1 - exp(-7 * dt))
        if (abs(wayGoal - way) < 0.002f) {
            way = wayGoal
            if (wayGoal == 0f) open = null
        }
        // From the screen to the page.
        val x = hero[0]
        val y = hero[1] + above
        val soon = if (shown[2] == 0f) 1f else 1 - exp(-8 * dt)
        shown[0] += (x - shown[0]) * soon
        shown[1] += (y - shown[1]) * soon
        shown[2] += (hero[2] - shown[2]) * soon
        // Scrolling pushes the medals back a little, like coins on a shelf.
        val push = if (calm || open != null || last.isNaN()) 0f else ((above - last) * 0.02f).coerceIn(-0.3f, 0.3f)
        last = above
        lean += (push - lean) * (1 - exp(-8 * dt))

        val eased = way * way * (3 - 2 * way)
        val screen = resources.displayMetrics.heightPixels / dp + 100
        beat += 1
        val painter = paints?.takeIf { it.free }
        var jobs = 0
        for (i in medals.indices) {
            val medal = medals[i]
            val mine = medal === open
            val slot = medal.slot
            var middleX = slot.x + slot.side / 2
            var middleY = slot.y + slot.side / 2
            var side = slot.side
            if (mine) {
                middleX += (shown[0] - middleX) * eased
                middleY += (shown[1] - middleY) * eased
                side += (shown[2] * 1.05f - side) * eased
            }
            val dark = open != null && !mine && eased * 1.6f >= 1
            show(medal, side > 0 && middleY + side / 2 - above > -40 && middleY - side / 2 - above < screen && !dark)
            move(medal, mine && held, dt)
            if (!medal.here) continue
            // In front of the veil, and no bigger for it.
            val near = if (mine) NEAR else 0f
            val less = (AWAY - near) / AWAY
            size.fill(side / 2 / UNIT / 1.02f * less * if (open != null && !mine) 1 - 0.12f * min(1f, eased * 1.6f) else 1f)
            place[0] = (middleX - wide / 2) / UNIT * less
            place[1] = (tall / 2 - middleY) / UNIT * less
            place[2] = near
            val sway = if (calm || (mine && held)) 0f else 1f
            Turn.about(medal.turn, 0.08f + medal.tilt + lean + sin(seconds * 0.7f + medal.sway) * 0.035f * sway, 1f, 0f, 0f)
            Turn.about(a, -0.24f + medal.spin + sin(seconds * 0.5f + medal.sway * 1.7f) * 0.15f * sway, 0f, 1f, 0f)
            Turn.mul(medal.turn, medal.turn, a)
            Turn.matrix(at, place, medal.turn, size)
            engine.transformManager.let { it.setTransform(it.getInstance(medal.body), at) }
            paint(medal, mine)
            // On the wall, each is painted every other frame: they move slowly.
            val worn = medal.worn
            if (painter == null || worn == null || !(mine || medal.fresh || (beat + i) % 2 == 0) || (calm && !medal.fresh && same(medal))) continue
            painter.jobs[jobs++].let {
                it.pictures = worn
                it.skill = medal.skill
                it.level = medal.level
                medal.turn.copyInto(it.turn)
            }
            medal.fresh = false
            medal.turn.copyInto(medal.seen)
            medal.seen[4] = medal.level
        }
        painter?.paint(jobs, time)
        shade(min(1f, eased * 1.6f), wide, tall)
    }

    private fun same(medal: Medal): Boolean {
        for (i in 0..3) if (medal.seen[i] != medal.turn[i]) return false
        return medal.seen[4] == medal.level
    }

    private var shaded = 0f

    /** Between the wall and the open medal, right across the page. */
    private fun shade(much: Float, wide: Float, tall: Float) {
        val much = if (open == null) 0f else much
        if (much > 0) {
            size.fill(max(wide, tall) / UNIT)
            place[0] = 0f
            place[1] = 0f
            place[2] = NEAR / 2
            Turn.matrix(at, place, flat, size)
            engine.transformManager.let { it.setTransform(it.getInstance(curtain), at) }
            veil?.setParameter("baseColorFactor", 0f, 0f, 0f, much)
        }
        if (much > 0 != shaded > 0) if (much > 0) scene.addEntity(curtain) else scene.removeEntity(curtain)
        shaded = much
    }

    private fun show(medal: Medal, on: Boolean) {
        if (on == medal.here) return
        medal.here = on
        if (on) medal.painted = -1f else for (part in medal.parts) scene.removeEntity(part)
        if (on) for (part in medal.parts) if (part != medal.symbol && part != medal.mark && part != medal.glass && part != medal.edge) scene.addEntity(part)
    }

    private fun move(medal: Medal, held: Boolean, dt: Float) {
        if (!held) {
            medal.spin += medal.speed * dt
            medal.speed *= exp(-2.1f * dt)
            // Left alone, it comes back with its symbol in front.
            if (abs(medal.speed) < 0.9f) {
                val home = round(medal.spin / FULL) * FULL
                medal.spin += (home - medal.spin) * (1 - exp(-2.2f * dt))
            }
            medal.tilt *= exp(-1.8f * dt)
        }
        medal.level += (medal.slot.goal - medal.level) * (1 - exp(-3 * dt))
    }

    private fun paint(medal: Medal, open: Boolean) {
        val lit = medal.level > 0.02f
        val paints = paints
        if (lit && paints != null && !medal.asked) {
            medal.asked = true
            paints.pictures(512) { medal.small = it }
        }
        val wear = if (!lit || paints == null) null else if (open) large else medal.small
        if (wear !== medal.worn) {
            medal.worn = wear
            medal.painted = -1f
            if (wear != null) {
                medal.fresh = true
                medal.film.setParameter("baseColorMap", wear.rim, AROUND)
                medal.film.setParameter("baseColorIndex", 0)
                medal.scene.setParameter("baseColorMap", wear.scene, AROUND)
                medal.scene.setParameter("baseColorIndex", 0)
            }
            engine.renderableManager.let { it.setMaterialInstanceAt(it.getInstance(medal.rim), 0, if (wear != null) medal.film else medal.dark) }
        }
        if (abs(medal.level - medal.painted) <= 0.004f) return
        medal.painted = medal.level
        val on = min(1f, medal.level)
        metal(medal.face, 0.7f + 0.3f * on, 0.4f - 0.3f * on, 1f)
        // Never black, whatever it reflects.
        (0.03f + 0.21f * on).let { medal.face.setParameter("emissiveFactor", it, it, it) }
        // The skill's second colour round the scene.
        fun tone(shift: Int) = (medal.skill.b shr shift and 255) / 255f * on
        medal.line.glow(tone(16), tone(8), tone(0))
        have(medal.glass, wear != null)
        have(medal.edge, lit)
        have(medal.symbol, lit || medal.mark == 0)
        if (medal.mark != 0) have(medal.mark, !lit)
    }

    private fun have(part: Int, on: Boolean) = if (on) scene.addEntity(part) else scene.removeEntity(part)

    private companion object {
        const val UNIT = 100f
        const val AWAY = 60f

        /** Where the open medal is, nearer than the wall. */
        const val NEAR = 2f
        const val FULL = 2 * PI.toFloat()
        const val SKY = 0.85f

        /** The rim's picture goes all the way round. */
        val AROUND = TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.REPEAT,
            TextureSampler.WrapMode.CLAMP_TO_EDGE, TextureSampler.WrapMode.CLAMP_TO_EDGE).apply { anisotropy = 8f }
    }
}
