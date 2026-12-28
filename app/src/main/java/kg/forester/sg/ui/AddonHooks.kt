package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.*
import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.addons.Addons
import kg.forester.sg.data.Repo
import kg.forester.sg.data.TileCfg
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.roundToInt

/**
 * The small places elsewhere that lead to «Дополнения» or hide what a switched-off add-on owns. Kept here, so the
 * screens they sit in carry one call each.
 */
object AddonsNav {
    /** A settings tab asked for from elsewhere («Открыть»): SettingsScreen goes to it. */
    val tab = MutableStateFlow<String?>(null)

    /** Settings → «Дополнения», from any screen. */
    fun open() {
        tab.value = "addons"
        Repo.openScreen.value = System.nanoTime() to "Settings"
    }
}

/** The settings' tabs as now: «Датчики и экраны» only with SensorBox, the wideband or the USB screen on, or on a phone with Android Auto. */
@Composable
fun settingsTabs(): List<SettingsTab> {
    val on = Addons.state.collectAsState().value.on
    val hardware = listOf(AddonCatalog.SENSORBOX, AddonCatalog.WIDEBAND, AddonCatalog.USB_SCREEN).any { it in on } ||
        kg.forester.sg.data.AutoDisplay.installed.collectAsState().value
    return SETTINGS_TABS.filter { it.id != "sensors" || hardware }
}

/** Goes to a tab asked for by [AddonsNav.open]. */
@Composable
fun AddonsTabRequest(tabs: List<SettingsTab>, select: (Int) -> Unit) {
    val want by AddonsNav.tab.collectAsState()
    LaunchedEffect(want, tabs.size) {
        val id = want ?: return@LaunchedEffect
        val i = tabs.indexOfFirst { it.id == id }
        if (i >= 0) select(i)
        AddonsNav.tab.value = null
    }
}

/** The «Новое» mark on the «Дополнения» tab until it is opened once. */
@Composable
fun AddonsNewBadge(tabId: String, content: @Composable () -> Unit) {
    val seen = Addons.state.collectAsState().value.seen
    if (tabId != "addons" || seen) { content(); return }
    Box {
        content()
        NewPill(Modifier.align(Alignment.TopEnd).offset(6.dp, (-6).dp))
    }
}

@Composable
internal fun NewPill(modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(C.Accent).padding(horizontal = 6.dp, vertical = 1.dp)) {
        T("Новое", 11.sp, C.OnAccent, FontWeight.SemiBold)
    }
}

/** «Функции»: where the switches of «Замеры», G-метр and «Видео» went. */
@Composable
fun AddonsMovedHint() {
    AddonLinkRow(Lucide.Puzzle, "Экраны «Замеры», «Видео» и G-метр теперь включаются в «Дополнениях»", "Открыть")
}

/** A line in place of what a switched-off add-on owns, with the way to switch it on. */
@Composable
fun AddonOffLine(addon: String, text: String) {
    AddonLinkRow(addonIcon(addon), text, "Дополнения")
}

@Composable
private fun AddonLinkRow(icon: ImageVector, text: String, button: String) {
    Row(
        Modifier.fillMaxWidth().clip(Rounded).background(C.CardHi).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = C.Violet, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        T(text, 13.sp, C.Sub, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Chip(button, false, { AddonsNav.open() })
    }
}

/** «Звук и голос» with the assistant switched off: the sound settings and a card that says where it went. */
@Composable
fun VoiceSettingsWithoutAssistant() {
    Row(Modifier.fillMaxSize()) {
        Panel(Modifier.width(470.dp).fillMaxHeight().verticalScroll(rememberScrollState())) { SoundSettings() }
        Spacer(Modifier.width(12.dp))
        Panel(Modifier.weight(1f).fillMaxHeight()) { AddonOffCard(AddonCatalog.VOICE_ASSISTANT) }
    }
}

/** A switched-off add-on's place: what it does and a button that switches it on (with its confirmation-free path). */
@Composable
fun AddonOffCard(addon: String) {
    val a = Addons.reg[addon] ?: return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AddonBadgeIcon(a.id, false, 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                T(a.title, 17.sp, weight = FontWeight.SemiBold)
                T("Выключено в «Дополнениях»", 13.sp, C.Sub)
            }
        }
        T(a.description, 14.sp, C.Sub)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Включить", true, { Addons.controller.set(a.id, true) }, Lucide.Power)
            Chip("Все дополнения", false, { AddonsNav.open() }, Lucide.Puzzle)
        }
    }
}

