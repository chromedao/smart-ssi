package xyz.chromedao.smartssi.hub

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import xyz.chromedao.smartssi.BuildConfig
import xyz.chromedao.smartssi.ring.Desk
import xyz.chromedao.smartssi.ring.Rings

/**
 * The player's Hub account in the app, the same as iOS's HubAccount. Signing in happens on the Hub's own page, in the
 * player's browser; it hands back a code only this app can use. Lives as long as the app, on the main thread.
 */
class HubAccount private constructor(context: Context) {
    /** The last player known, kept for a start without a connection. */
    var player by mutableStateOf<Player?>(null)
        private set
    var signedIn by mutableStateOf(false)
        private set
    var signingIn by mutableStateOf(false)
        private set

    /** The Chrome being put on. */
    var choosing by mutableStateOf<Int?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    /** What each of the player's Chromes looks like, to build with. */
    var bodies by mutableStateOf<Map<Int, Look>>(emptyMap())
        private set

    /** Unlocked and not seen yet: accessories in their colour, and equipment. */
    var fresh by mutableStateOf<Set<String>>(emptySet())
        private set

    /** The good news up now. */
    private var good: String? = null

    val owned get() = player?.owned.orEmpty()
    val found get() = player?.found.orEmpty()

    /** The new accessories have been seen. */
    fun seen() { fresh = emptySet() }

    private val scope = MainScope()
    private val vault = Vault(context)
    private val cache = File(context.noBackupFilesDir, "player.json")
    private val colours = File(context.noBackupFilesDir, "bodies.json")
    private var address = "https://play.chromes.io"
    private var hub = Hub(Wire(address))

    /** Where the game is. */
    val home: Uri get() = Uri.parse(address)

    /** The page's answer is being traded. */
    private var trading = false

    /** Their real Rings. */
    val rings = Rings(object : Desk {
        override val signedIn get() = this@HubAccount.signedIn
        override val open get() = player?.ring == true
        override val host get() = Uri.parse(address).host.orEmpty()
        override suspend fun ask(method: String, path: String, body: JSONObject?): JSONObject {
            if (!signedIn) return hub.open(method, path, body)
            val mine = era
            return try {
                hub.authorized(method, path, body)
            } catch (e: Trouble.SignedOut) {
                if (mine == era) {
                    forget()
                    notice = this@HubAccount.words(e)
                }
                throw e
            }
        }
        override fun words(e: Exception) = this@HubAccount.words(e)
    }, scope)

    /** What may ring this phone. */
    val news = News(PhoneBell(context.applicationContext), scope, { signedIn }, ::words) { phone, topics ->
        val mine = era
        try {
            hub.authorized("PUT", "push", JSONObject().put("device", hub.device).put("platform", "android").put("topics", JSONArray(topics))
                .put("phone", phone).put("locale", Locale.getDefault().toLanguageTag().substringBefore('-')))
        } catch (e: Trouble.SignedOut) {
            if (mine == era) {
                forget()
                notice = words(e)
            }
            throw e
        }
    }

    /** Whether the player can choose: this build and the Hub both know Google. */
    fun rings(context: Context) = signedIn && player?.news == true && PhoneBell.built(context)

    /** Goes up when the account changes hands: a late answer for the previous one is dropped. */
    private var era = 0

    init {
        vault.read(DEVICE)?.let {
            hub.resume(it)
            signedIn = true
            player = try { Player.read(JSONObject(cache.readText())) } catch (_: IOException) { null } catch (_: JSONException) { null }
            bodies = try { looks(JSONObject(colours.readText())) } catch (_: IOException) { emptyMap() } catch (_: JSONException) { emptyMap() }
        }
    }

    /** Development: `--es hub http://localhost:4249 --es device <token>` talks to a local Hub, already signed in or not. */
    fun develop(local: String, device: String?) {
        if (!BuildConfig.DEBUG || Uri.parse(local).host != "localhost") return
        era += 1
        address = local
        hub = Hub(Wire(local)).apply { resume(device) }
        player = null
        bodies = emptyMap()
        fresh = emptySet()
        notice = null
        signedIn = device != null
        refresh()
    }

