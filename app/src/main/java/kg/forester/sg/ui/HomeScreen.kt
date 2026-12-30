package kg.forester.sg.ui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.layout.aspectRatio
import com.composables.icons.lucide.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kg.forester.sg.data.Repo
import kg.forester.sg.data.lhNow

/** Names and icons of the home cards, for the settings list. */
/** The home cards' names, with the SensorBox outputs' widgets set up now. */
val HomeTileInfo: Map<String, Pair<String, androidx.compose.ui.graphics.vector.ImageVector>> get() = (HomeTileBase + outWidgetNames())
    .let { m -> if (!kg.forester.sg.data.DistanceUnits.miles) m else m.mapValues { (_, v) -> kg.forester.sg.data.DistanceUnits.label(v.first) to v.second } }
    .let { m -> if (!kg.forester.sg.data.Mixture.lambda) m else m.mapValues { (_, v) -> kg.forester.sg.data.Mixture.label(v.first) to v.second } }
    // the 3D car is for every car (a make nobody can name gets the stand-in); the night road only for another make
    .let { if (kg.forester.sg.data.CarKind.other.value) it else it - kg.forester.sg.data.HomeLayout.ROAD }

private val HomeTileBase: Map<String, Pair<String, androidx.compose.ui.graphics.vector.ImageVector>> = linkedMapOf(
    "coolant" to ("Темп. ОЖ" to Lucide.Thermometer),
    "intake" to ("Темп. впуска" to Lucide.ThermometerSnowflake),
    "battery" to ("Напряжение" to Lucide.BatteryCharging),
    "throttle" to ("Дроссель" to Lucide.Disc),
    "maf" to ("MAF" to Lucide.Wind),
    "afr" to ("AFR" to Lucide.Flame),
    "afcorr" to ("Коррекция A/F" to Lucide.SlidersHorizontal),
    "aflearn" to ("Обучение A/F" to Lucide.Brain),
    "timing" to ("УОЗ" to Lucide.Zap),
    "knock" to ("Откат по детонации" to Lucide.AudioWaveform),
    "inj" to ("Впрыск" to Lucide.Syringe),
    "wgdc" to ("Wastegate" to Lucide.Tornado),
    "fuel" to ("Расход, л/ч" to Lucide.Fuel),
    "boost" to ("Наддув" to Lucide.Fan),
    "gps" to ("GPS" to Lucide.Satellite),
    "pedal" to ("Педаль газа" to Lucide.ChevronsUp),
    "avcs" to ("AVCS" to Lucide.Timer),
    "map" to ("Абс. давление" to Lucide.Gauge),
    "atm" to ("Атм. давление" to Lucide.Cloudy),
    "alt" to ("Генератор" to Lucide.Activity),
    "atf" to ("Темп. ATF" to Lucide.ThermometerSun),
    "per100" to ("Расход, л/100" to Lucide.Fuel),
    "range" to ("Запас хода" to Lucide.Milestone),
    "tach" to ("Тахометр" to Lucide.Gauge),
    "speedo" to ("Спидометр" to Lucide.Gauge),
    "car3d" to ("3D-машина" to Lucide.Car),
    "minimap" to ("Мини-карта" to Lucide.Map),
    kg.forester.sg.data.HomeLayout.ROAD to ("Ночная дорога" to Lucide.Route),
) + ExtraCards + kg.forester.sg.data.MORE_VALUES.mapNotNull { id -> Metrics.of(id, emptyList())?.let { id to (it.name to it.icon) } } +
    Metrics.lpgValues.associate { it.id to (it.name to it.icon) }

