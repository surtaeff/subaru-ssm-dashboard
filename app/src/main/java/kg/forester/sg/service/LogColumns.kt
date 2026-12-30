package kg.forester.sg.service

import android.os.SystemClock
import kg.forester.sg.data.Derived
import kg.forester.sg.data.GpsFix
import kg.forester.sg.data.Repo
import kg.forester.sg.data.Wideband
import kg.forester.sg.data.WidebandLinkState
import kg.forester.sg.data.WidebandState
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot
import java.util.Locale

/** What one CSV line is made of; [elapsedMs] is when, on the clock the wideband's samples carry. */
class LogRow(val s: EcuSnapshot, val g: GpsFix?, val lh: Double?, val t: TcuSnapshot?, val guard: GuardState,
             val wideband: WidebandState = Wideband.state.value, val elapsedMs: Long = SystemClock.elapsedRealtime())

/** One column of the CSV log; [key] is the header (kept as before, so old scripts still read the files). */
class LogColumn(val key: String, val title: String, val group: String, val get: (LogRow) -> String)

/**
 * The CSV log's columns, each can be switched off on the «Лог» screen (e.g. the transmission ones, which only
 * matter when hunting a gearbox problem). New columns are on until switched off.
 */
object LogColumns {
    private fun f(x: Float?, d: Int = 2) = x?.let { "%.${d}f".format(Locale.US, it) } ?: ""
    private fun i(x: Int?) = x?.toString() ?: ""
    /** The transmission's values in the rows of their own read only: the engine's stream leaves up to 45 s between two (see [TcuAge]). */
    private fun own(r: LogRow) = TcuAge.logged(r.t, r.s)

    /** The transmission's columns. */
    const val GEARBOX = "АКПП"
    const val WIDEBAND = "ШДК USB"
    const val REAR = "ШДК на входе второй лямбды"
    /** The gas system's columns: offered only with it turned on, after all the others. */
    const val LPG = "ГБО"
    const val LAMBDA = "lambda"
    /** Which card of a fast frame ([DynoPoll.freshIds]) a column shows: with it read, the cell is of this very row. */
    private val pullIds = mapOf(
        "rpm" to "rpm", "speed_kmh" to "speed", "throttle_pct" to "throttle", "pedal_pct" to "pedal", "map_kpa" to "map", "boost_kpa" to "boost", "boost_bar" to "boost",
        "load_grev" to "load", "maf_gs" to "maf", "inj_pw_ms" to "inj", "inj_duty_pct" to "injDuty", "timing_deg" to "timing", "knock_deg" to "knock", "kca_deg" to "knock",
        "fbkc_deg" to "fbkc", "afr" to "afr", LAMBDA to "afr", "afr_ext" to "rearO2", "rear_o2_v" to "rearO2", "gps_speed_kmh" to "gps", "gps_alt_m" to "gps", "gps_lat" to "gps", "gps_lon" to "gps",
    )
    /** What hardly moves between two full reads: a fast row goes on with it, as a line of its own dots would tell less. */
    private val pullSlow = setOf("coolant_c", "intake_c", "battery_v", "atm_kpa", "af_learn_pct", "iam", "oil_c", "oil_estimated", "fuel_mode")

    /**
     * The cells of a row of the dyno's fast poll: what the frame read itself ([fresh]), what the phone and the wideband
     * give by themselves, the slow values as last read. The rest is empty: the last full read's number would stand there
     * for seconds as if it were measured. Up to 1.0-beta47 there was no row at all, and a pull was a line in three seconds.
     */
    fun pullCells(columns: List<LogColumn>, row: LogRow, fresh: Set<String>): List<String> = columns.map { c ->
        val id = pullIds[c.key]
        val here = when {
            c.key in pullSlow || c.group == WIDEBAND || c.group == "Перегрузки" -> true
            id != null -> DynoPoll.isFresh(id, fresh)
            c.key == "ve_pct" -> "maf" in fresh && "map" in fresh
            else -> false
        }
        if (here) c.get(row) else ""
    }

