package xyz.chromedao.smartssi.film

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.GLES30 as GL
import android.opengl.GLUtils
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import xyz.chromedao.smartssi.chrome.Brush

/** Tilts each sheet in front of the wall and writes the film. Made, used and closed on one thread. */
internal class Lab(private val file: File, wall: Bitmap, glow: Bitmap) {
    private val writer: MediaCodec
    private val page: Surface
    private val brush: Brush
    private val box = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var track = -1
    private val info = MediaCodec.BufferInfo()
    private val program: Int
    private val names = IntArray(3)
    private val corners = ByteBuffer.allocateDirect(4 * 5 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    init {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDE, HIGH).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 14_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, RATE)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        }
        // The finest writing the phone knows.
        val fine = MediaFormat(format).apply {
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
            setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel41)
        }
        val better = MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(fine)
        writer = if (better != null) MediaCodec.createByCodecName(better) else MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        writer.configure(if (better != null) fine else format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        page = writer.createInputSurface()
        writer.start()
        brush = Brush(true).apply {
            onto(page)
            take()
        }
        program = Brush.program(AT, PAINT)
        GL.glGenTextures(3, names, 0)
        for ((i, picture) in listOf(glow, wall).withIndex()) load(i, picture)
        GL.glEnable(GL.GL_BLEND)
        // The pictures' colours have their transparency in them already.
        GL.glBlendFunc(GL.GL_ONE, GL.GL_ONE_MINUS_SRC_ALPHA)
        GL.glUseProgram(program)
        GL.glViewport(0, 0, WIDE, HIGH)
        for (i in 0..1) GL.glEnableVertexAttribArray(i)
    }

    private fun load(i: Int, picture: Bitmap) {
        GL.glBindTexture(GL.GL_TEXTURE_2D, names[i])
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GL.GL_TEXTURE_2D, 0, picture, 0)
    }

    /** Pixels of the film from its top left; `near`: 1 in its plane, more for what is closer. */
    private fun corner(x: Float, y: Float, near: Float, u: Float, v: Float) {
        val w = 1 / near
        corners.put((x / WIDE * 2 - 1) * w).put((1 - y / HIGH * 2) * w).put(w).put(u).put(v)
    }

    private fun draw(i: Int) {
        GL.glBindTexture(GL.GL_TEXTURE_2D, names[i])
        corners.position(0)
        GL.glVertexAttribPointer(0, 3, GL.GL_FLOAT, false, 20, corners)
        corners.position(3)
        GL.glVertexAttribPointer(1, 2, GL.GL_FLOAT, false, 20, corners)
        GL.glDrawArrays(GL.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun flat(left: Float, top: Float, right: Float, low: Float) {
        corners.position(0)
        corner(left, top, 1f, 0f, 0f)
        corner(right, top, 1f, 1f, 0f)
        corner(left, low, 1f, 0f, 1f)
        corner(right, low, 1f, 1f, 1f)
    }

    /** `sheet`: the card and the Chrome standing out of it, flat. `wide` and `tall`: the card's own size in there; its foot is the sheet's. */
    fun add(sheet: Bitmap, wide: Float, tall: Float, leanX: Float, leanY: Float, zoom: Float, frame: Int) {
        drain(false)
        // Wider than the film: it moves.
        flat(-MORE - leanX * 90, -MORE - leanY * 60, WIDE + MORE - leanX * 90, HIGH + MORE - leanY * 60)
        draw(0)
        flat(0f, 0f, WIDE.toFloat(), HIGH.toFloat())
        draw(1)
        load(2, sheet)
        // Around the middle of the card, y up; seen from 2.6 card widths away.
        val pixel = CARD / wide * zoom
        val eye = CARD * 2.6f
        val middle = FOOT - tall * CARD / wide / 2
        val a = leanX * 20 * PI.toFloat() / 180
        val b = leanY * 12 * PI.toFloat() / 180
        fun place(x: Float, y: Float, u: Float, v: Float) {
            val across = x * pixel * cos(a)
            val back = x * pixel * sin(a)
            val up = y * pixel * cos(b) - back * sin(b)
            val near = eye / (eye + y * pixel * sin(b) + back * cos(b))
            corner(WIDE / 2f + across * near, middle - up * near, near, u, v)
        }
        val half = sheet.width / 2f
        val low = -tall / 2
        val top = low + sheet.height
        corners.position(0)
        place(-half, top, 0f, 0f)
        place(half, top, 1f, 0f)
        place(-half, low, 0f, 1f)
        place(half, low, 1f, 1f)
        draw(2)
        brush.turn(frame * 1_000_000_000L / RATE)
        drain(false)
    }

    /** What is written goes to the file. */
    private fun drain(all: Boolean) {
        var idle = 0
        while (true) {
            val i = writer.dequeueOutputBuffer(info, if (all) 10_000L else 0L)
            if (i == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!all) return
                if (++idle > 500) throw Brush.Broken("the film does not end")
            } else if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = box.addTrack(writer.outputFormat)
                box.start()
            } else if (i >= 0) {
                idle = 0
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) writer.getOutputBuffer(i)?.let { box.writeSampleData(track, it, info) }
                writer.releaseOutputBuffer(i, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }
    }

    fun finish() {
        writer.signalEndOfInputStream()
        drain(true)
        box.stop()
    }

    fun close() {
        brush.put()
        brush.destroy()
        writer.release()
        page.release()
        try { box.release() } catch (_: IllegalStateException) { /* Stopped before its first picture. */ }
    }

    companion object {
        const val WIDE = 1080
        const val HIGH = 1920
        const val RATE = 30

        /** Where the card stands in the film, and how much wider than the film its light is, in pixels. */
        const val CARD = 840f
        const val FOOT = 1410f
        const val MORE = 120f

        private const val AT = """#version 300 es
layout(location = 0) in vec3 at;
layout(location = 1) in vec2 uv;
out vec2 p;
void main() {
    p = uv;
    gl_Position = vec4(at.xy, 0, at.z);
}
"""
        private const val PAINT = """#version 300 es
precision highp float;
uniform sampler2D picture;
in vec2 p;
out vec4 painted;
void main() { painted = texture(picture, p); }
"""
    }
}