@Composable
fun HomeScreen() {
    // the live data goes down as State objects and each card reads only its own number (see [pick]): a new reading
    // recomposes the cards whose number changed, not the whole screen with all its cards on every tick
    val live = liveState()
    val gps = gpsState()
    val trip = tripState()
    val tcu = tcuState()
    val saved by boardLayoutState(kg.forester.sg.data.HomeLayout.board.key)
    val clusterSize by clusterSizeState()
    val car = LocalCar.current
    // another make with no turbo known: the layout without boost until something is saved (see HomeLayout.forCar)
    val carTurbo by Repo.carTurbo.collectAsState()
    val otherObd by kg.forester.sg.data.CarKind.other.collectAsState()
    val obd by Repo.obdMode.collectAsState()
    val oldUnit by Repo.oldUnitCards.collectAsState()
    val layout = remember(saved, car.small, carTurbo, otherObd, obd, oldUnit) { kg.forester.sg.data.HomeLayout.effective(saved, car.small) }
    // the night road is another make's card: on a Subaru it waits, switched off, in a layout saved with it
    // and the cards of switched-off add-ons (Настройки → «Дополнения») the same way: hidden here, kept in the layout
    val addons by kg.forester.sg.addons.Addons.state.collectAsState()
    val cards = remember(layout, otherObd, addons.on) {
        kg.forester.sg.addons.CardOwners.hide(
            kg.forester.sg.data.HomeLayout.parse(layout).map { if (it.id == kg.forester.sg.data.HomeLayout.ROAD && !otherObd) it.copy(on = false) else it },
            kg.forester.sg.addons.Addons::cardAllowed,
        )
    }
    val columns = remember(cards, car.small) { kg.forester.sg.data.HomeLayout.columnsFor(cards, car.small) }
    val rows = remember(cards, columns) { kg.forester.sg.data.HomeLayout.rows(cards, columns) }
    // a tachometer / speedometer added as its own card leaves the 3D block
    val tachCard = cards.any { it.id == "tach" && it.on }
    val speedoCard = cards.any { it.id == "speedo" && it.on }
    val clusterW = kg.forester.sg.data.HomeLayout.clusterWeight(clusterSize)

    // long press on any card (or the pencil on the 3D block) switches to editing right here
    var edit by remember { mutableStateOf(false) }
    val longPress = Modifier.onLongPressBuzz { edit = true }
    androidx.activity.compose.BackHandler(enabled = edit) { edit = false }

    val preview = LocalFrozen.current != null
    var tip by remember { mutableStateOf(!Repo.settings.homeTipSeen && !preview) }
    if (edit && onTrial(kg.forester.sg.data.HomeLayout.board.key)) edit = false
    val swap = remember { RowSwap(HomeEdit) }
    androidx.compose.runtime.LaunchedEffect(rows, edit) { swap.drop() }
    PresetUndoBar(kg.forester.sg.data.HomeLayout.board.key)
    if (kg.forester.sg.data.HomeLayout.board.isFree(layout)) {
        // free layout: the 3D car, the tachometer and the speedometer are cards like the others, anything can
        // go anywhere and over anything; the area keeps its size with the edit bar or the tip over it
        val header: (@Composable () -> Unit)? = when {
            edit -> ({ HomeEditBar { edit = false } })
            tip -> ({ HomeTip { tip = false; Repo.settings.homeTipSeen = true } })
            else -> null
        }
        FreeFrame(header, Modifier.fillMaxSize(), editing = edit) { m ->
            FreeArea(
                // the 3D car is the backdrop: always under the other cards
                HomeEdit, kg.forester.sg.data.HomeLayout.parse(layout).filter { it.on && it.id in HomeTileInfo }.sortedBy { if (it.id == "car3d") 0 else 1 },
                edit, HomeTileInfo, longPress, m,
            ) { t, mm -> HomeTile(t.id, t.style, live, trip, gps, tcu, mm) }
        }
        return
    }
    // a card's name, its number and the bar with some room
    val cardHeight = car.label.lineDp() + car.value.lineDp() + 34.dp
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        // a short screen with several rows of cards (1024×600): the 3D block gives up some of its height, down to 0.55
        // of the size picked in the settings, so the cards keep their name and number at full size; a roomy screen keeps it
        val rowsRoom = maxHeight - 12.dp * rows.size
        val rowWidth = maxWidth
        val clusterShare = if (clusterW > 0f && rows.isNotEmpty()) ((rowsRoom / cardHeight - rows.size) / clusterW).coerceIn(0.55f, 1f) else 1f
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (edit) HomeEditBar { edit = false }
            else if (tip) HomeTip { tip = false; Repo.settings.homeTipSeen = true }
            if (clusterW > 0f) HomeCluster(live, tachCard, speedoCard, edit, { edit = true }, longPress,
                Modifier.weight(clusterW * clusterShare).fillMaxWidth())
            // the block with the car first, then a row of cards a frame
            rows.forEachIndexed { rowAt, row ->
                val rowOn = rememberLater(rowAt + 1)
                Row(Modifier.weight(1f).fillMaxWidth().zIndex(swap.level(row)), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (rowOn) RowNames(row, HomeTileInfo, columns, rowWidth) {
                        row.forEach { t ->
                            // keyed by the card: one moved along its row keeps its state (the open edit menu goes with it)
                            androidx.compose.runtime.key(t.id) {
                                Box(Modifier.weight(t.span.toFloat()).fillMaxHeight().zIndex(swap.level(t))
                                    .then(if (edit) Modifier.swappedByDrag(swap, t.id, rows) else longPress)) {
                                    HomeTile(t.id, t.style, live, trip, gps, tcu, Modifier.fillMaxSize())
                                    if (edit) TileEditOverlay(HomeEdit, t, HomeTileInfo[t.id]?.first ?: "")
                                }
                            }
                        }
                    }
                    val used = row.sumOf { it.span }
                    if (used < columns) Spacer(Modifier.weight((columns - used).toFloat()))
                }
            }
            if (clusterW == 0f && rows.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    T(if (edit) "Добавьте виджеты кнопкой «Добавить»" else "Виджетов нет: нажмите и удерживайте здесь, чтобы настроить", car.secondary, C.Sub,
                        modifier = longPress)
                }
            }
        }
    }
}