    /** The ECU's misfire counters by cylinder: offered only while the ROM gives them, after all the others. */
    const val MISFIRE = "Пропуски зажигания"
    /** How old the values of a row are, where the ECU is asked for them in turn (SlowPoll): offered once it is, after all the others. */
    const val TURNS = "Опрос по очереди"
    /** Plain requests have gone in turns in this run of the app: the [TURNS] columns from then on. */
    @Volatile var turnsSeen = false
    /** The most cylinders with a counter (EngineGuard.MISFIRE_IDS). */
    const val MISFIRE_MAX = 6

    val all: List<LogColumn> = listOf(
        LogColumn("rpm", "Обороты", "Двигатель") { i(it.s.rpm) },
        LogColumn("speed_kmh", "Скорость", "Двигатель") { i(it.s.speedKmh) },
        LogColumn("coolant_c", "Темп. ОЖ", "Двигатель") { i(it.s.coolantC) },
        LogColumn("intake_c", "Темп. впуска", "Двигатель") { i(it.s.intakeC) },
        LogColumn("battery_v", "Напряжение", "Двигатель") { f(it.s.batteryV) },
        LogColumn("throttle_pct", "Дроссель", "Двигатель") { f(it.s.throttlePct) },
        LogColumn("pedal_pct", "Педаль", "Двигатель") { f(it.s.pedalPct) },
        LogColumn("load_grev", "Нагрузка, г/об", "Двигатель") { f(it.s.loadGRev, 3) },
        LogColumn("avcs_deg", "AVCS", "Двигатель") { f(it.s.avcsDeg) },
        LogColumn("alt_duty_pct", "Генератор", "Двигатель") { f(it.s.altDutyPct) },
        LogColumn("maf_gs", "MAF", "Топливо") { f(it.s.mafGs) },
        LogColumn("inj_pw_ms", "Впрыск, мс", "Топливо") { f(it.s.injPwMs) },
        LogColumn("inj_duty_pct", "Загрузка форсунок", "Топливо") { f(it.s.injDutyPct) },
        LogColumn("af_corr_pct", "Коррекция A/F", "Топливо") { f(it.s.afCorrPct) },
        LogColumn("af_learn_pct", "Обучение A/F", "Топливо") { f(it.s.afLearnPct) },
        LogColumn("afr", "AFR", "Топливо") { f(it.s.afr) },
        LogColumn("fuel_lh", "Расход, л/ч", "Топливо") { it.lh?.let { l -> "%.3f".format(Locale.US, l) } ?: "" },
        LogColumn("timing_deg", "УОЗ", "Зажигание и детонация") { f(it.s.timingDeg) },
        LogColumn("knock_deg", "Откат по детонации", "Зажигание и детонация") { f(it.s.knockDeg) },
        LogColumn("iam", "IAM", "Зажигание и детонация") { f(it.guard.iam, 3) },
        LogColumn("fbkc_deg", "FBKC (откат)", "Зажигание и детонация") { f(it.guard.fbkc) },
        LogColumn("flkc_deg", "FLKC (обучение)", "Зажигание и детонация") { f(it.guard.flkc) },
        LogColumn("atm_kpa", "Атм. давление", "Наддув") { f(it.s.baroKpa) },
        LogColumn("map_kpa", "Абс. давление", "Наддув") { f(it.s.mapKpa) },
        LogColumn("boost_kpa", "Наддув (отн.)", "Наддув") { f(it.s.gaugeKpa) },
        LogColumn("target_boost_kpa", "Целевой наддув", "Наддув") { f(it.guard.targetBoostKpa) },
        LogColumn("wgdc_pct", "Wastegate", "Наддув") { f(it.s.wastegatePct) },
        LogColumn("gps_speed_kmh", "Скорость GPS", "GPS") { f(it.g?.speedKmh) },
        LogColumn("gps_alt_m", "Высота GPS", "GPS") { it.g?.altitudeM?.let { a -> "%.0f".format(Locale.US, a) } ?: "" },
        LogColumn("gps_lat", "Широта", "GPS") { it.g?.lat?.let { a -> "%.6f".format(Locale.US, a) } ?: "" },
        LogColumn("gps_lon", "Долгота", "GPS") { it.g?.lon?.let { a -> "%.6f".format(Locale.US, a) } ?: "" },
        LogColumn("gear", "Передача", GEARBOX) { i(own(it)?.gear) },
        LogColumn("atf_c", "Темп. ATF", GEARBOX) { i(it.t?.atfC) },
        LogColumn("turbine_rpm", "Турбинное колесо", GEARBOX) { i(own(it)?.turbineRpm) },
        LogColumn("lockup_pct", "Блокировка ГДТ", GEARBOX) { f(own(it)?.lockUpPct) },
        LogColumn("converter_slip_pct", "Проскальзывание ГДТ", GEARBOX) { f(own(it)?.slipPct) },
        LogColumn("lockup_state", "Состояние ГДТ", GEARBOX) { own(it)?.lock?.name?.lowercase() ?: "" },
        LogColumn("fwd_fuse", "Предохранитель FWD", GEARBOX) { it.t?.fwdFuse?.let { b -> if (b) "1" else "0" } ?: "" },
        LogColumn("transfer_pct", "Муфта полного привода", GEARBOX) { f(own(it)?.transferPct) },
        LogColumn("front_wheel_kmh", "Скорость передних колёс", GEARBOX) { i(own(it)?.frontWheelKmh) },
        LogColumn("rear_wheel_kmh", "Скорость задних колёс", GEARBOX) { i(own(it)?.rearWheelKmh) },
        LogColumn("fuel_sensor_v", "Датчик топлива, В", "Уровень топлива") { f(it.s.fuelSensorV) },
        LogColumn("fuel_sensor_ohm", "Датчик топлива, Ом", "Уровень топлива") { f(it.s.fuelSensorOhm) },
        // added in 0.9-beta21: after all the old ones, so the columns of everybody's files stay where they were
        // the EJ has no oil sensor: then the number is the guard's estimate, and the next column says so
        LogColumn("oil_c", "Темп. масла", "Двигатель") { f(it.guard.oilC, 0) },
        LogColumn("oil_estimated", "Масло: оценка (1) или датчик (0)", "Двигатель") { r -> r.guard.oilC?.let { if (r.guard.oilEstimated) "1" else "0" } ?: "" },
        LogColumn("boost_error_kpa", "Ошибка наддува (цель − факт)", "Наддув") { r -> f(r.guard.targetBoostKpa?.let { t -> r.s.gaugeKpa?.let { t - it } }) },
        LogColumn("lat_g", "Перегрузка боковая", "Перегрузки") { f(Repo.motion.value.latG) },
        LogColumn("lon_g", "Перегрузка продольная", "Перегрузки") { f(Repo.motion.value.lonG) },
        LogColumn("ve_pct", "Наполнение VE (расчётное)", "Топливо") {
            f(Derived.vePct(it.s.mafGs, it.s.rpm, it.s.intakeC, it.s.mapKpa, RulesHost.displacementNow()), 1)
        },
        // P23 as the ECU gives it: a sum (KA x IAM + FBKC + FLKC), not the live pull of knock_deg
        LogColumn("kca_deg", "P23: поправка УОЗ по детонации (сумма)", "Зажигание и детонация") { f(it.s.kcaDeg) },
        // the same boost in bar, the unit a tuner reads a pull in («Лог для настройщика»)
        LogColumn("boost_bar", "Наддув, бар", "Наддув") { f(it.s.gaugeKpa?.let { k -> k / 100f }, 3) },
        // the mixture as λ beside the AFR column, which stays: offered only while «Смесь: λ» is chosen (see [offered])
        LogColumn(LAMBDA, "λ (лямбда)", "Топливо") { f(it.s.afr?.let { a -> a / kg.forester.sg.data.Mixture.STOICH }, 3) },
    ) + listOf(
        // an aftermarket wideband on the rear O2 input, only while it is on: its AFR, and the voltage it was worked out from
        LogColumn("afr_ext", "AFR внешнего ШДК (вход 2-й лямбды)", REAR) { f(it.guard.afrExt) },
        LogColumn("rear_o2_v", "Вход второй лямбды, В", REAR) { f(it.guard.rearO2V, 3) },
    ) + listOf(
        // the USB wideband (Innovate LC-2): after the columns above, and only while it is switched on (see [offered]);
        // later additions go before it. Readers (LogViewer, TrackMap) find columns by header name, not by position
        LogColumn("wideband_afr", "AFR ШДК USB", WIDEBAND) { f(it.wideband.afr(it.elapsedMs)) },
        LogColumn("wideband_lambda", "λ ШДК USB", WIDEBAND) { f(it.wideband.lambda(it.elapsedMs), 3) },
        LogColumn("wideband_status", "Статус ШДК USB", WIDEBAND) { it.wideband.status(it.elapsedMs) },
        LogColumn("wideband_age_ms", "Возраст данных ШДК, мс", WIDEBAND) { r -> r.wideband.sample?.let { (r.elapsedMs - it.elapsedMs).coerceAtLeast(0).toString() } ?: "" },
        LogColumn("wideband_demo", "ШДК: тестовые данные", WIDEBAND) { if (it.wideband.link == WidebandLinkState.DEMO) "1" else "0" },
    ) + listOf(
        // what the app takes the engine to burn: 0 petrol, 1 petrol while the gas ECU warms up, 2 gas
        LogColumn("fuel_mode", "Топливо: 0 бензин / 1 прогрев / 2 газ", LPG) { Repo.trip.value.lpg?.mode?.code?.toString() ?: "" },
        LogColumn("gas_lh", "Расход газа, л/ч или м³/ч", LPG) { Repo.trip.value.lpg?.let { "%.3f".format(Locale.US, it.instLh) } ?: "" },
    ) + (1..MISFIRE_MAX).map { n ->
        // the counters as the ECU keeps them (they climb and start over): a tuner sees which cylinder and when
        LogColumn("misfire_c$n", "Пропуски зажигания: цилиндр $n", MISFIRE) { r -> i(r.guard.misfires?.getOrNull(n - 1)) }
    } + listOf(
        // a value carried from an earlier round is in the row with this row's time: these say how old it is (0: read now)
        LogColumn("age_knock_ms", "Возраст отката, мс", TURNS) { it.s.ages.let { a -> if (a == null) "0" else i(a.knock) } },
        LogColumn("age_timing_ms", "Возраст УОЗ, мс", TURNS) { i(it.s.ageMs(kg.forester.sg.ssm.EcuParams.TIMING)) },
        LogColumn("age_max_ms", "Возраст самого старого значения, мс", TURNS) { i(it.s.ages?.oldest ?: 0) },
    )

