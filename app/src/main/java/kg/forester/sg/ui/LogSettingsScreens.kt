package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import com.composables.icons.lucide.*
import kotlinx.coroutines.launch
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kg.forester.sg.data.Repo
import kg.forester.sg.data.lhNow
import kg.forester.sg.data.EcuCaps
import kotlinx.coroutines.delay
import java.io.File

/** A CSV picked by the driver, copied into the cache's folder [to] (emptied first): what another app gave may be gone later. Null: it can't be read. */
internal suspend fun copyCsv(ctx: android.content.Context, uri: android.net.Uri, to: String): File? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    runCatching {
        val name = ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "import.csv"
        val dir = File(ctx.cacheDir, to).apply { deleteRecursively(); mkdirs() }
        File(dir, name.replace('/', '_')).also { out ->
            ctx.contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use { i.copyTo(it) } }
        }
    }.onFailure { kg.forester.sg.ssm.SsmTrace.log("csv open: $it") }.getOrNull()
}

internal fun FilePicker.openCsv() =
    open(arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "application/octet-stream"), setOf("csv", "txt"))

@Composable
fun LogScreen() {
    val ctx = LocalContext.current
    val current by Repo.logFile.collectAsState()
    var enabled by remember { mutableStateOf(Repo.settings.logEnabled) }
    var files by remember { mutableStateOf(listOf<File>()) }
    // read with the listing: a file's length is a call to the disk, not for the main thread at each recomposition
    var sizes by remember { mutableStateOf(emptyMap<String, Long>()) }
    val listScope = androidx.compose.runtime.rememberCoroutineScope()
    suspend fun listFiles() {
        val (list, lengths) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val l = File(ctx.getExternalFilesDir(null), "logs").listFiles()?.sortedByDescending { it.name } ?: emptyList()
            l to l.associate { it.name to it.length() }
        }
        files = list
        sizes = lengths
    }
    LaunchedEffect(Unit) {
        while (true) {
            listFiles()
            delay(5000)
        }
    }

    var viewing by remember { mutableStateOf<File?>(null) }
    viewing?.let { f -> LogViewer(f) { viewing = null }; return }
    Row(Modifier.fillMaxSize()) {
        // the current values beside it have the longer lines
        // wider than before: the files' dates were cut on a 7-8" unit (Enderold, 2026-11-17); «Текущие значения» on the
        // right have room to spare
        Panel(Modifier.width(if (LocalCar.current.small) 340.dp else 460.dp).fillMaxHeight()) {
            ListWithHead({
            PanelTitle(Lucide.FileText, "Запись лога")
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                T("Писать лог при работе двигателя", 15.sp, modifier = Modifier.weight(1f))
                Switch(enabled, {
                    enabled = it; Repo.settings.logEnabled = it
                }, colors = switchColors())
            }
            Spacer(Modifier.height(6.dp))
            HandLogButton()
            DefogLogSwitch()
            Spacer(Modifier.height(8.dp))
            T("Текущий файл: ${current ?: "—"}", 13.sp, C.Sub)
            T("Папка: Android/data/kg.forester.sg/files/logs", 13.sp, C.Sub)
            Spacer(Modifier.height(8.dp))
            var hours by remember { mutableStateOf(Repo.settings.logRetentionHours) }
            T("Хранить подробные логи:", 14.sp)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf(24, 72, 168).forEach { h ->
                    Chip(if (h == 168) "7 дн" else "${h / 24} сут", hours == h, { hours = h; Repo.settings.logRetentionHours = h })
                    Spacer(Modifier.width(6.dp))
                }
            }
            SettingHint("Старые файлы удаляются автоматически раз в час, папка не больше 200 МБ. Графики расхода хранятся 35 дней, поездки и заправки — всегда.")
            Spacer(Modifier.height(8.dp))
            var pick by remember { mutableStateOf(false) }
            // a CSV from elsewhere (a laptop logger, a spreadsheet, a friend's log) opens in the same charts
            val openCsv = rememberFilePicker { uri ->
                if (uri != null) listScope.launch {
                    val f = copyCsv(ctx, uri, "import")
                    if (f != null) viewing = f
                    else android.widget.Toast.makeText(ctx, kg.forester.sg.data.tr("Не удалось открыть файл"), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Chip("Что писать в лог…", false, { pick = true })
                Spacer(Modifier.width(6.dp))
                Chip("Открыть CSV…", false, { openCsv.openCsv() }, Lucide.FolderOpen)
            }
            if (pick) LogColumnsDialog { pick = false }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Lucide.FolderOpen, null, tint = C.Violet, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                T("Файлы", 15.sp, weight = androidx.compose.ui.text.font.FontWeight.Medium, modifier = Modifier.weight(1f))
                if (files.isNotEmpty()) T("${files.size} шт · ${fileSize(sizes.values.sum())}", 12.sp, C.Sub)
            }
            Spacer(Modifier.height(6.dp))
            T(if (files.isEmpty()) "Пока нет: файл появится, когда заведётся двигатель." else "Нажмите на файл — откроются графики. Справа: скачать в «Загрузки», поделиться, удалить.", 12.sp, C.Sub)
            Spacer(Modifier.height(6.dp))
            }, roomyAt = 620.dp) {
                items(files.size) { i ->
                    val f = files[i]
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(C.Border.copy(alpha = 0.6f)))
                    Row(Modifier.fillMaxWidth().background(C.CardHi).clickable { viewing = f }.padding(start = 10.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        val now = f.name == current
                        Icon(if (now) Lucide.CirclePlay else Lucide.FileSpreadsheet, null,
                            tint = if (now) C.Green else C.Sub, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        // the date and time first and the size under it: the raw name and a size column beside it left
                        // «2026-11-1…» on a 7-8" unit, no day to tell the drives apart (Enderold, 2026-11-17)
                        Column(Modifier.weight(1f)) {
                            T(logLabel(f.name), 13.sp, maxLines = 1)
                            T(fileSize(sizes[f.name] ?: 0L), 11.sp, C.Sub, maxLines = 1)
                        }
                        Spacer(Modifier.width(2.dp))
                        // no «›» after the buttons: the whole row opens the charts, and the room goes to the date
                        LogFileActions(f) { listScope.launch { listFiles() } }
                    }
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Panel(Modifier.weight(1f).fillMaxHeight()) {
            PanelTitle(Lucide.Activity, "Текущие значения")
            Spacer(Modifier.height(10.dp))
            CurrentValues()
        }
    }
}

/**
 * «Текущие значения» of the log's screen. Each row reads its own value, at the pace the eye reads digits: the list of
 * files beside it and the other rows are left alone when one of some thirty changes (7-13 times a second).
 */
@Composable
private fun CurrentValues() {
    val live = Repo.live.collectAsState()
    val guard = Repo.guard.collectAsState()
    // «AVCS: обе стороны» and «Ток клапанов AVCS»: rows of their own where the ECU gives them
    val has by guard.slot { g -> listOf(g.avcsInL, g.avcsExL, g.avcsExR, g.ocvInR, g.ocvInL, g.ocvExR, g.ocvExL).map { it != null } }
    val engine = listOf(
        LiveRow(Lucide.Gauge, "Обороты", "об/мин") { e, _ -> e.rpm?.toString() },
        LiveRow(Lucide.Car, "Скорость", kg.forester.sg.data.DistanceUnits.speedUnit) { e, _ -> kg.forester.sg.data.SpeedShown.kmh(e)?.let { kg.forester.sg.data.DistanceUnits.speed(it) }?.toString() },
        LiveRow(Lucide.Thermometer, "Темп. ОЖ", "°C") { e, _ -> e.coolantC?.toString() },
        LiveRow(Lucide.Wind, "Темп. впуска", "°C") { e, _ -> e.intakeC?.toString() },
        LiveRow(Lucide.BatteryCharging, "Напряжение", "В") { e, _ -> e.batteryV?.let { fmtF(it, 2) } },
        LiveRow(Lucide.Activity, "Дроссель", "%") { e, _ -> e.throttlePct?.let { fmtF(it) } },
        LiveRow(Lucide.Footprints, "Педаль газа", "%") { e, _ -> e.pedalPct?.let { fmtF(it, 0) } },
        LiveRow(Lucide.Weight, "Нагрузка", "г/об") { e, _ -> e.loadGRev?.let { fmtF(it, 2) } },
        LiveRow(Lucide.RotateCw, if (has[0]) "AVCS впуск, правый" else "AVCS", "°") { e, _ -> e.avcsDeg?.let { fmtF(it, 0) } },
    ) + listOfNotNull(
        // «AVCS: обе стороны»: the left intake and the exhausts, where the ECU gives them
        if (has[0]) LiveRow(Lucide.RotateCw, "AVCS впуск, левый", "°") { _, g -> g.avcsInL?.let { fmtF(it, 0) } } else null,
        if (has[1]) LiveRow(Lucide.RotateCw, "AVCS выпуск, левый", "°") { _, g -> g.avcsExL?.let { fmtF(it, 0) } } else null,
        if (has[2]) LiveRow(Lucide.RotateCw, "AVCS выпуск, правый", "°") { _, g -> g.avcsExR?.let { fmtF(it, 0) } } else null,
        // «Ток клапанов AVCS»: the valve currents, where the ECU gives them
        if (has[3]) LiveRow(Lucide.Zap, "Ток клапана AVCS: впуск, правый", "мА") { _, g -> g.ocvInR?.let { fmtF(it, 0) } } else null,
        if (has[4]) LiveRow(Lucide.Zap, "Ток клапана AVCS: впуск, левый", "мА") { _, g -> g.ocvInL?.let { fmtF(it, 0) } } else null,
        if (has[5]) LiveRow(Lucide.Zap, "Ток клапана AVCS: выпуск, правый", "мА") { _, g -> g.ocvExR?.let { fmtF(it, 0) } } else null,
        if (has[6]) LiveRow(Lucide.Zap, "Ток клапана AVCS: выпуск, левый", "мА") { _, g -> g.ocvExL?.let { fmtF(it, 0) } } else null,
    )
    val fuel = listOf(
        LiveRow(Lucide.AirVent, "MAF", "г/с") { e, _ -> e.mafGs?.let { fmtF(it, 2) } },
        LiveRow(Lucide.Syringe, "Впрыск", "мс") { e, _ -> e.injPwMs?.let { fmtF(it, 2) } },
        LiveRow(Lucide.Percent, "Загрузка форсунок", "%") { e, _ -> e.injDutyPct?.let { fmtF(it, 0) } },
        LiveRow(Lucide.Crosshair, "Коррекция A/F", "%") { e, _ -> e.afCorrPct?.let { fmtF(it) } },
        LiveRow(Lucide.ChartLine, "Обучение A/F", "%") { e, _ -> e.afLearnPct?.let { fmtF(it) } },
        LiveRow(Lucide.FlaskConical, kg.forester.sg.data.Mixture.label("AFR"), "") { e, _ -> e.afr?.let { kg.forester.sg.data.Mixture.text(it) } },
    )
    val ignition = listOf(
        LiveRow(Lucide.Zap, "УОЗ", "°") { e, _ -> e.timingDeg?.let { fmtF(it) } },
        LiveRow(Lucide.Flame, "P23: поправка УОЗ (сумма, не откат)", "°") { e, _ -> e.kcaDeg?.let { fmtF(it) } },
        LiveRow(Lucide.Scale, "IAM", kg.forester.sg.data.IamScale.unit) { _, g -> g.iam?.let { kg.forester.sg.data.IamScale.text(it) } },
        LiveRow(Lucide.SquareActivity, "FBKC (откат)", "°") { _, g -> g.fbkc?.let { fmtF(it) } },
        LiveRow(Lucide.Waves, "FLKC (обучение)", "°") { _, g -> g.flkc?.let { fmtF(it) } },
    )
    val boost = listOf(
        LiveRow(Lucide.Mountain, "Атм. давление", kg.forester.sg.data.DistanceUnits.pressureUnit) { e, _ -> kg.forester.sg.data.DistanceUnits.pressureText(e.baroKpa) },
        LiveRow(Lucide.Gauge, "Абс. давление", kg.forester.sg.data.DistanceUnits.pressureUnit) { e, _ -> kg.forester.sg.data.DistanceUnits.pressureText(e.mapKpa) },
        LiveRow(Lucide.CircleArrowUp, "Наддув (отн.)", kg.forester.sg.data.DistanceUnits.pressureUnit) { e, _ -> kg.forester.sg.data.DistanceUnits.pressureText(e.gaugeKpa) },
        LiveRow(Lucide.Target, "Целевой наддув", kg.forester.sg.data.DistanceUnits.pressureUnit) { _, g -> kg.forester.sg.data.DistanceUnits.pressureText(g.targetBoostKpa) },
        LiveRow(Lucide.Fan, "Wastegate", "%") { e, _ -> e.wastegatePct?.let { fmtF(it, 0) } },
    )
    Row(Modifier.fillMaxWidth().dimStale().verticalScroll(androidx.compose.foundation.rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LiveGroup(Lucide.Gauge, "Двигатель", C.Blue, engine, live, guard)
            LiveGroup(Lucide.Zap, "Зажигание и детонация", C.Orange, ignition, live, guard)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LiveGroup(Lucide.Fuel, "Топливо", C.Green, fuel, live, guard)
            LiveGroup(Lucide.Fan, "Наддув", C.Violet, boost, live, guard)
        }
    }
}

private class LiveRow(
    val icon: androidx.compose.ui.graphics.vector.ImageVector, val name: String, val unit: String,
    val read: (kg.forester.sg.ssm.EcuSnapshot, kg.forester.sg.service.GuardState) -> String?,
)

/** One block of «Текущие значения»: a header with the group's icon, then the rows divided by thin lines. */
@Composable
private fun LiveGroup(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, tint: androidx.compose.ui.graphics.Color, rows: List<LiveRow>,
    live: androidx.compose.runtime.State<kg.forester.sg.ssm.EcuSnapshot>, guard: androidx.compose.runtime.State<kg.forester.sg.service.GuardState>) {
    Column(
        Modifier.fillMaxWidth().clip(Rounded).background(C.CardHi)
            .border(1.dp, C.Border, Rounded).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).clip(androidx.compose.foundation.shape.CircleShape).background(tint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(10.dp))
            T(title, 15.sp, weight = androidx.compose.ui.text.font.FontWeight.SemiBold)
        }
        Spacer(Modifier.height(6.dp))
        rows.forEachIndexed { i, r ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(C.Border.copy(alpha = 0.6f)))
            LiveLine(r, live, guard)
        }
    }
}