/** A hidden card of a switched-off add-on in the free layout while editing: a dashed outline where it comes back. */
@Composable
fun BoxWithConstraintsScope.AddonGhost(t: TileCfg, title: String, w: Float, h: Float) {
    val r = t.free ?: return
    val density = LocalDensity.current
    val edge = C.Sub
    Box(
        Modifier
            .offset { IntOffset((r.x * w).roundToInt(), (r.y * h).roundToInt()) }
            .size(with(density) { (r.w * w).toDp() }, with(density) { (r.h * h).toDp() })
            .padding(3.dp)
            .drawBehind {
                drawRoundRect(
                    edge.copy(alpha = 0.7f), cornerRadius = CornerRadius(12.dp.toPx()),
                    style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 6.dp.toPx()))),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(6.dp)) {
            Icon(Lucide.EyeOff, null, tint = C.Sub, modifier = Modifier.size(18.dp))
            if (title.isNotEmpty()) T(title, 12.sp, C.Sub, FontWeight.SemiBold, maxLines = 1)
            T("выключено в «Дополнениях»", 11.sp, C.Sub, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

/** The last line of «Добавить виджет»: more cards wait in switched-off add-ons. */
@Composable
fun AddonsMoreWidgets(n: Int, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clip(RoundedCornerShape(10.dp)).background(C.CardHi)
            .border(1.dp, C.Border, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Lucide.Puzzle, null, tint = C.Violet, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        T("Ещё $n в выключенных дополнениях", 13.sp, C.Sub, modifier = Modifier.weight(1f))
        Chip("Открыть", false, { onClose(); AddonsNav.open() })
    }
}

/** A note under the menu editor: the screens of switched-off add-ons are kept, not listed. */
@Composable
fun AddonsMenuNote() {
    val on = Addons.state.collectAsState().value.on
    val off = Addons.reg.all.filter { it.id !in on && it.screens.isNotEmpty() }
    if (off.isEmpty()) return
    Spacer(Modifier.height(6.dp))
    AddonLinkRow(Lucide.Puzzle, "Выключены в «Дополнениях»: " + off.joinToString(", ") { it.title }, "Открыть")
}

/** The Lucide icon of an add-on (the registry keeps its name). */
fun addonIcon(id: String): ImageVector = when (Addons.reg[id]?.icon) {
    "Car" -> Lucide.Car
    "Music" -> Lucide.Music
    "Clapperboard" -> Lucide.Clapperboard
    "MapPinned" -> Lucide.MapPinned
    "AudioLines" -> Lucide.AudioLines
    "Mic" -> Lucide.Mic
    "Timer" -> Lucide.Timer
    "Move3d" -> Lucide.Move3d
    "Cpu" -> Lucide.Cpu
    "Flame" -> Lucide.Flame
    "Monitor" -> Lucide.Monitor
    "Disc3" -> Lucide.Disc3
    "Fuel" -> Lucide.Fuel
    "FileCog" -> Lucide.FileCog
    else -> Lucide.Package
}

/** The add-on's icon in a round badge of its category's colour; grey while off. */
@Composable
fun AddonBadgeIcon(id: String, on: Boolean, side: androidx.compose.ui.unit.Dp = 40.dp) {
    val tint = if (on) addonTint(id) else C.Gray
    Box(Modifier.size(side).clip(androidx.compose.foundation.shape.CircleShape).background(tint.copy(alpha = if (on) 0.18f else 0.12f)), contentAlignment = Alignment.Center) {
        Icon(addonIcon(id), null, tint = if (on) tint else C.Sub, modifier = Modifier.size(side * 0.5f))
    }
}

/** One colour per category, from the theme's own hues; never the red of the warnings (Медиа was red and read as one). */
@Composable
fun addonTint(id: String): androidx.compose.ui.graphics.Color = when (Addons.reg[id]?.category) {
    kg.forester.sg.addons.AddonCategory.LOOK -> C.Violet
    kg.forester.sg.addons.AddonCategory.MEDIA -> C.Blue
    kg.forester.sg.addons.AddonCategory.NAV -> C.Green
    kg.forester.sg.addons.AddonCategory.VOICE -> C.Violet
    kg.forester.sg.addons.AddonCategory.PERF -> C.Orange
    kg.forester.sg.addons.AddonCategory.HARDWARE -> C.Yellow
    null -> C.Sub
}

/** A download mark on a 3D body's picture while its pack isn't on the unit, the percent while it comes. */
@Composable
fun CarPackMark(model: String, modifier: Modifier = Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pack = kg.forester.sg.packs.AutoPacks.bodyPack(model) ?: return
    val v by kg.forester.sg.packs.PackFs.version.collectAsState()
    val jobs by kg.forester.sg.packs.PackManager.jobs.collectAsState()
    val here by androidx.compose.runtime.produceState(true, v, pack) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { kg.forester.sg.packs.PackManager.usable(ctx, pack) }
    }
    if (here) return
    val job = jobs[pack]
    Row(
        modifier.padding(4.dp).clip(RoundedCornerShape(8.dp)).background(C.Sheet.copy(alpha = 0.9f)).padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Lucide.Download, null, tint = C.Sub, modifier = Modifier.size(12.dp))
        val size = kg.forester.sg.packs.PackManager.catalog(ctx)[pack]?.size ?: 0L
        T(if (job?.running == true) " ${job.percent} %" else " " + mb(size), 10.sp, C.Sub, maxLines = 1)
    }
}

