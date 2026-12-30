package xyz.chromedao.smartssi.ring

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.net.URI
import java.net.URISyntaxException
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import xyz.chromedao.smartssi.hub.Trouble
import xyz.chromedao.smartssi.hub.objects

/** What a real Ring wrote at one contact. Good once, for five minutes. */
internal data class RingContact(val e: String, val c: String, val at: Long) {
    companion object {
        private val E = Regex("[0-9a-fA-F]{32}")
        private val C = Regex("[0-9a-fA-F]{16}")

        /** Only a Ring's own link, on the Hub this app talks to. */
        fun read(link: String, host: String, at: Long): RingContact? {
            val address = try { URI(link) } catch (_: URISyntaxException) { return null }
            if (address.host != host || address.path != "/ring" || address.scheme !in setOf("https", "http")) return null
            val says = address.rawQuery.orEmpty().split("&")
            fun value(name: String) = says.find { it.startsWith("$name=") }?.substring(name.length + 1)
            return RingContact(value("e")?.takeIf(E::matches) ?: return null, value("c")?.takeIf(C::matches) ?: return null, at)
        }
    }
}

/** A real Ring of the player's, as the Hub tells it. */
data class RealRing(
    val number: Int,
    val blocked: Boolean,
    /** It touched a phone today. */
    val awake: Boolean,
    val days: Int,
    /** A code is out for the next owner. */
    val giving: Boolean,
) {
    companion object {
        internal fun all(from: JSONObject) = from.getJSONArray("rings").objects().map {
            RealRing(it.getInt("number"), it.getBoolean("blocked"), it.getBoolean("awake"), it.getInt("days"), it.getBoolean("giving"))
        }
    }
}

/** What the Rings need of the player's account. */
internal interface Desk {
    val signedIn: Boolean

    /** The Hub knows real Rings. */
    val open: Boolean
    val host: String

    /** As the player when signed in, as anybody otherwise. */
    suspend fun ask(method: String, path: String, body: JSONObject? = null): JSONObject
    fun words(e: Exception): String
}

/**
 * The player's real Rings, and what happens when one touches the phone: iOS's Rings. A Ring proves it is genuine, never
 * who holds it: the Hub decides, and only for a signed-in player.
 */
class Rings internal constructor(private val desk: Desk, private val scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis) {
    /** Null until the Hub has answered. */
    var all by mutableStateOf<List<RealRing>?>(null)
        private set

