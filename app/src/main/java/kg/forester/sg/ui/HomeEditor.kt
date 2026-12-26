package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Rows3
import com.composables.icons.lucide.Grid3x3
import com.composables.icons.lucide.ChevronLeft
import com.composables.icons.lucide.ListChecks
import com.composables.icons.lucide.Sparkles
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Gauge
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Minus
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.X
import kg.forester.sg.data.Board
import kg.forester.sg.data.FreeRect
import com.composables.icons.lucide.LayoutGrid
import com.composables.icons.lucide.Move
import com.composables.icons.lucide.Scaling
import com.composables.icons.lucide.Layers
import com.composables.icons.lucide.ZoomIn
import com.composables.icons.lucide.Palette
import com.composables.icons.lucide.ZoomOut
import com.composables.icons.lucide.Ellipsis
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.key
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import kg.forester.sg.data.HomeLayout
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.input.pointer.pointerInput
import kg.forester.sg.data.Repo
import kg.forester.sg.data.TileCfg

/**
 * Edits of an editable screen's layout, made right on that screen (long press on a card).
 * [rowWeight] is the relative row height the screen gives a card, used when switching to the free layout.
 */
class BoardEdit(
    val board: Board,
    val gaugeable: Set<String> = emptySet(),
    private val rowWeight: (TileCfg) -> Float = { 1f },
    /** Top and height of the grid's part of the free area (the home grid sits below the 3D block). */
    private val gridBand: () -> Pair<Float, Float> = { 0f to 1f },
    /** Screen-specific changes when switching to the free layout and back (home: split the 3D block). */
    private val toFree: (List<TileCfg>) -> List<TileCfg> = { it },
    private val toGrid: (List<TileCfg>) -> List<TileCfg> = { it },
    /** What else [reset] sets back; hands over the way to undo that. */
    private val onReset: () -> () -> Unit = { {} },
    /** The factory layout this screen's size gets (see [HomeLayout.effective]): what is shown is what is edited. */
    private val effective: (String, Boolean) -> String = { s, _ -> s },
    /** How many columns the grid has for these cards. */
    private val columns: (List<TileCfg>) -> Int = { board.columns },
) {
    private val raw get() = shown(Repo.boardFlow(board.key).value, CarScreen.small)
    fun shown(saved: String, small: Boolean) = effective(saved, small)
    fun list() = board.parse(raw)
    fun isFree() = board.isFree(raw)
    private fun save(l: List<TileCfg>, free: Boolean = isFree()) = Repo.settings.setBoard(board.key, board.format(l, free))

    /** Free layout on/off; the cards keep the places they had in the grid. */
    fun setFree(on: Boolean) {
        if (on == isFree()) return
        save(if (on) toFree(board.withFreeRects(list(), rowWeight, gridBand(), columns(list()))) else toGrid(list()), on)
    }

    /** Puts [id] at [r], on top of the other cards. */
    fun place(id: String, r: FreeRect) = save(kg.forester.sg.data.BoardOps.place(list(), id, r))

    /**
     * Another shown card is drawn over part of [id] in the free layout: only then does "to front" change anything
     * (a card moved or sized comes to the front by itself; the home 3D card is always at the bottom).
     */
    fun covered(id: String): Boolean {
        val l = list().filter { it.on && it.id != "car3d" }
        val i = l.indexOfFirst { it.id == id }
        val r = l.getOrNull(i)?.free ?: return false
        return l.drop(i + 1).any { o ->
            val q = o.free ?: return@any false
            minOf(r.x + r.w, q.x + q.w) - maxOf(r.x, q.x) > 0.001f && minOf(r.y + r.h, q.y + q.h) - maxOf(r.y, q.y) > 0.001f
        }
    }

    /** Draws [id] on top of the others in the free layout (the home 3D card always stays at the bottom). */
    fun toFront(id: String) {
        val l = list().toMutableList()
        val i = l.indexOfFirst { it.id == id }
        if (i < 0) return
        l.add(l.removeAt(i))
        save(l)
    }

    /** Swap with the nearest shown card before (-1) or after (+1): a card of a switched-off add-on is stepped over. */
    fun move(id: String, dir: Int) {
        val l = list()
        val out = kg.forester.sg.data.BoardOps.move(l, id, dir) { it.on && kg.forester.sg.addons.Addons.cardAllowed(it.id) }
        if (out !== l) save(out)
    }

    /** Two cards of the rows change places; false: there was nothing to change. */
    fun swap(a: String, b: String): Boolean {
        val l = list()
        val out = kg.forester.sg.data.BoardOps.swap(l, a, b)
        if (out !== l) save(out)
        return out !== l
    }

    fun resize(id: String, delta: Int) = save(kg.forester.sg.data.BoardOps.resize(list(), id, delta, board.maxSpan))

    fun setStyle(id: String, style: String) = save(kg.forester.sg.data.BoardOps.setStyle(list(), id, style))

    fun hide(id: String) = save(kg.forester.sg.data.BoardOps.hide(list(), id))

    /** Shows a hidden card at the end of the grid. */
    fun add(id: String) {
        val l = list()
        val out = kg.forester.sg.data.BoardOps.add(l, id, isFree())
        if (out !== l) save(out)
    }

    /** The way back to the layout as it is now. */
    private fun way(): () -> Unit = Repo.boardFlow(board.key).value.let { was -> { Repo.settings.setBoard(board.key, was) } }

    /** Back to the factory layout, with «Вернуть» right after. */
    fun reset() {
        val back = way()
        Repo.settings.setBoard(board.key, "")
        val more = onReset()
        offerBoardUndo(board.key, "Экран сброшен к заводскому виду") { back(); more() }
    }

    /** [hide], with «Вернуть» right after: added back by hand, the card went to the end. */
    fun remove(id: String, title: String) {
        val back = way()
        hide(id)
        offerBoardUndo(board.key, if (title.isEmpty()) "Виджет убран" else "Убрано: $title", back)
    }
}

