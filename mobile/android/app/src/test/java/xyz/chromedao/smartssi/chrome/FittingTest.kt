package xyz.chromedao.smartssi.chrome

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import xyz.chromedao.smartssi.hub.Look
import xyz.chromedao.smartssi.hub.Player
import xyz.chromedao.smartssi.hub.Unlocked

class FittingTest {
    private val head = Accessory.Slot.HEAD
    private val face = Accessory.Slot.FACE
    private val shared = File("../../ios/SmartSSI/Chrome")
    private val look = Look("#112233", "#445566", "#00ff41", listOf("#ffffff", "#ffffff", "#ffffff", "#ffffff"), null, listOf(Look.Piece("beanie", "#111111"), Look.Piece("under-hat", "#abcdef")))

    @Before fun fill() = Accessory.fill(File(shared, "Traits/fitting.json").readText())
    private fun wears(model: String) = Accessory.named(model)!!.let { Fitting.Pick.Wears(model, it.colors.last().tint) }

    @Test fun `everything to try on has its model and its pictures`() {
        assertTrue(Accessory.all.size > 20)
        for (one in Accessory.all) {
            assertTrue(one.model, File("src/main/assets/traits/${one.model}.shape").exists())
            one.under?.let { assertTrue(it, File("src/main/assets/traits/$it.shape").exists()) }
            for (hue in one.colors) assertTrue(hue.name, File(shared, "Traits/Pictures/" + one.picture(hue.tint).substringAfterLast('/')).exists())
        }
    }

    @Test fun `untouched, the Chrome keeps its own`() {
        assertEquals(look, Fitting().dress(look))
        assertNull(Fitting().dress(null))
    }

    @Test fun `a hat takes the place of the one worn and keeps the hair's colour`() {
        val hat = Accessory.all.first { it.slot == head && it.under != null }
        val dressed = Fitting().pick(head, wears(hat.model)).dress(look)!!
        assertEquals(setOf(hat.model, hat.under), dressed.pieces.map { it.model }.toSet())
        assertEquals("#abcdef", dressed.pieces.first { it.model == hat.under }.tint)
        assertEquals(look.skin, dressed.skin)
    }

    @Test fun `a bare head keeps what is on the face`() {
        val mask = Accessory.all.first { it.slot == face }.model
        val on = look.copy(pieces = look.pieces + Look.Piece(mask, "#000000"))
        assertEquals(listOf(mask), Fitting().pick(head, Fitting.Pick.Bare).dress(on)!!.pieces.map { it.model })
        assertNull(Fitting().pick(head, Fitting.Pick.Bare).worn(head, on))
        assertEquals(mask, Fitting().worn(face, on)!!.model)
    }

    @Test fun `a single-colour Chrome gives its hue to what it tries on`() {
        assertTrue(Fitting().pick(head, wears("cap")).dress(look.copy(mono = "#ff0000"))!!.pieces.all { it.mono == "#ff0000" })
    }

    @Test fun `a Chrome is built from the colours of two others`() {
        val bodies = mapOf(1 to look.copy(mono = "#ff0000"), 2 to look.copy(backdrop = List(4) { "#123456" }))
        val made = Fitting(body = 1, scene = 2).base(bodies)
        assertEquals(look.skin, made.skin)
        assertEquals("#123456", made.backdrop[0])
        assertNull(made.mono)
        assertTrue(made.pieces.isEmpty())
        assertTrue(Fitting().base(bodies).bare)
    }

    @Test fun `what is no longer held comes off`() {
        val cap = wears("cap")
        val all = Fitting(mapOf(head to cap, face to Fitting.Pick.Bare), Gear.BICYCLE)
        assertEquals(all, all.only(setOf(Look.key(cap.model, cap.tint)), setOf(Gear.BICYCLE)))
        assertEquals(Fitting(mapOf(face to Fitting.Pick.Bare)), all.only(emptySet(), emptySet()))
    }