@Composable
private fun LiveLine(r: LiveRow, live: androidx.compose.runtime.State<kg.forester.sg.ssm.EcuSnapshot>, guard: androidx.compose.runtime.State<kg.forester.sg.service.GuardState>) {
    val text by rememberDigits { r.read(live.value, guard.value) ?: "—" }
    val none = text == "—"
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(r.icon, null, tint = C.Sub, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        FitText(r.name, LocalCar.current.secondary, Modifier.weight(1f), C.Sub)
        T(text, 15.sp, if (none) C.Sub else C.Text, weight = androidx.compose.ui.text.font.FontWeight.Medium)
        if (r.unit.isNotEmpty() && !none) {
            Spacer(Modifier.width(4.dp))
            T(r.unit, 12.sp, C.Sub)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen() {
    var tab by remember { mutableStateOf(0) }
    // the tabs of switched-off add-ons go (Настройки → «Дополнения»), and «Открыть» elsewhere comes to that tab
    val tabs = settingsTabs()
    AddonsTabRequest(tabs) { tab = it }
    if (tab >= tabs.size) tab = 0
    // Back leaves the settings from any tab, to the screen before them (MainActivity's App, uxfix #12); it went to the
    // first tab first, and a driver in «Система» needed two presses and saw «Внешний вид» flash by
    val tabsScroll = androidx.compose.foundation.rememberScrollState()
    LaunchedEffect(tab) { if (tab == 0) tabsScroll.animateScrollTo(0) }
    Column(Modifier.fillMaxSize()) {
        // one line that scrolls: on a 7" screen two lines of tabs left a panel no room
        Row(Modifier.fillMaxWidth().cueRow(tabsScroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.forEachIndexed { i, t ->
                AddonsNewBadge(t.id) {
                    Chip(if (t.id == "contact") kg.forester.sg.data.I18n.pick(t.title, "Contact") else t.title, tab == i, { tab = i }, t.icon, Modifier.keepInView(tab == i))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.weight(1f)) {
            when (tabs[tab].id) {
                "look" -> AppearanceSettings()
                "voice" -> VoiceSettings()
                "car" -> CarAdapterSettings(onOpenLook = { tab = tabs.indexOfFirst { it.id == "look" } })
                "features" -> FeatureSettings()
                "addons" -> AddonsScreen()
                "shortcuts" -> ShortcutSettings()
                "sensors" -> ExtraSensorSettings()
                "system" -> SystemSettings()
                else -> ContactSettings()
            }
        }
    }
}

/** A tab of the settings, in the order the driver looks for them. */
class SettingsTab(val id: String, val title: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

val SETTINGS_TABS = listOf(
    SettingsTab("look", "Внешний вид", Lucide.Palette),
    SettingsTab("voice", "Звук и голос", Lucide.Volume2),
    SettingsTab("car", "Машина и адаптер", Lucide.Car),
    SettingsTab("features", "Функции", Lucide.ToggleRight),
    SettingsTab("addons", "Дополнения", Lucide.Puzzle),
    SettingsTab("shortcuts", "Кнопки запуска", Lucide.LayoutGrid),
    SettingsTab("sensors", "Датчики и экраны", Lucide.Cpu),
    SettingsTab("system", "Система", Lucide.Cog),
    SettingsTab("contact", "Связь", Lucide.MessageCircle),
)

/** A heading inside a settings panel, with the room above it. */
@Composable
internal fun SettingsSection(title: String) {
    val p = C.palette
    // the calm themes (design-v2 A3): a quiet heading in the captions' size and colour, no band, more air above it
    if (p.calm) {
        Spacer(Modifier.height(Ui.s6))
        T(title, LocalCar.current.secondary, C.Sub, androidx.compose.ui.text.font.FontWeight.Medium, Modifier.fillMaxWidth())
        Spacer(Modifier.height(Ui.s1))
        return
    }
    Spacer(Modifier.height(16.dp))
    T(
        p.titled(title), 16.sp, C.titleColor(C.Violet), androidx.compose.ui.text.font.FontWeight.SemiBold,
        Modifier.fillMaxWidth().then(p.titleBand?.let { Modifier.background(it).padding(horizontal = 8.dp, vertical = 3.dp) } ?: Modifier),
        tracking = if (p.titleTracking > 0f) androidx.compose.ui.unit.TextUnit(p.titleTracking, androidx.compose.ui.unit.TextUnitType.Em) else androidx.compose.ui.unit.TextUnit.Unspecified,
    )
    Spacer(Modifier.height(8.dp))
}

/** «Давление»: only what is shown changes, see [kg.forester.sg.data.DistanceUnits.bar]. */
@Composable
private fun PressureUnitChooser() {
    val s = kg.forester.sg.data.Repo.settings
    val bar = kg.forester.sg.data.DistanceUnits.bar
    SettingTitle("Давление")
    SettingHint("Разрежение, целевой наддув, абсолютное и атмосферное давление, в том числе у параметров со страницы «Датчики». " +
        "Карточка «Наддув» всегда в барах. Логи всегда в кПа")
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("кПа", !bar, { s.pressureBar = false })
        Chip("бар", bar, { s.pressureBar = true })
    }
}

/** «Скорость на приборах»: the ECU's, the ECU's corrected or the satellites', see [kg.forester.sg.data.SpeedShown]. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SpeedSourceChooser() {
    val s = kg.forester.sg.data.Repo.settings
    val shown = kg.forester.sg.data.SpeedShown
    val source = shown.source
    val manual = shown.manualPct
    SettingTitle("Скорость на приборах")
    SettingHint("Блок двигателя может врать из-за других шин или главной пары. Поездки, замеры и предупреждения от этого выбора не меняются")
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("Из ЭБУ", source == kg.forester.sg.data.SpeedShown.Source.ECU, { s.speedSource = kg.forester.sg.data.SpeedShown.Source.ECU })
        Chip("ЭБУ с поправкой", source == kg.forester.sg.data.SpeedShown.Source.CORRECTED, { s.speedSource = kg.forester.sg.data.SpeedShown.Source.CORRECTED })
        Chip("По GPS", source == kg.forester.sg.data.SpeedShown.Source.GPS, { s.speedSource = kg.forester.sg.data.SpeedShown.Source.GPS })
    }
    if (source == kg.forester.sg.data.SpeedShown.Source.GPS) {
        Spacer(Modifier.height(6.dp))
        SettingHint("Спутники отстают примерно на секунду. Когда сигнала нет, показывается скорость ЭБУ с поправкой")
    }
    if (source != kg.forester.sg.data.SpeedShown.Source.ECU) {
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("Поправка сама, по GPS", manual == null, { s.speedManualPct = null })
            Chip("Своя", manual != null, { if (manual == null) s.speedManualPct = kotlin.math.round((shown.learnt - 1f) * 100f).toInt() })
            if (manual != null) {
                Chip("−1 %", false, { s.speedManualPct = (manual - 1).coerceAtLeast(-kg.forester.sg.data.SpeedShown.MANUAL_MAX) })
                Chip("+1 %", false, { s.speedManualPct = (manual + 1).coerceAtMost(kg.forester.sg.data.SpeedShown.MANUAL_MAX) })
            }
        }
        Spacer(Modifier.height(4.dp))
        T("%+.1f %%".format((shown.factor - 1f) * 100f), 14.sp, C.Text, maxLines = 1)
    }
}

/** «Единицы расстояния»: only what is shown changes, see [kg.forester.sg.data.DistanceUnits]. */
@Composable
private fun DistanceUnitChooser() {
    val s = kg.forester.sg.data.Repo.settings
    val miles = kg.forester.sg.data.DistanceUnits.miles
    SettingTitle("Единицы расстояния")
    SettingHint("Скорость, пробег, запас хода и расход. Топливо в литрах, температура не меняется. Логи всегда в километрах")
    if (miles) SettingHint("Расход в милях на галлон США (3,785 л). Британский галлон больше: цифры будут в 1,2 раза выше")
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("Километры", !miles, { s.distanceUnit = kg.forester.sg.data.DistanceUnits.KM })
        Chip("Мили", miles, { s.distanceUnit = kg.forester.sg.data.DistanceUnits.MI })
    }
}

/**
 * The header's own icons: the mobile network and up to three apps, each slot its own (data.TopIcons). The modem is
 * looked for again when this opens and when a USB device comes or goes; found or not, the switch works: a USB modem
 * may not show itself to Android, and the icon then says what it can.
 */
@Composable
private fun TopIconsSettings() {
    val ctx = LocalContext.current
    val stored by Repo.topIcons.collectAsState()
    val usbTick by kg.forester.sg.data.MobileSignal.changes.collectAsState()
    val modem = remember(usbTick) { kg.forester.sg.data.MobileSignal.detect(ctx) }
    val shortcuts by kg.forester.sg.data.Shortcuts.list.collectAsState()
    // the old count's positions past the last launch button are no slots (see TopIcons.capped)
    val icons = remember(stored, shortcuts) { stored.capped(shortcuts) }
    SwitchRow("Мобильная сеть в верхней строке", if (modem != null) "Уровень сигнала и 2G–5G рядом с GPS. Найден: $modem. Нажатие открывает настройки SIM " +
        "и мобильной сети. Тип сети виден на Android 10 и новее"
        else "Модем не найден. Если SIM-карта в USB-модеме, включите всё равно: когда система не отдаёт уровень сигнала, " +
            "значок покажет только сеть или будет перечёркнут. Нажатие открывает настройки мобильной сети", icons.mobile) {
        Repo.settings.topIcons = icons.copy(mobile = it)
    }
    SwitchRow("Заряд телефона в верхней строке", "Процент заряда устройства, на котором стоит приложение, рядом с GPS: когда система прячет свою " +
        "строку, его больше нигде не видно. У магнитолы своего аккумулятора нет, там включать незачем", icons.charge) {
        Repo.settings.topIcons = icons.copy(charge = it)
    }
    Spacer(Modifier.height(10.dp))
    SettingTitle("Приложения в верхней строке")
    SettingHint("До ${kg.forester.sg.data.TopIcons.MAX_APPS} значков рядом с кнопкой темы: любая кнопка запуска или любое приложение. " +
        "На узком экране они теснят показатели верхней панели")
    Spacer(Modifier.height(6.dp))
    // which slot the chooser is open for; the slots' count for a new one
    var picking by remember { mutableStateOf(-1) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        icons.slots.forEachIndexed { i, ref ->
            val slot = kg.forester.sg.data.TopIcons.resolve(ref, shortcuts)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.CardHi).clickable { picking = i }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                T("${i + 1}", 13.sp, C.Sub)
                Spacer(Modifier.width(10.dp))
                TopSlotFace(slot)
                Spacer(Modifier.width(10.dp))
                T(topSlotLabel(slot), 14.sp, if (slot == null) C.Orange else C.Text, maxLines = 1, modifier = Modifier.weight(1f))
                Chip("Заменить", false, { picking = i })
                IconTap(Lucide.X, "Убрать", { Repo.settings.topIcons = icons.withoutSlot(i, shortcuts) })
            }
        }
        if (icons.slots.size < kg.forester.sg.data.TopIcons.MAX_APPS) {
            Chip("Добавить значок", false, { picking = icons.slots.size }, Lucide.Plus)
        }
    }
    if (picking >= 0) TopAppPicker(
        current = icons.slots.getOrNull(picking)?.let { kg.forester.sg.data.TopIcons.resolve(it, shortcuts)?.key },
        onPick = { ref -> Repo.settings.topIcons = Repo.topIcons.value.withSlot(picking, ref, shortcuts); picking = -1 },
        onClose = { picking = -1 },
    )
}

/** A slot's icon in the settings: the launch button's, or the app's own. */
@Composable
private fun TopSlotFace(slot: kg.forester.sg.data.TopIcons.Slot?) {
    val ctx = LocalContext.current
    when (slot) {
        is kg.forester.sg.data.TopIcons.Slot.Launch -> Icon(kg.forester.sg.data.Shortcuts.icon(slot.sc.icon), null, tint = C.Blue, modifier = Modifier.size(24.dp))
        is kg.forester.sg.data.TopIcons.Slot.App -> {
            val bmp = appIconOf(slot.key, 64) { kg.forester.sg.data.Shortcuts.iconOrNull(ctx, slot.pkg, slot.activity) }
            if (bmp != null) androidx.compose.foundation.Image(bmp, null, Modifier.size(28.dp))
            else Icon(Lucide.AppWindow, null, tint = C.Sub, modifier = Modifier.size(24.dp))
        }
        null -> Icon(Lucide.CircleAlert, null, tint = C.Orange, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun topSlotLabel(slot: kg.forester.sg.data.TopIcons.Slot?): String = when (slot) {
    is kg.forester.sg.data.TopIcons.Slot.Launch -> "Кнопка запуска «${slot.sc.label}»"
    is kg.forester.sg.data.TopIcons.Slot.App -> appLabelOf(slot.pkg, slot.activity) ?: slot.pkg
    null -> "Кнопка запуска удалена: замените или уберите"
}

/** What a header slot opens: a launch button (opened as set there, split screen too) or any installed app. */
@Composable
private fun TopAppPicker(current: String?, onPick: (String) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val shortcuts by kg.forester.sg.data.Shortcuts.list.collectAsState()
    // every app's name and icon, off the main thread as in «Кнопки запуска»
    val apps by androidx.compose.runtime.produceState(emptyList<kg.forester.sg.data.InstalledApp>()) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { kg.forester.sg.data.Shortcuts.choosable(ctx) }
    }
    val now = remember(current) { current?.let { kg.forester.sg.data.TopIcons.resolve(it, shortcuts) } as? kg.forester.sg.data.TopIcons.Slot.App }
    val main = remember(now) { now?.let { kg.forester.sg.data.Shortcuts.mainActivity(ctx, it.pkg) } }
    var query by remember { mutableStateOf("") }
    CarSheet(onClose, 640.dp, 620.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("Значок в верхней строке", 20.sp, weight = androidx.compose.ui.text.font.FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconTap(Lucide.X, "Закрыть", onClose)
        }
        if (shortcuts.isNotEmpty()) {
            SettingTitle("Кнопки запуска")
            SettingHint("Откроется так же, как из боковой панели, «рядом» тоже")
            Spacer(Modifier.height(4.dp))
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                shortcuts.forEach { sc ->
                    val ref = kg.forester.sg.data.TopIcons.Slot.Launch(sc).key
                    Chip(sc.label, current == ref, { onPick(ref) }, kg.forester.sg.data.Shortcuts.icon(sc.icon))
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        SettingTitle("Приложение")
        Spacer(Modifier.height(4.dp))
        AppSearchList(apps, query, { query = it }, { now != null && kg.forester.sg.data.Shortcuts.isChosen(it, now.pkg, now.activity, main) }, Modifier.weight(1f)) {
            onPick(kg.forester.sg.data.TopIcons.ofApp(it))
        }
    }
}

/** «Смесь: AFR / λ»: only what is shown changes, see [kg.forester.sg.data.Mixture]. */
@Composable
private fun MixtureChooser() {
    val s = kg.forester.sg.data.Repo.settings
    val lambda = kg.forester.sg.data.Mixture.lambda
    SettingTitle("Смесь")
    SettingHint("Состав смеси как AFR (норма на бензине 14,7) или как лямбда (норма 1,00): λ = AFR / 14,7. На карточках, графиках, " +
        "в шкалах и порогах. В логе CSV остаётся AFR (его ждут программы для настройки), лямбду можно добавить отдельным столбцом. " +
        "Правила выходов SensorBox задаются в AFR")
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("AFR", !lambda, { s.mixtureLambda = false })
        Chip("λ (лямбда)", lambda, { s.mixtureLambda = true })
    }
}

/** «IAM»: only what is shown changes, see [kg.forester.sg.data.IamScale]. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun IamChooser() {
    val s = kg.forester.sg.data.Repo.settings
    val scale = kg.forester.sg.data.IamScale
    SettingTitle("IAM")
    SettingHint("Старые блоки (JECS, 16-битные) и JDMScan считают IAM от 0 до 16, новые от 0 до 1: 16 это 1,00. " +
        "«Как в прошивке» берёт шкалу подключённого ЭБУ. Меняется только показ, в файле лога CSV остаётся от 0 до 1")
    Spacer(Modifier.height(6.dp))
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("Как в прошивке", scale.mode == scale.ECU, { s.iamScale = scale.ECU })
        Chip("0–1", scale.mode == scale.ONE, { s.iamScale = scale.ONE })
        Chip("0–16", scale.mode == scale.SIXTEEN, { s.iamScale = scale.SIXTEEN })
    }
}

/** «Внешний вид»: what the driver sees of the app. Left: the look; right: the screen's size and what is on it. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AppearanceSettings() {
    Row(Modifier.fillMaxSize()) {
        Panel(Modifier.width(460.dp).fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            PanelTitle(Lucide.Palette, "Язык и тема")
            Spacer(Modifier.height(12.dp))
            LanguageRow()
            Spacer(Modifier.height(12.dp))
            SettingTitle("Тема")
            SettingHint("Оформление всего приложения. Кнопка с палитрой есть и в верхней строке")
            Spacer(Modifier.height(6.dp))
            UiThemeChooser()
            Spacer(Modifier.height(14.dp))
            AccentSection()
            Spacer(Modifier.height(14.dp))
            DayNightSection()
            SettingsSection("Логотип и заставка")
            BrandSettings()
            // the 3D car's look, while «3D-автомобиль» is on in «Дополнениях»
            if (kg.forester.sg.addons.Addons.state.collectAsState().value.on.contains(kg.forester.sg.addons.AddonCatalog.CAR3D)) {
                SettingsSection("Машина на экране")
                CarLookSettings()
            }
        }
        Spacer(Modifier.width(12.dp))
        Panel(Modifier.weight(1f).fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            PanelTitle(Lucide.Monitor, "Экран")
            Spacer(Modifier.height(12.dp))
            ScreenSizeSettings()
            Spacer(Modifier.height(14.dp))
            val keepOn by Repo.keepScreenOn.collectAsState()
            SwitchRow("Не гасить экран", "Пока приложение на экране, телефон или планшет не засыпает и не блокируется, как с навигатором", keepOn) {
                Repo.settings.keepScreenOn = it
            }
            SettingsSection("Единицы")
            DistanceUnitChooser()
            Spacer(Modifier.height(12.dp))
            PressureUnitChooser()
            Spacer(Modifier.height(12.dp))
            SpeedSourceChooser()
            Spacer(Modifier.height(12.dp))
            MixtureChooser()
            Spacer(Modifier.height(12.dp))
            IamChooser()
            SettingsSection("Меню и панели")
            var menu by remember { mutableStateOf(false) }
            SettingTitle("Меню")
            SettingHint("Порядок экранов, что скрыть. Это же открывает долгое нажатие на меню")
            Spacer(Modifier.height(6.dp))
            Chip("Настроить меню", false, { menu = true }, Lucide.ListChecks)
            if (menu) MenuEditorDialog { menu = false }
            Spacer(Modifier.height(14.dp))
            val navPos by Repo.navPosition.collectAsState()
            SettingTitle("Панель навигации")
            Spacer(Modifier.height(6.dp))
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("left" to "Слева", "right" to "Справа", "top" to "Сверху", "bottom" to "Снизу").forEach { (k, l) ->
                    Chip(l, navPos == k, { Repo.settings.navPosition = k })
                }
            }
            Spacer(Modifier.height(14.dp))
            MiniPlayerSetting()
            Spacer(Modifier.height(14.dp))
            // the bars are also edited by a long press on them; here without having to find that out
            var barEditor by remember { mutableStateOf("") }
            SettingTitle("Верхняя и нижняя панели")
            SettingHint("Какие показатели выводить. Это же открывает долгое нажатие на панель")
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Верхняя панель", false, { barEditor = "top" })
                Chip("Нижняя панель", false, { barEditor = "bottom" })
            }
            if (barEditor == "top") TopBarEditorDialog { barEditor = "" }
            if (barEditor == "bottom") BottomBarEditorDialog { barEditor = "" }
            Spacer(Modifier.height(14.dp))
            FloatSettings()
            Spacer(Modifier.height(14.dp))
            TopIconsSettings()
            Spacer(Modifier.height(14.dp))
            CarouselSettings()
            Spacer(Modifier.height(14.dp))
        }
    }
}

/**
 * The fuel sender the ECU reports (the USDM SG, some SH), marked by hand: the tank full to the neck or nearly empty
 * now is a point at its present reading (service/FuelSensorCal.mark); with two the level goes by the sender, past
 * the points on the same slope, and the refills go on refining it. Михаил's SG learnt from the refills alone read
 * 40 % to the very end.
 */
@Composable
private fun FuelSenderMarks() {
    val live by Repo.live.collectAsState()
    val marks by Repo.fuelSenderMarks.collectAsState()
    val reading = live.fuelSensorV?.let { "%.2f В".format(it) } ?: live.fuelSensorOhm?.let { "%.0f Ом".format(it) }
    if (reading == null && marks.isEmpty()) return
    val s = Repo.settings
    var note by remember { mutableStateOf("") }
    fun mark(l: Double, what: String) {
        Repo.fuelSenderMark.value = l
        s.levelEntered(l)
        Repo.touch()
        note = what
    }
    Spacer(Modifier.height(14.dp))
    T("Датчик уровня от ЭБУ" + (reading?.let { ", сейчас $it" } ?: ""), 15.sp)
    T("Отметьте на стоянке: бак залит до горловины или почти пустой. С двумя точками уровень идёт по датчику, " +
        "заправки уточняют его дальше. Точные литры можно вписать в поле Сейчас в баке", 11.sp, C.Sub)
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionButton("Бак полный сейчас", reading != null && s.tankL > 0) { mark(s.tankL, "Отмечено: полный бак") }
        ActionButton("Бак пустой сейчас", reading != null) { mark(0.0, "Отмечено: пустой бак") }
    }
    if (marks.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        val ohm = live.fuelSensorOhm != null
        T("Точки датчика: " + marks.joinToString(", ") { if (ohm) "%.0f Ом = %.0f л".format(it.first, it.second) else "%.2f В = %.0f л".format(it.first, it.second) }, 12.sp, C.Sub)
        Spacer(Modifier.height(6.dp))
        ActionButton("Сбросить точки датчика", true, danger = true) { Repo.fuelSenderMark.value = -1.0; note = "Точки сброшены, обучение начнётся заново" }
    }
    if (note.isNotEmpty()) T(note, 13.sp, C.Green)
}

/** What the fuel count goes by: its own section of «Машина и адаптер». */
@Composable
internal fun FuelSettings() {
    val s = Repo.settings
    // what was typed waits until «Сохранить», also when the tab is left (uxfix #9); the rest is read from the settings
    val d = rememberDraft("fuel", "Топливо: изменения не сохранены. Они ждут в «Машина и адаптер», нажмите там «Сохранить»")
    // the coefficient as the form shows it: written back only when the driver changed it (a refill may calibrate it meanwhile)
    val kShown = fmt(s.fuelK, 3)
    // another make's tank nobody gave: an empty field, not a 0 that saving would make the driver's own
    val savedTank = if (s.tankL > 0 || s.tankEntered) fmt(s.tankL, 0) else ""
    val savedPrice = fmt(s.pricePerL, 1)
    val savedCc = s.injectorCc.takeIf { it > 0 }?.toString() ?: ""
    val savedDead = s.injectorDeadMs.takeIf { it > 0f }?.let { fmt(it.toDouble(), 2) } ?: ""
    val tank = d.value("tank", savedTank)
    val price = d.value("price", savedPrice)
    val currency = d.value("currency", s.currency)
    val k = d.value("k", kShown)
    val cc = d.value("cc", savedCc)
    val dead = d.value("dead", savedDead)
    val left = d.value("left", "")
    var saved by remember { mutableStateOf("" to false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Field("Объём бака, л (0 — не учитывать)", tank) { d.set("tank", it, savedTank) }
        if (savedTank.isEmpty()) SettingHint("Объём бака этой машины неизвестен. Впишите его: остаток будет в литрах, появится запас хода. До этого уровень показан в процентах, если машина их даёт")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { Field("Цена топлива за литр", price) { d.set("price", it, savedPrice) } }
            Box(Modifier.width(120.dp)) {
                OutlinedTextField(
                    value = currency, onValueChange = { d.set("currency", it.take(6), s.currency) }, singleLine = true,
                    label = { FieldLabel("Валюта") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = C.Text, unfocusedTextColor = C.Text,
                        focusedBorderColor = C.Purple, unfocusedBorderColor = C.Border,
                    ),
                )
            }
        }
        Field("Коэффициент расхода, ${kg.forester.sg.service.FuelInput.span(kg.forester.sg.service.FuelCal.K_RANGE)}", k) { d.set("k", it, kShown) }
        SettingHint(
            "Множитель расчётного расхода. Приложение показывает меньше, чем заправляете, — увеличьте: заправили 50 л, " +
                "а расчёт 40 л → 1,25 × текущий. Уточняется сам по двум заправкам до полного бака",
        )
        // the fuel count without a MAF (an old ECU that doesn't give it) goes by the injection time
        Field(
            // 380/360 are the Subaru's own; another car's size the driver has to know
            if (kg.forester.sg.data.CarKind.other.collectAsState().value) "Форсунки, cc/мин (для расхода без MAF; впишите свои)"
            else "Форсунки, cc/мин (пусто — штатные 380 у турбо, 360 у атмо)", cc,
        ) { t -> d.set("cc", t.filter { it.isDigit() }.take(4), savedCc) }
        // as in the Link's injector setup: the time at 14 V, the app follows the battery voltage by itself
        Field("Время открытия форсунок, мс (пусто — 0,6 при 14 В)", dead) { t -> d.set("dead", t.filter { it.isDigit() || it == '.' || it == ',' }.take(5), savedDead) }
        // the same injector size is in the CAN adapter's block and shown in Система → «Доработки машины» (uxfix #6)
        SettingHint("Ещё: размер форсунок виден в Система → «Доработки машины»")
        Field("Сейчас в баке, л (если знаете точно)", left) { d.set("left", it, "") }
    }
    Spacer(Modifier.height(14.dp))
    ActionButton("Сохранить", true) {
        // all or nothing: a figure the count can't use is named, and nothing is written (it used to be dropped quietly)
        val f = kg.forester.sg.service.FuelInput.fuelForm(tank, price, k, kShown, cc, dead, left)
        if (f.errors.isNotEmpty()) {
            saved = ("Не сохранено:\n" + f.errors.joinToString("\n")) to true
            return@ActionButton
        }
        f.tankL?.let { s.tankL = it }
        f.price?.let { s.pricePerL = it }
        s.currency = currency
        f.k?.let { s.fuelK = it; s.fuelOddK = 0.0 }
        s.injectorCc = f.injectorCc
        s.injectorDeadMs = f.deadMs
        f.leftL?.let {
            // what the tracker counted up to now goes first, then the level starts from what the driver says
            kg.forester.sg.service.RefillBook.flush?.invoke()
            synchronized(kg.forester.sg.service.RefillBook.lock) { s.levelEntered(it) }
            // the ECU reports the sender: the litres known now are a point of it too (see FuelSenderMarks)
            if (Repo.live.value.fuelSensorV != null || Repo.live.value.fuelSensorOhm != null) Repo.fuelSenderMark.value = it
        }
        d.saved()
        Repo.touch()
        saved = "Сохранено" to false
    }
    UnsavedNote(d)
    if (saved.first.isNotEmpty() && !(d.dirty && !saved.second)) {
        Spacer(Modifier.height(8.dp))
        T(saved.first, 13.sp, if (saved.second) C.Red else C.Green)
    }
    FuelSenderMarks()
}

/** «Система»: how the app lives on the unit, its copy and version, the exchange log for reports. */
@Composable
private fun SystemSettings() {
    val s = Repo.settings
    val init by Repo.ecuInit.collectAsState()
    val msg by Repo.linkMessage.collectAsState()
    var caps by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxSize()) {
        Panel(Modifier.width(460.dp).fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            PanelTitle(Lucide.Cog, "Система")
            Spacer(Modifier.height(12.dp))
            val ctx = androidx.compose.ui.platform.LocalContext.current
            var home by remember { mutableStateOf(isDefaultHome(ctx)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    SettingTitle("Главный экран магнитолы")
                    T("Открывать CarPulse кнопкой «Домой» вместо штатного лаунчера", 11.sp, C.Sub)
                }
                Switch(home, {
                    setDefaultHome(ctx, it); home = isDefaultHome(ctx)
                }, colors = switchColors())
            }
            Spacer(Modifier.height(14.dp))
            BackgroundSettings()
            Spacer(Modifier.height(14.dp))
            SettingTitle("Мини-карта открывает")
            T("Приложение, которое запускается по нажатию на мини-карту", 11.sp, C.Sub)
            Spacer(Modifier.height(6.dp))
            MapAppChooser()
            Spacer(Modifier.height(14.dp))
            BackupSettings()
        }
        Spacer(Modifier.width(12.dp))
        // scrolls like the left one: at a large UI scale «Проверить обновления» is below the edge
        Panel(Modifier.weight(1f).fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            UpdateSettings()
            SettingsSection("Журнал обмена")
            ExchangeLogSettings()
            SettingsSection("Автомобиль и ЭБУ")
            val (carT, carS) = rememberCarHeader()
            InfoRow("Автомобиль", "$carT · $carS")
            if (kg.forester.sg.data.CarKind.other.collectAsState().value && init == null) {
                // another car has no SSM ids: what OBD-II mode 09 told instead
                InfoRow("VIN", Repo.vin.collectAsState().value.ifEmpty { "—" })
                InfoRow("Блок двигателя (OBD)", Repo.obdEcu.collectAsState().value.ifEmpty { "—" })
            } else {
                InfoRow("SSM ID", init?.ssmId ?: "—")
                InfoRow("ROM ID", init?.romId ?: "—")
            }
            if (init != null && EcuCaps.hidden(LocalContext.current).isNotEmpty()) {
                Chip("ЭБУ скрывает датчики? (старые JECS)", false, { caps = true }, Lucide.EyeOff)
                if (caps) EcuCapsDialog { caps = false }
            }
            InfoRow("Связь", msg)
            RateRows()
            InfoRow("Коррекция спидометра (GPS)", fmt(s.speedK, 3))
            InfoRow("Коэффициент расхода", fmt(s.fuelK, 3))
            Spacer(Modifier.height(14.dp))
            T(
                "Расход считается по MAF с учётом топливных коррекций. Коэффициент уточняется автоматически " +
                    "при заправках до полного бака. Если ЭБУ не передаёт уровень топлива, остаток считается от последней заправки.",
                13.sp, C.Sub,
            )
            SettingsSection("Доработки машины")
            CarModsSettings()
        }
    }
}

/**
 * «Доработки машины»: what was changed on the car, so the hints don't blame a part for what a mod does (see
 * [kg.forester.sg.data.CarMods]). A change of the exhaust, turbo or tune starts the learned boost and spool point over.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CarModsSettings() {
    val s = Repo.settings
    val ctx = LocalContext.current
    var mods by remember { mutableStateOf(s.carMods) }
    fun save(m: kg.forester.sg.data.CarMods) {
        val old = s.carMods
        s.carMods = m; mods = m
        if (old.boostKey != m.boostKey) kg.forester.sg.service.RulesHost.forgetBoostNorms(ctx)
    }
    SettingHint("Отметьте, что на машине уже изменено: приложение не станет принимать доработку за неисправность. На работу мотора " +
        "отметки не влияют. После смены выпуска, турбины или прошивки обычный наддув и выход на наддув выучиваются заново.")
    Spacer(Modifier.height(4.dp))
    kg.forester.sg.data.CarMods.PARTS.forEach { p ->
        ModRow(p, p.on(mods)) { if (it != p.on(mods)) save(p.flip(mods)) }
    }
    Spacer(Modifier.height(10.dp))
    T("Термостат", 14.sp)
    SettingHint("С холодным термостатом антифриз на трассе зимой держится ниже 80°. Предупреждение о холодном моторе и проверка термостата " +
        "считают прогрев по нему, перегрев считается как обычно")
    Spacer(Modifier.height(4.dp))
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        kg.forester.sg.service.Warmup.CHOICES.forEach { t ->
            Chip(if (t == null) "штатный" else "$t°", mods.thermostat == t, { save(mods.copy(thermostat = t)) })
        }
    }
    Spacer(Modifier.height(6.dp))
    T("Прошивка ЭБУ", 14.sp)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        kg.forester.sg.data.CarMods.Tune.entries.forEach { t -> Chip(t.title, mods.tune == t, { save(mods.copy(tune = t)) }) }
    }
    Spacer(Modifier.height(4.dp))
    T(kg.forester.sg.data.CarMods.TUNE_HINT, 12.sp, C.Sub)
    Spacer(Modifier.height(6.dp))
    // set where they are used: the fuel count and the dyno
    InfoRow("Форсунки, cc/мин («Машина и адаптер» → «Топливо»)", if (s.injectorCc > 0) "${s.injectorCc}" else "штатные")
    InfoRow("Масса машины («Замеры» → «Диностенд»)", "${s.massKg} кг")
}

/** One mod: the part, both of its states to choose from, and in words what the choice changes (all of it, not cut to a line). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ModRow(p: kg.forester.sg.data.CarMods.Part, on: Boolean, set: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        T(p.title, 14.sp)
        Spacer(Modifier.height(4.dp))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip(p.no, !on, { set(false) })
            Chip(p.yes, on, { set(true) })
        }
        Spacer(Modifier.height(3.dp))
        T(p.what, 12.sp, C.Sub)
    }
}

/** Where the mini player goes, or none. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun MiniPlayerSetting() {
    val where by Repo.miniPlayer.collectAsState()
    SettingTitle("Мини-плеер")
    SettingHint("Что играет и кнопки на всех экранах, кроме «Медиа» и тех, где включена карточка «Плеер»")
    Spacer(Modifier.height(6.dp))
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("bottom" to "Снизу", "top" to "Сверху", "off" to "Выключен").forEach { (k, l) ->
            Chip(l, where == k, { Repo.settings.miniPlayer = k })
        }
    }
}

/**
 * Check GitHub for a newer release, show what changed, download and install it over this one. The check, the download
 * and the install live in Updater, not here: leaving the screen doesn't stop them and coming back shows the same one.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun UpdateSettings() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val current = remember { kg.forester.sg.data.Updater.current(ctx) }
    val st by kg.forester.sg.data.Updater.state.collectAsState()
    val release = st.release
    val progress = st.progress
    val status = st.status
    T("Обновление приложения", 16.sp)
    Spacer(Modifier.height(6.dp))
    InfoRow("Установлена версия", current)
    Spacer(Modifier.height(6.dp))
    // wraps: side by side they didn't fit the panel with a bigger system font, and the button was cut off
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("Проверить обновления", false, { kg.forester.sg.data.Updater.check(ctx) })
        release?.let {
            // a second press while it downloads only keeps showing the progress: one download per process
            Chip(if (progress != null) "Скачиваю…" else "Скачать и установить", false, { kg.forester.sg.data.Updater.downloadAndInstall(ctx) })
            if (progress != null) Chip("Отменить", false, { kg.forester.sg.data.Updater.cancel() })
        }
    }
    progress?.let {
        Spacer(Modifier.height(6.dp))
        androidx.compose.material3.LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth(), color = C.Purple)
    }
    if (status.isNotEmpty()) { Spacer(Modifier.height(6.dp)); T(status, 13.sp, if (st.failed || status.startsWith("Не ") || status.startsWith("Связь")) C.Orange else if (release != null) C.Green else C.Sub) }
    release?.let { r ->
        Spacer(Modifier.height(6.dp))
        T(r.name, 13.sp)
        T(r.notes.replace(Regex("!\\[[^]]*]\\([^)]*\\)"), "").replace("**", "").trim().take(700), 11.sp, C.Sub, maxLines = 12)
    }
    Spacer(Modifier.height(4.dp))
    Repo.featureVersion.collectAsState().value
    SettingHint("Данные сохраняются: версии подписаны одним ключом. «Скачать и установить» скачивает файл (оборванная загрузка " +
        "продолжается с того же места) и открывает установщик Android, установку подтверждаете вы.")
    SettingHint(updateHint(Repo.settings.feature("update")))
}

/**
 * What «Обновление приложения» really does (uxfix #5): the daily look goes by «Проверять обновления» in «Функции»
 * (Updater.checkDaily returns at once when it is off); the install is Android's, the person confirms it.
 */
internal fun updateHint(daily: Boolean): String =
    if (daily) "Раз в сутки, при запуске приложения или работе службы, оно само смотрит на GitHub, нет ли новой версии, " +
            "и показывает уведомление. Ещё: Функции → «Проверять обновления»"
        else "Само приложение новую версию не ищет: выключено «Проверять обновления». Ещё: Функции → «Проверять обновления»"

/** Manual backup to a file the user picks, restore from one, and the daily automatic copy. */
@Composable
private fun BackupSettings() {
    val s = Repo.settings
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var auto by remember { mutableStateOf(s.autoBackup) }
    var msg by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    var restoreUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val save = rememberFilePicker { uri ->
        if (uri == null) return@rememberFilePicker
        failed = false
        msg = runCatching {
            // a copy with gas refills keeps the database's version: 1.0-beta19 and older can't open it (uxfix #22)
            kg.forester.sg.data.Backup.savedText(ctx.contentResolver.openOutputStream(uri)!!.use { kg.forester.sg.data.Backup.write(ctx, it) })
        }.getOrElse { kg.forester.sg.ssm.SsmTrace.log("backup: $it"); failed = true; "Не удалось сохранить: ${kg.forester.sg.data.Failure.text(it)}" }
    }
    val open = rememberFilePicker { uri -> restoreUri = uri }

    SettingTitle("Резервная копия")
    SettingHint("Поездки, заправки, калибровка, раскладки экранов, свои дизайны и настройки в одном файле.")
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Сохранить копию…", false, { save.save("application/zip", kg.forester.sg.data.Backup.suggestedName()) })
        Chip("Восстановить из файла…", false, { open.open(arrayOf("application/zip", "application/octet-stream", "*/*"), setOf("zip")) })
    }
    if (msg.isNotEmpty()) T(msg, 12.sp, if (failed) C.Orange else C.Green)
    SwitchRow("Автокопия раз в сутки", "В папку Download/CarPulse, хранятся последние 7", auto, status = "Последняя: ${kg.forester.sg.data.Backup.lastAutoText()}") {
        auto = it; s.autoBackup = it
    }
    // the daily copies are made with no one looking: the same warning here once there are gas refills (uxfix #22)
    val gas by androidx.compose.runtime.produceState(false) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Repo.db.refills(gas = true).isNotEmpty() }.getOrDefault(false) }
    }
    if (gas) SettingHint("Копии с заправками газом (ГБО) не открыть в версиях до 1.0-beta20")
    restoreUri?.let { uri ->
        CarAlertDialog(
            onDismissRequest = { restoreUri = null },
            title = { Text("Восстановить из копии?") },
            text = { Text("Текущие поездки, заправки и настройки заменятся данными из файла. Приложение перезапустится.") },
            confirmButton = {
                androidx.compose.material3.TextButton({
                    restoreUri = null
                    failed = false
                    msg = runCatching {
                        ctx.contentResolver.openInputStream(uri)!!.use { kg.forester.sg.data.Backup.restore(ctx, it) } ?: ""
                    }.getOrElse { kg.forester.sg.ssm.SsmTrace.log("restore: $it"); failed = true; "Не удалось восстановить: ${kg.forester.sg.data.Failure.text(it)}" }
                }) { Text("Восстановить") }
            },
            dismissButton = { androidx.compose.material3.TextButton({ restoreUri = null }) { Text("Отмена", color = C.Text) } },
        )
    }
}

