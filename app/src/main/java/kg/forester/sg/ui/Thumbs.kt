package kg.forester.sg.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.DeviceTier
import kg.forester.sg.data.LOOK_BOARDS
import kg.forester.sg.data.ThumbBlank
import kg.forester.sg.data.ThumbMemory
import kg.forester.sg.data.ThumbQueue
import kg.forester.sg.data.Tier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * One preset's picture to draw: [show] is the board as the preset would make it on this car (its cards, Home's block,
 * its look), drawn at the board's real size [area] and kept as [outW] pixels wide.
 */
class ThumbJob(
    val key: String, val board: String, val show: BoardShow, val area: DpSize, val outW: Int, val turbo: Boolean,
    /** Home's 3D car: the model and paint its still is of. */
    val model: String = "", val paint: String = "",
) {
    val outH: Int get() = (outW * area.height.value / area.width.value).toInt().coerceAtLeast(1)
}

/**
 * The presets' pictures: the real board drawn off the screen with still demo values ([PreviewData]), once per preset,
 * car and theme, kept on disk as WebP (cacheDir/thumbs) and the recent ones in memory. Nothing is drawn at the app's start;
 * the presets window asks for what it shows.
 */
object Thumbs {
    /** Each board's area as it was last laid out on the screen, in dp: the pictures have its shape. */
    val areas = mutableStateMapOf<String, DpSize>()

    /** What is in memory, for the cards to show at once. */
    val loaded = mutableStateMapOf<String, ImageBitmap>()

    // what a picture really holds: a layer's is a full-colour hardware bitmap even on a weak unit, only one read off the
    // disk there is RGB_565
    private val mem: ThumbMemory<String, ImageBitmap> by lazy {
        ThumbMemory(ThumbQueue.memoryBytes(DeviceTier.current.value).toLong()) {
            it.width.toLong() * it.height * if (it.config == ImageBitmapConfig.Rgb565) 2 else 4
        }
    }

    /** True once a picture came out blank this run: the View-based way draws the rest (old Androids, see [captureView]). */
    @Volatile var viewCapturer = oldLayers

    /**
     * Before Android 9 Compose reads a layer back through an ImageReader surface; a unit's own graphics can give it a
     * slanted copy of the screen instead (NTKFT86J, sp7731e, Android 8.1, 1.0-beta21), which no check of a blank picture
     * tells. The View drawn by the processor needs no surface.
     */
    private val oldLayers get() = android.os.Build.VERSION.SDK_INT < 28

    /** Debug builds: «--ez thumbsView true» tries the second way on any Android. */
    @Volatile var forceView = false

    fun dir(ctx: Context) = File(ctx.cacheDir, if (oldLayers) "thumbs2" else "thumbs").apply {
        // the slanted ones kept by 1.0-beta20 and 21
        if (oldLayers && !isDirectory) runCatching { File(ctx.cacheDir, "thumbs").deleteRecursively() }
        mkdirs()
    }

    /** Keeps [img] in memory; the pictures of [inSight] (the cards on the screen) are never the ones let go for it. */
    fun remember(key: String, img: ImageBitmap, inSight: Collection<String> = emptyList()) {
        mem.put(key, img, inSight).forEach { loaded.remove(it) }
        loaded[key] = img
    }

    /**
     * The window closed: its pictures leave memory (on Android 6–7 they are on the app's Java heap) and the Home car's
     * still with them. The disk has them for the next time, read in a moment.
     */
    fun release() {
        mem.clear()
        loaded.clear()
        PreviewCar.clear()
    }