private val ClusterParts = setOf("car3d", "tach", "speedo")

val HomeEdit = BoardEdit(
    // the extra cards (Спорт-дисплей, G-метр…) and the output widgets have no needle look: they get their own buttons
    HomeLayout.board, HomeLayout.board.defaults.map { it.id }.toSet() - "car3d" - "minimap" - HomeLayout.ROAD -
        kg.forester.sg.data.EXTRA_CARDS.toSet() - kg.forester.sg.data.OUT_WIDGETS.toSet() - kg.forester.sg.data.LPG_CARD,
    gridBand = {
        val c = HomeLayout.clusterWeight(Repo.clusterSize.value)
        c / (c + 3f) to 3f / (c + 3f)
    },
    // the 3D block becomes three cards (car, tachometer, speedometer) in the places they had in the band
    toFree = { list ->
        val c = HomeLayout.clusterWeight(Repo.clusterSize.value)
        val band = c / (c + 3f)
        if (band == 0f) list else {
            val dh = (band - 0.04f).coerceAtLeast(0.05f)
            val dw = dh / 2f // the area is about twice as wide as it is tall
            val y = (band - dh) / 2f
            val out = list.map {
                when (it.id) {
                    "car3d" -> it.copy(on = true, free = FreeRect(0f, 0f, 1f, band))
                    "tach" -> if (it.on) it else it.copy(on = true, free = FreeRect(0.012f, y, dw, dh))
                    "speedo" -> if (it.on) it else it.copy(on = true, free = FreeRect(1f - 0.012f - dw, y, dw, dh))
                    else -> it
                }
            }
            out.filter { it.id == "car3d" } + out.filter { it.id != "car3d" } // the car at the bottom
        }
    },
    toGrid = { list -> list.map { if (it.id in ClusterParts) it.copy(on = false) else it } },
    onReset = {
        val was = Repo.settings.clusterSize
        Repo.settings.clusterSize = 1;
        { Repo.settings.clusterSize = was }
    },
    effective = HomeLayout::effective,
    columns = { HomeLayout.columnsFor(it, CarScreen.small) },
)

/** Card names and icons for the "add" menu, by card id. */
typealias CardNames = Map<String, Pair<String, ImageVector>>

/** Toolbar shown above the home grid while editing: the 3D block size, then the common buttons. */
@Composable
fun HomeEditBar(onDone: () -> Unit) {
    val cluster by Repo.clusterSize.collectAsState()
    val free = HomeLayout.board.isFree(Repo.homeTiles.collectAsState().value)
    BoardEditBar(HomeEdit, if (free) HomeTileInfo else HomeTileInfo - "car3d", onDone) {
        PresetsChip(HomeEdit, { 1f }, HomeTileInfo)
        Chip("Просто", false, {
            val turbo = Repo.guard.value.turboCar
            val tiles = Repo.settings.homeTiles
            val size = Repo.settings.clusterSize
            // another make: no ATF temperature (that is the Subaru transmission unit's)
            Repo.settings.homeTiles = HomeLayout.simple(turbo, Repo.settings.gearbox != "mt" && !kg.forester.sg.data.CarKind.other.value)
            Repo.settings.clusterSize = 2
            offerBoardUndo(HomeLayout.board.key, "Экран «Просто»: только главное") { Repo.settings.homeTiles = tiles; Repo.settings.clusterSize = size }
        }, Lucide.Sparkles)
        if (free) return@BoardEditBar // the 3D block is a card there, sized by dragging
        // without the 3D car («Дополнения») the band holds the dials alone
        T(if (kg.forester.sg.addons.Addons.state.collectAsState().value.on.contains(kg.forester.sg.addons.AddonCatalog.CAR3D)) "3D:" else "Приборы:", 14.sp, C.Sub)
        listOf(0 to "Скрыть", 1 to "Обычный", 2 to "Большой", 3 to "Макс.").forEach { (v, l) ->
            Chip(l, cluster == v, { Repo.settings.clusterSize = v })
        }
    }
}

/**
 * Toolbar shown above an editable grid: [leading] screen-specific controls, add, reset, done. On a narrow screen
 * (an 8" unit is 1024 px wide) the controls scroll sideways and «Готово» stays in sight at the right end.
 */