/** Background work and autostart, with the system permissions they depend on. */
@Composable
private fun BackgroundSettings() {
    val s = Repo.settings
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var bg by remember { mutableStateOf(s.backgroundWork) }
    var auto by remember { mutableStateOf(s.autostartService) }
    var app by remember { mutableStateOf(s.autostartApp) }
    var engine by remember { mutableStateOf(s.openOnEngineStart) }
    var music by remember { mutableStateOf(s.musicOnStart) }
    // re-read the system permissions when coming back from the system settings screens
    var resumed by remember { mutableStateOf(0) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumed++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    val overlay = remember(resumed) { android.provider.Settings.canDrawOverlays(ctx) }
    val unrestricted = remember(resumed) {
        ctx.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    }

    SettingTitle("Фон и автозапуск")
    Spacer(Modifier.height(6.dp))
    SwitchRow("Работать в фоне", "Опрос ЭБУ, расход, поездки, логи и голосовой помощник продолжаются, когда приложение свёрнуто или открыто другое", bg) {
        bg = it; s.backgroundWork = it
    }
    SwitchRow("Запускать при включении", "Служба стартует при включении магнитолы или телефона и после сна (ACC)", auto) {
        auto = it; s.autostartService = it
    }
    SwitchRow("Открывать приложение при включении", "Показывать приборы сразу после включения", app) {
        app = it; s.autostartApp = it
    }
    SwitchRow("Открывать приложение при пуске двигателя", "Для автозапуска и магнитол, которые гаснут, пока крутит стартер: приборы выходят на экран, " +
        "когда мотор проработал 2 секунды. Один раз за пуск и только если с включения магнитолы прошло не больше 5 минут. " +
        "Если вы уже открыли другое приложение, например навигатор, оно останется на экране", engine) {
        engine = it; s.openOnEngineStart = it
    }
    // the engine is seen by the service only: with it stopped in the background nothing can notice the start
    if (engine && (!bg || !auto)) {
        T("Для этого включите выше «Работать в фоне» и «Запускать при включении»: без них приложение не узнает о пуске.", 12.sp, C.Orange)
        Spacer(Modifier.height(4.dp))
    }
    if (kg.forester.sg.addons.Addons.state.collectAsState().value.on.contains(kg.forester.sg.addons.AddonCatalog.MEDIA))
    SwitchRow("Включать музыку при запуске", "При включении магнитолы и при открытии приложения играет то, что выбрано в Медиа: USB, Bluetooth, радио или плеер", music) {
        music = it; s.musicOnStart = it
    }
    if ((app || engine) && !overlay) {
        T("Для автооткрытия Android требует разрешение «Поверх других приложений».", 12.sp, C.Orange)
        Spacer(Modifier.height(4.dp))
        Chip("Разрешить", false, {
            ctx.startActivity(
                android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${ctx.packageName}"))
            )
        })
        Spacer(Modifier.height(8.dp))
    }
    if ((auto || app || engine) && kg.forester.sg.service.Fyt.present(ctx)) {
        // FYT firmware (Teyes and others) stops third-party apps when it goes to sleep: nothing wakes them but the
        // driver, the launcher, or the firmware's own autostart list
        SettingHint("Если после сна магнитолы приложение не запускается само: в настройках магнитолы «Батарея» → «Управление " +
            "автозапуском» включите для CarPulse «автозапуск» и «вторичный запуск», а «Закрыть приложение после " +
            "блокировки экрана» выключите. Самый надёжный вариант — включить выше «Главный экран магнитолы»: " +
            "после сна магнитола всегда открывает главный экран.")
        Spacer(Modifier.height(8.dp))
    }
    if (bg && !unrestricted) {
        SettingHint("Система может останавливать приложение в фоне для экономии батареи (актуально для телефонов).")
        Spacer(Modifier.height(4.dp))
        Chip("Не ограничивать", false, {
            runCatching {
                ctx.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:${ctx.packageName}"))
                )
            }
        })
    }
}

