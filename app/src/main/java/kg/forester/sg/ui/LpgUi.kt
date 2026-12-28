package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Cylinder
import com.composables.icons.lucide.Lucide
import kg.forester.sg.data.DistanceUnits
import kg.forester.sg.data.FuelBoard
import kg.forester.sg.data.LPG_CARD
import kg.forester.sg.data.Repo
import kg.forester.sg.service.FuelInput
import kg.forester.sg.service.FuelMode
import kg.forester.sg.service.LpgCalc
import kg.forester.sg.service.LpgNow
import kg.forester.sg.service.LpgOverride
import kg.forester.sg.service.RefillBook

/** The gas side now: from the trip tracker while it runs, else from the settings' counters (no car yet). */
@Composable
private fun rememberLpgNow(): LpgNow {
    val ts by Repo.trip.collectAsState()
    val version by Repo.dataVersion.collectAsState()
    val choice by Repo.lpgVersion.collectAsState()
    val counted = remember(version, choice) {
        val s = Repo.settings
        val left = LpgCalc.left(s.lpgAtRefillL, s.lpgUsedSinceRefillL)
        LpgNow(
            override = s.lpgOverride, methane = s.lpgMethane, leftL = left, usableL = LpgCalc.usable(s.lpgTankL, s.lpgFillPct),
            empty = left != null && left <= 0.0, switchC = s.lpgSwitchC,
        )
    }
    // the driver's choice as set this moment: the tracker's copy is a sample late, and stale without a car
    return ts.lpg?.let { if (it.override == counted.override) it else it.copy(override = counted.override) } ?: counted
}

/** The header has the gas mark: on gas, or warming up to it. Changes only when that does, not with every reading. */
@Composable
fun rememberLpgBadge(): Boolean {
    val trip = Repo.trip.collectAsState()
    val shown by remember { derivedStateOf { trip.value.lpg?.let { LpgCalc.badge(it) } != null } }
    return shown
}

/**
 * The mark in the header: a blue dot and «ГАЗ» on gas; warming up, a ring with the seconds left (or «ОЖ» while the
 * coolant is cold). A tap opens the choice «Авто / Всегда бензин / Всегда газ».
 */
@Composable
fun LpgBadge(modifier: Modifier = Modifier) {
    val trip = Repo.trip.collectAsState()
    val badge by remember { derivedStateOf { trip.value.lpg?.let { LpgCalc.badge(it) } } }
    val (gas, text) = badge ?: return
    var open by remember { mutableStateOf(false) }
    Row(
        modifier.heightIn(min = LocalMinTap.current).clip(RoundedCornerShape(10.dp)).tapClickable { open = true }.padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(10.dp).clip(CircleShape)
                .then(if (gas) Modifier.background(C.Blue) else Modifier.border(2.dp, C.Blue.copy(alpha = 0.7f), CircleShape)),
        )
        Spacer(Modifier.width(6.dp))
        T(text, LocalCar.current.secondary, if (gas) C.Blue else C.Sub, FontWeight.Bold, maxLines = 1)
    }
    if (open) LpgModeDialog { open = false }
}

