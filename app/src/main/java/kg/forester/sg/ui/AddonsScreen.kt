package kg.forester.sg.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.*
import kg.forester.sg.addons.Addon
import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.addons.AddonCategory
import kg.forester.sg.addons.AddonChange
import kg.forester.sg.addons.AddonOps
import kg.forester.sg.addons.AddonProfile
import kg.forester.sg.addons.Addons
import kg.forester.sg.data.tr
import kg.forester.sg.packs.AutoPacks
import kg.forester.sg.packs.PackFs
import kg.forester.sg.packs.PackInstaller
import kg.forester.sg.packs.PackManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the screen asks before it changes the set: one confirmation at a time. */
private sealed class AddonAsk {
    class Off(val change: AddonChange) : AddonAsk()
    class Profile(val p: AddonProfile, val change: AddonChange) : AddonAsk()
    class Undo(val change: AddonChange, val at: Long) : AddonAsk()
}

/** The load meter's level of a set: the summed weights of the add-ons on. Pure, for the test. */
object AddonLoad {
    fun of(weights: Int): Int = when {
        weights <= 5 -> 0
        weights <= 11 -> 1
        else -> 2
    }

    /**
     * Said as a measure, not as a warning: an install updated with everything on is «полная», and that is no fault
     * (it was red «Высокая» and read like an error to the people who had changed nothing).
     */
    val TITLES = listOf("небольшая", "средняя", "полная")
}