@Composable
internal fun InfoRow(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        T(k, 14.sp, C.Sub, modifier = Modifier.weight(1f))
        T(v, 14.sp)
    }
}

@Composable
internal fun Field(label: String, value: String, text: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true,
        label = { FieldLabel(label) },
        // numbers by default; the plate needs letters (capitals, as on a real plate)
        keyboardOptions = if (text) KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Characters)
        else KeyboardOptions(keyboardType = KeyboardType.Decimal),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = C.Text, unfocusedTextColor = C.Text,
            focusedBorderColor = C.Purple, unfocusedBorderColor = C.Border,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun String.toD(): Double? = replace(',', '.').trim().toDoubleOrNull()

/** Licence plate shown on the 3D car: text or an uploaded picture (e.g. with your country's flag). */
@Composable
internal fun PlateSettings() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val plate by kg.forester.sg.data.Plate.bitmap.collectAsState()
    LaunchedEffect(Unit) { if (plate == null) kg.forester.sg.data.Plate.load(ctx) }
    var text by remember { mutableStateOf(kg.forester.sg.data.Plate.text(ctx)) }
    var msg by remember { mutableStateOf("") }
    val picker = rememberFilePicker { uri -> if (uri != null) msg = if (kg.forester.sg.data.Plate.setImage(ctx, uri)) "Картинка номера загружена" else "Не удалось открыть картинку" }

    SettingTitle("Номер на 3D-модели")
    Spacer(Modifier.height(6.dp))
    plate?.let {
        androidx.compose.foundation.Image(
            it.asImageBitmap(), "номер",
            Modifier.fillMaxWidth().height(70.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)),
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        )
    }
    Spacer(Modifier.height(6.dp))
    Field("Текст номера", text, text = true) { text = it }
    SettingHint("Номер с флагом или регионом можно загрузить картинкой (фото или скан своего номера).")
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) { ActionButton("Применить текст", text.isNotBlank()) { kg.forester.sg.data.Plate.setText(ctx, text); msg = "Номер обновлён" } }
        Box(Modifier.weight(1f)) { ActionButton("Загрузить картинку", true) { picker.pickImage() } }
    }
    if (msg.isNotEmpty()) T(msg, 12.sp, C.Green)
}