    /** Standard SSM addresses (RomRaider "P" parameters) that a regular column already logs, by column key. */
    private val ecuAddr = mapOf(
        0x08 to "coolant_c", 0x09 to "af_corr_pct", 0x0A to "af_learn_pct", 0x0D to "map_kpa", 0x0E to "rpm", 0x10 to "speed_kmh",
        0x11 to "timing_deg", 0x12 to "intake_c", 0x13 to "maf_gs", 0x15 to "throttle_pct", 0x1C to "battery_v", 0x20 to "inj_pw_ms",
        0x22 to "kca_deg", 0x23 to "atm_kpa", 0x24 to "boost_kpa", 0x29 to "pedal_pct", 0x2E to "fuel_sensor_v", 0x30 to "wgdc_pct",
        0x3A to "alt_duty_pct", 0x3C to "avcs_deg", 0x46 to "afr", 0x4A to "gear",
    )
    private val tcuAddr = mapOf(
        0x48 to "front_wheel_kmh", 0x49 to "atf_c", 0x4A to "gear", 0x4C to "lockup_pct", 0x4D to "transfer_pct", 0x4F to "turbine_rpm",
        0x51 to "rear_wheel_kmh", 0x56 to "atf_c",
    )
    /** The engine guard's own parameters (see EngineGuard.roleIds) and the column each one is logged in. */
    private val roleColumn = mapOf(
        "iam" to "iam", "fbkc" to "fbkc_deg", "flkc" to "flkc_deg", "target" to "target_boost_kpa",
        "mapAbs" to "map_kpa", "mapRel" to "map_kpa", "mapRelSea" to "map_kpa",
        // the fine A/F trims fill the regular columns (EngineGuard.withDirectMap)
        "afCorrHi" to "af_corr_pct", "afLearnHi" to "af_learn_pct",
    ) + (1..MISFIRE_MAX).associate { "mf$it" to "misfire_c$it" }