    /** The kept picture, read off the main thread; null when there's none (or it can't be read). */
    suspend fun fromDisk(ctx: Context, key: String): ImageBitmap? = withContext(Dispatchers.IO) {
        val f = File(dir(ctx), "$key.webp")
        if (!f.isFile) return@withContext null
        val b = runCatching {
            BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply {
                if (DeviceTier.current.value == Tier.LOW) inPreferredConfig = Bitmap.Config.RGB_565
            })
        }.getOrNull() ?: return@withContext null
        // touched: the least recently used go first when the folder is pruned
        f.setLastModified(System.currentTimeMillis())
        b.asImageBitmap()
    }

    /** Writes [img] as WebP q80, whole or not at all (a temporary file renamed). */
    suspend fun store(ctx: Context, key: String, img: ImageBitmap) = withContext(Dispatchers.IO) {
        runCatching {
            val dir = dir(ctx)
            val tmp = File(dir, "$key.tmp")
            // a layer's picture is a hardware bitmap: a copy in memory is written (RGB_565 on a weak unit)
            val want = if (DeviceTier.current.value == Tier.LOW) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
            val src = img.asAndroidBitmap()
            val bmp = if (src.config != want) src.copy(want, false) ?: src else src
            @Suppress("DEPRECATION")
            val format = if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
            try {
                tmp.outputStream().use { bmp.compress(format, 80, it) }
            } finally {
                // the copy goes at once, not at the next collection (the shown picture is [img] itself)
                if (bmp !== src) bmp.recycle()
            }
            tmp.renameTo(File(dir, "$key.webp"))
        }
    }

    /** Keeps the folder within [ThumbQueue.DISK_FILES] files and [ThumbQueue.DISK_BYTES]: when the window closes, on a thread of its own. */
    fun prune(ctx: Context) {
        runCatching {
            val files = dir(ctx).listFiles()?.filter { it.name.endsWith(".webp") } ?: return@runCatching
            val gone = ThumbQueue.prune(files.map { Triple(it.name, it.length(), it.lastModified()) }).toSet()
            files.forEach { if (it.name in gone) it.delete() }
            dir(ctx).listFiles()?.filter { it.name.endsWith(".tmp") }?.forEach { it.delete() }
        }
    }

    /**
     * What a captured picture has in it (see [ThumbBlank]). A layer's picture is a hardware bitmap on Android 9+ (no pixel
     * access): its copy is looked at.
     */
    fun blank(src: Bitmap): ThumbBlank.Kind {
        val hw = android.os.Build.VERSION.SDK_INT >= 26 && src.config == Bitmap.Config.HARDWARE
        val b = if (hw) src.copy(Bitmap.Config.ARGB_8888, false) ?: return ThumbBlank.Kind.PICTURE else src
        try {
            return ThumbBlank.of(b.width, b.height) { x, y -> b.getPixel(x, y) }
        } finally {
            if (b !== src) b.recycle()
        }
    }
}

/**
 * The board of [job] as the screen draws it, with the preset's cards and look and the still values: the same
 * composables as the screen, so the picture is what the driver gets.
 */
@Composable
fun BoardPreview(job: ThumbJob, data: PreviewData) {
    val look = job.show.look
    CompositionLocalProvider(
        LocalFrozen provides data,
        LocalBoardShow provides job.show,
        // the boards are read on the move, not parked: their own sizes, not a parked window's
        LocalTextFloor provides null,
        LocalMinTap provides 48.dp,
        LocalBoardLook provides if (job.board in LOOK_BOARDS) look else BoardLook(),
        LocalCardAlpha provides if (job.board in LOOK_BOARDS) look.cardAlpha else 1f,
    ) {
        Box(Modifier.fillMaxSize().themeBackdrop(C.palette, C.flat)) {
            ScreenWallpaper(job.board, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().padding(PREVIEW_PAD)) {
                when (job.board) {
                    "homeTiles" -> HomeScreen()
                    "myTiles" -> MyScreen()
                    "driveTiles" -> DriveScreen()
                    "tcuTiles" -> Parked { TransmissionScreen() }
                    "fuelTiles" -> Parked { FuelBoardCards(allTimeHere = false, totals = null) }
                }
            }
        }
    }
}

/** Room round the board in a picture, as the screen has round its cards. */
val PREVIEW_PAD = 8.dp

/**
 * Draws the pictures [order] asks for, one at a time and paced by the unit's tier, off the screen; each goes to
 * [Thumbs.loaded] and to disk. [order]: what is in sight, then the rest of the list, then the board's other presets.
 * Nothing new starts while [paused] (the list scrolls). Kept pictures are read from disk at once, unpaced.
 */