    fun signIn(from: Context) {
        if (signingIn) return
        notice = null
        val ask = Ask.new()
        // The phone may put the app away while the page is open.
        vault.write(ASK, "${ask.verifier}.${ask.state}")
        val black = CustomTabColorSchemeParams.Builder().setToolbarColor(0xFF000000.toInt()).setNavigationBarColor(0xFF000000.toInt()).build()
        val page = CustomTabsIntent.Builder().setDefaultColorSchemeParams(black).setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK)
            .setShowTitle(true).setShareState(CustomTabsIntent.SHARE_STATE_OFF).build()
        try {
            page.launchUrl(from, Uri.parse(ask.page(address)))
            signingIn = true
        } catch (_: ActivityNotFoundException) {
            notice = "Signing in needs a browser. Install one, then try again."
        }
    }

    /** The player is back in the app: with an answer, or having closed the page. */
    fun back() {
        if (!trading) signingIn = false
    }

    /** The page's answer. */
    fun finish(answer: Uri) {
        val (verifier, state) = vault.read(ASK)?.split(".")?.takeIf { it.size == 2 } ?: return
        val code = Ask(verifier, state).code(answer.getQueryParameter("state"), answer.getQueryParameter("code"))
        // Someone else's answer changes nothing; giving up ends this one.
        if (code == null) {
            if (answer.getQueryParameter("state") == state) vault.write(ASK, null)
            return
        }
        if (trading) return
        vault.write(ASK, null)
        trading = true
        signingIn = true
        scope.launch {
            try {
                val device = hub.trade(code, verifier)
                era += 1
                if (!vault.write(DEVICE, device)) Log.w("chrome", "signed in until the app closes")
                signedIn = true
                take { hub.authorized("GET", "me") }
                learn()
            } catch (e: Exception) {
                notice = words(e)
            } finally {
                trading = false
                signingIn = false
            }
        }
    }

    /** Reads the player again. Without a connection the last one known stays on stage. */
    fun refresh(): Job? {
        if (!signedIn || choosing != null || trading) return null
        return scope.launch {
            take { hub.authorized("GET", "me") }
            learn()
            news.renew()
        }
    }

    /** The colours of every Chrome held; asked again only when one is missing. */
    private suspend fun learn() {
        val player = player ?: return
        val mine = era
        val known = bodies.filterKeys { id -> player.chromes.any { it.id == id } }.toMutableMap()
        player.chrome?.takeIf { it.look.backdrop.isNotEmpty() }?.let { known[it.id] = it.look }
        if (player.chromes.any { it.id !in known }) try {
            known += looks(hub.authorized("GET", "bodies"))
        } catch (e: Exception) {
            Log.w("chrome", "no colours", e)
        }
        if (mine != era || known == bodies) return
        bodies = known
        keep(colours, JSONObject().put("bodies", JSONArray(known.map { (id, look) -> JSONObject().put("id", id).put("look", look.json()) })).toString())
    }

    private fun looks(from: JSONObject) = from.getJSONArray("bodies").objects().associate { it.getInt("id") to Look.read(it.getJSONObject("look")) }

    /** Shows that Chrome, here and in the game. */
    fun choose(id: Int) {
        if (choosing != null || id == player?.chrome?.id) return
        choosing = id
        notice = null
        scope.launch {
            take { hub.authorized("PUT", "me", JSONObject().put("chromeId", id)) }
            choosing = null
        }
    }

    fun signOut() {
        val old = hub
        scope.launch { old.leave() }
        hub = Hub(Wire(address))
        forget()
    }

    /** What the player should know before: their fingerprint opens a wallet of its own; they sign in with Apple. */
    class BeforeDeleting(val walletKey: Boolean, val apple: Boolean)

    suspend fun beforeDeleting() = hub.authorized("GET", "account").let { BeforeDeleting(it.getBoolean("walletKey"), it.getBoolean("apple")) }

    /** Deletes the account for good. True when the player must still cut the link with Apple themselves. */
    suspend fun delete(walletSaved: Boolean): Boolean {
        try {
            val bye = hub.authorized("DELETE", "account", JSONObject().put("device", hub.device).put("walletSaved", walletSaved))
            forget()
            return bye.getBoolean("appleByHand")
        } catch (e: Trouble.SignedOut) {
            forget()
            throw e
        }
    }

    private suspend fun take(ask: suspend () -> JSONObject) {
        val mine = era
        try {
            val said = ask()
            val next = Player.read(said)
            if (mine != era) return
            val brought = Unlocked.since(player, next)
            player = next
            // The app asks twice as it opens: the second answer leaves the good news up.
            if (notice != good) notice = null
            keep(cache, said.toString())
            announce(brought)
        } catch (e: Trouble.SignedOut) {
            if (mine != era) return
            forget()
            notice = words(e)
        } catch (e: Exception) {
            if (mine != era) return
            notice = if (e is IOException && player != null) "No connection. This is your Chrome as we last saw it." else words(e)
        }
    }

    private fun announce(brought: Unlocked) {
        val words = brought.words() ?: return
        fresh = fresh + brought.keys
        notice = words
        good = words
        scope.launch {
            delay(8_000)
            if (notice == words) notice = null
        }
    }

    private fun keep(file: File, text: String) = try {
        file.writeText(text)
    } catch (e: IOException) {
        Log.w("chrome", "${file.name} is not kept", e)
        Unit
    }

    private fun forget() {
        era += 1
        hub.resume(null)
        vault.write(DEVICE, null)
        cache.delete()
        colours.delete()
        player = null
        bodies = emptyMap()
        fresh = emptySet()
        notice = null
        signedIn = false
        news.forget()
    }

    internal fun words(e: Exception) = when (e) {
        is Trouble.Refused -> e.words
        is Trouble.SignedOut -> "You are signed out. Sign in again."
        is IOException -> "The Hub did not answer. Check your connection, then try again."
        else -> {
            Log.w("chrome", "the account", e)
            "Something went wrong. Try again."
        }
    }

    companion object {
        private const val DEVICE = "device"
        private const val ASK = "ask"
        private var one: HubAccount? = null
        fun of(context: Context) = one ?: HubAccount(context.applicationContext).also { one = it }
    }
}
