package xyz.chromedao.smartssi

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import android.view.ViewGroup
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import xyz.chromedao.smartssi.hub.HubAccount
import xyz.chromedao.smartssi.ring.RealRing
import xyz.chromedao.smartssi.ring.RingReader
import xyz.chromedao.smartssi.ring.RingStage
import xyz.chromedao.smartssi.ring.Rings

private val Sheet = Color(0xFF1B1C20)
internal val Alarm = Color(0xFFFF6B60)

/** The player's real Ring: hold it to the phone and it wakes, once a day. */
@Composable
fun MyRing(stage: RingStage, account: HubAccount, reader: RingReader) {
    val rings = account.rings
    val ring = rings.ring
    var losing by remember { mutableStateOf(false) }
    var giving by remember { mutableStateOf(false) }
    // A show for each contact, and never twice for the same one, wherever the player has been meanwhile.
    var celebrated by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(ring, ring?.let(rings::lit)) {
        stage.light = if (ring == null || ring.blocked) RingStage.Light.OFF else if (rings.lit(ring)) RingStage.Light.AWAKE else RingStage.Light.ASLEEP
        stage.tapped = { if (ring != null && !ring.blocked && rings.lit(ring)) stage.connect() }
    }
    LaunchedEffect(rings.connected, stage.ready, rings.asking) {
        if (rings.connected <= celebrated || !stage.ready || rings.asking) return@LaunchedEffect
        delay(450)
        celebrated = rings.connected
        stage.connect()
    }
    val there by animateFloatAsState(if (stage.ready) if (ring?.blocked == true) 0.45f else 1f else 0f, tween(500), label = "stage")
    // Its words would be written on the metal.
    val hidden = stage.showing || stage.near
    val words by animateFloatAsState(if (hidden) 0f else 1f, tween(if (stage.near) 250 else 450), label = "words")
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ (stage.parent as? ViewGroup)?.removeView(stage); stage }, Modifier.fillMaxSize().semantics {
            contentDescription = "The Chrome Ring, in 3D. Drag to turn it any way, pinch to look closer."
        })
        if (there < 1) Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1 - there }.background(Color.Black))
        if (stage.measuring) Mono("${stage.fps} fps, lowest ${stage.lowest}", Color.White, 12, Modifier.align(Alignment.CenterEnd).padding(20.dp))
        if (words > 0) Column(Modifier.fillMaxSize().graphicsLayer { alpha = words }.systemBarsPadding().padding(20.dp).padding(bottom = BAR - 12.dp), Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                    Mono("THE CHROME RING", Green, 12)
                    Mono(ring?.let { "Ring #${it.number}" } ?: "My Ring", Color.White, 32, bold = true, lines = 1)
                }
                if (ring != null) Options(ring, !rings.busy && !hidden, rings, { giving = true }) { losing = true }
            }
            rings.all?.takeIf { it.size > 1 }?.let { all ->
                Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    for (one in all) {
                        val on = one.number == ring?.number
                        Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).background(if (on) Green else Color.White.copy(alpha = 0.1f))
                            .selectable(on, !hidden, Role.Tab) { rings.shown = one.number }.padding(horizontal = 16.dp), Alignment.Center) { Mono("#${one.number}", if (on) Color.Black else Color.White, 15) }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Foot(stage, account, reader, ring)
        }
    }
    if (rings.asking) LinkRing(rings)
    rings.parting?.let { PartingCode(it) { rings.parting = null } }
    if (losing && ring != null) Sure("Block Ring #${ring.number}?", "It stops waking, and nobody can take it. You can unblock it when you find it.", "Block it", Alarm, { losing = false }) { rings.decide(Rings.Decision.BLOCK) }
    if (giving && ring != null) Sure("Give Ring #${ring.number} away?", "You get a code to hand over with it. The Ring stays yours until someone uses that code.", "Make a code", Green, { giving = false }) { rings.decide(Rings.Decision.GIVE) }
}

@Composable
private fun Options(ring: RealRing, enabled: Boolean, rings: Rings, give: () -> Unit, lose: () -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f)).clickable(enabled, role = Role.Button) { open = true }
        .semantics { contentDescription = "Ring options" }, Alignment.Center) { Glyph(Sign.DOTS, Color.White) }
    DropdownMenu(open, { open = false }, containerColor = Sheet) {
        @Composable
        fun item(says: String, color: Color = Color.White, act: () -> Unit) = DropdownMenuItem({ Text(says, color = color, fontSize = 16.sp) }, { open = false; act() })
        if (ring.blocked) item("I found it: unblock") { rings.decide(Rings.Decision.UNBLOCK) } else {
            if (ring.giving) {
                item("Keep it after all") { rings.decide(Rings.Decision.KEEP) }
                item("Make another code", act = give)
            } else item("Give it away", act = give)
            item("I lost it: block", Alarm, lose)
        }
    }
}