/** «Авто / Всегда бензин / Всегда газ», with what the app counts now. */
@Composable
fun LpgModeDialog(onClose: () -> Unit) {
    val l = rememberLpgNow()
    val s = Repo.settings
    val choice by Repo.lpgVersion.collectAsState()
    val now = remember(choice) { s.lpgOverride }
    CarSheet(onClose, 560.dp, scroll = true) {
        T("ГБО: на чём едем", 20.sp, weight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        T(LpgCalc.status(l, s.lpgMinRpm), 15.sp, if (l.mode == FuelMode.GAS) C.Blue else C.Sub)
        Spacer(Modifier.height(12.dp))
        listOf(
            LpgOverride.AUTO to ("Авто" to "Газ после прогрева: ОЖ от ${s.lpgSwitchC} °C" + (if (s.lpgDelayS > 0) ", через ${s.lpgDelayS} с после запуска" else "") +
                (if (s.lpgMinRpm > 0) ", при оборотах от ${s.lpgMinRpm}" else "") + if (s.lpgPetrolRpm > 0) ". Снова бензин от ${s.lpgPetrolRpm} об/мин" else ""),
            LpgOverride.PETROL to ("Всегда бензин" to "Газ не считается: баллон пуст или ГБО выключено кнопкой"),
            LpgOverride.GAS to ("Всегда газ" to "Весь расход считается газом сразу после запуска"),
        ).forEach { (o, texts) ->
            val on = o == now
            Column(
                Modifier.fillMaxWidth().heightIn(min = LocalMinTap.current).clip(RoundedCornerShape(12.dp))
                    .background(if (on) C.activeFill(C.Blue.copy(alpha = 0.18f)) else C.idleFill(C.Hair.copy(alpha = 0.06f)))
                    .border(1.dp, if (on) C.activeEdge(C.Blue) else C.idleEdge(C.Border), RoundedCornerShape(12.dp))
                    .tapClickable { s.lpgOverride = o }.padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                T(texts.first, 17.sp, if (on) C.activeText(C.Text) else C.Text, FontWeight.SemiBold)
                T(texts.second, 13.sp, C.Sub)
            }
            Spacer(Modifier.height(8.dp))
        }
        Spacer(Modifier.height(4.dp))
        ActionButton("Готово", true, onClick = onClose)
    }
}

/**
 * The gas card («ГБО: газ»): what the car runs on, the gas left by the count and how far it goes, the gas average,
 * and the trip on gas with its cost and what it saved against petrol, as many lines as the card has room for.
 */
@Composable
fun LpgCard(modifier: Modifier) {
    val on by Repo.lpgOn.collectAsState()
    val ts by Repo.trip.collectAsState()
    val l = rememberLpgNow()
    val car = LocalCar.current
    val s = Repo.settings
    var dialog by remember { mutableStateOf(false) }
    val u = if (l.methane) "м³" else "л"
    Panel(modifier, padding = 12.dp) {
        FuelTitle(Lucide.Cylinder, "ГБО: газ", "Газ", info = "ГБО: газ") {
            if (on) TapTarget({ dialog = true }) {
                Box(Modifier.clip(RoundedCornerShape(8.dp)).background(C.CardHi).padding(horizontal = 10.dp, vertical = 3.dp)) {
                    T(when (l.override) { LpgOverride.AUTO -> "Авто"; LpgOverride.PETROL -> "Бензин"; LpgOverride.GAS -> "Газ" }, 13.sp, C.Sub, maxLines = 1)
                }
            }
        }
        if (!on) {
            Spacer(Modifier.height(6.dp))
            T("ГБО выключено: включите его в «Настройки → Машина и адаптер → ГБО (газ)» или уберите виджет", car.secondary, C.Sub, maxLines = 4)
            return@Panel
        }
        Spacer(Modifier.height(6.dp))
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val size = if (car.label.asDp() * 1.4f * 5 <= maxHeight) car.label else car.secondary
            WhileTheyFit(Modifier.fillMaxSize(), gap = 6.dp) {
                // what the car runs on, a tap to change it
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).tapClickable { dialog = true }, verticalAlignment = Alignment.CenterVertically) {
                    val gas = l.mode == FuelMode.GAS
                    Box(
                        Modifier.size(12.dp).clip(CircleShape)
                            .then(if (gas) Modifier.background(C.Blue) else Modifier.border(2.dp, if (l.mode == FuelMode.WAITING) C.Blue else C.Border, CircleShape)),
                    )
                    Spacer(Modifier.width(8.dp))
                    FitText(LpgCalc.status(l, s.lpgMinRpm), size, Modifier.weight(1f), if (gas) C.Blue else if (l.empty) C.Orange else C.Text, FontWeight.SemiBold)
                }
                if (l.leftL == null) {
                    T("Остаток газа не известен: отметьте заправку газа «до полного» или впишите остаток в настройках ГБО", car.secondary, C.Sub, maxLines = 3)
                } else Column {
                    StatLine("В баллоне", fmt(l.leftL, if (l.leftL < 10) 1 else 0), u, "В баллоне", "Газ в баллоне", size)
                    if (l.usableL > 0) {
                        val frac = (l.leftL / l.usableL).toFloat()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ProgressBar(frac, SolidColor(C.Blue), Modifier.weight(1f), 6.dp)
                            Spacer(Modifier.width(8.dp))
                            T("${(frac.coerceIn(0f, 1f) * 100).toInt()}%", car.secondary, C.Sub, maxLines = 1)
                        }
                    }
                }
                if (l.rangeKm != null) StatLine("Запас хода на газу", about(fmt(DistanceUnits.distance(l.rangeKm), 0)), DistanceUnits.distanceUnit, "Запас хода на газу", "Запас хода на газу", size)
                StatLine(
                    "Средний расход газа", fmt(l.avgPer100?.let { Metrics.gasPer100Shown(it, l.methane) }), Metrics.gasPer100Unit(l.methane, long = true),
                    "Средний расход газа", "Средний расход газа", size, Metrics.gasPer100Unit(l.methane),
                )
                val trip = ts.trip
                if (trip != null) {
                    StatLine("На газу за поездку", fmt(DistanceUnits.distance(trip.gasKm)), DistanceUnits.distanceUnit, "На газу за поездку", "На газу за поездку", size)
                    StatLine("Газа за поездку", fmt(trip.gasL), u, "Газа за поездку", "Газа за поездку", size)
                    if (s.lpgPrice > 0) {
                        StatLine("Газ за поездку", fmt(trip.gasL * s.lpgPrice, 0), s.currency, "Стоимость газа", "Стоимость газа", size)
                        if (s.pricePerL > 0) StatLine("Экономия", fmt(LpgCalc.saved(trip.gasEqL, trip.gasL, s.pricePerL, s.lpgPrice), 0), s.currency, "Экономия на газу", "Экономия на газу", size)
                    } else T("Впишите цену газа в настройках ГБО: будут стоимость и экономия", car.secondary, C.Sub, maxLines = 2)
                }
            }
        }
    }
    if (dialog) LpgModeDialog { dialog = false }
}

