package kg.forester.sg.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import kg.forester.sg.data.BrandLogos
import kg.forester.sg.data.CarKind.SplashPick
import kg.forester.sg.data.Repo
import kg.forester.sg.data.Tier
import kg.forester.sg.data.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/*
 * «Случайная» start-up screen (design spec D): one of the pictures of SplashArt each start, never the same twice in a
 * row, with one loader pill that reads on any of them. The app's own CarPulse art keeps its own screen (BrandLogo.kt).
 */

/** The random pick of this start: from the pictures switched on, not the last one; remembered as the last one. */
internal fun randomSplash(ctx: Context): SplashPick {
    val s = Repo.settings
    val own = BrandLogos.custom(ctx, "splash") != null
    val id = SplashPicker.next(SplashArt.enabled(s.splashPool, own), s.splashLast.ifEmpty { null }, kotlin.random.Random.nextInt())
    return if (id == SplashArt.CARPULSE) SplashPick.CarPulse else SplashPick.Art(id)
}

/** The id a pick is remembered by, so the next start shows another. */
internal fun splashId(p: SplashPick): String? = when (p) {
    SplashPick.CarPulse -> SplashArt.CARPULSE
    is SplashPick.Art -> p.id
    else -> null
}

/**
 * Android 12 and later show their own splash (the icon on black) until the app draws its first frame. That frame is
 * held back until the picture is decoded, at most [MAX_MS], so the system splash hands over straight to the picture
 * instead of to a black screen (the documented pre-draw listener; no extra library).
 */
object SplashHold {
    const val MAX_MS = 400L
    @Volatile var decoded = false
    /** Debug builds only (see MainActivity): the picture stays until a tap, to be looked at. */
    @Volatile var stay = false

    fun hold(content: android.view.View) {
        if (android.os.Build.VERSION.SDK_INT < 31) return
        val t0 = android.os.SystemClock.uptimeMillis()
        content.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!decoded && android.os.SystemClock.uptimeMillis() - t0 < MAX_MS) return false
                content.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    /** The picture is ready (or will not come): the hold lets go, and the log says when, for the start-up budget. */
    fun shown(what: String) {
        if (decoded) return
        decoded = true
        val since = if (android.os.Build.VERSION.SDK_INT >= 24) android.os.SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis() else -1L
        android.util.Log.i("CarPulseSplash", "$what shown $since ms after the process start")
    }
}

/**
 * The picture decoded on its own thread while the activity is still being made (started from MainActivity right after
 * setContent, before anything is composed): by the first frame it is usually there, so the hold above rarely waits.
 */
object SplashPrefetch {
    private class Got(val id: String, val pic: Bitmap, val small: Bitmap?)
    private val lock = Any()
    private var got: Got? = null
    /** The splash has asked (and taken it or given up waiting): a picture done later is dropped, not kept for the process. */
    private var closed = false
    @Volatile private var thread: Thread? = null

    fun start(ctx: Context, id: String, w: Int, h: Int) {
        if (thread != null || w <= 0 || h <= 0) return
        val app = ctx.applicationContext
        thread = Thread({
            // whatever goes wrong here costs the picture, never the start (an exception on this thread ended the app)
            runCatching {
                val src = if (id == SplashArt.OWN) ownSize(app) else SplashArt.W to SplashArt.H
                val placed = SplashFrame.place(artOf(id, src.first, src.second), w.toFloat(), h.toFloat())
                val b = decodeArt(app, id, Math.round(placed.drawnW), Math.round(placed.drawnH)) ?: return@runCatching
                val g = Got(id, b, ambientOf(b, placed))
                synchronized(lock) { if (!closed) got = g }
            }
        }, "splash-decode").apply { priority = Thread.NORM_PRIORITY + 2; start() }
    }

    /** The prefetched picture of [id] and its glow, waiting for the decode at most [waitMs]; null if there is none. */
    fun take(id: String, waitMs: Long): Pair<Bitmap, Bitmap?>? {
        runCatching { thread?.join(waitMs) }
        val g = synchronized(lock) { closed = true; got.also { got = null } } ?: return null
        return if (g.id == id) g.pic to g.small else null
    }
}

/** The sides of a wide screen: the same picture shrunk to 1/24, blurred, grown to 1/3 (stretched from there, smooth). */
private fun ambientOf(b: Bitmap, placed: SplashFrame.Placed): Bitmap? {
    if (!placed.ambient) return null
    val sw = (b.width / 24).coerceAtLeast(4)
    val sh = (b.height / 24).coerceAtLeast(4)
    val small = Bitmap.createScaledBitmap(b, sw, sh, true)
    val px = IntArray(sw * sh)
    small.getPixels(px, 0, sw, 0, 0, sw, sh)
    if (small !== b) small.recycle()
    repeat(2) { SplashFrame.boxBlur(px, sw, sh, 2) }
    val soft = Bitmap.createBitmap(px, sw, sh, Bitmap.Config.ARGB_8888)
    return Bitmap.createScaledBitmap(soft, (b.width / 3).coerceAtLeast(sw), (b.height / 3).coerceAtLeast(sh), true).also { if (it !== soft) soft.recycle() }
}

