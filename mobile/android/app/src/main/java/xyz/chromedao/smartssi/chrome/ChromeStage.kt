package xyz.chromedao.smartssi.chrome

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.filament.Camera
import com.google.android.filament.EntityManager
import com.google.android.filament.Material
import com.google.android.filament.RenderTarget
import com.google.android.filament.Texture
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.ResourceLoader
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.tan
import org.json.JSONObject
import xyz.chromedao.smartssi.hub.Look

/** The 3D picture: the Chrome in its studio, the camera, and the player's fingers. The same as iOS's ChromeStage. */
@SuppressLint("ViewConstructor")
class ChromeStage(context: Context, machine: Machine) : Stage(context, machine) {
    /** Nearer the face than the feet: the title makes room for the head. */
    var close by mutableStateOf(false)
        private set
    private val notes = context.getSharedPreferences("chrome", Context.MODE_PRIVATE)

    /** The player found out that it feels the phone. */
    var played by mutableStateOf(notes.getBoolean("played", false))
        private set
    /** For whoever asked the phone for less movement. */
    var calm = false
        set(on) {
            field = on
            figure?.calm = on
            hold()
        }

    private val studio = Studio(context, engine, scene)
    private val materials = machine.materials
    private val loader = AssetLoader(engine, materials, EntityManager.get())
    private val scenery = Scenery(engine, materials, scene)
    private val easel = Easel(engine, materials, scene)
    private val stock = Stock(context)
    private val wardrobe = Wardrobe(context, easel, stock)
    private var asset: FilamentAsset? = null
    private var coat: Coat? = null
    private var figure: ChromeFigure? = null

    private val grip = Grip(context)
    private val touch = Touch(context)

    init {
        picture.setVisibleLayers(0xff, 1 or Scenery.BEHIND_IT)
        thread(name = "chrome-sounds") { touch.warm() }
        // The black stage shows first; the Chrome comes on it.
        post { if (!gone) build() }
        contentDescription = "My Chrome, a living 3D character"
    }

    private fun build() = try {
        val started = System.nanoTime()
        val file = context.assets.openFd("Chrome.glb").use { it.createInputStream().channel.map(FileChannel.MapMode.READ_ONLY, it.startOffset, it.length) }
        val bytes = ByteBuffer.allocateDirect(file.remaining()).put(file).apply { flip() }
        val made = checkNotNull(loader.createAsset(bytes)) { "Chrome.glb" }
        ResourceLoader(engine).run {
            loadResources(made)
            destroy()
        }
        // The eyes and the teeth shine.
        for (material in made.instance.materialInstances) if (material.name.startsWith("Chrome - Painted")) material.setParameter("roughnessFactor", 0.2f)
        coat = Coat(context, engine, made).also { it.graphite() }
        asset = made
        figure = ChromeFigure(engine, made).also {
            made.releaseSourceData()
            it.calm = calm
            it.onFeel = { feel ->
                touch.play(feel)
                know()
            }
            it.onSay = touch::say
            it.heard = { touch.heard }
            it.hat = wardrobe.head
            it.step(0.016f)
        }
        // The phone prepares its drawing first: the Chrome never comes on in jerks.
        val all = (made.instance.materialInstances.map { it.material } + scenery.paints).distinctBy { it.nativeObject }
        var left = all.size + 1
        fun one() {
            left -= 1
            if (left == 0 && !gone) {
                scene.addEntities(made.entities)
                drawn = 0
                Log.i("chrome", "on stage after ${(System.nanoTime() - started) / 1_000_000} ms")
                wantedGear?.let { bring(it) }
                warm()
            }
        }
        prepare(all, Material.UserVariantFilterBit.SKINNING, ::one)
        // Dressed before anybody sees it.
        wanted?.let { put(it, false, false, ::one) } ?: one()
    } catch (e: Exception) {
        failed = true
        Log.e("chrome", "could not load", e)
    }

    // MARK: Its looks

    /** What it wears, or is about to; none for the graphite one. */
    private var wanted by mutableStateOf<Look?>(null)

    /** What it has on now. */
    private var dressed by mutableStateOf<Look?>(null)

