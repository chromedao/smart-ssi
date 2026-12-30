package xyz.chromedao.smartssi

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.chromedao.smartssi.chrome.Accessory
import xyz.chromedao.smartssi.chrome.Backdrop
import xyz.chromedao.smartssi.chrome.Fitting
import xyz.chromedao.smartssi.chrome.Gear
import xyz.chromedao.smartssi.hub.HubAccount
import xyz.chromedao.smartssi.hub.Look

/** What there is to try on, under the Chrome: the same shelves as iOS's FittingRoom. */
enum class Rack(val title: String) { BODY("Body"), HEAD("Head"), FACE("Face"), SCENE("Scene"), GEAR("Gear"), CHROME("Chrome") }

@Composable
fun FittingRoom(
    account: HubAccount,
    fitting: Fitting,
    change: (Fitting) -> Unit,
    /** The Chrome's own look; null for the graphite one. */
    own: Look?,
    bright: Boolean,
    /** From a blank Chrome, rather than on one of theirs. */
    building: Boolean,
    first: Rack?,
    /** The Chrome is to be seen from head to toe. */
    seeWhole: (Boolean) -> Unit,
    close: () -> Unit,
) {
    val ink = if (bright) Ink else Color.White
    val ring = if (bright) Ink else Green
    var chosen by remember { mutableStateOf(first) }
    // Equipment still to find, just touched: the line says where to look.
    var wished by remember { mutableStateOf<Gear?>(null) }
    val rack = chosen ?: if (building) Rack.BODY else Rack.HEAD
    val chromes = account.player?.chromes.orEmpty()
    val racks = if (building) listOf(Rack.BODY, Rack.HEAD, Rack.FACE, Rack.SCENE, Rack.GEAR)
    else listOf(Rack.HEAD, Rack.FACE, Rack.GEAR) + if (chromes.size > 1) listOf(Rack.CHROME) else emptyList()
    val whole = rack == Rack.BODY || rack == Rack.SCENE || rack == Rack.GEAR || rack == Rack.CHROME && fitting.gear != null
    LaunchedEffect(whole) { seeWhole(whole) }
    val feel = LocalHapticFeedback.current
    fun set(next: Fitting) {
        if (next == fitting) return
        feel.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        change(next)
    }
    // What the player's Chromes unlock, in the colours they have it.
    val mine = account.owned
    val owned = remember(mine) {
        Accessory.all.mapNotNull { one -> one.colors.filter { Look.key(one.model, it.tint) in mine }.takeIf { it.isNotEmpty() }?.let { one.copy(colors = it) } }
    }
    val slot = if (rack == Rack.FACE) Accessory.Slot.FACE else Accessory.Slot.HEAD

    val shape = RoundedCornerShape(28.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(if (bright) Color.White.copy(alpha = 0.88f) else Color(0xFF17181C).copy(alpha = 0.88f))
            .border(1.dp, ink.copy(alpha = 0.1f), shape)
            // Between two buttons, a finger does not reach the Chrome.
            .clickable(remember { MutableInteractionSource() }, null) {}.clearSelection().padding(vertical = 14.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            BoxWithConstraints(Modifier.weight(1f)) {
                // Smaller on a narrow phone, rather than cut.
                val letters = racks.sumOf { it.title.length }
                val text = (maxWidth.value / (letters * 0.62f + racks.size * 1.1f)).coerceIn(10f, 15f)
                val side = ((maxWidth.value - letters * text * 0.62f * LocalDensity.current.fontScale) / racks.size / 2 - 1).coerceIn(3f, 11f)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (one in racks) {
                        val on = one == rack
                        Box(Modifier.height(48.dp).clip(CircleShape).clickable(role = Role.Tab) { chosen = one; wished = null }.semantics { selected = on }, Alignment.Center) {
                            Box(Modifier.clip(CircleShape).background(if (on) ink.copy(alpha = 0.13f) else Color.Transparent).height(34.dp).padding(horizontal = side.dp), Alignment.Center) {
                                Mono(one.title, ink.copy(alpha = if (on) 1f else 0.65f), text.toInt(), bold = on, lines = 1)
                            }
                        }
                    }
                }
            }
            if (!fitting.untouched) Round(Sign.UNDO, if (building) "Start again" else "Back to what it wears", ink) { set(Fitting()) }
            // The tabs stay where they are when it comes.
            else Spacer(Modifier.width(46.dp))
            Round(if (building) Sign.CHECK else Sign.CROSS, if (building) "Done" else "Close the fitting room", ink, close)
        }
        key(rack) {
            when (rack) {
                Rack.CHROME -> {
                    Line("Try it on another of yours.", ink)
                    Box(Modifier.height(68.dp), Alignment.Center) { Shelf(account, ink, ring, 14.dp) }
                }
                Rack.BODY -> {
                    Line(from(fitting.body) ?: "Raw graphite", ink)
                    Colours(account, fitting.body, "Raw graphite", ink, ring, { set(fitting.copy(body = it)) }) { Bust(it ?: Look.graphite) }
                }
                Rack.SCENE -> {
                    Line(from(fitting.scene) ?: "In the dark", ink)
                    Colours(account, fitting.scene, "In the dark", ink, ring, { set(fitting.copy(scene = it)) }) {
                        Wall(Backdrop(it?.backdrop.orEmpty()), Modifier.fillMaxSize().padding(6.dp).clip(RoundedCornerShape(11.dp)))
                    }
                }
                Rack.GEAR -> {
                    Line(wished?.clue ?: fitting.gear?.let { "${it.title}, from the game" } ?: "What you find in the Hub comes here.", ink)
                    Row(Modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp)) {
                        Tile(fitting.gear == null, "On foot", ink, ring, { wished = null; set(fitting.copy(gear = null)) }) { Glyph(Sign.NOTHING, ink.copy(alpha = 0.6f), 26.dp) }
                        for (gear in Gear.entries) {
                            if (gear in account.found) Tile(fitting.gear == gear, gear.title, ink, ring, { wished = null; set(fitting.copy(gear = gear)) }) {
                                Packed(gear.picture, null)
                                if (gear.id in account.fresh) Dot(ring)
                            } else Tile(false, if (gear.secret) "Still to find" else "${gear.title}, still to find", ink, ring, {
                                wished = gear
                                feel.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }) {
                                // The shape of it in the dark; a secret one shows nothing of itself.
                                if (gear.secret) Mono("?", ink.copy(alpha = 0.6f), 24, bold = true) else {
                                    Packed(gear.picture, ink.copy(alpha = 0.3f))
                                    Glyph(Sign.LOCK, ink.copy(alpha = 0.85f), 16.dp)
                                }
                            }
                        }
                    }
                }
                Rack.HEAD, Rack.FACE -> {
                    val worn = fitting.worn(slot, own)
                    Worn(worn, own, owned, slot, ink, ring) { set(fitting.pick(slot, it)) }
                    val some = owned.filter { it.slot == slot }
                    val row = rememberLazyListState()
                    val half = with(LocalDensity.current) { 34.dp.roundToPx() }
                    LaunchedEffect(Unit) {
                        val at = some.indexOfFirst { it.model == worn?.model }
                        if (at >= 0) row.scrollToItem(at + 1, half - row.layoutInfo.viewportSize.width / 2)
                    }
                    LazyRow(Modifier.fillMaxWidth().height(68.dp), row, PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        item("") {
                            Tile(worn == null, "Nothing", ink, ring, { if (worn != null) set(fitting.pick(slot, Fitting.Pick.Bare)) }) { Glyph(Sign.NOTHING, ink.copy(alpha = 0.6f), 26.dp) }
                        }
                        items(some, { it.model }) { one ->
                            val on = worn?.model == one.model
                            Tile(on, (one.colors.find { on && it.tint == worn?.tint } ?: one.colors.first()).name, ink, ring, {
                                // Its own comes back in its own colour.
                                if (!on) set(fitting.pick(slot, if (Fitting.own(slot, own)?.model == one.model) null else Fitting.Pick.Wears(one.model, one.colors.first().tint)))
                            }) {
                                // In the colour worn, or the first of theirs.
                                Packed(one.picture(if (on) worn?.tint else null), null)
                                if (one.colors.any { Look.key(one.model, it.tint) in account.fresh }) Dot(ring)
                            }
                        }
                        if (some.isEmpty()) item { Text("Each Chrome you hold\nunlocks what it wears.", Modifier.padding(start = 6.dp), ink.copy(alpha = 0.7f), 13.sp, lineHeight = 17.sp) }
                    }
                }
            }
        }
    }
}

