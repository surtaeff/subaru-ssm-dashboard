package kg.forester.sg.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.graphics.vector.ImageVector
import com.composables.icons.lucide.*
import kg.forester.sg.data.shownKmh
import kg.forester.sg.data.Derived
import kg.forester.sg.data.DistanceUnits
import kg.forester.sg.data.IamScale
import kg.forester.sg.data.Mixture
import kg.forester.sg.service.RulesHost
import kg.forester.sg.data.Scales
import kg.forester.sg.data.SensorBox
import kg.forester.sg.data.GpsFix
import kg.forester.sg.data.Repo
import kg.forester.sg.data.lhNow
import kg.forester.sg.data.TripState
import kg.forester.sg.service.GuardState
import kg.forester.sg.service.TcuAge
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.RrParam
import kg.forester.sg.ssm.TcuSnapshot

/** Everything a value is computed from, one frame's worth. */
class MetricCtx(
    val e: EcuSnapshot,
    val t: TcuSnapshot?,
    val trip: TripState,
    val gps: GpsFix?,
    val guard: GuardState,
    val rr: Map<String, Double>,
    /** SensorBox values by input ("A0", "TC0"). */
    val box: Map<String, kg.forester.sg.data.BoxReading> = emptyMap(),
    val wideband: kg.forester.sg.data.WidebandState = kg.forester.sg.data.WidebandState(),
    val elapsedMs: Long = 0,
    /** The car's values are the last ones and not of now ([Repo.stale]): a screen outside the app is drawn dimmed. */
    val stale: Boolean = false,
) {
    /** The transmission's values that change by the second, null once its read is not of now ([TcuAge]). */
    val fast: TcuSnapshot? get() = TcuAge.fast(t, e)
    /**
     * [o] is made of the very same values and is less than [maxMs] later: a picture of this one is still right. The flows
     * keep the object they have when an equal one comes, so to compare the objects is enough.
     */
    fun sameAs(o: MetricCtx, maxMs: Long) = o.elapsedMs - elapsedMs in 0 until maxMs && e === o.e && t === o.t && trip === o.trip &&
        gps === o.gps && guard === o.guard && rr === o.rr && box === o.box && wideband === o.wideband && stale == o.stale
}

/**
 * One value the app can show anywhere: a home card, the bottom bar. [id] is shared with the home cards and the
 * trip min/max, so a value keeps its range wherever it is shown. Scale [min]…[max] is for bars and needles.
 */
class Indicator(
    val id: String,
    title: String,
    short: String,
    val icon: ImageVector,
    unit: String,
    format: String,
    min: Float,
    max: Float,
    val group: String,
    warnAbove: Float? = null,
    warnBelow: Float? = null,
    /** Too far from zero either way (the A/F corrections). */
    val warnAbs: Float? = null,
    /** Scale top that can change at run time (boost), instead of the fixed max. */
    private val maxNow: (() -> Float)? = null,
    /** A mark after the title while the value is only worked out, not measured (the oil without a sensor: " ≈"). */
    private val markNow: (() -> String)? = null,
    /** Warning level that can change at run time (this engine's redline), instead of the fixed one; null = the fixed one. */
    private val warnNow: (() -> Float?)? = null,
    /** Speed, distance or consumption: [source] gives it in metric, everything here says it in the driver's unit. */
    val kind: DistanceUnits.Kind? = null,
    /** A unit that can change at run time (gas: litres of propane or m³ of methane), instead of the fixed one. */
    private val unitNow: (() -> String)? = null,
    /**
     * The mixture: [source] gives AFR, and with «Смесь: λ» chosen ([Mixture]) the value, its scale, lines, format and
     * names are lambda. Kept in AFR like everything kept (the trip's min and max, the log).
     */
    val mixture: Boolean = false,
    /** The IAM: [source] gives a share of 1, the driver may see it out of 16 ([IamScale]). */
    private val iam: Boolean = false,
    /** A real λ to show in lambda mode instead of AFR / 14.7 (a wideband controller's own, whatever its stoichiometry). */
    private val lambdaSource: ((MetricCtx) -> Float?)? = null,
    /** The value is the last one read and may have changed since: drawn dimmed (the gear between two reads). */
    val old: ((MetricCtx) -> Boolean)? = null,
    /** The name and the short name that can change at run time (which side the AVCS is), instead of the fixed ones; null = the fixed. */
    private val namesNow: (() -> Pair<String, String>?)? = null,
    private val source: (MetricCtx) -> Float?,
) {
    private val lambdaNow get() = mixture && Mixture.lambda
    val read: (MetricCtx) -> Float? = when {
        kind != null -> { c -> source(c)?.let { DistanceUnits.shown(kind, it) } }
        mixture -> { c -> if (!Mixture.lambda) source(c) else lambdaSource?.invoke(c) ?: Mixture.shown(source(c)) }
        iam -> { c -> source(c)?.let(IamScale::shown) }
        else -> source
    }
    val unit: String get() = kind?.let { if (it == DistanceUnits.Kind.PRESSURE) DistanceUnits.unitShown(fixedUnit) else DistanceUnits.unit(it) } ?: unitNow?.invoke() ?: if (iam) IamScale.unit else if (mixture) Mixture.unit(fixedUnit) else fixedUnit
    val warnBelow: Float? get() = fixedBelow?.let { b -> kind?.let { DistanceUnits.shown(it, b) } ?: if (iam) IamScale.shown(b) else if (lambdaNow) Mixture.shown(b) else b }
    private val fixedUnit = unit
    private val fixedBelow = warnBelow
    private val fixedTitle = title
    private val fixedShort = short
    private val fixedFormat = format
    private val fixedMin = min
    /** The name without [mark]: for what keeps it (a list of the cards made once, a menu). */
    val name: String get() = namesNow?.invoke()?.first ?: if (kind != null) DistanceUnits.label(fixedTitle) else if (mixture) Mixture.label(fixedTitle) else fixedTitle
    /** What is to be said of the value now (see [markNow]), or "". */
    val mark: String get() = markNow?.invoke() ?: ""
    val title: String get() = name + mark
    val short: String get() = (namesNow?.invoke()?.second ?: if (mixture) Mixture.label(fixedShort) else fixedShort) + mark
    val format: String get() = if (iam) IamScale.format else if (mixture) Mixture.format(fixedFormat) else DistanceUnits.format(kind, fixedFormat)
    private val pressure = kind == DistanceUnits.Kind.PRESSURE
    val min: Float get() = if (pressure) DistanceUnits.pressure(fixedMin) else if (lambdaNow) Mixture.shown(fixedMin) else fixedMin
    private val fixedMax = max
    val max: Float get() = maxNow?.invoke()?.let { if (pressure) DistanceUnits.pressure(it) else it } ?: kind?.let { DistanceUnits.top(it, fixedMax) } ?: if (iam) IamScale.shown(fixedMax) else if (lambdaNow) Mixture.shown(fixedMax) else fixedMax
    private val fixedWarn = warnAbove
    val warnAbove: Float? get() = warnNow?.invoke() ?: fixedWarn?.let { if (pressure) DistanceUnits.pressure(it) else if (lambdaNow) Mixture.shown(it) else it }
    /** The driver's own alarm on this value with its line as the value is shown now (the mixture in AFR or in λ). */
    fun alarmNow(a: kg.forester.sg.data.CustomAlarm) = if (mixture) kg.forester.sg.data.CustomAlarms.inMixture(a, unit) else a
    fun text(v: Float?) = v?.takeIf { !it.isNaN() }?.let { format.format(it) } ?: "—"
    fun warn(v: Float?) = WarnRule(warnAbove, warnBelow, warnAbs).hits(v)
    val warnRule: WarnRule get() = WarnRule(warnAbove, warnBelow, warnAbs)
}