/** «Машина и адаптер → ГБО (газ)»: the switch, the gas, when the gas ECU switches, the tank, the price, the coefficient. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LpgSettings() {
    val s = Repo.settings
    val on by Repo.lpgOn.collectAsState()
    SwitchRow(
        "Газобаллонное оборудование", "Учитывать газ отдельно от бензина: пока машина на газу, бензин в баке не убывает. " +
            "Когда ГБО переключается на газ, приложение угадывает по прогреву, времени после запуска и оборотам",
        on,
    ) { v ->
        s.lpgEnabled = v
        // a fuel screen laid out by the driver gets the gas card at its end; a factory one picks it by itself
        val saved = Repo.boardFlow(FuelBoard.key).value
        if (v && saved.isNotBlank() && !FuelBoard.isFree(saved) && FuelBoard.parse(saved).none { it.id == LPG_CARD && it.on }) FuelEdit.add(LPG_CARD)
    }
    if (!on) return
    // what was typed waits until «Сохранить», also when the tab is left (uxfix #9); the rest is read from the settings
    val d = rememberDraft("lpg", "ГБО: изменения не сохранены. Они ждут в «Машина и адаптер», нажмите там «Сохранить»")
    val savedMethane = if (s.lpgMethane) "1" else "0"
    val methane = d.value("methane", savedMethane) == "1"
    val savedSwitchC = s.lpgSwitchC.toString()
    val savedDelay = s.lpgDelayS.toString()
    val savedRpm = s.lpgMinRpm.toString()
    val savedBack = s.lpgPetrolRpm.toString()
    val savedTank = s.lpgTankL.takeIf { it > 0 }?.let { fmt(it, 0) } ?: ""
    val savedFill = s.lpgFillPct.toString()
    val kShown = fmt(s.lpgK, 3)
    val savedPrice = s.lpgPrice.takeIf { it > 0 }?.let { fmt(it, 2) } ?: ""
    val switchC = d.value("switchC", savedSwitchC)
    val delay = d.value("delay", savedDelay)
    val rpm = d.value("rpm", savedRpm)
    val back = d.value("back", savedBack)
    val tank = d.value("tank", savedTank)
    val fill = d.value("fill", savedFill)
    val k = d.value("k", kShown)
    val price = d.value("price", savedPrice)
    val left = d.value("left", "")
    var note by remember { mutableStateOf("" to false) }
    val choice by Repo.lpgVersion.collectAsState()
    val mode = remember(choice) { s.lpgOverride }
    val u = if (methane) "м³" else "л"
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(false to "Пропан-бутан, литры", true to "Метан, м³").forEach { (m, label) ->
                Chip(label, methane == m, {
                    if (methane != m) {
                        // the other gas: its own coefficient and filling, the old ones mean nothing for it
                        d.set("methane", if (m) "1" else "0", savedMethane)
                        d.set("k", fmt(LpgCalc.defaultK(m), 3), kShown)
                        d.set("fill", LpgCalc.defaultFill(m).toString(), savedFill)
                    }
                })
            }
        }
        T("Режим", 13.sp, C.Sub)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(LpgOverride.AUTO to "Авто", LpgOverride.PETROL to "Всегда бензин", LpgOverride.GAS to "Всегда газ").forEach { (o, label) ->
                Chip(label, mode == o, { s.lpgOverride = o })
            }
        }
        Field("Температура ОЖ для перехода на газ, °C", switchC) { t -> d.set("switchC", t.filter { it.isDigit() }.take(3), savedSwitchC) }
        val byTemp = delay.trim() == "0" && rpm.trim() == "0"
        T("Газ включается", 13.sp, C.Sub)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("Только по температуре", byTemp, { d.set("delay", "0", savedDelay); d.set("rpm", "0", savedRpm) })
            Chip("Ещё по времени и оборотам", !byTemp, {
                if (byTemp) { d.set("delay", LpgCalc.DELAY_S.toString(), savedDelay); d.set("rpm", LpgCalc.MIN_RPM.toString(), savedRpm) }
            })
        }
        if (!byTemp) Field("Задержка после запуска, с (0 — без задержки)", delay) { t -> d.set("delay", t.filter { it.isDigit() }.take(3), savedDelay) }
        if (!byTemp) Field("Обороты для перехода, об/мин (0 — любые)", rpm) { t -> d.set("rpm", t.filter { it.isDigit() }.take(4), savedRpm) }
        SettingHint("Как в настройках блока ГБО: обычно 30–40 °C, 30–90 с и переход при наборе оборотов. На холостых после перехода газ остаётся")
        Field("Обороты возврата на бензин, об/мин (0 — всегда на газу)", back) { t -> d.set("back", t.filter { it.isDigit() }.take(4), savedBack) }
        SettingHint("Если ваш блок ГБО на высоких оборотах сам переходит на бензин, впишите, с каких: выше них расход считается бензином, а когда обороты упадут, снова газом")
        Field(if (methane) "Газа в полных баллонах, м³" else "Объём баллона по шильдику, л", tank) { d.set("tank", it, savedTank) }
        Field("Заправка до, % объёма", fill) { t -> d.set("fill", t.filter { it.isDigit() }.take(3), savedFill) }
        if (!methane) SettingHint("Мультиклапан пропанового баллона отсекает заправку на 80 % объёма: баллон 60 л берёт около 48 л газа")
        Field(if (methane) "Коэффициент газа: м³ на 1 л бензина" else "Коэффициент газа: л газа на 1 л бензина", k) { d.set("k", it, kShown) }
        SettingHint("Пропан обычно 1,15–1,25, метан около 1,0. Уточняется сам по двум заправкам газа «до отсечки», как бензиновый по полным бакам")
        Field("Цена газа за ${if (methane) "м³" else "литр"}, ${s.currency}", price) { d.set("price", it, savedPrice) }
        Field("Сейчас в баллоне, $u (если знаете)", left) { d.set("left", it, "") }
    }
    Spacer(Modifier.height(14.dp))
    ActionButton("Сохранить", true) {
        val f = FuelInput.lpgForm(switchC, delay, rpm, tank, fill, k, kShown, price, left, methane, back)
        if (f.errors.isNotEmpty()) {
            note = ("Не сохранено:\n" + f.errors.joinToString("\n")) to true
            return@ActionButton
        }
        s.lpgMethane = methane
        f.switchC?.let { s.lpgSwitchC = it }
        f.delayS?.let { s.lpgDelayS = it }
        f.minRpm?.let { s.lpgMinRpm = it }
        f.petrolRpm?.let { s.lpgPetrolRpm = it }
        s.lpgTankL = f.tank ?: 0.0
        f.fillPct?.let { s.lpgFillPct = it }
        f.k?.let { s.lpgK = it; s.lpgOddK = 0.0 }
        s.lpgPrice = f.price ?: 0.0
        f.left?.let { v ->
            // what the tracker counted up to now goes first, then the level starts from what the driver says
            RefillBook.flush?.invoke()
            synchronized(RefillBook.lock) { s.lpgAtRefillL = v; s.lpgUsedSinceRefillL = 0.0 }
        }
        d.saved()
        Repo.touch()
        note = "Сохранено" to false
    }
    UnsavedNote(d)
    if (note.first.isNotEmpty() && !(d.dirty && !note.second)) {
        Spacer(Modifier.height(8.dp))
        T(note.first, 13.sp, if (note.second) C.Red else C.Green)
    }
}