    /** The one on stage. */
    var shown by mutableStateOf<Int?>(null)
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)

    /** A free Ring is waiting for its code. */
    var asking by mutableStateOf(false)

    class Parting(val number: Int, val code: String)

    /** The code of a Ring being given away, shown once. */
    var parting by mutableStateOf<Parting?>(null)

    /** Goes up each time a Ring of the player's connects, already awake today or not. */
    var connected by mutableIntStateOf(0)
        private set

    /** Goes up each time a Ring touches this phone. From then on its page stays, signed in or not. */
    var touches by mutableIntStateOf(0)
        private set

    /** The last one of theirs to touch this phone, and when. */
    private var greeted by mutableStateOf<Pair<Int, Long>?>(null)
    private var contact: RingContact? = null

    /** Another player's answers are dropped. */
    private var era = 0

    enum class Decision(val word: String) { BLOCK("block"), UNBLOCK("unblock"), GIVE("give"), KEEP("keep") }

    val ring get() = all?.let { some -> some.find { it.number == shown } ?: some.firstOrNull() }
    private val RingContact.fresh get() = now() - at < 5 * 60_000

    /** Development: a Ring that is awake without the Hub, `asleep`, or one that has just connected, `show`. */
    fun develop(how: String) {
        all = listOf(RealRing(9001, false, how != "asleep", 12, false))
        touches += 1
        if (how == "show") connected += 1
    }

    fun refresh() {
        if (!desk.signedIn || !desk.open || busy) return
        val mine = era
        scope.launch {
            try {
                val said = RealRing.all(desk.ask("GET", "ring"))
                if (mine == era && !busy) all = said
            } catch (e: Exception) {
                if (mine == era && all == null) notice = desk.words(e)
            }
        }
    }

    /** The account changed hands: another player's Rings are not shown. */
    fun turn() {
        era += 1
        all = null
        shown = null
        asking = false
        parting = null
        greeted = null
        // Kept while the player signs in.
        if (desk.signedIn && contact?.fresh == true) ask() else {
            notice = null
            refresh()
        }
    }

    /** Lit: the Hub counted its day, or it touched this phone today. */
    fun lit(ring: RealRing) = ring.awake || greeted?.let { it.first == ring.number && day(it.second) == day(now()) } == true
    private fun day(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()

    private fun greet(number: Int?) {
        if (number != null) greeted = number to now()
        connected += 1
    }

    /** Something touched the phone: true when the link is a Ring's. */
    fun meet(link: String?): Boolean {
        val contact = link?.let { RingContact.read(it, desk.host, now()) }
        if (contact == null) {
            notice = "This is not a Chrome Ring."
            return false
        }
        this.contact = contact
        touches += 1
        notice = null
        ask()
        return true
    }

    private fun ask(code: String? = null) {
        val contact = contact ?: return
        if (busy) return
        if (!contact.fresh) {
            notice = "That took more than five minutes. Hold your Ring to the phone again."
            return
        }
        val mine = era
        busy = true
        scope.launch {
            try {
                val met = desk.ask("POST", "ring/contact", JSONObject().put("e", contact.e).put("c", contact.c).put("code", code))
                if (mine == era && contact === this@Rings.contact) settle(met)
            } catch (e: Exception) {
                if (mine == era && contact === this@Rings.contact) missed(e, code)
            } finally {
                busy = false
                // Another contact came in meanwhile, or another player: it is read now.
                this@Rings.contact?.let { if (it !== contact || mine != era) ask() }
            }
        }
    }

    /** Their Ring is greeted at every touch, whatever the Hub counts: a tag that always gives the same link is only
     *  counted once. It shows, and grants nothing. */
    private suspend fun missed(e: Exception, code: String?) {
        if (code == null && desk.signedIn) {
            val mine = era
            if (all == null) try {
                val said = RealRing.all(desk.ask("GET", "ring"))
                if (mine != era) return
                all = said
            } catch (_: Exception) {}
            val ring = ring
            if (ring != null && !ring.blocked) {
                val spent = e is Trouble.Refused && e.status == 400
                if (spent) contact = null
                notice = if (spent) null else desk.words(e)
                greet(ring.number)
                return
            }
        }
        notice = desk.words(e)
    }

    private fun settle(met: JSONObject) {
        notice = null
        val state = met.getString("state")
        when (state) {
            "yours" -> {
                contact = null
                asking = false
                all = RealRing.all(met)
                shown = met.getInt("number")
                greet(shown)
            }
            "free" -> if (desk.signedIn) asking = true else notice = "This Ring is genuine, and it is nobody's yet. Sign in to make it yours."
            "taken" -> notice = if (desk.signedIn) "This Ring is genuine. It belongs to another player." else "This Ring is genuine. If it is yours, sign in to wake it."
            else -> notice = if (met.optBoolean("mine")) "You blocked this Ring. Unblock it to wake it." else "This Ring is genuine, but its owner has blocked it."
        }
        if (desk.signedIn && (state == "taken" || state == "blocked")) contact = null
    }

    fun link(code: String) = ask(code)

    fun decide(decision: Decision) {
        val ring = ring ?: return
        if (busy) return
        val mine = era
        busy = true
        notice = null
        scope.launch {
            try {
                val said = desk.ask("PUT", "ring", JSONObject().put("number", ring.number).put("action", decision.word))
                if (mine != era) return@launch
                all = RealRing.all(said)
                said.optString("code").ifEmpty { null }?.let { parting = Parting(ring.number, it) }
            } catch (e: Exception) {
                if (mine == era) notice = desk.words(e)
            } finally {
                busy = false
            }
        }
    }
}
