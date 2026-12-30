package kg.forester.sg.ui

import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Activity
import com.composables.icons.lucide.Car
import com.composables.icons.lucide.Info
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Usb
import kg.forester.sg.data.Repo
import kotlinx.coroutines.launch
import kg.forester.sg.ssm.SsmTrace

private val adapters = listOf(
    "auto" to "Авто", "kkl" to "KKL-кабель", "op2" to "OpenPort 2.0",
    "elm_usb" to "ELM327 USB", "elm_bt" to "ELM327 Bluetooth", "elm_wifi" to "ELM327 Wi-Fi", "canable" to "CAN-адаптер",
    "mt_bt" to "Multitronics Bluetooth",
)

/** The adapters whose support is still experimental (their notes say so): marked in the lists (uxfix #14). */
internal val EXPERIMENTAL_ADAPTERS = setOf("canable", "mt_bt")

/** The adapters as the lists show them: the experimental ones with the mark. */
private val adapterChoices = adapters.map { (k, l) -> k to if (k in EXPERIMENTAL_ADAPTERS) "$l · экспериментально" else l }

private fun adapterNote(k: String) = when (k) {
    "auto" -> "Приложение само найдёт адаптер: USB (KKL, OpenPort 1.3/2.0, ELM327), Wi-Fi ELM327, к сети которого " +
        "подключена магнитола, или сопряжённый Bluetooth-адаптер. Если ЭБУ не отвечает по протоколу Subaru (SSM), " +
        "ELM327 и OpenPort 2.0 переходят на стандартный OBD-II: основные параметры и ошибки."
    "op2" -> "Tactrix OpenPort 2.0 или китайский клон. Умеет K-Line и CAN, а без SSM — стандартный OBD-II по CAN."
    "canable" -> "Экспериментально. CAN-адаптер на шине для дашбордов спортивного ЭБУ или своих датчиков: CANable (slcan), платы с " +
        "протоколом RealDash CAN или GVRET (ESP32RET) по USB, Bluetooth или Wi-Fi. Link G4+/G4X с потоком Dash2Pro или Generic Dash " +
        "распознаётся сам, остальное добавляется своими значениями. Ничего не запрашивает, только слушает; передача выключена " +
        "и возможна лишь вручную через шлюз с ограничениями. Вместо CANable подойдёт SensorBox на ESP32-S3 с трансивером CAN " +
        "(«Датчики и экраны», шаг «CAN-шина»). Коды ошибок Subaru, IAM и проверки по заводским таблицам при этом недоступны."
    "elm_usb" -> "ELM327 с USB-шнуром. SSM по CAN (Subaru примерно с 2008 года, Forester SH и новее); K-Line только у оригинальных ELM327 v1.4+. " +
        "Если SSM не отвечает — стандартный OBD-II."
    "elm_bt" -> "Bluetooth-свисток ELM327. SSM по CAN (Subaru примерно с 2008 года, Forester SH и новее); K-Line только у оригинальных ELM327 v1.4+, многие " +
        "клоны не умеют. Если SSM не отвечает — стандартный OBD-II. Данные обновляются примерно раз в секунду."
    "mt_bt" -> "Экспериментально. Бортовой компьютер Multitronics MPC-800 с Bluetooth: он сам читает машину по своему протоколу, " +
        "приложение берёт у него скорость, обороты, температуры, напряжение, расход и остальное, что он отдаёт (около 5 раз в секунду). " +
        "Коды ошибок, IAM и проверки по заводским таблицам при этом недоступны. Его собственное приложение в это время должно быть " +
        "отключено: Bluetooth-связь у коробки одна. В «Авто» коробка узнаётся сама, если сопряжённое устройство не ответило как ELM327."
    "elm_wifi" -> "Wi-Fi ELM327: подключите магнитолу к сети адаптера (WiFi_OBDII, V-LINK…), адрес почти всегда " +
        "192.168.0.10:35000. Если SSM не отвечает — стандартный OBD-II."
    else -> "Простой USB KKL (VAG-COM 409.1, CH340/FTDI), K+CAN Commander или Tactrix OpenPort 1.3. Только K-Line."
}
private val gearboxes = listOf("at" to "Автомат (АКПП)", "mt" to "Механика")
private val buses = listOf("auto" to "Авто", "kline" to "K-Line", "can" to "CAN")