    /**
     * The parameters read besides the regular ones that are worth a column of their own: not one a regular column
     * already has (the engine speed ticked on «Датчики», the IAM the guard reads for itself), so a log has no twins.
     * What the app reads for its own features ([internal]: the guard's IAM, the AFR target, the fan relays and the A/C
     * the diagnostic rules use) is no column unless the driver ticked it too ([ticked]): Enderold's 572 log had E31 IAM,
     * E123 Final Fueling Base, S26 A/C and S28/S29 fan relays he had never chosen and couldn't untick.
     */
    fun extras(
        polled: List<kg.forester.sg.ssm.RrParam>, roleIds: Map<String, String>, internal: Set<String>, ticked: Set<String>,
        on: Set<String> = enabled().map { it.key }.toSet(),
    ): List<kg.forester.sg.ssm.RrParam> {
        val covered = roleIds.filter { (role, _) -> roleColumn[role] in on }.values.toSet()
        return polled.filter { p ->
            p.id !in covered && (p.id !in internal || p.id in ticked) && kg.forester.sg.ssm.SsmP1Defs.column(p.id) !in on && !(p.kind == kg.forester.sg.ssm.RrParam.Kind.STD && p.bit < 0 &&
                (if (p.target == 2) tcuAddr[p.addr] else ecuAddr[p.addr]) in on)
        }.distinctBy { it.id }
    }

