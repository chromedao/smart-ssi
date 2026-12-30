package xyz.chromedao.smartssi.skills

import android.opengl.GLES30 as GL
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.util.concurrent.atomic.AtomicBoolean
import xyz.chromedao.smartssi.chrome.Brush
import xyz.chromedao.smartssi.chrome.Easel
import xyz.chromedao.smartssi.chrome.Shape

/**
 * Paints the medals that are earned, as iOS's MedalPaint does: the oil film on a rim and the scene behind a symbol, each
 * in a picture of its own that moves. The camera is so far that a medal is seen from one direction only: its picture
 * follows its turn, and nothing else is needed. On a thread of its own, beside Filament, which only shows the pictures.
 */
internal class MedalPaint(private val engine: Engine, private val brush: Brush, shape: Shape, private val hands: Handler, broken: () -> Unit) {
    /** The two pictures of a medal, at one size. */
    class Pictures(val side: Int) {
        internal val names = IntArray(2)
        lateinit var rim: Texture internal set
        lateinit var scene: Texture internal set
    }

    /** One medal to paint. */
    class Job {
        lateinit var pictures: Pictures
        lateinit var skill: Skill
        val turn = FloatArray(4)
        var level = 0f
    }

    /** What to paint next: filled by the stage while the painter is not at work. */
    val jobs = Array(Skill.all.size) { Job() }
    private var count = 0
    private var time = 0f
    private val busy = AtomicBoolean(true)
    val free get() = !busy.get()