@Composable
fun BoardEditBar(edit: BoardEdit, names: CardNames, onDone: () -> Unit, leading: @Composable RowScope.() -> Unit = {}) {
    var adding by remember { mutableStateOf(false) }
    val free = edit.board.isFree(Repo.boardFlow(edit.board.key).collectAsState().value)
    Parked { Row(
        Modifier.fillMaxWidth().clip(Rounded).panelFill()
            .border(1.dp, C.Purple, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val scroll = rememberScrollState()
        BoxWithConstraints(Modifier.weight(1f).drawWithContent {
            drawContent()
            // more to the left or right: the edge fades, so a control half under «Готово» reads as «scroll me»
            val fade = 28.dp.toPx()
            if (scroll.value < scroll.maxValue) drawRect(
                androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(C.Card.copy(alpha = 0f), C.Card), size.width - fade, size.width),
                androidx.compose.ui.geometry.Offset(size.width - fade, 0f), androidx.compose.ui.geometry.Size(fade, size.height))
            if (scroll.value > 0) drawRect(
                androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(C.Card, C.Card.copy(alpha = 0f)), 0f, fade),
                androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Size(fade, size.height))
        }) {
            val room = maxWidth
            Row(
                // at least the bar's width, so the spacer still pushes the grid controls right on a wide screen
                Modifier.horizontalScroll(scroll).widthIn(min = room),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                leading()
                // the cards' style and the background of this screen (Главная, Мой экран, Динамика)
                if (edit.board.key in kg.forester.sg.data.LOOK_BOARDS) LooksChip(edit.board.key)
                Spacer(Modifier.weight(1f))
                Chip("Рядами", !free, { edit.setFree(false) }, Lucide.Rows3)
                Chip("Свободно", free, { edit.setFree(true) }, Lucide.LayoutGrid)
                if (free) {
                    val grid by Repo.freeGrid.collectAsState()
                    var open by remember { mutableStateOf(false) }
                    val cells = grid.replace("x", "×")
                    Box {
                        Chip(if (grid.isEmpty()) "Без сетки" else "Сетка: $cells", false, { open = true }, Lucide.Grid3x3)
                        CarDropdownMenu(open, { open = false }) {
                            listOf("8x5", "10x6", "12x8", "").forEach { g ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(if (g.isEmpty()) "Без сетки" else g.replace("x", " × ")) },
                                    onClick = { open = false; Repo.settings.freeGrid = g },
                                )
                            }
                        }
                    }
                }
                Box {
                    Chip("Добавить", false, { adding = true }, Lucide.Plus)
                    if (adding) AddMenu(edit, names) { adding = false }
                }
                Chip("Сбросить", false, { edit.reset() })
            }
        }
        Chip("Готово", true, onDone)
    } }
}

