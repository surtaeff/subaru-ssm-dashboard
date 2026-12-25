package kg.forester.sg.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.core.content.FileProvider
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.ChevronLeft
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.ClipboardPaste
import com.composables.icons.lucide.Copy
import com.composables.icons.lucide.FileText
import com.composables.icons.lucide.FolderOpen
import com.composables.icons.lucide.LayoutTemplate
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Send
import com.composables.icons.lucide.Undo2
import com.composables.icons.lucide.X
import kg.forester.sg.data.Adapted
import kg.forester.sg.data.Board
import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.BoardPreset
import kg.forester.sg.data.CarFacts
import kg.forester.sg.data.Checked
import kg.forester.sg.data.HomeLayout
import kg.forester.sg.data.LOOK_BOARDS
import kg.forester.sg.data.LOOK_EXTRA
import kg.forester.sg.data.PresetAdapt
import kg.forester.sg.data.PresetCheck
import kg.forester.sg.data.PresetCodec
import kg.forester.sg.data.PresetFit
import kg.forester.sg.data.PresetLayout
import kg.forester.sg.data.PresetStore
import kg.forester.sg.data.PresetTryOn
import kg.forester.sg.data.Repo
import kg.forester.sg.data.RepoPresetHost
import kg.forester.sg.data.TileCfg
import kg.forester.sg.data.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** The screen names, as the window's title and the shared text say them. */
fun boardTitle(key: String) = when (key) {
    "homeTiles" -> "Главная"
    "myTiles" -> "Мой экран"
    "driveTiles" -> "Динамика"
    "tcuTiles" -> "АКПП"
    "fuelTiles" -> "Расход"
    else -> key
}

/** The rail's screen (MainActivity.Screen's name) that shows [key]. */
internal fun boardScreen(key: String) = when (key) {
    "myTiles" -> "Mine"
    "driveTiles" -> "Drive"
    "tcuTiles" -> "Gearbox"
    "fuelTiles" -> "Fuel"
    else -> "Home"
}

/** SensorBox inputs and own CAN channels by their role; an input of the box wins over a channel with the same role. */
private fun localRoles(): Map<String, String> = buildMap {
    kg.forester.sg.data.CanChannels.list().filter { it.role.isNotEmpty() }.forEach { put(it.role, "can_${it.id}") }
    if (kg.forester.sg.data.SensorBox.enabled.value || Repo.demoOn.value)
        kg.forester.sg.data.SensorBox.slots.value.filter { it.role.isNotEmpty() }.forEach { put(it.role, "box_${it.input}") }
}

/** What this car can show now, for making the presets fit it; [diesel]: its engine is (see [kg.forester.sg.ssm.EngineId.detect], off the main thread). */
fun carFactsNow(small: Boolean, diesel: Boolean = false): CarFacts {
    val obd = Repo.obdMode.value
    return CarFacts(
        turbo = Repo.carTurbo.value, obd = obd, other = kg.forester.sg.data.CarKind.other.value && obd,
        tcu = Repo.settings.gearbox != "mt" && !obd, motion = panelOffered("gforce"), roles = localRoles(),
        wideband = kg.forester.sg.data.Wideband.config.value.enabled, noWb = kg.forester.sg.service.RulesHost.noWideband.value,
        small = small, diesel = diesel,
    )
}

internal val knownStyle: (String) -> Boolean = { id -> DialStyles.any { it.id == id } }

/** A preset as this window offers it: made for the car, the layout it writes and how that looks on this screen. */
/** The cards a preset puts on, as written and as fitted to this car: what its add-ons are judged by (AddonPresetGate). */
internal fun addonCards(e: Entry): List<String> = e.p.tiles.map { it.id } + e.tiles.map { it.id }

internal class Entry(val p: BoardPreset, val a: Adapted, val layout: String, val shown: String, val board: Board, val why: String?) {
    val misfit get() = why != null
    val rawShape get() = PresetLayout.shape(board, layout)
    val shownShape get() = PresetLayout.shape(board, shown)
    val tiles get() = PresetLayout.shown(board, shown)
    val free get() = board.isFree(shown)
    val own get() = !p.id.contains('/')
}