/**
 * [f] of the state's current value, read so that only a change of the result recomposes the caller: a card with the
 * coolant temperature is left alone while the rpm changes several times a second.
 */
@Composable
internal fun <S, R> State<S>.pick(f: (S) -> R): R = slot(f = f).value

/** The same as a State, to hand down: then not even the caller recomposes, only what reads it. */
@Composable
internal fun <S, R> State<S>.slot(key: Any? = null, f: (S) -> R): State<R> =
    remember(this, key) { androidx.compose.runtime.derivedStateOf(androidx.compose.runtime.structuralEqualityPolicy()) { f(value) } }

/** The "cluster": tachometer, the car on the road, speedometer. */
@Composable
private fun HomeCluster(
    live: State<kg.forester.sg.ssm.EcuSnapshot>, tachCard: Boolean, speedoCard: Boolean, edit: Boolean, onEdit: () -> Unit,
    longPress: Modifier, modifier: Modifier,
) {
    var stylePick by remember { mutableStateOf<String?>(null) }
    val styles by dialStylesState()
    Panel(modifier.then(longPress), padding = 0.dp) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            // dials as big as the block is tall, but never wider than ~27 % each; the car gets the room between
            val d = minOf(maxHeight - 20.dp, (maxWidth - 28.dp) * 0.27f)
            val carShare = ((maxWidth - (d + 14.dp) * 2) / maxWidth).coerceIn(0.3f, 1f)
            // the car in 3D between the dials (a car nobody can name gets the stand-in, see car3dShown)
            // in a layer of its own: the car's frames (road, flames) redraw the car, not the dials and the cards;
            // with «3D-автомобиль» off in «Дополнениях» the band keeps the dials and no frame is read
            if (kg.forester.sg.addons.Addons.state.collectAsState().value.on.contains(kg.forester.sg.addons.AddonCatalog.CAR3D))
                LiveCar(live, carShare, 1f, Modifier.fillMaxSize().graphicsLayer())
            val gap = 14.dp
            // long press on a gauge: pick its design (NFS Underground style custom gauges)
            if (!tachCard) Box(Modifier.align(Alignment.CenterStart).padding(start = gap).size(d)
                .pointerInput(Unit) { detectTapGestures(onLongPress = { stylePick = "tach" }) }) {
                LiveDial(live, true, styles.first, Modifier.fillMaxSize())
            }
            if (!speedoCard) Box(Modifier.align(Alignment.CenterEnd).padding(end = gap).size(d)
                .pointerInput(Unit) { detectTapGestures(onLongPress = { stylePick = "speedo" }) }) {
                LiveDial(live, false, styles.second, Modifier.fillMaxSize())
            }
            stylePick?.let { which ->
                DialStylePicker(which, Modifier.align(if (which == "tach") Alignment.CenterStart else Alignment.CenterEnd)) { stylePick = null }
            }
            // the pencil stays small in the corner; the area that takes the tap round it is 48 dp
            if (!edit) Box(
                Modifier.align(Alignment.TopEnd).padding(1.dp).size(48.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onEdit),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(C.Card.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                    Icon(Lucide.Pencil, "Настроить главный экран", tint = C.Sub, modifier = Modifier.size(16.dp))
                }
            }
            else Box(Modifier.matchParentSize().border(2.dp, C.Purple, Rounded))
            // one tap for all the cards' lowest and highest: only while there is something to forget
            if (!edit && Repo.settings.feature("minmax") && LocalFrozen.current == null && rememberRangesKept()) Box(
                Modifier.align(Alignment.TopEnd).padding(top = 1.dp, end = 49.dp).size(48.dp).clip(RoundedCornerShape(12.dp)).clickable { resetRanges() },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(C.Card.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                    Icon(Lucide.RotateCcw, "Сбросить мин/макс", tint = C.Sub, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** Some card has a lowest and a highest kept: changes only when the first one comes or all of them go. */
@Composable
private fun rememberRangesKept(): Boolean {
    val trip = Repo.tripRange.collectAsState()
    return remember { androidx.compose.runtime.derivedStateOf { trip.value.isNotEmpty() } }.value
}

/** The 3D car; it reads the readings where it draws them, a new one recomposes nothing. */
@Composable
private fun LiveCar(live: State<kg.forester.sg.ssm.EcuSnapshot>, carShare: Float, carScale: Float, modifier: Modifier) {
    LocalFrozen.current?.let { f -> FrozenCar(f.car, carShare, carScale, modifier); return }
    Box(modifier) {
        CarViewer(live, Modifier.fillMaxSize().graphicsLayer(), carShare = carShare, carScale = carScale)
        // the body still on its way after the update (a pack, «Дополнения»): which, how far, a retry
        CarPackStatus(Modifier.align(Alignment.BottomCenter))
    }
}

/** The tachometer ([tach]) or the speedometer in the design [style], reading only its own value. */
@Composable
private fun LiveDial(live: State<kg.forester.sg.ssm.EcuSnapshot>, tach: Boolean, style: String, modifier: Modifier) {
    // the same design object while the id (and the theme) stays: the dial keeps its drawn face for it
    val st = remember(style, C.theme) { dialStyle(style) }
    val engine by Repo.engineProfile.collectAsState()
    if (tach) {
        val rpm = live.slot { it.rpm?.toFloat() }
        val range = tripRangeState("rpm", rpm)
        Dial(rpm, engine.rpmTop, 1000f, 1000f, "об/мин", "x1000", redFrom = engine.rpmRedFrom, modifier, st, range = { range.value }, name = "Обороты")
    } else {
        val speed = live.slot { kg.forester.sg.data.SpeedShown.kmh(it)?.toFloat()?.let { v -> kg.forester.sg.data.DistanceUnits.speed(v) } }
        val range = tripRangeState("speed", speed)
        val gear = if (st.lens) rememberLensGear() else null
        Dial(speed, kg.forester.sg.data.DistanceUnits.top(kg.forester.sg.data.DistanceUnits.Kind.SPEED, 200f), kg.forester.sg.data.DistanceUnits.speedStep(), 1f, kg.forester.sg.data.DistanceUnits.speedUnit, null, redFrom = null, modifier, st, range = { range.value }, minMark = false, name = "Скорость", gear = gear)
    }
}

@Composable
private fun HomeTile(
    id: String, st: String, live: State<kg.forester.sg.ssm.EcuSnapshot>, trip: State<kg.forester.sg.data.TripState>,
    gps: State<kg.forester.sg.data.GpsFix?>, tcu: State<kg.forester.sg.ssm.TcuSnapshot?>, m: Modifier,
) {
    if (id.startsWith("outw_")) { OutputWidget(id, m); return }
    val (title, icon) = HomeTileInfo[id] ?: return
    WantsTcu(id, st)
    if (id in ExtraCards) { ExtraCard(id, "home.$id", m, st); return }
    // a pre-1999 unit: the throttle and the airflow come in volts, the probe for the AFR (see SsmP1Defs.standIn)
    val avail by Repo.rrAvailable.collectAsState()
    if (kg.forester.sg.ssm.SsmP1Defs.standIn(id, avail) != null) { CommonCard(id, st, icon, null, avail, m); return }
    when (id) {
        "minimap" -> if (LocalFrozen.current != null) FrozenMap(m) else MiniMapCard(st, m) { HomeEdit.setStyle("minimap", it) }
        // a preset's picture (Frozen): the still car of LiveCar, not the scene with its live 3D, 2GIS and turn hints
        "car3d" -> if (LocalFrozen.current != null) Panel(m, padding = 0.dp) { LiveCar(live, 1f, carScaleOf(st), Modifier.fillMaxSize().graphicsLayer()) }
            else CarSceneTile(live, carScaleOf(st), m)
        kg.forester.sg.data.HomeLayout.ROAD -> NightRoadCard(live, trip, m)
        "tach", "speedo" -> {
            val styles by dialStylesState()
            androidx.compose.foundation.layout.BoxWithConstraints(m, contentAlignment = Alignment.Center) {
                val d = minOf(maxWidth, maxHeight)
                // "" = the design picked for this gauge in the 3D block
                LiveDial(live, id == "tach", st.ifEmpty { if (id == "tach") styles.first else styles.second }, Modifier.size(d))
            }
        }
        "coolant" -> BarCard(st, "home.$id", icon, title, live.slot { it.coolantC?.toFloat() }, 40f, 110f, "°C", "%.0f", m, rule = Warn.of("coolant"))
        "intake" -> BarCard(st, "home.$id", icon, title, live.slot { it.intakeC?.toFloat() }, -20f, 70f, "°C", "%.0f", m, rule = Warn.of("intake"))
        "battery" -> BarCard(st, "home.$id", icon, title, live.slot { it.batteryV }, 10f, 15f, "В", "%.1f", m, rule = Warn.of("battery"))
        "throttle" -> BarCard(st, "home.$id", icon, title, live.slot { it.throttlePct }, 0f, 100f, "%", "%.0f", m)
        "maf" -> BarCard(st, "home.$id", icon, title, live.slot { it.mafGs }, 0f, mafTop, "г/с", "%.1f", m)
        "afr" -> {
            // a constant 14.7 from an ECU with no A/F sensor is no reading; 11.1–11.3 on boost is the stock sensor's floor
            val noWb by kg.forester.sg.service.RulesHost.noWideband.collectAsState()
            // as the driver chose to see it, AFR or λ (see Mixture); the floor below is judged in AFR, as read
            val afr = live.slot(noWb) { if (noWb) null else kg.forester.sg.data.Mixture.shown(it.afr) }
            val floor = live.pick { e -> e.afr?.let { it in 11.1f..11.35f } == true && (e.gaugeKpa ?: 0f) > 30f }
            val mx = kg.forester.sg.data.Mixture
            val guard = guardState()
            val waiting by remember { androidx.compose.runtime.derivedStateOf { guard.value.afrWaiting } }
            BarCard(st, "home.$id", icon, title, afr, mx.shown(10f), mx.shown(20f), "", mx.format("%.1f"), m, empty = if (noWb) "нет ШДК" else "—",
                extra = if (floor) "предел штатного датчика, смесь может быть богаче" else if (waiting) "датчик ещё не прогрет" else null)
        }
        "afcorr" -> BarCard(st, "home.$id", icon, title, live.slot { it.afCorrPct }, -25f, 25f, "%", "%+.1f", m, rule = Warn.of("afcorr"))
        "aflearn" -> BarCard(st, "home.$id", icon, title, live.slot { it.afLearnPct }, -25f, 25f, "%", "%+.1f", m, rule = Warn.of("aflearn"))
        "timing" -> BarCard(st, "home.$id", icon, title, live.slot { it.timingDeg }, -10f, 50f, "°", "%.1f", m)
        // the card says what the menu says (uxfix #16): «Откат по детонации» in both, the card said «Детонация»
        "knock" -> BarCard(st, "home.$id", icon, title, live.slot { it.knockDeg }, -10f, 2f, "°", "%.1f", m, rule = Warn.of("knock"))
        "inj" -> BarCard(st, "home.$id", icon, title, live.slot { it.injPwMs }, 0f, 20f, "мс", "%.2f", m)
        "wgdc" -> BarCard(st, "home.$id", icon, title, live.slot { it.wastegatePct }, 0f, 100f, "%", "%.0f", m)
        // the two «Расход» cards told apart by the title (uxfix #16)
        "fuel" -> BarCard(st, "home.$id", icon, title, trip.slot { it.lhNow?.toFloat() }, 0f, 40f, "л/ч", "%.1f", m)
        "boost" -> BarCard(st, "home.$id", icon, title, live.slot { it.boostBar }, 0f, boostTop, "бар", "%.2f", m)
        "gps" -> BarCard(st, "home.$id", icon, title, gps.slot { g -> g?.speedKmh?.let { kg.forester.sg.data.DistanceUnits.speed(it) } }, 0f, kg.forester.sg.data.DistanceUnits.top(kg.forester.sg.data.DistanceUnits.Kind.SPEED, 200f), kg.forester.sg.data.DistanceUnits.speedUnit, "%.0f", m,
            extra = gps.pick { g -> g?.let { "спутников ${it.satellites}, ±${it.accuracyM.toInt()} м" } }
                ?: Repo.gpsStatus.collectAsState().value.ifEmpty { "нет сигнала" })
        "pedal" -> BarCard(st, "home.$id", icon, title, live.slot { it.pedalPct }, 0f, 100f, "%", "%.0f", m)
        "avcs" -> {
            // «AVCS: обе стороны»: the number stays the standard one (the right intake), the line under it gives the rest
            val guard = guardState()
            val sides by remember { androidx.compose.runtime.derivedStateOf {
                guard.value.let { g -> Metrics.avcsSidesText(g.avcsInL, live.value.avcsDeg, g.avcsExL, g.avcsExR, g.avcsOthersMissing, g.avcsOthersOld) }
            } }
            BarCard(st, "home.$id", icon, title, live.slot { it.avcsDeg }, -10f, 50f, "°", "%.0f", m, extra = sides)
        }
        "map" -> BarCard(st, "home.$id", icon, title, live.slot { kg.forester.sg.data.DistanceUnits.pressure(it.mapKpa) }, kg.forester.sg.data.DistanceUnits.pressure(20f), kg.forester.sg.data.DistanceUnits.pressure(220f), kg.forester.sg.data.DistanceUnits.pressureUnit, kg.forester.sg.data.DistanceUnits.format(kg.forester.sg.data.DistanceUnits.Kind.PRESSURE, "%.0f"), m)
        "atm" -> {
            val guard = guardState()
            val standIn by remember { androidx.compose.runtime.derivedStateOf { guard.value.atmStandIn } }
            BarCard(st, "home.$id", icon, title, live.slot { kg.forester.sg.data.DistanceUnits.pressure(it.baroKpa) }, kg.forester.sg.data.DistanceUnits.pressure(70f), kg.forester.sg.data.DistanceUnits.pressure(105f), kg.forester.sg.data.DistanceUnits.pressureUnit, kg.forester.sg.data.DistanceUnits.format(kg.forester.sg.data.DistanceUnits.Kind.PRESSURE, "%.0f"), m,
                extra = if (standIn) "датчик даёт невозможное число" else null)
        }
        "alt" -> BarCard(st, "home.$id", icon, title, live.slot { it.altDutyPct }, 0f, 100f, "%", "%.0f", m)
        "atf" -> BarCard(st, "home.$id", icon, title, tcu.slot { it?.atfC?.toFloat() }, 0f, 130f, "°C", "%.0f", m, rule = Warn.of("atf"))
        "per100" -> BarCard(st, "home.$id", icon, kg.forester.sg.data.DistanceUnits.label(title), trip.slot { t -> kg.forester.sg.data.DistanceUnits.consumption(t.instPer100)?.toFloat() }, 0f, kg.forester.sg.data.DistanceUnits.top(kg.forester.sg.data.DistanceUnits.Kind.CONSUMPTION, 30f), kg.forester.sg.data.DistanceUnits.consumptionUnit, "%.1f", m)
        "range" -> BarCard(st, "home.$id", icon, title + ABOUT_MARK, trip.slot { t -> kg.forester.sg.data.DistanceUnits.distance(t.rangeKm)?.toFloat() }, 0f, kg.forester.sg.data.DistanceUnits.top(kg.forester.sg.data.DistanceUnits.Kind.DISTANCE, 800f), kg.forester.sg.data.DistanceUnits.distanceUnit, "%.0f", m, rule = Warn.ofShown("range", kg.forester.sg.data.DistanceUnits.Kind.DISTANCE))
        // any other value of the common catalogue
        else -> CommonCard(id, st, icon, title, emptyList(), m)
    }
}

/** A home card of the common catalogue's value [id]; [title] null: the value's own name. */
@Composable
private fun CommonCard(id: String, st: String, icon: androidx.compose.ui.graphics.vector.ImageVector, title: String?, avail: List<kg.forester.sg.ssm.RrParam>, m: Modifier) {
    val ind = Metrics.of(id, avail) ?: return
    val ctx = rememberMetricCtx()
    val v = metricSlot(ctx, id to avail) { ind.read(it) }
    val said = saidOf(ctx, ind)
    BarCard(st, "home.$id", icon, (title ?: ind.name) + said.mark, v, ind.min, said.max, said.unit, ind.format, m.dimOld(ind, ctx),
        rule = ind.warnRule)
}

@Composable
private fun BigGauge(
    title: String, value: Float?, max: Float, unit: String, format: String, modifier: Modifier, min: Float = 0f,
) {
    Panel(modifier, padding = 10.dp) {
        Row(Modifier.fillMaxWidth().height(LocalCar.current.label.lineDp()), verticalAlignment = Alignment.CenterVertically) {
            FitText(title, nameSize(), Modifier.weight(1f), C.Sub)
            InfoButton(title)
        }
        RingGauge(
            ((value ?: min) - min) / (max - min), value?.let { format.format(it) } ?: "—", unit,
            Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun BarCard(
    style: String, info: String, icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, value: State<Float?>, min: Float, max: Float, unit: String, format: String, modifier: Modifier,
    rule: WarnRule = WarnRule(), extra: String? = null, empty: String = "—",
) {
    // from the reading itself, as it comes: the number goes at its own pace, the warning does not wait for it
    val warn by remember(value, rule) { androidx.compose.runtime.derivedStateOf { rule.hits(value.value) } }
    if (style.isNotEmpty()) {
        NeedleCard(CardValue(icon, title, null, min, max, unit, format, info, rule.above, live = value, warnRule = rule, note = extra.takeIf { info == "home.avcs" }), dialStyle(style), modifier.fillMaxHeight())
        return
    }
    // the screen's card style («Оформление»), when one is picked
    val look = LocalBoardLook.current
    if (look.tile != kg.forester.sg.data.TileStyle.CLASSIC) {
        LookCard(look, info.substringAfter('.'), icon, title, value, min, max, unit, format, modifier, info, rule, extra, empty)
        return
    }
    // the calm themes (design v2): one warning colour, no orange-to-red; the trip's extremes in colour only when they were
    // over the line, so a coloured number always means something
    val calm = C.palette.calm
    val color: Brush = if (warn) (if (calm) androidx.compose.ui.graphics.SolidColor(C.Warn) else Brush.horizontalGradient(listOf(C.Orange, C.Red))) else C.Accent
    fun hiColor(v: Float) = if (!calm) MaxMarkColor else if (rule.hits(v)) C.Warn else C.Sub
    fun loColor(v: Float) = if (!calm) MinMarkColor else if (rule.hits(v)) C.Warn else C.Sub
    // the widest number of the scale sets the font size, so «99 → 100» does not make the number jump in size
    val widest = remember(format, min, max) { listOf(format.format(min), format.format(max)).maxBy { it.length } }
    val text by rememberDigits { value.value?.let { format.format(it) } ?: empty }
    val noUnit by remember(value, empty) { androidx.compose.runtime.derivedStateOf { value.value == null && empty != "—" } }
    val from = remember(min, max) { kg.forester.sg.data.TileScale.origin(min, max) }
    val frac = remember(value, min, max) { androidx.compose.runtime.derivedStateOf { value.value?.let { ((it - min) / (max - min)).coerceIn(0f, 1f) } } }
    val rangeNow = if (extra == null) tripRangeState(info.substringAfter('.'), value) else null
    // a short note («спутников 12, ±4 м») goes beside the number, where the other cards have the trip's extremes: under it, it
    // took the number's height, and the card's number stood smaller than its neighbours'
    val beside = remember(extra) { extra != null && kg.forester.sg.data.tr(extra).length <= 28 }
    fun barRange(r: Pair<Float, Float>) = ((r.first - min) / (max - min)).coerceIn(0f, 1f) to ((r.second - min) / (max - min)).coerceIn(0f, 1f)
    val car = LocalCar.current
    val fullTitle = car.label.lineDp()
    val fullValue = car.value.lineDp()
    val rangeMax = car.secondary.value
    val valueSp = car.value.value
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxHeight()) {
        // one continuous scale from a low card (a saved four rows on 1024×600) to one with room for the tokens, with no
        // step at a threshold: a low card gives its padding, title and bar less room and the number more
        val low = ((maxHeight - 56.dp) / (fullTitle + fullValue + 42.dp - 56.dp)).coerceIn(0f, 1f)
        val tall = ((maxHeight - fullTitle - fullValue - 42.dp) / 60.dp).coerceIn(0f, 1f)
        val pad = 6.dp + 6.dp * low
        val titleH = minOf(fullTitle, 16.dp + (fullTitle - 16.dp) * low)
        val gap = 2.dp + 4.dp * low
        val barH = 4.dp + 2.dp * low
        val marks = 4.dp + 2.dp * low
        // the min/max lines: the value row's height is known from the card's (title, gap, bar), with no second
        // measuring pass; a low card gets them smaller and fading out below 9 sp instead of vanishing at once
        val rowH = maxHeight - pad * 2 - titleH - gap - barH - marks
        val rangeSp = minOf(rangeMax, with(androidx.compose.ui.platform.LocalDensity.current) { (rowH / 2.7f).toSp().value })
        if (maxWidth > maxHeight * 3.4f) {
            // a wide low card (five columns on 1920×720, a card over two cells): the number takes the whole height
            // under the title, the min/max and the bar go beside it, instead of a long thin bar under a small number
            Panel(Modifier.fillMaxSize(), padding = pad, warn = warn) {
                CardTitle(icon, title, info, titleH, warn)
                val range = rangeNow?.value
                Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    FitValue(
                        // as tall as the row: the width beside it is plenty
                        text, if (noUnit) "" else unit, 60f,
                        Modifier.weight(1.2f).fillMaxHeight(), if (warn) C.Warn else C.Ink, widest = widest, everyMs = 0L,
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f).padding(bottom = 4.dp), horizontalAlignment = Alignment.End) {
                        if (extra != null) FitText(extra, car.secondary, Modifier.fillMaxWidth(), C.Sub)
                        if (range != null) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            MinMaxLine(Lucide.ArrowUp, format.format(range.second), hiColor(range.second), rangeSp)
                            MinMaxLine(Lucide.ArrowDown, format.format(range.first), loColor(range.first), rangeSp)
                        }
                        Spacer(Modifier.height(gap))
                        RangeBar(frac, range?.let(::barRange), color, Modifier.fillMaxWidth(), barH, marks, from)
                    }
                }
            }
            return@BoxWithConstraints
        }
        Panel(Modifier.fillMaxSize(), padding = pad, warn = warn) {
            CardTitle(icon, title, info, titleH, warn)
            // taller cards (fewer of them on the screen) get bigger numbers
            val range = rangeNow?.value
            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                FitValue(
                    text, if (noUnit) "" else unit, valueSp + 8f * tall, Modifier.weight(1f).fillMaxHeight(),
                    if (warn) C.Warn else C.Ink, widest = widest, everyMs = 0L,
                )
                if (extra != null && beside) {
                    Spacer(Modifier.width(8.dp))
                    FitText(extra, car.secondary, Modifier.weight(0.9f), C.Sub, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
                if (range != null) {
                    // the trip's highest over its lowest (as in BtSSM), in the colours of their marks on the bar; as big
                    // as the row lets two lines be: on a 2K screen (Teyes CC3 2K) or with a bigger font they were cut off
                    val sp = rangeSp
                    if (sp >= 7f) Column(
                        Modifier.graphicsLayer { alpha = ((sp - 7f) / 2f).coerceIn(0f, 1f) },
                        horizontalAlignment = Alignment.End,
                    ) {
                        MinMaxLine(Lucide.ArrowUp, format.format(range.second), hiColor(range.second), sp)
                        MinMaxLine(Lucide.ArrowDown, format.format(range.first), loColor(range.first), sp)
                    }
                }
            }
            if (extra != null && !beside) FitText(extra, car.secondary, Modifier.fillMaxWidth(), C.Sub)
            Spacer(Modifier.height(gap))
            RangeBar(frac, range?.let(::barRange), color, Modifier.fillMaxWidth(), barH, marks, from)
        }
    }
}

@Composable
private fun MinMaxLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, color: Color, sp: Float) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size((sp - 1).dp))
        Spacer(Modifier.width(2.dp))
        T(text, sp.sp, color, FontWeight.SemiBold, maxLines = 1)
    }
}