/** The surface takes the touches; it is not a button. */
private fun Modifier.clearSelection() = semantics(mergeDescendants = false) {}

private fun from(id: Int?) = id?.let { "From Chrome #$it" }

@Composable
private fun Line(says: String, ink: Color) = Box(Modifier.padding(horizontal = 14.dp).heightIn(min = 36.dp), Alignment.CenterStart) {
    Text(says, color = ink.copy(alpha = 0.8f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** What is worn, and the colours it comes in. A single-colour Chrome keeps everything in its own hue. */
@Composable
private fun Worn(worn: Fitting.Pick.Wears?, own: Look?, owned: List<Accessory>, slot: Accessory.Slot, ink: Color, ring: Color, wear: (Fitting.Pick) -> Unit) {
    val names = worn?.let { Accessory.named(it.model) }?.colors.orEmpty()
    val says = when {
        worn == null -> if (slot == Accessory.Slot.HEAD) "Nothing on its head" else "Nothing on its face"
        // Without its colours, the plainest of its names.
        own?.mono != null -> names.minByOrNull { it.name.length }?.name.orEmpty()
        else -> (names.find { it.tint == worn.tint } ?: names.firstOrNull())?.name.orEmpty()
    }
    val hues = owned.find { it.model == worn?.model }?.colors.orEmpty()
    Row(Modifier.padding(start = 14.dp, end = 10.dp).height(36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(says, Modifier.weight(1f), ink.copy(alpha = 0.8f), 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(8.dp))
        if (worn != null && own?.mono != null) Text("In its own colour", Modifier.padding(end = 4.dp), ink.copy(alpha = 0.6f), 13.sp)
        else if (worn != null && hues.size > 1) for (hue in hues) {
            val on = hue.tint == worn.tint
            Box(Modifier.size(28.dp, 36.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.RadioButton) { if (!on) wear(Fitting.Pick.Wears(worn.model, hue.tint)) }
                .semantics { contentDescription = hue.name; selected = on }, Alignment.Center) {
                if (on) Box(Modifier.size(25.dp).border(2.dp, ring, CircleShape))
                Box(Modifier.size(18.dp).background(paint(hue.tint), CircleShape).border(1.dp, ink.copy(alpha = 0.35f), CircleShape))
            }
        }
    }
}

/** The colours of the player's own Chromes, after the blank. */
@Composable
private fun Colours(account: HubAccount, now: Int?, blank: String, ink: Color, ring: Color, set: (Int?) -> Unit, picture: @Composable BoxScope.(Look?) -> Unit) {
    val some = account.player?.chromes.orEmpty().filter { it.id in account.bodies }
    val row = rememberLazyListState()
    val half = with(LocalDensity.current) { 34.dp.roundToPx() }
    LaunchedEffect(Unit) {
        val at = some.indexOfFirst { it.id == now }
        if (at >= 0) row.scrollToItem(at + 1, half - row.layoutInfo.viewportSize.width / 2)
    }
    LazyRow(Modifier.fillMaxWidth().height(68.dp), row, PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item(-1) { Tile(now == null, blank, ink, ring, { set(null) }) { picture(null) } }
        items(some, { it.id }) { held -> Tile(now == held.id, from(held.id).orEmpty(), ink, ring, { set(held.id) }) { picture(account.bodies[held.id]) } }
    }
}

@Composable
private fun Tile(on: Boolean, says: String, ink: Color, ring: Color, touched: () -> Unit, picture: @Composable BoxScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(Modifier.size(68.dp).clip(shape).background(ink.copy(alpha = if (on) 0.16f else 0.07f)).clickable(role = Role.Button, onClick = touched)
        .clearAndSetSemantics { contentDescription = says; selected = on }
        .then(if (on) Modifier.border(2.5.dp, ring, shape) else Modifier), Alignment.Center, content = picture)
}

/** Just unlocked. */
@Composable
private fun BoxScope.Dot(ring: Color) = Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(9.dp).background(ring, CircleShape))

@Composable
private fun Round(sign: Sign, says: String, ink: Color, touched: () -> Unit) =
    Box(Modifier.size(46.dp).clip(CircleShape).clickable(role = Role.Button, onClick = touched).semantics { contentDescription = says }, Alignment.Center) {
        Box(Modifier.size(34.dp).background(ink.copy(alpha = 0.13f), CircleShape), Alignment.Center) { Glyph(sign, ink, 16.dp) }
    }

/** A picture of the app's own. `flat`: only its shape, in that colour. */
@Composable
private fun Packed(path: String, flat: Color?) {
    val context = LocalContext.current
    val picture by produceState(packed[path], path) {
        value = packed[path] ?: withContext(Dispatchers.IO) {
            try { context.assets.open(path).use(BitmapFactory::decodeStream)?.asImageBitmap()?.also { packed.put(path, it) } } catch (_: IOException) { null }
        }
    }
    picture?.let { Image(it, null, Modifier.fillMaxSize().padding(5.dp), contentScale = ContentScale.Fit, colorFilter = flat?.let(ColorFilter::tint)) }
}
private val packed = LruCache<String, ImageBitmap>(90)

internal fun paint(hex: String) = Color(0xFF000000 or (hex.drop(1).toLongOrNull(16) ?: 0x3a3c42))

/** A Chrome's colours: its skin, its outfit, its light. */
@Composable
private fun Bust(look: Look) = Canvas(Modifier.size(68.dp)) {
    scale(size.width / 68, Offset.Zero) {
        val edge = Stroke(1f)
        fun block(rect: Rect, top: Float, low: Float, color: Color) {
            val path = Path().apply { addRoundRect(RoundRect(rect, CornerRadius(top), CornerRadius(top), CornerRadius(low), CornerRadius(low))) }
            drawPath(path, color)
            drawPath(path, Color.White.copy(alpha = 0.18f), style = edge)
        }
        block(Rect(13f, 41.5f, 55f, 60.5f), 17f, 5f, paint(look.outfit))
        drawRoundRect(paint(look.accent), Offset(32.5f, 47f), Size(3f, 10f), CornerRadius(1.5f))
        block(Rect(21.5f, 10.5f, 46.5f, 39.5f), 11f, 11f, paint(look.skin))
    }
}