    /** On stage, with everything it was told to wear. */
    val dressedUp get() = ready && dressed == wanted

    /** The colours its body has now. */
    private var painted: Colours? = null
    private val painter = Executors.newSingleThreadExecutor()
    private fun colours(look: Look?) = look?.takeIf { !it.bare }?.let { Colours(it.skin, it.outfit, it.accent) }

    /** A Chrome's look, or the graphite one back. Before it is on stage nobody sees it change. */
    fun wear(look: Look?, swiftly: Boolean = false) {
        // The background is not on the Chrome.
        val next = look?.copy(backdrop = emptyList())
        if (next == wanted) return
        // The same Chrome with something else on needs no turn: the player is looking at its head.
        val turn = !swiftly && colours(next) != colours(wanted)
        wanted = next
        if (coat != null) put(next, turn, !swiftly)
    }

    private fun put(look: Look?, turn: Boolean, pop: Boolean, done: () -> Unit = {}) {
        val coat = coat ?: return
        val colours = colours(look)
        val pieces = look?.pieces.orEmpty()
        painter.execute {
            val mixed = colours?.let(coat::mix)
            val rough = coat.roughness()
            val read = wardrobe.read(pieces)
            hands.post {
                if (gone) return@post
                if (look == wanted) figure?.change(turn && ready) {
                    if (colours != painted) if (colours == null) coat.graphite() else coat.wear(colours, mixed!!, rough)
                    painted = colours
                    wardrobe.wear(pieces, read)
                    dressed = look
                    if (ready && pop) figure?.pop()
                }
                done()
            }
        }
    }

    /** The paints of what it may try on, made ready before they are needed. */
    private fun warm() {
        for (paint in listOf(easel.paint("warm", false), easel.paint("warm", true), easel.paint("warm", true, true))) {
            paint.material.compile(Material.CompilerPriorityQueue.LOW, Material.UserVariantFilterBit.DYNAMIC_LIGHTING, hands) { if (!gone) engine.destroyMaterialInstance(paint) }
        }
    }

    private var wantedGear: Gear? = null
    private var book: GearBook? = null

    /** The game's wings or its bicycle; nothing, and it is on foot again. */
    fun take(gear: Gear?) {
        if (gear == wantedGear) return
        wantedGear = gear
        spinSpeed = 0f
        // The short way round.
        figure?.let {
            val want = gear?.spin ?: 0f
            spinGoal = want + round((it.spin - want) / FULL) * FULL
        }
        if (drawn >= 0) bring(gear)
    }

    private fun bring(gear: Gear?) {
        if (gear == null) {
            figure?.take(null)
            return
        }
        painter.execute {
            try {
                val poses = book ?: GearBook(JSONObject(context.assets.open("gear/Gear.json").use { it.readBytes() }.decodeToString())).also { book = it }
                val shape = stock.take("gear", gear.title)
                val cloths = if (gear == Gear.WINGSUIT) Wingsuit.Cloths.read(context) else null
                hands.post {
                    if (gone || wantedGear != gear) return@post
                    figure?.take(if (cloths != null) Wingsuit(easel, shape, cloths, poses) else Bicycle(easel, shape, poses).also { it.held = crank })
                }
            } catch (e: Exception) {
                Log.e("chrome", "gear $gear", e)
            }
        }
    }

    /** Face to face, higher up: the fitting room is under the Chrome. */
    var fitting = false
        set(on) {
            if (field == on) return
            field = on
            whole = false
            if (on) {
                nearBefore = nearGoal
                nearGoal = 0.55f
            } else nearGoal = nearBefore
        }

    /** In the fitting room, from head to toe: what it wears there is bigger than a hat. */
    var whole = false
        set(on) {
            if (field == on) return
            field = on
            if (fitting) nearGoal = if (on) 0f else 0.55f
        }
    private var nearBefore = 0f
    private var raised = 0f

    /** What the words and the shelves cover of the picture, above and below (parts of its height). */
    private var above = 0.16f
    private var below = 0.14f
    private var aboveGoal = above
    private var belowGoal = below
    fun cover(above: Float, below: Float) {
        aboveGoal = above
        belowGoal = below
    }

