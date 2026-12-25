package kg.forester.sg.ui

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.composables.icons.lucide.BellRing
import com.composables.icons.lucide.Car
import com.composables.icons.lucide.Columns2
import com.composables.icons.lucide.Lucide
import kg.forester.sg.data.DistanceUnits
import kg.forester.sg.data.NavFace
import kg.forester.sg.data.Repo
import kg.forester.sg.service.DgisDashboard
import kg.forester.sg.service.NavGuidance
import kg.forester.sg.service.Routing
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.views.MapView

/*
 * The 3D widget's navigation face (design spec F2): while a navigator guides, the widget shows a map with the next
 * manoeuvre, the speed, and what is left of the route. With 2GIS the map is 2GIS's own (it hands it to dashboards); with
 * Yandex, Google and the others it is our dark OpenStreetMap map with their hint over it: the live window of another app
 * cannot be put inside CarPulse (Android keeps that for the system). «Открыть рядом» puts the navigator itself beside us.
 */

private val FaceBg = Color(0xFF070B14)
private val Glass = Color(0xE6080B14)
private val Ink = Color(0xFFE2E6EE)

/** What the face shows of the route: the manoeuvre, the arrival, whose it is. */
private class FaceRoute(val turn: Shown?, val eta: NavFace.Eta, val source: String?, val pkg: String?)

@Composable
internal fun SceneNavFace(onCar: () -> Unit, span: FloatArray, speedShown: Boolean, m: Modifier) {
    val ctx = LocalContext.current
    val accent = C.Violet
    val hint by NavGuidance.hint.collectAsState()
    val dgis by DgisDashboard.info.collectAsState()
    val dgisFrame by DgisDashboard.frame.collectAsState()
    val progress by Routing.progress.collectAsState()
    val dg = dgis?.takeIf { it.guiding }
    val n = hint
    val p = progress
    val route = when {
        dg != null -> FaceRoute(
            dg.maneuverDistance.takeIf { it.isNotEmpty() }?.let {
                val k = DgisDashboard.kind(dg.maneuverIcon)
                Shown(DistanceUnits.navText(it), dg.maneuverDescription.ifEmpty { turnWords(k) }, if (k == null) n?.icon else null, k)
            },
            // each field as what it is: 2GIS's «1:05» left is no arrival time (see NavFace.etaOf)
            NavFace.etaOf(dg.total, dg.remaining, dg.arrival), NavFace.appName(DgisDashboard.PKG), DgisDashboard.PKG,
        )
        n != null -> FaceRoute(
            // the navigator's own arrow picture; with none, one from its words
            Shown(DistanceUnits.navText(n.title), n.text, n.icon, if (n.icon == null) NavFace.kindOf(n.text) else null),
            // the arrival is in the sub-text (Yandex's own layout, Google); the manoeuvre's distance in the title is not the route's
            NavFace.eta(n.sub), NavFace.appName(n.pkg), n.pkg,
        )
        p != null -> FaceRoute(
            p.next?.let { nx -> Shown(Routing.distanceText(p.toNextM), Routing.say(nx) + nx.road.takeIf { it.isNotEmpty() }?.let { ", $it" }.orEmpty(), null, Routing.kind(nx)) },
            NavFace.Eta(p.leftM, (p.leftS / 60).toInt().coerceAtLeast(1), null), "CarPulse", null,
        )
        else -> null
    }
    // the progress bar: what was left when this guidance began
    var startM by remember { mutableStateOf<Double?>(null) }
    val leftM = route?.eta?.leftM
    LaunchedEffect(route == null, leftM) {
        if (route == null) startM = null
        else if (leftM != null && (startM == null || leftM > startM!!)) startM = leftM
    }

    BoxWithConstraints(m.clip(RoundedCornerShape(18.dp)).background(FaceBg)) {
        val own = dgisFrame?.takeIf { dg != null }?.first
        val d = LocalDensity.current
        val wPx = with(d) { maxWidth.toPx() }
        val hPx = with(d) { maxHeight.toPx() }
        // 2GIS's own map at this size while it guides
        LaunchedEffect(dg != null, wPx.toInt(), hPx.toInt()) {
            DgisDashboard.frames(if (dg != null) Triple(wPx.toInt(), hPx.toInt(), (d.density * 160).toInt()) else null)
        }
        DisposableEffect(Unit) { onDispose { DgisDashboard.frames(null) } }
        if (own != null) {
            val img = remember(own) { own.asImageBitmap() }
            Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else FaceMap(accent, Modifier.fillMaxSize())

        // the edges darkened, so the cards over the map read
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.verticalGradient(0f to FaceBg.copy(alpha = 0.55f), 0.25f to Color.Transparent, 0.7f to Color.Transparent, 1f to FaceBg.copy(alpha = 0.85f)))
        }
        val edge = (maxHeight * 0.05f).coerceIn(8.dp, 16.dp)
        val big = maxHeight >= 200.dp
        // the dials over the card's sides (free layout): the map goes under them, the cards keep between them
        val clear = Modifier.padding(start = maxWidth * span[0], end = maxWidth * (1f - span[1]))
        val clearW = maxWidth * (span[1] - span[0])

        // the manoeuvre: on an accent card, top left
        route?.turn?.let { t -> ManoeuvreCard(t, accent, big, Modifier.align(Alignment.TopStart).then(clear).padding(edge).widthIn(max = clearW * 0.55f)) }
        // the speed, and the limit where 2GIS gives one (Yandex gives none: it is left out rather than guessed)
        SpeedAndLimit(dg?.speedLimit?.takeIf { it > 0.0 }, dg?.overLimit == true, big, speedShown, Modifier.align(Alignment.TopEnd).then(clear).padding(edge))

        // no notification access: no navigator's hint can come; the bar says so, with the way to allow it. Asked again
        // each time the screen comes back (from the system's settings after «Разрешить», or access taken away there)
        var resumed by remember { mutableStateOf(0) }
        val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        DisposableEffect(owner) {
            val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumed++ }
            owner.lifecycle.addObserver(o)
            onDispose { owner.lifecycle.removeObserver(o) }
        }
        val allowed = remember(resumed) { kg.forester.sg.service.MediaSessions.allowed(ctx) }

        EtaBar(route, startM, accent, !allowed, onCar, Modifier.align(Alignment.BottomCenter).then(clear).fillMaxWidth().padding(edge))
    }
}

