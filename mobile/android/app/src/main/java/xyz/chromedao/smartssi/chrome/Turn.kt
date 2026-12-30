package xyz.chromedao.smartssi.chrome

import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Rotations as x, y, z, w in arrays that are written over: nothing is allocated while the Chrome moves. */
internal object Turn {
    fun mul(out: FloatArray, a: FloatArray, b: FloatArray) {
        val x = a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1]
        val y = a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0]
        val z = a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3]
        val w = a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2]
        out[0] = x; out[1] = y; out[2] = z; out[3] = w
    }

    /** Angles applied x, then y, then z. */
    fun angles(out: FloatArray, x: Float, y: Float, z: Float) {
        val sx = sin(x / 2); val cx = cos(x / 2)
        val sy = sin(y / 2); val cy = cos(y / 2)
        val sz = sin(z / 2); val cz = cos(z / 2)
        out[0] = sx * cy * cz - cx * sy * sz
        out[1] = cx * sy * cz + sx * cy * sz
        out[2] = cx * cy * sz - sx * sy * cz
        out[3] = cx * cy * cz + sx * sy * sz
    }

    /** Round one axis, of length 1. */
    fun about(out: FloatArray, angle: Float, x: Float, y: Float, z: Float) {
        val s = sin(angle / 2)
        out[0] = x * s; out[1] = y * s; out[2] = z * s; out[3] = cos(angle / 2)
    }

    /** Half the way there from no turn at all. */
    fun half(q: FloatArray) {
        val side = if (q[3] < 0) -1f else 1f
        val x = q[0] * side; val y = q[1] * side; val z = q[2] * side; val w = q[3] * side + 1
        val n = 1 / sqrt(x * x + y * y + z * z + w * w)
        q[0] = x * n; q[1] = y * n; q[2] = z * n; q[3] = w * n
    }

    /** From `a` to a turn kept in `b` at `at`, the short way. */
    fun slerp(out: FloatArray, a: FloatArray, b: FloatArray, at: Int, t: Float) {
        var x = b[at]; var y = b[at + 1]; var z = b[at + 2]; var w = b[at + 3]
        var near = a[0] * x + a[1] * y + a[2] * z + a[3] * w
        if (near < 0) { near = -near; x = -x; y = -y; z = -z; w = -w }
        val from: Float
        val to: Float
        if (near > 0.9995f) { from = 1 - t; to = t } else {
            val angle = acos(near)
            val s = 1 / sin(angle)
            from = sin((1 - t) * angle) * s
            to = sin(t * angle) * s
        }
        x = a[0] * from + x * to; y = a[1] * from + y * to; z = a[2] * from + z * to; w = a[3] * from + w * to
        val n = 1 / sqrt(x * x + y * y + z * z + w * w)
        out[0] = x * n; out[1] = y * n; out[2] = z * n; out[3] = w * n
    }

    fun back(q: FloatArray) = floatArrayOf(-q[0], -q[1], -q[2], q[3])

    /** The point (x, y, z), turned. */
    fun act(out: FloatArray, q: FloatArray, x: Float, y: Float, z: Float) {
        val tx = 2 * (q[1] * z - q[2] * y)
        val ty = 2 * (q[2] * x - q[0] * z)
        val tz = 2 * (q[0] * y - q[1] * x)
        out[0] = x + q[3] * tx + q[1] * tz - q[2] * ty
        out[1] = y + q[3] * ty + q[2] * tx - q[0] * tz
        out[2] = z + q[3] * tz + q[0] * ty - q[1] * tx
    }

    /** A column-major matrix. */
    fun matrix(out: FloatArray, t: FloatArray, q: FloatArray, s: FloatArray) {
        val (x, y, z, w) = q
        out[0] = (1 - 2 * (y * y + z * z)) * s[0]; out[1] = 2 * (x * y + z * w) * s[0]; out[2] = 2 * (x * z - y * w) * s[0]; out[3] = 0f
        out[4] = 2 * (x * y - z * w) * s[1]; out[5] = (1 - 2 * (x * x + z * z)) * s[1]; out[6] = 2 * (y * z + x * w) * s[1]; out[7] = 0f
        out[8] = 2 * (x * z + y * w) * s[2]; out[9] = 2 * (y * z - x * w) * s[2]; out[10] = (1 - 2 * (x * x + y * y)) * s[2]; out[11] = 0f
        out[12] = t[0]; out[13] = t[1]; out[14] = t[2]; out[15] = 1f
    }

    fun scale(m: FloatArray) = FloatArray(3) { sqrt(m[it * 4] * m[it * 4] + m[it * 4 + 1] * m[it * 4 + 1] + m[it * 4 + 2] * m[it * 4 + 2]) }

    fun rotation(m: FloatArray): FloatArray {
        val s = scale(m)
        return axes(m[0] / s[0], m[1] / s[0], m[2] / s[0], m[4] / s[1], m[5] / s[1], m[6] / s[1], m[8] / s[2], m[9] / s[2], m[10] / s[2])
    }

    /** The turn that takes x, y and z to these three axes. */
    fun axes(xx: Float, xy: Float, xz: Float, yx: Float, yy: Float, yz: Float, zx: Float, zy: Float, zz: Float): FloatArray {
        val trace = xx + yy + zz
        return when {
            trace > 0 -> (2 * sqrt(1 + trace)).let { floatArrayOf((yz - zy) / it, (zx - xz) / it, (xy - yx) / it, it / 4) }
            xx > yy && xx > zz -> (2 * sqrt(1 + xx - yy - zz)).let { floatArrayOf(it / 4, (yx + xy) / it, (zx + xz) / it, (yz - zy) / it) }
            yy > zz -> (2 * sqrt(1 + yy - xx - zz)).let { floatArrayOf((yx + xy) / it, it / 4, (zy + yz) / it, (zx - xz) / it) }
            else -> (2 * sqrt(1 + zz - xx - yy)).let { floatArrayOf((zx + xz) / it, (zy + yz) / it, it / 4, (xy - yx) / it) }
        }
    }

    /** Moves one after the other, `b` first. */
    fun join(out: FloatArray, a: FloatArray, b: FloatArray) {
        for (c in 0..3) {
            val x = b[c * 4]; val y = b[c * 4 + 1]; val z = b[c * 4 + 2]; val w = b[c * 4 + 3]
            for (r in 0..3) out[c * 4 + r] = a[r] * x + a[4 + r] * y + a[8 + r] * z + a[12 + r] * w
        }
    }

    /** Undoes a turn and a move. */
    fun unmove(out: FloatArray, m: FloatArray) {
        for (r in 0..2) {
            for (c in 0..2) out[c * 4 + r] = m[r * 4 + c]
            out[12 + r] = -(m[r * 4] * m[12] + m[r * 4 + 1] * m[13] + m[r * 4 + 2] * m[14])
            out[r * 4 + 3] = 0f
        }
        out[15] = 1f
    }

    /** Undoes a turn, a size and a move. */
    fun undo(m: FloatArray): FloatArray {
        val s = scale(m)
        val out = FloatArray(16)
        for (r in 0..2) for (c in 0..2) out[c * 4 + r] = m[r * 4 + c] / (s[r] * s[r])
        for (r in 0..2) out[12 + r] = -(out[r] * m[12] + out[4 + r] * m[13] + out[8 + r] * m[14])
        out[15] = 1f
        return out
    }
}