/**
 * Settings → «Дополнения» (spec 9): the profile, the count, the load, «Включить всё» and «Вернуть как было» on the left,
 * the add-ons by category on the right. A switch goes on at once, off after the confirmation of what disappears; the
 * changes are made only parked.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddonsScreen() {
    val state by Addons.state.collectAsState()
    val on = state.on
    val reg = Addons.reg
    val moving = kg.forester.sg.video.rememberCarMoving()
    LaunchedEffect(Unit) { Addons.controller.markSeen() }
    var ask by remember { mutableStateOf<AddonAsk?>(null) }
    var details by remember { mutableStateOf<String?>(null) }
    var packs by remember { mutableStateOf(false) }
    var allOnBanner by remember { mutableStateOf(false) }
    var alsoNote by remember { mutableStateOf<String?>(null) }

    fun switch(id: String, value: Boolean) {
        if (moving) return
        // from what is on at the tap, not from the [on] this function was made with
        val ch = Addons.controller.change(id, value)
        if (ch.empty) return
        if (ch.turnedOff.isNotEmpty()) { ask = AddonAsk.Off(ch); return }
        Addons.controller.apply(ch, "on $id (by user)")
        if (ch.alsoOn.isNotEmpty()) alsoNote = "Включено вместе с ним: " + reg.all.filter { it.id in ch.alsoOn }.joinToString(", ") { tr(it.title) }
    }

    Parked {
        Row(Modifier.fillMaxSize()) {
            // the left column: what is on and the ways back. «Включить всё» and «Вернуть как было» come before anything
            // else that is long, so both are in sight without scrolling at 1024×600 too
            Panel(Modifier.width(310.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
                PanelTitle(Lucide.Puzzle, "Дополнения")
                T("Выключенное не работает в фоне и не занимает память. Ничего не удаляется", 13.sp, C.Sub)
                Spacer(Modifier.height(10.dp))
                val profile = reg.profileOf(on)
                // the three profiles side by side, as one segmented row: a chip each wrapped «Всё» to a line of its own
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(AddonProfile.MINIMUM, AddonProfile.STANDARD, AddonProfile.ALL).forEach { p ->
                        ProfileSegment(p.title, profile == p, Modifier.weight(1f)) {
                            if (moving || profile == p) return@ProfileSegment
                            val ch = AddonOps.profile(reg, Addons.on, p)
                            if (ch.turnedOff.isNotEmpty()) ask = AddonAsk.Profile(p, ch) else Addons.controller.apply(ch, "profile ${p.name} (by user)")
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                T("Включено ${on.count { reg[it] != null }} из ${reg.all.size}", 15.sp, weight = FontWeight.SemiBold)
                // none of the three profiles: said here, not as a fourth chip that pushed the buttons down
                if (profile == AddonProfile.CUSTOM) T("Свой набор", 13.sp, C.Sub, maxLines = 1)
                Spacer(Modifier.height(6.dp))
                LoadMeter(reg.all.filter { it.id in on }.sumOf { it.weight })
                Spacer(Modifier.height(12.dp))
                val allIn = reg.ids.all { it in on }
                ActionButton("Включить всё", !allIn && !moving) {
                    Addons.controller.apply(AddonOps.allOn(reg, Addons.on), "all on (by user)")
                    allOnBanner = true
                }
                Spacer(Modifier.height(8.dp))
                val target = remember(state) { Addons.controller.undoTarget() }
                val stamp = target?.let { SimpleDateFormat("dd.MM, HH:mm", Locale.ROOT).format(Date(it.at)) }
                // the date goes under the button: in the 310 dp column it would not fit on it
                ActionButton("Вернуть как было", target != null && !moving) {
                    val t = Addons.controller.undoTarget() ?: return@ActionButton
                    ask = AddonAsk.Undo(AddonOps.to(reg, Addons.on, t.on), t.at)
                }
                if (target != null) T(tr(snapshotWhy(target.why)) + " · " + stamp, 12.sp, C.Sub, modifier = Modifier.padding(top = 4.dp))
                if (moving) {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Lucide.CircleStop, null, tint = C.Warn, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        T("Остановитесь, чтобы менять дополнения", 13.sp, C.Warn)
                    }
                }
                Spacer(Modifier.height(14.dp))
                StorageBlock { packs = true }
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f).fillMaxHeight()) {
                // not ::switch: two references to one local function are equal whatever it has caught, so the cards kept
                // the first one, with the add-ons and the «moving» of the screen's opening
                AddonGrid(on, moving, { id, v -> switch(id, v) }) { details = it }
                Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    AnimatedVisibility(allOnBanner, enter = fadeIn(), exit = fadeOut()) {
                        AddonBanner("Включено всё", "Вернуть как было") {
                            allOnBanner = false
                            // an undo, not a new change: the stack is then as before «Включить всё» (an apply() put
                            // «всё включено» on it, and the left «Вернуть как было» led back to everything on)
                            Addons.controller.undo()
                        }
                    }
                    AnimatedVisibility(alsoNote != null, enter = fadeIn(), exit = fadeOut()) {
                        AddonBanner(alsoNote ?: "", null) {}
                    }
                }
            }
        }
    }
    LaunchedEffect(allOnBanner) { if (allOnBanner) { delay(8000); allOnBanner = false } }
    LaunchedEffect(alsoNote) { if (alsoNote != null) { delay(5000); alsoNote = null } }

    when (val a = ask) {
        is AddonAsk.Off -> AddonChangeDialog(offTitle(a.change), a.change, "Выключить", onConfirm = {
            Addons.controller.apply(a.change, "off ${a.change.turnedOff.joinToString(",")} (by user)")
        }) { ask = null }
        is AddonAsk.Profile -> AddonChangeDialog("Профиль «${a.p.title}»?", a.change, "Применить", changeLines(a.change), onConfirm = {
            Addons.controller.apply(a.change, "profile ${a.p.name} (by user)")
        }) { ask = null }
        is AddonAsk.Undo -> AddonChangeDialog("Вернуть как было?", a.change, "Вернуть", changeLines(a.change), onConfirm = {
            Addons.controller.undo()
        }) { ask = null }
        null -> {}
    }
    details?.let { id -> AddonDetails(id, moving, { details = null }) { v -> switch(id, v) } }
    if (packs) PacksSheet { packs = false }
}

private fun snapshotWhy(why: String): String = when (why) {
    kg.forester.sg.addons.AddonMigration.AFTER_UPDATE -> "К состоянию после обновления"
    kg.forester.sg.addons.AddonMigration.AFTER_SETUP -> "К состоянию после первой настройки"
    else -> "К предыдущему набору"
}

/**
 * Three segments: how much the add-ons on weigh on a weak unit. In the theme's accent at every level: a measure, not an
 * alarm (everything on is how every updated install starts, and nothing is wrong with it).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LoadMeter(weights: Int) {
    val level = AddonLoad.of(weights)
    Column {
        // beside its name where both fit, else on a line of its own: squeezed at the end of the row, it broke as «средня/я»
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            T("Нагрузка на магнитолу:", 13.sp, C.Sub, maxLines = 1)
            T(AddonLoad.TITLES[level], 13.sp, C.Violet, FontWeight.SemiBold, maxLines = 1)
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (0..2).forEach { i ->
                Box(
                    Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp))
                        .background(if (i <= level) C.Violet.copy(alpha = 0.55f + 0.15f * level) else C.Border),
                )
            }
        }
    }
}

/** One of the three profiles in the left column's segmented row: as tall as a finger needs, the title never cut. */
@Composable
private fun ProfileSegment(title: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier.heightIn(min = LocalMinTap.current).clip(shape)
            .background(if (selected) C.activeFill(C.Purple.copy(alpha = 0.28f)) else C.idleFill(C.CardHi))
            .border(1.dp, if (selected) C.activeEdge(C.Purple) else C.Border, shape)
            .tapClickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        FitText(title, 14.sp, Modifier, if (selected) C.activeText(C.Text) else C.Sub, if (selected) C.activeWeight else FontWeight.Medium, min = 11.sp)
    }
}