    /** The engine guard's usual ids for its roles (EngineGuard.pick), for logs written before the twins were left out. */
    private val roleIdsKnown = mapOf(
        "iam" to listOf("P90", "E31", "E96", "E111", "E1"), "fbkc_deg" to listOf("E39", "E94", "E102", "E10"),
        "flkc_deg" to listOf("P91", "E41", "E95", "E101", "E12"), "target_boost_kpa" to listOf("E36", "E90", "E120", "E6"),
        "map_kpa" to listOf("E51", "E129", "E20", "E88", "E98", "E113", "E72", "E21", "E89"),
    )

    /** The regular column [p] repeats, if any: the log viewer hides such a twin in older logs. */
    fun twinOf(p: kg.forester.sg.ssm.RrParam): String? =
        (if (p.kind == kg.forester.sg.ssm.RrParam.Kind.STD && p.bit < 0) (if (p.target == 2) tcuAddr[p.addr] else ecuAddr[p.addr]) else null)
            ?: roleIdsKnown.entries.firstOrNull { p.id in it.value }?.key

    /**
     * «Лог для настройщика»: the columns a tuner asks for, in the order of [offered] (the keys there can be): load,
     * airflow, throttle and pedal, boost in bar, the mixture (the wideband's AFR when it is on, else the front
     * sensor's), its correction and learning, the injectors, timing and knock, the temperatures, AVCS, the speed.
     * Wastegate duty and target boost on a turbo, the gear on an automatic (its column is the TCU's). An exhaust
     * cam or a ROM's own gear ticked on «Датчики» is added at the end as before.
     */
    fun tunerKeys(offered: List<String>, widebandOn: Boolean, turbo: Boolean, automatic: Boolean): List<String> {
        val want = buildSet {
            addAll(listOf("rpm", "load_grev", "maf_gs", "throttle_pct", "pedal_pct", "boost_bar", "af_corr_pct", "af_learn_pct",
                "inj_pw_ms", "inj_duty_pct", "timing_deg", "fbkc_deg", "flkc_deg", "iam", "intake_c", "coolant_c", "avcs_deg", "speed_kmh"))
            add(if (widebandOn && "wideband_afr" in offered) "wideband_afr" else "afr")
            // beside the stock sensor's: the driver compares the two
            if ("afr_ext" in offered) add("afr_ext")
            if (turbo) addAll(listOf("wgdc_pct", "target_boost_kpa"))
            if (automatic) add("gear")
        }
        return offered.filter { it in want }
    }