/**
 * The catalogue of values: everything on the «Лог → Текущие значения» list, the transmission, trip and GPS, plus
 * any parameter ticked on «Датчики» (id "rr:<RomRaider id>") and the user's own ECU addresses.
 */
/** After the oil's name while it is an estimate, not a sensor's reading (uxfix #16): «Масло, оценка». */
const val OIL_ESTIMATE_MARK = ", оценка"
/** After the name of a figure that is only near: the range, the fuel counted since the refill (not the sender's), the altitude by the barometer. */
const val ABOUT_MARK = " ≈"

/** The altitude by the engine's barometer alone, m: its step is 1 kPa (85 m) and the weather moves it as much, so in fifties. */
fun altitudeByPressure(kpa: Float): Float =
    (Math.round((44330.0 * (1 - Math.pow(kpa / 101.325, 0.1903))) / 50) * 50).toFloat()

/** The level is known as a part of the tank only, not in litres. */
private val fuelInPercent: Boolean get() = Repo.trip.value.let { it.fuelLeftL == null && it.fuelShare != null }

object Metrics {
    val builtIn: List<Indicator> = listOf(
        // engine
        Indicator("rpm", "Обороты", "Обороты", Lucide.Gauge, "об/мин", "%.0f", 0f, 7000f, "Двигатель", warnAbove = 6000f,
            maxNow = { Repo.engineProfile.value.rpmTop }, warnNow = { Repo.engineProfile.value.rpmRedFrom }) { it.e.rpm?.toFloat() },
        Indicator("speed", "Скорость", "Скорость", Lucide.Car, "км/ч", "%.0f", 0f, 200f, "Двигатель", kind = DistanceUnits.Kind.SPEED) { it.e.shownKmh?.toFloat() },
        Indicator("coolant", "Темп. ОЖ", "Темп. ОЖ", Lucide.Thermometer, "°C", "%.0f", 40f, 110f, "Двигатель", warnAbove = Warn.of("coolant").above) { it.e.coolantC?.toFloat() },
        Indicator("intake", "Темп. впуска", "Впуск", Lucide.ThermometerSnowflake, "°C", "%.0f", -20f, 70f, "Двигатель", warnAbove = Warn.of("intake").above) { it.e.intakeC?.toFloat() },
        // without an oil sensor (the EJ has none) the number is the guard's estimate from the coolant and load: the name says
        // so in words (uxfix #16: a lone "≈" in the header went unnoticed)
        Indicator("oil", "Темп. масла", "Масло", Lucide.Droplet, "°C", "%.0f", 0f, 140f, "Двигатель", warnAbove = 125f,
            markNow = { Repo.guard.value.let { g -> if (g.oilC != null && g.oilEstimated) OIL_ESTIMATE_MARK else "" } }) { it.guard.oilC },
        Indicator("battery", "Напряжение", "Напряжение", Lucide.BatteryCharging, "В", "%.1f", 10f, 15f, "Двигатель", warnBelow = Warn.of("battery").below) { it.e.batteryV },
        Indicator("throttle", "Дроссель", "Дроссель", Lucide.Disc, "%", "%.0f", 0f, 100f, "Двигатель") { it.e.throttlePct },
        Indicator("pedal", "Педаль газа", "Педаль", Lucide.ChevronsUp, "%", "%.0f", 0f, 100f, "Двигатель") { it.e.pedalPct },
        Indicator("load", "Нагрузка", "Нагрузка", Lucide.Weight, "г/об", "%.2f", 0f, 2.5f, "Двигатель", maxNow = { Scales.load.top.value }) { it.e.loadGRev },
        // by the air flow, with the driver's factor: near only, and the names say so
        Indicator("airHp", "Мощность", "Мощность", Lucide.Zap, "л.с.", "%.0f", 0f, 200f, "Двигатель", markNow = { ABOUT_MARK },
            maxNow = { Scales.maf.top.value * kg.forester.sg.data.AirPower.factor }) { kg.forester.sg.data.AirPower.hp(it.e) },
        Indicator("airNm", "Момент", "Момент", Lucide.RotateCw, "Н·м", "%.0f", 0f, 500f, "Двигатель", markNow = { ABOUT_MARK }) { kg.forester.sg.data.AirPower.nm(it.e) },
        Indicator("avcs", "AVCS", "AVCS", Lucide.Timer, "°", "%.0f", -10f, 50f, "Двигатель",
            // the settings aren't loaded in the tests
            namesNow = { avcsNames(runCatching { Repo.settings.avcsBoth }.getOrDefault(false)) }) { it.e.avcsDeg },
        Indicator("alt", "Генератор", "Генератор", Lucide.Activity, "%", "%.0f", 0f, 100f, "Двигатель") { it.e.altDutyPct },
        // fuel
        Indicator("maf", "MAF", "MAF", Lucide.Wind, "г/с", "%.1f", 0f, 150f, "Топливо", maxNow = { Scales.maf.top.value }) { it.e.mafGs },
        Indicator("inj", "Впрыск", "Впрыск", Lucide.Syringe, "мс", "%.2f", 0f, 20f, "Топливо") { it.e.injPwMs },
        Indicator("injDuty", "Загрузка форсунок", "Форсунки", Lucide.Percent, "%", "%.0f", 0f, 100f, "Топливо", warnAbove = 85f) { it.e.injDutyPct },
        Indicator("afr", "AFR", "AFR", Lucide.Flame, "", "%.1f", 10f, 20f, "Топливо", mixture = true) { it.e.afr },
        Indicator("wideband_afr", "AFR ШДК (USB)", "AFR ШДК", Lucide.Flame, "", "%.2f", 7f, 23f, "ШДК USB", mixture = true,
            lambdaSource = { it.wideband.lambda(it.elapsedMs) }) { it.wideband.afr(it.elapsedMs) },
        Indicator("wideband_lambda", "λ ШДК (USB)", "λ ШДК", Lucide.Flame, "λ", "%.3f", 0.5f, 1.6f, "ШДК USB") { it.wideband.lambda(it.elapsedMs) },
        // on a turbo car the IAT is read before the intercooler, so the number is relative (compare runs, not engines)
        Indicator("ve", "Наполнение VE (расчётное)", "VE", Lucide.Wind, "%", "%.0f", 0f, 130f, "Топливо") { c ->
            // filtered: the raw ratio leaps on every pedal move and has no number on a lift-off (see VeFilter)
            kg.forester.sg.data.VeFilter.shared.at(c.e.timeMs, Derived.vePct(c.e.mafGs, c.e.rpm, c.e.intakeC, c.e.mapKpa, RulesHost.displacementNow()), c.e.rpm)
        },
        Indicator("afcorr", "Коррекция A/F", "Корр. A/F", Lucide.SlidersHorizontal, "%", "%+.1f", -25f, 25f, "Топливо", warnAbs = Warn.of("afcorr").abs) { it.e.afCorrPct },
        Indicator("aflearn", "Обучение A/F", "Обуч. A/F", Lucide.Brain, "%", "%+.1f", -25f, 25f, "Топливо", warnAbs = Warn.of("aflearn").abs) { it.e.afLearnPct },
        Indicator("fuel", "Расход, л/ч", "Расход", Lucide.Fuel, "л/ч", "%.1f", 0f, 40f, "Топливо") { it.trip.lhNow?.toFloat() },
        Indicator("per100", "Расход, л/100", "Расход", Lucide.Fuel, "л/100", "%.1f", 0f, 30f, "Топливо", kind = DistanceUnits.Kind.CONSUMPTION) { it.trip.instPer100?.toFloat() },
        Indicator("tripAvg", "Средний расход поездки", "Ср. расход", Lucide.ChartLine, "л/100", "%.1f", 0f, 30f, "Топливо", kind = DistanceUnits.Kind.CONSUMPTION) { c ->
            c.trip.trip?.takeIf { it.fuelKm > 1.0 }?.per100?.toFloat()
        },
        Indicator("tripFuel", "Топливо за поездку", "За поездку", Lucide.Droplets, "л", "%.1f", 0f, 20f, "Топливо") { it.trip.trip?.takeIf { t -> t.fuelKnown }?.fuelL?.toFloat() },
        // litres; percent where the car gives only that and nobody gave its tank's size (see Settings.tankL)
        Indicator("fuelLeft", "Топливо в баке", "В баке", Lucide.Fuel, "л", "%.0f", 0f, 60f, "Топливо",
            maxNow = { if (fuelInPercent) 100f else 60f }, unitNow = { if (fuelInPercent) "%" else "л" },
            markNow = { if (Repo.trip.value.let { it.fuelLeftL != null && !it.fuelFromSensor }) ABOUT_MARK else "" }) { c ->
            c.trip.fuelLeftL?.toFloat() ?: c.trip.fuelShare?.let { it * 100 }
        },
        Indicator("range", "Запас хода", "Запас хода", Lucide.Fuel, "км", "%.0f", 0f, 800f, "Топливо", warnBelow = Warn.of("range").below, kind = DistanceUnits.Kind.DISTANCE, markNow = { ABOUT_MARK }) { it.trip.rangeKm?.toFloat() },
        // ignition and knock
        Indicator("timing", "УОЗ", "УОЗ", Lucide.Zap, "°", "%.1f", -10f, 50f, "Зажигание") { it.e.timingDeg },
        Indicator("knock", "Откат по детонации", "Детонация", Lucide.AudioWaveform, "°", "%.1f", -10f, 2f, "Зажигание", warnBelow = Warn.of("knock").below) { it.e.knockDeg },
        Indicator("iamV", "IAM", "IAM", Lucide.Scale, "", "%.2f", 0f, 1f, "Зажигание", warnBelow = 0.75f, iam = true) { it.guard.iam },
        Indicator("fbkc", "FBKC (откат)", "FBKC", Lucide.SquareActivity, "°", "%.1f", -8f, 0f, "Зажигание", warnBelow = Warn.of("fbkc").below) { it.guard.fbkc },
        Indicator("flkc", "FLKC (обучение)", "FLKC", Lucide.Waves, "°", "%.1f", -8f, 0f, "Зажигание", warnBelow = Warn.of("flkc").below) { it.guard.flkc },
        // boost
        Indicator("boost", "Наддув", "Наддув", Lucide.Fan, "бар", "%.2f", 0f, 1.2f, "Наддув", maxNow = { Scales.boost.top.value }) { it.e.boostBar },
        Indicator("gaugeKpa", "Наддув / разрежение", "Наддув", Lucide.CircleArrowUp, "кПа", "%.0f", -80f, 120f, "Наддув", maxNow = { Scales.boostKpa }, kind = DistanceUnits.Kind.PRESSURE) { it.e.gaugeKpa },
        Indicator("targetBoost", "Целевой наддув", "Цель", Lucide.Target, "кПа", "%.0f", 0f, 120f, "Наддув", maxNow = { Scales.boostKpa }, kind = DistanceUnits.Kind.PRESSURE) { it.guard.targetBoostKpa },
        // the target minus what the manifold has: positive = short of it (after the spool ±10 kPa is normal, Cobb)
        Indicator("boostErr", "Ошибка наддува (цель − факт)", "Ошибка надд.", Lucide.Crosshair, "кПа", "%+.0f", -40f, 40f, "Наддув", warnAbove = 15f, warnBelow = -20f, kind = DistanceUnits.Kind.PRESSURE) { c ->
            c.guard.targetBoostKpa?.let { t -> c.e.gaugeKpa?.takeIf { it > 0f }?.let { t - it } }
        },
        Indicator("map", "Абс. давление", "Абс. давл.", Lucide.Gauge, "кПа", "%.0f", 20f, 220f, "Наддув", maxNow = { 100f + Scales.boostKpa }, kind = DistanceUnits.Kind.PRESSURE) { it.e.mapKpa },
        Indicator("atm", "Атм. давление", "Атм.", Lucide.Cloudy, "кПа", "%.0f", 70f, 105f, "Наддув", kind = DistanceUnits.Kind.PRESSURE) { it.e.baroKpa },
        Indicator("wgdc", "Wastegate", "Wastegate", Lucide.Tornado, "%", "%.0f", 0f, 100f, "Наддув") { it.e.wastegatePct },
        // transmission
        Indicator("atf", "Темп. ATF", "ATF", Lucide.ThermometerSun, "°C", "%.0f", 0f, 130f, "АКПП", warnAbove = Warn.of("atf").above) { it.t?.atfC?.toFloat() },
        Indicator("gear", "Передача", "Передача", Lucide.Cog, "", "%.0f", 0f, 4f, "АКПП",
            maxNow = { kg.forester.sg.service.Gears.topSeen.toFloat() }, old = { TcuAge.gearOld(it.t, it.e) }) { c -> c.t?.gear?.also { g -> kg.forester.sg.service.Gears.sawGear(g) }; TcuAge.gearShown(c.t, c.e)?.toFloat() },
        Indicator("lockupPct", "Блокировка ГДТ", "Lock-up", Lucide.Lock, "%", "%.0f", 0f, 100f, "АКПП") { it.fast?.lockUpPct },
        Indicator("slip", "Проскальзывание ГДТ", "Проскальз.", Lucide.Percent, "%", "%.0f", 0f, 100f, "АКПП") { it.fast?.slipPct },
        Indicator("transfer", "Муфта полного привода", "AWD", Lucide.Waypoints, "%", "%.0f", 0f, 100f, "АКПП") { it.fast?.transferPct },
        // GPS
        Indicator("gps", "Скорость GPS", "GPS", Lucide.Satellite, "км/ч", "%.0f", 0f, 200f, "GPS", kind = DistanceUnits.Kind.SPEED) { it.gps?.speedKmh },
        // GPS; without it by the ECU's barometer, roughly
        Indicator("altitude", "Высота", "Высота", Lucide.Mountain, "м", "%.0f", 0f, 3000f, "GPS",
            markNow = { if (Repo.gps.value == null) ABOUT_MARK else "" }) { c ->
            c.gps?.altitudeM?.toFloat() ?: c.e.baroKpa?.let(::altitudeByPressure)
        },
    )