/** «Место на устройстве»: what the downloaded packs take, with «Управлять». */
@Composable
private fun StorageBlock(onManage: () -> Unit) {
    val ctx = LocalContext.current
    val v by PackFs.version.collectAsState()
    val used by produceState(0L, v) {
        value = withContext(Dispatchers.IO) { PackManager.catalog(ctx).packs.sumOf { PackManager.bytes(ctx, it.id) } }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.CardHi).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Lucide.HardDrive, null, tint = C.Sub, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            T("Место на устройстве", 14.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(4.dp))
        T("Скачанные пакеты: ${mb(used)}", 13.sp, C.Sub)
        Spacer(Modifier.height(8.dp))
        Chip("Управлять", false, onManage, Lucide.Package)
    }
}

/** Megabytes the way the app writes them: «4,3 МБ». */
fun mb(bytes: Long): String {
    val v = bytes / 1024.0 / 1024.0
    return (if (v >= 10 || v == 0.0) "%.0f".format(Locale.ROOT, v) else "%.1f".format(Locale.ROOT, v)).replace('.', ',') + " МБ"
}

/** The add-ons by category, two to a row. */
@Composable
private fun AddonGrid(on: Set<String>, moving: Boolean, switch: (String, Boolean) -> Unit, open: (String) -> Unit) {
    val reg = Addons.reg
    val small = LocalCar.current.small
    // what each add-on shows now: «Используется: Главная — Плеер»
    val boards = remember(on) { AddonImpact.boards(small) }
    LazyVerticalGrid(
        GridCells.Adaptive(300.dp), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 80.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AddonCategory.entries.forEach { cat ->
            val list = reg.all.filter { it.category == cat }
            if (list.isEmpty()) return@forEach
            item(key = "h_${cat.name}", span = { GridItemSpan(maxLineSpan) }) {
                T(cat.title.uppercase(), 12.sp, C.Sub, FontWeight.SemiBold, tracking = 1.sp, modifier = Modifier.padding(top = 6.dp, start = 4.dp))
            }
            items(list, key = { it.id }) { a ->
                val used = remember(boards, a.id) {
                    boards.mapNotNull { b ->
                        val hit = b.cards.filter { (id, shown) -> shown && reg.ownerOfCard(id) == a.id }.map { AddonImpact.cardTitle(it.first) }.distinct()
                        if (hit.isEmpty()) null else b.title + " — " + hit.joinToString(", ") { tr(it) }
                    }
                }
                AddonCard(a, a.id in on, used, moving, { switch(a.id, it) }) { open(a.id) }
            }
        }
    }
}