    /** How far the camera has made room above the shelves, and for what: how tall, how wide, its middle (metres). */
    private var room = 0f
    private var shotTall = STANDING[0]
    private var shotWide = STANDING[1]
    private var shotMiddle = STANDING[2]

    // MARK: Portraits

    private var posing: ((Bitmap) -> Unit)? = null

    /** Its face now, square, on a clear background. */
    fun portrait(done: (Bitmap) -> Unit) {
        if (ready) posing = done
    }

    private inner class Portrait(wide: Int, high: Int) {
        val sheet: Texture = Texture.Builder().width(wide).height(high).levels(1).usage(Texture.Usage.COLOR_ATTACHMENT or Texture.Usage.SAMPLEABLE or Texture.Usage.BLIT_SRC)
            .sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.RGBA8).build(engine)
        val target: RenderTarget = RenderTarget.Builder().texture(RenderTarget.AttachmentPoint.COLOR, sheet).build(engine)
        val lens = EntityManager.get().create()
        val camera = engine.createCamera(lens).apply { setExposure(1f) }
        val view = engine.createView().also {
            it.colorGrading = machine.colours
            it.scene = scene
            it.camera = camera
            it.renderTarget = target
            it.viewport = Viewport(0, 0, wide, high)
            it.blendMode = View.BlendMode.TRANSLUCENT
            it.multiSampleAntiAliasingOptions = it.multiSampleAntiAliasingOptions.apply { enabled = true; sampleCount = 4 }
            it.antiAliasing = View.AntiAliasing.NONE
            it.setShadowingEnabled(false)
            it.setDynamicLightingOptions(0.5f, 30f)
            it.setVisibleLayers(0xff, 1)
        }

