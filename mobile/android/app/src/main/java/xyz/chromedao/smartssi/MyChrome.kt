package xyz.chromedao.smartssi

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import java.nio.ByteBuffer
import kotlinx.coroutines.delay
import xyz.chromedao.smartssi.chrome.Accessory
import xyz.chromedao.smartssi.chrome.Backdrop
import xyz.chromedao.smartssi.chrome.ChromeStage
import xyz.chromedao.smartssi.chrome.Fitting
import xyz.chromedao.smartssi.chrome.Gear
import xyz.chromedao.smartssi.chrome.Scenery
import xyz.chromedao.smartssi.hub.HubAccount
import xyz.chromedao.smartssi.hub.Pictures

internal val Green = Color(0xFF00FF41)
internal val Ink = Color(0.05f, 0.06f, 0.09f)

/** The Chrome, alive and full screen, in the colours of the one the player holds; under it, all of theirs. `bar` is kept
 *  clear at its foot; `bright` is told when dark words are needed, `room` when the fitting room opens. */
@Composable
fun MyChrome(stage: ChromeStage, account: HubAccount, workshop: Workshop, front: Boolean, bar: Dp, bright: (Boolean) -> Unit, room: (Boolean) -> Unit) {
    val player = account.player
    // Trying accessories on, over what the Chrome wears.
    var fitting by remember { mutableStateOf(Fitting()) }
    var trying by remember { mutableStateOf(false) }
    // The creation on stage, in place of a Chrome held.
    var making by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf(false) }
    // The Chrome as it is, everywhere; or the blank one the player builds on.
    val own = if (making != null) fitting.base(account.bodies) else player?.chrome?.look
    val look = fitting.dress(own)
    val backdrop = remember(own?.backdrop) { Backdrop(own?.backdrop.orEmpty()) }

    /** One of the player's creations on stage, or their Chrome again. */
    fun show(creation: Creation?) {
        fitting = creation?.fitting?.only(account.owned, account.found) ?: Fitting()
        making = creation?.id
    }

    fun fit(open: Boolean) {
        val id = making
        if (!open) {
            account.seen()
            if (id == null) fitting = Fitting() else if (fitting.untouched) {
                workshop.remove(id)
                making = null
            } else stage.portrait { workshop.keep(id, it) }
        }
        trying = open
        room(open)
        stage.fitting = open
    }

    fun change(next: Fitting) {
        fitting = next
        making?.let { workshop.keep(it, next) }
    }
    val ink by animateColorAsState(if (backdrop.bright) Ink else Color.White, tween(400, 200), label = "ink")
    val accent by animateColorAsState(if (backdrop.plain) Green else (if (backdrop.bright) Ink else Color.White).copy(alpha = 0.7f), tween(400, 200), label = "accent")
    var measuring by remember { mutableStateOf(stage.measuring) }
    val title by animateFloatAsState(if (stage.close || trying) 0f else 1f, tween(250), label = "title")
    val curtain by animateFloatAsState(if (stage.ready) 0f else 1f, tween(500), label = "curtain")
    // The card of the Me page undresses it.
    var away by remember { mutableStateOf(false) }
    LaunchedEffect(look, front) {
        if (front) stage.wear(look, away)
        away = !front
    }
    LaunchedEffect(backdrop) { stage.stand(backdrop) }
    LaunchedEffect(fitting.gear, front) { if (front) stage.take(fitting.gear) }
    LaunchedEffect(account.signedIn) {
        if (account.signedIn) return@LaunchedEffect
        if (trying) fit(false)
        show(null)
    }
    BackHandler(front && trying) { fit(false) }
    // How much of the picture the words and the shelves cover.
    var high by remember { mutableIntStateOf(1) }
    var top by remember { mutableIntStateOf(0) }
    var foot by remember { mutableIntStateOf(0) }
    LaunchedEffect(high, top, foot) { stage.cover(top / high.toFloat(), foot / high.toFloat()) }
    val develop = stage.develop
    LaunchedEffect(develop, stage.ready, account.player != null) {
        if (develop == null || !stage.ready || account.player == null) return@LaunchedEffect
        if (develop == "build") show(workshop.add())
        fit(true)
        when (develop) {
            // On foot, wings, wheels, wings, on foot, with a hat half-way.
            "gears" -> for (gear in listOf(Gear.WINGSUIT, Gear.BICYCLE, Gear.WINGSUIT, null)) {
                delay(3000)
                fitting = fitting.copy(gear = gear)
                if (gear == Gear.BICYCLE) fitting = fitting.pick(Accessory.Slot.HEAD, Fitting.Pick.Wears("cap", "#ffffff"))
            }
            // One after the other.
            "all" -> for (one in Accessory.all) {
                fitting = Fitting(mapOf(one.slot to Fitting.Pick.Wears(one.model, one.colors.last().tint)))
                delay(1300)
            }
            else -> {
                Gear.entries.find { it.id == develop }?.let { fitting = fitting.copy(gear = it) }
                Accessory.named(develop)?.let { fitting = fitting.pick(it.slot, Fitting.Pick.Wears(it.model, it.colors.last().tint)) }
            }
        }
    }
    // The clock and the battery stay readable.
    val window = (LocalContext.current as ComponentActivity).window
    LaunchedEffect(backdrop.bright, front) {
        bright(backdrop.bright)
        WindowCompat.getInsetsController(window, window.decorView).run {
            isAppearanceLightStatusBars = front && backdrop.bright
            isAppearanceLightNavigationBars = front && backdrop.bright
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { high = maxOf(1, it.height) }) {
        AndroidView({ stage }, Modifier.fillMaxSize().semantics {
            contentDescription = "My Chrome, a living 3D character"
            customActions = listOf(
                CustomAccessibilityAction("Say hello") { stage.hello(); true },
                CustomAccessibilityAction("Tickle") { stage.tickle(); true },
            )
        })
        // The Chrome comes out of its own background.
        if (curtain > 0) Wall(backdrop, Modifier.fillMaxSize().graphicsLayer { alpha = curtain })
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(top = 20.dp, bottom = if (trying || bar == 0.dp) 20.dp else bar), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.padding(horizontal = 20.dp).onGloballyPositioned { at ->
                // Trying things on, only the clock is left above.
                top = at.positionInRoot().y.toInt() + if (trying) 0 else at.size.height
            }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f).graphicsLayer { alpha = title }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    // Hold the line to see how fast the phone draws (for testers).
                    Mono(if (making != null) "MADE BY YOU" else player?.chrome?.let { "CHROME #${it.id}" } ?: "CHROMES COMPANION", accent, 12, Modifier.pointerInput(Unit) {
                        detectTapGestures(onLongPress = { measuring = !measuring; stage.measuring = measuring })
                    })
                    Mono(player?.name ?: "My Chrome", ink, 32, bold = true, lines = 1)
                    // Until the player has found out.
                    AnimatedVisibility(stage.ready && !stage.played && !stage.calm, enter = fadeIn(tween(500)), exit = fadeOut(tween(500))) {
                        Mono("Tilt the phone. Tickle me.", ink.copy(alpha = 0.75f), 13)
                    }
                }
                if (account.signedIn) Column(Modifier, Arrangement.spacedBy(12.dp), Alignment.End) {
                    // What there is to try on is the player's own.
                    AnimatedVisibility(stage.ready && !trying && player != null, enter = fadeIn(), exit = fadeOut()) {
                        Row(Modifier.height(48.dp).clip(CircleShape).background(ink.copy(alpha = 0.1f)).clickable(role = Role.Button) { fit(true) }.padding(horizontal = 16.dp)
                            .semantics { contentDescription = if (making != null) "Edit your creation" else "Try accessories on" }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Glyph(if (making != null) Sign.SLIDERS else Sign.HANGER, ink, 18.dp)
                            Mono(if (making != null) "EDIT" else "TRY ON", ink, 13, Modifier.clearAndSetSemantics {}, bold = true)
                        }
                    }
                    AnimatedVisibility(!trying && making != null, enter = fadeIn(), exit = fadeOut()) { Knob(Sign.TRASH, "Delete your creation", ink) { removing = true } }
                }
            }
            if (stage.failed) Mono("Your Chrome could not be loaded. Close the app and open it again.", ink.copy(alpha = 0.75f), 16, Modifier.padding(horizontal = 20.dp))
            if (measuring) Mono("${stage.fps} fps, lowest ${stage.lowest}", ink.copy(alpha = 0.75f), 12, Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.weight(1f))
            Box(Modifier.onGloballyPositioned { foot = high - it.positionInRoot().y.toInt() }) {
                AnimatedContent(trying, transitionSpec = {
                    (fadeIn(tween(250)) + slideInVertically(tween(350)) { if (targetState) it / 2 else 0 }) togetherWith (fadeOut(tween(200)) + slideOutVertically(tween(300)) { if (targetState) 0 else it / 2 })
                }, contentAlignment = Alignment.BottomCenter, label = "room") { room ->
                    if (room) Column(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(12.dp)) {
                        Notice(account)
                        FittingRoom(account, fitting, ::change, own, backdrop.bright, making != null, if (develop == "garage" || Gear.entries.any { it.id == develop } || develop == "gears") Rack.GEAR else null, { stage.whole = it }) { fit(false) }
                    } else Foot(account, workshop, ink, if (backdrop.bright) Ink else Green, making, ::show) {
                        show(workshop.add())
                        fit(true)
                    }
                }
            }
        }
    }
    if (removing) Sure("Delete this creation?", "Your Chromes and their accessories stay yours.", "Delete", Color(0xFFFF6B60), { removing = false }) {
        making?.let(workshop::remove)
        show(null)
    }
}