internal fun entryOf(p: BoardPreset, edit: BoardEdit, facts: CarFacts, rowWeight: (TileCfg) -> Float, mirror: Boolean, adapt: Boolean): Entry {
    val a = if (adapt) PresetAdapt.adapt(p, facts, edit.board, edit.gaugeable, rowWeight) else Adapted(p.tiles, emptyList(), emptyList())
    val tiles = if (mirror) PresetAdapt.mirror(edit.board, a.tiles, p.free) else a.tiles
    val layout = if (p.factory) "" else PresetLayout.format(edit.board, tiles, p.free)
    return Entry(p, a, layout, edit.shown(layout, facts.small), edit.board, if (adapt) PresetFit.why(p, facts, a) else null)
}

/** What was just done to a whole screen ([text]), for the «Вернуть» bar on it: [back] takes it back. */
private class Applied(val board: String, val text: String, val back: () -> Unit)

private fun presetApplied(board: String, name: String) = Applied(board, "Пресет «$name» применён") { PresetStore.undo(RepoPresetHost, board) }

/** Says [text] over [board]'s screen for a few seconds, with «Вернуть» beside it: «Просто» and «Сбросить» threw a layout away for good. */
internal fun offerBoardUndo(board: String, text: String, back: () -> Unit) { lastApplied.value = Applied(board, text, back) }

private val lastApplied = MutableStateFlow<Applied?>(null)

internal fun applyEntry(e: Entry, presetShapes: Set<String>) {
    PresetTryOn.cancel(RepoPresetHost)
    PresetStore.apply(RepoPresetHost, e.board.key, e.layout, e.p.extras, presetShapes)
    PresetNews.seen(e.p.id)
    lastApplied.value = presetApplied(e.board.key, e.p.name)
}

/** «Новый» on a preset's card until it is first tried or put on. */
internal object PresetNews {
    private const val KEY = "presetSeen"
    private val seenNow = MutableStateFlow<Set<String>?>(null)

    private fun all(): Set<String> = seenNow.value ?: Repo.settings.text(KEY).split(',').filter { it.isNotBlank() }.toSet().also { seenNow.value = it }

    fun isNew(p: BoardPreset) = p.since >= NEW_SINCE && p.id !in all()

    fun seen(id: String) {
        val s = all()
        if (id in s || !id.contains('/')) return
        val next = s + id
        seenNow.value = next
        Repo.settings.setText(KEY, next.joinToString(","))
    }

    /** The release whose presets are «Новый». */
    const val NEW_SINCE = 20
}

/** The board's own pieces the window needs: its edits, row heights and card names. */
internal class BoardKit(val edit: BoardEdit, val rowWeight: (TileCfg) -> Float, val names: CardNames)

@Composable
internal fun boardKit(key: String): BoardKit = when (key) {
    "myTiles" -> BoardKit(MyEdit, ::myRowWeight, myCards())
    "driveTiles" -> BoardKit(DriveEdit, ::driveRowWeight, DriveCards)
    "tcuTiles" -> BoardKit(TcuEdit, ::tcuRowWeight, TcuCards)
    "fuelTiles" -> BoardKit(FuelEdit, ::fuelRowWeight, FuelCards)
    else -> BoardKit(HomeEdit, { 1f }, HomeTileInfo)
}

/** The boards the window switches between: those whose screens this car has. */
internal fun presetBoards(): List<String> = buildList {
    add("homeTiles")
    if (Repo.settings.feature("mine")) add("myTiles")
    add("driveTiles")
    if (Repo.settings.gearbox != "mt" && !kg.forester.sg.data.CarKind.other.value) add("tcuTiles")
    add("fuelTiles")
}

/** Asked for from outside the edit bar (a debug extra): the window over [board]'s screen. */
internal val presetsAsked = MutableStateFlow<String?>(null)

/** The edit bar's way in: «Пресеты». */
@Composable
fun PresetsChip(edit: BoardEdit, rowWeight: (TileCfg) -> Float, names: CardNames) {
    var open by remember { mutableStateOf(false) }
    Chip("Пресеты", false, { open = true }, Lucide.LayoutTemplate)
    if (open) PresetsPage(edit.board.key) { open = false }
}