@Composable
fun ThumbWorks(jobs: Map<String, ThumbJob>, order: Triple<List<String>, List<String>, List<String>>, paused: Boolean) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val car = LocalCar.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val queue = remember { ThumbQueue<String>() }
    val jobsNow by rememberUpdatedState(jobs)
    val pausedNow by rememberUpdatedState(paused)
    val orderNow by rememberUpdatedState(order)
    var turn by remember { mutableStateOf(0) }
    // a card scrolled back into sight whose picture memory let go meanwhile comes again (off the disk)
    LaunchedEffect(order) { queue.plan(order.first, order.second, order.third) { Thumbs.loaded[it] != null }; turn++ }
    var running by remember { mutableStateOf<Stage?>(null) }
    LaunchedEffect(Unit) {
        val tier = DeviceTier.current.value
        while (true) {
            queue.paused = pausedNow
            val k = queue.next()
            if (k == null) {
                // nothing to do until the list changes or the scroll stops
                val seen = turn
                val was = pausedNow
                snapshotFlow { turn != seen || pausedNow != was }.first { it }
                continue
            }
            val job = jobsNow[k]
            if (job == null || Thumbs.loaded[k] != null) { queue.finished(k); continue }
            val kept = Thumbs.fromDisk(ctx, k)
            if (kept != null) { Thumbs.remember(k, kept, orderNow.first); queue.finished(k); continue }
            // a picture that fails stays schematic: never the window, never the app
            val img = try {
                val data = withContext(Dispatchers.Default) { prepare(ctx, job) }
                if (Thumbs.viewCapturer || Thumbs.forceView) captureView(view, car, job, data) else {
                    val st = Stage(job, data, kotlinx.coroutines.CompletableDeferred())
                    running = st
                    val r = try { st.done.await() } finally { running = null }
                    val kind = r?.let { runCatching { Thumbs.blank(it.asAndroidBitmap()) }.getOrDefault(ThumbBlank.Kind.PICTURE) }
                    when (kind) {
                        // the layer gave nothing: this Android draws the rest the other way
                        null, ThumbBlank.Kind.CLEAR -> {
                            android.util.Log.w("CarPulse", "thumbs: fallback capturer")
                            Thumbs.viewCapturer = true
                            captureView(view, car, job, data)
                        }
                        // all one colour: a broken layer, or a board that plain (a panel on black). The other way
                        // decides: only a real picture from it switches this run over
                        ThumbBlank.Kind.FLAT -> {
                            val v = captureView(view, car, job, data)
                            if (v != null && runCatching { Thumbs.blank(v.asAndroidBitmap()) }.getOrNull() == ThumbBlank.Kind.PICTURE) {
                                android.util.Log.w("CarPulse", "thumbs: fallback capturer (flat layer)")
                                Thumbs.viewCapturer = true
                                v
                            } else {
                                // the same plain board: the layer's is kept, this one goes at once
                                v?.asAndroidBitmap()?.recycle()
                                r
                            }
                        }
                        ThumbBlank.Kind.PICTURE -> r
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                android.util.Log.w("CarPulse", "thumbs: ${job.key.take(8)} failed: $e")
                null
            }
            if (img != null) {
                // the cards in sight keep theirs: the pictures drawn ahead for the rest of the list don't push them out
                Thumbs.remember(k, img, orderNow.first)
                val app = ctx.applicationContext
                scope.launch(kotlinx.coroutines.NonCancellable) { Thumbs.store(app, k, img) }
            }
            queue.finished(k, ok = img != null)
            // the window's own frames come first
            repeat(ThumbQueue.framesBetween(tier)) { withFrameNanos { } }
        }
    }
    running?.let { st -> ThumbStage(st.job, st.data) { st.done.complete(it) } }
}

/** A board on the stage, and where its picture goes. */
private class Stage(val job: ThumbJob, val data: PreviewData, val done: kotlinx.coroutines.CompletableDeferred<ImageBitmap?>)

/** What a picture needs ready before it is drawn: the car's still and the background, so the first frame has them. */
private fun prepare(ctx: Context, job: ThumbJob): PreviewData {
    val car = if (job.board == "homeTiles" && job.model.isNotEmpty()) PreviewCar.get(ctx, job.model, job.paint) else null
    val look = job.show.look
    if (job.board in LOOK_BOARDS && look.hasBg) {
        val flat = C.flat
        val w = job.outW
        val h = job.outH
        val key = Wallpapers.key(look, w, h, flat)
        if (Wallpapers.cached(key) == null) runCatching { Wallpapers.render(ctx, look, w, h, flat, job.outW / job.area.width.value, key) }
    }
    return PreviewData(job.turbo, car = car)
}

/**
 * The board laid out at its real size and recorded into a layer that is never drawn on the screen, then read back as
 * a picture a few frames later (the cards settle in the first ones).
 */
@Composable
private fun ThumbStage(job: ThumbJob, data: PreviewData, onDone: (ImageBitmap?) -> Unit) {
    key(job.key) {
        val layer = rememberGraphicsLayer()
        val outer = LocalDensity.current
        val done by rememberUpdatedState(onDone)
        Box(Modifier.size(0.dp).wrapContentSize(Alignment.TopStart, unbounded = true)) {
            Box(
                Modifier.requiredSize(with(outer) { job.outW.toDp() }, with(outer) { job.outH.toDp() })
                    // out of sight but laid out over the sheet: Compose finds a node outside its parent's bounds all the
                    // same, so a finger there would press the board's cards (reset the peaks, open a screen)
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } } }
                    .drawWithContent { layer.record { this@drawWithContent.drawContent() } },
            ) {
                CompositionLocalProvider(LocalDensity provides Density(job.outW / job.area.width.value, outer.fontScale)) {
                    BoardPreview(job, data)
                }
            }
        }
        LaunchedEffect(Unit) {
            repeat(STAGE_FRAMES) { withFrameNanos { } }
            done(runCatching { layer.toImageBitmap() }.getOrNull())
        }
    }
}

