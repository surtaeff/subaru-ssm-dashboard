package kg.forester.sg.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.GpsFix
import kg.forester.sg.data.Repo
import kg.forester.sg.data.SampleLog
import kg.forester.sg.data.Trip
import kg.forester.sg.data.TripState
import kg.forester.sg.service.Demo
import kg.forester.sg.service.GuardState
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot

/**
 * One moment of the demo loop, the same every time: what a board's preview (the presets' pictures, see Thumbs) shows
 * instead of the live readings. Mid-pull in fourth: about 110 km/h, boost 0.7 bar, the engine warm; a trip of 24 km.
 * A car without a turbine gets no boost, so its preview shows what that car would show.
 */
class PreviewData(turbo: Boolean, nowElapsed: Long = android.os.SystemClock.elapsedRealtime(), val car: ImageBitmap? = null) {
    val ecu: EcuSnapshot
    val tcu: TcuSnapshot
    val trip: TripState
    val gps: GpsFix
    val guard: GuardState
    /** The minute before the moment, for the charts. */
    val history: SampleLog<EcuSnapshot>
    val tcuHistory: SampleLog<TcuSnapshot>
    val metric: MetricCtx

    init {
        fun shaped(e: EcuSnapshot) = if (turbo) e else e.copy(mapKpa = e.mapKpa?.coerceAtMost(98f), wastegatePct = null)
        val (e, t) = Demo.ecu(T_PREVIEW)
        ecu = shaped(e)
        tcu = t
        val now = System.currentTimeMillis()
        trip = TripState(
            trip = Trip(startMs = now - 31 * 60_000L, endMs = now, distanceKm = 24.0, fuelL = 2.35, cityKm = 9.0, cityL = 1.1, hwyKm = 15.0, hwyL = 1.25),
            instLh = 11.6, instPer100 = 10.4, fuelLeftL = 38.0, fuelShare = 38f / 60f, rangeKm = 370.0,
        )
        gps = GpsFix(speedKmh = (ecu.speedKmh ?: 0).toFloat(), altitudeM = 812.0, accuracyM = 4f, satellites = 11, timeMs = now,
            bearing = 64f, lat = 42.8746, lon = 74.6122, arrivedMs = nowElapsed)
        guard = GuardState(iam = 1f, iamStart = 1f, fbkc = 0f, flkc = 0f, oilC = 92f, oilEstimated = true, turbo = turbo, turboCar = turbo,
            targetBoostKpa = if (turbo) 78f else null)
        // stamped as if read over the last minute, ten a second: the charts' window ends at «now»
        var stamp = nowElapsed - HISTORY_MS
        history = SampleLog(600) { stamp }
        tcuHistory = SampleLog(1200) { stamp }
        var k = T_PREVIEW - HISTORY_MS
        while (k <= T_PREVIEW) {
            val (pe, pt) = Demo.ecu(k)
            history.add(shaped(pe))
            tcuHistory.add(pt)
            k += 100
            stamp += 100
        }
        metric = MetricCtx(ecu, tcu, trip, gps, guard, emptyMap(), elapsedMs = nowElapsed)
    }

    companion object {
        /** 22 s into the demo's loop: the flat-out run, before the lift. */
        const val T_PREVIEW = 22_000L
        const val HISTORY_MS = 60_000L
    }
}

/** Set while a board is drawn for a preview: its cards read [PreviewData] instead of the live flows and stay still. */
val LocalFrozen = staticCompositionLocalOf<PreviewData?> { null }

/**
 * A board drawn as something other than what is saved for it: a preset's cards, Home's 3D block and dial designs, its
 * look. Only inside a preview; the screens themselves read the settings' flows.
 */
data class BoardShow(
    val key: String,
    val layout: String,
    val clusterSize: Int? = null,
    val dials: Pair<String, String>? = null,
    val look: BoardLook = BoardLook(),
    /** The scene behind the 3D car (SceneStyle), null = as set. */
    val scene: String? = null,
)

val LocalBoardShow = staticCompositionLocalOf<BoardShow?> { null }