/** A line over a factory screen: setting it up card by card takes long, a preset is one tap. */
@Composable
fun PresetHint(edit: BoardEdit, rowWeight: (TileCfg) -> Float, names: CardNames, text: String, closable: Boolean = true) {
    if (LocalFrozen.current != null) return
    val key = "presetHint.${edit.board.key}"
    var closed by remember { mutableStateOf(closable && Repo.settings.text(key) == "1") }
    if (closed) return
    Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Lucide.LayoutTemplate, null, tint = C.Sub, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        FitText(text, LocalCar.current.secondary, Modifier.weight(1f), C.Sub, maxLines = 2)
        Spacer(Modifier.width(8.dp))
        Parked { PresetsChip(edit, rowWeight, names) }
        if (closable) {
            Spacer(Modifier.width(8.dp))
            Parked { Chip("Скрыть", false, { closed = true; Repo.settings.setText(key, "1") }) }
        }
    }
}

/**
 * Over [board]'s screen, the window's companions: the try-on bar while a preset is on trial here, for 8 s after one went
 * on its name and «Вернуть». It also keeps the board's area for the presets' pictures. Over the cards; outside the bars
 * the touches pass, except during a try-on, when a swipe over the board takes the next preset.
 */
@Composable
fun PresetUndoBar(board: String) {
    if (LocalFrozen.current != null) return
    var area by remember { mutableStateOf(IntSize.Zero) }
    // from the board's foot to the window's: the app's bottom strip, where the try-on bar sits instead of on the last cards
    var below by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    // the board's area: a zero-size mark here, the size of what it is laid out in
    Layout({}, Modifier.onPlaced { c ->
        val parent = c.parentLayoutCoordinates ?: return@onPlaced
        val s = parent.size
        if (s != area && s.width > 0 && s.height > 0) {
            area = s
            with(density) { Thumbs.areas[board] = DpSize(s.width.toDp(), s.height.toDp()) }
        }
        val under = (parent.findRootCoordinates().size.height - (parent.positionInRoot().y + s.height)).toInt().coerceAtLeast(0)
        if (under != below) below = under
    }) { _, _ -> layout(0, 0) {} }
    val asked by presetsAsked.collectAsState()
    if (asked == board) PresetsPage(board) { presetsAsked.value = null }
    val trial by TryOnUi.session.collectAsState()
    trial?.takeIf { it.board == board }?.let { s ->
        TryOnHost(s, area, below)
        return
    }
    val last by lastApplied.collectAsState()
    val now = last?.takeIf { it.board == board } ?: return
    LaunchedEffect(now) {
        delay(8000)
        if (lastApplied.value === now) lastApplied.value = null
    }
    CarPopup(alignment = Alignment.BottomCenter, offset = IntOffset(0, -with(LocalDensity.current) { 24.dp.roundToPx() })) {
        val car = LocalCar.current
        Row(
            Modifier.shadow(24.dp, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp)).background(PresetTone.raisedBar)
                .border(1.dp, PresetTone.line2, RoundedCornerShape(20.dp))
                .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Lucide.Check, null, tint = C.Green, modifier = Modifier.size(24.dp))
            T(now.text, car.secondary, maxLines = 1, modifier = Modifier.widthIn(max = 460.dp))
            PresetButton("Вернуть", Lucide.Undo2) { now.back(); lastApplied.value = null }
            IconTap(Lucide.X, "Закрыть", { lastApplied.value = null }, tint = C.Sub, iconSize = 24.dp)
        }
    }
}

/** A preset is on trial on [board]: its editing ends, the try-on bar is over it. */
@Composable
fun onTrial(board: String): Boolean = TryOnUi.session.collectAsState().value?.board == board

/** A preset on trial and the list it came from, for ‹ ›. */
internal class TrySession(val board: String, val items: List<Entry>, val index: Int, val presetShapes: Set<String>) {
    val entry get() = items[index]
}

internal object TryOnUi {
    val session = MutableStateFlow<TrySession?>(null)

    fun start(s: TrySession) {
        session.value = s
        PresetTryOn.start(RepoPresetHost, s.board, s.entry.layout, s.entry.p.extras)
        PresetNews.seen(s.entry.p.id)
    }

    fun step(d: Int) {
        val s = session.value ?: return
        val n = s.items.size
        if (n < 2) return
        start(TrySession(s.board, s.items, Math.floorMod(s.index + d, n), s.presetShapes))
    }

