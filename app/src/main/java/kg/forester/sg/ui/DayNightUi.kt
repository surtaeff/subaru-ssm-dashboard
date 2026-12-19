package kg.forester.sg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.repeatOnLifecycle
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.X
import kg.forester.sg.data.ContrastFix
import kg.forester.sg.data.DayNight
import kg.forester.sg.data.DayNightPrefs
import kg.forester.sg.data.Repo
import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.data.ThemeStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the switch found last: for the line under the pair and for a pick in the sheet. */
object DayNightLive {
    var phase by mutableStateOf<DayNight.Phase?>(null)
        internal set
    var source by mutableStateOf(DayNight.Source.ZONE)
        internal set
    /** When the sun takes it to the other phase next (the wall clock), null unknown or not by the sun. */
    var next by mutableStateOf<Long?>(null)
        internal set
}

/** A dark theme: light text on its ground. Night is always one of these (design-v2: negative polarity at night). */
fun isDark(p: Palette): Boolean = ContrastFix.lightText(ThemeBuild.rgb(p.bg))

/**
 * The pair at work while the app is on the screen: every 15 s, and at once when the unit's night mode or the settings
 * change. The theme is put on only when the phase's own isn't on already, and never under «Конструктор темы».
 */
@Composable
fun DayNightRunner() {
    val cfg by DayNightPrefs.flow().collectAsState()
    val night = androidx.compose.ui.platform.LocalConfiguration.current.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
    val systemNight = when (night) {
        android.content.res.Configuration.UI_MODE_NIGHT_YES -> true
        android.content.res.Configuration.UI_MODE_NIGHT_NO -> false
        else -> null
    }
    // the unit seen to change its night mode by itself (the lights, its own schedule): for a week from then «Авто» may go by
    // it, where the driver chose «По магнитоле»
    val seen = remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(systemNight) {
        val was = seen.value
        if (was != null && systemNight != null && was != systemNight) DayNightPrefs.systemSeenAt = System.currentTimeMillis()
        seen.value = systemNight
    }
    // the night's text at 92 %: only while the pair is on and it is night by it
    LaunchedEffect(cfg.on, DayNightLive.phase) { C.nightDim = cfg.on && DayNightLive.phase == DayNight.Phase.NIGHT }
    if (!cfg.on) return
    val engine = remember { DayNight.Engine() }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(cfg, systemNight, owner) {
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                dayNightTick(engine, cfg, systemNight)
                kotlinx.coroutines.delay(15_000)
            }
        }
    }
}

private fun dayNightTick(engine: DayNight.Engine, cfg: DayNight.Config, systemNight: Boolean?) {
    val utc = System.currentTimeMillis()
    // the place: the fix now, kept for the next start; the one kept; none, the time zone's middle
    val fix = Repo.gps.value?.takeIf { !it.network || it.accuracyM < 5000f }
    var place = DayNightPrefs.place
    val lat = fix?.lat
    val lon = fix?.lon
    if (lat != null && lon != null) {
        if (DayNight.placeMoved(place, lat, lon)) DayNightPrefs.place = lat to lon
        place = lat to lon
    }
    // the zone's standard middle: summer time moves the clocks, not the sun
    val zone = DayNight.sunZoneOffset(java.util.TimeZone.getDefault())
    val phase = engine.step(cfg, android.os.SystemClock.elapsedRealtime(), utc, zone, systemNight, DayNightPrefs.systemSeenAt,
        place?.first, place?.second)
    DayNightLive.phase = phase
    DayNightLive.source = engine.source
    DayNightLive.next = if (engine.source == DayNight.Source.SUN || engine.source == DayNight.Source.ZONE)
        DayNight.nextChange(place?.first ?: DayNight.ZONE_LAT, place?.second ?: DayNight.zoneLongitude(zone), utc, phase) else null
    if (ThemeEditor.session != null) return
    putOn(cfg.themeFor(phase))
}

