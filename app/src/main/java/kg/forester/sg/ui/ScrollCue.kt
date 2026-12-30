package kg.forester.sg.ui

import android.view.InputDevice
import android.view.MotionEvent
import android.view.Window
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kg.forester.sg.service.TouchStats
import kg.forester.sg.ssm.SsmTrace

/**
 * The window's room on the app's canvas ([carDensity]). LocalConfiguration says it in the window's own dp, which are
 * another size: at 240 dpi on 1024×600 its 400 «dp» are a good half of the screen on the canvas.
 */
@Immutable
data class CanvasScreen(val screenWidthDp: Int, val screenHeightDp: Int)

fun canvasDp(windowDp: Int, densityDpi: Int, canvasDensity: Float): Int =
    (windowDp * densityDpi / 160f / canvasDensity).toInt()

@Composable
fun canvasScreen(): CanvasScreen {
    val cfg = LocalConfiguration.current
    val d = LocalDensity.current.density
    return CanvasScreen(canvasDp(cfg.screenWidthDp, cfg.densityDpi, d), canvasDp(cfg.screenHeightDp, cfg.densityDpi, d))
}

/** The colour of the voice's status: see [SwitchRow]. */
@Composable
fun speechColor(): Color {
    val failed = kg.forester.sg.service.Speech.failed.collectAsState().value
    val status = kg.forester.sg.service.Speech.status.collectAsState().value
    val ready = status.startsWith("готов")
    return if (failed || status == kg.forester.sg.service.Speech.TOO_HEAVY) C.Orange else if (ready) C.Green else C.Sub
}

/** The bar's place in the room of a list, as parts of the room: the start and the length; null when all of it is seen. */
fun scrollThumb(viewport: Float, content: Float, offset: Float, minLength: Float = 0.1f): Pair<Float, Float>? {
    if (viewport <= 0f || content <= viewport + 0.5f) return null
    val length = (viewport / content).coerceIn(minLength.coerceAtMost(1f), 1f)
    val moved = (offset / (content - viewport)).coerceIn(0f, 1f)
    return moved * (1f - length) to length
}

/** How far a lazy list is, by what it has laid out: its items may differ, the bar only has to tell where in the list it is. */
private fun LazyListState.thumb(viewport: Float): Pair<Float, Float>? {
    val info = layoutInfo
    val seen = info.visibleItemsInfo
    if (seen.isEmpty()) return null
    if (seen.size == info.totalItemsCount && seen.first().offset >= 0 && seen.last().let { it.offset + it.size } <= viewport) return null
    val item = seen.sumOf { it.size }.toFloat() / seen.size
    return scrollThumb(viewport, item * info.totalItemsCount, item * firstVisibleItemIndex + firstVisibleItemScrollOffset)
}

private fun ContentDrawScope.cue(thumb: Pair<Float, Float>?, upMore: Boolean, downMore: Boolean, fade: Color?) {
    drawContent()
    if (thumb == null) return
    if (fade != null) {
        // half a chip's height: at 18 dp a row of chosen chips, solid and light, ended in a hard cut at the sheet's edge
        val h = minOf(28.dp.toPx(), size.height / 6)
        if (upMore) drawRect(Brush.verticalGradient(listOf(fade, fade.copy(alpha = 0f)), 0f, h), size = Size(size.width, h))
        if (downMore) drawRect(Brush.verticalGradient(listOf(fade.copy(alpha = 0f), fade), size.height - h, size.height),
            Offset(0f, size.height - h), Size(size.width, h))
    }
    // in the frame's padding beside the list when there is one: it covers nothing there, and a parent's clip keeps it in
    val w = 4.dp.toPx()
    drawRoundRect(
        C.Sub.copy(alpha = 0.75f), Offset(size.width + 3.dp.toPx(), size.height * thumb.first),
        Size(w, size.height * thumb.second), CornerRadius(w / 2),
    )
}

/** A thin bar beside what scrolls, and a fade at the edge where more is cut off. Read while drawing: a scroll only redraws. */
fun Modifier.scrollCue(state: ScrollState, fade: Color? = null): Modifier = drawWithContent {
    val more = state.maxValue.toFloat()
    cue(
        if (more > 0f && more < Int.MAX_VALUE) scrollThumb(size.height, size.height + more, state.value.toFloat()) else null,
        state.value > 0, state.value < state.maxValue, fade,
    )
}

fun Modifier.scrollCue(state: LazyListState, fade: Color? = null): Modifier = drawWithContent {
    cue(state.thumb(size.height), state.canScrollBackward, state.canScrollForward, fade)
}

/**
 * Whether [ListWithHead] pins its head: with plenty of room, and never at the [small] screens' larger text: there the
 * head alone was as tall as the panel (800×480, 7": not one parameter to be seen or scrolled to).
 */
internal fun headStays(room: androidx.compose.ui.unit.Dp, roomyAt: androidx.compose.ui.unit.Dp, small: Boolean,
    head: androidx.compose.ui.unit.Dp = 0.dp): Boolean = !small && room >= roomyAt && room - head >= LIST_ROOM

/** The least a list needs under its head: two or three rows. */
internal val LIST_ROOM = 120.dp