    fun cancel() {
        PresetTryOn.cancel(RepoPresetHost)
        session.value = null
    }

    fun commit() {
        val s = session.value ?: return
        // the cards of add-ons that are off (Настройки → «Дополнения»): asked first; «Отмена» leaves the trial as it is
        applyWithAddons(addonCards(s.entry)) {
            if (session.value !== s) return@applyWithAddons
            session.value = null
            if (PresetTryOn.commit(RepoPresetHost, s.presetShapes)) lastApplied.value = presetApplied(s.board, s.entry.p.name)
        }
    }
}

/**
 * The try-on over [s]'s board: a layer over the board's area (a swipe takes the next preset, a tap does nothing, so no
 * card goes into editing under the trial) and the bar under it, over the app's bottom strip ([below] px from the board's
 * foot to the window's), so the last row of cards stays readable. Back, leaving the screen and the app going to the
 * background all put the screen back as it was.
 */
@Composable
private fun TryOnHost(s: TrySession, area: IntSize, below: Int = 0) {
    androidx.activity.compose.BackHandler { TryOnUi.cancel() }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val watch = androidx.lifecycle.LifecycleEventObserver { _, ev ->
            if (ev == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) TryOnUi.cancel()
        }
        owner.lifecycle.addObserver(watch)
        onDispose {
            owner.lifecycle.removeObserver(watch)
            // the screen went (another one picked in the rail): nothing stays on trial
            if (TryOnUi.session.value?.board == s.board) TryOnUi.cancel()
        }
    }
    if (area.width <= 0) return
    val density = LocalDensity.current
    val car = LocalCar.current
    val over = remember {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
                anchorBounds.topLeft
        }
    }
    Popup(popupPositionProvider = over, properties = PopupProperties(focusable = false, clippingEnabled = false)) {
        CompositionLocalProvider(LocalDensity provides density, LocalCar provides car) {
            var dragged by remember { mutableStateOf(0f) }
            Box(
                Modifier.size(with(density) { area.width.toDp() }, with(density) { area.height.toDp() })
                    .pointerInput(Unit) { detectTapGestures { } }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { dragged = 0f },
                            onDragEnd = {
                                val step = 64.dp.toPx()
                                if (dragged <= -step) TryOnUi.step(1) else if (dragged >= step) TryOnUi.step(-1)
                                dragged = 0f
                            },
                        ) { change, d -> change.consume(); dragged += d }
                    },
            )
        }
    }
    // the bar in a window of its own, its size: over the app's bottom strip when there is one (the rest of the strip
    // stays to be touched), else at the board's foot
    val gap = with(density) { (if (below > 40.dp.roundToPx()) 4.dp else 14.dp).roundToPx() }
    val barAt = remember(area, below, gap) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
                IntOffset(anchorBounds.left + (area.width - popupContentSize.width) / 2, anchorBounds.top + area.height + below - popupContentSize.height - gap)
        }
    }
    Popup(popupPositionProvider = barAt, properties = PopupProperties(focusable = false, clippingEnabled = false)) {
        CompositionLocalProvider(LocalDensity provides density, LocalCar provides car) {
            Parked { TryOnBar(s, Modifier) }
        }
    }
}

/** ‹ «Примерка: Кокпит» · «2 из 9 · данные живые» › Отмена ✓ Применить; with the right-hand drive the primary goes left. */
@Composable
private fun TryOnBar(s: TrySession, modifier: Modifier) {
    val car = LocalCar.current
    val rhd = Repo.settings.text("presetMirror") == "1"
    val e = s.entry
    val names = boardKit(s.board).names
    val note = adaptNote(e.a, names)
    Row(
        modifier.heightIn(min = 80.dp).shadow(28.dp, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp)).background(PresetTone.raisedBar)
            .border(1.dp, PresetTone.line2, RoundedCornerShape(20.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (rhd) {
            PresetButton("Применить", Lucide.Check, kind = Btn.FILLED) { TryOnUi.commit() }
            PresetButton("Отмена", kind = Btn.GHOST) { TryOnUi.cancel() }
        }
        if (s.items.size > 1) StepButton(Lucide.ChevronLeft, "Предыдущий") { TryOnUi.step(-1) }
        Column(Modifier.widthIn(min = 260.dp, max = 520.dp).padding(horizontal = 8.dp)) {
            T("Примерка: ${e.p.name}", car.label, weight = FontWeight.SemiBold, maxLines = 1)
            val sub = note ?: (if (s.items.size > 1) tr("${s.index + 1} из ${s.items.size}") + " · " else "") + tr("данные живые")
            T(sub, car.secondary, C.Sub, maxLines = 1)
        }
        if (s.items.size > 1) StepButton(Lucide.ChevronRight, "Следующий") { TryOnUi.step(1) }
        if (!rhd) {
            PresetButton("Отмена", kind = Btn.GHOST) { TryOnUi.cancel() }
            PresetButton("Применить", Lucide.Check, kind = Btn.FILLED) { TryOnUi.commit() }
        }
    }
}

@Composable
private fun StepButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) =
    IconTap(icon, label, onClick, tint = C.Text, iconSize = 28.dp, background = PresetTone.s3, side = 64.dp)