    /**
     * Values worked out from the extra sensors (SensorBox inputs or CAN channels with a role, see [Derived]): offered
     * only once the sensors they need are set up, still found by id for a card that already shows one.
     */
    private val derived: List<Pair<Indicator, List<String>>> = listOf(
        // the fuel pressure regulator holds the rail this much above the manifold: it should not change with boost
        Indicator("fuelDp", "Перепад давления топлива", "Перепад топл.", Lucide.Fuel, "бар", "%.2f", 0f, 5f, "Доп датчики") { c ->
            Derived.fuelDiffBar(SensorBox.roleBar("fuelP"), c.e.gaugeKpa)
        } to listOf("fuelP"),
        Indicator("icDrop", "Интеркулер: перепад", "Интеркулер", Lucide.ThermometerSnowflake, "°C", "%.0f", 0f, 60f, "Доп датчики") {
            Derived.intercoolerDropC(SensorBox.role("iatIn"), SensorBox.role("iatOut"))
        } to listOf("iatIn", "iatOut"),
        // the air into the turbo: the stock ECU's intake sensor sits in the MAF, before it (a Link's is after the intercooler)
        Indicator("icEff", "КПД интеркулера", "КПД интерк.", Lucide.Percent, "%", "%.0f", 0f, 100f, "Доп датчики", warnBelow = 50f) { c ->
            Derived.intercoolerEfficiencyPct(SensorBox.role("iatIn"), SensorBox.role("iatOut"),
                c.e.intakeC?.toFloat()?.takeIf { !kg.forester.sg.data.CanEcu.active })
        } to listOf("iatIn", "iatOut"),
        Indicator("exhRatio", "Выхлоп к наддуву", "Выхлоп/наддув", Lucide.Tornado, "", "%.2f", 0f, 3f, "Доп датчики", warnAbove = 2.2f) { c ->
            Derived.exhaustRatio(SensorBox.roleBar("emap"), c.e.gaugeKpa)
        } to listOf("emap"),
        Indicator("exhOver", "Выхлоп выше наддува", "Выхлоп − надд.", Lucide.Gauge, "бар", "%.2f", -0.5f, 2f, "Доп датчики") { c ->
            Derived.exhaustOverBoostBar(SensorBox.roleBar("emap"), c.e.gaugeKpa)
        } to listOf("emap"),
    )

