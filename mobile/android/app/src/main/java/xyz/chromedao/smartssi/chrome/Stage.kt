package xyz.chromedao.smartssi.chrome

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceView
import android.view.TextureView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Material
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.ToneMapper
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.DisplayHelper
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.UbershaderProvider
import com.google.android.filament.utils.Utils
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/** What every stage of the app draws with, once for them all. It goes after them. */
class Machine {
    /** Draws beside Filament, in pictures that Filament shows (skills/MedalPaint). Null on a phone that cannot. */
    internal val brush: Brush? = try { Brush() } catch (e: Brush.Broken) {
        Log.w("chrome", "no brush beside Filament", e)
        null
    }
    val engine: Engine = Engine.Builder().backend(Engine.Backend.OPENGL).apply { brush?.let { sharedContext(it.context) } }.build()
    internal val materials = UbershaderProvider(engine)

    /** Colours stay what they are: the default film look turns the brand's green to yellow. */
    internal val colours: ColorGrading = ColorGrading.Builder().toneMapper(ToneMapper.Linear())
        // Fine enough for the light backgrounds, which must be the ones of the pictures.
        .dimensions(64).format(ColorGrading.LutFormat.FLOAT).build(engine)

    fun destroy() {
        materials.destroyMaterials()
        materials.destroy()
        engine.destroyColorGrading(colours)
        engine.destroy()
        brush?.destroy()
    }

    private companion object {
        // Before anything of Filament is touched.
        init { Utils.init() }
    }
}

/** A 3D picture that fills its page, and draws only while it is in front. */
@SuppressLint("ViewConstructor")
abstract class Stage(context: Context, internal val machine: Machine) : SurfaceView(context), Choreographer.FrameCallback {
    var ready by mutableStateOf(false)
        protected set
    var failed by mutableStateOf(false)
        protected set
    var fps by mutableIntStateOf(0)
        private set
    var lowest by mutableIntStateOf(0)
        private set
    var measuring = false
        set(on) {
            field = on
            fps = 0; lowest = 0; frames = 0; counted = 0f
        }
    private var frames = 0
    private var counted = 0f

    protected val engine = machine.engine
    protected val renderer: Renderer = engine.createRenderer()
    protected val black = Renderer.ClearOptions().apply { clear = true; clearColor = doubleArrayOf(0.0, 0.0, 0.0, 1.0) }
    protected val nothing = Renderer.ClearOptions().apply { clear = true; clearColor = doubleArrayOf(0.0, 0.0, 0.0, 0.0) }
    protected val scene: Scene = engine.createScene()
    private val eye = EntityManager.get().create()
    protected val camera: Camera = engine.createCamera(eye).apply { setExposure(1f) }
    protected val picture: View = view()
    protected var aspect = 0.46f
        private set
    private val screen = DisplayHelper(context)
    private val surface = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private var swap: SwapChain? = null
    protected var awake = false
        private set
    protected var gone = false
        private set
    private var last = 0L
    protected val hands = Handler(Looper.getMainLooper())

    /** Frames since it is on stage; before, less than 0. */
    protected var drawn = -1

    init {
        renderer.clearOptions = black
        surface.renderCallback = Frame()
        surface.attachTo(this)
    }

    protected fun view(): View = engine.createView().also {
        it.colorGrading = machine.colours
        it.scene = scene
        it.camera = camera
        it.multiSampleAntiAliasingOptions = it.multiSampleAntiAliasingOptions.apply { enabled = true; sampleCount = 4 }
        it.antiAliasing = View.AntiAliasing.NONE
        it.dithering = View.Dithering.TEMPORAL
        it.setShadowingEnabled(false)
        it.setDynamicLightingOptions(0.5f, 30f)
    }

    /** The same scene in the middle of a page, on a clear background: it moves, turns and fades as the page's own things do. */
    @SuppressLint("ViewConstructor")
    inner class Pane(context: Context) : TextureView(context) {
        internal val sheet = view().also { it.blendMode = View.BlendMode.TRANSLUCENT }
        internal val helper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).also { it.isOpaque = false }
        internal var swap: SwapChain? = null

