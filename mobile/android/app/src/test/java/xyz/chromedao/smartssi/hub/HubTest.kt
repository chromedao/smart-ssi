package xyz.chromedao.smartssi.hub

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HubTest {
    private var now = 1_000_000L
    private val asked = mutableListOf<String>()

    /** A Hub that opens sessions s1, s2… of an hour, and knows `good` only. */
    private inner class Pretend(var good: String? = null) : Line {
        var opened = 0
        var signedOut = false
        override fun ask(method: String, path: String, body: String?, token: String?): Reply = synchronized(asked) {
            asked += "$method $path $token"
            when (path) {
                "session" -> if (signedOut) Reply(401, """{"error":"Signed out"}""") else {
                    opened += 1
                    good = "s$opened"
                    Reply(200, """{"token":"$good","expiresAt":${now + 3_600_000}}""")
                }
                "token" -> if (JSONObject(body!!).getString("code") == "right") {
                    good = "s0"
                    Reply(200, """{"token":"s0","expiresAt":${now + 3_600_000},"device":"phone"}""")
                } else Reply(401, """{"error":"This sign-in has expired. Try again."}""")
                else -> if (token == good) Reply(200, """{"ok":true}""") else Reply(401, """{"error":"Session expired"}""")
            }
        }
    }

    private fun hub(line: Line) = Hub(line, Dispatchers.Default) { now }

    @Test fun `a code opens a session at once`() = runBlocking {
        val hub = hub(Pretend())
        assertEquals("phone", hub.trade("right", "v"))
        hub.authorized("GET", "me")
        assertEquals(listOf("POST token null", "GET me s0"), asked)
    }

    @Test fun `a spent code says why and signs nobody in`() = runBlocking {
        val hub = hub(Pretend())
        try { hub.trade("wrong", "v"); fail() } catch (e: Trouble.Refused) { assertEquals("This sign-in has expired. Try again.", e.words) }
        assertNull(hub.device)
    }

    @Test fun `a session is renewed before it ends, and when the Hub forgot it`() = runBlocking {
        val line = Pretend()
        val hub = hub(line).apply { resume("phone") }
        hub.authorized("GET", "me")
        now += 3_600_000 - 30_000
        hub.authorized("GET", "me")
        line.good = "another"
        hub.authorized("GET", "me")
        assertEquals(3, line.opened)
        assertEquals("GET me s3", asked.last())
    }

    @Test fun `questions at once open one session`() = runBlocking {
        val line = Pretend()
        val hub = hub(line).apply { resume("phone") }
        List(8) { async { hub.authorized("GET", "me") } }.awaitAll()
        assertEquals(1, line.opened)
    }

    @Test fun `a phone the Hub forgot is signed out`() = runBlocking {
        val hub = hub(Pretend().apply { signedOut = true }).apply { resume("phone") }
        try { hub.authorized("GET", "me"); fail() } catch (_: Trouble.SignedOut) {}
        Unit
    }

    @Test fun `an answer that is not the Hub's is refused in plain words`() = runBlocking {
        val hub = hub { _, path, _, _ -> if (path == "session") Reply(200, """{"token":"s","expiresAt":${now * 9}}""") else Reply(502, "<html>") }.apply { resume("phone") }
        try { hub.authorized("GET", "me"); fail() } catch (e: Trouble.Refused) { assertTrue(e.words.startsWith("The Hub did not answer")) }
        Unit
    }

    @Test fun `leaving without a connection leaves`() = runBlocking {
        val hub = hub { _, _, _, _ -> throw IOException() }.apply { resume("phone") }
        hub.leave()
        assertNull(hub.device)
    }

    @Test fun `the page is asked as the Hub reads it`() {
        // The example of RFC 7636.
        val ask = Ask("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", "here")
        assertEquals("https://h/companion?challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&state=here", ask.page("https://h"))
        val fresh = Ask.new()
        assertTrue(Regex("[A-Za-z0-9_-]{43}").matches(fresh.verifier) && Regex("[A-Za-z0-9_-]{43}").matches(fresh.state))
        assertFalse(fresh.verifier == fresh.state)
    }

    @Test fun `only the answer to this sign-in counts`() {
        val ask = Ask("v", "mine")
        assertEquals("c", ask.code("mine", "c"))
        assertNull(ask.code("theirs", "c"))
        assertNull(ask.code(null, "c"))
        assertNull(ask.code("mine", null))
    }

    @Test fun `the player is read, whatever else the Hub tells`() {
        val player = Player.read(JSONObject("""{"name":"Ada","news":true,"chrome":{"id":4,"look":{"skin":"#112233","outfit":"#445566","accent":"#00ff41","mono":null,"pieces":[],
            "backdrop":["#ffffff","#eeeeee","#dddddd","#cccccc"]}},"chromes":[{"id":4,"name":"CHROME #4","art":"https://h/4.webp","wears":[]}]}"""))
        assertEquals("#445566", player.chrome!!.look.outfit)
        assertEquals(4, player.chrome!!.look.backdrop.size)
        assertEquals(listOf(Player.Held(4, "CHROME #4", "https://h/4.webp", emptyList())), player.chromes)
        val none = Player.read(JSONObject("""{"name":"Bo","chrome":null,"chromes":[]}"""))
        assertNull(none.chrome)
        val odd = Player.read(JSONObject("""{"name":"C","chrome":{"id":1,"look":{"skin":"#112233","outfit":"#445566","accent":"#00ff41","backdrop":["red","#eeeeee","#dddddd","#cccccc"]}},"chromes":[]}"""))
        assertTrue(odd.chrome!!.look.backdrop.isEmpty())
    }

    @Test fun `the order to delete is not sent twice, and says why it was refused`() = runBlocking {
        val body = JSONObject().put("device", "phone").put("walletSaved", false)
        var orders = 0
        fun hub(reply: Reply) = hub { _, path, _, _ ->
            if (path == "session") Reply(200, """{"token":"s","expiresAt":${now * 9}}""") else reply.also { orders++ }
        }.apply { resume("phone") }
        try { hub(Reply(409, """{"error":"Save your wallet key first."}""")).authorized("DELETE", "account", body); fail() } catch (e: Trouble.Refused) {
            assertEquals(409, e.status)
            assertEquals("Save your wallet key first.", e.words)
        }
        assertTrue(hub(Reply(200, """{"ok":true,"appleByHand":true}""")).authorized("DELETE", "account", body).getBoolean("appleByHand"))
        assertEquals(2, orders)
    }
}
