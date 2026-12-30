package xyz.chromedao.smartssi.ring

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.chromedao.smartssi.hub.Trouble

class RingsTest {
    private val e = "0123456789abcdef0123456789ABCDEF"
    private val c = "0123456789abcdef"
    private fun link(e: String = this.e, c: String = this.c, start: String = "https://play.chromes.io/ring") = "$start?e=$e&c=$c"
    private var now = 1_800_000_000_000L

    private fun one(number: Int = 7, blocked: Boolean = false, awake: Boolean = false) = """{"number":$number,"blocked":$blocked,"awake":$awake,"days":3,"giving":false}"""
    private fun met(state: String, rings: String = "") = JSONObject("""{"state":"$state","number":7,"rings":[$rings]}""")

    private inner class Pretend(override var signedIn: Boolean = true) : Desk {
        override var open = true
        override val host = "play.chromes.io"
        val asked = mutableListOf<String>()
        var contact: suspend (JSONObject) -> JSONObject = { met("yours", one(awake = true)) }
        var mine = one()
        override suspend fun ask(method: String, path: String, body: JSONObject?): JSONObject {
            asked += "$method $path"
            return when (path) {
                "ring/contact" -> contact(body!!)
                else -> JSONObject("""{"rings":[$mine]${if (body?.optString("action") == "give") ""","code":"ABCDE-FGH23"""" else ""}}""")
            }
        }
        override fun words(e: Exception) = (e as? Trouble.Refused)?.words ?: "No connection"
    }

    private fun rings(desk: Desk) = Rings(desk, CoroutineScope(Dispatchers.Unconfined)) { now }

    @Test fun `only a Ring's own link is read`() {
        assertEquals(RingContact(e, c, 5), RingContact.read(link(), "play.chromes.io", 5))
        for (bad in listOf(link(start = "https://evil.example/ring"), link(start = "https://play.chromes.io/rings"), link(start = "ftp://play.chromes.io/ring"), link(e = "12"), link(c = "zz" + c.drop(2)),
            "https://play.chromes.io/ring", "https://play.chromes.io@evil.example/ring?e=$e&c=$c", "not a link", "")) assertNull(bad, RingContact.read(bad, "play.chromes.io", 5))
    }

    @Test fun `the player's Ring is greeted at every touch, counted or not`() {
        val desk = Pretend()
        val rings = rings(desk)
        assertTrue(rings.meet(link()))
        assertEquals(1, rings.connected)
        assertTrue(rings.lit(rings.ring!!))
        // The Hub has already counted this link.
        desk.contact = { throw Trouble.Refused("This contact has already been used.", 400) }
        rings.meet(link())
        assertEquals(2, rings.connected)
        assertNull(rings.notice)
    }

    @Test fun `without a connection it is greeted, and the player is told`() {
        val desk = Pretend().apply { contact = { throw IOException() } }
        val rings = rings(desk)
        rings.refresh()
        assertFalse(rings.lit(rings.ring!!))
        rings.meet(link())
        assertEquals(1, rings.connected)
        assertEquals("No connection", rings.notice)
        assertTrue(rings.lit(rings.ring!!))
        now += 48 * 3_600_000
        assertFalse(rings.lit(rings.ring!!))
    }

    @Test fun `a blocked Ring, or somebody else's, has no show`() {
        val desk = Pretend().apply { mine = one(blocked = true); contact = { throw IOException() } }
        val rings = rings(desk)
        rings.meet(link())
        assertEquals(0, rings.connected)
        desk.contact = { met("taken") }
        rings.meet(link())
        assertEquals(0, rings.connected)
        assertEquals("This Ring is genuine. It belongs to another player.", rings.notice)
    }

    @Test fun `a free Ring asks for its code`() {
        val desk = Pretend().apply { contact = { if (it.has("code")) met("yours", one()) else met("free") } }
        val rings = rings(desk)
        rings.meet(link())
        assertTrue(rings.asking)
        assertEquals(0, rings.connected)
        rings.link("ABCDEFGH23")
        assertFalse(rings.asking)
        assertEquals(1, rings.connected)
        assertEquals(7, rings.shown)
    }

    @Test fun `a contact is kept while the player signs in, for five minutes`() {
        for (late in listOf(false, true)) {
            val desk = Pretend(false).apply { contact = { met("taken") } }
            val rings = rings(desk)
            rings.meet(link())
            assertEquals("This Ring is genuine. If it is yours, sign in to wake it.", rings.notice)
            desk.signedIn = true
            desk.contact = { met("yours", one()) }
            if (late) now += 6 * 60_000
            rings.turn()
            assertEquals(if (late) 0 else 1, rings.connected)
        }
    }

    @Test fun `another player's answer is dropped`() {
        val wait = CompletableDeferred<JSONObject>()
        val desk = Pretend().apply { contact = { wait.await() } }
        val rings = rings(desk)
        rings.meet(link())
        assertTrue(rings.busy)
        desk.signedIn = false
        rings.turn()
        desk.contact = { met("taken") }
        wait.complete(met("yours", one()))
        assertEquals(0, rings.connected)
        assertNull(rings.all)
        assertFalse(rings.busy)
    }

    @Test fun `something else is said, and grants nothing`() {
        val desk = Pretend()
        val rings = rings(desk)
        assertFalse(rings.meet(null))
        assertFalse(rings.meet("https://example.com"))
        assertEquals("This is not a Chrome Ring.", rings.notice)
        assertEquals(0, rings.touches)
        assertTrue(desk.asked.isEmpty())
    }

    @Test fun `giving a Ring away shows its code once`() {
        val rings = rings(Pretend())
        rings.refresh()
        rings.decide(Rings.Decision.GIVE)
        assertNotNull(rings.parting)
        assertEquals("ABCDE-FGH23", rings.parting!!.code)
    }
}