/** Every optional feature can be switched off by whoever does not need it. */
@Composable
private fun FeatureSettings() {
    val s = Repo.settings
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Repo.featureVersion.collectAsState().value
    @Composable
    fun F(id: String, title: String, sub: String) = SwitchRow(title, sub, s.feature(id)) { s.setFeature(id, it) }
    var shift by remember { mutableStateOf(s.shiftLight) }
    var rpm by remember { mutableStateOf(s.shiftRpm.toString()) }
    var shiftStyle by remember { mutableStateOf(s.shiftStyle) }
    var tpms by remember { mutableStateOf(s.tpms) }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel(Modifier.weight(1f).fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            PanelTitle(Lucide.HeartPulse, "Защита мотора и предупреждения")
            Spacer(Modifier.height(8.dp))
            // one warning that annoys (a cold engine at every pull) is switched off alone, not its whole group below
            var each by remember { mutableStateOf(false) }
            val muted = Repo.alertMute.collectAsState().value.let { it.hidden.size + it.silent.size }
            Chip("Каждое предупреждение отдельно" + if (muted > 0) " · выключено $muted" else "", false, { each = true }, Lucide.BellOff)
            SettingHint("Показывать и говорить ли каждое из предупреждений. Тот же список — в Мониторинг → «Предупреждения». Ниже выключаются целые группы проверок")
            if (each) AlertMuteSheet { each = false }
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                F("knock", "IAM и детонация", "Следить за IAM, FBKC, FLKC (читаются дополнительно, если есть в прошивке) и предупреждать о плохом бензине. После сброса ЭБУ и на малой нагрузке не пугает зря")
                F("turbo", "Турботаймер", "Сколько подождать на холостых перед выключением после нагрузки (только турбо)")
                F("warmup", "Прогрев", "Предупреждать о высоких оборотах, полном газе или наддуве на холодном масле")
                F("boost", "Наддув", "Перенаддув, отсечка топлива, недодув против обычного для машины, бедная смесь под наддувом (только турбо)")
                F("mixture", "Смесь и коррекции", "Подсос воздуха, богатая или бедная смесь, датчик состава смеси не работает, форсунки на пределе")
                F("idle", "Холостой ход", "Плавающие, высокие или низкие обороты прогретого мотора, AVCS не возвращается, слабое разрежение")
                F("cooling", "Охлаждение", "У Subaru с EJ горячо от 102°, перегрев от 105° (у других машин выше), горячо на скорости, не включаются вентиляторы, резкий рост ОЖ, термостат")
                F("atf", "АКПП: ATF и гидротрансформатор", "Холодное масло под нагрузкой, перегрев ATF, странный датчик, проскальзывание блокировки, аварийный режим на третьей")
                F("awd", "Полный привод и шины", "Передние и задние колёса крутятся с разной скоростью (разный износ или давление)")
                F("battAlert", "Аккумулятор", "Разряжен на стоянке (ниже 12,2 В), слабый пуск (ниже 9,6 В), долго не восстанавливается после пуска")
                F("altAlert", "Генератор", "Не заряжает (ниже 12,2–12,35 В, или с пуска ни разу не было 13,6 В) или перезаряд (выше 15 В). 12,5–13 В на ходу у Subaru 2001–2008 бывает от умной зарядки; если зарядки нет 12 минут езды, приложение скажет проверить генератор")
                F("service", "Напоминания о ТО", "Раз в день при поездке, если подошёл срок по пробегу или дате")
            }
        }
        Panel(Modifier.weight(1f).fillMaxHeight().verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            PanelTitle(Lucide.Timer, "Замеры, датчики, экраны")
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // «Замеры», G-метр и «Видео» are add-ons now: one line to where they are switched
                AddonsMovedHint()
                F("sensors", "Экран «Датчики»", "Все параметры ЭБУ из базы RomRaider")
                F("health", "Экран «Мониторинг»", "Мотор, ТО, шины и журнал предупреждений (сами предупреждения настраиваются слева)")
                F("mine", "Экран «Мой экран»", "Свой экран из любых карточек; выключите, если хватает главного")
                if (s.feature("video")) Box(Modifier.fillMaxWidth().clip(Rounded).background(C.CardHi).padding(10.dp)) {
                    Column {
                        // uxfix #15: on for a new install, off for an updated one (as it played before)
                        var stop by remember { mutableStateOf(s.videoStopMoving) }
                        SwitchRow("Останавливать видео на ходу", "Выше 5 км/ч фильм, сериал или ролик встаёт на паузу, после остановки — кнопка " +
                            "«Продолжить». Выключено: видео идёт и на ходу, нельзя только выбрать новый торрент", stop) {
                            stop = it; s.videoStopMoving = it
                        }
                        Spacer(Modifier.height(10.dp))
                        VideoRegionSetting()
                    }
                }
                // SSM only (the fast poll, the transmission unit): another make has neither
                if (!kg.forester.sg.data.CarKind.other.collectAsState().value) TcuRateSetting()
                F("minmax", "Мин/макс за поездку на виджетах", "Справа от значения на карточках и метками на полосах и шкалах тахометра/спидометра")
                if (s.feature("minmax")) Box(Modifier.fillMaxWidth().clip(Rounded).background(C.CardHi).padding(10.dp)) { MinMaxLegend() }
                WarnColorSetting()
                F("update", "Проверять обновления", "Раз в день смотреть, нет ли новой версии на GitHub, и сообщить. Ещё: Система → «Обновление приложения»")
                if (kg.forester.sg.addons.Addons.state.collectAsState().value.on.contains(kg.forester.sg.addons.AddonCatalog.TPMS))
                SwitchRow("Давление в шинах (TPMS)", "Слушать Bluetooth-датчики давления. Разрешение и порог — в «Мониторинг» → «Шины»", tpms) {
                    tpms = it; s.tpms = it
                    if (it) kg.forester.sg.service.Tpms.start(ctx) else kg.forester.sg.service.Tpms.stop(ctx)
                }
                SwitchRow("Лампа переключения передач", "Показывает поверх любого экрана, что пора переключаться", shift) { shift = it; s.shiftLight = it }
                if (shift) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        kg.forester.sg.data.ShiftStyle.entries.forEach { st -> Chip(st.title, shiftStyle == st, { shiftStyle = st; s.shiftStyle = st }) }
                    }
                    if (shiftStyle == kg.forester.sg.data.ShiftStyle.LIGHTS) RevLightsSample(rpm.toIntOrNull()?.takeIf { it in 2000..9000 } ?: s.shiftRpm)
                    Spacer(Modifier.height(6.dp))
                }
                if (shift) NumberField("Порог, об/мин (EJ20 турбо ~6300, EJ25 атмо ~5800)", rpm) {
                    rpm = it; it.toIntOrNull()?.takeIf { v -> v in 2000..9000 }?.let { v -> s.shiftRpm = v }
                }
            }
        }
    }
}