/** One add-on: its icon, name, switch, two lines, the load chips and what it is doing now. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddonCard(a: Addon, on: Boolean, used: List<String>, moving: Boolean, onSwitch: (Boolean) -> Unit, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        // the edge in the theme's accent when on, whatever the category's colour: a red edge read as an error
        Modifier.fillMaxWidth().clip(shape).background(if (on) C.Card else C.Card.copy(alpha = C.Card.alpha * 0.6f))
            .border(1.dp, if (on) C.Purple.copy(alpha = 0.45f) else C.Border, shape)
            .tapClickable(onClick = onOpen).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AddonBadgeIcon(a.id, on)
            Spacer(Modifier.width(12.dp))
            T(a.title, 16.sp, if (on) C.Text else C.Sub, FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 2)
            androidx.compose.material3.Switch(
                on, if (moving) null else onSwitch, enabled = !moving,
                colors = switchColors(),
            )
        }
        Spacer(Modifier.height(8.dp))
        // the short line, whole (two lines, three in the narrow two-column grid at 1280×720 with the parked text
        // floor); the full text is in the sheet the card opens (the arrow says so)
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(a.lead, 13.sp, C.Sub, modifier = Modifier.weight(1f), maxLines = 3)
            Spacer(Modifier.width(6.dp))
            Icon(Lucide.ChevronRight, "Подробнее", tint = C.Sub, modifier = Modifier.size(20.dp))
        }
        if (a.loads.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                a.loads.forEach { LoadPill(it) }
            }
        }
        Spacer(Modifier.height(8.dp))
        AddonStatus(a, on, used)
    }
}

@Composable
private fun LoadPill(text: String) {
    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(C.CardHi).padding(horizontal = 8.dp, vertical = 3.dp)) {
        // two lines when it must: «Память: 60–200 МБ на минуту посл…» lost what the number means
        T(text, 11.sp, C.Sub, maxLines = 2)
    }
}

/** The card's last line: off, on, on but its hardware is off, used on a board, the body to fetch. */
@Composable
private fun AddonStatus(a: Addon, on: Boolean, used: List<String>) {
    val ctx = LocalContext.current
    if (!on) { T("Выключено", 12.sp, C.Sub); return }
    val box by kg.forester.sg.data.SensorBox.enabled.collectAsState()
    val wb by kg.forester.sg.data.Wideband.config.collectAsState()
    val idle = when (a.id) {
        AddonCatalog.SENSORBOX -> !box
        AddonCatalog.WIDEBAND -> !wb.enabled
        else -> false
    }
    val green = C.Green
    when {
        idle -> T("Включено · плата выключена в настройках", 12.sp, C.Sub)
        used.isNotEmpty() -> T("Используется: " + used.joinToString("; "), 12.sp, green, maxLines = 2)
        else -> T("Включено", 12.sp, green)
    }
    if (a.id == AddonCatalog.CAR3D) {
        val v by PackFs.version.collectAsState()
        val body = remember(v, Addons.state.value) { AutoPacks.neededNow().firstOrNull() }
        if (body != null) PackLine(ctx, body, compact = true)
    }
}