/** Settings tab: the car (from its ECU), own name, gearbox, 3D car, diagnostic adapter and bus, UI scale, exchange log. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CarAdapterSettings(onOpenLook: () -> Unit = {}) {
    val s = Repo.settings
    Repo.carVersion.collectAsState().value // re-read the settings below when they change
    val msg by Repo.linkMessage.collectAsState()
    val init by Repo.ecuInit.collectAsState()
    val old by Repo.ssm1.collectAsState()
    val polled by Repo.pollAddresses.collectAsState()
    val obdMode by Repo.obdMode.collectAsState()
    val found by Repo.adapterFound.collectAsState()
    // another make (see CarKind): the Subaru-only parts below step aside
    val otherCar by kg.forester.sg.data.CarKind.other.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var wifiHost by remember { mutableStateOf(s.wifiHost) }
    var adapter by remember { mutableStateOf(s.adapter) }
    var bus by remember { mutableStateOf(s.bus) }
    var title by remember { mutableStateOf(if (s.carTitleCustom) s.carTitle else "") }
    var gearbox by remember { mutableStateOf(s.gearbox) }
    var demo by remember { mutableStateOf(s.demo) }
    var awd by remember { mutableStateOf(s.awd) }
    var loggerProfile by remember { mutableStateOf(s.loggerProfile) }

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
            PanelTitle(Lucide.Car, "Автомобиль")
            Spacer(Modifier.height(10.dp))
            // the car is what its ECU says: model, year and engine by the ROM, nothing to pick here
            val demoOn by Repo.demoOn.collectAsState()
            val turboCar = Repo.guard.collectAsState().value.turboCar
            val engine = remember(init, old, demoOn, turboCar, s.engineLitres) { kg.forester.sg.ssm.EngineId.detect(ctx) }
            val (hTitle, hSub) = carHeader(engine, s.carTitle, s.carSub, s.carTitleCustom)
            val link = engine.source == "Link"
            T(when {
                otherCar -> rememberCarHeader().let { (t, sub) -> "$t · $sub" }
                // answered, though its ROM ID names no model: not «определится, когда ответит»
                engine.known || engine.source == "ЭБУ без модели" || engine.source == "SSM1" -> "$hTitle · $hSub"
                link -> "ЭБУ Link: модель машины впишите ниже"
                else -> "Модель определится, когда ответит ЭБУ"
            }, 16.sp, weight = FontWeight.SemiBold)
            T(engineSource(engine), 11.sp, C.Sub)
            if (!otherCar && engine.asksSize) EngineSizeRow()
            Spacer(Modifier.height(10.dp))
            TextBox(if (link) "Название в шапке, например WRX STI 2018" else "Своё название в шапке (необязательно)", title) {
                title = it; s.carTitle = it; s.carTitleCustom = it.isNotBlank()
            }
            T(if (link) "Пусто: в шапке SUBARU." else "Пусто: в шапке модель по ЭБУ.", 11.sp, C.Sub)
            Spacer(Modifier.height(14.dp))
            CarKindSettings()
            Spacer(Modifier.height(14.dp))
            SettingTitle("Коробка")
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                gearboxes.forEach { (k, l) -> Chip(l, gearbox == k, { gearbox = k; s.gearbox = k }) }
            }
            if (gearbox == "at" && !otherCar) {
                Spacer(Modifier.height(10.dp))
                T("Полный привод АКПП (для оценки перед:зад)", 13.sp, C.Sub)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("mpt" to "MP-T (перед, до 50:50)", "vtd" to "VTD (45:55)").forEach { (k, l) ->
                        Chip(l, awd == k, { awd = k; s.awd = k })
                    }
                }
                SettingHint("MP-T: большинство 4EAT (Forester SG, Impreza). VTD: 5EAT турбо Legacy/Outback и др.")
            }
            // what the car looks like on the screens has moved to the design tab; here a way to it, while the 3D car is
            // on (off, «Машина на экране» is not there to go to)
            if (kg.forester.sg.addons.Addons.state.collectAsState().value.on.contains(kg.forester.sg.addons.AddonCatalog.CAR3D)) {
                Spacer(Modifier.height(16.dp))
                Chip("3D-модель, цвет и номер: Внешний вид", false, onOpenLook, Lucide.Car)
            }
            Spacer(Modifier.height(14.dp))
            if (!otherCar) OilCorrectionRow()
            SettingsSection("Топливо")
            FuelSettings()
            // the fuel count by the manifold pressure (an ECU with neither MAF nor injection time) needs the engine size
            if (otherCar || kg.forester.sg.service.FuelCalc.source == "map" || (s.engineLitres > 0f && !engine.asksSize)) EngineLitresField()
            if (kg.forester.sg.addons.Addons.state.collectAsState().value.on.contains(kg.forester.sg.addons.AddonCatalog.LPG)) {
                SettingsSection("ГБО (газ)")
                LpgSettings()
            }
        }
        Panel(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
            PanelTitle(Lucide.Usb, "Адаптер")
            Spacer(Modifier.height(10.dp))
            // the CarBerry 4.2 list is made for one ROM: nobody else gets the choice
            if (!otherCar && init?.romId.equals(kg.forester.sg.ssm.RomRaider.CARBERRY_ROM, ignoreCase = true)) {
                SettingTitle("Профиль логгера SSM")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("stock" to "Штатный", "carberry42" to "CarBerry 4.2").forEach { (key, label) ->
                        Chip(label, loggerProfile == key, { loggerProfile = key; s.loggerProfile = key })
                    }
                }
                T(if (loggerProfile == "carberry42") "SDlogger rev1.9: к штатным параметрам на экране «Датчики» добавятся каналы CarBerry. Выбор применяется во время опроса SSM."
                    else "CarBerry 4.2 (SDlogger rev1.9) добавляет к штатным параметрам свои каналы: детонация по цилиндрам, VE, этанол и др.", 12.sp, C.Sub)
                if (loggerProfile == "carberry42" && obdMode) T("В режиме OBD-II профиль SSM не применяется.", 12.sp, C.Orange)
                Spacer(Modifier.height(10.dp))
            }
            ChoiceRow("Адаптер", adapterChoices, adapter) { k ->
                adapter = k
                s.adapter = k
                if (k == "auto") Repo.autoBtPause.reset()
            }
            Spacer(Modifier.height(6.dp))
            SettingHint(adapterNote(adapter))
            if (adapter == "elm_bt" || adapter == "mt_bt" || adapter == "auto") {
                Spacer(Modifier.height(10.dp))
                if (adapter == "auto") SettingHint("Bluetooth-адаптер (не обязательно: в «Авто» подойдёт любой сопряжённый OBD/ELM/V-LINK)")
                BluetoothPicker()
            }
            if (adapter == "elm_wifi" || adapter == "auto") {
                Spacer(Modifier.height(10.dp))
                TextBox("Адрес Wi-Fi адаптера (IP:порт)", wifiHost) { wifiHost = it; s.wifiHost = it.trim() }
            }
            Spacer(Modifier.height(14.dp))
            // the CANable's own settings: picked, or found on USB in «Авто» (a Subaru owner never sees them)
            if (adapter == "canable" || (adapter == "auto" && "CANable" in found)) CanablePanel()
            // the bus is the box's business
            if (adapter != "canable" && adapter != "mt_bt") {
                val multiBus = adapter != "kkl"
                T("Шина", 15.sp, if (multiBus) C.Text else C.Sub)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    buses.forEach { (k, l) ->
                        Chip(l, multiBus && bus == k, { if (multiBus) { bus = k; s.bus = k } })
                    }
                }
                Spacer(Modifier.height(6.dp))
                T(
                    if (multiBus) "«Авто»: сначала K-Line, если ЭБУ молчит, то CAN (Subaru примерно с 2008 года, Forester SH и новее)."
                    else "KKL-кабель работает только по K-Line.",
                    12.sp, C.Sub,
                )
            }
            if (adapter == "op2" || adapter == "auto") {
                Spacer(Modifier.height(10.dp))
                var listen by remember { mutableStateOf(s.canListen) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SettingTitle("Слушать CAN (OpenPort 2.0, экспериментально)")
                        SettingHint("Блоки сами рассылают по CAN обороты, скорость, температуры, передачу и круиз. Приложение берёт их без " +
                            "запросов: работает, даже когда диагностику занял ноутбук. Расшифровка по открытой базе comma.ai для " +
                            "машин примерно 2010–2018 года; на K-линии (SG и раньше) CAN нет. На некоторых машинах кадры " +
                            "с OBD-разъёма не видны: их отсекает блок кузова")
                    }
                    Switch(listen, { listen = it; s.canListen = it }, colors = switchColors())
                }
                if (listen) {
                    var monitor by remember { mutableStateOf(false) }
                    Spacer(Modifier.height(6.dp))
                    Chip("Что идёт по CAN", false, { monitor = true }, Lucide.Activity)
                    if (monitor) CanMonitorDialog { monitor = false }
                }
            }
            // the K-line cables (a KKL, an OpenPort): a gauge on a splitter that polls the ECU itself (KirillSG's Blitz)
            if (!otherCar && (adapter == "kkl" || adapter == "op2" || adapter == "auto")) {
                Spacer(Modifier.height(10.dp))
                var shared by remember { mutableStateOf(s.lineShared) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SettingTitle("На линии другой прибор (Blitz и т.п.)")
                        SettingHint("Приложение ничего не шлёт на K-линию и показывает только то, что спрашивает этот прибор")
                    }
                    Switch(shared, { shared = it; s.lineShared = it }, colors = switchColors())
                }
            }
            // a USB KKL cable on a car that has answered SSM2: no checks of other protocols (service.GentleConnect)
            if (!otherCar && (adapter == "kkl" || adapter == "auto")) {
                Spacer(Modifier.height(10.dp))
                var gentle by remember { mutableStateOf(s.gentleConnect) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SettingTitle("Бережное подключение (без проверок других протоколов)")
                        SettingHint("Когда машина уже отвечала по SSM, приложение не проверяет старый протокол SSM1 и адаптер ELM327 " +
                            "и не перебирает уровни DTR/RTS кабеля. С некоторыми кабелями KKL (VAG 409.1) такие проверки включали " +
                            "диагностический режим ABS и DCCD и зажигали Check Engine. Переставляете кабель на другую машину — выключите")
                    }
                    Switch(gentle, { gentle = it; s.gentleConnect = it }, colors = switchColors())
                }
                Spacer(Modifier.height(10.dp))
                var levels by remember { mutableStateOf(s.kklLevels) }
                SettingTitle("Линии DTR и RTS кабеля KKL")
                SettingHint("Обычно «Авто». Если при подключении приложения ABS или DCCD уходят в сервисный режим, попробуйте «Обе выключены», " +
                    "потом остальные. После выбора выньте кабель из USB на несколько секунд, выключите и включите зажигание")
                Spacer(Modifier.height(6.dp))
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(-1 to "Авто", 1 to "Обе выключены", 2 to "Только DTR", 3 to "Только RTS", 0 to "Обе включены").forEach { (v, label) ->
                        Chip(label, levels == v, { levels = v; s.kklLevels = v })
                    }
                }
            }
            // the pre-1999 cars: another protocol on other pins, a plain KKL does not reach them
            if (!otherCar && (adapter == "kkl" || adapter == "auto")) {
                Spacer(Modifier.height(10.dp))
                // nothing to set here, only how such a car is wired: an info box, not a settings row (uxfix #11)
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.Violet.copy(alpha = 0.10f)).padding(10.dp)) {
                Icon(Lucide.Info, null, tint = C.Violet, modifier = Modifier.size(18.dp).padding(top = 1.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                T("Справка: Subaru до 1999 года (SSM1)", 13.sp, C.Text, FontWeight.Medium)
                SettingHint("Impreza GC/GF и Forester SF5 по 1998 год, ранние Legacy, SVX: старый протокол SSM1, приложение узнаёт его само. " +
                    "Он идёт по контактам 12 и 13 разъёма OBD сигналом 5 В, а линия K у таких машин не подключена, поэтому обычный " +
                    "KKL-кабель (и VAG KKL с переключателем) их не видит. Нужен USB-UART на FT232R или CH340 с уровнем 5 В: TX адаптера " +
                    "на контакт 12, RX на контакт 13, масса на 4 и 5, контакт 16 (12 В) не подключать. Если блок молчит или идёт мусор, " +
                    "добавьте резистор 4,7 кОм от RX к 5 В адаптера. Проверить сам кабель можно без машины: соедините его контакты 12 и 13, " +
                    "и приложение напишет «K-линия в порядке». " +
                    "Переключатель «На линии другой прибор (Blitz и т.п.)» выключите. VAG KKL 409.1 на FT232RL можно переделать, схема у Нориясу Мори: " +
                    "grove-design-service.com/ssm")
                val rom = remember(msg) { s.ssm1Rom }
                if (rom.isNotEmpty()) T("Найден старый ЭБУ, ROM $rom", 12.sp, C.Green)
                }
                }
            }
            // the poll's own settings live in «Функции» (uxfix #3): a way there, SSM only
            if (!otherCar && adapter != "canable" && adapter != "mt_bt") {
                Spacer(Modifier.height(10.dp))
                SettingHint(if (gearbox == "mt") "Ещё: Функции → «Быстрый опрос», «AVCS»" else "Ещё: Функции → «Быстрый опрос», «AVCS», «Опрос АКПП»")
            }
            Spacer(Modifier.height(14.dp))
            InfoLine("Связь", msg)
            DeviceIdLine()
            if (found.isNotEmpty()) InfoLine("Адаптер", found)
            if (otherCar && init == null) InfoLine("Блок двигателя (OBD)", Repo.obdEcu.collectAsState().value.ifEmpty { "—" })
            else InfoLine("SSM ID / ROM ID", init?.let { "${it.ssmId} / ${it.romId}" } ?: old?.let { "SSM1 / ${it.romId}" } ?: "—")
            InfoLine("Параметров опрашивается", when {
                polled <= 0 -> "—"
                obdMode -> "$polled (OBD-II)"
                else -> "$polled (SSM)"
            })
            Spacer(Modifier.height(14.dp))
            // SSM only: a Link on the CANable has no RomRaider parameters
            if (adapter != "canable" && !otherCar) { EcuDefsBlock(); Spacer(Modifier.height(14.dp)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    SettingTitle("Демо-данные")
                    SettingHint("Показывает придуманную поездку без машины, чтобы посмотреть экраны. Поездки и расход не записываются.")
                }
                Switch(demo, { demo = it; s.demo = it }, colors = switchColors())
            }
            Spacer(Modifier.height(8.dp))
            SettingHint("Адаптер и шина применяются при следующем подключении (переподключите кабель или подождите).")
        }
    }
}

/** «Поправка оценки масла»: only while the oil is an estimate. Its own function, so only this row follows the guard. */
@Composable
private fun OilCorrectionRow() {
    val estimated = Repo.guard.collectAsState().value.oilEstimated
    if (!estimated) return
    val s = Repo.settings
    var value by remember { mutableStateOf(s.oilCorrection) }
    Spacer(Modifier.height(14.dp))
    SettingTitle("Поправка оценки масла")
    SettingHint("Если оценка расходится с настоящим датчиком: сдвигает только оценку, в сторону показаний датчика")
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        fun step(by: Int) { value = (value + by).coerceIn(-15, 15); s.oilCorrection = value }
        Chip("−", false, { step(-1) })
        T((if (value > 0) "+" else "") + "$value °C", 16.sp, weight = FontWeight.SemiBold)
        Chip("+", false, { step(1) })
        if (value != 0) Chip("Сбросить", false, { value = 0; s.oilCorrection = 0 })
    }
}