/** Frames between composing a board and reading its picture: the charts paint on their turn, the rows are all in. */
private const val STAGE_FRAMES = 4

private tailrec fun Context.activity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.activity()
    else -> null
}

/**
 * The second way, for the Androids whose layer comes back empty: a ComposeView of its own out of sight beside the
 * activity's content, drawn by the processor into a bitmap. Slower, the same picture.
 */
private suspend fun captureView(anchor: View, car: CarTokens, job: ThumbJob, data: PreviewData): ImageBitmap? {
    // hosted in the window that is drawing now (the page's own dialog, not the app under it)
    val root = (anchor.rootView as? ViewGroup)
        ?: anchor.context.activity()?.findViewById<ViewGroup>(android.R.id.content)
        ?: return null
    val outerDensity = Density(anchor.resources.displayMetrics.density)
    val composeView = ComposeView(anchor.context)
    composeView.translationX = -100_000f
    var img: ImageBitmap? = null
    try {
        composeView.setContent {
            CompositionLocalProvider(LocalDensity provides Density(job.outW / job.area.width.value, outerDensity.fontScale), LocalCar provides car) {
                Box(Modifier.fillMaxSize()) { BoardPreview(job, data) }
            }
        }
        root.addView(composeView, ViewGroup.LayoutParams(job.outW, job.outH))
        repeat(STAGE_FRAMES + 2) { withFrameNanos { } }
        composeView.measure(View.MeasureSpec.makeMeasureSpec(job.outW, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(job.outH, View.MeasureSpec.EXACTLY))
        composeView.layout(0, 0, job.outW, job.outH)
        // Android 10+: drawn through the GPU (the board's layers are render nodes, which a plain bitmap canvas
        // refuses); older ones draw into a bitmap canvas
        val bmp = if (android.os.Build.VERSION.SDK_INT >= 29) drawOnGpu(composeView, job.outW, job.outH) ?: return null
        else Bitmap.createBitmap(job.outW, job.outH, Bitmap.Config.ARGB_8888).also { composeView.draw(android.graphics.Canvas(it)) }
        // see-through all over: nothing was drawn. One colour is kept: a board can be that plain
        img = if (Thumbs.blank(bmp) == ThumbBlank.Kind.CLEAR) {
            android.util.Log.w("CarPulse", "thumbs: ${job.key.take(8)} blank from the view")
            bmp.recycle()
            null
        } else bmp.asImageBitmap()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        android.util.Log.w("CarPulse", "thumbs: ${job.key.take(8)} view capture failed: $e")
    } finally {
        runCatching { root.removeView(composeView) }
        runCatching { composeView.disposeComposition() }
    }
    return img
}

/** [view] drawn into a render node and rendered off screen by its own renderer into a picture in memory. */
@androidx.annotation.RequiresApi(29)
private fun drawOnGpu(view: View, w: Int, h: Int): Bitmap? {
    val reader = android.media.ImageReader.newInstance(w, h, android.graphics.PixelFormat.RGBA_8888, 1,
        android.hardware.HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or android.hardware.HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
    val node = android.graphics.RenderNode("thumb").apply { setPosition(0, 0, w, h) }
    val renderer = android.graphics.HardwareRenderer()
    try {
        val canvas = node.beginRecording(w, h)
        try { view.draw(canvas) } finally { node.endRecording() }
        renderer.setSurface(reader.surface)
        renderer.setContentRoot(node)
        renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        val image = reader.acquireLatestImage() ?: return null
        try {
            val buffer = image.hardwareBuffer ?: return null
            try {
                val hw = Bitmap.wrapHardwareBuffer(buffer, android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)) ?: return null
                return try { hw.copy(Bitmap.Config.ARGB_8888, false) } finally { hw.recycle() }
            } finally { buffer.close() }
        } finally { image.close() }
    } finally {
        renderer.destroy()
        node.discardDisplayList()
        reader.close()
    }
}