/** A pack's line: installed with «Удалить», missing with «Скачать», the percent while it comes, the error with «Повторить». */
@Composable
fun PackLine(ctx: android.content.Context, id: String, compact: Boolean = false) {
    val p = remember(id) { PackManager.catalog(ctx)[id] } ?: return
    val jobs by PackManager.jobs.collectAsState()
    val v by PackFs.version.collectAsState()
    val read by produceState(PackInstaller.State.MISSING to false, v, id) {
        value = withContext(Dispatchers.IO) { PackManager.state(ctx, id) to PackFs.bundled(ctx, p) }
    }
    val (st, inApk) = read
    var removing by remember { mutableStateOf(false) }
    val job = jobs[id]
    Row(Modifier.fillMaxWidth().padding(top = if (compact) 6.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            // in a card's half of the grid the title and an error were cut («Сервер отказал, по…»): both may wrap
            T("${p.title} · ${mb(p.size)}", 13.sp, maxLines = 2)
            val sub = when {
                job?.running == true -> "Скачивается: ${job.percent} %"
                job?.error != null -> job.error
                st == PackInstaller.State.INSTALLED || st == PackInstaller.State.LEGACY -> "Установлен"
                st == PackInstaller.State.OUTDATED -> "Есть новая версия"
                inApk -> "Встроен в приложение"
                else -> "Не скачан"
            }
            T(sub, 12.sp, if (job?.error != null) C.Red else C.Sub, maxLines = if (job?.error != null) 3 else 1)
        }
        when {
            job?.running == true -> Chip("Остановить", false, { PackManager.cancel(id) }, Lucide.X)
            inApk && st == PackInstaller.State.MISSING -> {}
            st == PackInstaller.State.MISSING || st == PackInstaller.State.OUTDATED || job?.error != null ->
                Chip(if (job?.error != null) "Повторить" else if (st == PackInstaller.State.OUTDATED) "Обновить" else "Скачать", true, {
                    AutoPacks.want(ctx, id, byUser = true)
                }, Lucide.Download)
            !compact -> Chip("Удалить", false, { removing = true }, Lucide.Trash2)
        }
    }
    if (removing) ConfirmDialog(
        "Удалить «${p.title}»?",
        "Освободится ${mb(p.size)}. Пакет можно будет скачать снова: здесь или когда он понадобится.",
        "Удалить", { PackManager.remove(ctx, id) }, { removing = false },
    )
}

@Composable
private fun AddonBanner(text: String, action: String?, onAction: () -> Unit) {
    Row(
        Modifier.padding(top = 6.dp).clip(RoundedCornerShape(14.dp)).background(C.Sheet).border(1.dp, C.Purple, RoundedCornerShape(14.dp))
            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Lucide.Check, null, tint = C.Green, modifier = Modifier.size(20.dp))
        T(text, 14.sp, maxLines = 2, modifier = Modifier.padding(vertical = if (action == null) 10.dp else 0.dp))
        if (action != null) Chip(action, true, onAction, Lucide.Undo2)
    }
}

