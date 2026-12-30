package xyz.chromedao.smartssi.film

import kotlin.math.PI
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReelTest {
    private fun lean(at: Float) = FloatArray(2).also { Reel.lean(at, it) }

    @Test fun `the film ends as it began`() {
        for (i in 0..1) assertEquals(lean(0f)[i], lean(1f)[i], 1e-5f)
        assertEquals(0f, Reel.spin(0f), 0f)
        assertEquals(2 * PI.toFloat(), Reel.spin(1f), 1e-5f)
    }

    @Test fun `the Chrome makes one turn, forwards, without a jerk`() {
        var last = 0f
        for (i in 1..Reel.FRAMES) {
            val now = Reel.spin(i / Reel.FRAMES.toFloat())
            // The fastest frame of the turn is under 0.15 radian.
            assertTrue(now >= last - 1e-5f && now - last < 0.15f)
            last = now
        }
        assertEquals(0f, Reel.spin(0.24f), 1e-6f)
        assertEquals(PI.toFloat(), Reel.spin(0.47f), 1e-3f)
    }

    @Test fun `the card stays within its lean`() {
        for (i in 0..Reel.FRAMES) lean(i / Reel.FRAMES.toFloat()).let { assertTrue(abs(it[0]) <= 0.9f && abs(it[1]) <= 0.45f) }
    }
}