/** «Размер экрана» and the scale beside it, and the unit's power: all take effect at once, a wrong pick is a tap away from being undone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ScreenSizeSettings() {
    val s = Repo.settings
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scale by Repo.uiScale.collectAsState()
    // a phone is held nearer and keeps one set of sizes
    if (!kg.forester.sg.isPhone(ctx)) { ScreenInchesChooser(); Spacer(Modifier.height(16.dp)) }
    SettingTitle("Масштаб интерфейса")
    // a phone: from the whole layout on the screen up (MainActivity's ScaledDensity), text with it
    val phone = kg.forester.sg.isPhone(ctx)
    T(if (phone) "На телефоне «Авто» помещает весь экран магнитолы. Мелко: выберите больше, вырастут и шрифты. " +
        "Размер шрифта Android тоже учитывается"
        else "Весь экран магнитолы всегда помещается сам. Здесь можно сделать всё крупнее или мельче", 11.sp, C.Sub)
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        (if (phone) listOf(0 to "Авто", 115 to "115%", 130 to "130%", 145 to "145%")
        else listOf(0 to "Авто", 80 to "80%", 90 to "90%", 100 to "100%", 110 to "110%", 120 to "120%")).forEach { (v, l) ->
            Chip(l, scale == v || (phone && v == 0 && scale in 1..100), { s.uiScale = v })
        }
    }
    Spacer(Modifier.height(16.dp))
    SettingTitle("Размер текста")
    SettingHint("Только текст, кнопки и приборы остаются как есть")
    val textPct by Repo.textScale.collectAsState()
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(80, 90, 100, 110, 125, 150).forEach { v -> Chip("$v%", textPct == v, { s.textScale = v }) }
    }
    Spacer(Modifier.height(16.dp))
    SettingTitle("Мощность магнитолы")
    val tier by kg.forester.sg.data.DeviceTier.current.collectAsState()
    val found by kg.forester.sg.data.DeviceTier.found.collectAsState()
    var tierChoice by remember { mutableStateOf(s.tierChoice) }
    val tierNames = mapOf(kg.forester.sg.data.Tier.LOW to "Слабая", kg.forester.sg.data.Tier.MID to "Средняя", kg.forester.sg.data.Tier.HIGH to "Мощная")
    SettingHint("На слабой реже движутся карта, дорога и графики, меньше полос у музыки и нет размытия на разгоне")
    // what is the case now is a status, not an explanation: it stays on the row
    T("Сейчас: ${tierNames[tier]?.lowercase()} ($found)", LocalCar.current.secondary.value.coerceAtLeast(11f).sp, C.Violet, maxLines = 2)
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("auto" to "Авто", "low" to "Слабая", "mid" to "Средняя", "high" to "Мощная").forEach { (v, l) ->
            Chip(l, tierChoice == v, { tierChoice = v; s.tierChoice = v })
        }
    }
}

/** The exchange with the adapter, kept for reports: file, sending, saving, upload, clearing. */
@Composable
internal fun ExchangeLogSettings() {
    val s = Repo.settings
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var trace by remember { mutableStateOf(s.traceEnabled) }
    var saved by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            SettingTitle("Писать журнал в файл")
            SettingHint("Последние минуты обмена с адаптером приложение помнит всегда: если что-то не работает, нажмите " +
                "«Отправить журнал», и он уйдёт разработчику. Переключатель дополнительно " +
                "пишет всё в файл ${SsmTrace.path ?: "logs/ssm_trace.txt"}.")
        }
        Switch(trace, { trace = it; s.traceEnabled = it }, colors = switchColors())
    }
    Spacer(Modifier.height(8.dp))
    // the same scrubbed text as the upload, with the device id in the header: made off the main thread (a full scrub
    // of the log takes seconds on a slow unit), once per tap, and whatever goes wrong shows a short error
    val reportScope = androidx.compose.runtime.rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    fun manualReport(share: Boolean) {
        // a second tap while one is running does nothing: no second sheet, no second file
        if (busy) return
        busy = true
        saved = "Готовлю журнал…"
        reportScope.launch {
            saved = try {
                // text, file and Downloads copy are all made off the main thread; only the sheet opens on it
                val (intent, done) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val text = kg.forester.sg.service.LogUpload.prepareNow(ctx).text
                    val sheet = if (share) runCatching { SsmTrace.shareIntent(ctx, text) }.getOrNull() else null
                    if (sheet != null) sheet to ""
                    else null to (SsmTrace.saveToDownloads(ctx, text)?.let { p -> (if (share) "Отправить не вышло, сохранено: " else "Сохранено: ") + p }
                        ?: (if (share) "Не удалось" else "Не удалось сохранить"))
                }
                if (intent != null && runCatching { ctx.startActivity(intent) }.isFailure) "Не удалось открыть окно отправки" else done
            } catch (t: Throwable) {
                "Не удалось подготовить журнал"
            } finally {
                busy = false
            }
        }
    }
    LogSendButton()
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) { ActionButton("Поделиться…", true) { manualReport(share = true) } }
        Box(Modifier.weight(1f)) { ActionButton("Сохранить в Загрузки", true) { manualReport(share = false) } }
    }
    if (saved.isNotEmpty()) { Spacer(Modifier.height(4.dp)); T(saved, 11.sp, C.Sub) }
    Spacer(Modifier.height(4.dp))
    SettingHint("Разработчику хватит «Отправить журнал». «Поделиться» и «Сохранить» нужны, если нет интернета или журнал нужен вам.")
    Spacer(Modifier.height(8.dp))
    LogUploadBlock()
    Spacer(Modifier.height(8.dp))
    ActionButton("Очистить журнал", true) { SsmTrace.clear(); SsmTrace.log("the log was cleared by hand", keep = true); saved = "" }
    SettingHint("Перед отправкой не очищайте: без начала записи не видно, как шло подключение.")
}