/** The sheet of one add-on: all it holds, what runs, what goes better with it, its packs and its settings. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddonDetails(id: String, moving: Boolean, onClose: () -> Unit, onSwitch: (Boolean) -> Unit) {
    val a = Addons.reg[id] ?: return
    val ctx = LocalContext.current
    val on = Addons.state.collectAsState().value.on.contains(id)
    CarSheet(onClose, 620.dp, scroll = true, head = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AddonBadgeIcon(a.id, on, 48.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                T(a.title, 20.sp, weight = FontWeight.SemiBold)
                T(a.category.title, 13.sp, C.Sub)
            }
            androidx.compose.material3.Switch(
                on, if (moving) null else onSwitch, enabled = !moving,
                colors = switchColors(),
            )
            IconTap(Lucide.X, "Закрыть", onClose, tint = C.Sub)
        }
    }) {
        T(a.description, 15.sp)
        val reg = Addons.reg
        val parts = buildList {
            if (a.screens.isNotEmpty()) add("Экраны: " + a.screens.joinToString(", ") { tr(AddonImpact.screenTitle(it)) })
            val cards = (a.cards.map { AddonImpact.cardTitle(it) }).distinct()
            if (cards.isNotEmpty()) add("Виджеты: " + cards.joinToString(", ") { tr(it) })
            if (a.settings.isNotEmpty()) add("Настройки: " + a.settings.joinToString(", ") { tr(it) })
        }
        if (parts.isNotEmpty()) DetailBlock("Что входит", parts)
        if (a.stops.isNotEmpty()) DetailBlock("Что работает в фоне", a.stops.map { tr(it) })
        val with = (a.soft + a.requires).mapNotNull { reg[it] }
        if (with.isNotEmpty()) DetailBlock(if (a.requires.isNotEmpty()) "Работает вместе с" else "Работает лучше вместе с", listOf(with.joinToString(", ") { tr(it.title) }))
        if (a.loads.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { a.loads.forEach { LoadPill(it) } }
        }
        a.warning?.let { Spacer(Modifier.height(10.dp)); T(it, 13.sp, C.Warn) }
        val list = remember(id) { PackManager.catalog(ctx).ofAddon(id) }
        if (list.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            T("Пакеты", 15.sp, weight = FontWeight.SemiBold)
            T("Скачиваются, когда нужны; выключение дополнения их не удаляет", 12.sp, C.Sub)
            Spacer(Modifier.height(6.dp))
            list.forEach { p -> PackLine(ctx, p.id); Spacer(Modifier.height(6.dp)) }
        }
        settingsTabOf(id)?.let { tab ->
            Spacer(Modifier.height(14.dp))
            Chip("Перейти к настройкам", false, { onClose(); AddonsNav.tab.value = tab }, Lucide.Settings)
        }
        if (id == AddonCatalog.CAR3D) ModelCreditsList()
    }
}

@Composable
private fun DetailBlock(title: String, lines: List<String>) {
    Spacer(Modifier.height(12.dp))
    T(title, 15.sp, weight = FontWeight.SemiBold)
    lines.forEach { T(it, 14.sp, C.Sub) }
}

/** The settings tab an add-on's own settings live in («Перейти к настройкам»); the same as its «Настройки:» line. */
internal fun settingsTabOf(id: String): String? = when (id) {
    AddonCatalog.CAR3D -> "look"
    AddonCatalog.VOICE_ALERTS, AddonCatalog.VOICE_ASSISTANT -> "voice"
    AddonCatalog.SENSORBOX, AddonCatalog.WIDEBAND, AddonCatalog.USB_SCREEN -> "sensors"
    AddonCatalog.TPMS, AddonCatalog.VIDEO -> "features"
    // «Машина и адаптер → ГБО (газ)», «Система → Включать музыку при запуске»
    AddonCatalog.LPG -> "car"
    AddonCatalog.MEDIA -> "system"
    else -> null
}

/** Every pack: its size, its state, install and remove; the space it all takes. */
@Composable
fun PacksSheet(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val cat = remember { PackManager.catalog(ctx) }
    val on = Addons.state.collectAsState().value.on
    CarSheet(onClose, 620.dp, scroll = true, head = {
        PanelTitle(Lucide.Package, "Пакеты") { IconTap(Lucide.X, "Закрыть", onClose, tint = C.Sub) }
    }) {
        T("Кузова, схемы и прошивки скачиваются, когда понадобятся. Удалить можно только здесь: приложение само ничего не удаляет", 13.sp, C.Sub)
        Spacer(Modifier.height(8.dp))
        if (cat.packs.isEmpty()) T("В этой сборке всё уже внутри приложения", 14.sp)
        Addons.reg.all.forEach { a ->
            val list = cat.ofAddon(a.id)
            if (list.isEmpty()) return@forEach
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AddonBadgeIcon(a.id, a.id in on, 28.dp)
                Spacer(Modifier.width(8.dp))
                T(a.title, 15.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false), maxLines = 2)
                if (a.id !in on) T("  · выключено", 13.sp, C.Sub, maxLines = 1)
            }
            list.forEach { p -> Spacer(Modifier.height(6.dp)); PackLine(ctx, p.id) }
        }
    }
}