/**
 * A panel's list with what stands above it: [head] stays in place only when the panel has plenty of room ([roomyAt]); on
 * a low screen it goes up with the list. Pinned there, it took the whole panel and the list had no height left. The same
 * goes for a head that turns out taller than [roomyAt] counts on: larger text, more lines («Лог» on an XV, 2026-12-30:
 * the head filled the panel to the last dp, and the files under it could be neither seen nor scrolled to).
 */
@Composable
fun androidx.compose.foundation.layout.ColumnScope.ListWithHead(
    head: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    state: LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    verticalArrangement: androidx.compose.foundation.layout.Arrangement.Vertical = androidx.compose.foundation.layout.Arrangement.Top,
    roomyAt: androidx.compose.ui.unit.Dp = 460.dp,
    fade: Color? = null,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val density = LocalDensity.current
        // the pinned head as laid out (cut at the panel's height when taller); it only grows, so the two layouts never alternate
        var tall by remember(maxHeight) { mutableStateOf(0.dp) }
        val roomy = headStays(maxHeight, roomyAt, LocalCar.current.small, tall)
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
            if (roomy) androidx.compose.foundation.layout.Column(Modifier.onSizeChanged { s ->
                val h = with(density) { s.height.toDp() }
                if (h > tall) tall = h
            }) { head() }
            androidx.compose.foundation.lazy.LazyColumn(modifier.fillMaxWidth().weight(1f).scrollCue(state, fade), state = state, verticalArrangement = verticalArrangement) {
                if (!roomy) item(key = "head") { androidx.compose.foundation.layout.Column { head() } }
                content()
            }
        }
    }
}

/**
 * A screen laid out to fill its room, with panels that can't shrink past some height. On a low screen (7", the menu at
 * the bottom) it keeps [minHeight] and scrolls as one, or what is at the bottom of its panels is cut off for good.
 */
@Composable
fun ScrollWhenLow(minHeight: androidx.compose.ui.unit.Dp, content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        // a few dp short is no reason to scroll: the panels give that much, and a screen that moves by a hair looks broken
        if (maxHeight >= minHeight * 0.95f) content()
        else androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().cueScroll(null)) {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(minHeight)) { content() }
        }
    }
}

/** verticalScroll with its [scrollCue], for what is read inside a frame of the kit. */
@Composable
fun Modifier.cueScroll(fade: Color? = C.Sheet, state: ScrollState = rememberScrollState()): Modifier =
    scrollCue(state, fade).verticalScroll(state)

/**
 * horizontalScroll with its cue, for a row of chips or buttons: where more is cut off, the row fades out at that edge. (Cut
 * straight through a button, it looked broken, not longer.) The row itself fades, so any ground under it will do.
 */
@Composable
fun Modifier.cueRow(state: ScrollState = rememberScrollState()): Modifier =
    graphicsLayer { compositingStrategy = if (state.maxValue in 1 until Int.MAX_VALUE) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
        .drawWithContent {
            drawContent()
            if (state.maxValue !in 1 until Int.MAX_VALUE) return@drawWithContent
            val w = minOf(36.dp.toPx(), size.width / 6)
            if (state.value > 0) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, w), size = Size(w, size.height), blendMode = BlendMode.DstIn)
            if (state.value < state.maxValue) drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - w, size.width),
                Offset(size.width - w, 0f), Size(w, size.height), blendMode = BlendMode.DstIn)
        }
        .horizontalScroll(state)

/**
 * Compose's scrollers take a drag from a finger or a pen, not from a pointer that says it is a mouse (a real mouse, and
 * touch panels on USB that report themselves as one): such a drag starts nothing, a tap works. A press of such a pointer
 * goes on as a finger's. Wheels and hover are other events and stay as they are.
 */
fun Window.dragsLikeFinger() {
    val inner = callback ?: return
    if (inner !is FingerCallback) callback = FingerCallback(inner)
}

/** Of all the app's windows together. */
private val touches = TouchStats { SsmTrace.log(it, keep = true) }

private class FingerCallback(private val inner: Window.Callback) : Window.Callback by inner {
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> touches.down(event.eventTime)
            MotionEvent.ACTION_POINTER_DOWN -> touches.more(event.pointerCount)
            MotionEvent.ACTION_UP -> touches.up(event.eventTime)
        }
        val finger = event.asFinger() ?: return inner.dispatchTouchEvent(event)
        return try { inner.dispatchTouchEvent(finger) } finally { finger.recycle() }
    }
}

private fun MotionEvent.asFinger(): MotionEvent? {
    if (getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE) return null
    // given as on the screen and moved back: Compose takes the raw position, and a dialog's window isn't at the corner
    val dx = rawX - x
    val dy = rawY - y
    val props = Array(pointerCount) { i -> MotionEvent.PointerProperties().also { getPointerProperties(i, it); it.toolType = MotionEvent.TOOL_TYPE_FINGER } }
    val coords = Array(pointerCount) { i -> MotionEvent.PointerCoords().also { getPointerCoords(i, it); it.x += dx; it.y += dy } }
    return MotionEvent.obtain(
        downTime, eventTime, action, pointerCount, props, coords, metaState, 0, xPrecision, yPrecision, deviceId, edgeFlags,
        InputDevice.SOURCE_TOUCHSCREEN, flags,
    ).also { it.offsetLocation(-dx, -dy) }
}