/** First start: the gearbox and the adapter; the car itself comes from its ECU. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FirstRunSetup(onDone: () -> Unit) {
    val s = Repo.settings
    var adapter by remember { mutableStateOf(s.adapter) }
    var gearbox by remember { mutableStateOf(s.gearbox) }
    // a new install's second step, «Что включить» (an update never sees it); again after a start that died before it
    val pending = kg.forester.sg.addons.Addons.state.value.profilePending
    var step by remember { mutableStateOf(if (s.setupDone && pending) 2 else 1) }
    if (step == 2) { AddonProfileStep(onDone); return }
    Box(
        Modifier.fillMaxSize().background(C.Veil)
            .clickable(remember { MutableInteractionSource() }, null) {},
        contentAlignment = Alignment.Center,
    ) {
        Parked { Panel(Modifier.widthIn(max = 760.dp).padding(16.dp).verticalScroll(rememberScrollState()), padding = 22.dp) {
            T("Добро пожаловать", 24.sp, weight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            SettingHint("Модель, год и мотор приложение узнает само у блока двигателя. Выберите только коробку и адаптер, потом это можно поменять в Настройках → «Машина и адаптер».")
            Spacer(Modifier.height(16.dp))
            SettingTitle("Коробка")
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                gearboxes.forEach { (k, l) -> Chip(l, gearbox == k, { gearbox = k }) }
            }
            Spacer(Modifier.height(14.dp))
            if (!kg.forester.sg.isPhone(androidx.compose.ui.platform.LocalContext.current)) { ScreenInchesChooser(); Spacer(Modifier.height(14.dp)) }
            SettingTitle("Адаптер")
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                adapterChoices.forEach { (k, l) -> Chip(l, adapter == k, { adapter = k }) }
            }
            Spacer(Modifier.height(4.dp))
            SettingHint(if (adapter == "auto") "Не знаете, какой у вас адаптер, — оставьте «Авто»." else adapterNote(adapter))
            Spacer(Modifier.height(18.dp))
            ActionButton(if (pending) "Далее" else "Готово", true) {
                s.adapter = adapter
                if (adapter == "auto") Repo.autoBtPause.reset()
                s.gearbox = gearbox
                s.setupDone = true
                s.inchesAsked = true
                if (pending) step = 2 else onDone()
            }
        } }
    }
}

/**
 * The diagonal: the pixels don't tell it, 1024×600 comes in 7" and in 10.1" alike, and all sizes of text and buttons
 * go by it. Not told, they are those of a 10.1".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ScreenInchesChooser(onPicked: () -> Unit = {}) {
    val inches by Repo.screenInches.collectAsState()
    SettingTitle("Размер экрана")
    SettingHint("Подбирает размер текста и кнопок под диагональ")
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0f to "Не знаю", 7f to "7\"", 8f to "8\"", 9f to "9\"", 10.1f to "10\"", 11f to "11\"", 12.3f to "12\"", 13f to "13\"").forEach { (v, l) ->
            Chip(l, inches == v, { Repo.settings.screenInches = v; onPicked() })
        }
    }
}

/** Paired Bluetooth devices to pick the OBD adapter from (pairing itself is done in the phone's settings). */
@OptIn(ExperimentalLayoutApi::class)
@android.annotation.SuppressLint("MissingPermission")
@Composable
private fun BluetoothPicker() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val s = Repo.settings
    fun granted() = android.os.Build.VERSION.SDK_INT < 31 ||
        ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED
    var ok by remember { mutableStateOf(granted()) }
    var chosen by remember { mutableStateOf(s.btAddress) }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { ok = it }
    if (!ok) {
        ActionButton("Разрешить Bluetooth", true) { ask.launch(android.Manifest.permission.BLUETOOTH_CONNECT) }
        return
    }
    val bt = (ctx.getSystemService(android.content.Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager).adapter
    val devices = runCatching { bt?.bondedDevices?.toList() }.getOrNull().orEmpty()
        .sortedByDescending { d -> listOf("OBD", "ELM", "V-LINK", "VLINK", "KONNWEI", "VGATE").any { (d.name ?: "").uppercase().contains(it) } }
    if (bt == null) { T("На устройстве нет Bluetooth", 12.sp, C.Orange); return }
    if (!bt.isEnabled) T("Bluetooth выключен", 12.sp, C.Orange)
    if (devices.isEmpty()) {
        SettingHint("Нет сопряжённых устройств. Сопрягите адаптер в настройках Bluetooth телефона (PIN обычно 1234 или 0000).")
        return
    }
    T("Адаптер", 13.sp, C.Sub)
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        devices.forEach { d ->
            Chip(d.name ?: d.address, chosen == d.address, {
                chosen = d.address; s.btAddress = d.address; s.btName = d.name ?: d.address
                Repo.autoBtPause.reset()
            })
        }
    }
}

