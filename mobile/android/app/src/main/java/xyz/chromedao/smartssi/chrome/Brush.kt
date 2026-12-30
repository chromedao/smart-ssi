package xyz.chromedao.smartssi.chrome

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.view.Surface

/** The phone's graphics chip without Filament, for what its ready-made paints cannot do. In use on one thread at a time.
 *  `recordable`: draws on the page of a film. */
class Brush(recordable: Boolean = false) {
    class Broken(what: String) : Exception(what)

    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    val context: EGLContext
    private var surface: EGLSurface

    init {
        val said = IntArray(2)
        if (!EGL14.eglInitialize(display, said, 0, said, 1)) throw Broken("no display")
        val found = arrayOfNulls<EGLConfig>(1)
        val wants = intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT or if (recordable) EGL14.EGL_WINDOW_BIT else 0, if (recordable) RECORDABLE else EGL14.EGL_NONE, 1, EGL14.EGL_NONE)
        if (!EGL14.eglChooseConfig(display, wants, 0, found, 0, 1, said, 0) || said[0] == 0) throw Broken("no config")
        config = found[0]!!
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        if (context == EGL14.EGL_NO_CONTEXT) throw Broken("no context")
        // Something to stand on: what it paints goes elsewhere.
        surface = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        if (surface == EGL14.EGL_NO_SURFACE) throw Broken("no surface")
    }

    /** This thread draws with it from now on. */
    fun take() {
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) throw Broken("not current")
    }

    /** Draws on that page. Not in use yet. */
    fun onto(page: Surface) {
        EGL14.eglDestroySurface(display, surface)
        surface = EGL14.eglCreateWindowSurface(display, config, page, intArrayOf(EGL14.EGL_NONE), 0)
        if (surface == EGL14.EGL_NO_SURFACE) throw Broken("no page")
    }

    /** The page is done, and belongs at that time (nanoseconds). */
    fun turn(at: Long) {
        EGLExt.eglPresentationTimeANDROID(display, surface, at)
        if (!EGL14.eglSwapBuffers(display, surface)) throw Broken("page lost")
    }

    fun put() = EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)

    fun destroy() {
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
    }

    companion object {
        private const val RECORDABLE = 0x3142

        fun program(vertex: String, fragment: String): Int {
            val program = GLES30.glCreateProgram()
            val said = IntArray(1)
            for ((kind, words) in listOf(GLES30.GL_VERTEX_SHADER to vertex, GLES30.GL_FRAGMENT_SHADER to fragment)) {
                val shader = GLES30.glCreateShader(kind)
                GLES30.glShaderSource(shader, words)
                GLES30.glCompileShader(shader)
                GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, said, 0)
                if (said[0] == 0) throw Broken(GLES30.glGetShaderInfoLog(shader))
                GLES30.glAttachShader(program, shader)
                GLES30.glDeleteShader(shader)
            }
            GLES30.glLinkProgram(program)
            GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, said, 0)
            if (said[0] == 0) throw Broken(GLES30.glGetProgramInfoLog(program))
            return program
        }
    }
}
