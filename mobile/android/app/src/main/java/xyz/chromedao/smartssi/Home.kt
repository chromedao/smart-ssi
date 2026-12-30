package xyz.chromedao.smartssi

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.chromedao.smartssi.chrome.ChromeStage
import xyz.chromedao.smartssi.film.Reel
import xyz.chromedao.smartssi.hub.HubAccount
import xyz.chromedao.smartssi.ring.RingReader
import xyz.chromedao.smartssi.ring.RingStage
import xyz.chromedao.smartssi.skills.MedalStage

/** The pages of the app, as the bar names them. */
enum class Tab(val title: String, val sign: Sign) { CHROMES("Chromes", Sign.FIGURE), RING("Ring", Sign.RING), SKILLS("Skills", Sign.SEAL), ME("Me", Sign.PERSON) }

/** Development: what `adb shell am start` asked a page to show. */
class Asked(val skill: String? = null, val me: String? = null, val lean: Float = 0f)

/** What the bar takes at the foot of a page, with the room above it. */
internal val BAR = 76.dp

/** Every page, and the bar to go from one to the other. `ring` and `medals` make their stages the first
 *  time they are needed. */
@Composable
fun Home(stage: ChromeStage, ring: () -> RingStage, medals: () -> MedalStage, reel: Reel, asked: Asked, account: HubAccount, workshop: Workshop, reader: RingReader, tab: Tab, go: (Tab) -> Unit) {
    val rings = account.rings
    // Shown once the Hub knows real Rings, or when one has just touched the phone.
    val known = account.player?.ring == true || rings.touches > 0
    // The Chrome stands in front of its picture's own background, often a light one.
    var bright by remember { mutableStateOf(false) }
    var trying by remember { mutableStateOf(false) }

    /** One medal alone, or the card held up. */
    var alone by remember { mutableStateOf(false) }
    LaunchedEffect(tab) { alone = false }
    var signed by remember { mutableStateOf(account.signedIn) }
    LaunchedEffect(account.signedIn) {
        if (signed != account.signedIn) rings.turn()
        signed = account.signedIn
    }
    LaunchedEffect(account.player?.ring, tab) { rings.refresh() }
    LaunchedEffect(known) { if (!known && tab == Tab.RING) go(Tab.CHROMES) }
    BackHandler(tab != Tab.CHROMES) { go(Tab.CHROMES) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // It stays as the player left it.
        Box(Modifier.shown(tab == Tab.CHROMES)) { MyChrome(stage, account, workshop, tab == Tab.CHROMES, BAR, { bright = it }) { trying = it } }
        val show = if (tab == Tab.RING) remember { ring() } else null
        if (show != null) MyRing(show, account, reader)
        if (tab == Tab.SKILLS) MySkills(remember { medals() }, account, asked.skill) { alone = it }
        if (tab == Tab.ME) MyMe(stage, account, workshop, reel, asked, go) { alone = it }
        AnimatedVisibility(if (show != null) !show.showing else !alone && !(trying && tab == Tab.CHROMES), Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(350)), exit = fadeOut(tween(250))) {
            Bar(tab, tab == Tab.CHROMES && bright, known, go)
        }
    }
}

/** Out of sight, out of reach, and not forgotten. */
private fun Modifier.shown(now: Boolean) = layout { page, room ->
    val made = page.measure(room)
    layout(made.width, made.height) { if (now) made.place(0, 0) }
}

@Composable
private fun Bar(tab: Tab, bright: Boolean, ring: Boolean, go: (Tab) -> Unit) {
    val ink by animateColorAsState(if (bright) Ink else Color.White, tween(400), label = "bar")
    val on by animateColorAsState(if (bright) Ink else Green, tween(400), label = "here")
    Row(Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp).height(60.dp).widthIn(max = 420.dp).fillMaxWidth().clip(CircleShape)
        // Pages scroll under it, not the Chrome.
        .background(if (tab == Tab.SKILLS || tab == Tab.ME) Color(0xF2191A1C) else ink.copy(alpha = 0.1f)).padding(4.dp).selectableGroup()) {
        for (one in Tab.entries) {
            if (one == Tab.RING && !ring) continue
            val here = one == tab
            Column(Modifier.weight(1f).fillMaxSize().clip(CircleShape).background(if (here) ink.copy(alpha = 0.14f) else Color.Transparent)
                .selectable(here, role = Role.Tab) { go(one) }, Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                Glyph(one.sign, if (here) on else ink, 22.dp)
                Text(one.title, color = if (here) on else ink, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}