/** Puts the theme [id] on as the sheet does; one that is gone (an own theme deleted) is passed by. */
internal fun putOn(id: String) {
    if (Repo.settings.uiTheme == id) return
    if (ThemeSpec.isOwnId(id)) ThemeStore.get(id)?.let(ThemeStore::apply)
    else if (Palette.all.any { it.id == id }) Repo.settings.uiTheme = id
}

/**
 * A theme picked in the sheet with the pair on: it becomes the theme of the phase that is on (and goes on); a light one at
 * night becomes the day's, the night keeps its dark one. False when it was not put on now.
 */
fun chooseTheme(id: String, dark: Boolean, apply: () -> Unit): Boolean {
    val c = DayNightPrefs.get()
    val (next, now) = c.chosen(id, dark, DayNightLive.phase ?: DayNight.Phase.DAY)
    if (next != c) DayNightPrefs.set(next)
    if (now) apply()
    return now
}

/** The first pair: the theme on for its phase, Светлая or Графит for the other. */
internal fun firstPair(current: Palette): DayNight.Config =
    if (isDark(current)) DayNight.Config(on = true, day = Palette.LIGHT.id, night = current.id)
    else DayNight.Config(on = true, day = current.id, night = Palette.GRAPHITE.id)

/** «Днём и ночью» in the theme sheet and in Настройки → Внешний вид (design-v2 B4). */
@Composable
fun DayNightSection() {
    val cfg by DayNightPrefs.flow().collectAsState()
    var picking by remember { mutableStateOf<DayNight.Phase?>(null) }
    SwitchRow("Тема днём и ночью", "Днём светлая или любая, ночью тёмная: по ночному режиму магнитолы или по солнцу", cfg.on) { on ->
        DayNightPrefs.set(if (on && !cfg.on && cfg == DayNight.Config()) firstPair(C.palette) else cfg.copy(on = on))
    }
    if (!cfg.on) return
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PairSlot("Днём", cfg.day, Modifier.weight(1f)) { picking = DayNight.Phase.DAY }
        PairSlot("Ночью", cfg.night, Modifier.weight(1f)) { picking = DayNight.Phase.NIGHT }
    }
    Spacer(Modifier.height(10.dp))
    val modes = listOf(DayNight.Mode.AUTO to "Авто", DayNight.Mode.DAY to "День", DayNight.Mode.NIGHT to "Ночь")
    Segmented(modes.map { it.second }, modes.indexOfFirst { it.first == cfg.mode }) { DayNightPrefs.set(cfg.copy(mode = modes[it].first)) }
    if (cfg.mode == DayNight.Mode.AUTO) {
        // what «Авто» goes by: the sun unless the driver picks the unit's night mode (headlights by day read as night)
        Spacer(Modifier.height(10.dp))
        Segmented(listOf("По солнцу", "По магнитоле"), if (cfg.unit) 1 else 0) { DayNightPrefs.set(cfg.copy(unit = it == 1)) }
        Spacer(Modifier.height(4.dp))
        SettingHint("Магнитола, подключённая к фарам, видит ночь всегда, когда горит ближний свет")
        if (cfg.unit && DayNightLive.source != DayNight.Source.SYSTEM)
            SettingHint("Магнитола ещё не меняла ночной режим при работе приложения: пока по солнцу")
    }
    Spacer(Modifier.height(8.dp))
    T(statusLine(cfg), LocalCar.current.secondary, C.Sub, maxLines = 2)
    picking?.let { ph -> PairPicker(ph, cfg) { picking = null } }
}