    /**
     * With both sides read, the standard value is said to be the right one (its name and short name): «AVCS» beside «AVCS впуск,
     * левый» read as if the right side were missing (AVS, 2026-12-28). Null: one side, the names as ever.
     */
    fun avcsNames(both: Boolean): Pair<String, String>? = if (both) "AVCS впуск, правый" to "AVCS прав." else null

    /**
     * «AVCS: обе стороны» (Настройки, опрос): the standard AVCS value is the right intake cam; these are the left one, the
     * two sides' difference and the exhausts of a dual-AVCS engine. Offered in the lists only while that is on.
     */
    val avcsSides: List<Indicator> = listOf(
        Indicator("avcsL", "AVCS впуск, левый", "AVCS лев.", Lucide.Timer, "°", "%.0f", -10f, 50f, "Двигатель") { it.guard.avcsInL },
        Indicator("avcsDiff", "AVCS впуск, левый − правый", "AVCS Л−П", Lucide.Timer, "°", "%+.0f", -20f, 20f, "Двигатель",
            // the rule warns over its line, the card's text from it: whole degrees, so half a degree under
            warnAbs = AVCS_DIFF_WARN - 0.5f) { avcsDiff(it.guard.avcsInL, it.e.avcsDeg) },
        Indicator("avcsExL", "AVCS выпуск, левый", "AVCS вып. Л", Lucide.Timer, "°", "%.0f", -10f, 50f, "Двигатель") { it.guard.avcsExL },
        Indicator("avcsExR", "AVCS выпуск, правый", "AVCS вып. П", Lucide.Timer, "°", "%.0f", -10f, 50f, "Двигатель") { it.guard.avcsExR },
    )