/**
 * The trip's min and max of a home card (null if the feature is off or nothing is counted yet); [value] is included.
 * Changes only with a new min or max, so the numbers and marks that read it aren't touched by every reading.
 */
@Composable
fun tripRangeState(key: String, value: State<Float?>): State<Pair<Float, Float>?> {
    val on = Repo.settings.feature("minmax")
    val all = Repo.tripRange.collectAsState()
    return remember(key, value, on) {
        androidx.compose.runtime.derivedStateOf(androidx.compose.runtime.structuralEqualityPolicy()) {
            if (!on) null else shownTripRange(key, value.value, all.value)
        }
    }
}

/** The range [all] keeps for [key], as shown, with [v] (the value beside it, as shown) in it. */
internal fun shownTripRange(key: String, v: Float?, all: Map<String, Pair<Float, Float>>): Pair<Float, Float>? = all[key]?.let { kept ->
    // kept in metric, like all that is kept
    val (lo, hi) = kg.forester.sg.data.DistanceUnits.kindOfMetric(key)?.let { k ->
        // the speed's extremes by the same factor as the speed beside them (SpeedShown; by GPS too, near enough)
        val f = if (key == "speed") kg.forester.sg.data.SpeedShown.factor else 1f
        kg.forester.sg.data.DistanceUnits.shownRange(k, kept.first * f, kept.second * f) }
        ?: if (key == "afr" || key == "afrExt") kg.forester.sg.data.Mixture.shownRange(kept.first, kept.second)
        else if (key == "iamV") kg.forester.sg.data.IamScale.shown(kept.first) to kg.forester.sg.data.IamScale.shown(kept.second) else kept
    minOf(lo, v ?: lo) to maxOf(hi, v ?: hi)
}