    /**
     * The columns there can be: the wideband's only while it is switched on, the gas system's only while it is on,
     * λ only while the mixture is shown as λ (the AFR column is there either way: tuning tools and old scripts read it).
     * With all three off the columns are those of before, in their order. The values' ages once requests go in [turns].
     */
    fun offered(
        widebandOn: Boolean = Wideband.config.value.enabled, lpgOn: Boolean = lpgNow(), lambda: Boolean = kg.forester.sg.data.Mixture.lambda,
        misfireCylinders: Int = misfireNow(), turns: Boolean = turnsSeen, rearWb: Boolean = rearNow(),
    ): List<LogColumn> =
        all.filter {
            (widebandOn || it.group != WIDEBAND) && (rearWb || it.group != REAR) && (lpgOn || it.group != LPG) && (lambda || it.key != LAMBDA) && (turns || it.group != TURNS) &&
                (it.group != MISFIRE || it.key.removePrefix("misfire_c").toInt() <= misfireCylinders)
        }

    /** The wideband on the rear O2 input is on (false where the settings are not loaded, as in the tests). */
    private fun rearNow(): Boolean = runCatching { Repo.settings.rearWb }.getOrDefault(false)

    /** The gas system is on (false where the settings aren't loaded, as in the tests). */
    private fun lpgNow(): Boolean = runCatching { Repo.lpgOn.value }.getOrDefault(false)

    /**
     * The cylinders whose misfire counters the guard reads on this connection (0 for none: a ROM without them, OBD, SSM1):
     * one column each. Set from the first sample of a connection on, before the log starts.
     */
    private fun misfireNow(): Int = runCatching { Repo.guard.value.misfires?.size ?: 0 }.getOrDefault(0)

    fun enabled(): List<LogColumn> {
        val off = Repo.settings.logOff
        val old = oldUnitNow()
        return offered().filter { it.key !in off && (old == null || it.group !in FROM_CAR || it.key in old) }
    }

    /** The groups the car's units fill, against what the phone, the wideband or the gas system give. */
    private val FROM_CAR = setOf("Двигатель", "Топливо", "Зажигание и детонация", "Наддув", GEARBOX, "Уровень топлива")

    /**
     * The columns of [FROM_CAR] a pre-1999 unit with the measuring blocks [blocks] can fill. The others can't ever come,
     * so its log goes without them: a ride of an A30113 (2026-12-30) had 20 empty columns of 35.
     * [ownAfr]: the driver's own wideband (the SensorBox, a CAN channel) stands in for the mixture.
     */
    fun ofOldUnit(blocks: Set<String>, ownAfr: Boolean = false): Set<String> = buildSet {
        blocks.mapNotNullTo(this) { kg.forester.sg.ssm.SsmP1Defs.column(kg.forester.sg.ssm.SsmP1Defs.PREFIX + it) }
        if ("inj_pw_ms" in this) { add("inj_duty_pct"); add("fuel_lh") }
        if ("boost_kpa" in this) { add("boost_bar"); if ("atm_kpa" in this) add("map_kpa") }
        // the guard's estimate
        if ("coolant_c" in this) { add("oil_c"); add("oil_estimated") }
        if (ownAfr) { add("afr"); add(LAMBDA) }
    }

    /** [ofOldUnit] of the unit on the line; null on any other car. */
    fun oldUnitNow(): Set<String>? = Repo.ssm1.value?.let {
        ofOldUnit(it.rom.mbs.keys, runCatching { kg.forester.sg.data.SensorBox.hasRole("afr") }.getOrDefault(false))
    }

    /**
     * Whether the car gives the column [c] anything, for the chooser: by [old] on a pre-1999 unit, else by the values of
     * the moment ([row]). The gearbox is read now and then only, so it is taken as there, unless [noGearbox].
     */
    fun gives(c: LogColumn, row: LogRow, old: Set<String>?, noGearbox: Boolean): Boolean = when {
        c.group !in FROM_CAR -> true
        old != null -> c.key in old
        c.group == GEARBOX -> !noGearbox
        else -> c.get(row).isNotEmpty()
    }

    /**
     * The first column (since 0.9-beta22): ms from the start of the file, as RomRaider writes its «Time». EcuEdit
     * and the like take the first column for the time axis and choke on epoch ms.
     */
    const val TIME = "Time"
    /** The last one: the sample's wall clock in epoch ms (the first column «time» up to 0.9-beta21). */
    const val EPOCH_MS = "epoch_ms"
    /** 0.9-beta21's last column: ms from the start, when the first one was still the epoch. */
    const val T_MS = "t_ms"

