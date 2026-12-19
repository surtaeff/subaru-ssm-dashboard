package kg.forester.sg.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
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
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.rememberGraphicsLayer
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

    private var memBytes = 0
    private val mem: LruCache<String, ImageBitmap> by lazy {
        memBytes = ThumbQueue.memoryBytes(DeviceTier.current.value)
        object : LruCache<String, ImageBitmap>(memBytes) {
            override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * if (DeviceTier.current.value == Tier.LOW) 2 else 4
            override fun entryRemoved(evicted: Boolean, key: String, oldValue: ImageBitmap, newValue: ImageBitmap?) {
                if (newValue == null) loaded.remove(key)
            }
        }
    }

    /** True once a picture came out blank this run: the View-based way draws the rest (old Androids, see [captureView]). */
    @Volatile var viewCapturer = false

    /** Debug builds: «--ez thumbsView true» tries the second way on any Android. */
    @Volatile var forceView = false

    fun dir(ctx: Context) = File(ctx.cacheDir, "thumbs").apply { mkdirs() }

    fun remember(key: String, img: ImageBitmap) {
        mem.put(key, img)
        loaded[key] = img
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
            val bmp = img.asAndroidBitmap().let { b ->
                if (DeviceTier.current.value == Tier.LOW && b.config != Bitmap.Config.RGB_565) b.copy(Bitmap.Config.RGB_565, false) ?: b else b
            }
            @Suppress("DEPRECATION")
            val format = if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
            tmp.outputStream().use { bmp.compress(format, 80, it) }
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

    /** A picture that came out empty: 64 pixels over it, all see-through or all one colour. */
    fun isBlank(b: Bitmap): Boolean {
        if (b.width < 2 || b.height < 2) return true
        var first = 0
        for (i in 0 until 64) {
            val x = (i % 8 * 2 + 1) * b.width / 16
            val y = (i / 8 * 2 + 1) * b.height / 16
            val p = b.getPixel(x.coerceIn(0, b.width - 1), y.coerceIn(0, b.height - 1))
            if (i == 0) first = p
            if ((p ushr 24) != 0 && p != first) return false
        }
        return true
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
    var turn by remember { mutableStateOf(0) }
    LaunchedEffect(order) { queue.plan(order.first, order.second, order.third); turn++ }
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
            if (kept != null) { Thumbs.remember(k, kept); queue.finished(k); continue }
            val data = withContext(Dispatchers.Default) { prepare(ctx, job) }
            val img = if (Thumbs.viewCapturer || Thumbs.forceView) captureView(view, car, job, data) else {
                val st = Stage(job, data, kotlinx.coroutines.CompletableDeferred())
                running = st
                val r = try { st.done.await() } finally { running = null }
                val b = r?.asAndroidBitmap()
                if (b == null || Thumbs.isBlank(b)) {
                    // the layer gave nothing: this Android draws the rest the other way
                    android.util.Log.w("CarPulse", "thumbs: fallback capturer")
                    Thumbs.viewCapturer = true
                    captureView(view, car, job, data)
                } else r
            }
            if (img != null) {
                Thumbs.remember(k, img)
                val app = ctx.applicationContext
                scope.launch(kotlinx.coroutines.NonCancellable) { Thumbs.store(app, k, img) }
            }
            queue.finished(k)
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
    val act = anchor.context.activity() ?: return null
    val root = act.findViewById<ViewGroup>(android.R.id.content) ?: return null
    val density = act.resources.displayMetrics.density
    val outerDensity = Density(density)
    val composeView = ComposeView(act)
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
        val bmp = Bitmap.createBitmap(job.outW, job.outH, Bitmap.Config.ARGB_8888)
        composeView.draw(android.graphics.Canvas(bmp))
        img = if (Thumbs.isBlank(bmp)) null else bmp.asImageBitmap()
    } catch (_: Throwable) {
    } finally {
        runCatching { root.removeView(composeView) }
        runCatching { composeView.disposeComposition() }
    }
    return img
}