    /**
     * «Ток клапанов AVCS» (Настройки, опрос): the current through each side's AVCS oil control valve, mA, where the ECU
     * gives it. Offered in the lists only while that is on.
     */
    val ocvCurrents: List<Indicator> = listOf(
        Indicator("ocvInR", "Ток клапана AVCS: впуск, правый", "OCV вп. П", Lucide.Zap, "мА", "%.0f", 0f, 1500f, "Двигатель") { it.guard.ocvInR },
        Indicator("ocvInL", "Ток клапана AVCS: впуск, левый", "OCV вп. Л", Lucide.Zap, "мА", "%.0f", 0f, 1500f, "Двигатель") { it.guard.ocvInL },
        Indicator("ocvExR", "Ток клапана AVCS: выпуск, правый", "OCV вып. П", Lucide.Zap, "мА", "%.0f", 0f, 1500f, "Двигатель") { it.guard.ocvExR },
        Indicator("ocvExL", "Ток клапана AVCS: выпуск, левый", "OCV вып. Л", Lucide.Zap, "мА", "%.0f", 0f, 1500f, "Двигатель") { it.guard.ocvExL },
    )

    /**
     * The gas system's values (ГБО): offered in the lists only while it is turned on. The litres are the count's, from
     * the gas refills; the burn on gas as [gasPer100Shown] gives it.
     */
    val lpgValues: List<Indicator> = listOf(
        Indicator("lpgLeft", "Газ в баллоне", "Газ", Lucide.Cylinder, "л", "%.0f", 0f, 60f, "Топливо",
            maxNow = { kg.forester.sg.service.LpgCalc.usable(Repo.settings.lpgTankL, Repo.settings.lpgFillPct).toFloat().takeIf { it > 0f } ?: 60f },
            unitNow = { lpgUnit() }) { it.trip.lpg?.leftL?.toFloat() },
        Indicator("lpgPer100", "Расход газа сейчас", "Газ сейчас", Lucide.Flame, "", "%.1f", 0f, 30f, "Топливо",
            unitNow = { gasPer100Unit(Repo.settings.lpgMethane) }) { c -> c.trip.lpg?.let { l -> l.instPer100?.let { gasPer100Shown(it, l.methane) } }?.toFloat() },
        Indicator("lpgRange", "Запас хода на газу", "На газу", Lucide.Flame, "км", "%.0f", 0f, 600f, "Топливо", kind = DistanceUnits.Kind.DISTANCE, markNow = { ABOUT_MARK }) { it.trip.lpg?.rangeKm?.toFloat() },
    )