/** What the lights do on the way to the shift point, shown where they are chosen: nobody has to rev the engine for it. */
@Composable
private fun RevLightsSample(at: Int) {
    var now by remember { mutableStateOf(kg.forester.sg.data.ShiftNow()) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            for (i in 0..kg.forester.sg.data.RevLights.PAIRS) { now = kg.forester.sg.data.ShiftNow(i); kotlinx.coroutines.delay(180) }
            now = kg.forester.sg.data.ShiftNow(kg.forester.sg.data.RevLights.PAIRS, true)
            kotlinx.coroutines.delay(1400)
        }
    }
    Spacer(Modifier.height(8.dp))
    RevLightRow(now, Modifier.fillMaxWidth().clip(Rounded))
    Spacer(Modifier.height(6.dp))
    // the real revs: with a low threshold the lights begin nearer to it, and on the move some of them stay lit
    SettingHint("При пороге $at первые огоньки загораются с ${kg.forester.sg.data.RevLights.from(at)} об/мин, выше часть их горит всё время. " +
        "Сходятся к середине вверху экрана, на пороге мигают все")
}

/** Under «Звук кнопок»: how loud our click is, and where the unit's own one, which no app can make quieter, is switched off. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ButtonSoundLevel(on: Boolean) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var level by remember { mutableStateOf(Repo.settings.buttonSoundLevel) }
    if (on) {
        Spacer(Modifier.height(6.dp))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            kg.forester.sg.service.TapLevel.entries.forEach { l ->
                Chip(l.title, level == l, { level = l; Repo.settings.buttonSoundLevel = l; kg.forester.sg.service.TapSound.preview() })
            }
        }
    }
    if (on && (kg.forester.sg.service.audio.AudioPlatforms.known()?.bt as? kg.forester.sg.service.audio.BtVoicePath)?.yieldsToSounds == true) {
        Spacer(Modifier.height(6.dp))
        SettingHint("На этой магнитоле любой звук приложения останавливает её радио и музыку с телефона. Поэтому, пока они играют, кнопки не щёлкают")
    }
    Spacer(Modifier.height(6.dp))
    SettingHint("Системный щелчок магнитолы громкий и не зависит от CarPulse: выключите его в настройках магнитолы (Звук → Звук нажатия / Touch sounds), а здесь оставьте свой, тихий")
    // read again on the way back from the system's settings
    var system by remember { mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        system = runCatching {
            android.provider.Settings.System.getInt(ctx.contentResolver, android.provider.Settings.System.SOUND_EFFECTS_ENABLED, 0) == 1
        }.getOrDefault(false)
        onPauseOrDispose { }
    }
    if (system) {
        var none by remember { mutableStateOf(false) }
        T("Системный щелчок сейчас включён", 12.sp, C.Orange)
        Spacer(Modifier.height(6.dp))
        Chip("Настройки звука магнитолы", false, {
            none = runCatching {
                ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_SOUND_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isFailure
        }, Lucide.Volume2)
        if (none) T("Такого экрана нет: найдите звук нажатия в меню магнитолы", 12.sp, C.Sub)
    }
}

/**
 * The top of «Звук и голос»: the buttons' click, the player's sound, the voice of the warnings. Each takes effect at once.
 */