    private val thread = HandlerThread("medals", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val painter = Handler(thread.looper)
    private val made = mutableListOf<Pictures>()

    private var skin = 0
    private var pane = 0
    private var rim = 0
    private var corners = 0
    private var wide = 0
    private val frame = IntArray(1)
    private val places = HashMap<Int, IntArray>()

    init {
        painter.post {
            try {
                brush.take()
                prepare(shape)
                busy.set(false)
            } catch (e: Brush.Broken) {
                Log.e("skills", "cannot paint", e)
                hands.post(broken)
            }
        }
    }

    private fun prepare(shape: Shape) {
        skin = Brush.program(RIM_AT, HEAD + RIM)
        pane = Brush.program(SCENE_AT, HEAD + SCENES)
        for (program in intArrayOf(skin, pane)) places[program] = IntArray(NAMES.size) { GL.glGetUniformLocation(program, NAMES[it]) }
        val part = shape.parts.first { it.node == "Rim" }
        val names = IntArray(2)
        GL.glGenVertexArrays(1, frame, 0)
        rim = frame[0]
        GL.glBindVertexArray(rim)
        GL.glGenBuffers(2, names, 0)
        val points = shape.slice(part.at, part.points * Easel.STRIDE)
        val order = shape.slice(part.order, part.corners * if (part.wide) 4 else 2)
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, names[0])
        GL.glBufferData(GL.GL_ARRAY_BUFFER, points.remaining(), points, GL.GL_STATIC_DRAW)
        GL.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, names[1])
        GL.glBufferData(GL.GL_ELEMENT_ARRAY_BUFFER, order.remaining(), order, GL.GL_STATIC_DRAW)
        GL.glVertexAttribPointer(0, 3, GL.GL_FLOAT, false, Easel.STRIDE, 0)
        GL.glVertexAttribPointer(1, 4, GL.GL_SHORT, true, Easel.STRIDE, 12)
        GL.glVertexAttribPointer(2, 2, GL.GL_FLOAT, false, Easel.STRIDE, 20)
        for (i in 0..2) GL.glEnableVertexAttribArray(i)
        GL.glBindVertexArray(0)
        corners = part.corners
        wide = if (part.wide) GL.GL_UNSIGNED_INT else GL.GL_UNSIGNED_SHORT
        GL.glGenFramebuffers(1, frame, 0)
    }

    /** Two new pictures, once they are ready for Filament. */
    fun pictures(side: Int, done: (Pictures) -> Unit) {
        painter.post {
            val one = Pictures(side)
            GL.glGenTextures(2, one.names, 0)
            for (i in 0..1) {
                GL.glBindTexture(GL.GL_TEXTURE_2D, one.names[i])
                GL.glTexStorage2D(GL.GL_TEXTURE_2D, levels(one, i), GL.GL_SRGB8_ALPHA8, wide(one, i), high(one, i))
            }
            GL.glBindTexture(GL.GL_TEXTURE_2D, 0)
            GL.glFinish()
            hands.post {
                one.rim = show(one, 0)
                one.scene = show(one, 1)
                made += one
                done(one)
            }
        }
    }

    // The rim is long and thin, the scene square.
    private fun wide(one: Pictures, i: Int) = if (i == 0) one.side * 2 else one.side
    private fun high(one: Pictures, i: Int) = if (i == 0) one.side / 2 else one.side
    private fun levels(one: Pictures, i: Int) = 32 - Integer.numberOfLeadingZeros(wide(one, i))
    private fun show(one: Pictures, i: Int) = Texture.Builder().width(wide(one, i)).height(high(one, i)).levels(levels(one, i)).sampler(Texture.Sampler.SAMPLER_2D)
        .format(Texture.InternalFormat.SRGB8_A8).usage(Texture.Usage.SAMPLEABLE).importTexture(one.names[i].toLong()).build(engine)

    /** Paints the first `count` jobs. */
    fun paint(count: Int, time: Float) {
        if (count == 0) return
        this.count = count
        this.time = time
        busy.set(true)
        painter.post(work)
    }

    private val work = Runnable {
        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, frame[0])
        for (i in 0 until count) for (flat in 0..1) paint(jobs[i], flat)
        // Whole before Filament looks at them.
        GL.glFinish()
        busy.set(false)
    }

    private fun paint(job: Job, flat: Int) {
        val picture = job.pictures.names[flat]
        GL.glFramebufferTexture2D(GL.GL_FRAMEBUFFER, GL.GL_COLOR_ATTACHMENT0, GL.GL_TEXTURE_2D, picture, 0)
        GL.glViewport(0, 0, wide(job.pictures, flat), high(job.pictures, flat))
        GL.glClearColor(0f, 0f, 0f, 1f)
        GL.glClear(GL.GL_COLOR_BUFFER_BIT)
        val program = if (flat == 0) skin else pane
        val at = places.getValue(program)
        GL.glUseProgram(program)
        GL.glUniform4f(at[0], job.turn[0], job.turn[1], job.turn[2], job.turn[3])
        colour(at[1], job.skill.a)
        colour(at[2], job.skill.b)
        GL.glUniform1f(at[3], time)
        GL.glUniform1f(at[4], job.level)
        GL.glUniform1f(at[5], job.skill.scene.toFloat())
        if (flat == 0) {
            GL.glBindVertexArray(rim)
            GL.glDrawElements(GL.GL_TRIANGLES, corners, wide, 0)
            GL.glBindVertexArray(0)
        } else GL.glDrawArrays(GL.GL_TRIANGLES, 0, 3)
        GL.glBindTexture(GL.GL_TEXTURE_2D, picture)
        GL.glGenerateMipmap(GL.GL_TEXTURE_2D)
        GL.glBindTexture(GL.GL_TEXTURE_2D, 0)
    }

    private fun colour(at: Int, hex: Int) = GL.glUniform3f(at, (hex shr 16 and 255) / 255f, (hex shr 8 and 255) / 255f, (hex and 255) / 255f)

    /** Nothing on stage wears its pictures any more. */
    fun destroy() {
        for (one in made) {
            engine.destroyTexture(one.rim)
            engine.destroyTexture(one.scene)
        }
        engine.flushAndWait()
        painter.post {
            for (one in made) GL.glDeleteTextures(2, one.names, 0)
            brush.put()
        }
        thread.quitSafely()
        thread.join()
    }

    private companion object {
        val NAMES = arrayOf("turn", "a", "b", "time", "level", "scene")

        /** iOS's MedalPaint.msl.txt, for the skills of the game. Written in screen colours. */
        const val HEAD = """#version 300 es
precision highp float;
uniform vec4 turn;   // the medal's own turn: its front looks at +z
uniform vec3 a, b;   // the skill's two colours
uniform float time, level, scene;
out vec4 painted;
#define saturate(x) clamp(x, 0.0, 1.0)
float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
vec3 oil(float f) { return 0.5 + 0.5 * cos(6.28318 * (f + vec3(0.02, 0.36, 0.66))); }
vec3 deeper(vec3 c) { return c * c * (3.0 - 2.0 * c); }
vec3 turned(vec4 q, vec3 v) { return v + 2.0 * cross(q.xyz, cross(q.xyz, v) + q.w * v); }
/// The picture keeps screen colours: it is told linear ones.
vec4 shown(vec3 c) {
    c = saturate(c);
    return vec4(mix(pow((c + 0.055) / 1.055, vec3(2.4)), c / 12.92, vec3(lessThanEqual(c, vec3(0.04045)))), 1);
}
"""

        /** The rim, painted flat along its uvs. */
        const val RIM_AT = """#version 300 es
layout(location = 0) in vec3 at;
layout(location = 1) in vec4 q;
layout(location = 2) in vec2 uv;
out vec3 place, normal;
void main() {
    place = at;
    normal = vec3(0, 0, 1) + vec3(2, -2, -2) * q.x * q.zwx + vec3(2, 2, -2) * q.y * q.wzy;
    gl_Position = vec4(uv * 2.0 - 1.0, 0, 1);
}
"""
        const val RIM = """
in vec3 place, normal;
/// The studio round the medal, from straight below to straight above.
float studio(float y) {
    float e = asin(clamp(y, -1.0, 1.0)) / 3.14159 + 0.5;
    float c = mix(0.78, 0.6, smoothstep(0.0, 0.13, e));
    c = mix(c, 0.26, smoothstep(0.13, 0.27, e));
    c = mix(c, 0.05, smoothstep(0.27, 0.40, e));
    c = mix(c, 1.0, smoothstep(0.425, 0.445, e));
    c = mix(c, 0.58, smoothstep(0.47, 0.56, e));
    c = mix(c, 0.1, smoothstep(0.56, 0.64, e));
    c = mix(c, 0.45, smoothstep(0.64, 0.76, e));
    c = mix(c, 0.97, smoothstep(0.76, 0.84, e));
    return mix(c, 0.25, smoothstep(0.86, 1.0, e));
}
void main() {
    vec3 n = normalize(turned(turn, normalize(normal)));
    float facing = saturate(n.z);
    vec3 r = reflect(vec3(0, 0, -1), n);
    float s = studio(r.y) * (0.72 + 0.28 * cos(atan(r.x, r.z) * 2.0 - 0.6));
    float around = atan(place.y, place.x), t = 0.12 + scene * 0.137 + time * 0.035;
    float film = (1.0 - facing) * 0.55 + n.y * 0.3 + n.x * 0.2 + around / 6.28318 + sin(around * 3.0 + time * 0.4) * 0.06 + t;
    vec3 hue = oil(film);
    hue = mix(hue, deeper(hue), 0.7);
    vec3 own = pow(mix(a, b, smoothstep(-0.75, 0.75, sin(around - 0.7 + n.y * 0.5))), vec3(0.8));
    vec3 tint = mix(own, hue, 0.34) * 1.35 + 0.05;
    float shine = smoothstep(0.8, 1.0, s);
    vec3 color = tint * (0.2 + s * 0.85) + shine * shine * 0.45;
    color += hue.brg * pow(1.0 - facing, 3.0) * 0.45;
    vec3 dark = vec3(0.20, 0.20, 0.21) * (0.35 + 0.65 * s);
    painted = shown(mix(dark, color, saturate(level)));
}
"""

        // Filament reads a picture from its top: down is up here.
        const val SCENE_AT = """#version 300 es
out vec2 p;
void main() {
    vec2 at = vec2(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0);
    p = vec2(at.x, -at.y);
    gl_Position = vec4(at, 0, 1);
}
"""
        const val SCENES = """
in vec2 p;
/// Over the clouds, late in the day.
vec3 sky(vec2 p, vec2 q, float t) {
    vec2 a = p - q * 0.5;
    vec3 c = mix(vec3(1, 0.62, 0.42), vec3(0.98, 0.45, 0.62), smoothstep(-0.7, -0.2, a.y));
    c = mix(c, vec3(0.25, 0.42, 0.98), smoothstep(-0.25, 0.45, a.y));
    c = mix(c, vec3(0.10, 0.10, 0.55), smoothstep(0.4, 1.1, a.y));
    vec2 sun = a - vec2(0.35, -0.25);
    c += vec3(1, 0.8, 0.5) * exp(-dot(sun, sun) * 7.0) * 0.8;
    for (int i = 0; i < 3; i++) {
        float far = float(i), m = 0.0, lit = 0.0;
        vec2 b = p - q * (0.42 - 0.17 * far);
        b.y += 0.24 + 0.27 * far;
        for (int k = 0; k < 11; k++) {
            float f = float(k), x = fract((f * 0.23 + 0.06 * sin(f * 3.1 + far)) / 2.53 + t * 0.012 * (1.0 + far)) * 2.53 - 1.265;
            vec2 e = (b - vec2(x, 0.10 * sin(f * 2.3 + far * 1.9) - 0.09)) / (0.17 + 0.07 * hash(vec2(f, far + 2.0)));
            float deep = 1.0 - dot(e, e), here = smoothstep(0.0, 0.12, deep);
            float light = saturate(0.5 + 0.55 * dot(vec3(e, sqrt(max(deep, 0.0))), normalize(vec3(0.35, 0.75, 0.45))));
            lit = mix(lit, light, here);
            m = max(m, here);
        }
        float under = 1.0 - smoothstep(-0.12, -0.06, b.y);
        lit = mix(lit, 0.38, under * (1.0 - m));
        m = max(m, under);
        c = mix(c, mix(mix(vec3(0.50, 0.40, 0.92), vec3(0.86, 0.48, 0.86), far * 0.4), vec3(1, 0.90, 0.92), lit), m);
    }
    return c;
}
float below(float edge, float y) { return 1.0 - smoothstep(edge - 0.012, edge + 0.012, y); }
/// The sun comes up over the road.
vec3 sunrise(vec2 p, vec2 q, float t) {
    vec2 a = p - q * 0.45 - vec2(0, -0.05);
    vec3 c = mix(vec3(1, 0.70, 0.08), vec3(1, 0.42, 0.12), smoothstep(-0.12, 0.12, sin(atan(a.y, a.x) * 14.0 + t * 0.7)));
    c = mix(vec3(1, 0.96, 0.62), c, smoothstep(0.12, 0.62, length(a)));
    vec2 b = p - q * 0.25;
    c = mix(c, vec3(0.10, 0.72, 0.48), below(-0.22 + 0.09 * sin(b.x * 3.0 + 0.6 + t * 0.10), b.y));
    b = p - q * 0.12;
    c = mix(c, vec3(0.66, 0.90, 0.10), below(-0.42 + 0.10 * sin(b.x * 2.6 + 2.4 + t * 0.22), b.y));
    b = p - q * 0.03;
    return mix(c, vec3(0.05, 0.38, 0.40), below(-0.68 + 0.05 * cos(b.x * 2.0 + t * 0.45), b.y));
}
/// Down a well of light.
vec3 well(vec2 p, vec2 q, float t) {
    vec2 a = p - q * (0.55 * (1.0 - length(p) * 0.8));
    float d = length(a), z = 0.42 / (d + 0.06), ring = fract(z * 1.7 + t * 0.6), angle = atan(a.y, a.x);
    vec3 c = mix(vec3(0.20, 0.95, 1), vec3(0.24, 0.10, 0.85), smoothstep(0.05, 0.62, d));
    c = mix(c, vec3(0.10, 0.02, 0.32), smoothstep(0.55, 1.05, d));
    c *= 0.55 + 0.75 * smoothstep(0.0, 0.16, ring) * (1.0 - smoothstep(0.35, 1.0, ring));
    c += vec3(0.3, 0.9, 1) * pow(max(0.0, sin(angle * 23.0 + floor(z * 1.7 + t * 0.6) * 2.0)), 18.0) * 0.55 * smoothstep(0.1, 0.5, d);
    return c + vec3(0.75, 1, 1) * exp(-d * d * 26.0);
}
/// Two lights on a stage, looking for the dancer.
vec3 stage(vec2 p, vec2 q, float t) {
    vec2 a = p - q * 0.45;
    vec3 c = mix(vec3(0.95, 0.20, 0.45), vec3(0.24, 0.09, 0.50), smoothstep(-0.45, 0.75, a.y));
    for (int i = 0; i < 2; i++) {
        float side = float(i * 2 - 1), reach = 0.78 - a.y;
        float swing = side * 0.36 + 0.13 * sin(t * 0.9 + float(i) * 2.1);
        float off = (a.x - side * 0.04 - swing * reach) / (0.035 + 0.13 * max(reach, 0.0));
        c += vec3(1, 0.62, 0.16) * exp(-off * off) * smoothstep(0.0, 0.25, reach) * 0.62;
    }
    vec2 b = p - q * 0.2;
    vec3 ground = mix(vec3(0.36, 0.13, 0.86), vec3(0.16, 0.05, 0.45), smoothstep(0.1, 0.8, length(vec2(b.x, (b.y + 0.5) * 1.6))));
    float beat = 0.5 + 0.5 * sin(t * 1.8);
    ground += vec3(1, 0.5, 0.35) * 0.22 * beat * beat * exp(-b.x * b.x * 6.0);
    return mix(c, ground, below(-0.42 - b.x * b.x * 0.10, b.y));
}
/// What eats the light: all of it goes round, and in.
vec3 eater(vec2 p, vec2 q, float t) {
    vec2 a = p - q * 0.4 - vec2(0, 0.06);
    float d = length(a), angle = atan(a.y, a.x);
    d += 0.012 * sin(angle * 3.0 + t * 0.8);
    vec3 c = mix(vec3(1, 0.86, 0.36), vec3(1, 0.46, 0.10), smoothstep(0.34, 0.42, d));
    c = mix(c, vec3(0.96, 0.24, 0.48), smoothstep(0.42, 0.56, d));
    c = mix(c, vec3(0.42, 0.12, 0.62), smoothstep(0.54, 0.70, d));
    c = mix(c, vec3(0.09, 0.03, 0.18), smoothstep(0.68, 0.86, d));
    float deep = d * 34.0 + t * 1.1, lane = floor(deep);
    float run = fract(angle / 6.28318 * 2.0 + t * (0.05 + 0.07 * hash(vec2(lane, 5))) + hash(vec2(lane, 2)));
    c += vec3(1, 0.72, 0.62) * pow(run, 5.0) * (1.0 - smoothstep(0.95, 1.0, run)) * (1.0 - smoothstep(0.2, 0.5, abs(fract(deep) - 0.5))) * 0.38;
    return mix(vec3(0.012, 0.004, 0.02), c, smoothstep(0.27, 0.40, d));
}
void main() {
    // What is far behind the symbol moves with the turn.
    vec3 eye = turned(vec4(-turn.xyz, turn.w), vec3(0, 0, 1));
    vec2 q = eye.xy / max(eye.z, 0.3);
    int which = int(scene + 0.5);
    vec3 c = which == 0 ? sky(p, q, time) : which == 1 ? sunrise(p, q, time) : which == 2 ? well(p, q, time) : which == 10 ? stage(p, q, time) : eater(p, q, time);
    c *= mix(1.0, 0.42, smoothstep(0.72, 1.0, length(p)));
    painted = shown(c * saturate(level));
}
"""
    }
}
