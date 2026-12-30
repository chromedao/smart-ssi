package xyz.chromedao.smartssi.chrome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/** The same checks as iOS's Tests/check-nerves.swift: the same character on both phones. */
class NervesTest {
    private val tick = 1 / 60f

    private fun Balance.run(seconds: Float, side: Float, steady: Boolean = false, dt: Float = tick): List<Balance.Event> {
        val out = mutableListOf<Balance.Event>()
        var t = 0f
        while (t < seconds) {
            step(dt, side, 0.3f, steady)?.let(out::add)
            t += dt
        }
        return out
    }

    @Test fun `a level phone, it does not move`() {
        val b = Balance()
        assertTrue(b.run(5f, 0f).isEmpty() && b.lean == 0f && b.slide == 0f)
    }

    @Test fun `it slides to the low side, and fights`() {
        val b = Balance()
        assertTrue(b.run(3f, 0.35f).isEmpty() && b.slide > 0.1f && b.lean > 0.1f && b.panic > 0.4f)
        assertTrue(b.run(3f, -0.35f).isEmpty() && b.slide < -0.1f && b.lean < -0.1f)
    }

    @Test fun `too far, it falls once, stays down, and gets up when level`() {
        val b = Balance()
        assertEquals(listOf(Balance.Event.SLIPPED, Balance.Event.LANDED), b.run(2f, 0.9f))
        assertTrue(b.sit > 0.98f)
        assertTrue(b.run(6f, 0.9f).isEmpty() && b.state == Balance.State.DOWN)
        assertEquals(listOf(Balance.Event.UP), b.run(3f, 0f))
        assertTrue(b.sit == 0f && !b.busy)
    }

    @Test fun `close up, it never falls out of the picture`() {
        val b = Balance()
        assertTrue(b.run(4f, 1.2f, steady = true).isEmpty() && b.slide == 0f)
    }

    @Test fun `stable at any frame rate`() {
        for (dt in listOf(1 / 120f, 1 / 60f, 1 / 30f, 0.1f)) {
            val b = Balance()
            var far = 0f
            var t = 0f
            while (t < 4) {
                b.step(dt, 1.4f, 0.3f, false)
                far = max(far, abs(b.slide))
                t += dt
            }
            assertTrue("dt $dt", far <= 0.3f && abs(b.lean) < 0.7f && b.state == Balance.State.DOWN)
        }
    }

    @Test fun `back and forth tickles, a swipe does not`() {
        val r = Rub()
        r.start(0f, 0f)
        assertTrue((0 until 40).none { r.move(it * 8f, 0f, it / 60.0) })
        r.start(0f, 0f)
        assertTrue((0 until 60).map { r.move(30 * sin(it * 0.4f), 4f, it / 60.0) }.any { it })
        assertFalse(r.move(30f, 4f, 9.0))
        // Rubbed for long, it still knows.
        r.start(0f, 0f)
        assertTrue((0 until 2000).map { r.move(30 * sin(it * 0.9f), 4f, it / 60.0) }.last())
    }

    @Test fun `tickled for too long, its legs give way, once`() {
        val n = Nerves()
        repeat(120) { n.rub(Zone.BELLY, 0.5f); n.step(tick) }
        assertTrue(n.tickle > 0.95f && n.laughing > 1.9f && n.bliss == 0f)
        repeat(90) { n.rub(Zone.BELLY, 0.5f); n.step(tick) }
        assertTrue(n.laughing > Nerves.HELPLESS)
        n.collapse()
        n.rub(Zone.BELLY, 0.5f); n.step(tick)
        assertTrue(n.laughing < 0.1f)
        repeat(400) { n.step(tick) }
        val calm = n.step(tick)
        assertTrue(n.tickle < 0.001f && n.laughing == 0f && calm.torso.all { abs(it) < 0.001f } && calm.squat < 0.001f)
    }

