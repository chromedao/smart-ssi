package xyz.chromedao.smartssi

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.chromedao.smartssi.chrome.Backdrop
import xyz.chromedao.smartssi.chrome.ChromeStage
import xyz.chromedao.smartssi.film.Reel
import xyz.chromedao.smartssi.film.ReelPage
import xyz.chromedao.smartssi.hub.HubAccount
import xyz.chromedao.smartssi.skills.Skill

/** The player: their card, what they learnt, then every setting of the app. `room` is told when the card is alone. */
@Composable
fun MyMe(stage: ChromeStage, account: HubAccount, workshop: Workshop, reel: Reel, asked: Asked, go: (Tab) -> Unit, room: (Boolean) -> Unit) {
    val player = account.player
    val rings = account.rings
    val look = player?.chrome?.look
    val backdrop = remember(look?.backdrop) { Backdrop(look?.backdrop.orEmpty()) }
    val feel = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    /** The card alone, for someone else's eyes. */
    var showing by remember { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf<MePage?>(null) }
    var leaving by remember { mutableStateOf(false) }

    val medals = Skill.all.filter { it.learnt(player) != null }
    val made = workshop.made.count { !it.fitting.untouched }
    val caption = if (!account.signedIn) "NOT SIGNED IN" else if (player == null) "CHROMES" else player.chrome?.let { "CHROME #${it.id}" } ?: "NO CHROME YET"
    val name = if (account.signedIn) player?.name ?: "…" else "Your card"
    val figures = if (player == null) emptyList() else buildList {
        fun add(value: Int, one: String, some: String) = add(Figure(value, if (value == 1) one else some))
        add(player.chromes.size, "Chrome", "Chromes")
        add(medals.size, "skill", "skills")
        if (made > 0) add(made, "creation", "creations")
        player.best?.takeIf { it > 0 }?.let { add(it, "best score", "best score") }
    }

    fun hold(up: Boolean) {
        showing = up
        room(up)
        feel.performHapticFeedback(HapticFeedbackType.LongPress)
        if (up) stage.face()
    }
    // The Chrome held, as it is in the game: neither what is being tried on nor a creation.
    var dressed by remember { mutableStateOf(false) }
    LaunchedEffect(look) {
        stage.wear(look, !dressed)
        stage.take(null)
        dressed = true
    }
    LaunchedEffect(Unit) {
        account.refresh()
        rings.refresh()
    }
    LaunchedEffect(account.signedIn) {
        if (account.signedIn) return@LaunchedEffect
        if (showing) hold(false)
        // Their card goes with them.
        reel.forget()
    }
    DisposableEffect(Unit) { onDispose { reel.stop() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { reel.stop() }
    LaunchedEffect(reel.shown) { if (reel.shown != null) feel.performHapticFeedback(HapticFeedbackType.LongPress) }
    BackHandler(showing && reel.shown == null) { if (reel.progress != null) reel.stop() else hold(false) }

    val scroll = rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val glass = this
        Pulled(account) {
            BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) {
                val held = maxOf(360.dp, maxHeight - 275.dp)
                val tall by animateDpAsState(if (showing) held else min(410.dp, maxOf(284.dp, maxHeight - BAR - 330.dp)), swift(), label = "card")
                val top by animateDpAsState(if (showing) 56.dp else 20.dp, swift(), label = "top")
                val wide = maxWidth - 40.dp

                /** Held up, filmed, then ready to send. */
                fun film() {
                    val wait = !showing
                    if (wait) hold(true)
                    scope.launch {
                        scroll.animateScrollTo(0, tween(450))
                        if (wait) delay(600)
                        // Every phone films the same card: as tall as this one shows, up to a point.
                        if (showing) reel.make(Reel.Card(caption, name, figures, backdrop, medals.map { it.id }, wide.value, min(held, wide * 1.27f).value), stage, look)
                    }
                }
                LaunchedEffect(asked) {
                    val what = asked.me ?: return@LaunchedEffect
                    delay(4000)
                    if (what == "show") hold(true) else if (what == "film") film() else MePage.entries.find { it.name.equals(what, true) }?.let { page = it }
                }
                LaunchedEffect(showing) { if (showing) scroll.animateScrollTo(0, tween(450)) }
                Column(Modifier.fillMaxWidth().verticalScroll(scroll, !showing).padding(horizontal = 20.dp).padding(top = top, bottom = 24.dp + BAR)) {
                    AnimatedVisibility(!showing, enter = OPENS, exit = CLOSES) {
                        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                            Mono("CHROMES COMPANION", Green, 12)
                            Mono("Me", Color.White, 32, Modifier.semantics { heading() }, bold = true)
                        }
                    }
                    PlayerCard(stage, caption, name, figures, backdrop, tall, held, reel.progress == null, asked.lean)
                    if (stage.measuring) Mono("${stage.fps} fps, lowest ${stage.lowest}", Color.White, 12)
                    Earned(medals, !showing) { go(Tab.SKILLS) }
                    val notice = account.notice
                    if (notice != null && !showing) Note(notice)
                    Main(account, reel, showing, { hold(!showing) }, ::film)
                    if (reel.failed) Note("The video could not be made. Try again.")
                    AnimatedVisibility(!showing, enter = OPENS, exit = CLOSES) {
                        Column(Modifier.fillMaxWidth()) {
                            Worn(account) { go(Tab.RING) }
                            Rows(account, { page = it }) { leaving = true }
                        }
                    }
                }
            }
        }
        Dusk()
        AnimatedVisibility(reel.shown != null, Modifier.size(glass.maxWidth, glass.maxHeight), enter = fadeIn(tween(250)), exit = fadeOut(tween(200))) {
            var last by remember { mutableStateOf(reel.shown) }
            reel.shown?.let { last = it }
            last?.let { ReelPage(it) { reel.shown = null } }
        }
    }
    page?.let { MeSheet(it, account, workshop) { page = null } }
    if (leaving) Sure("Sign out of the Hub on this phone?", "The Chromes you built stay on this phone.", "Sign out", Alarm, { leaving = false }, account::signOut)
}

