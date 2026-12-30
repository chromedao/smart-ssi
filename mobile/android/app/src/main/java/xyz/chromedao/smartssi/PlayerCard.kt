package xyz.chromedao.smartssi

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import xyz.chromedao.smartssi.chrome.Backdrop
import xyz.chromedao.smartssi.chrome.ChromeStage
import xyz.chromedao.smartssi.chrome.Sway

/** The measures of the card, in points. */
internal object CardSize {
    /** How far the head stands out above the card. */
    const val OUT = 58

    /** Room above that for a tall hat, over the title of the page; and what the bottom of the card hides. */
    const val HAT = 80
    const val HIDDEN = 8

    /** A wide hat may stand out of the sides too. */
    const val SIDE = 20
}

/** The Chrome leans out of its own picture. The card tilts with the phone, and light runs over it. `tallest` is how tall it
 *  gets: the Chrome's picture has that size all along, and a taller card shows more of it. */
@Composable
fun PlayerCard(stage: ChromeStage, caption: String, name: String, figures: List<Figure>, backdrop: Backdrop, tall: Dp, tallest: Dp, enabled: Boolean, held: Float) {
    val dp = LocalDensity.current.density
    val context = LocalContext.current
    val sway = remember { Sway(context) }
    val art = remember(caption, name, figures, backdrop, dp) { CardArt(caption, name, figures, backdrop, dp) }
    // Never seen in what it wore elsewhere, nor in nothing.
    val there by animateFloatAsState(if (stage.dressedUp) 1f else 0f, tween(500), label = "chrome")
    var front by remember { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { front = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { front = false }
    DisposableEffect(front, stage.calm, held) {
        sway.held = held
        sway.run(front && !stage.calm)
        onDispose { sway.run(false) }
    }
    LaunchedEffect(sway) { snapshotFlow { sway.x to sway.y }.collect { (x, y) -> stage.lean(x, y) } }
    Box(Modifier.fillMaxWidth().height(tall + CardSize.OUT.dp).graphicsLayer {
        rotationY = sway.x * 7
        rotationX = sway.y * 5
        cameraDistance = 10f
    }.then(if (!enabled) Modifier else Modifier.draggable(rememberDraggableState { stage.turn(it / dp) }, Orientation.Horizontal, onDragStopped = { stage.letGo(it / dp) })
        .pointerInput(stage) { detectTapGestures { stage.hello() } })
        .clearAndSetSemantics {
            contentDescription = "Your card. $name, $caption. " + figures.joinToString { "${it.value} ${it.label}" }
            customActions = listOf(CustomAccessibilityAction("Say hello") { stage.hello(); true })
        }) {
        // A new background comes softly.
        Crossfade(art, Modifier.fillMaxSize().padding(top = CardSize.OUT.dp), tween(500), "back") { art ->
            Canvas(Modifier.fillMaxSize()) { drawIntoCanvas { art.back(it.nativeCanvas, size.width, size.height, sway.x, sway.y) } }
        }
        AndroidView({ stage.pane(it) }, Modifier.layout { picture, room ->
            val side = CardSize.SIDE.dp.roundToPx()
            val made = picture.measure(Constraints.fixed(room.maxWidth + 2 * side, (tallest + (CardSize.OUT + CardSize.HAT - CardSize.HIDDEN).dp).roundToPx()))
            layout(room.maxWidth, room.maxHeight) { made.place(-side, -CardSize.HAT.dp.roundToPx()) }
        }.graphicsLayer {
            alpha = there
            clip = true
            shape = Above((tall + (CardSize.OUT + CardSize.HAT - CardSize.HIDDEN).dp).toPx())
        }, onRelease = stage::leave)
        Canvas(Modifier.fillMaxSize().padding(top = CardSize.OUT.dp)) { drawIntoCanvas { art.foot(it.nativeCanvas, size.width, size.height) } }
    }
}

/** What is above that line. */
private class Above(private val line: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rectangle(Rect(0f, 0f, size.width, line))
}
