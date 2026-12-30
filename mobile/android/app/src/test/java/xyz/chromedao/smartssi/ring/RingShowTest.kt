package xyz.chromedao.smartssi.ring

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.chromedao.smartssi.chrome.Turn

/** The show of the Ring and the way it turns, as iOS's check-ring.swift: no jump, nothing out of bounds, and it always
 *  ends where it stands. */
class RingShowTest {
    private val step = 1 / 120f
    private val times = (0..((RingShow.END + 0.1f) / step).toInt()).map { it * step }
    private fun at(t: Float) = RingShow.Frame().also { RingShow.at(t, it) }
    private fun dot(a: FloatArray, b: FloatArray) = abs(a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3])
    private fun act(turn: FloatArray, x: Float, y: Float, z: Float) = FloatArray(3).also { Turn.act(it, turn, x, y, z) }
    private fun say(good: Boolean, more: Any? = null) = assertTrue("$more", good)

    @Test fun `nothing jumps, and the cut hides behind the white`() {
        for ((a, b) in times.zipWithNext()) {
            val x = at(a)
            val y = at(b)
            for (value in listOf(x.scale, x.light, x.pace, x.far, x.past, x.lens, x.white, x.glow, x.tunnel)) say(value.isFinite() && value >= 0, a)
            say(x.white <= 1 && x.lens < 120, a)
            if (a < RingShow.OUT && b >= RingShow.OUT) {
                say(x.white > 0.9f && y.white > 0.9f, "${x.white} ${y.white}")
                continue
            }
            say(2 * acos(min(1f, dot(x.turn, y.turn))) < 0.5f, "turn at $a")
            say(abs(x.lens - y.lens) < 4, "lens at $a")
        }
    }

    @Test fun `it ends as it stands`() {
        val last = at(RingShow.END - 0.001f)
        val still = at(-1f)
        say(dot(last.turn, still.turn) > 0.9999f && abs(last.scale - 1) < 0.01f && abs(last.light - 1) < 0.03f)
        say(abs(last.far - 1) < 0.001f && abs(last.lens - still.lens) < 0.01f && last.white < 0.01f && last.glow < 0.01f)
    }

    @Test fun `dark before the burst, through the Ring before the way out`() {
        assertEquals(0f, at(1.36f).light)
        at(3.4f).run { say(far < 0.001f && past > 0.3f && tunnel == 1f) }
    }

    @Test fun `the glyphs stay in the picture, and none is left`() {
        val spark = RingShow.Spark()
        for (t in times) for (i in 0 until RingShow.GLYPHS) {
            RingShow.spark(i, t, spark)
            say(spark.glyph in 0..35 && spark.size.isFinite() && spark.size >= 0 && spark.size < 0.3f, "$i at $t")
            say(sqrt(spark.x * spark.x + spark.y * spark.y + spark.z * spark.z) < 16, "$i at $t")
        }
        for (i in 0 until RingShow.GLYPHS) {
            RingShow.spark(i, RingShow.END - 0.02f, spark)
            say(spark.size < 0.001f, i)
            say(RingShow.shade(i) in 0..2)
        }
    }

    @Test fun `the hand feels it on the same clock`() {
        val felt = RingShow.shaking()
        fun at(t: Float) = felt[(t * 1000 / RingShow.STEP).toInt()]
        say(felt.all { it in 0f..1f })
        say(at(1.2f) > at(0.2f) && at(0.2f) > 0, "it strains")
        assertEquals("it stops dead", 0f, at(1.36f))
        assertEquals("it bursts", 1f, at(RingShow.BURST + 0.02f))
        assertEquals("it lands", 1f, at(RingShow.OUT + 0.01f))
        for (fine in listOf(true, false)) {
            val (long, strong) = RingFeel.beats(felt, fine)
            assertEquals(long.size, strong.size)
            assertEquals(felt.size * RingShow.STEP.toLong(), long.sum())
            say(long.all { it > 0 } && strong.all { it in 0..255 })
            if (!fine) say(strong.all { it == 0 || it == 255 })
        }
    }

    // MARK: In the hand

    private fun RingHand.wait(seconds: Float) = repeat((seconds / step).toInt()) { step(step) }

    @Test fun `a finger turns it any way at all`() {
        var hand = RingHand()
        repeat(10) { hand.drag(30f, 0f) }
        assertEquals(10, (hand.travel / RingHand.NOTCH).toInt())
        hand = RingHand().apply { drag(100f, 0f) }
        say(act(hand.turn, 0f, 0f, 1f)[0] > 0.8f)
        hand = RingHand().apply { drag(0f, 100f) }
        say(act(hand.turn, 0f, 0f, 1f)[1] < -0.8f)
        hand = RingHand()
        val seen = mutableSetOf<Int>()
        for (k in 0 until 4000) {
            hand.drag(sin(k * 0.013f) * 14, cos(k * 0.021f) * 14)
            val axis = act(hand.turn, 0f, 1f, 0f)
            seen += (if (axis[0] > 0) 1 else 0) + (if (axis[1] > 0) 2 else 0) + if (axis[2] > 0) 4 else 0
        }
        assertEquals(8, seen.size)
        assertEquals(1f, dot(hand.turn, hand.turn), 0.001f)
    }

    @Test fun `it keeps its swing, waits, and goes back`() {
        val hand = RingHand()
        hand.drag(300f, -80f)
        hand.release(2000f, -900f)
        say(hand.swing <= 14.001f, hand.swing)
        val before = hand.turn.copyOf()
        hand.step(step)
        say(dot(before, hand.turn) < 0.9999f)
        hand.wait(4f)
        say(!hand.home)
        hand.wait(6f)
        say(hand.home, hand.turn.toList())
    }

    @Test fun `two fingers bring it nearer`() {
        val hand = RingHand()
        hand.pinch(1.5f)
        hand.pinch(2f)
        assertEquals(2f, hand.zoom, 0.001f)
        hand.unpinch()
        hand.pinch(1.2f)
        assertEquals(2.4f, hand.zoom, 0.001f)
        hand.drag(100f, 0f)
        assertEquals("near, a finger turns it finely", 100 * RingHand.GRIP / 2.4f, hand.travel, 0.001f)
        hand.pinch(50f)
        say(hand.stretched && hand.zoom < RingHand.NEAREST * 1.2f, hand.zoom)
        hand.unpinch()
        hand.wait(1f)
        assertEquals(RingHand.NEAREST, hand.zoom, 0.01f)
        hand.wait(9f)
        assertEquals("it leaves time to look", RingHand.NEAREST, hand.zoom, 0.01f)
        hand.wait(7f)
        say(hand.home, hand.zoom)
        hand.pinch(2f, 0.6f, -0.4f)
        say(hypot(hand.aimX - 0.3f, hand.aimY + 0.2f) < 0.001f)
    }

    @Test fun `it is never small`() {
        val hand = RingHand()
        hand.pinch(0.2f)
        say(hand.zoom > 0.5f && hand.stretched)
        hand.unpinch()
        hand.wait(1f)
        assertEquals(1f, hand.zoom, 0.01f)
    }

    @Test fun `from near there is always some of it to see`() {
        val hand = RingHand()
        hand.pinch(2.6f)
        hand.unpinch()
        val wide = 1.25f / hand.zoom
        var empty = 0f
        for (k in 0 until 3000) {
            hand.drag(sin(k * 0.013f) * 3, cos(k * 0.021f) * 3)
            hand.watch(step, hand.turn, wide)
            if (k > 60) empty = max(empty, (0 until 96).minOf {
                val a = it / 96f * 2 * PI.toFloat()
                val point = act(hand.turn, sin(a) * 0.93f, 0f, cos(a) * 0.93f)
                hypot(point[0] - hand.aimX, point[1] - hand.aimY)
            } / wide)
        }
        say(empty < 0.8f, empty)
    }
}