@Composable
internal fun Mono(text: String, color: Color, size: Int, modifier: Modifier = Modifier, bold: Boolean = false, lines: Int = Int.MAX_VALUE, align: TextAlign? = null) =
    Text(text, modifier, color, size.sp, fontFamily = FontFamily.Monospace, fontWeight = if (bold) FontWeight.Bold else null, maxLines = lines, overflow = TextOverflow.Ellipsis, textAlign = align)

internal fun soft(backdrop: Backdrop): Bitmap {
    val pixels = ByteBuffer.allocateDirect(Scenery.SIDE * Scenery.SIDE * 4)
    Scenery.gradient(FloatArray(12) { backdrop.corner(it / 3, it % 3).toFloat() }, Scenery.SIDE, { pixels.put((it + 0.5f).toInt().toByte()) }) { pixels.put(-1) }
    pixels.flip()
    return Bitmap.createBitmap(Scenery.SIDE, Scenery.SIDE, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(pixels) }
}

/** The same soft background as behind the Chrome, before it is there. */
@Composable
internal fun Wall(backdrop: Backdrop, modifier: Modifier) {
    val picture = remember(backdrop) { soft(backdrop).asImageBitmap() }
    Canvas(modifier) {
        drawImage(picture, IntOffset.Zero, IntSize(picture.width, picture.height), dstSize = IntSize(size.width.toInt() + 1, size.height.toInt() + 1), filterQuality = FilterQuality.Low)
    }
}