/** Hue / saturation / brightness sliders with a preview; [onChange] follows the sliders, [onApply] gets 0xRRGGBB. */
@Composable
fun ColourPicker(start: Int, onChange: ((Int) -> Unit)? = null, onApply: (Int) -> Unit) {
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(start or 0xFF000000.toInt(), it) } }
    var h by remember { mutableStateOf(hsv[0]) }
    var sat by remember { mutableStateOf(hsv[1]) }
    var v by remember { mutableStateOf(hsv[2]) }
    val rgb = android.graphics.Color.HSVToColor(floatArrayOf(h, sat, v))
    if (onChange != null) androidx.compose.runtime.LaunchedEffect(rgb) { onChange(rgb) }
    val sliderColors = androidx.compose.material3.SliderDefaults.colors(
        thumbColor = Color.White, activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent,
    )
    @Composable
    fun Track(brush: androidx.compose.ui.graphics.Brush, value: Float, range: ClosedFloatingPointRange<Float>, set: (Float) -> Unit) {
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(brush))
            androidx.compose.material3.Slider(value, set, valueRange = range, colors = sliderColors)
        }
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.CardHi).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        T("Оттенок", 12.sp, C.Sub)
        Track(androidx.compose.ui.graphics.Brush.horizontalGradient(
            (0..6).map { Color(android.graphics.Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f))) }), h, 0f..360f) { h = it }
        T("Насыщенность", 12.sp, C.Sub)
        Track(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(
            Color(android.graphics.Color.HSVToColor(floatArrayOf(h, 0f, v))), Color(android.graphics.Color.HSVToColor(floatArrayOf(h, 1f, v))))),
            sat, 0f..1f) { sat = it }
        T("Яркость", 12.sp, C.Sub)
        Track(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(
            Color.Black, Color(android.graphics.Color.HSVToColor(floatArrayOf(h, sat, 1f))))), v, 0f..1f) { v = it }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(Color(rgb)).border(1.dp, C.Border, RoundedCornerShape(10.dp)))
            Spacer(Modifier.width(12.dp))
            T("#%06X".format(rgb and 0xFFFFFF), 14.sp, modifier = Modifier.weight(1f))
            ActionButton("Применить", true) { onApply(rgb) }
        }
    }
}