internal fun cardName(id: String, names: CardNames): String = when (id) {
    "@oilP" -> "Давление масла"
    "@oil" -> "Температура масла"
    "@egt" -> "Температура выхлопа"
    "@afr" -> kg.forester.sg.data.Mixture.label("Смесь (AFR)")
    "@fuelP" -> "Давление топлива"
    "@lpgT" -> "Темп. редуктора ГБО"
    else -> names[id]?.first ?: Metrics.of(id, emptyList())?.title ?: ExtraCards[id]?.first ?: id
}

/** «Для вашей машины: Наддув → Нагрузка, без IAM»; null when the preset goes on as it is. */
internal fun adaptNote(a: Adapted, names: CardNames): String? {
    if (a.changes == 0) return null
    val parts = a.swaps.map { (from, to) -> "${tr(cardName(from, names))} → ${tr(cardName(to, names))}" } +
        a.dropped.map { tr("без ${tr(cardName(it, names))}") }
    return "Для вашей машины: ${parts.joinToString(", ")}"
}

private fun appVersion(ctx: Context): String =
    runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""

/** Each local SensorBox / CAN card to its role, so another car can put its own input with that role there. */
private fun exportRoles(): Map<String, String> = localRoles().entries.associate { (role, id) -> id to role }

/** A name (and a line about it) for an own preset; returns false from [onSave] when the list is full. */
@Composable
internal fun SaveDialog(p: BoardPreset, onSave: (String, String) -> Boolean, onClose: () -> Unit) {
    var name by remember { mutableStateOf(p.name) }
    var about by remember { mutableStateOf(p.about) }
    var full by remember { mutableStateOf(false) }
    val car = LocalCar.current
    CarAlertDialog(
        onDismissRequest = onClose,
        containerColor = C.Sheet,
        title = { T(if (p.id.isEmpty()) "Сохранить пресет" else "Переименовать пресет", 28.sp, weight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    focusedTextColor = C.Text, unfocusedTextColor = C.Text, focusedBorderColor = C.Violet, unfocusedBorderColor = PresetTone.line2,
                )
                androidx.compose.material3.OutlinedTextField(
                    value = name, onValueChange = { name = it.take(40) }, singleLine = true, label = { FieldLabel("Название") },
                    modifier = Modifier.fillMaxWidth(), colors = colors,
                )
                androidx.compose.material3.OutlinedTextField(
                    value = about, onValueChange = { about = it.take(200) }, maxLines = 3, label = { FieldLabel("Описание (можно пусто)") },
                    modifier = Modifier.fillMaxWidth(), colors = colors,
                )
                if (full) T("Мест нет: удалите какой-нибудь из своих пресетов (их до ${PresetStore.MAX_OWN})", car.secondary, C.Orange)
            }
        },
        confirmButton = {
            PresetButton("Сохранить", Lucide.Check, kind = Btn.FILLED) {
                val n = PresetCheck.cleanText(name, 40).ifEmpty { tr(boardTitle(p.board)) }
                full = !onSave(n, PresetCheck.cleanText(about, 200))
            }
        },
        dismissButton = { PresetButton("Отмена", kind = Btn.GHOST, onClick = onClose) },
    )
}

private fun shareMessage(p: BoardPreset, code: String) =
    tr("Пресет CarPulse «${p.name}» для экрана «${tr(boardTitle(p.board))}»:") + "\n" + code