@Composable
internal fun SoundSettings() {
    val s = Repo.settings
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var sound by remember { mutableStateOf(s.buttonSound) }
    var voice by remember { mutableStateOf(s.voiceAlerts) }
    var eq by remember { mutableStateOf(false) }
    PanelTitle(Lucide.Volume2, "Звук")
    Spacer(Modifier.height(8.dp))
    SwitchRow("Звук кнопок", "Щелчок при нажатии кнопок, музыка не приглушается", sound) { sound = it; s.buttonSound = it }
    ButtonSoundLevel(sound)
    Spacer(Modifier.height(10.dp))
    var perfShown by remember { mutableStateOf(s.perfResults) }
    SwitchRow("Показывать результаты замеров", "Сообщение и голос после разгона и торможения, пойманных сами собой. Выключено: они только на экране «Замеры»", perfShown) {
        perfShown = it; s.perfResults = it
    }
    Spacer(Modifier.height(10.dp))
    Chip("Звук плеера (эквалайзер)", false, { eq = true }, Lucide.SlidersHorizontal)
    if (eq) SoundDialog { eq = false }
    Spacer(Modifier.height(10.dp))
    val speech by kg.forester.sg.service.Speech.status.collectAsState()
    SwitchRow("Голосовые предупреждения",
        "Встроенный русский голос: скачивается один раз при включении (" +
            (kg.forester.sg.service.Speech.current.mb.takeIf { it > 0 }?.let { "$it МБ" } ?: "у голоса Android ничего") +
            "), дальше работает без интернета. " +
            "Пока его нет, говорит голос магнитолы или звучит короткий сигнал.", voice,
        status = kg.forester.sg.service.Speech.shown(voice, speech), statusColor = speechColor()) {
        voice = it; s.voiceAlerts = it
        if (it) kg.forester.sg.service.Speech.prepare(ctx)
    }
    if (voice) {
        // the natural voices are an add-on: without it the head unit's voice speaks
        if (kg.forester.sg.addons.Addons.state.collectAsState().value.on.contains(kg.forester.sg.addons.AddonCatalog.VOICE_ALERTS)) SpeechVoicePicker()
        else AddonOffLine(kg.forester.sg.addons.AddonCatalog.VOICE_ALERTS, "Говорит голос Android: естественные голоса выключены в «Дополнениях»")
        var loud by remember { mutableStateOf(s.voiceLoud) }
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            T("Громкость:", 13.sp, C.Sub, modifier = Modifier.align(Alignment.CenterVertically))
            listOf(0 to "Обычная", 1 to "Громче", 2 to "Максимум").forEach { (v, l) ->
                Chip(l, loud == v, {
                    loud = v; s.voiceLoud = v
                    kg.forester.sg.service.Speech.say("Так звучат предупреждения", preview = true)
                })
            }
        }
        SettingHint("На максимуме музыка встаёт на паузу, пока голос говорит. Общую громкость голоса задаёт громкость навигации магнитолы.")
    }
}

/** «Начать запись»: a file of the driver's own from press to press (service.HandLog). */
@Composable
private fun HandLogButton() {
    val hand = kg.forester.sg.service.HandLog
    val on by hand.on.collectAsState()
    val file by hand.file.collectAsState()
    Chip(if (on) "Остановить запись" else "Начать запись", on, { hand.press(kg.forester.sg.data.Mono.ms()) }, if (on) Lucide.Square else Lucide.Circle)
    if (on) Spacer(Modifier.height(4.dp))
    if (on) T(file?.let { "Идёт запись: $it" } ?: "Файл начнётся с первыми данными от ЭБУ", 13.sp, if (file != null) C.Green else C.Orange)
    SettingHint("Отдельный файл «…_rec» от нажатия до нажатия, на заглушенном моторе тоже. Обычный лог при этом пишется как шёл.")
}

/** «Запись лога кнопкой обогрева заднего стекла» and what the button is doing now (service.DefogLog). */
@Composable
private fun DefogLogSwitch() {
    var on by remember { mutableStateOf(Repo.settings.logByDefogger) }
    val st by kg.forester.sg.service.DefogLog.state.collectAsState()
    val avail by Repo.rrAvailable.collectAsState()
    // the ECU's list says whether it has the switch at all; an empty list is no link (or not the SSM)
    val listed = avail.any { it.id == "S20" }
    val (status, color) = when {
        !on -> null to C.Sub
        st.recording -> "идёт запись" to C.Green
        avail.isEmpty() -> "нет связи с ЭБУ" to C.Sub
        !listed -> "ЭБУ не сообщает эту кнопку: отдельного файла не будет" to C.Orange
        st.on == true -> "обогрев уже включён: выключите и включите" to C.Sub
        else -> "ждёт нажатия" to C.Sub
    }
    // uxfix #19: the button's file comes next to the usual log, it no longer replaces it
    SwitchRow("Запись лога кнопкой обогрева заднего стекла", "Включили обогрев заднего стекла на работающем моторе: начался отдельный " +
        "файл «…_defog», выключили: он закрыт, голос и баннер это подтверждают. Обычный лог по переключателю выше пишется как шёл, " +
        "этот файл — в дополнение к нему. Обогрев обычно сам гаснет минут через 15, с ним закончится и файл. Кнопку ЭБУ отдаёт " +
        "не на всех машинах", on, status, color) {
        on = it; Repo.settings.logByDefogger = it
    }
}