    /**
     * The misfire counters by cylinder (RomRaider's Roughness Monitor), where this ROM has them: for the table, the
     * bars and the alarms; offered in the lists only while they are read.
     */
    val misfires: List<Indicator> = (1..6).map { n ->
        Indicator("mf$n", "Пропуски зажигания: цилиндр $n", "Пропуски, цил. $n", Lucide.TriangleAlert, "", "%.0f", 0f, 100f, "Зажигание") { it.guard.misfires?.getOrNull(n - 1)?.toFloat() }
    }

    /** Litres of propane or m³ of methane. */
    fun lpgUnit(): String = if (Repo.settings.lpgMethane) "м³" else "л"

    /**
     * Gas per 100 km as the driver reads it: propane in the distance unit's consumption (litres or mpg, as a car on
     * LPG is quoted in the UK), methane in m³ per 100 km, which has no mpg.
     */
    fun gasPer100Shown(l100: Double, methane: Boolean): Double = if (methane) l100 else DistanceUnits.consumption(l100)

    fun gasPer100Unit(methane: Boolean, long: Boolean = false): String =
        if (methane) "м³/100 км" else if (long) DistanceUnits.consumptionUnitLong else DistanceUnits.consumptionUnit

    /** The two intake sides this many degrees apart: drawn as a warning (the guard speaks only after 15 s of a steady state). */
    const val AVCS_DIFF_WARN = 10f

    /** Left minus right, null while either is missing. */
    fun avcsDiff(left: Float?, right: Float?): Float? = if (left == null || right == null) null else left - right

    /**
     * The other sides under the AVCS card: «впуск Л 30° П 29° · выпуск Л 5° П 6°», and how far the intakes are apart when
     * that is a warning. Null while only the standard (right intake) value is read. [old]: the left one is read now and
     * then only, and that was not now: a dash.
     */
    fun avcsSidesText(inL: Float?, inR: Float?, exL: Float?, exR: Float?, othersMissing: Boolean = false, old: Boolean = false): String? {
        fun d(v: Float?) = v?.let { "%.0f°".format(it) } ?: "—"
        val parts = ArrayList<String>()
        if (inL != null || old) parts += "впуск Л ${d(inL)} П ${d(inR)}"
        if (exL != null || exR != null) parts += "выпуск Л ${d(exL)} П ${d(exR)}"
        // «обе стороны» on and the ECU lists no other camshaft: said, not a blank line that looks like a fault
        if (parts.isEmpty()) return if (othersMissing) "вторую сторону ЭБУ не отдаёт" else null
        val diff = avcsDiff(inL, inR)
        if (diff != null && kotlin.math.abs(diff) >= AVCS_DIFF_WARN) parts += "разница %.0f°".format(kotlin.math.abs(diff))
        return parts.joinToString(" · ")
    }

    /** «ШДК на входе второй лямбды» (Настройки, опрос): an aftermarket wideband read through the ECU. Offered only while that is on. */
    val rearWideband: List<Indicator> = listOf(
        Indicator("afrExt", "AFR внешнего ШДК", "AFR внеш.", Lucide.Flame, "", "%.1f", 10f, 20f, "Топливо", mixture = true) { it.guard.afrExt },
    )