        fun destroy() {
            engine.destroyView(view)
            engine.destroyRenderTarget(target)
            engine.destroyTexture(sheet)
            engine.destroyCameraComponent(lens)
            EntityManager.get().destroy(lens)
        }
    }

    /** Within a picture of the stage: the head alone, from where the camera is. */
    private fun shoot(done: (Bitmap) -> Unit) {
        val figure = figure ?: return
        val studio = Portrait(FACE, FACE)
        val face = FloatArray(3).also(figure::face)
        val away = tall / 2 / tan(FOV * PI.toFloat() / 360)
        studio.camera.setProjection(2 * Math.toDegrees(atan(0.31 / away)), 1.0, 0.05, 40.0, Camera.Fov.VERTICAL)
        studio.camera.lookAt(face[0].toDouble(), (face[1] + sin(tilt) * away).toDouble(), (cos(tilt) * away).toDouble(), face[0].toDouble(), face[1].toDouble(), 0.0, 0.0, 1.0, 0.0)
        clearly { renderer.render(studio.view) }
        val pixels = ByteBuffer.allocateDirect(FACE * FACE * 4)
        renderer.readPixels(studio.target, 0, 0, FACE, FACE, Texture.PixelBufferDescriptor(pixels, Texture.Format.RGBA, Texture.Type.UBYTE, 1, 0, 0, 0, hands) {
            if (gone) return@PixelBufferDescriptor
            studio.destroy()
            pixels.rewind()
            done(Bitmap.createBitmap(FACE, FACE, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(pixels) })
        })
    }

    // MARK: On the player's card

    /** Standing on the card, and not on its own page. */
    private var card = false

    /** How the phone leans, which moves the eye round the Chrome on its card. */
    private var leanX = 0f
    private var leanY = 0f
    fun lean(x: Float, y: Float) {
        if (film != null) return
        leanX = x
        leanY = y
    }

    /** It leaves its page for the card, until `leave`. */
    fun pane(context: Context) = Pane(context).also {
        it.sheet.setVisibleLayers(0xff, 1)
        pane = it
        card = true
    }

    fun leave(from: Pane) {
        if (gone || pane !== from) return
        stop()
        pane = null
        card = false
        leanX = 0f
        leanY = 0f
        dragging = false
        from.destroy()
    }

    /** From the finger, on the card: points, then points a second when it goes. */
    fun turn(points: Float) {
        spinGoal = Float.NaN
        dragging = true
        spinSpeed = 0f
        figure?.let { it.spin += points * TURN }
    }

    fun letGo(speed: Float) {
        dragging = false
        spinSpeed = (speed * TURN).coerceIn(-9f, 9f)
    }

    /** Facing whoever looks at the card, with a smile. */
    fun face() {
        spinSpeed = 0f
        figure?.let {
            spinGoal = home(it)
            it.greet()
        }
    }

    private fun home(figure: ChromeFigure) = round(figure.spin / FULL) * FULL

    /** The head stays at the same place under the top of the picture, with room above it for a tall hat: a taller one shows more of the body. */
    private fun card(camera: Camera, height: Float, points: Float, aspect: Float) {
        val tall = points / METRE
        val middle = height * 1.05f + 0.23f - tall / 2
        val away = tall / 2 / tan(FOV * PI.toFloat() / 360)
        camera.setProjection(FOV.toDouble(), aspect.toDouble(), 0.05, 40.0, Camera.Fov.VERTICAL)
        camera.lookAt((sin(leanX * 0.16f) * away).toDouble(), (middle + sin(leanY * 0.05f) * away).toDouble(), (cos(leanX * 0.16f) * away).toDouble(), 0.0, middle.toDouble(), 0.0, 0.0, 1.0, 0.0)
    }

    // MARK: Filming

    /** One turn of the Chrome on its card, picture by picture, on a clear background. While it films, time goes one frame of
     *  the film at a time, however long each takes to draw. */
    class Film(val frames: Int, val rate: Int, val wide: Int, val high: Int, val points: Float, val spin: (Float) -> Float, val lean: (Float, FloatArray) -> Unit,
        /** A picture, on the main thread; whoever takes it says when it is done with it. */
        val each: (Int, ByteBuffer, done: () -> Unit) -> Unit) {
        // It smiles before the first picture, which is the one people see in a feed.
        internal var frame = -24
        internal var home = 0f
        internal val free = ArrayDeque(List(3) { ByteBuffer.allocateDirect(wide * high * 4) })
        internal val eye = FloatArray(2)
    }
    private var film: Film? = null
    private var set: Portrait? = null

    fun film(one: Film) {
        stop()
        film = one
    }

    /** Films no more: it is done, or nobody waits for it. */
    fun stop() {
        val old = film ?: return
        film = null
        set?.destroy()
        set = null
        dragging = false
        leanX = 0f
        leanY = 0f
        if (old.frame > -24) figure?.let { it.spin = home(it) }
    }

    // Asked for while the Chrome was still dressing, or faster than the pictures are taken: the stage waits.
    override fun due(): Boolean {
        val film = film ?: return true
        return !dressedUp || (film.free.isNotEmpty() && film.frame < film.frames)
    }

    private val filming get() = film?.takeIf { dressedUp }

    private fun direct(film: Film, figure: ChromeFigure) {
        if (film.frame == -24) {
            film.home = home(figure)
            spinGoal = Float.NaN
            spinSpeed = 0f
            figure.greet()
        }
        dragging = true
        val at = max(0, film.frame) / film.frames.toFloat()
        figure.spin = film.home + film.spin(at)
        film.lean(at, film.eye)
        leanX = film.eye[0]
        leanY = film.eye[1]
        if (film.frame == film.frames * 7 / 10) figure.greet()
    }

    private fun roll(film: Film, figure: ChromeFigure) {
        val frame = film.frame++
        if (frame < 0) return
        val studio = set ?: Portrait(film.wide, film.high).also { set = it }
        card(studio.camera, figure.height, film.points, film.wide / film.high.toFloat())
        clearly { renderer.render(studio.view) }
        val pixels = film.free.removeFirst()
        pixels.clear()
        renderer.readPixels(studio.target, 0, 0, film.wide, film.high, Texture.PixelBufferDescriptor(pixels, Texture.Format.RGBA, Texture.Type.UBYTE, 1, 0, 0, 0, hands) {
            pixels.rewind()
            if (this.film !== film) return@PixelBufferDescriptor
            film.each(frame, pixels) { hands.post { film.free += pixels } }
            if (frame == film.frames - 1) stop()
        })
    }

    /** What is behind it. */
    fun stand(backdrop: Backdrop) = scenery.show(backdrop, ready)

    // MARK: The screen

    override fun turned(on: Boolean) {
        hold()
        if (on) return
        touch.hush()
        let()
    }

    private fun hold() = grip.run(awake && !calm)

    override fun after() {
        filming?.let { film -> figure?.let { roll(film, it) } }
        posing?.let {
            posing = null
            shoot(it)
        }
    }

    /** The curtain opens. */
    override fun shown() { figure?.greet() }

    override fun clear() {
        stop()
        touch.release()
        painter.shutdown()
        figure?.drop()
        wardrobe.destroy()
        asset?.let {
            scene.removeEntities(it.entities)
            loader.destroyAsset(it)
        }
        coat?.destroy()
        scenery.destroy()
        loader.destroy()
        studio.destroy()
    }

    // MARK: Time

    private var spinSpeed = 0f

    /** Where the turntable goes by itself. */
    private var spinGoal = Float.NaN
    private var dragging = false

    /** How much it was turned lately, radians, and how much wider the camera looks when it goes to the side. */
    private var turned = 0f
    private var wide = 0f

    /** 0: from head to toe. 1: face to face. */
    private var near = 0f
    private var nearGoal = 0f
        set(goal) {
            field = goal
            if (close != goal > 0.45f) close = goal > 0.45f
        }
    private var tilt = 0f
    private var tiltGoal = 0f

    override fun live(dt: Float) {
        val figure = figure ?: return
        val film = filming
        val dt = if (film == null) dt else 1f / film.rate
        if (film != null) direct(film, figure)
        if (!dragging) {
            figure.spin += spinSpeed * dt
            spinSpeed *= exp(-3.2f * dt)
            // On the card it comes back to face whoever looks.
            if (card && spinGoal.isNaN() && abs(spinSpeed) < 0.5f && abs(home(figure) - figure.spin) > 0.01f) {
                spinGoal = home(figure)
                spinSpeed = 0f
            }
            if (!spinGoal.isNaN()) {
                figure.spin += (spinGoal - figure.spin) * (1 - exp(-4 * dt))
                if (abs(spinGoal - figure.spin) < 0.002f) spinGoal = Float.NaN
            }
            turned += abs(spinSpeed) * dt
        }
        near += (nearGoal - near) * (1 - exp(-7 * dt))
        tilt += (tiltGoal - tilt) * (1 - exp(-6 * dt))
        // On its card it stands still.
        figure.side = if (card) 0f else grip.side
        figure.steady = fitting || nearGoal > 0.3f
        raised += ((if (fitting) 1f else 0f) - raised) * (1 - exp(-7 * dt))
        above += (aboveGoal - above) * (1 - exp(-7 * dt))
        below += (belowGoal - below) * (1 - exp(-7 * dt))
        // The gear on its way out still needs its room.
        val old = figure.kit?.gear
        val gear = wantedGear ?: old
        var wantTall = gear?.tall ?: STANDING[0]
        var wantWide = gear?.width ?: STANDING[1]
        var wantMiddle = gear?.middle ?: STANDING[2]
        if (old != null && old != gear) {
            wantTall = max(wantTall, old.tall)
            wantWide = max(wantWide, old.width)
            wantMiddle = max(wantMiddle, old.middle)
        }
        room += ((if (gear != null || (fitting && whole)) 1f else 0f) - room) * (1 - exp(-4.5f * dt))
        val soon = if (room < 0.02f) 1f else 1 - exp(-4.5f * dt)
        shotTall += (wantTall - shotTall) * soon
        shotWide += (wantWide - shotWide) * soon
        shotMiddle += (wantMiddle - shotMiddle) * soon
        val force = grip.jolt()
        if (force > 0 && !card) figure.shaken(force)
        turned *= exp(-dt / 2.6f)
        if (turned > 10 && abs(spinSpeed) < 2 && !dragging) {
            turned = 0f
            figure.whirled()
        }
        wide += (min(1f, abs(figure.balance.slide) / 0.16f) - wide) * (1 - exp(-3.5f * dt))
        figure.step(dt)
        scenery.step(dt)
        figure.kit.let {
            scenery.shade(figure.balance.slide, figure.balance.sit, it?.gear == Gear.BICYCLE, figure.spin, if (it?.gear == Gear.WINGSUIT) it.hold else 0f)
        }
        pane.let { if (it != null) card(camera, figure.height, it.height / dp, it.width / max(1f, it.height.toFloat())) else frame(figure) }
    }

    /** The height the camera looks at and how much of the world it sees, floor to ceiling (metres). */
    private var middle = 0.9f
    private var tall = 2f

    private fun frame(figure: ChromeFigure) {
        val height = figure.height
        // Tall enough for the body, wide enough for the arms and the ears.
        var whole = max(height * 1.75f, 1.08f / aspect)
        var centre = height * 0.513f
        if (room > 0.001f) {
            // Between the clock and the shelves, on any phone.
            val clear = max(0.3f, 1 - above - below)
            val need = max(shotTall / clear, shotWide / aspect)
            whole += (need - whole) * room
            centre += (shotMiddle - ((below - above) / 2 - 0.035f * raised) * need - centre) * room
        }
        // Room for it to stumble; the floor stays where it was.
        val more = whole * 0.16f * wide
        whole += more
        centre += more * 0.27f - 0.13f * figure.balance.sit
        figure.reach = whole * aspect / 2 * 0.42f
        tall = whole + (max(0.62f, 0.56f / aspect) - whole) * near
        middle = centre + (height * 0.80f + (figure.kit?.lift ?: 0f) - centre) * near - raised * tall * 0.035f
        val away = tall / 2 / tan(FOV * PI.toFloat() / 360)
        camera.setProjection(FOV.toDouble(), aspect.toDouble(), 0.05, 40.0, Camera.Fov.VERTICAL)
        camera.lookAt(0.0, (middle + sin(tilt) * away).toDouble(), (cos(tilt) * away).toDouble(), 0.0, middle.toDouble(), 0.0, 0.0, 1.0, 0.0)
        scenery.place(middle, away, tilt, FOV, aspect)
    }

    // MARK: Fingers

    private val dp = resources.displayMetrics.density
    private val rub = Rub()
    private var rubbing = false
    private var pinched = false
    private var speed: VelocityTracker? = null
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            nearGoal = (nearGoal + ln(detector.scaleFactor) / ln(2f) * 0.9f).coerceIn(0f, 1f)
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    /** Fingers on the glass, in metres on the stage. */
    private fun stageX(x: Float) = (x - width / 2f) * tall / max(1, height)
    private fun stageY(y: Float) = middle - (y - height / 2f) * tall / max(1, height)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val figure = figure ?: return true
        pinch.onTouchEvent(event)
        // Points, as on iOS: the numbers are the same.
        val x = event.x / dp
        val y = event.y / dp
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = true
                rubbing = false
                pinched = false
                spinSpeed = 0f
                spinGoal = Float.NaN
                startX = x
                startY = y
                lastX = x
                rub.start(x, y)
                speed = VelocityTracker.obtain().apply { addMovement(event) }
                look(figure, event)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Two fingers bring it nearer: they neither turn it nor tickle it.
                pinched = true
                figure.release()
            }
            MotionEvent.ACTION_MOVE -> if (!pinched) {
                val tracker = speed ?: return true
                tracker.addMovement(event)
                val zone = if (rub.move(x, y, event.eventTime / 1000.0)) figure.zone(stageX(event.x), stageY(event.y)) else null
                if (zone != null) {
                    rubbing = true
                    figure.rub(zone, stageX(event.x))
                }
                // Tickled, it is not turned.
                if (!rubbing) {
                    figure.spin += (x - lastX) * TURN
                    turned += abs(x - lastX) * TURN
                }
                tracker.computeCurrentVelocity(1000)
                tiltGoal = (tiltGoal + tracker.yVelocity / dp * 0.00001f).coerceIn(-0.04f, 0.3f)
                look(figure, event)
                lastX = x
            }
            MotionEvent.ACTION_UP -> {
                if (!pinched) {
                    if (!rubbing && hypot(x - startX, y - startY) < 8) {
                        val zone = figure.zone(stageX(event.x), stageY(event.y))
                        if (zone != null) figure.tap(zone) else {
                            figure.poke()
                            touch.poke()
                        }
                    } else if (rubbing) {
                        // It turns back to whoever tickles it.
                        if (figure.kit == null) spinGoal = round(figure.spin / FULL) * FULL
                    } else speed?.let {
                        it.computeCurrentVelocity(1000)
                        spinSpeed = (it.xVelocity / dp * TURN).coerceIn(-9f, 9f)
                    }
                }
                let()
            }
            MotionEvent.ACTION_CANCEL -> let()
        }
        return true
    }

    private fun look(figure: ChromeFigure, event: MotionEvent) =
        figure.point((event.x / max(1, width) - 0.5f) * 1.1f, (event.y / max(1, height) - (0.27f + 0.1f * near)) * 0.8f)

    private fun let() {
        dragging = false
        figure?.release()
        speed?.recycle()
        speed = null
    }

    private fun know() {
        if (played) return
        played = true
        notes.edit().putBoolean("played", true).apply()
    }

    /** For whoever cannot touch the glass. */
    fun hello() {
        figure?.poke()
        touch.poke()
    }

    /** A second and a half of tickles, for whoever cannot rub it. */
    fun tickle() = rub(Zone.BELLY, 1.5f, 0f)

    private fun rub(zone: Zone, seconds: Float, x: Float) {
        for (i in 0 until (seconds * 20).toInt()) postDelayed({ figure?.let { it.rub(zone, it.balance.slide + x) } }, i * 50L)
    }

    /** Development: opens the fitting room with that on. */
    var develop by mutableStateOf<String?>(null)

    /** Development: holds the bicycle's cranks there. */
    var crank = -1f

    /** Development: `adb shell am start … --es act tickle --ef near 1 --ef spin 0.6 --es wear wink`. */
    fun act(name: String?, near: Float, spin: Float, wear: String?) {
        val figure = figure ?: run { if (!failed) postDelayed({ act(name, near, spin, wear) }, 100); return }
        this.near = near
        nearGoal = near
        figure.spin = spin
        spinSpeed = 0f
        spinGoal = Float.NaN
        wear?.let { look -> Expression.entries.find { it.name.equals(look, true) } }?.let(figure::wear)
        fun lean(vararg steps: Pair<Float, Long>) {
            var at = 0L
            for ((side, ms) in steps) {
                postDelayed({ grip.held = side }, at)
                at += ms
            }
            postDelayed({ grip.held = null }, at)
        }
        when (name) {
            "tilt" -> lean(0.42f to 1800, -0.42f to 2000)
            "fall" -> lean(0.95f to 2400, 0f to 3000)
            "tickle" -> rub(Zone.BELLY, 2.4f, 0.1f)
            "helpless" -> rub(Zone.BELLY, 4.6f, 0.1f)
            "pet" -> rub(Zone.HEAD, 2.6f, 0.15f)
            "nose" -> figure.tap(Zone.HEAD)
            "belly" -> figure.tap(Zone.BELLY)
            "hand" -> figure.tap(Zone.HAND_L)
            "leg" -> figure.tap(Zone.LEG_R)
            "shake" -> for (i in 0 until 26) postDelayed({ figure.shaken(2f) }, i * 50L)
            "spin" -> figure.whirled()
            "cross" -> for (i in 0 until 7) postDelayed({ figure.tap(Zone.HEAD) }, i * 200L)
        }
    }

    private companion object {
        const val FOV = 24f
        const val FULL = 2 * PI.toFloat()

        /** On the card a metre is always as long, in points. */
        const val METRE = 396f

        /** The side of a portrait. */
        const val FACE = 192

        /** On its feet: how tall with a hat, how wide, its middle. */
        val STANDING = floatArrayOf(1.94f, 1.08f, 0.95f)

        /** Radians the turntable goes for each point the finger does. */
        const val TURN = 0.011f
    }
}