/** Which columns the CSV log gets; takes effect at once (a new file is started). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun LogColumnsDialog(onClose: () -> Unit) {
    var off by remember { mutableStateOf(Repo.settings.logOff) }
    val offered = kg.forester.sg.service.LogColumns.offered()
    val linked = Repo.link.collectAsState().value == kg.forester.sg.data.LinkState.CONNECTED
    val oldUnit by Repo.ssm1.collectAsState()
    // what the car gives stands first, taken once: chips must not move under the finger
    val given = remember(linked, oldUnit) {
        val live = Repo.live.value
        if (!linked || live.rpm == null) emptySet()
        else kg.forester.sg.service.LogRow(live, Repo.gps.value, Repo.trip.value.lhNow, Repo.tcu.value, Repo.guard.value).let { row ->
            val old = kg.forester.sg.service.LogColumns.oldUnitNow()
            offered.filter { kg.forester.sg.service.LogColumns.gives(it, row, old, Repo.settings.gearbox == "mt") }.map { it.key }.toSet()
        }
    }
    val groups = sections(offered, { it.group }, if (given.isEmpty()) null else { c -> c.key in given })
    CarAlertDialog(
        onDismissRequest = onClose, textScrolls = false,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Lucide.FileText, null, tint = C.Violet, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(10.dp))
                T("Что писать в лог", 20.sp, weight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            }
        },
        text = {
            Column(Modifier.cueScroll(C.DialogHi), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingHint("Время пишется всегда. Отмеченные параметры ЭБУ с экрана «Датчики» добавляются в конец. Новый выбор начинает новый файл.")
                if (oldUnit != null) SettingHint("Подключён старый ЭБУ (до 1999 года): в файл идёт только то, что он отдаёт. Дроссель, воздух, лямбда и детонация " +
                    "у него в своих единицах, они пишутся сами, отдельными столбцами в конце.")
                // one tap: the tuner's usual set and nothing else (a short file the tuner reads at a glance)
                val keys = offered.map { it.key }
                val wideband by kg.forester.sg.data.Wideband.config.collectAsState()
                val turbo by Repo.carTurbo.collectAsState()
                val tuner = kg.forester.sg.service.LogColumns.tunerKeys(keys, wideband.enabled, turbo, Repo.settings.gearbox != "mt")
                val tunerOn = keys.filter { it !in off } == tuner
                Chip("Лог для настройщика", tunerOn, {
                    off = off - tuner.toSet() + (keys - tuner.toSet()); Repo.settings.logOff = off
                }, Lucide.Wrench)
                if (tunerOn) SettingHint("Как снять полезный лог: прогретый мотор, минута на холостых. Затем разгон в пол на 3-й или 4-й передаче " +
                    "от 2500 об/мин до отсечки (около 10 с) и разгон на половине газа 6–7 с. AFR пишется в единицах AFR, наддув в барах.")
                // the header only: values, order and the Time column stay, so the app's own viewer reads both
                var full by remember { mutableStateOf(Repo.settings.logFullNames) }
                SwitchRow("Полные названия столбцов", "Вместо коротких rpm, coolant_c пишется «Обороты (об/мин)», «Темп. ОЖ (°C)»: удобно читать в Excel " +
                    "или Google Таблицах. Программы для настройки (RomRaider, MegaLogViewer, EcuEdit) и скрипты привыкли к коротким, " +
                    "для настройщика лучше оставить выключенным. Просмотр логов в приложении читает оба вида", full) {
                    full = it; Repo.settings.logFullNames = it
                }
                groups.forEach { (g, cols) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val icon = when (g) {
                            "Двигатель" -> Lucide.Gauge
                            "Топливо" -> Lucide.Fuel
                            "Зажигание и детонация" -> Lucide.Zap
                            "Наддув" -> Lucide.Fan
                            "GPS" -> Lucide.Satellite
                            "АКПП" -> Lucide.Cog
                            NO_VALUE_NOW -> Lucide.EyeOff
                            else -> Lucide.Droplets
                        }
                        Icon(icon, null, tint = C.Violet, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        T(g, 15.sp, weight = androidx.compose.ui.text.font.FontWeight.Medium, modifier = Modifier.weight(1f))
                        val allOn = cols.none { it.key in off }
                        T(if (allOn) "убрать все" else "все", 12.sp, C.Violet, modifier = Modifier.clickable {
                            off = if (allOn) off + cols.map { it.key } else off - cols.map { it.key }.toSet()
                            Repo.settings.logOff = off
                        })
                    }
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        cols.forEach { c ->
                            val on = c.key !in off
                            Chip(c.title, on, { off = if (on) off + c.key else off - c.key; Repo.settings.logOff = off },
                                icon = if (on) Lucide.Check else Lucide.Plus)
                        }
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClose) { Text("Готово", color = C.Violet) } },
        containerColor = C.Card, titleContentColor = C.Text, textContentColor = C.Text,
    )
}

/** How often the transmission unit is read, against the engine: the K-line is slow, the engine data matter more. */
@Composable
private fun TcuRateSetting() {
    val s = Repo.settings
    var every by remember { mutableStateOf(s.tcuEvery) }
    var atf by remember { mutableStateOf(s.tcuAtfOnly) }
    var fast by remember { mutableStateOf(s.fastPoll) }
    var gentle by remember { mutableStateOf(s.gentlePoll) }
    var avcs by remember { mutableStateOf(s.avcsBoth) }
    var ocv by remember { mutableStateOf(s.avcsCurrent) }
    val mt = Repo.carVersion.collectAsState().value.let { s.gearbox == "mt" }
    Column {
        // the link itself (adapter, bus) is in «Машина и адаптер»; the poll's own settings stay here (uxfix #3)
        SettingHint("Ещё: Машина и адаптер → «Адаптер» и «Шина»")
        Spacer(Modifier.height(6.dp))
        SwitchRow("Быстрый опрос (K-Line)", "ЭБУ сам шлёт все параметры подряд, 7–15 раз в секунду. Выключен: обороты, газ и наддув обновляются " +
            "около 5 раз в секунду, остальное по очереди. Если после подключения загораются лампы ABS или DCCD, выключите его и " +
            "перезапустите двигатель", fast,
            status = if (fast && kg.forester.sg.service.lampRom(s.lastRomId)) "На машине с таким ЭБУ с ним загорались лампы ABS и DCCD: " +
                "пока они горят, ABS может не работать" else null, statusColor = C.Orange) {
            fast = it; s.fastPoll = it
        }
        val ctx = LocalContext.current
        val car = remember(s.lastRomId) { kg.forester.sg.ssm.EcuIds.car(ctx, s.lastRomId) }
        if (kg.forester.sg.service.LampCare.marksShown(s.lastRomId, car, fast)) {
            Spacer(Modifier.height(4.dp))
            LampMarks()
        }
        Spacer(Modifier.height(6.dp))
        SwitchRow("Щадящий обмен", "Короткие запросы с паузами, без быстрого опроса, ошибок и проверок при подключении. Обороты, газ и наддув обновляются " +
            "около раза в секунду, остальное раз в 2–9 секунд. Нужен, только если лампы ABS или DCCD загораются и с выключенным быстрым опросом", gentle) {
            gentle = it; s.gentlePoll = it
        }
        Spacer(Modifier.height(6.dp))
        // right under the two switches: what each of them does to the link of this car
        RateRows()
        ValueRates()
        Spacer(Modifier.height(10.dp))
        // the standard AVCS value is the right intake; the left one and the exhausts cost bytes in every poll
        SettingTitle("AVCS")
        SettingHint("Обычно хватает одной стороны: распредвалы поворачиваются вместе, а K-Line медленная. Обе стороны: ещё левый впускной " +
            "и, где ЭБУ их отдаёт, выпускные. Видно в карточке AVCS, в текущих значениях и в логе, при расхождении впускных или выпускных " +
            "от 12° приходит предупреждение")
        // which side is which (asked in the group): Subaru's RH/LH, i.e. bank 1 and 2, as RomRaider's Right/Left names them
        SettingHint("Стороны по ходу движения, если смотреть с места водителя: правая — ряд цилиндров 1 и 3 (на шестицилиндровом 1, 3, 5), " +
            "левая — 2 и 4 (2, 4, 6). Обычное значение AVCS — правый впускной")
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("одна сторона", !avcs, { avcs = false; s.avcsBoth = false })
            Chip("обе стороны", avcs, { avcs = true; s.avcsBoth = true })
        }
        if (avcs) {
            val avail = Repo.rrAvailable.collectAsState().value
            val connected = Repo.ecuInit.collectAsState().value != null
            val sides = kg.forester.sg.service.EngineGuard.avcsSidesGiven(avail.map { it.id }.toSet())
            if (connected && sides.isEmpty()) {
                Spacer(Modifier.height(4.dp))
                T("Этот ЭБУ отдаёт только одну сторону AVCS", 12.sp, C.Orange)
            } else if (connected) {
                // the exhausts only where the ECU's capability bits list them (EJ20X/Y, EJ257 and the like)
                Spacer(Modifier.height(4.dp))
                T("Этот ЭБУ отдаёт ещё: " + sides.joinToString(", "), 12.sp, C.Sub)
            }
        }
        Spacer(Modifier.height(6.dp))
        // the OCV currents: what tells a broken or shorted valve circuit from a stuck valve (Vlad, «Идеи»)
        SwitchRow("Ток клапанов AVCS", "Ток через клапаны AVCS (OCV), мА, где ЭБУ его отдаёт: ещё 1–4 байта в каждом опросе. " +
            "Видно в текущих значениях, в карточках и в логе. Помогает отличить обрыв или замыкание в цепи клапана от заклинившего клапана", ocv) {
            ocv = it; s.avcsCurrent = it
        }
        if (ocv) {
            val avail = Repo.rrAvailable.collectAsState().value
            val connected = Repo.ecuInit.collectAsState().value != null
            val n = kg.forester.sg.service.EngineGuard.OCV_ROLES.values.count { id -> avail.any { it.id == id } }
            if (connected) {
                Spacer(Modifier.height(4.dp))
                T(if (n == 0) "Этот ЭБУ не отдаёт ток клапанов AVCS" else "Клапанов с током: $n", 12.sp, if (n == 0) C.Orange else C.Sub)
            }
        }
        Spacer(Modifier.height(6.dp))
        RearWidebandSetting()
        Spacer(Modifier.height(10.dp))
        AirPowerSetting()
        // a manual gearbox has no transmission unit to poll (EcuService skips pollTcu with gearbox "mt")
        if (!mt) {
        Spacer(Modifier.height(10.dp))
        SettingTitle("Опрос АКПП")
        SettingHint("Каждый N-й опрос двигателя (при быстром опросе: раз в N × 0,25 с). Реже — быстрее обновляются данные ЭБУ (K-Line медленная).")
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(3 to "каждый 3-й", 10 to "10-й", 30 to "30-й").forEach { (n, l) -> Chip(l, every == n, { every = n; s.tcuEvery = n }) }
        }
        Spacer(Modifier.height(6.dp))
        SwitchRow("Только температура ATF", "Читать с АКПП лишь ATF и селектор: запрос короче, двигатель опрашивается чаще", atf) {
            atf = it; s.tcuAtfOnly = it
        }
        }
        StreamCareSwitch()
    }
}

/**
 * «Карусель»: the screens a sideways swipe goes through, so a driver without buttons on the wheel can flick from
 * the dashboard to the music and back instead of aiming at the menu. Up to four, in the order picked.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CarouselSettings() {
    val list by Repo.carousel.collectAsState()
    SettingTitle("Карусель экранов")
    SettingHint("Свайп влево или вправо по экрану листает выбранные экраны по кругу. Меню слева остаётся. " +
        "Отметьте от двух до четырёх экранов в нужном порядке; ничего не отмечено, карусель выключена")
    Spacer(Modifier.height(6.dp))
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("Выключена", list.size < 2, { Repo.settings.carousel = emptyList() })
        kg.forester.sg.Screen.entries.filter { it != kg.forester.sg.Screen.Settings }.forEach { sc ->
            val i = list.indexOf(sc.name)
            Chip(if (i >= 0) "${i + 1}. ${sc.title}" else sc.title, i >= 0, {
                Repo.settings.carousel = if (i >= 0) list - sc.name else if (list.size < 4) list + sc.name else list
            }, sc.icon)
        }
    }
    if (list.size == 1) T("Отметьте ещё хотя бы один экран", 11.sp, C.Orange)
}

/** «Цвет предупреждений»: what everything over its warning line is drawn in (see [WarnColor]). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun WarnColorSetting() {
    var picked by remember { mutableStateOf(WarnColor.current) }
    Column {
        SettingTitle("Цвет предупреждений")
        SettingHint("Кольцо вокруг прибора, значок и цифры, когда значение выходит за порог")
        Spacer(Modifier.height(6.dp))
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            WarnColor.choices.forEach { (v, name) ->
                Row(
                    Modifier.clip(Rounded).background(if (picked == v) C.Purple.copy(alpha = 0.3f) else C.CardHi)
                        .clickable { picked = v; WarnColor.set(v) }.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(14.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .background(if (v == 0L) C.Orange else androidx.compose.ui.graphics.Color(v)))
                    Spacer(Modifier.width(6.dp))
                    T(name, 13.sp, if (picked == v) C.Text else C.Sub)
                }
            }
        }
    }
}