        init {
            helper.renderCallback = object : UiHelper.RendererCallback {
                override fun onNativeWindowChanged(surface: Surface) {
                    swap?.let(engine::destroySwapChain)
                    swap = engine.createSwapChain(surface, helper.swapChainFlags)
                }

                override fun onDetachedFromSurface() {
                    swap?.let(engine::destroySwapChain)
                    swap = null
                    engine.flushAndWait()
                }

                override fun onResized(width: Int, height: Int) { sheet.viewport = Viewport(0, 0, width, height) }
            }
            helper.attachTo(this)
        }

        internal fun destroy() {
            helper.detach()
            engine.destroyView(sheet)
        }
    }

    /** While there is one, the stage draws there and nowhere else. */
    protected var pane: Pane? = null

    /** Whether a picture may be drawn now. */
    protected open fun due() = true

    /** One frame's worth of life, seconds since the one before. */
    protected abstract fun live(dt: Float)

    /** The picture is drawn, and not shown yet. */
    protected open fun after() {}

    /** On the glass for good. */
    protected open fun shown() {}

    /** It comes to the front, or leaves it. */
    protected open fun turned(on: Boolean) {}

    /** Everything of its own goes, before what it stands on. */
    protected abstract fun clear()

    /** Every paint ready before the first picture: nothing comes on in jerks. `done` for each of them. */
    protected fun prepare(paints: List<Material>, more: Int = 0, done: () -> Unit) {
        for (paint in paints) paint.compile(Material.CompilerPriorityQueue.CRITICAL, Material.UserVariantFilterBit.DYNAMIC_LIGHTING or more, hands, done)
    }

    private inner class Frame : UiHelper.RendererCallback {
        override fun onNativeWindowChanged(surface: Surface) {
            swap?.let(engine::destroySwapChain)
            swap = engine.createSwapChain(surface, this@Stage.surface.swapChainFlags)
            screen.attach(renderer, display)
        }

        override fun onDetachedFromSurface() {
            screen.detach()
            swap?.let(engine::destroySwapChain)
            swap = null
            // The surface must be let go before this returns.
            engine.flushAndWait()
        }

        override fun onResized(width: Int, height: Int) {
            picture.viewport = Viewport(0, 0, width, height)
            aspect = width / max(1f, height.toFloat())
        }
    }

    /** On screen or not: out of sight it neither draws nor feels. */
    fun wake(on: Boolean) {
        if (on == awake || gone) return
        awake = on
        last = 0
        Choreographer.getInstance().removeFrameCallback(this)
        if (on) Choreographer.getInstance().postFrameCallback(this)
        turned(on)
    }

    override fun doFrame(now: Long) {
        if (!awake || gone) return
        Choreographer.getInstance().postFrameCallback(this)
        val pane = pane
        val swap = (if (pane != null) pane.swap else swap) ?: return
        // It lives only in the pictures that are drawn: what is moved without a picture piles up in the engine.
        if (!(pane?.helper ?: surface).isReadyToRender || !due() || !renderer.beginFrame(swap, now)) return
        val dt = if (last == 0L) 1 / 60f else (now - last) / 1e9f
        last = now
        live(dt)
        if (pane != null) clearly { renderer.render(pane.sheet) } else renderer.render(picture)
        after()
        renderer.endFrame()
        if (drawn in 0..3 && ++drawn == 4) {
            ready = true
            shown()
        }
        if (measuring && drawn >= 0) count(dt)
    }

    /** Whatever is drawn in there has nothing behind it. */
    protected inline fun clearly(draw: () -> Unit) {
        renderer.clearOptions = nothing
        draw()
        renderer.clearOptions = black
    }

    private fun count(dt: Float) {
        frames += 1
        counted += dt
        if (counted < 1) return
        fps = round(frames / counted).toInt()
        lowest = if (lowest == 0) fps else min(lowest, fps)
        frames = 0
        counted = 0f
    }

    fun destroy() {
        if (gone) return
        wake(false)
        gone = true
        pane?.destroy()
        pane = null
        surface.detach()
        clear()
        engine.destroyRenderer(renderer)
        engine.destroyView(picture)
        engine.destroyScene(scene)
        engine.destroyCameraComponent(eye)
        EntityManager.get().destroy(eye)
    }
}