/** What the switch goes by now, in a line (whole sentences: each has its own translation). */
@Composable
private fun statusLine(cfg: DayNight.Config): String {
    val phase = DayNightLive.phase
    if (cfg.mode != DayNight.Mode.AUTO) return if (cfg.mode == DayNight.Mode.NIGHT) "Всегда ночная тема, пока не вернёте «Авто»" else "Всегда дневная тема, пока не вернёте «Авто»"
    if (phase == null) return "Тема сменится сама"
    val night = phase == DayNight.Phase.NIGHT
    val next = DayNightLive.next?.let { SimpleDateFormat("HH:mm", Locale.US).format(Date(it)) }
    return when (DayNightLive.source) {
        DayNight.Source.SYSTEM -> if (night) "Сейчас ночь: по ночному режиму магнитолы (фары, подсветка)" else "Сейчас день: по ночному режиму магнитолы (фары, подсветка)"
        DayNight.Source.SUN -> when {
            next == null -> if (night) "Сейчас ночь: по солнцу" else "Сейчас день: по солнцу"
            night -> "Сейчас ночь: по солнцу, рассвет около $next"
            else -> "Сейчас день: по солнцу, закат около $next"
        }
        else -> if (night) "Сейчас ночь: по часовому поясу, место по GPS ещё не известно" else "Сейчас день: по часовому поясу, место по GPS ещё не известно"
    }
}

/** One half of the pair: its picture and name; a tap picks another. */
@Composable
private fun PairSlot(label: String, id: String, modifier: Modifier, onClick: () -> Unit) {
    val p = remember(id, ThemeStore.flow().collectAsState().value) { ThemeBuild.palette(id) }
    Column(modifier) {
        T(label, LocalCar.current.secondary, C.Sub, FontWeight.Medium, maxLines = 1)
        Spacer(Modifier.height(6.dp))
        ThemeCard(p.title, false, Modifier.fillMaxWidth(), onClick) { ThemeThumbnail(p, Modifier.fillMaxSize()) }
    }
}

/** The themes for one half of the pair; the night's only the dark ones. */
@Composable
private fun PairPicker(phase: DayNight.Phase, cfg: DayNight.Config, onClose: () -> Unit) {
    val own by ThemeStore.flow().collectAsState()
    val all = remember(own) { Palette.all + own.map { ThemeBuild.build(it) } }
    val shown = if (phase == DayNight.Phase.NIGHT) all.filter(::isDark) else all
    val current = cfg.themeFor(phase)
    CarSheet(onClose, 620.dp, 600.dp, head = {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            T(if (phase == DayNight.Phase.NIGHT) "Тема ночью" else "Тема днём", Ui.title(LocalCar.current), weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconTap(Lucide.X, "Закрыть", onClose, tint = C.Text)
        }
        if (phase == DayNight.Phase.NIGHT) SettingHint("Ночью только тёмные темы: светлая слепит и отражается в стекле")
        Spacer(Modifier.height(10.dp))
    }) {
        androidx.compose.foundation.layout.BoxWithConstraints {
            val perRow = (maxWidth / (LocalCar.current.secondary.asDp() * 6f + 16.dp)).toInt().coerceIn(2, 6)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.chunked(perRow).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { p ->
                            ThemeCard(p.title, p.id == current, Modifier.weight(1f), {
                                DayNightPrefs.set(if (phase == DayNight.Phase.NIGHT) cfg.copy(night = p.id) else cfg.copy(day = p.id))
                                onClose()
                            }) { ThemeThumbnail(p, Modifier.fillMaxSize()) }
                        }
                        repeat(perRow - row.size) { Box(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

/** Debug builds: … --es dayNight auto|day|night|off. */
fun dayNightDebug(v: String) {
    val c = DayNightPrefs.get().let { if (it == DayNight.Config()) firstPair(C.palette).copy(on = false) else it }
    DayNightPrefs.set(when (v) {
        "off" -> c.copy(on = false)
        "day" -> c.copy(on = true, mode = DayNight.Mode.DAY)
        "night" -> c.copy(on = true, mode = DayNight.Mode.NIGHT)
        else -> c.copy(on = true, mode = DayNight.Mode.AUTO)
    })
}