@Composable
private fun AddMenu(edit: BoardEdit, names: CardNames, onClose: () -> Unit) {
    val hidden = edit.list().filter { !it.on && names[it.id] != null && panelOffered(it.id) && kg.forester.sg.addons.Addons.cardAllowed(it.id) }
    // and how many wait in switched-off add-ons, for the line at the bottom
    val inAddons = edit.list().count { names[it.id] != null && !kg.forester.sg.addons.Addons.cardAllowed(it.id) }
    val avail = Repo.rrAvailable.collectAsState().value
    // in sections, as in the rest of the app: a long flat list hid the sensor cards among the gauges
    val groups = hidden.groupBy { cardGroup(it.id) }.entries.sortedBy { CARD_GROUPS.indexOf(it.key).let { i -> if (i < 0) 99 else i } }
    CarPopup(alignment = Alignment.TopEnd, offset = androidx.compose.ui.unit.IntOffset(0, 120), onDismissRequest = onClose) {
        Column(
            Modifier.width(LocalCar.current.secondary.value.dp * 20f).heightIn(max = minOf(520f, canvasScreen().screenHeightDp - 140f).dp).clip(RoundedCornerShape(14.dp)).background(C.Sheet)
                .border(1.dp, C.Border, RoundedCornerShape(14.dp)).padding(vertical = 6.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            if (hidden.isEmpty()) T("Все виджеты уже на экране", 14.sp, C.Sub, modifier = Modifier.padding(16.dp))
            if (inAddons > 0) AddonsMoreWidgets(inAddons, onClose)
            groups.forEach { (group, list) ->
                T(group, 12.sp, C.Sub, FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp))
                list.forEach { t ->
                    val (title, icon) = names[t.id]!!
                    // a «Датчик N» card says what it is set to show
                    val shows = t.id.removePrefix("s").toIntOrNull()?.takeIf { t.id.startsWith("s") }?.let { k ->
                        Repo.settings.slot(k).takeIf { it.isNotEmpty() }?.let { Metrics.of(it, avail)?.title }
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { edit.add(t.id); onClose() }.padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(icon, null, tint = C.Violet, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Column {
                            T(title, 15.sp, maxLines = 1)
                            if (shows != null) T(shows, 11.sp, C.Sub, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

private val CARD_GROUPS = listOf(
    "Двигатель", "Топливо", "Зажигание", "Наддув", "АКПП", "Приборы и карта", "Медиа", "Динамика и замеры", "Защита мотора",
    "Шины и ТО", "Доп датчики", "Выходы: кнопки и регуляторы", "Свои датчики (Датчик 1–6)", "Прочее",
)

/** The section a card is offered under in «Добавить виджет». */
private fun cardGroup(id: String): String = when {
    id in setOf("defi", kg.forester.sg.data.TableCfg.CARD, "navcluster", "navmap", "tach", "speedo", "car3d", HomeLayout.ROAD, "minimap", "gps", "altitude") -> "Приборы и карта"
    id == "player" -> "Медиа"
    id == "gearsel" -> "АКПП"
    id in setOf("gmeter", "incline", "peaks", "run") -> "Динамика и замеры"
    id in setOf("iam", "btarget", "turbo") -> "Защита мотора"
    id in setOf("tyres", "service") -> "Шины и ТО"
    id in kg.forester.sg.data.LPG_CARDS -> "Топливо"
    id.startsWith("outw_") -> "Выходы: кнопки и регуляторы"
    Regex("^s\\d$").matches(id) -> "Свои датчики (Датчик 1–6)"
    else -> when (val g = Metrics.of(id, emptyList())?.group) {
        null -> "Прочее"
        "Зажигание" -> "Зажигание"
        "GPS" -> "Приборы и карта"
        else -> if (g in CARD_GROUPS) g else "Прочее"
    }
}

/**
 * Controls drawn over a card while editing: one «⋯» button in its lower right corner, where it covers neither the card's
 * name nor its number (in the middle it hid both: which card is this?), opening a menu with the card's actions —
 * move, narrower/wider, gauge design (cards with one number), remove — in buttons a finger hits on a moving car
 * (it was six 28 dp buttons squeezed into the card). In the free layout ([free]) moving and sizing are done by
 * dragging, so only "to front", design and remove stay. Move and size leave the menu open for the next step. In the
 * rows a card is dragged onto another as well (see [RowSwap]).
 */
@Composable
fun BoxScope.TileEditOverlay(edit: BoardEdit, cfg: TileCfg, title: String = "", free: Boolean = false) {
    var picking by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    Box(
        Modifier.matchParentSize().clip(Rounded).background(Color(0x66070A14))
            .border(2.dp, C.Purple, RoundedCornerShape(14.dp)),
    )
    BoxWithConstraints(Modifier.matchParentSize(), contentAlignment = Alignment.BottomEnd) {
        val gauge = cfg.id in edit.gaugeable
        val car = cfg.id == "car3d" // the 3D card: car size instead of a gauge design
        val map = cfg.id == "minimap" // the map card: map design
        val slot = Regex("s[1-6]").matches(cfg.id) // «Датчик k»: which value it shows
        val own = cfg.id == "defi" || cfg.id == kg.forester.sg.data.TableCfg.CARD || cfg.id == "navcluster" // cards with an editor of their own
        val btn = minOf(52.dp, maxWidth - 8.dp, maxHeight - 6.dp)
        // beside the handle that sizes the card in the free layout, when there is room for both
        val aside = if (free && maxWidth >= btn + 42.dp) 38.dp else 4.dp
        Box(Modifier.padding(end = aside, bottom = 4.dp)) {
            EditButton(Lucide.Ellipsis, btn, tint = C.Text, label = "Действия: $title") { menu = true }
            CarDropdownMenu(
                menu, { menu = false },
                shape = RoundedCornerShape(16.dp), containerColor = C.Card,
                border = androidx.compose.foundation.BorderStroke(1.dp, C.Border),
            ) {
                if (title.isNotEmpty()) T(title, 14.sp, C.Sub, FontWeight.SemiBold, maxLines = 1,
                    modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 6.dp))
                if (free) {
                    // only when another card covers part of this one: bring it over
                    if (edit.covered(cfg.id)) MenuAction(Lucide.Layers, "Поверх других") { edit.toFront(cfg.id); menu = false }
                } else {
                    MenuStepper("Место", null, Lucide.ChevronLeft, true, { edit.move(cfg.id, -1) },
                        Lucide.ChevronRight, true) { edit.move(cfg.id, 1) }
                    MenuStepper("Ширина", "${cfg.span}", Lucide.Minus, cfg.span > 1, { edit.resize(cfg.id, -1) },
                        Lucide.Plus, cfg.span < edit.board.maxSpan) { edit.resize(cfg.id, 1) }
                }
                if (car) {
                    val s = carScaleOf(cfg.style)
                    MenuStepper("Размер машины", null,
                        Lucide.ZoomOut, s > 0.31f, { edit.setStyle(cfg.id, "scale:%.1f".format(java.util.Locale.US, s - 0.1f)) },
                        Lucide.ZoomIn, s < 0.99f) { edit.setStyle(cfg.id, "scale:%.1f".format(java.util.Locale.US, s + 0.1f)) }
                }
                if (gauge) MenuAction(Lucide.Gauge, "Вид прибора", if (cfg.style.isEmpty()) C.Text else C.Violet) { menu = false; picking = true }
                PollRateRow(cfg.id)
                if (map) MenuAction(Lucide.Palette, "Вид карты", C.Violet) { menu = false; picking = true }
                if (slot) MenuAction(Lucide.ListChecks, "Что показывает", C.Violet) { menu = false; picking = true }
                if (own) MenuAction(Lucide.Palette, "Настроить вид", C.Violet) { menu = false; picking = true }
                MenuAction(Lucide.X, "Убрать с экрана", C.Red) { menu = false; edit.remove(cfg.id, title) }
            }
        }
    }
    if (picking && cfg.id == "minimap") MapStylePicker(cfg.style, { edit.setStyle(cfg.id, it) }, { picking = false })
    else if (picking && cfg.id == "defi") SportEditor(cfg.style, { edit.setStyle(cfg.id, it) }) { picking = false }
    else if (picking && cfg.id == kg.forester.sg.data.TableCfg.CARD) TableEditor(cfg.style, { edit.setStyle(cfg.id, it) }) { picking = false }
    else if (picking && cfg.id == "navcluster") NavClusterEditor(cfg.style, { edit.setStyle(cfg.id, it) }) { picking = false }
    else if (picking && Regex("s[1-6]").matches(cfg.id)) SlotPicker(cfg.id.drop(1).toInt()) { picking = false }
    else if (picking) {
        // the number in the dial's middle can be left out; it rides along with whatever design is picked
        val o = DialOptions.parse(cfg.style)
        val base = o.base
        StylePicker(
            "Вид: $title", base, "Обычный", Modifier, target = "${edit.board.key}/${cfg.id}",
            preview = { st, m ->
                Dial(62f, 100f, 20f, 1f, "", null, 80f, m, o.on(st))
            },
            onPick = { edit.setStyle(cfg.id, if (it.isNotEmpty()) o.copy(base = it).format() else it) },
            onClose = { picking = false },
            numberShown = if (base.isNotEmpty()) !o.noNumber else null,
            onNumber = { show -> edit.setStyle(cfg.id, o.copy(noNumber = !show).format()) },
            options = o.takeIf { base.isNotEmpty() },
            onOptions = { edit.setStyle(cfg.id, it.format()) },
        )
    }
}

/**
 * Cards of the rows change places by dragging one onto another (there was only «Место» in the card's menu, a step a tap).
 * [id] is the card carried, [over] the one under the finger, [shift] how far it is; [of] the rows it was picked up from:
 * once they have changed, it is drawn at its new place by itself.
 */
internal class RowSwap(private val edit: BoardEdit) {
    var id by mutableStateOf<String?>(null)
        private set
    private var over by mutableStateOf<String?>(null)
    private var shift by mutableStateOf(androidx.compose.ui.geometry.Offset.Zero)
    private var of: Any? = null
    private val places = HashMap<String, androidx.compose.ui.layout.LayoutCoordinates>()

    fun placed(card: String, at: androidx.compose.ui.layout.LayoutCoordinates) { places[card] = at }
    fun pick(card: String, rows: Any) { id = card; of = rows; over = null; shift = androidx.compose.ui.geometry.Offset.Zero }
    fun shiftOf(card: String, rows: Any) = if (id == card && of === rows) shift else androidx.compose.ui.geometry.Offset.Zero
    fun under(card: String) = over == card

    /** The card drawn over the others, and its row over the other rows. */
    fun level(t: TileCfg) = if (t.id == id) 1f else 0f
    fun level(row: List<TileCfg>) = if (row.any { it.id == id }) 1f else 0f

    /** The finger at [at] of [card]'s own place, [d] further than before. */
    fun drag(card: String, at: androidx.compose.ui.geometry.Offset, d: androidx.compose.ui.geometry.Offset) {
        shift += d
        val me = places[card]?.takeIf { it.isAttached } ?: return
        over = places.entries.firstOrNull { (k, c) ->
            if (k == card || !c.isAttached) return@firstOrNull false
            val p = c.localPositionOf(me, at)
            p.x >= 0f && p.y >= 0f && p.x < c.size.width && p.y < c.size.height
        }?.key
    }

    /** Let go: on another card they change places, elsewhere it goes back. */
    fun release() {
        val a = id
        val b = over
        over = null
        // the shift stays until the new rows are there: back at the old place for a frame the card would blink
        if (a == null || b == null || !edit.swap(a, b)) drop()
    }

    fun drop() { id = null; over = null; of = null; shift = androidx.compose.ui.geometry.Offset.Zero }
}

/** Card [id] of [rows], while they are edited: see [RowSwap]. */
@Composable
internal fun Modifier.swappedByDrag(swap: RowSwap, id: String, rows: Any): Modifier {
    val now by rememberUpdatedState(rows)
    return this
        .onGloballyPositioned { swap.placed(id, it) }
        .pointerInput(swap, id) {
            detectDragGestures(onDragStart = { swap.pick(id, now) }, onDragEnd = { swap.release() }, onDragCancel = { swap.drop() }) { change, d ->
                change.consume()
                swap.drag(id, change.position, d)
            }
        }
        .graphicsLayer {
            val s = swap.shiftOf(id, rows)
            translationX = s.x
            translationY = s.y
            alpha = if (swap.id == id) 0.85f else 1f
        }
        .drawWithContent {
            drawContent()
            // it goes here
            if (swap.under(id)) drawRoundRect(C.Violet.copy(alpha = 0.35f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()))
        }
}

/**
 * An editable screen: rows of cards from [edit]'s layout, each row as tall as [rowWeight] of its tallest card.
 * Long press on any card switches to editing.
 */
@Composable
fun BoardScreen(
    edit: BoardEdit, names: CardNames, rowWeight: (TileCfg) -> Float,
    /** Screen-specific controls at the start of the edit bar (the presets). */
    leading: @Composable RowScope.() -> Unit = {},
    /** What else the factory picture of this screen goes by, when it changes. */
    factoryKey: Any? = null,
    /** The names as the cards write them, where they are shorter than in the lists. */
    onCards: CardNames = names,
    card: @Composable (TileCfg, Modifier) -> Unit,
) {
    val saved by boardLayoutState(edit.board.key)
    val small = LocalCar.current.small
    val carTurbo by Repo.carTurbo.collectAsState()
    val layout = remember(saved, small, factoryKey, carTurbo) { edit.shown(saved, small) }
    val parsed = remember(layout) { edit.board.parse(layout) }
    // the cards of switched-off add-ons are hidden only here, the saved layout keeps them (Настройки → «Дополнения»)
    val addons by kg.forester.sg.addons.Addons.state.collectAsState()
    val list = remember(parsed, addons.on) { kg.forester.sg.addons.CardOwners.hide(parsed, kg.forester.sg.addons.Addons::cardAllowed) }
    val rows = remember(list) { edit.board.rows(list) }
    var editing by remember { mutableStateOf(false) }
    val longPress = Modifier.onLongPressBuzz { editing = true }
    // Back ends the editing before it leaves the screen
    androidx.activity.compose.BackHandler(enabled = editing) { editing = false }
    if (editing && onTrial(edit.board.key)) editing = false
    val swap = remember(edit) { RowSwap(edit) }
    androidx.compose.runtime.LaunchedEffect(rows, editing) { swap.drop() }
    PresetUndoBar(edit.board.key)
    if (edit.board.isFree(layout)) {
        FreeFrame(if (editing) ({ BoardEditBar(edit, names, { editing = false }, leading) }) else null, Modifier.fillMaxSize()) { m ->
            FreeArea(edit, parsed.filter { it.on }, editing, names, longPress, m) { t, mm -> WantsTcu(t.id, t.style); card(t, mm) }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rowWidth = maxWidth
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (editing) BoardEditBar(edit, names, { editing = false }, leading)
            rows.forEachIndexed { rowAt, row ->
                val rowOn = rememberLater(rowAt)
                Row(Modifier.weight(row.maxOf { rowWeight(it) }).fillMaxWidth().zIndex(swap.level(row)), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (rowOn || rowAt == 0) RowNames(row, onCards, if (edit.board.stretch) 0 else edit.board.columns, rowWidth) {
                        row.forEach { t ->
                            // keyed by the card: one moved along its row takes its state along (the open edit menu stays its own)
                            key(t.id) {
                                Box(Modifier.weight(t.span.toFloat()).fillMaxHeight().zIndex(swap.level(t))
                                    .then(if (editing) Modifier.swappedByDrag(swap, t.id, rows) else longPress)) {
                                    WantsTcu(t.id, t.style)
                                    card(t, Modifier.fillMaxSize())
                                    if (editing) TileEditOverlay(edit, t, names[t.id]?.first ?: "")
                                }
                            }
                        }
                    }
                    val used = row.sumOf { it.span }
                    if (!edit.board.stretch && used < edit.board.columns) Spacer(Modifier.weight((edit.board.columns - used).toFloat()))
                }
            }
            if (rows.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth().then(longPress), contentAlignment = Alignment.Center) {
                    T(if (editing) "Добавьте виджеты кнопкой «Добавить»" else "Виджетов нет: нажмите и удерживайте здесь, чтобы настроить", 16.sp, C.Sub)
                }
            }
        }
    }
}

/**
 * The free layout's area always measured at its usual size, with or without the edit bar over it: the bar (or a tip)
 * only shrinks the picture of it, keeping its proportions, so cards stay exactly where they were set while editing.
 * (Laid out below the bar instead, the area was shorter while editing, and the cards moved when the bar went away.)
 * While [editing], the bottom bar steps aside and its room makes up for the edit bar's: the grid keeps its scale and
 * the whole width, instead of shrinking with empty strips at its sides.
 */
@Composable
fun FreeFrame(header: (@Composable () -> Unit)?, modifier: Modifier, editing: Boolean = header != null, content: @Composable (Modifier) -> Unit) {
    // a preset's picture (Thumbs) is no screen: it leaves the app's bottom bar to the board being edited under the window
    if (LocalFrozen.current == null) DisposableEffect(editing) {
        Repo.freeEditing.value = editing
        onDispose { Repo.freeEditing.value = false }
    }
    BoxWithConstraints(modifier) {
        val now = constraints.maxHeight
        // the area's height without the edit bar (and with the bottom bar): the size its cards were set at
        var usual by remember { mutableStateOf(0) }
        if (!editing && now > 0 && usual != now) SideEffect { usual = now }
        val base = (if (usual > 0) usual else now).toFloat()
        var barH by remember { mutableStateOf(0) }
        val gap = with(LocalDensity.current) { 12.dp.toPx() }
        val top = if (header != null && barH > 0) barH + gap else 0f
        val k = if (base > 0f) ((now - top) / base).coerceIn(0.3f, 1f) else 1f
        val baseDp = with(LocalDensity.current) { base.toDp() }
        content(Modifier.fillMaxWidth().requiredHeight(baseDp).align(Alignment.TopCenter).graphicsLayer {
            scaleX = k; scaleY = k
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
            // requiredHeight centres an area taller than the room: put its top just under the bar
            translationY = top - if (base > now) (now - base) / 2f else 0f
        })
        if (header != null) Box(Modifier.fillMaxWidth().onSizeChanged { barH = it.height }.zIndex(2f)) { header() }
    }
}

/** A card carried or sized: [from] where the layout has it, [finger] where the finger has brought it, [land] where it lands. */
private class CardDrag(val from: FreeRect, val finger: FreeRect, val land: kg.forester.sg.data.CardSnap.Place)

private const val HELD_NOT = 0
private const val HELD_MOVE = 1
private const val HELD_SIZE = 2

/**
 * Cards placed anywhere, each at its [TileCfg.free] rect (later cards on top). While [editing], drag a card to
 * move it and the corner handle to resize it in both directions. It stays where it is dropped; near a line of the grid
 * picked in the edit bar (10 × 6 by default, drawn while editing) or an edge of another card it sticks to it, see
 * [kg.forester.sg.data.CardSnap].
 */
@Composable
fun FreeArea(
    edit: BoardEdit, tiles: List<TileCfg>, editing: Boolean, names: CardNames, longPress: Modifier, modifier: Modifier,
    backgroundPress: Boolean = true,
    card: @Composable (TileCfg, Modifier) -> Unit,
) {
    // a switched-off add-on's cards: not drawn, while editing a dashed outline where they will come back
    kg.forester.sg.addons.Addons.state.collectAsState().value
    val ghosts = if (editing) tiles.filter { !kg.forester.sg.addons.Addons.cardAllowed(it.id) } else emptyList()
    @Suppress("NAME_SHADOWING") val tiles = tiles.filter { kg.forester.sg.addons.Addons.cardAllowed(it.id) }
    // without [backgroundPress] the empty space passes touches through to what is drawn below (the 3D block)
    BoxWithConstraints(if (backgroundPress) modifier.then(longPress) else modifier) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val density = LocalDensity.current
        val minW = with(density) { 56.dp.toPx() } / w
        val minH = with(density) { 40.dp.toPx() } / h
        val grid by Repo.freeGrid.collectAsState()
        val cells = remember(grid) { kg.forester.sg.data.CardSnap.cells(grid) }
        val nearX = with(density) { 12.dp.toPx() } / w
        val nearY = with(density) { 12.dp.toPx() } / h
        if (editing && cells != null) androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
            val line = C.Border.copy(alpha = 0.7f)
            for (k in 1 until cells.first) drawLine(line, androidx.compose.ui.geometry.Offset(size.width * k / cells.first, 0f),
                androidx.compose.ui.geometry.Offset(size.width * k / cells.first, size.height), 1.5f)
            for (k in 1 until cells.second) drawLine(line, androidx.compose.ui.geometry.Offset(0f, size.height * k / cells.second),
                androidx.compose.ui.geometry.Offset(size.width, size.height * k / cells.second), 1.5f)
        }
        tiles.forEach { t ->
            key(t.id) {
                val placed = t.free ?: FreeRect(0.35f, 0.3f, 0.3f, 0.4f)
                // the gestures live as long as the card; they must see where it is now, not where it was when they began
                val at by rememberUpdatedState(placed)
                val snap by rememberUpdatedState(remember(tiles, cells, nearX, nearY, minW, minH) {
                    kg.forester.sg.data.CardSnap(cells, tiles.filter { it.id != t.id }.mapNotNull { it.free }, nearX, nearY, minW, minH)
                })
                // the card itself goes with the finger, as a picture (a layer moved over the others: a heavy gauge or the
                // map is not drawn again on the way), and sticks to a line where it would land on it; while it is sized
                // an outline shows its new size. Read only by the layer and the outline: nothing is composed on the way.
                val drag = remember(t.id) { mutableStateOf<CardDrag?>(null) }
                var held by remember(t.id) { mutableStateOf(HELD_NOT) }
                // the layout has the new place (or was reset): the card is drawn there by itself
                androidx.compose.runtime.LaunchedEffect(placed, editing) { drag.value = null; held = HELD_NOT }
                Box(
                    Modifier
                        // over the others while it is carried; the home 3D car is the backdrop, it stays under them
                        .zIndex(if (held == HELD_MOVE && t.id != "car3d") 4f else 0f)
                        .offset { IntOffset((placed.x * w).roundToInt(), (placed.y * h).roundToInt()) }
                        .size(with(density) { (placed.w * w).toDp() }, with(density) { (placed.h * h).toDp() })
                        .then(
                            if (!editing) longPress
                            else Modifier.pointerInput(t.id, w, h) {
                                detectDragGestures(
                                    onDragStart = { drag.value = CardDrag(at, at, kg.forester.sg.data.CardSnap.Place(at)); held = HELD_MOVE },
                                    onDragEnd = { drag.value?.let { edit.place(t.id, it.land.rect) }; held = HELD_NOT },
                                    onDragCancel = { drag.value = null; held = HELD_NOT },
                                ) { change, d ->
                                    change.consume()
                                    val g = drag.value ?: return@detectDragGestures
                                    val r = g.finger.copy(x = (g.finger.x + d.x / w).coerceIn(0f, 1f - g.finger.w), y = (g.finger.y + d.y / h).coerceIn(0f, 1f - g.finger.h))
                                    drag.value = CardDrag(g.from, r, snap.moved(r))
                                }
                            },
                        )
                        .graphicsLayer {
                            // let go, it stays where it was dropped until the layout says so too: back at the old place
                            // for a frame it would blink
                            val g = drag.value?.takeIf { editing && it.from == placed && held != HELD_SIZE } ?: return@graphicsLayer
                            translationX = (g.land.rect.x - placed.x) * w
                            translationY = (g.land.rect.y - placed.y) * h
                            alpha = if (held == HELD_MOVE) 0.85f else 1f
                        },
                ) {
                    // on a grid, cards touch edge to edge: a hair of space keeps them apart
                    card(t, Modifier.fillMaxSize().padding(if (cells != null) 3.dp else 0.dp))
                    if (editing) {
                        TileEditOverlay(edit, t, names[t.id]?.first ?: "", free = true)
                        // 48 dp for a finger, less on a card so small that it would cover the button in its middle
                        val grip = with(density) { (minOf(placed.w * w, placed.h * h) * 0.4f).toDp() }.coerceIn(34.dp, 48.dp)
                        Box(
                            Modifier.align(Alignment.BottomEnd).size(grip)
                                .pointerInput(t.id, w, h) {
                                    detectDragGestures(
                                        onDragStart = { drag.value = CardDrag(at, at, kg.forester.sg.data.CardSnap.Place(at)); held = HELD_SIZE },
                                        onDragEnd = { drag.value?.let { edit.place(t.id, it.land.rect) }; drag.value = null; held = HELD_NOT },
                                        onDragCancel = { drag.value = null; held = HELD_NOT },
                                    ) { change, d ->
                                        change.consume()
                                        val g = drag.value ?: return@detectDragGestures
                                        // the finger may go past the smallest size and the edge: it comes back to the corner it left
                                        val r = g.finger.copy(w = g.finger.w + d.x / w, h = g.finger.h + d.y / h)
                                        drag.value = CardDrag(g.from, r, snap.sized(r))
                                    }
                                }
                                .clip(RoundedCornerShape(topStart = 10.dp, bottomEnd = 14.dp)).background(C.Purple),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Lucide.Scaling, "Размер", tint = Color.White, modifier = Modifier.size(18.dp)) }
                    }
                }
                if (held != HELD_NOT) androidx.compose.foundation.Canvas(Modifier.matchParentSize().zIndex(5f)) {
                    val land = drag.value?.land ?: return@Canvas
                    val r = land.rect
                    if (held == HELD_SIZE) {
                        val at0 = androidx.compose.ui.geometry.Offset(r.x * w, r.y * h)
                        val size0 = androidx.compose.ui.geometry.Size(r.w * w, r.h * h)
                        val round = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx())
                        drawRoundRect(C.Violet.copy(alpha = 0.18f), at0, size0, round)
                        drawRoundRect(C.Violet, at0, size0, round, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    }
                    // the lines the card has stuck to
                    land.lineX?.let { drawLine(C.Violet, androidx.compose.ui.geometry.Offset(it * w, 0f), androidx.compose.ui.geometry.Offset(it * w, h), 2.dp.toPx()) }
                    land.lineY?.let { drawLine(C.Violet, androidx.compose.ui.geometry.Offset(0f, it * h), androidx.compose.ui.geometry.Offset(w, it * h), 2.dp.toPx()) }
                }
            }
        }
        ghosts.forEach { t -> AddonGhost(t, names[t.id]?.first ?: "", w, h) }
        if (tiles.isEmpty()) T(
            if (editing) "Добавьте виджеты кнопкой «Добавить»" else "Виджетов нет: нажмите и удерживайте здесь, чтобы настроить",
            16.sp, C.Sub, modifier = Modifier.align(Alignment.Center),
        )
    }
}

@Composable
private fun EditButton(
    icon: ImageVector, size: androidx.compose.ui.unit.Dp, enabled: Boolean = true, tint: Color = C.Text, label: String? = null,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(if (size >= 48.dp) 14.dp else 9.dp)).background(C.CardHi)
            .border(1.dp, C.Border, RoundedCornerShape(if (size >= 48.dp) 14.dp else 9.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = if (enabled) tint else C.Sub.copy(alpha = 0.45f), modifier = Modifier.size(if (size >= 48.dp) 24.dp else 18.dp)) }
}

/** A line of the card's edit menu: icon and words, 56 dp tall. */
@Composable
private fun MenuAction(icon: ImageVector, text: String, tint: Color = C.Text, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().widthIn(min = 280.dp).heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        T(text, 17.sp, if (tint == C.Red) C.Red else C.Text, maxLines = 1)
    }
}

/** The metric a card shows, for its place in the poll ([kg.forester.sg.data.PollRates]): a «Датчик N» card's own choice, a card's under its other name. */
internal fun cardMetric(id: String, slot: (Int) -> String = { Repo.settings.slot(it) }): String = when {
    Regex("s[1-6]").matches(id) -> slot(id.drop(1).toInt())
    id == "iam" -> "iamV"
    id == "btarget" -> "targetBoost"
    else -> id
}

/**
 * «Опрос» in the card's menu: this value more or less often than the rest. Only where the values are asked by address (SSM)
 * and only for one that isn't in every request anyway; the line under it says what the choice does on this connection.
 */
@Composable
private fun PollRateRow(card: String) {
    val rates = kg.forester.sg.data.PollRates
    val id = cardMetric(card)
    val can = rates.offered(id)
    if (can.isEmpty() || Repo.obdMode.collectAsState().value || kg.forester.sg.data.CanEcu.active || kg.forester.sg.data.CarKind.other.collectAsState().value) return
    val now = rates.chosen.collectAsState().value[id] ?: kg.forester.sg.data.PollRate.USUAL
    val at = can.indexOf(now).coerceAtLeast(0)
    fun set(i: Int) { can.getOrNull(i)?.let { Repo.settings.pollRates = rates.with(rates.chosen.value, id, it) } }
    MenuStepper("Опрос", now.title, Lucide.Minus, at < can.lastIndex, { set(at + 1) }, Lucide.Plus, at > 0) { set(at - 1) }
    T(when {
        // (an ELM327 has no stream: its values are asked in turns whatever the switch says)
        Repo.settings.streamOn && kg.forester.sg.data.RrAge.turnMs == 0L -> "Быстрый опрос и так присылает всё сразу"
        now == kg.forester.sg.data.PollRate.FAST -> "В каждом запросе, остальное чуть реже"
        now == kg.forester.sg.data.PollRate.RARE -> "Раз в 10 секунд, остальное чаще"
        else -> "Как решит приложение"
    }, 12.sp, C.Sub, maxLines = 1, modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 4.dp))
}

/** A line of the card's edit menu with a pair of 56 dp buttons (left/right, narrower/wider) and the [value] between. */
@Composable
private fun MenuStepper(
    label: String, value: String?, less: ImageVector, lessOn: Boolean, onLess: () -> Unit,
    more: ImageVector, moreOn: Boolean, onMore: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().widthIn(min = 280.dp).padding(horizontal = 18.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(label, 16.sp, C.Sub, maxLines = 1, modifier = Modifier.weight(1f).padding(end = 12.dp))
        EditButton(less, 56.dp, lessOn, onClick = onLess)
        if (value != null) T(value, 18.sp, weight = FontWeight.Bold, modifier = Modifier.widthIn(min = 36.dp).padding(horizontal = 6.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        else Spacer(Modifier.width(10.dp))
        EditButton(more, 56.dp, moreOn, onClick = onMore)
    }
}