/** Reads picture [id] at about the size it is drawn ([drawnW]×[drawnH]): half-size decode where that is enough, 565 on a weak unit. */
private fun decodeArt(ctx: Context, id: String, drawnW: Int, drawnH: Int): Bitmap? = runCatching {
    val low = kg.forester.sg.data.DeviceTier.current.value == Tier.LOW
    val opts = BitmapFactory.Options().apply {
        if (drawnW in 1..SplashArt.W / 2 && drawnH in 1..SplashArt.H / 2) inSampleSize = 2
        if (low) inPreferredConfig = Bitmap.Config.RGB_565
    }
    val b = if (id == SplashArt.OWN) BrandLogos.custom(ctx, "splash")?.let { BitmapFactory.decodeFile(it, opts) }
        else ctx.assets.open(SplashArt.path(id)).use { BitmapFactory.decodeStream(it, null, opts) }
    b ?: return@runCatching null
    if (drawnW <= 0 || drawnH <= 0 || drawnW >= b.width) b
    else Bitmap.createScaledBitmap(b, drawnW, drawnH, true).also { if (it !== b) b.recycle() }
}.getOrNull()

/** The art of [id] for the layout: the listed picture, or the driver's own one with its own size and no focus but its middle. */
private fun artOf(id: String, w: Int, h: Int): SplashFrame.Art =
    SplashArt.pic(id)?.art ?: SplashFrame.Art(w, h, 0, 0, w, h, 0, 0, 0, 0, 0, 0, SplashFrame.Overlay.PILL)

/** The size of the driver's own picture without reading it. */
private fun ownSize(ctx: Context): Pair<Int, Int> {
    val path = BrandLogos.custom(ctx, "splash") ?: return SplashArt.W to SplashArt.H
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, o)
    return if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else SplashArt.W to SplashArt.H
}

/** Darkened to 42 % and a touch more saturated: the glow of the picture beside it, not a second picture. */
private val AmbientFilter: ColorFilter = ColorMatrix().apply {
    setToSaturation(1.2f)
    val k = 0.42f
    for (i in 0 until 3) for (j in 0 until 4) this[i, j] = this[i, j] * k
}.let { ColorFilter.colorMatrix(it) }

/**
 * One of the new pictures with the loader pill. [done] is the start's progress (see [StartSteps]); [onDecoded] when the
 * picture is in; [onPicture] once it is on the screen (or [OWN_PICTURE_MS] passed): time to compose the app behind it.
 */