/** The latest ECU readings, or the preview's moment. */
@Composable
fun liveState(): State<EcuSnapshot> = LocalFrozen.current?.let { f -> remember(f) { mutableStateOf(f.ecu) } } ?: Repo.live.collectAsState()

@Composable
fun tcuState(): State<TcuSnapshot?> = LocalFrozen.current?.let { f -> remember(f) { mutableStateOf<TcuSnapshot?>(f.tcu) } } ?: Repo.tcu.collectAsState()

@Composable
fun tripState(): State<TripState> = LocalFrozen.current?.let { f -> remember(f) { mutableStateOf(f.trip) } } ?: Repo.trip.collectAsState()

@Composable
fun gpsState(): State<GpsFix?> = LocalFrozen.current?.let { f -> remember(f) { mutableStateOf<GpsFix?>(f.gps) } } ?: Repo.gps.collectAsState()

@Composable
fun guardState(): State<GuardState> = LocalFrozen.current?.let { f -> remember(f) { mutableStateOf(f.guard) } } ?: Repo.guard.collectAsState()

/** [key]'s saved layout, or the one a preview shows. */
@Composable
fun boardLayoutState(key: String): State<String> =
    LocalBoardShow.current?.takeIf { it.key == key }?.let { s -> remember(s) { mutableStateOf(s.layout) } } ?: Repo.boardFlow(key).collectAsState()

/** Home's 3D block size, or the one a preview shows. */
@Composable
fun clusterSizeState(): State<Int> =
    LocalBoardShow.current?.clusterSize?.let { n -> remember(n) { mutableStateOf(n) } } ?: Repo.clusterSize.collectAsState()

/** Home's tachometer and speedometer designs, or the ones a preview shows. */
@Composable
fun dialStylesState(): State<Pair<String, String>> =
    LocalBoardShow.current?.dials?.let { d -> remember(d) { mutableStateOf(d) } } ?: Repo.dialStyles.collectAsState()

/** The look a preview draws [board] in; null outside a preview. */
@Composable
fun previewLook(board: String?): BoardLook? = LocalBoardShow.current?.takeIf { it.key == board }?.look

/** In a preview: [log]'s stand-in, the minute before the preview's moment. */
@Suppress("UNCHECKED_CAST")
fun <T : Any> PreviewData.logFor(log: SampleLog<T>): SampleLog<T> = when {
    log === Repo.history -> history as SampleLog<T>
    log === Repo.tcuHistory -> tcuHistory as SampleLog<T>
    else -> log
}

/**
 * The 3D block in a preview: the car from behind, standing still on a lit floor. The real one turns, drives and loads
 * its frames over a second; a picture needs none of that.
 */
@Composable
fun FrozenCar(car: ImageBitmap?, carShare: Float, carScale: Float, modifier: Modifier) {
    val accent = C.Violet
    val set = kg.forester.sg.data.SceneSettings.style.collectAsState().value
    val motorway = (LocalBoardShow.current?.scene?.let { kg.forester.sg.data.SceneStyle.of(it) } ?: set) == kg.forester.sg.data.SceneStyle.ROAD
    Box(modifier) {
        if (motorway) Box(Modifier.fillMaxSize().clipToBounds().drawWithCache {
            val road = kg.forester.sg.data.Road()
            val room = minOf(size.width * carShare.coerceIn(0.3f, 1f) * 0.9f, size.height * 0.84f * (car?.let { it.width / it.height.toFloat() } ?: 1f))
            road.set(size.width, size.height, room * carScale.coerceIn(0.3f, 1f) * 0.9f)
            val backdrop = NightBackdrop(size, NightBackdrop.MOTORWAY, plain = false, this, road, motorway = true)
            onDrawBehind { backdrop.draw(this, SceneFrame().apply { glow = 0.2f }) }
        })
        Canvas(Modifier.fillMaxSize()) {
            val floorY = size.height * 0.86f
            if (!motorway) drawRect(
                Brush.radialGradient(listOf(accent.copy(alpha = 0.34f), Color.Transparent), Offset(size.width / 2, floorY), size.width * 0.32f),
                Offset(0f, floorY - size.height * 0.3f), Size(size.width, size.height * 0.44f),
            )
            if (!motorway) drawLine(accent.copy(alpha = 0.5f), Offset(size.width * 0.2f, floorY), Offset(size.width * 0.8f, floorY), 1.5f)
            val img = car ?: return@Canvas
            val room = Size(size.width * carShare.coerceIn(0.3f, 1f) * 0.9f, size.height * 0.84f)
            val k = minOf(room.width / img.width, room.height / img.height) * carScale.coerceIn(0.3f, 1f)
            val w = (img.width * k).toInt().coerceAtLeast(1)
            val h = (img.height * k).toInt().coerceAtLeast(1)
            drawImage(img, IntOffset.Zero, IntSize(img.width, img.height),
                IntOffset(((size.width - w) / 2f).toInt(), (floorY - h).toInt()), IntSize(w, h))
        }
    }
}