    @Test fun `stroked on the head, it does not laugh`() {
        val n = Nerves()
        repeat(60) { n.rub(Zone.HEAD, 0f); n.step(tick) }
        assertTrue(n.bliss > 0.9f && n.tickle < 0.001f)
    }

    @Test fun `six quick taps annoy it, one now and then does not`() {
        val n = Nerves()
        assertTrue((0 until 5).none { n.tap(Zone.HEAD) } && n.tap(Zone.HEAD))
        n.rest()
        repeat(10) {
            assertFalse(n.tap(Zone.BELLY))
            repeat(90) { n.step(tick) }
        }
    }

    @Test fun `shaking makes it dizzy, walking does not`() {
        val n = Nerves()
        n.shake(0.3f); n.step(0.1f)
        assertEquals(0f, n.rattle)
        repeat(80) { n.shake(2f); n.step(tick) }
        assertTrue(n.dizzy > 0.9f)
    }

    @Test fun `the way the phone is held becomes the floor`() {
        val h = Hold()
        repeat(60) { h.feel(0.7f, tick) }
        assertTrue(h.side > 0.6f)
        repeat(120) { h.feel(0f, tick) }
        assertTrue(abs(h.side) < 0.03f)
        repeat(2400) { h.feel(0.7f, tick) }
        assertTrue(abs(h.side) < 0.05f)
    }

    private fun said(seconds: Float, step: () -> Voice.Line?) = (0 until (seconds * 60).toInt()).mapNotNull { step() }

    @Test fun `what it says, and when`() {
        var v = Voice()
        assertTrue(said(5f) { v.step(tick) }.isEmpty())
        assertEquals(listOf(Voice.Line.GIGGLE, Voice.Line.GIGGLE), said(1.7f) { v.step(tick, tickle = 1f, laughing = 0.5f) })
        assertTrue(said(3f) { v.step(tick, tickle = 1f, laughing = 2.5f) }.all { it == Voice.Line.LAUGH })
        assertEquals(Voice.Line.OUCH, v.say(Voice.Line.OUCH))
        assertNull(v.say(Voice.Line.OH))
        assertNull(v.say(Voice.Line.OUCH))
        v = Voice()
        assertEquals(listOf(Voice.Line.WHOA), said(6f) { v.step(tick, panic = 1f) })
        said(1f) { v.step(tick) }
        assertEquals(listOf(Voice.Line.WHOA), said(1f) { v.step(tick, panic = 1f) })
        v = Voice()
        assertTrue(said(1f) { v.step(tick, dizzy = 0.9f, busy = true) }.isEmpty())
        assertEquals(listOf(Voice.Line.DIZZY), said(4f) { v.step(tick, dizzy = 0.9f) })
        v = Voice()
        assertEquals(3, said(6f) { v.step(tick, bliss = 1f) }.size)
    }

    @Test fun `never the same laugh twice in a row, and every take is there`() {
        val v = Voice()
        val takes = List(40) { v.say(Voice.Line.GIGGLE); said(1f) { v.step(tick) }; v.take }
        assertTrue(takes.zipWithNext().all { (a, b) -> a != b } && takes.toSet() == setOf(1, 2, 3))
        val folder = File("../../ios/SmartSSI/Chrome/Voice")
        for (line in Voice.Line.entries) for (take in 1..line.takes) assertTrue(line.file(take), File(folder, "${line.file(take)}.m4a").exists())
    }

    @Test fun `the face goes to each expression and stays within the sculpt`() {
        val face = Face()
        for (look in Expression.entries) {
            face.react(look, 5f)
            repeat(240) {
                face.step(tick, facing = true, touched = true)
                for (muscle in Muscle.entries) assertTrue(face.weight(muscle) in -0.4f..1.05f)
            }
            for (muscle in Muscle.entries) if (muscle != Muscle.Straight) assertEquals("$look $muscle", look.goals[muscle.ordinal], face[muscle], 0.02f)
        }
    }
}