    /** The unit of the column [key] (the file is metric whatever the driver reads): by the end of the key, as written since 0.6. */
    fun unit(key: String): String = when (key) {
        "rpm" -> "об/мин"
        // the gas system's: litres of propane or m³ of methane an hour, by the gas chosen (see Lpg)
        "gas_lh" -> "л/ч или м³/ч"
        else -> UNITS.firstOrNull { key.endsWith(it.first) }?.second ?: ""
    }

    private val UNITS = listOf(
        "_kmh" to kg.forester.sg.data.DistanceUnits.STORED_SPEED, "_c" to "°C", "_v" to "В", "_pct" to "%", "_kpa" to "кПа", "_deg" to "°",
        "_gs" to "г/с", "_ms" to "мс", "_lh" to "л/ч", "_m" to "м", "_g" to "g", "_grev" to "г/об", "_ohm" to "Ом", "_rpm" to "об/мин", "_bar" to "бар",
    )

    /**
     * «Полные названия столбцов»: the column's Russian name and its unit in brackets, «Обороты (об/мин)», the way
     * other programs write a unit (CsvRead.nameAndUnit splits it). The unit in the name («Впрыск, мс») moves into
     * the brackets; no comma is left, so the header needs no quotes.
     */
    fun fullName(c: LogColumn): String {
        val name = c.title.substringBefore(", ").replace(',', ' ').trim()
        val u = unit(c.key)
        return if (u.isEmpty()) name else "$name ($u)"
    }

    /** What the header says for [cols]: the short keys (what tuning tools and scripts expect) or [fullName]s. */
    fun names(cols: List<LogColumn>, full: Boolean): List<String> = cols.map { if (full) fullName(it) else it.key }

    private val byFullName by lazy { all.associate { fullName(it) to it.key } }

    /** The key of a header cell, whichever way the file was written; the cell as it is when it is no column of ours. */
    fun keyOf(header: String): String = header.trim().let { h -> byFullName[h] ?: h }

    /** A log's first line: [TIME], the [names] in between, [EPOCH_MS]. */
    fun header(names: List<String>): String = (listOf(TIME) + names + EPOCH_MS).joinToString(",")

    /** One line under [header]: [values] already joined by commas, the file started at [t0]; [time] is its «Time» (see [LogClock]). */
    fun line(timeMs: Long, t0: Long, values: String, time: Long = (timeMs - t0).coerceAtLeast(0)): String = buildString {
        append(time)
        if (values.isNotEmpty()) append(',').append(values)
        append(',').append(timeMs)
    }
}

/**
 * The «Time» column when the head unit's clock is set in the middle of a file. NTKFT86J boots at 01-01 21:00 and gets the
 * date a minute later, on the drive: the column jumped by eleven months and the whole drive was one line at the edge of
 * the chart; a clock set back wrote 0 in every row. The column goes on by [Mono][kg.forester.sg.data.Mono], and after a
 * step of more than [NEW_FILE_MS] a new file is begun ([moved]), as the name and the last column of this one are wrong.
 *
 * [wall0], [mono0]: both clocks at the start of the file.
 */
class LogClock(private val wall0: Long, private val mono0: Long) {
    /** The start: down to the whole second the file name shows. */
    val t0 = wall0 / 1000 * 1000
    /** How far the wall clock has got away from the other one, and how much of it by steps (the rest is the clocks' own drift). */
    private var away = 0L
    private var steps = 0L

    /** «Time» of a sample stamped [timeMs] by the wall clock; [wall], [mono]: now. */
    fun time(timeMs: Long, wall: Long, mono: Long): Long {
        val off = (wall - wall0) - (mono - mono0)
        if (kotlin.math.abs(off - away) > STEP_MS) steps += off - away
        away = off
        return (timeMs - t0 - steps).coerceAtLeast(0)
    }

    /** The clock was set since the start: the file's name is not its time any more. */
    fun moved(wall: Long, mono: Long): Boolean = kotlin.math.abs((wall - wall0) - (mono - mono0)) > NEW_FILE_MS

    private companion object {
        const val STEP_MS = 200L
        const val NEW_FILE_MS = 5000L
    }
}
