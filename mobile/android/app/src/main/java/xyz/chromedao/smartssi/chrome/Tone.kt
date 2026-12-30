package xyz.chromedao.smartssi.chrome

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Colours as the Hub writes them ("#rrggbb") and as light adds up. */
object Tone {
    /** Linear light, red, green and blue. */
    fun linear(hex: String): FloatArray {
        val value = hex.drop(1).toIntOrNull(16) ?: 0x3a3c42
        return FloatArray(3) { light(((value shr (16 - 8 * it)) and 255) / 255f) }
    }

    fun light(c: Float) = if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)

    /** 0 to 255, as a picture keeps it. */
    fun written(light: Float): Int {
        val c = light.coerceIn(0f, 1f)
        return ((if (c <= 0.0031308f) c * 12.92f else 1.055f * c.pow(1 / 2.4f) - 0.055f) * 255).roundToInt()
    }

    /** Hue, saturation and lightness, 0 to 1. */
    fun hsl(c: FloatArray): FloatArray {
        val (r, g, b) = c
        val high = max(r, max(g, b))
        val low = min(r, min(g, b))
        val l = (high + low) / 2
        val d = high - low
        if (d <= 0) return floatArrayOf(0f, 0f, l)
        val h = when (high) {
            r -> (g - b) / d + if (g < b) 6 else 0
            g -> (b - r) / d + 2
            else -> (r - g) / d + 4
        }
        return floatArrayOf(h / 6, if (l <= 0.5f) d / (high + low) else d / (2 - high - low), l)
    }

    fun rgb(h: Float, s: Float, l: Float): FloatArray {
        val q = if (l <= 0.5f) l * (1 + s) else l + s - l * s
        val p = 2 * l - q
        fun channel(turn: Float): Float {
            val t = if (turn < 0) turn + 1 else if (turn > 1) turn - 1 else turn
            return if (t < 1 / 6f) p + (q - p) * 6 * t else if (t < 0.5f) q else if (t < 2 / 3f) p + (q - p) * 6 * (2 / 3f - t) else p
        }
        return floatArrayOf(channel(h + 1 / 3f), channel(h), channel(h - 1 / 3f))
    }

    /** Same light, in the hue of a single-colour Chrome. */
    fun repainted(c: FloatArray, mono: String?): FloatArray {
        val (h, s) = hsl(linear(mono ?: return c))
        return rgb(h, s, hsl(c)[2])
    }

    /** Light keeps its hue: a pale tint at neon strength would burn out to white. */
    fun neon(tint: String): FloatArray {
        val (h, s, l) = hsl(linear(tint))
        return rgb(h, min(1f, s * 1.4f), min(0.5f, l))
    }
}

/** What is behind the Chrome: the four corners of its picture's own background, or plain black. */
data class Backdrop(val corners: List<String> = emptyList()) {
    val plain get() = corners.size != 4

    /** Light enough for dark words. */
    val bright = !plain && corners.map(Tone::linear).map { 0.2126f * it[0] + 0.7152f * it[1] + 0.0722f * it[2] }.average() > 0.2

    /** The colour of a corner, 0 to 255: `corner` and `channel` counted from the first. */
    fun corner(corner: Int, channel: Int): Int = if (plain) 0 else corners[corner].substring(1 + 2 * channel, 3 + 2 * channel).toInt(16)
}