@Composable
private fun InfoLine(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        T(k, 13.sp, C.Sub, modifier = Modifier.width(roomFor(180.dp, 13f)))
        Spacer(Modifier.width(8.dp))
        T(v, 13.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
internal fun TextBox(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true,
        label = { FieldLabel(label) },
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = C.Text, unfocusedTextColor = C.Text,
            focusedBorderColor = C.Purple, unfocusedBorderColor = C.Border,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The size of an EJ whose ECU tells none: a tap on the chosen one takes it back. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun EngineSizeRow() {
    val s = Repo.settings
    Spacer(Modifier.height(10.dp))
    SettingTitle("Объём двигателя")
    SettingHint("ЭБУ его не сообщил, выберите свой. По нему считаются наполнение (VE) и нормы на холостых, если ЭБУ отдаёт нужные датчики.")
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        kg.forester.sg.ssm.EngineId.SIZES.forEach { l -> Chip("%.1f л".format(l), s.engineLitres == l, { s.engineLitres = if (s.engineLitres == l) 0f else l }) }
    }
}

/** The engine size for the fuel count by MAP, saved as typed; empty = by the ECU (a Subaru) or 2.0 l. */
@Composable
private fun EngineLitresField() {
    val s = Repo.settings
    var text by remember { mutableStateOf(s.engineLitres.takeIf { it > 0f }?.let { "%.1f".format(it) } ?: "") }
    Spacer(Modifier.height(10.dp))
    TextBox("Объём двигателя, л (для расхода по MAP)", text) { t ->
        text = t.filter { it.isDigit() || it == '.' || it == ',' }.take(4)
        s.engineLitres = text.replace(',', '.').toFloatOrNull()?.takeIf { it in kg.forester.sg.service.FuelCalc.LITRES_RANGE } ?: 0f
    }
    SettingHint("Нужен, когда ЭБУ не отдаёт ни MAF, ни время впрыска. Пусто: по ЭБУ или 2,0 л.")
}