    @Test fun `a creation comes back as it was kept`() {
        val all = Fitting(mapOf(head to wears("cap"), face to Fitting.Pick.Bare), Gear.WINGSUIT, 4, 7)
        assertEquals(all, Fitting.read(JSONObject(all.json().toString())))
        assertEquals(Fitting(), Fitting.read(JSONObject(Fitting().json().toString())))
    }

    private fun player(wears: String, more: String = "") = Player.read(JSONObject("""{"name":"A","chrome":null,"chromes":[{"id":1,"name":"n","art":"a"$wears}]$more}"""))

    @Test fun `only what is new is announced`() {
        val hue = Accessory.named("cap")!!.colors.last()
        val old = player(""","wears":[]""", ""","gear":[]""")
        val now = player(""","wears":[{"model":"cap","tint":"${hue.tint}"}]""", ""","gear":["bicycle"],"skills":[{"id":"wingsuit"}]""")
        val new = Unlocked.since(old, now)
        assertEquals(setOf("cap" + hue.tint, "bicycle", "wingsuit"), new.keys)
        assertEquals("Unlocked: Wingsuit, Bicycle, ${hue.name}", new.words())
        assertNull(Unlocked.since(now, now).words())
        // The first day, or from a Hub that did not say.
        assertNull(Unlocked.since(null, now).words())
        assertNull(Unlocked.since(player(""), now).words())
    }

    @Test fun `many at once are counted`() {
        val keys = Accessory.all.take(5).map { Look.key(it.model, it.colors[0].tint) }.toSet()
        assertTrue(Unlocked(keys, emptySet()).words()!!.endsWith(" and ${keys.size - 3} more"))
    }

    @Test fun `the poses of the game are read whole`() {
        val book = GearBook(JSONObject(File(shared, "Gear/Gear.json").readText()))
        assertEquals(48, book.ride.size)
        for (pose in book.glide + book.ride) for (i in Stance.joints.indices) {
            assertEquals(1f, (0..3).map { pose.turns[i * 4 + it] }.sumOf { (it * it).toDouble() }.toFloat(), 1e-3f)
        }
        // The hands close on the bars, and stay open in the air.
        val finger = Stance.index.getValue("Index_L_01") * 4 + 3
        assertTrue(book.ride[0].turns[finger] < 0.95f)
        assertEquals(1f, book.glide[1].turns[finger], 1e-2f)
        val mid = Stance().apply { set(book.ride[0], book.ride[1], 0.5f) }
        assertEquals((book.ride[0].hips[1] + book.ride[1].hips[1]) / 2, mid.hips[1], 1e-5f)
    }

    @Test fun `half a turn between two is half-way, by the short side`() {
        val a = FloatArray(4).also { Turn.angles(it, 0f, 0.2f, 0f) }
        val b = FloatArray(4).also { Turn.angles(it, 0f, 1f, 0f) }
        val want = FloatArray(4).also { Turn.angles(it, 0f, 0.6f, 0f) }
        val out = FloatArray(4)
        Turn.slerp(out, a, b, 0, 0.5f)
        for (i in 0..3) assertEquals(want[i], out[i], 1e-5f)
        Turn.slerp(out, a, FloatArray(4) { -b[it] }, 0, 0.5f)
        for (i in 0..3) assertEquals(want[i], out[i], 1e-5f)
    }

    @Test fun `what is undone is undone`() {
        val turn = FloatArray(4).also { Turn.angles(it, 0.3f, -0.7f, 1.1f) }
        val m = FloatArray(16)
        val back = FloatArray(16)
        val out = FloatArray(16)
        Turn.matrix(m, floatArrayOf(1f, 2f, -3f), turn, floatArrayOf(1f, 1f, 1f))
        Turn.unmove(back, m)
        Turn.join(out, back, m)
        for (i in 0..15) assertEquals(if (i % 5 == 0) 1f else 0f, out[i], 1e-5f)
        Turn.matrix(m, floatArrayOf(1f, 2f, -3f), turn, floatArrayOf(2f, 2f, 2f))
        Turn.join(out, Turn.undo(m), m)
        for (i in 0..15) assertEquals(if (i % 5 == 0) 1f else 0f, out[i], 1e-5f)
    }
}