    private val byId = (builtIn + rearWideband + avcsSides + ocvCurrents + misfires + lpgValues + derived.map { it.first }).associateBy { it.id }

    /** A box pressure in bar, whatever unit its sensor was set up in. */
    fun fuelBar(v: Float, unit: String) = Derived.bar(v, unit)

    /** An icon for [p] by what it measures (its name and units): the «Датчики» list and its cards. */
    fun iconOf(p: RrParam): androidx.compose.ui.graphics.vector.ImageVector {
        val n = (p.name + " " + p.nameEn).lowercase()
        val u = p.unitsRu
        return when {
            p.kind == RrParam.Kind.SWITCH -> Lucide.ToggleRight
            "детонац" in n || "knock" in n -> Lucide.AudioWaveform
            "ошибк" in n || "fault" in n || "error" in n -> Lucide.TriangleAlert
            "передач" in n || "gear" in n || p.target == 2 -> Lucide.Cog
            "вал" in n || "cam" in n || "avcs" in n -> Lucide.Timer
            "колес" in n || "wheel" in n || "скорост" in n -> Lucide.Car
            "темп" in n || u == "°C" -> Lucide.Thermometer
            "лямбд" in n || "lambda" in n || u == "λ" || "afr" in n || "смес" in n -> Lucide.Flame
            "форсун" in n || "inject" in n || "впрыск" in n || u == "мс" -> Lucide.Syringe
            "давлен" in n || "наддув" in n || u == "бар" || u.startsWith("кПа") || u == "МПа" -> Lucide.Gauge
            u == "В" -> Lucide.BatteryCharging
            u == "г/с" -> Lucide.Wind
            "отсечк" in n || "срез" in n || "cut" in n -> Lucide.Scissors
            u == "°" -> Lucide.Zap
            else -> Lucide.ListChecks
        }
    }

    /** A ticked «Датчики» parameter (or the user's own address) as a metric; its scale comes from what it has shown. */
    fun ofParam(p: RrParam, name: String = p.name): Indicator {
        if (p.id in kg.forester.sg.ssm.RomRaider.ECU_EGT) return Indicator(
            "rr:${p.id}", "Температура выхлопа", "Выхлоп", Lucide.ThermometerSun, "°C", "%.0f", 0f, 1000f, "Двигатель", warnAbove = EGT_WARN_C,
        ) { it.rr[p.id]?.toFloat() }
        val dec = p.format.substringAfter('.', "").length.coerceAtMost(3)
        // the mixture, in λ or in AFR as the base has it: given in AFR, on the AFR card's scale where it has none of its own
        val scale = if (p.mixture && p.gauge == null) 10f..20f
            else kg.forester.sg.data.Scales.ofParam(p).let { p.afr(it.start.toDouble()).toFloat()..p.afr(it.endInclusive.toDouble()).toFloat() }
        return Indicator(
            "rr:${p.id}", name, name, iconOf(p), if (p.mixture) "AFR" else p.unitsRu,
            "%.${dec}f", scale.start, scale.endInclusive, if (p.target == 2) "АКПП (датчики)" else "Датчики", kind = DistanceUnits.kindOf(p.unitsRu),
            mixture = p.mixture, old = if (p.target == 2) null else ({ kg.forester.sg.data.RrAge.old(p.id) }),
        ) { kg.forester.sg.data.Unread.clean(p.id, p.units, it.rr[p.id], it.rr)?.let(p::afr)?.toFloat() }
    }

    /** An input of the SensorBox as a metric ("box_A0": no colon, the layouts keep their fields apart with colons), named and scaled the way the driver set it up. */
    fun ofBox(s: kg.forester.sg.data.BoxSlot): Indicator {
        val p = s.p
        val icon = when (s.role) {
            "oil" -> Lucide.Droplet; "oilP" -> Lucide.Gauge; "afr" -> Lucide.Flame; "egt" -> Lucide.ThermometerSun
            else -> Lucide.Cpu
        }
        return Indicator(
            "box_${s.input}", s.name, s.name.take(14), icon, s.unit, "%.${p.decimals}f", p.min, p.max, "Доп датчики",
            warnAbove = s.warnAbove, warnBelow = s.warnBelow, mixture = s.role == "afr" || Mixture.isAfrUnit(s.unit),
        ) { it.box[s.input]?.value }
    }

    /**
     * An own CAN channel as a metric ("can_C1", no colon as for the box), the way a SensorBox input is one: there
     * with or without a sports ECU, its value in the ticked parameters' values (CanChannels.withValues).
     */
    fun ofCan(c: kg.forester.sg.data.CanChannel): Indicator {
        val icon = when (c.role) {
            "oil" -> Lucide.Droplet; "oilP", "fuelP", "emap" -> Lucide.Gauge; "afr" -> Lucide.Flame; "egt" -> Lucide.ThermometerSun
            "iatIn", "iatOut" -> Lucide.ThermometerSnowflake
            else -> Lucide.Cpu
        }
        val name = c.name.ifBlank { c.id }
        return Indicator("can_${c.id}", name, name.take(14), icon, c.units, "%.${c.decimals}f", 0f, 100f, "Доп датчики",
            mixture = c.role == "afr" || Mixture.isAfrUnit(c.units)) { it.rr[c.id]?.toFloat() }
    }