/**
 * Over the 3D car on «Главная» while the body it should show is a pack not on the unit yet (an update moved 12 bodies
 * out of the APK, spec 0.1.1): the SG5 stands in, and this says which body is coming and how far it is; failed or
 * waiting for the network, it offers the download by hand. Nothing at all once the body is here (or built in).
 */
@Composable
fun CarPackStatus(modifier: Modifier = Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val model by Repo.car3d.collectAsState()
    val other by kg.forester.sg.data.CarKind.other.collectAsState()
    val demo by Repo.demoOn.collectAsState()
    val addons by Addons.state.collectAsState()
    val v by kg.forester.sg.packs.PackFs.version.collectAsState()
    val jobs by kg.forester.sg.packs.PackManager.jobs.collectAsState()
    val pack = androidx.compose.runtime.remember(model, other, demo, addons.on, v) { kg.forester.sg.packs.AutoPacks.neededNow().firstOrNull() } ?: return
    val here by androidx.compose.runtime.produceState(true, v, pack) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { kg.forester.sg.packs.PackManager.usable(ctx, pack) }
    }
    if (here) return
    val p = androidx.compose.runtime.remember(pack) { kg.forester.sg.packs.PackManager.catalog(ctx)[pack] } ?: return
    val job = jobs[pack]
    Row(
        modifier.padding(8.dp).clip(RoundedCornerShape(12.dp)).background(C.Sheet.copy(alpha = 0.9f)).border(1.dp, C.Border, RoundedCornerShape(12.dp))
            .padding(start = 12.dp, end = if (job?.running == true) 12.dp else 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (job?.running == true) {
            val ring = C.Violet
            val track = C.Border
            androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
                val w = 2.5.dp.toPx()
                val inset = androidx.compose.ui.geometry.Offset(w / 2, w / 2)
                val box = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
                drawArc(track, 0f, 360f, false, inset, box, style = Stroke(w))
                drawArc(ring, -90f, 360f * job.percent / 100f, false, inset, box, style = Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
        } else Icon(if (job?.error != null) Lucide.CloudOff else Lucide.Download, null, tint = C.Sub, modifier = Modifier.size(18.dp))
        Column {
            T(p.title, 13.sp, weight = FontWeight.SemiBold, maxLines = 1)
            T(
                when {
                    job?.running == true -> "Загружается: ${job.percent} %"
                    job?.error != null -> job.error
                    else -> "Скачается, когда будет сеть"
                },
                12.sp, C.Sub, maxLines = 2,
            )
        }
        if (job?.running != true) Chip(if (job?.error != null) "Повторить" else "Скачать", false, {
            kg.forester.sg.packs.AutoPacks.want(ctx, pack, byUser = true)
        }, Lucide.Download)
    }
}

