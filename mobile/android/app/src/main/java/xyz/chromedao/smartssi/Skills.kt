package xyz.chromedao.smartssi

import android.content.Intent
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.text.DateFormat
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.chromedao.smartssi.hub.HubAccount
import xyz.chromedao.smartssi.skills.MedalStage
import xyz.chromedao.smartssi.skills.Skill

internal val Dim = Color.White.copy(alpha = 0.6f)

/** The wall of medals: what the game taught the player. Touching one opens it. `room` is told when one is open. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MySkills(stage: MedalStage, account: HubAccount, asked: String?, room: (Boolean) -> Unit) {
    var open by remember { mutableStateOf<Skill?>(null) }
    val dp = LocalDensity.current.density
    val feel = LocalHapticFeedback.current
    val player = account.player
    LaunchedEffect(player?.skills, stage.lit) { for (skill in Skill.all) stage.light(skill.id, skill.learnt(player) != null) }
    // The game may have taught something since: the medal lights up under the player's eyes.
    LaunchedEffect(Unit) {
        account.refresh()
        stage.hide()
    }

    fun show(skill: Skill?) {
        open = skill
        room(skill != null)
        if (skill == null) stage.hide() else stage.show(skill.id)
    }
    LaunchedEffect(asked, stage.ready) {
        if (asked == null || !stage.ready) return@LaunchedEffect
        delay(1500)
        Skill.all.find { it.id == asked }?.let(::show)
    }
    BackHandler(open != null) { show(null) }
    val there by animateFloatAsState(if (stage.ready) 1f else 0f, tween(500), label = "medals")
    val words by animateFloatAsState(if (open == null) 1f else 0f, tween(if (open == null) 300 else 140), label = "wall")
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Pulled(account) {
            // The medals scroll with the page: they lie on the same sheet, under the words, and stay when these go.
            Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState(), open == null)) {
                var sheet by remember { mutableStateOf<LayoutCoordinates?>(null) }
                AndroidView({ (stage.parent as? ViewGroup)?.removeView(stage); stage }, Modifier.matchParentSize().clearAndSetSemantics {})
                if (there < 1) Box(Modifier.matchParentSize().graphicsLayer { alpha = 1 - there }.background(Color.Black))
                Column(Modifier.onGloballyPositioned {
                    sheet = it
                    stage.above = -it.positionInRoot().y / dp
                }.graphicsLayer { alpha = words }.then(if (open != null) Modifier.clearAndSetSemantics {} else Modifier).systemBarsPadding().padding(20.dp).padding(bottom = BAR)) {
                    Mono("CHROMES COMPANION", Green, 12)
                    // Side by side, or one under the other in large text.
                    FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
                        Mono("My Skills", Color.White, 32, Modifier.alignByBaseline().semantics { heading() }, bold = true, lines = 1)
                        if (player?.skills != null) Mono("${Skill.all.count { it.learnt(player) != null }} of ${Skill.all.size} learned", Dim, 13, Modifier.alignByBaseline(), lines = 1)
                    }
                    if (stage.failed) Text("The medals could not be drawn. Your skills still work.", Modifier.padding(top = 10.dp), Dim, 15.sp)
                    if (stage.measuring) Mono("${stage.fps} fps, lowest ${stage.lowest}", Color.White, 12)
                    Text(if (account.signedIn) "The game teaches you skills. Play to learn them." else "The game teaches you skills. Sign in on the Chromes tab to see yours.", Modifier.padding(top = 14.dp), Dim, 15.sp)
                    Column(Modifier.padding(top = 34.dp), Arrangement.spacedBy(34.dp)) {
                        for (skill in Skill.all) Slot(skill, skill.learnt(player) != null, open == null, {
                            sheet?.takeIf(LayoutCoordinates::isAttached)?.localPositionOf(it)?.let { at -> stage.place(skill.id, at.x / dp, at.y / dp, it.size.width / dp) }
                        }) {
                            feel.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            show(skill)
                        }
                    }
                }
            }
        }
        Dusk()
        AnimatedVisibility(open != null, enter = fadeIn(tween(280, 160)), exit = fadeOut(tween(140))) {
            // Its words stay while they fade.
            var last by remember { mutableStateOf(open) }
            open?.let { last = it }
            last?.let { SkillPage(it, stage, account) { show(null) } }
        }
    }
}

/** Pulled down, the page asks the game again. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Pulled(account: HubAccount, page: @Composable BoxScope.() -> Unit) {
    var asking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    PullToRefreshBox(asking, {
        asking = true
        scope.launch {
            account.refresh()?.join()
            // Long enough to be seen.
            delay(300)
            asking = false
        }
    }, Modifier.fillMaxSize(), content = page)
}

/** What scrolls away goes dark before it meets the clock. */
@Composable
internal fun BoxScope.Dusk() = Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
    Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(Color.Black))
    Spacer(Modifier.fillMaxWidth().height(14.dp).background(Brush.verticalGradient(listOf(Color.Black, Color.Transparent))))
}