/** A round button over the Chrome. */
@Composable
private fun Knob(sign: Sign, says: String, ink: Color, touched: () -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).background(ink.copy(alpha = 0.1f)).clickable(role = Role.Button, onClick = touched).semantics { contentDescription = says }, Alignment.Center) { Glyph(sign, ink) }

@Composable
private fun ColumnScope.Notice(account: HubAccount) {
    // Its words stay while it fades.
    var words by remember { mutableStateOf("") }
    account.notice?.let { words = it }
    AnimatedVisibility(account.notice != null, Modifier.align(Alignment.CenterHorizontally), enter = fadeIn(), exit = fadeOut()) {
        Text(words, Modifier.padding(horizontal = 20.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(14.dp, 9.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }, Color.White, 13.sp, textAlign = TextAlign.Center)
    }
}

/** Under the Chrome: signing in, or the Chromes the player can show. */
@Composable
private fun Foot(account: HubAccount, workshop: Workshop, ink: Color, ring: Color, making: String?, show: (Creation?) -> Unit, add: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Notice(account)
        val player = account.player
        if (!account.signedIn) {
            Big("SIGN IN TO MEET YOURS", account.signingIn, Modifier.padding(horizontal = 20.dp)) { account.signIn(context) }
        } else if (player != null) {
            if (player.chromes.isEmpty()) Mono("Your first Chrome will stand here.", ink.copy(alpha = 0.75f), 13, Modifier.padding(20.dp))
            Shelf(account, ink, ring, 20.dp, making, workshop, show, add)
        }
    }
}