private fun <T> swift() = tween<T>(450, easing = FastOutSlowInEasing)
private val OPENS = fadeIn(tween(300, 150)) + expandVertically(swift())
private val CLOSES = fadeOut(tween(200)) + shrinkVertically(swift())

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(top = 14.dp).semantics { liveRegion = LiveRegionMode.Polite }, Color.White.copy(alpha = 0.85f), 13.sp)

/** The medals learnt, in small: they open the Skills page. */
@Composable
private fun Earned(medals: List<Skill>, enabled: Boolean, open: () -> Unit) {
    if (medals.isEmpty()) return
    val context = LocalContext.current
    Row(Modifier.padding(top = 18.dp).clickable(remember { MutableInteractionSource() }, null, enabled, onClick = open).clearAndSetSemantics {
        contentDescription = "My Skills: " + medals.joinToString { it.title(true) }
        role = Role.Button
        onClick { open(); true }
    }, Arrangement.spacedBy(10.dp)) {
        for (one in medals) {
            val picture = remember(one.id) { context.assets.open("medals/${one.id}.png").use { BitmapFactory.decodeStream(it) }.asImageBitmap() }
            Image(picture, null, Modifier.weight(1f, false).widthIn(max = 58.dp))
        }
    }
}

@Composable
private fun Main(account: HubAccount, reel: Reel, showing: Boolean, hold: () -> Unit, film: () -> Unit) {
    val context = LocalContext.current
    val progress = reel.progress
    if (!account.signedIn) Big("SIGN IN", account.signingIn, Modifier.padding(top = 18.dp)) { account.signIn(context) }
    else if (account.player != null) Row(Modifier.padding(top = 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        if (progress != null) {
            Box(Modifier.weight(1f).heightIn(min = 56.dp).clip(CircleShape).background(Color(0xFF29292B)), Alignment.Center) {
                Box(Modifier.align(Alignment.CenterStart).fillMaxWidth(progress).height(56.dp).background(Green.copy(alpha = 0.45f)))
                Mono("FILMING ${(progress * 100).roundToInt()}%", Color.White, 17, bold = true)
            }
            Round(Sign.CROSS, "Stop filming", side = 56.dp, touched = reel::stop)
        } else {
            Big(if (showing) "DONE" else "SHOW MY CARD", false, Modifier.weight(1f), act = hold)
            Round(Sign.SHARE, "Share my card as a video", side = 56.dp, touched = film)
        }
    }
}

/** The real Ring of the player, if they have one. */
@Composable
private fun Worn(account: HubAccount, open: () -> Unit) {
    val rings = account.rings
    val ring = rings.ring ?: return
    val awake = !ring.blocked && rings.lit(ring)
    Row(Modifier.padding(top = 18.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
        rings.shown = ring.number
        open()
    }.padding(end = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Canvas(Modifier.padding(start = 4.dp).size(30.dp)) {
            if (awake) drawCircle(Brush.radialGradient(0.55f to Green.copy(alpha = 0.6f), 1f to Color.Transparent, radius = 22.dp.toPx()), 22.dp.toPx())
            drawCircle(Color.Black, 10.dp.toPx())
            drawCircle(Brush.sweepGradient(listOf(Color.White, Color.Gray, Color(0xFF333333), Color.White, Color.Gray, Color.White)), 12.5.dp.toPx(), style = Stroke(5.dp.toPx()))
        }
        Column {
            Mono("Ring #${ring.number}", Color.White, 15, bold = true)
            Text(if (ring.blocked) "Blocked" else if (awake) "Awake today" else "Asleep", color = if (awake) Green else Dim, fontSize = 13.sp)
        }
    }
}

// MARK: Settings

@Composable
private fun Rows(account: HubAccount, open: (MePage) -> Unit, leave: () -> Unit) {
    val context = LocalContext.current
    Section("SETTINGS") {
        if (account.rings(context)) {
            Line(Sign.BELL, "Notifications", "What may ring this phone") { open(MePage.NEWS) }
            Hair(54)
        }
        Line(Sign.HAND, "Privacy", "What we see, and what we never see") { open(MePage.PRIVACY) }
    }
    Section("YOUR PHONE") { Line(Sign.PHONE, "A new phone?", "How to find everything again") { open(MePage.PHONE) } }
    Section("CHROMES") { Line(Sign.TALK, "Discord", "Ask, or just say hello", end = Sign.AWAY) { context.startActivity(Intent(Intent.ACTION_VIEW, Discord)) } }
    if (account.signedIn) Section("ACCOUNT") {
        Line(Sign.DOOR, "Sign out", "The Chromes you built stay on this phone", end = null, act = leave)
        Hair(54)
        Line(Sign.TRASH, "Delete my account", null, Alarm) { open(MePage.DELETE) }
    }
    Mono("Chromes ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", Dim, 11, Modifier.fillMaxWidth().padding(top = 30.dp), align = TextAlign.Center)
}

@Composable
private fun Section(title: String, rows: @Composable ColumnScope.() -> Unit) = Column(Modifier.padding(top = 30.dp), Arrangement.spacedBy(10.dp)) {
    Mono(title, Green, 12, Modifier.padding(start = 4.dp).semantics { heading() })
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color(0xFF171717)), content = rows)
}

@Composable
private fun Line(sign: Sign, label: String, under: String?, tint: Color = Color.White, end: Sign? = Sign.MORE, act: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = act).heightIn(min = 60.dp).padding(16.dp, 11.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(Modifier.size(24.dp), Alignment.Center) { Glyph(sign, if (tint == Color.White) Green else tint, 22.dp) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(label, color = tint, fontSize = 17.sp)
            if (under != null) Text(under, color = Dim, fontSize = 13.sp)
        }
        if (end != null) Glyph(end, Color.White.copy(alpha = 0.35f), 15.dp)
    }