@Composable
private fun Foot(stage: RingStage, account: HubAccount, reader: RingReader, ring: RealRing?) {
    val context = LocalContext.current
    val rings = account.rings
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        if (stage.failed) Line("The Ring could not be drawn. It still works.")
        AnimatedContent(rings.notice ?: words(account, reader, ring), transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(250)) }, label = "line") { if (it != null) Line(it) }
        // The phone listens for as long as the app is open: there is nothing to press for that.
        if (!account.signedIn) Big("SIGN IN", account.signingIn) { account.signIn(context) }
        else if (rings.busy) CircularProgressIndicator(Modifier.size(24.dp), Color.White, 2.5.dp)
        else if (reader.state == RingReader.State.OFF && ring?.blocked != true) Big("TURN NFC ON", false) {
            try { context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) } catch (_: ActivityNotFoundException) { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
    }
}

private fun words(account: HubAccount, reader: RingReader, ring: RealRing?): String? {
    val hold = when (reader.state) {
        RingReader.State.ON -> "Hold it to the back of your phone"
        RingReader.State.OFF -> "Turn NFC on, then hold it to the back of your phone"
        RingReader.State.NONE -> null
    }
    if (ring == null) {
        if (!account.signedIn || account.rings.all == null) return null
        return if (hold == null) NO_CHIP else hold.replace(" it ", " your Ring ") + ". Have the code from its box ready."
    }
    if (ring.blocked) return "Blocked. It wakes for nobody."
    if (ring.giving) return "Waiting for its next owner. It is still yours."
    if (!account.rings.lit(ring)) return "Asleep. " + (hold?.plus(" to wake it.") ?: NO_CHIP)
    return "Connected. ${if (ring.days == 1) "1 day" else "${ring.days} days"} awake."
}

private const val NO_CHIP = "This phone has no NFC: it cannot read a Ring."

@Composable
private fun Line(text: String) = Mono(text, Color.White.copy(alpha = 0.85f), 16, Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, align = TextAlign.Center)

/** The one thing to do on a page. */
@Composable
internal fun Big(title: String, busy: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, act: () -> Unit) =
    Box(modifier.fillMaxWidth().heightIn(min = 56.dp).clip(CircleShape).background(if (enabled) Green else Green.copy(alpha = 0.3f)).clickable(enabled && !busy, role = Role.Button, onClick = act), Alignment.Center) {
        Mono(title, if (busy) Color.Transparent else Color.Black, 17, Modifier.padding(16.dp), bold = true, align = TextAlign.Center)
        if (busy) CircularProgressIndicator(Modifier.size(24.dp), Color.Black, 2.5.dp)
    }

@Composable
internal fun Sure(title: String, text: String, yes: String, color: Color, close: () -> Unit, act: () -> Unit) =
    AlertDialog(close, containerColor = Sheet, titleContentColor = Color.White, textContentColor = Color.White.copy(alpha = 0.75f), title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton({ close(); act() }) { Text(yes, color = color, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(close) { Text("Cancel", color = Color.White) } })

/** A free Ring asks for the code of its box. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LinkRing(rings: Rings) {
    var code by remember { mutableStateOf("") }
    val typing = remember { FocusRequester() }
    val ready = code.count(Char::isLetterOrDigit) == 10
    ModalBottomSheet({ rings.notice = null; rings.asking = false }, sheetState = rememberModalBottomSheetState(true), containerColor = Sheet, contentColor = Color.White, dragHandle = null) {
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(24.dp), Arrangement.spacedBy(16.dp)) {
            Mono("This Ring is genuine", Color.White, 22, bold = true)
            OutlinedTextField(code, { code = it.uppercase() }, Modifier.fillMaxWidth().focusRequester(typing), label = { Text("The code that came with it") }, placeholder = { Text("ABCDE-FGH23") },
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 22.sp), singleLine = true, isError = rings.notice != null,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { if (ready) rings.link(code) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, errorTextColor = Color.White, cursorColor = Green, focusedBorderColor = Green, focusedLabelColor = Green,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.4f), unfocusedLabelColor = Color.White.copy(alpha = 0.7f), focusedPlaceholderColor = Color.White.copy(alpha = 0.35f), errorBorderColor = Alarm, errorLabelColor = Alarm))
            Text(rings.notice ?: "It is on the card in the box. If someone gave you this Ring, ask them for the code.", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                if (rings.notice != null) Alarm else Color.White.copy(alpha = 0.7f), 14.sp)
            Big("MAKE IT MINE", rings.busy, enabled = ready) { rings.link(code) }
        }
        LaunchedEffect(Unit) { typing.requestFocus() }
    }
}

/** The code to hand over with a Ring. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PartingCode(parting: Rings.Parting, close: () -> Unit) {
    val context = LocalContext.current
    // It shows once: nobody loses it by touching beside it.
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(true), containerColor = Sheet, contentColor = Color.White, dragHandle = null) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
            Mono("The code for its next owner", Color.White, 20, bold = true, align = TextAlign.Center)
            SelectionContainer { Mono(parting.code, Green, 32, Modifier.semantics { contentDescription = parting.code.toList().joinToString(" ") }, bold = true) }
            Text("Give it with Ring #${parting.number}, only to its next owner. It shows once. The Ring stays yours until the code is used, and you can change your mind before that.",
                color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp, textAlign = TextAlign.Center)
            Big("SEND THE CODE", false) { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, parting.code), null)) }
            TextButton(close) { Mono("DONE", Color.White, 15, bold = true) }
        }
    }
}