/**
 * A bar with the trip's range lit up between its min and max marks, like the telltale needles of a gauge.
 * [fraction] null = no reading: an empty track, not the stub that would read as a value at the bottom of the scale.
 */
@Composable
private fun RangeBar(
    fraction: State<Float?>, range: Pair<Float, Float>?, brush: Brush, modifier: Modifier, height: androidx.compose.ui.unit.Dp,
    /** How far the min/max marks reach past the bar, top and bottom together. */
    marks: androidx.compose.ui.unit.Dp = 6.dp,
    /** Where it grows from (TileScale.origin): the zero of a scale that has it inside, else the start. */
    from: Float = 0f,
) {
    val reading = remember(fraction, from) { androidx.compose.runtime.derivedStateOf { (fraction.value ?: from).coerceIn(0f, 1f) } }
    val anim = rememberSmooth(reading, 1f) { fraction.value != null }
    androidx.compose.foundation.Canvas(modifier.height(height + marks)) {
        anim.quantum = 0.5f / size.width.coerceAtLeast(1f)
        val h = height.toPx()
        val top = (size.height - h) / 2
        val rad = androidx.compose.ui.geometry.CornerRadius(h / 2, h / 2)
        drawRoundRect(C.Border, androidx.compose.ui.geometry.Offset(0f, top), androidx.compose.ui.geometry.Size(size.width, h), rad)
        if (range != null) {
            val x0 = range.first * size.width
            val x1 = range.second * size.width
            drawRoundRect(C.Hair.copy(alpha = 0.16f), androidx.compose.ui.geometry.Offset(x0, top),
                androidx.compose.ui.geometry.Size((x1 - x0).coerceAtLeast(h), h), rad)
        }
        if (fraction.value != null) valueBar(brush, anim.value.floatValue, from, top, h)
        if (range != null) {
            val w = 3.dp.toPx()
            for ((f, col) in listOf(range.first to MinMarkColor, range.second to MaxMarkColor)) {
                val x = (f * size.width).coerceIn(w / 2, size.width - w / 2)
                drawRoundRect(col, androidx.compose.ui.geometry.Offset(x - w / 2, 0f), androidx.compose.ui.geometry.Size(w, size.height),
                    androidx.compose.ui.geometry.CornerRadius(w / 2, w / 2))
            }
        }
    }
}

/** Size of the car in the 3D card, kept in its style as "scale:0.6" (1 = as large as fits). */
fun carScaleOf(style: String) = style.removePrefix("scale:").toFloatOrNull()?.coerceIn(0.3f, 1f) ?: 1f

/** Shown once: the screen and the bottom bar are the driver's to arrange, and how. */
@Composable
private fun HomeTip(onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(Rounded).background(C.Purple.copy(alpha = 0.18f))
            .border(1.dp, C.Purple, Rounded).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Lucide.Lightbulb, null, tint = C.Violet, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        T("Экран настраивается: нажмите и удерживайте любой виджет — его можно перетащить, сделать крупнее или " +
            "убрать, добавить нужное или выбрать «Просто». Нижняя панель тоже: удерживайте её, чтобы выбрать показатели.", LocalCar.current.secondary,
            modifier = Modifier.weight(1f), maxLines = 3)
        Spacer(Modifier.width(10.dp))
        Chip("Понятно", true, onClose)
    }
}