/** Our own map for the face: the «Ночная» OSM colours, turned along the course, the car's arrow in the accent. */
@Composable
private fun FaceMap(accent: Color, m: Modifier) {
    val ctx = LocalContext.current
    val map = rememberOsmMap {
        setTileSource(TileSourceFactory.MAPNIK)
        setMultiTouchControls(false)
        isClickable = false
        isTilesScaledToDpi = true
        zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
        overlayManager.tilesOverlay.setColorFilter(mapRecolour(Color(0xFF0A111E), Color(0xFF3D5172)))
        overlayManager.tilesOverlay.loadingBackgroundColor = FaceBg.toArgb()
        overlayManager.tilesOverlay.loadingLineColor = FaceBg.toArgb()
    }
    if (map == null) { Box(m.background(FaceBg)); return }
    FaceMapOn(map, accent, m)
    var choosing by remember { mutableStateOf(false) }
    if (choosing) DestinationDialog { choosing = false }
    // a tap on the map: «Куда едем», as on the cluster card; the down stays unconsumed for the screen's long press
    Box(m.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
            if (up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) choosing = true
        }
    })
}

@Composable
private fun FaceMapOn(map: MapView, accent: Color, m: Modifier) {
    val ctx = LocalContext.current
    val gps by Repo.gps.collectAsState()
    val rig = remember { CameraRig(map) }
    DisposableEffect(rig) { onDispose { SmoothDriver.drop(rig) } }
    LaunchedEffect(gps) {
        val g = gps ?: return@LaunchedEffect
        rig.onFix(g)
        // a route picked in «Куда едем» follows the car here too
        if (g.lat != null && g.lon != null) { Routing.init(ctx); Routing.follow(g) }
    }
    BoxWithConstraints(m) {
        val d = LocalDensity.current
        val wPx = with(d) { maxWidth.toPx() }
        val hPx = with(d) { maxHeight.toPx() }
        // a short card (the band between the dials): the car higher, clear of the arrival bar
        val carY = hPx * if (maxHeight < 260.dp) 0.46f else 0.64f
        val fit = remember(wPx, hPx) { CameraAnchor(wPx.toInt(), hPx.toInt(), wPx / 2f, carY) }
        DisposableEffect(fit) {
            if (map.zoomLevelDouble != 16.5) map.controller.setZoom(16.5)
            map.setMapCenterOffset(fit.centerOffsetX, fit.centerOffsetY)
            rig.use(fit)
            onDispose {}
        }
        val moved = remember(rig, fit) { Modifier.cameraMap(rig, fit) }
        AndroidView({ map }, moved)
        Canvas(Modifier.fillMaxSize()) {
            drawCar(Offset(size.width / 2f, carY), (size.minDimension * 0.055f).coerceIn(9f, 36f), accent)
        }
        if (gps?.lat == null) {
            val why by Repo.gpsStatus.collectAsState()
            T(why.ifEmpty { "ждём GPS" }, 13.sp, Ink, maxLines = 1,
                modifier = Modifier.align(Alignment.Center).padding(top = 56.dp).clip(RoundedCornerShape(10.dp)).background(Glass).padding(horizontal = 10.dp, vertical = 4.dp))
        }
    }
}