/** The Chromes the player holds: touching one shows it, here and in the game. After them, those they built, and a
 *  blank one; without a workshop, only the Chromes held are here. */
@Composable
internal fun Shelf(account: HubAccount, ink: Color, ring: Color, inset: Dp, making: String? = null, workshop: Workshop? = null, show: (Creation?) -> Unit = {}, add: () -> Unit = {}) {
    val player = account.player ?: return
    val worn = if (making == null) account.choosing ?: player.chrome?.id else null
    val made = workshop?.made.orEmpty().filter { !it.fitting.untouched }
    val row = rememberLazyListState()
    val feel = LocalHapticFeedback.current
    val density = LocalDensity.current
    var there by remember { mutableStateOf(false) }
    // The one on stage is in sight, in the middle.
    LaunchedEffect(player.chromes.size, making) {
        val at = if (making == null) player.chromes.indexOfFirst { it.id == worn } else made.indexOfFirst { it.id == making }.let { if (it < 0) it else it + player.chromes.size }
        val off = with(density) { 30.dp.roundToPx() } - row.layoutInfo.viewportSize.width / 2
        if (at > 0 && !there) row.scrollToItem(at, off) else if (at >= 0 && making != null) row.animateScrollToItem(at, off)
        there = true
    }
    LazyRow(Modifier.fillMaxWidth(), row, PaddingValues(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
        items(player.chromes, { it.id }) { held ->
            Framed(held.id == worn, held.name, ink, ring, account.choosing == null, {
                if (held.id != worn) feel.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                if (making != null) show(null)
                account.choose(held.id)
            }) {
                Art(held.art)
                if (account.choosing == held.id) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.3f)))
                    CircularProgressIndicator(Modifier.size(24.dp), Color.White, 2.5.dp)
                }
            }
        }
        if (workshop == null) return@LazyRow
        itemsIndexed(made, { _, it -> it.id }) { i, one ->
            Framed(one.id == making, "Your creation ${i + 1}", ink, ring, account.choosing == null, {
                if (one.id != making) {
                    feel.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    show(one)
                }
            }) {
                Wall(remember(one.fitting.scene, account.bodies) { Backdrop(account.bodies[one.fitting.scene]?.backdrop.orEmpty()) }, Modifier.fillMaxSize())
                workshop.face(one.id)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
        }
        item("+") {
            Box(Modifier.size(60.dp).clip(RoundedCornerShape(12.dp)).background(ink.copy(alpha = 0.08f)).clickable(role = Role.Button, onClick = add)
                .drawBehind {
                    val pen = 1.5.dp.toPx()
                    drawRoundRect(ink.copy(alpha = 0.45f), Offset(pen / 2, pen / 2), Size(size.width - pen, size.height - pen), CornerRadius(12.dp.toPx() - pen / 2),
                        Stroke(pen, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
                }.semantics { contentDescription = "Build a Chrome" }, Alignment.Center) { Glyph(Sign.PLUS, ink, 22.dp) }
        }
    }
}

@Composable
private fun Framed(on: Boolean, says: String, ink: Color, ring: Color, enabled: Boolean, touched: () -> Unit, picture: @Composable BoxScope.() -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.size(60.dp).clip(shape).background(ink.copy(alpha = 0.08f)).clickable(enabled, role = Role.Button, onClick = touched)
        .semantics { contentDescription = says; selected = on }, Alignment.Center) {
        picture()
        Box(Modifier.fillMaxSize().border(if (on) 2.5.dp else 1.dp, if (on) ring else ink.copy(alpha = 0.2f), shape))
    }
}

@Composable
private fun Art(address: String) {
    val context = LocalContext.current
    var picture by remember(address) { mutableStateOf<ImageBitmap?>(Pictures.known(address)) }
    LaunchedEffect(address) { if (picture == null) picture = Pictures.load(context, address) }
    picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
}
