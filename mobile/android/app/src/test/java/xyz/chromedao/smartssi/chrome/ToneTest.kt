package xyz.chromedao.smartssi.chrome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToneTest {
    @Test fun `every colour comes back as it was written`() {
        for (i in 0..255) assertEquals(i, Tone.written(Tone.light(i / 255f)))
        assertEquals(0.0423f, Tone.linear("#3a3c42")[0], 1e-4f)
        assertEquals(0.0545f, Tone.linear("#3a3c42")[2], 1e-4f)
    }

    @Test fun `words are dark on a light background only`() {
        assertTrue(Backdrop(List(4) { "#f2d7c0" }).bright)
        assertFalse(Backdrop(List(4) { "#20304a" }).bright)
        assertFalse(Backdrop().bright)
    }

    @Test fun `the background keeps its four corners`() {
        val out = mutableListOf<Int>()
        val backdrop = Backdrop(listOf("#ff0000", "#00ff00", "#0000ff", "#ffffff"))
        Scenery.gradient(FloatArray(12) { backdrop.corner(it / 3, it % 3).toFloat() }, 8, { out += it.toInt() }) { out += 255 }
        fun at(x: Int, y: Int) = List(3) { out[(y * 8 + x) * 4 + it] }
        assertEquals(listOf(255, 0, 0), at(0, 0))
        assertEquals(listOf(0, 255, 0), at(7, 0))
        assertEquals(listOf(0, 0, 255), at(0, 7))
        assertEquals(listOf(255, 255, 255), at(7, 7))
    }
}