/** A map in a preview: a View can't be drawn into a picture, so a still night map with a route stands in. */
@Composable
fun FrozenMap(modifier: Modifier) {
    val accent = C.Violet
    Canvas(modifier) {
        drawRoundRect(Color(0xFF0B1018), cornerRadius = androidx.compose.ui.geometry.CornerRadius(minOf(size.width, size.height) * 0.06f))
        val block = Color(0xFF141C28)
        val road = Color(0xFF23324A)
        val w = size.width
        val h = size.height
        // blocks between the streets, then the streets, then the route and the car's arrow
        for (i in 0..5) for (j in 0..3) {
            val x = w * (0.04f + i * 0.165f)
            val y = h * (0.05f + j * 0.245f)
            drawRect(block, Offset(x, y), Size(w * 0.13f, h * 0.19f))
        }
        for (i in 0..6) drawLine(road, Offset(w * (0.02f + i * 0.165f), 0f), Offset(w * (0.02f + i * 0.165f), h), h * 0.018f)
        for (j in 0..4) drawLine(road, Offset(0f, h * (0.02f + j * 0.245f)), Offset(w, h * (0.02f + j * 0.245f)), h * 0.018f)
        val route = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.5f, h * 0.98f); lineTo(w * 0.5f, h * 0.51f); lineTo(w * 0.82f, h * 0.51f); lineTo(w * 0.82f, h * 0.02f)
        }
        drawPath(route, accent, style = androidx.compose.ui.graphics.drawscope.Stroke(h * 0.03f, cap = androidx.compose.ui.graphics.StrokeCap.Round,
            join = androidx.compose.ui.graphics.StrokeJoin.Round))
        val c = Offset(w * 0.5f, h * 0.78f)
        val a = minOf(w, h) * 0.06f
        val arrow = androidx.compose.ui.graphics.Path().apply {
            moveTo(c.x, c.y - a); lineTo(c.x + a * 0.7f, c.y + a * 0.7f); lineTo(c.x, c.y + a * 0.35f); lineTo(c.x - a * 0.7f, c.y + a * 0.7f); close()
        }
        drawPath(arrow, Color.White)
    }
}

/** The car still for previews, decoded off the main thread once per model and paint. */
object PreviewCar {
    @Volatile private var kept: Pair<String, ImageBitmap?>? = null

    fun get(ctx: android.content.Context, model: String, paint: String): ImageBitmap? {
        // a pack arriving (the body itself instead of the SG5 stand-in) makes it read again, as CarFrames does
        val k = "$model|$paint|${kg.forester.sg.packs.PackFs.version.value}"
        kept?.takeIf { it.first == k }?.let { return it.second }
        val b: Bitmap? = runCatching { carStill(ctx, model, paint, side = false) }.getOrNull()
        val img = b?.asImageBitmap()
        kept = k to img
        return img
    }

    /** The presets window closed: the still goes (made again from its frames next time). */
    fun clear() {
        kept = null
    }
}