    /** The values worked out from the extra sensors whose sensors are set up now (see [derived]). */
    fun derivedNow(): List<Indicator> = derived.filter { (_, roles) -> roles.all { SensorBox.hasRole(it) } }.map { it.first }

    /** Every value worked out from the extra sensors, set up or not: the layouts' places for them. */
    val derivedIds: List<String> get() = derived.map { it.first.id }

    /** [id] as a metric: built in, "rr:<id>" for a parameter of this car's units (null while not connected), "box_<input>" ("box:" in beta18 tests), "can_<channel>"; on a pre-1999 unit a card it has no value for gives the block that stands in for it. */
    fun of(id: String, avail: List<RrParam>): Indicator? =
        kg.forester.sg.ssm.SsmP1Defs.standIn(id, avail)?.let { ofParam(it, kg.forester.sg.ssm.SsmP1Defs.cardName(id, it)) } ?: byId[id] ?: if (id.startsWith("rr:")) avail.firstOrNull { it.id == id.removePrefix("rr:") }?.let { ofParam(it) }
        else if (id.startsWith("box_") || id.startsWith("box:")) kg.forester.sg.data.SensorBox.slot(id.drop(4))?.let(::ofBox)
        else if (id.startsWith("can_")) kg.forester.sg.data.CanChannels.list().firstOrNull { it.id == id.drop(4) }?.let(::ofCan) else null

    /** As the SensorBox's EGT warns by default. */
    private const val EGT_WARN_C = 900f

    /** Built-in ones plus the parameters ticked on «Датчики», the SensorBox inputs and the own CAN channels. */
    fun all(avail: List<RrParam>, watch: Set<String>): List<Indicator> {
        val can = kg.forester.sg.data.CanChannels.list()
        val canIds = can.map { it.id }.toSet()
        // the values of switched-off add-ons (SensorBox, ШДК, ГБО) aren't offered; [of] still gives them for the cards kept
        val box = kg.forester.sg.addons.Addons.isOn(kg.forester.sg.addons.AddonCatalog.SENSORBOX)
        return (builtIn + (if (Repo.settings.rearWb) rearWideband else emptyList()) + (if (Repo.settings.avcsBoth) avcsSides else emptyList()) + (if (Repo.settings.avcsCurrent) ocvCurrents else emptyList()) + misfires.take(Repo.guard.value.misfires?.size ?: 0) + (if (Repo.lpgOn.value) lpgValues else emptyList()) + (if (box) derivedNow() else emptyList()) +
            avail.filter { (it.id in watch || it.id in kg.forester.sg.ssm.RomRaider.ECU_EGT || it.id.startsWith(kg.forester.sg.data.CanEcu.PREFIX)) && it.id !in canIds }.map { ofParam(it) } +
            kg.forester.sg.data.SensorBox.slots.value.map(::ofBox) + can.map(::ofCan)).filter { kg.forester.sg.addons.Addons.cardAllowed(it.id) }
    }
}

/**
 * The latest values, as a State: don't read it in the composition but through [metricSlot] (or in a [rememberDigits]),
 * so that a new reading reaches only what shows a value that changed, not the header, the bars and the cards around it.
 */
@Composable
fun rememberMetricCtx(): State<MetricCtx> {
    LocalFrozen.current?.let { f -> return remember(f) { androidx.compose.runtime.mutableStateOf(f.metric) } }
    val e = Repo.live.collectAsState()
    val t = Repo.tcu.collectAsState()
    val trip = Repo.trip.collectAsState()
    val gps = Repo.gps.collectAsState()
    val guard = Repo.guard.collectAsState()
    val rr = Repo.rrValues.collectAsState()
    val box = kg.forester.sg.data.SensorBox.readings.collectAsState()
    val wideband = kg.forester.sg.data.Wideband.state.collectAsState()
    return remember {
        derivedStateOf {
            MetricCtx(e.value, t.value, trip.value, gps.value, guard.value, rr.value, box.value, wideband.value, android.os.SystemClock.elapsedRealtime())
        }
    }
}

/** What stands around an indicator's number and can change at run time: the mark after its name, the unit, the scale's top. */
data class Said(val mark: String, val unit: String, val max: Float)

/**
 * [ind]'s mark, unit and scale for a card. Read from the indicator alone they were those of the moment the card was put
 * together: percent of a tank came out as «55 л», and «оценка» never came to the oil. They are followed with the values
 * and taken now: the driver's own switch of the units is no part of the values.
 */
@Composable
fun saidOf(ctx: State<MetricCtx>, ind: Indicator): Said {
    metricSlot(ctx, "said" to ind.id) { Said(ind.mark, ind.unit, ind.max) }.value
    return Said(ind.mark, ind.unit, ind.max)
}

/** What [read] makes of the latest values, changing only when its result does. */
@Composable
fun <R> metricSlot(ctx: State<MetricCtx>, key: Any?, read: (MetricCtx) -> R): State<R> =
    remember(ctx, key) { derivedStateOf(structuralEqualityPolicy()) { read(ctx.value) } }

/** Tops of the scales that grow with the car (see [Scales]): boost in bar, MAF in g/s, load in g/rev. */
val boostTop: Float
    @Composable get() = Scales.boost.top.collectAsState().value
val mafTop: Float
    @Composable get() = Scales.maf.top.collectAsState().value
val loadTop: Float
    @Composable get() = Scales.load.top.collectAsState().value