@Composable
internal fun ArtSplash(id: String, done: Int, onDecoded: () -> Unit, onPicture: () -> Unit) {
    val ctx = LocalContext.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val src = remember(id) { if (id == SplashArt.OWN) ownSize(ctx) else SplashArt.W to SplashArt.H }
        val art = remember(id, src) { artOf(id, src.first, src.second) }
        val placed = remember(art, w, h) { SplashFrame.place(art, w, h) }
        val drawnW = Math.round(placed.drawnW)
        val drawnH = Math.round(placed.drawnH)
        var tried by remember { mutableStateOf(false) }
        val pics by produceState<Pair<ImageBitmap, ImageBitmap?>?>(null, id, drawnW, drawnH) {
            value = withContext(Dispatchers.IO) {
                // made while the activity was (MainActivity), else here; the glow made for a window as wide
                val pre = SplashPrefetch.take(id, 1_500)?.takeIf { (pic, small) -> (small != null) == placed.ambient && kotlin.math.abs(pic.width - drawnW) <= drawnW / 8 }
                val b = pre?.first ?: decodeArt(ctx, id, drawnW, drawnH)
                b?.let { it.asImageBitmap() to (pre?.second ?: runCatching { ambientOf(it, placed) }.getOrNull())?.asImageBitmap() }
            }
            tried = true
        }
        LaunchedEffect(tried) {
            if (tried) {
                onDecoded()
                SplashHold.shown("splash $id")
                androidx.compose.runtime.withFrameNanos { }
                androidx.compose.runtime.withFrameNanos { }
                onPicture()
            }
        }
        LaunchedEffect(Unit) { delay(400); SplashHold.shown("splash $id (late)"); onPicture() }
        val d = LocalDensity.current
        val pill = remember(w, h, d.density) { SplashFrame.pill(w, h, d.density) }
        val share by animateFloatAsState(SplashFrame.share(done), if (done <= 1) snap() else tween(220), label = "pill")
        val sheen = rememberInfiniteTransition(label = "sheen").animateFloat(0f, 1f, infiniteRepeatable(tween(1100)), label = "sheenAt")
        Canvas(Modifier.fillMaxSize()) {
            val p = pics
            if (p != null) {
                val (pic, small) = p
                val left = Math.round(placed.cover.left)
                val top = Math.round(placed.cover.top)
                if (small != null) {
                    drawImage(small, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                        filterQuality = FilterQuality.Low, colorFilter = AmbientFilter)
                    // the picture's own edges melt into its glow: a layer, the picture, then its alpha faded at both sides
                    drawIntoCanvas { c ->
                        val bounds = androidx.compose.ui.geometry.Rect(left.toFloat(), 0f, left + placed.drawnW, size.height)
                        c.saveLayer(bounds, androidx.compose.ui.graphics.Paint())
                        drawImage(pic, dstOffset = IntOffset(left, top), dstSize = IntSize(drawnW, drawnH), filterQuality = FilterQuality.Medium)
                        val f = placed.drawnW * SplashFrame.FEATHER
                        drawRect(Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black, startX = bounds.left, endX = bounds.left + f),
                            Offset(bounds.left, 0f), Size(f, size.height), blendMode = BlendMode.DstIn)
                        drawRect(Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent, startX = bounds.right - f, endX = bounds.right),
                            Offset(bounds.right - f, 0f), Size(f, size.height), blendMode = BlendMode.DstIn)
                        c.restore()
                    }
                } else drawImage(pic, dstOffset = IntOffset(left, top), dstSize = IntSize(drawnW, drawnH),
                    filterQuality = if (pic.width == drawnW) FilterQuality.None else FilterQuality.Medium)
            }
            // the bottom 30 % darkened, so the corner words read on any picture
            drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.55f), startY = size.height * 0.7f, endY = size.height),
                Offset(0f, size.height * 0.7f), Size(size.width, size.height * 0.3f))
            // the pill: a soft shadow, the dark glass, a hairline
            val r = CornerRadius(24.dp.toPx())
            val tl = Offset(pill.x0, pill.y0)
            val ps = Size(pill.x1 - pill.x0, pill.y1 - pill.y0)
            drawRoundRect(Color.Black.copy(alpha = 0.35f), tl + Offset(0f, 6.dp.toPx()), ps, r)
            drawRoundRect(Color(0xBD08080C), tl, ps, r)
            drawRoundRect(Color.White.copy(alpha = 0.10f), tl, ps, r, style = Stroke(1.dp.toPx()))
            // the track and its fill, right of the wordmark
            val trackL = pill.x0 + ps.width * 0.42f
            val trackR = pill.x1 - 28.dp.toPx()
            val trackY = pill.y0 + ps.height * 0.36f
            val th = 6.dp.toPx()
            drawRoundRect(Color.White.copy(alpha = 0.16f), Offset(trackL, trackY), Size(trackR - trackL, th), CornerRadius(th / 2))
            val fillW = (trackR - trackL) * share.coerceAtLeast(0.04f)
            drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFFE5120C), Color(0xFFFF5A3C)), trackL, trackL + fillW),
                Offset(trackL, trackY), Size(fillW, th), CornerRadius(th / 2))
            val lightW = fillW * 0.22f
            drawRoundRect(Color.White.copy(alpha = 0.45f), Offset(trackL + (fillW - lightW) * sheen.value, trackY + th * 0.2f),
                Size(lightW, th * 0.35f), CornerRadius(th * 0.2f))
        }
        val pillW = with(d) { (pill.x1 - pill.x0).toDp() }
        val pillH = with(d) { (pill.y1 - pill.y0).toDp() }
        Box(Modifier.offset { IntOffset(pill.x0.toInt(), pill.y0.toInt()) }.size(pillW, pillH)) {
            // «CarPulse»: the wordmark on the left
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = Color.White)) { append("Car") }
                    withStyle(SpanStyle(color = Color(0xFFFF3B30))) { append("Pulse") }
                },
                maxLines = 1, softWrap = false,
                style = TextStyle(fontSize = (pillH.value * 0.42f).coerceIn(18f, 40f).sp, fontWeight = FontWeight.ExtraBold, fontStyle = FontStyle.Italic),
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 28.dp),
            )
            // the step under the track, with its three dots
            Row(
                Modifier.align(Alignment.TopStart).offset(x = pillW * 0.42f, y = pillH * 0.36f + 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                for (k in 1..StartSteps.TOTAL) {
                    val lit = if (k <= done.coerceAtLeast(1)) Color(0xFFFF5A3C) else Color.White.copy(alpha = 0.25f)
                    Box(Modifier.size(6.dp).drawBehind { drawCircle(lit, size.minDimension / 2f) })
                }
                Spacer(Modifier.width(6.dp))
                Text(tr(startStep(done)), maxLines = 1, softWrap = false, style = TextStyle(fontSize = 15.sp, color = Color.White.copy(alpha = 0.85f)))
            }
        }
        // the corners: how to skip, and which version this is
        Text(tr("Коснитесь, чтобы пропустить"), maxLines = 1, style = TextStyle(fontSize = 14.sp, color = Color.White.copy(alpha = 0.45f)),
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 22.dp, bottom = 14.dp))
        val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty() }
        Text(version, maxLines = 1, style = TextStyle(fontSize = 14.sp, color = Color.White.copy(alpha = 0.45f)),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 22.dp, bottom = 14.dp))
    }
}

/** What the start is doing at step [done] of [StartSteps.TOTAL]. */
internal fun startStep(done: Int): String = when {
    done >= StartSteps.TOTAL -> "Готово"
    done >= 2 -> "Загружаю 3D-модель…"
    else -> "Подключаюсь к ЭБУ…"
}