/** The next manoeuvre: its arrow, the distance big, the street under it, on a card in the accent colour. */
@Composable
private fun ManoeuvreCard(t: Shown, accent: Color, big: Boolean, m: Modifier) {
    val vec = turnIcon(t.kind)
    val pic = remember(t.icon) { t.icon?.asImageBitmap() }
    val ink = C.OnAccent
    Row(
        m.clip(RoundedCornerShape(16.dp)).background(Brush.verticalGradient(listOf(accent, lerpColor(accent, Color.Black, 0.18f))))
            .padding(start = 10.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = if (big) 44.dp else 34.dp
        if (vec != null) Icon(vec, null, tint = ink, modifier = Modifier.size(icon))
        else if (pic != null) Image(pic, null, Modifier.size(icon), colorFilter = ColorFilter.tint(ink, BlendMode.SrcIn))
        if (vec != null || pic != null) Spacer(Modifier.width(10.dp))
        Column {
            if (t.title.isNotEmpty()) T(t.title, if (big) 30.sp else 22.sp, ink, FontWeight.Bold, maxLines = 1)
            if (t.text.isNotEmpty()) T(t.text, if (big) 15.sp else 13.sp, ink.copy(alpha = 0.85f), maxLines = 1)
        }
    }
}

private fun lerpColor(a: Color, b: Color, k: Float) = androidx.compose.ui.graphics.lerp(a, b, k)

/** The car's speed in big digits; the road's limit beside it in a red ring, when 2GIS gives one. */
@Composable
private fun SpeedAndLimit(limitKmh: Double?, over: Boolean, big: Boolean, speedShown: Boolean, m: Modifier) {
    val live = Repo.live.collectAsState()
    val speed by rememberDigits { live.value.speedKmh?.let { DistanceUnits.speed(it).toString() } ?: "—" }
    Row(m, verticalAlignment = Alignment.CenterVertically) {
        // a speedometer card lying over this one shows the speed already
        if (speedShown) Column(
            Modifier.clip(RoundedCornerShape(14.dp)).background(Glass).border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            T(speed, if (big) 30.sp else 22.sp, if (over) Color(0xFFFF5252) else Color.White, FontWeight.Bold, maxLines = 1)
            T(DistanceUnits.speedUnit, 11.sp, Ink.copy(alpha = 0.6f), maxLines = 1)
        }
        if (limitKmh != null) {
            Spacer(Modifier.width(8.dp))
            val r = if (big) 48.dp else 38.dp
            Box(
                Modifier.size(r).clip(CircleShape).background(Color.White).border(r * 0.11f, Color(0xFFE53935), CircleShape),
                contentAlignment = Alignment.Center,
            ) { T("%.0f".format(DistanceUnits.speed(limitKmh)), if (big) 17.sp else 14.sp, if (over) Color(0xFFE53935) else Color.Black, FontWeight.Bold, maxLines = 1) }
        }
    }
}

/**
 * The bottom bar: distance and time left, the progress, the arrival, whose route it is, then «Открыть рядом» and the
 * way back to the car. With no route, how to get one.
 */
@Composable
private fun EtaBar(route: FaceRoute?, startM: Double?, accent: Color, needAccess: Boolean, onCar: () -> Unit, m: Modifier) {
    val ctx = LocalContext.current
    Row(
        m.clip(RoundedCornerShape(14.dp)).background(Glass).border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val e = route?.eta
        // what the bar says takes the room the two buttons leave: on a narrow card it is cut short, the buttons (the
        // only way back to the car while the navigator guides) keep their size
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (route == null && needAccess) {
                Icon(Lucide.BellRing, null, tint = accent, modifier = Modifier.size(20.dp))
                T("Разрешите доступ к уведомлениям, чтобы видеть подсказки навигатора", 14.sp, Ink.copy(alpha = 0.85f), maxLines = 2, modifier = Modifier.weight(1f))
                Box(
                    Modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).background(accent)
                        .tapClickable(onClick = {
                            runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }).padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) { T("Разрешить", 14.sp, C.OnAccent, FontWeight.SemiBold, maxLines = 1) }
            } else if (route == null) {
                T("Маршрута нет: нажмите на карту или откройте навигатор", 14.sp, Ink.copy(alpha = 0.75f), maxLines = 1, modifier = Modifier.weight(1f))
            } else {
                e?.leftM?.let { T(distanceLeft(it), 18.sp, Color.White, FontWeight.Bold, maxLines = 1) }
                e?.leftMin?.let { T(NavFace.durationText(it), 18.sp, Color.White, FontWeight.Medium, maxLines = 1) }
                val prog = NavFace.progress(startM, e?.leftM)
                if (prog != null) Box(Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.16f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(prog.coerceAtLeast(0.02f)).clip(RoundedCornerShape(3.dp)).background(accent))
                } else Spacer(Modifier.weight(1f))
                e?.arrival?.let { T(it, 18.sp, Color.White, FontWeight.Medium, maxLines = 1) }
                route.source?.let { T(it, 13.sp, Ink.copy(alpha = 0.65f), maxLines = 1) }
            }
        }
        // the navigator in the other half of the screen: the honest way to have its own map beside the gauges
        val pkg = route?.pkg ?: Repo.settings.mapApp.ifEmpty { null }
        BarButton(Lucide.Columns2, "Открыть рядом") {
            if (pkg != null) kg.forester.sg.data.Shortcuts.launch(ctx, kg.forester.sg.data.Shortcut(0, NavFace.appName(pkg) ?: pkg, pkg, "navigation", split = true))
            else openNavigator(ctx)
        }
        BarButton(Lucide.Car, "Машина", onCar)
    }
}

/** «4,2 км» / «850 м» for what is left of the route, in the driver's units. */
private fun distanceLeft(m: Double): String = Routing.distanceText(m)

@Composable
private fun BarButton(icon: androidx.compose.ui.graphics.vector.ImageVector, what: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.08f)).tapClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, what, tint = Ink, modifier = Modifier.size(22.dp)) }
}