private fun sendText(ctx: Context, text: String) {
    runCatching {
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), tr("Отправить пресет"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * The preset as a .cpreset file: the message with its code, and the screen's own background picture after it when the
 * look has one (a code can't carry a picture; see [kg.forester.sg.data.PresetFile]). Slow work: off the main thread.
 */
private fun sendFile(ctx: Context, p: BoardPreset, text: String) {
    runCatching {
        val picture = p.extras[LOOK_EXTRA]?.let { BoardLook.parse(it).file }
            ?.let { Wallpapers.exportBytes(ctx, it) }
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val safe = p.name.map { if (it.isLetterOrDigit() || it == ' ' || it == '-') it else '_' }.joinToString("").trim().ifEmpty { "preset" }
        val f = File(dir, "$safe.cpreset").also { it.writeText(kg.forester.sg.data.PresetFile.write(text, picture)) }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/octet-stream")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), tr("Отправить пресет"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** A preset as a QR (a phone's camera reads it off the screen), as text for a messenger, as a file. */
@Composable
internal fun ShareDialog(p: BoardPreset, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val car = LocalCar.current
    val code = remember(p) { PresetCodec.encode(p, exportRoles(), appVersion(ctx)) }
    val text = remember(p, code) { shareMessage(p, code) }
    val qrDp = if (car.small) 260.dp else 300.dp
    val px = with(LocalDensity.current) { qrDp.roundToPx() }
    val qr = remember(code, px) { qrBitmap(code, px)?.asImageBitmap() }
    var copied by remember { mutableStateOf(false) }
    CarDialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Row(
            Modifier.clip(RoundedCornerShape(22.dp)).background(C.Sheet).border(1.dp, PresetTone.line2, RoundedCornerShape(22.dp)).padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // the quiet zone a camera needs round the code
                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(14.dp)) {
                    if (qr != null) Image(qr, "QR", Modifier.size(qrDp), filterQuality = FilterQuality.None)
                    else Box(Modifier.size(qrDp))
                }
                Spacer(Modifier.height(8.dp))
                T("${code.take(10)}…${code.takeLast(6)}", car.secondary, C.Sub, maxLines = 1)
            }
            Column(Modifier.widthIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T("Поделиться", 28.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    IconTap(Lucide.X, "Закрыть", onClose, tint = C.Sub, iconSize = 26.dp)
                }
                T("«${p.name}» для экрана «${tr(boardTitle(p.board))}»", car.secondary, maxLines = 2)
                T("Отсканируйте телефоном или отправьте код в Telegram или WhatsApp. На другой машине: «Пресеты», «Импорт».", car.secondary, C.Sub)
                PresetButton("Отправить код", Lucide.Send, Modifier.fillMaxWidth(), Btn.FILLED) { sendText(ctx, text) }
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                var packing by remember { mutableStateOf(false) }
                PresetButton(if (packing) "Собираю файл…" else "Файлом", Lucide.FileText, Modifier.fillMaxWidth()) {
                    if (!packing) {
                        packing = true
                        scope.launch {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { sendFile(ctx.applicationContext, p, text) }
                            packing = false
                        }
                    }
                }
                // the code carries the look, a picture of this unit only by its absence
                if (p.extras[LOOK_EXTRA]?.let { BoardLook.parse(it).file } != null)
                    T("Своя картинка фона передаётся только файлом: в коде и QR её нет, там только стиль карточек", car.secondary, C.Sub)
                PresetButton(if (copied) "Скопировано" else "Скопировать код", if (copied) Lucide.Check else Lucide.Copy, Modifier.fillMaxWidth()) {
                    clip.setText(AnnotatedString(text)); copied = true
                }
            }
        }
    }
}

/** A theme's code typed into the presets window: the theme's window takes it once the typing pauses this long. */
internal const val THEME_HANDOVER_MS = 800L

/**
 * A preset from a code: pasted, from the clipboard or from a file; checked and shown (its real picture) before
 * anything changes.
 */
@Composable
internal fun ImportDialog(
    key: String, facts: CarFacts, onApply: (Entry) -> Unit, onSaved: () -> Unit, onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val car = LocalCar.current
    val kit = boardKit(key)
    // a theme's code in the clipboard too: one «Импорт» for both (d2-theme2, see below)
    val fromClip = remember { runCatching { clip.getText()?.text }.getOrNull()?.takeIf { kg.forester.sg.data.SharedImport.kind(it) != kg.forester.sg.data.SharedImport.Kind.NONE } }
    // a preset's code or file handed on by the theme's import (openPresetImport), taken once
    val handed = remember { presetImportAsked.value?.also { presetImportAsked.value = null }?.let { kg.forester.sg.data.PresetFile.read(it) } }
    var text by remember { mutableStateOf(handed?.text ?: fromClip ?: "") }
    var fileNote by remember { mutableStateOf("") }
    // the background picture that came in the file: kept as one of this unit's when the preset goes on or is saved
    var picture by remember { mutableStateOf<ByteArray?>(handed?.image) }
    // a theme's code or .cptheme read here goes to the theme's own import, its picture with it (the file put back together):
    // a whole code or a file at once, a code still being typed once the typing pauses (the window changes under the keys)
    var toTheme by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(text) {
        toTheme = false
        if (kg.forester.sg.data.SharedImport.kind(text) != kg.forester.sg.data.SharedImport.Kind.THEME) return@LaunchedEffect
        if (kg.forester.sg.data.ThemeCode.decode(text) !is kg.forester.sg.data.ThemeCode.Decoded.Ok) kotlinx.coroutines.delay(THEME_HANDOVER_MS)
        toTheme = true
    }
    if (toTheme) {
        // a preset's code there after all: back here with it
        ThemeImportDialog(initial = kg.forester.sg.data.PresetFile.write(text, picture), onPreset = { t ->
            val back = kg.forester.sg.data.PresetFile.read(t)
            picture = back.image
            text = back.text
        }, onClose = onClose)
        return
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val open = rememberFilePicker { uri ->
        if (uri == null) return@rememberFilePicker
        scope.launch {
            // a file with a picture is a couple of megabytes: read off the main thread, the picture kept apart from the text
            val read = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(uri)?.use { s ->
                        val buf = ByteArray(kg.forester.sg.data.PresetFile.MAX_FILE)
                        var n = 0
                        while (n < buf.size) { val r = s.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                        kg.forester.sg.data.PresetFile.read(String(buf, 0, n, Charsets.UTF_8))
                    }
                }.getOrNull()
            }
            if (read != null) {
                text = read.text.take(8192)
                picture = read.image
                fileNote = if (read.damaged) "Картинка фона в файле повреждена: пресет встанет без неё" else ""
            } else fileNote = "Файл не открылся"
        }
    }
    /** [p] with the file's picture as its background, once that is kept here; as it is when there's none. */
    fun withPicture(p: BoardPreset, then: (BoardPreset) -> Unit) {
        val bytes = picture
        val l = p.extras[LOOK_EXTRA]?.let { BoardLook.parse(it) }
        if (bytes == null || l == null || !l.pictureLeftBehind) { then(p); return }
        scope.launch {
            val name = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Wallpapers.importBytes(ctx.applicationContext, bytes) }
            then(if (name == null) p else p.copy(extras = p.extras + (LOOK_EXTRA to l.copy(bg = BoardLook.FILE + name).format())))
        }
    }
    val decoded = remember(text) { if (text.isBlank()) null else PresetCodec.decode(text) }
    val local = remember { localRoles() }
    val checked = (decoded as? PresetCodec.Decoded.Ok)?.let { PresetCheck.forBoard(it.raw, key, local, knownStyle) }
    CarDialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val screen = canvasScreen()
        Column(
            Modifier.widthIn(max = minOf(820f, screen.screenWidthDp * 0.96f).dp).heightIn(max = (screen.screenHeightDp * 0.94f).dp)
                .clip(RoundedCornerShape(22.dp)).background(C.Sheet).border(1.dp, PresetTone.line2, RoundedCornerShape(22.dp))
                .padding(24.dp).cueScroll(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T("Импорт пресета", 28.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                IconTap(Lucide.X, "Закрыть", onClose, tint = C.Sub, iconSize = 26.dp)
            }
            androidx.compose.material3.OutlinedTextField(
                value = text, onValueChange = { text = it }, maxLines = 3, label = { FieldLabel("Код пресета (CPP1:…)") },
                modifier = Modifier.fillMaxWidth(),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    focusedTextColor = C.Text, unfocusedTextColor = C.Text, focusedBorderColor = C.Violet, unfocusedBorderColor = PresetTone.line2,
                ),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PresetButton("Вставить из буфера", Lucide.ClipboardPaste) { runCatching { clip.getText()?.text }.getOrNull()?.let { text = it } }
                PresetButton("Открыть файл", Lucide.FolderOpen) { open.open(arrayOf("*/*"), setOf("cpreset", "txt")) }
            }
            if (fileNote.isNotEmpty()) T(fileNote, car.secondary, C.Orange)
            when (decoded) {
                null -> T("Вставьте код, который вам прислали, или откройте файл .cpreset", car.secondary, C.Sub)
                PresetCodec.Decoded.NoCode -> T("Здесь нет кода пресета: он начинается с CPP1:", car.secondary, C.Orange)
                PresetCodec.Decoded.Damaged -> T("Код повреждён или обрезан", car.secondary, C.Orange)
                PresetCodec.Decoded.Newer -> T("Пресет из более новой версии CarPulse: обновите приложение", car.secondary, C.Orange)
                is PresetCodec.Decoded.Ok -> when (checked) {
                    is Checked.WrongBoard -> {
                        T("Это пресет для экрана «${tr(boardTitle(checked.board))}»", car.secondary, C.Orange)
                        T("Сохраните его в «Мои»: он появится в пресетах того экрана", car.secondary, C.Sub)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PresetButton("Сохранить в «Мои»", Lucide.Plus, kind = Btn.FILLED) {
                                val ok = PresetCheck.check(decoded.raw, local, knownStyle) as? Checked.Ok
                                if (ok != null) withPicture(ok.preset.copy(id = "u${System.currentTimeMillis()}")) { if (PresetStore.add(RepoPresetHost, it)) onSaved() }
                            }
                        }
                    }
                    is Checked.Ok -> {
                        val e = remember(checked) { entryOf(checked.preset, kit.edit, facts, kit.rowWeight, false, adapt = true) }
                        ImportPreview(e, kit)
                        adaptNote(e.a, kit.names)?.let { T(it, car.secondary, C.Sub) }
                        if (checked.dropped.isNotEmpty()) T("Не перенесено: ${checked.dropped.joinToString(", ") { tr(cardName(it, kit.names)) }}", car.secondary, C.Sub)
                        val sendersPicture = checked.preset.extras[LOOK_EXTRA]?.let { BoardLook.parse(it).pictureLeftBehind } == true
                        if (sendersPicture) T(
                            if (picture != null) "В файле есть картинка фона: она встанет вместе с пресетом"
                            else "У отправителя была своя картинка фона: она передаётся только файлом .cpreset, в коде её нет. Фон останется ваш",
                            car.secondary, if (picture != null) C.Green else C.Sub,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PresetButton("Применить", Lucide.Check, kind = Btn.FILLED) {
                                withPicture(checked.preset) { p -> onApply(if (p === checked.preset) e else entryOf(p, kit.edit, facts, kit.rowWeight, false, adapt = true)) }
                            }
                            PresetButton("В «Мои»", Lucide.Plus) {
                                withPicture(checked.preset.copy(tiles = e.a.tiles, id = "u${System.currentTimeMillis()}")) { if (PresetStore.add(RepoPresetHost, it)) onSaved() }
                            }
                        }
                    }
                    else -> T("Код повреждён или обрезан", car.secondary, C.Orange)
                }
            }
        }
    }
}

/** The incoming preset's real picture, drawn here the same way as the window's. */
@Composable
private fun ImportPreview(e: Entry, kit: BoardKit) {
    val job = rememberThumbJob(e, mirror = false)
    Column(Modifier.width(420.dp)) {
        ThumbWorks(mapOf(job.key to job), remember(job.key) { Triple(listOf(job.key), emptyList(), emptyList()) }, paused = false)
        ThumbFrame(e, job, kit, selected = false)
        Spacer(Modifier.height(8.dp))
        T(e.p.name, LocalCar.current.label, weight = FontWeight.SemiBold, maxLines = 1)
        if (e.p.about.isNotEmpty()) T(e.p.about, LocalCar.current.secondary, C.Sub, maxLines = 3)
    }
}
