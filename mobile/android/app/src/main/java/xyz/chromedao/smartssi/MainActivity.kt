package xyz.chromedao.smartssi

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color.TRANSPARENT
import android.nfc.NfcAdapter
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import xyz.chromedao.smartssi.chrome.Accessory
import xyz.chromedao.smartssi.chrome.ChromeStage
import xyz.chromedao.smartssi.chrome.Machine
import xyz.chromedao.smartssi.film.Reel
import xyz.chromedao.smartssi.hub.HubAccount
import xyz.chromedao.smartssi.hub.PhoneBell
import xyz.chromedao.smartssi.ring.RingReader
import xyz.chromedao.smartssi.ring.RingStage
import xyz.chromedao.smartssi.skills.MedalStage

class MainActivity : ComponentActivity() {
    private lateinit var machine: Machine
    private lateinit var stage: ChromeStage
    private lateinit var account: HubAccount
    private lateinit var reader: RingReader

    /** Made the first time its page opens. */
    private var ring: RingStage? = null
    private var medals: MedalStage? = null
    private var asked by mutableStateOf(Asked())
    private var tab by mutableStateOf(Tab.CHROMES)
    private var front = false

    /** Always black, whatever the phone prefers: its clock stays white over every page and sheet. */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        applyOverrideConfiguration(Configuration().apply { uiMode = Configuration.UI_MODE_NIGHT_YES })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(TRANSPARENT), SystemBarStyle.dark(TRANSPARENT))
        super.onCreate(savedInstanceState)
        if (Accessory.all.isEmpty()) Accessory.fill(assets.open("traits/fitting.json").use { it.readBytes() }.decodeToString())
        PhoneBell.open(this)
        account = HubAccount.of(this)
        val workshop = Workshop(this)
        val reel = Reel(this)
        machine = Machine()
        stage = ChromeStage(this, machine)
        // During its show, a Ring that is still there is not read again.
        reader = RingReader(this) { if (ring?.showing != true) meet(it) }
        setContent { Home(stage, { ring ?: RingStage(this, machine).also { ring = it; turn() } }, {
            medals ?: MedalStage(this, machine).also { medals = it; turn() }
        }, reel, asked, account, workshop, reader, tab, ::go) }
        // The answer or the Ring that opened the app counts once, not each time the app comes back.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) read(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }

    override fun onResume() {
        super.onResume()
        front = true
        turn()
        reader.start()
        account.back()
        account.news.look()
        account.refresh()
        account.rings.refresh()
    }

    override fun onPause() {
        reader.stop()
        front = false
        turn()
        super.onPause()
    }

    override fun onDestroy() {
        ring?.destroy()
        medals?.destroy()
        stage.destroy()
        machine.destroy()
        super.onDestroy()
    }

    private fun go(to: Tab) {
        tab = to
        turn()
    }

    /** Only the page in front lives. */
    private fun turn() {
        val calm = !ValueAnimator.areAnimatorsEnabled()
        stage.calm = calm
        ring?.calm = calm
        medals?.calm = calm
        // Not GONE: out of sight, Compose would leave it without a size when it comes back.
        stage.visibility = if (tab == Tab.CHROMES) View.VISIBLE else View.INVISIBLE
        // On the player's card it is on the Me page.
        stage.wake(front && (tab == Tab.CHROMES || tab == Tab.ME))
        ring?.wake(front && tab == Tab.RING)
        medals?.wake(front && tab == Tab.SKILLS)
    }

    /** Something with a chip touched the phone. */
    private fun meet(link: String?) {
        if (!account.rings.meet(link)) return
        go(Tab.RING)
        ring?.touched()
    }

    private fun read(intent: Intent) {
        val data = intent.data
        // A Ring held to the phone while the app is closed: Android opens its link here. Otherwise the answer of the
        // sign-in page, through SignedInActivity.
        if (intent.action == NfcAdapter.ACTION_NDEF_DISCOVERED || intent.action == Intent.ACTION_VIEW) meet(data?.toString()) else data?.let(account::finish)
        if (!BuildConfig.DEBUG) return
        // Without Google: an address to tell the Hub; or a notification, as it rings with the app open.
        intent.getStringExtra("phone")?.let { PhoneBell.pretend = it }
        intent.getStringExtra("news")?.let { PhoneBell.ring(this, it, "While the ranking can still change", "test") }
        intent.getStringExtra("hub")?.let { account.develop(it, intent.getStringExtra("device")) }
        if (intent.hasExtra("fps")) {
            stage.measuring = true
            ring?.measuring = true
            medals?.measuring = true
        }
        // A contact without a Ring: its link (scripts/make-ring.mjs in the Hub writes one); or a Ring without the Hub.
        intent.getStringExtra("ring")?.let(::meet)
        intent.getStringExtra("rings")?.let {
            account.rings.develop(it)
            go(Tab.RING)
        }
        ring?.stopped = intent.getFloatExtra("ringAt", -1f)
        // A page: "skills", "me"; a medal open on it; the card as "show", "film", "news", "privacy", "phone" or "delete".
        intent.getStringExtra("tab")?.let { name -> Tab.entries.find { it.name.equals(name, true) } }?.let(::go)
        asked = Asked(intent.getStringExtra("skill"), intent.getStringExtra("me"), intent.getFloatExtra("lean", 0f))
        // The fitting room, with something on: a model, "garage", "wingsuit", "bicycle", "gears", "all" or "build".
        intent.getStringExtra("fit")?.let { stage.develop = it }
        stage.crank = intent.getFloatExtra("crank", -1f)
        if (listOf("act", "near", "spin", "wear").any(intent::hasExtra)) {
            stage.act(intent.getStringExtra("act"), intent.getFloatExtra("near", 0f), intent.getFloatExtra("spin", 0f), intent.getStringExtra("wear"))
        }
    }
}