/** The room of a medal, and beside it what it is for. */
@Composable
private fun Slot(skill: Skill, learnt: Boolean, enabled: Boolean, place: (LayoutCoordinates) -> Unit, touched: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(remember { MutableInteractionSource() }, null, enabled, role = Role.Button, onClick = touched), Arrangement.spacedBy(22.dp), Alignment.CenterVertically) {
        Spacer(Modifier.size(140.dp).onGloballyPositioned(place))
        Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
            Mono(if (learnt) "LEARNED" else "TO LEARN", if (learnt) Green else Dim, 11)
            Mono(skill.title(learnt), Color.White, 20, bold = true)
            Text(if (learnt) skill.done else skill.how, color = Dim, fontSize = 15.sp, lineHeight = 20.sp)
        }
    }

/** One medal, opened: it turns under the finger. */
@Composable
private fun SkillPage(skill: Skill, stage: MedalStage, account: HubAccount, close: () -> Unit) {
    val context = LocalContext.current
    val dp = LocalDensity.current.density
    val learnt = skill.learnt(account.player)
    val has = learnt != null
    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().padding(20.dp, 12.dp)) {
        val side: Dp = min(300.dp, maxHeight * 0.35f)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Round(Sign.BACK, "Back", Modifier.align(Alignment.Start), touched = close)
            Box(Modifier.fillMaxWidth().height(side).pointerInput(Unit) {
                val speed = VelocityTracker()
                detectDragGestures({ speed.resetTracking() }, { stage.letGo(speed.calculateVelocity().x / dp) }, { stage.letGo(0f) }) { now, by ->
                    now.consume()
                    speed.addPosition(now.uptimeMillis, now.position)
                    stage.drag(by.x / dp, by.y / dp)
                }
            }.onGloballyPositioned {
                val at = it.positionInRoot()
                stage.hero((at.x + it.size.width / 2) / dp, (at.y + it.size.height / 2) / dp, it.size.height / dp)
            }.semantics { contentDescription = "${skill.title(has)} medal, in 3D" })
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 20.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                Mono(skill.title(has), Color.White, 28, Modifier.padding(bottom = 18.dp).semantics { heading() }, bold = true, align = TextAlign.Center)
                Mono(if (has) "LEARNED IN THE GAME" else "HOW TO LEARN IT", Green, 12, Modifier.padding(bottom = 4.dp))
                Text(if (has) skill.done else skill.how, color = Color.White, fontSize = 17.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
                val small = if (learnt != null) learnt.at?.let(::day) else if (account.signedIn) "Play with the account you use here, and the medal lights up by itself."
                    else "Sign in on the Chromes tab, and play with the same account: the medal lights up by itself."
                if (small != null) Text(small, Modifier.padding(top = 10.dp), Dim, 13.sp, textAlign = TextAlign.Center)
            }
            if (!has) Big("PLAY THE HUB", false) { context.startActivity(Intent(Intent.ACTION_VIEW, account.home)) }
        }
    }
}

private fun day(at: String): String? = try { DateFormat.getDateInstance(DateFormat.LONG).format(Date.from(Instant.parse(at))) } catch (_: DateTimeParseException) { null }

/** A round button on the night of a page. */
@Composable
internal fun Round(sign: Sign, says: String, modifier: Modifier = Modifier, side: Dp = 48.dp, touched: () -> Unit) =
    Box(modifier.size(side).clip(CircleShape).background(Color(0xFF29292B)).clickable(role = Role.Button, onClick = touched).semantics { contentDescription = says }, Alignment.Center) { Glyph(sign, Color.White) }
