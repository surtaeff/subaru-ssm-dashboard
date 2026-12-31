package kg.forester.sg.service

import kg.forester.sg.data.CustomParam
import kg.forester.sg.data.Repo
import kg.forester.sg.data.lhNow
import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.RrParam
import kg.forester.sg.ssm.TcuSnapshot
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.flow.update

/** What the engine guard knows now; shown on the «Мониторинг» screen and in cards. */
data class GuardState(
    /** IAM, 0…1 (1 = full timing advance learned); null when this ECU/ROM has no IAM. */
    val iam: Float? = null,
    /** IAM at the start of this drive. */
    val iamStart: Float? = null,
    /** Feedback knock correction (now) and fine learning knock correction, degrees (negative = pulled). */
    val fbkc: Float? = null,
    val flkc: Float? = null,
    /**
     * Learned ignition timing, degrees: on the early 2000s ECUs (SG, GD, BE/BH) the standard SSM value that carries
     * what IAM does on the later ones (IAM times the knock advance map). Shown when the ROM has no IAM address.
     */
    val learnedDeg: Float? = null,
    /** Target boost relative to the atmosphere, kPa (from the ROM's extended parameters). */
    val targetBoostKpa: Float? = null,
    /** Oil temperature: read from the ECU, or estimated from the coolant and running time. */
    val oilC: Float? = null,
    val oilEstimated: Boolean = true,
    /**
     * Engine still cold (coolant under 80 °C, where the EJ ends its warm-up enrichment, or a colder thermostat's own
     * line; once warm this drive a dip under it doesn't count, nor does it with the oil warm: see [WarmLatch]).
     */
    val cold: Boolean = false,
    val turbo: Boolean = false,
    /** A turbo car by what the ECU says (ROM, wastegate, boost seen), whether or not the turbo timer is on. */
    val turboCar: Boolean = false,
    /** Turbo heat 0…100 and, at idle after a hard drive, the seconds left before switching off. */
    val heat: Float = 0f,
    val cooldownSec: Int = 0,
    /** Minutes the last cold start took to reach the warm line (80 °C coolant on the stock thermostat). */
    val warmupMin: Float? = null,
    /** The coolant the engine counts as warm from, °C: 80, or lower with a colder thermostat (Warmup.warmC). */
    val warmC: Int = 80,
    /**
     * The other camshafts, degrees, when «AVCS: обе стороны» is on and the ECU lists them (the standard AVCS value is
     * the right intake): the left intake, the exhausts of a dual-AVCS engine. Null = not read.
     */
    val avcsInL: Float? = null,
    val avcsExL: Float? = null,
    val avcsExR: Float? = null,
    /** The AFR of an aftermarket wideband wired to the rear O2 input ([kg.forester.sg.data.RearWb]), its voltage; null = off or not read. */
    val afrExt: Float? = null,
    val rearO2V: Float? = null,
    /** «AVCS: обе стороны» is on, and this ECU lists none of the other camshafts: the card says so instead of nothing. */
    val avcsOthersMissing: Boolean = false,
    /** The other sides are read apart from the stream, and their last read is not of now ([kg.forester.sg.data.RrAge]). */
    val avcsOthersOld: Boolean = false,
    /**
     * The current through each side's AVCS oil control valve, mA, while «Ток клапанов AVCS» is on and the ECU gives it
     * (RomRaider P52, P53, P87, P88). Null = not read.
     */
    val ocvInR: Float? = null,
    val ocvInL: Float? = null,
    val ocvExR: Float? = null,
    val ocvExL: Float? = null,
    val thermostat: String = "",
    /** The ECU sends the end of the A/F scale while its sensor warms up: no reading yet, and the card says why. */
    val afrWaiting: Boolean = false,
    /** The barometer gives an impossible number: the pressure shown is a stand-in (EngineGuard.atmOf). */
    val atmStandIn: Boolean = false,
    val coolantMax: Int? = null,
    val atfMax: Int? = null,
    /**
     * The ECU's misfire counters as last read, 1st cylinder first (null where one wasn't read); null where the ROM
     * has none. The CSV log's misfire_c1… columns, which are there only while this is.
     */
    val misfires: List<Int?>? = null,
    /**
     * This ROM's definitions are read and have no IAM, no boost target: only then do the cards say «нет в определениях этой
     * прошивки». A value that is just not there (no link yet, OBD-II with no ROM to know) is a dash.
     */
    val noIam: Boolean = false,
    val noTarget: Boolean = false,
)

/**
 * What a lost link leaves of the guard: the live readings go (the knock corrections, the oil, the boost target), what is
 * kept is what was learned or decided (IAM, the turbo latch, the cool-down).
 */
fun GuardState.afterLinkLoss() = copy(fbkc = null, flkc = null, oilC = null, oilEstimated = true, targetBoostKpa = null,
    avcsInL = null, avcsExL = null, avcsExR = null, afrExt = null, rearO2V = null, avcsOthersMissing = false, avcsOthersOld = false, misfires = null,
    ocvInR = null, ocvInL = null, ocvExR = null, ocvExL = null, noIam = false, noTarget = false, afrWaiting = false, atmStandIn = false)

/** Highest (and lowest) values since the start of the trip or the last reset. */
data class Peaks(
    val boostBar: Float? = null,
    val rpm: Int? = null,
    val mafGs: Float? = null,
    val loadGRev: Float? = null,
    val speedKmh: Int? = null,
    val intakeC: Int? = null,
    val coolantC: Int? = null,
    val atfC: Int? = null,
    val knockDeg: Float? = null,
    val leanAfrUnderBoost: Float? = null,
    val sinceMs: Long = System.currentTimeMillis(),
) {
    val empty: Boolean get() = copy(sinceMs = 0L) == Peaks(sinceMs = 0L)

    /** The peaks of both, since the earlier of them. */
    fun with(o: Peaks): Peaks {
        fun f(a: Float?, b: Float?) = if (a == null) b else if (b == null) a else maxOf(a, b)
        fun i(a: Int?, b: Int?) = if (a == null) b else if (b == null) a else maxOf(a, b)
        return Peaks(f(boostBar, o.boostBar), i(rpm, o.rpm), f(mafGs, o.mafGs), f(loadGRev, o.loadGRev), i(speedKmh, o.speedKmh),
            i(intakeC, o.intakeC), i(coolantC, o.coolantC), i(atfC, o.atfC), listOfNotNull(knockDeg, o.knockDeg).minOrNull(),
            f(leanAfrUnderBoost, o.leanAfrUnderBoost), minOf(sinceMs, o.sinceMs))
    }
}

/**
 * Watches the engine between polls: reads IAM and the knock corrections, estimates the oil temperature, keeps
 * the turbo cool-down, the thermostat (warm-up time) and the peak values.
 * The other warnings (knock, mixture, boost, idle, overheating and coolant rise, ATF) are the [analyzer]'s rules. Warnings go
 * through [Alerts].
 */
class EngineGuard {
    /** The rules from docs/knowledge; fed with every sample and what the guard worked out. */
    var analyzer: Analyzer? = null
    /** For the ROM base lookup (turbo or not by the ECU's ROM ID). */
    var ctx: android.content.Context? = null
    private var romIdSeen: String? = null
    private var romTurbo = false

    private var avail: List<RrParam>? = null
    private var roles = emptyMap<String, RrParam>()
    /** Merged frames were left out since the rules last saw a frame: told to them with the next one. */
    private var skippedMerged = false
    /**
     * Another make whose unit has no PID 5C (VW and others keep the oil in their own mode 22 ids): the oil temperature
     * signals of its OBDb set, all asked, the first that answers wins (which id a car has depends on the engine).
     */
    private var oilObdb = emptyList<RrParam>()
    private val oilName = Regex("\\boil temp", RegexOption.IGNORE_CASE)
    private val notOil = Regex("centrifug|transm|gear|start|limit|thresh|correct|exceed|warn|target|specified|switch", RegexOption.IGNORE_CASE)
    private var lastMs = 0L
    private var engineOnSince = 0L
    private var oilEst: Float? = null
    /** Air flow averaged over the last few minutes, g/s: how hard the engine has been working (heats the oil). */
    private var mafAvg = 0f
    private var heat = 0f
    private var cooldownAnnounced = false
    /** The cool-down countdown is on (see [process]): set at a stop after real work, kept until it runs out. */
    private var cooldownShown = false
    private var turboSeen = false
    /** This run's boost is written to Repo.settings.boostRom. */
    private var romBoostSaved = false
    private var boostMs = 0L
    private val turboWatch = kg.forester.sg.data.TurboWatch()
    private var turboWatchCar = ""

    /**
     * Another make over OBD-II: what is known of its turbo now (the stored state, moved on by the PIDs the unit lists and
     * by this sample), written under the settings' lock. Any other car: unknown, which the rules read as no turbo.
     */
    private fun otherTurboState(e: EcuSnapshot): kg.forester.sg.data.TurboState {
        val s = Repo.settings
        if (!(kg.forester.sg.data.CarKind.other.value && Repo.obdMode.value && !s.demo)) return kg.forester.sg.data.TurboState.UNKNOWN
        val stored = s.otherTurbo
        if (stored.car != turboWatchCar) {
            // another car in the same process: nothing of the last one's boost stays (turboSeen is also cleared in reset on SSM)
            if (turboWatchCar.isNotEmpty() && stored.car.isNotEmpty()) { turboSeen = false; boostMs = 0L }
            turboWatchCar = stored.car; turboWatch.reset()
        }
        var st = stored.state
        kg.forester.sg.data.turboFromPids(EcuLink.obd?.supported ?: emptySet())?.let { p ->
            if (p == kg.forester.sg.data.TurboState.TURBO) st = p else if (st == kg.forester.sg.data.TurboState.UNKNOWN) st = p
        }
        st = turboWatch.sample(kg.forester.sg.data.Mono.ms(), st, e.rpm, e.mapKpa, e.atmKpa, e.engineLoadPct, e.openingPct ?: e.throttlePct)
        if (st != stored.state) s.updateOtherTurbo { it.with(if (it.state == kg.forester.sg.data.TurboState.TURBO) it.state else st) }
        return st
    }
    private var iamStart: Float? = null
    private var iamLogged = false
    /** The ROM whose IAM of 0 the journal has been told about (see [iamZeroNote]). */
    private var iamZeroTold: String? = null
    private var coldStartMs = 0L
    private var movingMsSinceCold = 0L
    private var warmupMin: Float? = null
    private var thermostatWarned = false
    /** Warm once this drive: a winter highway's dip under the warm line is no cold engine. */
    private val warmLatch = WarmLatch()
    /** The trip's averages of the card values (Repo.tripAvg), handed out once a second. */
    private val tripStats = kg.forester.sg.data.TripStats()
    private var avgShownMs = 0L
    /** The engine turned at the last sample (and it was in the same session): the next running one is no start. */
    private var wasRunning = false
    private var maintenanceChecked = 0L
    private var features = -1
    private var custom = -1
    private var pendingHours = 0.0
    private var camSkewMs = 0L

    /** The RomRaider parameters the guard reads, chosen from what this ROM has (first match wins). */
    private fun chooseRoles(all: List<RrParam>) {
        // without the ROM's own values that proved wrong (RomTrust): the standard ones take their roles
        val list = if (trust.dropped.isEmpty()) all else all.filter { it.id !in trust.dropped }
        // the driver's own address for a role comes first: it is there because the base had none (or a wrong one);
        // then a role given to a parameter of the driver's own RomRaider file (one under RomRaider's id needs none)
        val own = kg.forester.sg.data.EcuDefs.roles() + kg.forester.sg.data.CustomParams.roles()
        fun pick(role: String, vararg ids: String) =
            (listOfNotNull(own[role]) + ids).firstNotNullOfOrNull { id -> list.firstOrNull { it.id == id } }
        val knock = Repo.settings.feature("knock")
        val rawInit = Repo.ecuInitRaw.value
        fun byHand(p: RrParam) = kg.forester.sg.data.EcuCaps.byHand(rawInit, p)
        roles = listOfNotNull(
            pick("iam", "P90", "E31", "E96", "E111", "E1")?.takeIf { knock }?.let { "iam" to it },
            pick("fbkc", *FBKC_IDS)?.takeIf { knock }?.let { "fbkc" to it },
            pick("flkc", "P91", "E41", "E95", "E101", "E12")?.takeIf { knock }?.let { "flkc" to it },
            pick("learned", "P29", "P153")?.takeIf { knock }?.let { "learned" to it },
            pick("target", "E36", "E90", "E120", "E6")?.let { "target" to it },
            // the AFR the ECU asks for (Final Fueling Base, else the primary open-loop enrichment): shown beside the
            // measured one when the mixture goes lean on boost; 2–4 bytes more per poll, so a turbo car only
            pick("afrTarget", "E123", "E124", "E115", "E84", "E85", "E74")?.takeIf { Repo.carTurbo.value }?.let { "afrTarget" to it },
            // another car's own oil sensor, if its unit reports the standard PID 5C
            pick("oil", "P122", "OBD_5C")?.let { "oil" to it },
            pick("latG", "P172")?.let { "latG" to it },
            // the exhaust temperature where this ECU lists the sensor (its capability bit): a metric of its own (Metrics.ofParam), one byte more per poll
            pick("egtEcu", *kg.forester.sg.ssm.RomRaider.ECU_EGT.toTypedArray())?.let { "egtEcu" to it },
            // the ROM's own manifold pressure, wider than the standard single byte (0–255 kPa absolute = 1.53 bar of boost)
            pick("mapAbs", "E51", "E129", "E20", "E88", "E98")?.let { "mapAbs" to it },
            pick("mapRel", "E113", "E72")?.let { "mapRel" to it },
            pick("mapRelSea", "E21", "E89")?.let { "mapRelSea" to it },
            // the A/F correction and learning at about 0.01 % a step (the standard bytes 0x09/0x0A step 0.78 %): the 2-byte
            // ones, 2 bytes more per poll each; the 4-byte floats (E81, E48) only where the driver polls them anyway
            pick("afCorrHi", "E82", "E30")?.let { "afCorrHi" to it },
            pick("afLearnHi", "E83", "E17")?.let { "afLearnHi" to it },
            pick("yaw", "P171")?.let { "yaw" to it },
            // the radiator fan relays as the ECU switches them (switch bits at 0x65), or its fan duty on later ECUs
            pick("fan1", "S28")?.let { "fan1" to it },
            pick("fan2", "S29")?.let { "fan2" to it },
            pick("fan3", "S27")?.let { "fan3" to it },
            pick("fanPct", "P92")?.let { "fanPct" to it },
            // the A/C compressor signal: the same switch byte as the fan relays, no extra read
            pick("ac", "S26")?.let { "ac" to it },
            // the gear the ECU works out (some ROMs): the spool point and gear slip by gear on a manual
            pick("gearEcu", "E25", "E59")?.let { "gearEcu" to it },
            // the misfire counters per cylinder (Roughness Monitor, capability byte 55: about 2005+ ROMs): 4 bytes more
            // per poll on a four (6 on the H6), where the ROM lists them
            // (not from a capability bit set by hand: an address the ECU lacks may sit on live RAM, whose changes would
            // count as misfires; the counters stay on «Датчики» for the driver to judge)
            *MISFIRE_IDS.withIndex().map { (i, id) -> pick("mf${i + 1}", id)?.takeIf { !byHand(it) }?.let { "mf${i + 1}" to it } }.toTypedArray(),
            // an H6's second bank A/F correction (one A/F sensor a bank): one byte more per poll, six cylinders only
            pick("afCorr2", "P5")?.takeIf { FuelCalc.cylinders == 6 }?.let { "afCorr2" to it },
            // the MAF sensor's own voltage: its 5 V ceiling on a tuned turbo car; one byte more per poll, a turbo only
            pick("mafV", "P18")?.takeIf { Repo.carTurbo.value && !byHand(it) }?.let { "mafV" to it },
            // the fuel pump duty the ECU commands (A-04): at its top on boost with a lean mixture; one byte more per poll, a turbo only
            pick("fpDuty", "P47")?.takeIf { Repo.carTurbo.value && !byHand(it) }?.let { "fpDuty" to it },
            // a diesel's injection quantity (EE20): its fuel count; 2 bytes more per poll, a diesel only
            pick("injQty", "P156")?.takeIf { kg.forester.sg.ssm.Fuel.diesel }?.let { "injQty" to it },
            // Knock Sum per cylinder (SH, 20X ROMs): 16 bytes more per poll, so only when asked for in «Откаты и наддув»
            *(1..4).map { n -> pick("ks$n", "E${164 + n}")?.takeIf { knock && Repo.settings.knockSums }?.let { "ks$n" to it } }.toTypedArray(),
            // the real camshaft angles (EJ20X, addresses from Zombie47): the standard AVCS parameter stops at 0°
            pick("camInL", "Z1")?.let { "camInL" to it },
            pick("camInR", "Z2")?.let { "camInR" to it },
            pick("camExL", "Z3")?.let { "camExL" to it },
            pick("camExR", "Z4")?.let { "camExR" to it },
            // «AVCS: обе стороны»: the left intake (the standard AVCS byte 0x3C is the right one) and the exhausts where
            // the ECU lists them (its capability bits, RomRaider.available): 1 to 3 bytes more per poll, so only when asked
            *avcsRoles(Repo.settings.avcsBoth).mapNotNull { (role, id) -> pick(role, id)?.let { role to it } }.toTypedArray(),
            // «ШДК на входе второй лямбды»: the rear O2 input's voltage, 2 bytes more per poll, so only when asked
            pick("rearO2", kg.forester.sg.data.RearWb.PARAM)?.takeIf { Repo.settings.rearWb }?.let { "rearO2" to it },
            // «Ток клапанов AVCS»: the valve currents the ECU gives (its bits, or AvcsProbe's read), 1 to 4 bytes more per poll
            *ocvRoles(Repo.settings.avcsCurrent).mapNotNull { (role, id) -> pick(role, id)?.let { role to it } }.toTypedArray(),
            // «Запись лога кнопкой обогрева»: the switch byte 0x64, one address for all eight bits, only while the option is on
            *DefogLog.SWITCHES.mapNotNull { (bit, id) -> pick("sw64_$bit", id)?.takeIf { Repo.settings.logByDefogger }?.let { "sw64_$bit" to it } }.toTypedArray(),
        ).toMap() + CustomParam.STAND_IN.mapNotNull { r -> pick(r)?.let { r to it } }
        kg.forester.sg.data.PollPace.roleIds = roles.mapValues { it.value.id }
        if ("iam" in roles) Repo.settings.iamEcu16 = kg.forester.sg.data.IamScale.whole(list.map { it.id }.toSet(), Repo.ecuInit.value?.romId)
        // «Engine oil temperature» first, then «Oil temperature», then the rest (measured, pulse sensor, calculated…)
        oilObdb = if (roles["oil"] != null) emptyList() else list
            .filter { it.id.startsWith(kg.forester.sg.ssm.Obdb.PREFIX) && it.units == "°C" && oilName.containsMatchIn(it.name) && !notOil.containsMatchIn(it.name) }
            .sortedBy { p -> val n = p.name.trim().lowercase(); if (n == "engine oil temperature") 0 else if (n == "oil temperature") 1 else 2 }
            .take(6)
        Repo.internalWatch.value = (roles.values.map { it.id } + oilObdb.map { it.id }).toSet()
    }

    fun role(name: String): RrParam? = roles[name]

    /** This ROM's extended values against the standard ones. */
    val trust = RomTrust()

    /** A sample as the ECU gives it, before [withDirectMap]: the ROM's own values just read are held against it (see [RomTrust]). */
    fun judgeRom(e: EcuSnapshot, now: Long) {
        if (!trust.judge(e, now, Repo.rrAvailable.value)) return
        kg.forester.sg.ssm.SsmTrace.log(trust.note, keep = true)
        Repo.rrDistrust.value = trust.dropped
        Repo.rrValues.update { it - trust.dropped }
        avail = null // the roles are chosen again with this sample
    }

    /**
     * The ids of the «AVCS: обе стороны» and «Ток клапанов AVCS» roles now read: logged in a column of their own, unlike
     * the other internal ones.
     */
    fun avcsIds(): Set<String> = (AVCS_ROLES.keys + OCV_ROLES.keys).mapNotNull { roles[it]?.id }.toSet()

    /**
     * Left and right camshafts of the same kind sit at the same angle on a warm idle and a steady cruise (the EJ20X's real
     * angles, else the standard advance angles of «AVCS: обе стороны»). One of them 12° or more off
     * for 15 s (a few degrees apart is normal; Zombie47's case: exhausts 63.5° and 81.9°): the timing belt has jumped a tooth on that side (about 15–20° on EJ20X), or its AVCS valve is stuck. A
     * value outside −60…120° is a wrong address, not a cam.
     */
    private fun camCheck(inL: Float?, inR: Float?, exL: Float?, exR: Float?, e: EcuSnapshot, dt: Float, warmC: Int = 75) {
        fun ok(x: Float?) = x != null && !x.isNaN() && x in -60f..120f
        val skewIn = if (ok(inL) && ok(inR)) kotlin.math.abs(inL!! - inR!!) else 0f
        val skewEx = if (ok(exL) && ok(exR)) kotlin.math.abs(exL!! - exR!!) else 0f
        camSkewMs = if (camSteady(e, warmC) && maxOf(skewIn, skewEx) >= CAM_SKEW_DEG) camSkewMs + (dt * 1000).toLong() else 0L
        if (camSkewMs < 15_000L) return
        val (kind, l, r) = if (skewEx >= skewIn) Triple("выпускные", exL!!, exR!!) else Triple("впускные", inL!!, inR!!)
        val six = Repo.ecuInit.value?.romId?.let { kg.forester.sg.ssm.EngineId.fromRomId(it)?.cylinders } == 6
        Alerts.raise("camSkew", camSkewText(kind, l, r, six), Alerts.Level.WARN, 6 * 3600_000L)
    }

    /**
     * [e] with the manifold pressure from the ROM's direct parameter when it has one (4-byte float or 2-byte): the
     * standard address is one byte, 0–255 kPa absolute, so above ~1.53 bar of boost it sticks at 255. And the knock
     * correction from the FBKC when that pulls deeper than the standard byte.
     */
    fun withDirectMap(e: EcuSnapshot): EcuSnapshot {
        val rr = Repo.rrValues.value
        val mono = kg.forester.sg.data.Mono.ms()
        val ages = kg.forester.sg.data.RrAge
        fun v(role: String) = roles[role]?.let { rr[it.id] }?.toFloat()
        // the driver's own address for a value: nothing once it has not been read for a while
        fun own(role: String) = roles[role]?.takeIf { !ages.old(it.id, now = mono) }?.let { v(role) }
        // which of the ROM's own pressures there is, and whether its number is of this moment. One that is left out of the
        // stream is read apart every 15 to 45 s, and until 1.0-beta29 its last number stood over the live standard byte:
        // the boost of SVCDLGHS (2026-12-26) froze at −0.34 and −0.54 bar with 2.1 g/rev at 4500 rpm
        fun kpa(role: String): Float? = when (role) {
            "mapAbs" -> v(role)
            // on the barometer the boost is counted from: an impossible 150 kPa here and its stand-in there made 0.5 bar of nothing
            "mapRel" -> v(role)?.let { r -> atmOf(v("atm") ?: e.atmKpa, stillMapKpa, Repo.gps.value?.altitudeM)?.let { it + r } }
            else -> v(role)?.let { it + 101.325f }
        }?.takeIf { it in 10f..450f }
        val from = PRESSURE_ROLES.firstOrNull { kpa(it) != null }
        val live = from != null && roles.getValue(from).id.let { id ->
            val withSamples = directLive.sample(id, ages.at(id))
            if (e.mapKpa == null) !ages.old(id, now = mono) else withSamples
        }
        if ((e.mapKpa ?: 0f) >= MAP_NEAR_TOP) mapHigh = true
        // the standard byte is enough to its last kPa until it nears its top: in turns the four bytes of the ROM's own
        // pressure in every round cost the needles a tenth of their pace
        directRole = from.takeIf { mapHigh || e.mapKpa == null }
        val abs = if (live) kpa(from!!) else null
        mapLimit(e, abs != null)
        // the live pull comes from the FBKC when there is one: the standard byte 0x22 is the knock correction advance
        // (with the base advance in it), so it hides a pull on some ROMs (a 16-bit 572 keeps it at 0) and shows one
        // from the learned FLKC alone on others
        val fbkc = recent("fbkc", rr, mono)?.takeIf { it in -16f..2f }
        // plus the learned FLKC, as up to 0.9-beta32: a pull the ECU keeps holding is a pull too, and the FLKC alarms
        // fired while the widget sat at 0 (kubek19, Forester XT)
        val flkc = recent("flkc", rr, mono)?.takeIf { it in -16f..2f }
        // (the ROM's own not read lately: of the standard byte only a pull, its plus is the advance)
        val p23 = if (fbkc == null && "fbkc" in roles) e.knockDeg?.coerceAtMost(0f) else e.knockDeg
        val ownFbkc = !kg.forester.sg.ssm.RomRaider.borrowed(roles["fbkc"])
        // (without the ROM's own FBKC a learned pull at a sibling's address is no proof: that address may be wrong too)
        val held = flkc?.takeIf { fbkc != null && ownFbkc || !kg.forester.sg.ssm.RomRaider.borrowed(roles["flkc"]) }
        val knock = livePull(p23, fbkc, ownFbkc, held)
        // the driver's own values for what the ECU doesn't give or gives wrong (old JECS units); a reading out of
        // range is a wrong address or formula and leaves the ECU's value
        val afr = own("afr")?.takeIf { it in 6f..25f }
            // a wideband on the SensorBox stands in for the ECU's own only where it has none (or sends a constant 14.7)
            ?: kg.forester.sg.data.SensorBox.roleHeld("afr", e.timeMs, 2000L)?.takeIf { (e.lambda == null || RulesHost.noWideband.value) && it in 6f..25f }
        val map = abs ?: e.mapKpa
        // the fine trims, where the ROM gives them and they agree with the standard bytes (a wrong address never moves one)
        // (and read with it: a fine trim of half a minute ago within the 3 % kept the live one from moving at all)
        fun fine(role: String, other: String, std: Int): Float? {
            val id = roles[role]?.id ?: other
            val at = ages.at(id)
            return if (at != null && mono - at > e.ageMs(std) + FINE_MS) null else rr[id]?.toFloat()
        }
        val afCorr = fineTrim(fine("afCorrHi", "E81", EcuParams.AF_CORR), e.afCorrPct, 3f, !kg.forester.sg.ssm.RomRaider.borrowed(roles["afCorrHi"]))
        val afLearn = fineTrim(fine("afLearnHi", "E48", EcuParams.AF_LEARN), e.afLearnPct, 1.6f, !kg.forester.sg.ssm.RomRaider.borrowed(roles["afLearnHi"]))
        // with the engine stopped the manifold sits at the atmosphere: the best stand-in for a missing barometer
        if ((e.rpm ?: 0) < 100 && map != null && map in ATM_OK) stillMapKpa = map
        atmRaw = v("atm") ?: e.atmKpa
        val baro = atmRaw
        val atm = atmOf(atmRaw, stillMapKpa, Repo.gps.value?.altitudeM)
        // asked with every sample, wanted or not: it follows the engine's starts. A diesel does idle at λ 3 and leaner
        val waits = sensorWake.waits(e, mono, kg.forester.sg.ssm.Fuel.diesel)
        afrWaiting = afr == null && waits
        val out = e.copy(
            mapKpa = map,
            knockDeg = knock,
            mafGs = own("maf")?.takeIf { it in 0f..600f } ?: e.mafGs,
            intakeC = v("iat")?.takeIf { it in -40f..150f }?.let { kotlin.math.round(it).toInt() } ?: e.intakeC,
            coolantC = v("coolant")?.takeIf { it in -40f..150f }?.let { kotlin.math.round(it).toInt() } ?: e.coolantC,
            throttlePct = own("throttle")?.takeIf { it in 0f..100f } ?: e.throttlePct,
            injPwMs = own("injPw")?.takeIf { it in 0f..50f } ?: e.injPwMs,
            timingDeg = own("timing")?.takeIf { it in -30f..70f } ?: e.timingDeg,
            atmKpa = atm,
            atmStandIn = e.atmStandIn || (baro != null && baro !in ATM_OK),
            lambda = afr?.let { it / 14.7f } ?: e.lambda.takeUnless { afrWaiting },
            afCorrPct = afCorr,
            afLearnPct = afLearn,
            injQtyMm3 = own("injQty")?.takeIf { it in 0f..150f } ?: e.injQtyMm3,
            altDutyPct = alive(deadAlt, e.altDutyPct, e, "alternator duty"),
            // a wastegate is dead only if it stays put under boost: at 0 % through a gentle drive it reads a real 0
            wastegatePct = alive(deadWgdc, e.wastegatePct, e, "wastegate duty", busy = (e.gaugeKpa ?: 0f) >= 30f, known = Repo.ssm1.value != null),
            pedalPct = alive(deadPedal, e.pedalPct, e, "accelerator pedal"),
            avcsDeg = stuckInR.feed(e.avcsDeg, e.rpm),
        )
        return if (out == e) e else out
    }

    /** Whether the ROM's own pressure comes with the samples ([withDirectMap]). */
    private val directLive = LiveWith()
    /** The standard pressure byte has been near its top in this run: the ROM's own, wider one is read as fast from then on. */
    private var mapHigh = false

    /** [role]'s value while it is of about this moment: what an alarm judges, or is held against a live one. */
    private fun recent(role: String, rr: Map<String, Double>, now: Long = kg.forester.sg.data.Mono.ms()): Float? =
        roles[role]?.takeIf { !kg.forester.sg.data.RrAge.old(it.id, kg.forester.sg.data.RrAge.SIDES_MS, now) }?.let { rr[it.id] }?.toFloat()

    /** The misfire counters as read, 1st cylinder first; null where this ROM has none (or not the 1st and 2nd). */
    private fun misfireCounts(v: (String) -> Float?): List<Int?>? {
        // no more than the engine has: an EJ's ROM listing «cylinder 5» gives no fifth cylinder
        val n = minOf(MISFIRE_IDS.indices.count { roles["mf${it + 1}"] != null }, FuelCalc.cylinders)
        if (n < 2) return null
        val counts = (1..n).map { i -> v("mf$i")?.takeIf { it in 0f..255f }?.toInt() }
        // 0xFF from every one: an ECU without the counters (its capability bit says otherwise)
        return if (kg.forester.sg.data.Unread.misfires(counts)) counts.map { null } else counts
    }

    /** When the AFR the ECU asks for was last read, by [kg.forester.sg.data.Mono]. */
    @Volatile private var targetAfrMs = Long.MIN_VALUE / 2

    /** The watched parameters [ids] have just been read from the engine unit. */
    fun paramsRead(ids: Set<String>) { roles["afrTarget"]?.let { if (it.id in ids) targetAfrMs = kg.forester.sg.data.Mono.ms() } }

    /** The A/F sensor is not up to temperature yet ([SensorWake], [sensorCold]). */
    private var afrWaiting = false
    private val sensorWake = SensorWake()

    /** The barometer as read, before a stand-in takes the place of an impossible one ([atmOf]), kPa. */
    private var atmRaw: Float? = null

    /** The manifold pressure last seen with the engine stopped, kPa: the atmosphere where the ECU's barometer is missing. */
    private var stillMapKpa: Float? = null

    /** Values some ECUs answer for and never fill (see [kg.forester.sg.ssm.DeadValue]): «—», not a constant 0. */
    private val deadAlt = kg.forester.sg.ssm.DeadValue(zeroIsNone = true)
    private val deadWgdc = kg.forester.sg.ssm.DeadValue()
    private val deadPedal = kg.forester.sg.ssm.DeadValue()
    private val stuckInR = kg.forester.sg.ssm.StuckAngle()
    private val stuckInL = kg.forester.sg.ssm.StuckAngle()
    private val stuckExL = kg.forester.sg.ssm.StuckAngle()
    private val stuckExR = kg.forester.sg.ssm.StuckAngle()

    private fun alive(d: kg.forester.sg.ssm.DeadValue, v: Float?, e: EcuSnapshot, name: String, busy: Boolean? = null, known: Boolean = false): Float? {
        val was = d.dead
        val seen = d.seen
        val out = d.feed(v, e.rpm, kg.forester.sg.data.Mono.ms(), busy, known)
        // no log has it yet: the first ECU that reports it should show in one
        if (d === deadAlt && d.seen && !seen) {
            kg.forester.sg.data.Unread.altReported = true
            kg.forester.sg.ssm.SsmTrace.log("$name: this ECU reports it, first %.1f".format(v))
        }
        if (d.dead != was) kg.forester.sg.ssm.SsmTrace.log(if (d.dead) "$name: the same %.1f for 5 min from idle to ${if (busy != null) "boost" else "2500 rpm"}${if (known) "" else ", shown as «—»"}".format(v) else "$name: moves again")
        return out
    }

    /** Since when the standard MAP byte sits at its top (0 = it doesn't). */
    private var mapTopMs = 0L

    /**
     * The standard manifold pressure is one byte, 0–255 kPa absolute (SSM 0x0D, OBD-II PID 0B): held at 255 for a
     * second with no wider parameter to take instead, the boost above ~1.5 bar is not seen, and the driver is told
     * once in a while that the peaks shown are the byte's limit, not the turbo's.
     */
    private fun mapLimit(e: EcuSnapshot, direct: Boolean) {
        // a sports ECU's MAP on the CAN is two bytes: 255 kPa is a real reading there
        if (!mapAtLimit(e.mapKpa, direct || kg.forester.sg.data.CanEcu.active)) { mapTopMs = 0L; return }
        val now = kg.forester.sg.data.Mono.ms()
        if (mapTopMs == 0L) mapTopMs = now
        if (now - mapTopMs < 1000L) return
        Alerts.raise("mapLimit", "Давление во впуске упёрлось в 255 кПа: это предел стандартного параметра (один байт), наддув выше " +
            "примерно 1,5 бар он не показывает, и пик наддува занижен. Если ЭБУ отдаёт прямой параметр давления (у Subaru E51, E20, E88, E98), " +
            "приложение возьмёт его само", Alerts.Level.INFO, 12 * 3600_000L, speak = false)
    }

    /** Role → the parameter id read for it (IAM, FBKC…), for the log: those already have a column of their own. */
    fun roleIds(): Map<String, String> = roles.mapValues { it.value.id }

    /** Role → the addresses read for it: the dots of the cards go by them ([kg.forester.sg.data.PollPace]). */
    fun roleAddresses(): Map<String, IntArray> = roles.mapValues { it.value.addresses }

    /** The rail's height over the manifold at idle, learnt each drive; what it should stay at under boost. */
    private var fuelDpIdle: Float? = null
    private var fuelDpLowSince = 0L

    /**
     * Fuel pressure from the box (or a CAN channel with that role) against the manifold: a return-type regulator
     * keeps their difference the same at idle and under boost. Under boost 0.5 bar or more below what it was at idle,
     * for 2 s: the pump or the regulator is not keeping up, and the mixture goes lean exactly when it matters.
     */
    private fun fuelPressure(now: Long, rpm: Int, gaugeKpa: Float?, dt: Float) {
        val gauge = gaugeKpa ?: return
        val dp = kg.forester.sg.data.Derived.fuelDiffBar(kg.forester.sg.data.SensorBox.roleBar("fuelP"), gauge) ?: return
        // averaged over ~5 s of idle, by time (0.05 a sample at the plain polling's 4 a second)
        if (rpm in 600..1100 && gauge < -30f) fuelDpIdle = fuelDpIdle?.let { it + (dp - it) * (dt / 5f).coerceAtMost(1f) } ?: dp
        val base = fuelDpIdle ?: return
        val low = gauge > 40f && dp < base - 0.5f
        fuelDpLowSince = if (low) fuelDpLowSince.takeIf { it > 0 } ?: now else 0L
        if (fuelDpLowSince > 0 && now - fuelDpLowSince > 2000)
            Alerts.raise("fuelDp", "Давление топлива не успевает за наддувом: перепад %.1f бар, на холостых был %.1f. Проверьте бензонасос, фильтр и регулятор, смесь под наддувом беднеет"
                .format(dp, base), Alerts.Level.WARN, 10 * 60_000L)
    }

    /** The SensorBox inputs the rules read, by their roles (fuel rail in bar whatever the sensor's unit). */
    private fun boxInput(): BoxInput {
        val box = kg.forester.sg.data.SensorBox
        // the box or an own CAN channel with that role (SensorBox.role), pressures in bar whatever the unit
        return BoxInput(box.roleBar("fuelP"), box.roleBar("oilP"), box.role("iatIn"), box.role("iatOut"), box.role("pumpV"))
    }

    private var oilPLowSince = 0L
    private var oilPZeroSince = 0L

    /** Another make: the factory limits below are not its own, so by what is usual for this car (see [kg.forester.sg.data.OilPressNorm]). */
    private val oilNorm by lazy { kg.forester.sg.data.OilPressNorm.parse(Repo.settings.oilPressNorm) }

    /** The usual pressure when [p] has been far under it, else null. */
    private fun underUsualOil(now: Long, rpm: Int, p: Float, warm: Boolean): Float? {
        oilNorm.forCar(Repo.settings.lastVin + " " + kg.forester.sg.data.SensorBox.roleSource("oilP"))
        val before = oilNorm.revision
        val usual = oilNorm.sample(now, rpm, p, warm)
        if (oilNorm.revision != before) Repo.settings.oilPressNorm = oilNorm.format()
        return usual
    }

    /** Oil pressure and exhaust gas from the SensorBox, when they are wired: the warnings the EJ itself can't give. */
    private fun boxAlarms(now: Long, running: Boolean, rpm: Int, oil: Float?, gaugeKpa: Float?, dt: Float, coolantC: Int? = null) {
        val p = kg.forester.sg.data.SensorBox.roleBar("oilP")
        if (p != null && running && engineOnSince > 0 && now - engineOnSince > 5000) {
            oilPZeroSince = if (p < 0.4f) oilPZeroSince.takeIf { it > 0 } ?: now else 0L
            // the factory minimum on oil at 80°: 98 kPa at 800 rpm, 294 kPa at 5000 (FSM), on a line between
            val min = 0.98f + (rpm - 800).coerceIn(0, 4200) / 4200f * (2.94f - 0.98f)
            val other = kg.forester.sg.data.CarKind.other.value
            val warmOil = oil?.let { it >= 80f } ?: ((coolantC ?: 0) >= 80 && now - engineOnSince > 10 * 60_000L)
            val low = if (other) warmOil && kg.forester.sg.data.OilPressNorm.tooLow(rpm, p) else (oil ?: 0f) >= 70f && p < min * 0.85f
            val usual = if (other && !Repo.demoOn.value) underUsualOil(now, rpm, p, warmOil) else null
            oilPLowSince = if (low) oilPLowSince.takeIf { it > 0 } ?: now else 0L
            if (oilPZeroSince > 0 && now - oilPZeroSince > 1500)
                Alerts.raise("oilPress", "Давления масла почти нет: остановитесь и заглушите мотор", Alerts.Level.DANGER, 60_000L)
            else if (oilPLowSince > 0 && now - oilPLowSince > 5000)
                Alerts.raise("oilPress", "Давление масла %.1f бар, ниже нормы для %d оборотов: проверьте уровень масла".format(p, rpm),
                    Alerts.Level.WARN, 10 * 60_000L)
            else if (usual != null)
                Alerts.raise("oilPress", "Давление масла %.1f бар, а для %d оборотов у вашей машины обычно около %.1f: проверьте уровень масла".format(p, rpm, usual),
                    Alerts.Level.WARN, 10 * 60_000L)
        } else { oilPLowSince = 0L; oilPZeroSince = 0L }
        fuelPressure(now, rpm, gaugeKpa, dt)
        val egt = kg.forester.sg.data.SensorBox.role("egt")
        val egtMax = kg.forester.sg.data.SensorBox.slots.value.firstOrNull { it.role == "egt" }?.warnAbove ?: 900f
        if (egt != null && egt > egtMax) Alerts.raise("egt", "Выхлоп ${egt.toInt()} градусов: сбавьте нагрузку", Alerts.Level.WARN, 2 * 60_000L)
    }

    /**
     * Forget everything learned from the samples so far: called when the demo is switched on or off, so its made-up
     * boost doesn't make an NA car a turbo (and its injectors 380 cc), its heat doesn't keep the turbo timer going.
     */
    fun reset() {
        oilEst = null; mafAvg = 0f; heat = 0f; cooldownAnnounced = false; turboSeen = false; boostMs = 0L
        iamStart = null; iamLogged = false; coldStartMs = 0L; movingMsSinceCold = 0L; warmupMin = null
        thermostatWarned = false; engineOnSince = 0L; lastMs = 0L; romIdSeen = null
        warmLatch.reset(); wasRunning = false
        deadAlt.reset(); deadWgdc.reset(); deadPedal.reset()
        kg.forester.sg.data.Unread.altReported = false
        stuckInR.reset(); stuckInL.reset(); stuckExL.reset(); stuckExR.reset()
        sensorWake.reset()
        analyzer?.reset()
    }

    fun newTrip(now: Long) {
        Repo.peaks.value = Peaks(sinceMs = now)
        Repo.tripRange.value = emptyMap()
        Repo.tableRange.value = emptyMap()
        tripStats.reset()
        Repo.tripAvg.value = emptyMap()
        avgShownMs = 0L
        iamStart = null
        iamLogged = false
        // a red warning the driver switched off comes up once a trip: this is where a trip starts
        Alerts.newTrip()
    }

    /**
     * The roles out of what the units have now, chosen again when that or a switch has changed. Asked at a connection too,
     * before its stream: chosen at the first sample, they came a stream too late, and it was stopped at once to read them.
     */
    fun pickRoles() {
        val list = Repo.rrAvailable.value
        if (list !== avail || features != Repo.featureVersion.value || custom != Repo.customVersion.value) {
            avail = list; features = Repo.featureVersion.value; custom = Repo.customVersion.value; chooseRoles(list)
        }
    }

    /**
     * [rules] false: a merged frame of the dyno's fast poll (see [DynoPoll]), for the live state only, not the rules; the
     * marks and the driver's own alarms take from it only what it read itself, [fresh]. [wall] is the sample's time of day,
     * [now] the same moment by [kg.forester.sg.data.Mono]: the engine's running time, the cool-down and every hold go by
     * the one that never leaps.
     */
    fun process(
        e: EcuSnapshot, t: TcuSnapshot?, wall: Long, rules: Boolean = true, now: Long = wall, fresh: Set<String> = emptySet(),
    ) {
        if (!rules) skippedMerged = true
        pickRoles()
        val s = Repo.settings
        val fKnock = s.feature("knock"); val fTurbo = s.feature("turbo")
        val fCool = s.feature("cooling"); val fService = s.feature("service")
        // A long pause in the samples is a key-off: the ECU just goes dark and no sample with the engine stopped comes, so
        // the oil estimate and the warm-up clock of the last drive must not carry over to a cold start (owner's SG,
        // 2026-11-18: 87° of oil after a long stand, falling slowly towards the cold coolant).
        if (newSession(lastMs, now)) { oilEst = null; engineOnSince = 0L; coldStartMs = 0L; movingMsSinceCold = 0L; wasRunning = false; DefogLog.reset() }
        val dt = if (lastMs == 0L) 0f else ((now - lastMs) / 1000f).coerceIn(0f, 2f)
        lastMs = now
        val rpm = e.rpm ?: 0
        val running = rpm > 400
        // engine hours: counted in memory, saved once a minute (flash wear)
        if (running && !s.demo) {
            pendingHours += dt / 3600.0
            if (pendingHours > 1.0 / 60) { s.engineHours += pendingHours; pendingHours = 0.0 }
        }
        if (!running) { engineOnSince = 0L; oilEst = null }
        else if (engineOnSince == 0L) engineOnSince = now
        val rr = Repo.rrValues.value
        fun v(role: String) = roles[role]?.let { rr[it.id] }?.toFloat()
        // a merged frame of the dyno repeats the last full read: no sample of the button
        if (rules) DefogLog.feed(s.logByDefogger, roles["sw64_${DefogLog.BIT}"] != null, DefogLog.SWITCHES.keys.associateWith { v("sw64_$it") })

        // --- IAM and knock corrections
        // a role read from a borrowed or user-typed address can be junk: keep only values that make sense for it
        val iam = v("iam")?.let { iamOf(it, roles["iam"]?.units.orEmpty()) }
        if (iam != null && running && fKnock) {
            if (iamStart == null) iamStart = iam
            if (!iamLogged) { iamLogged = true; if (!s.demo) logIam(wall, iam) }
            val rom = Repo.ecuInit.value?.romId
            if (iam == 0f && !s.demo && now - engineOnSince >= 10_000L && rom != null && rom != iamZeroTold) {
                iamZeroTold = rom
                kg.forester.sg.ssm.SsmTrace.log(iamZeroNote(rom, roles["iam"], v("learned"), roles["learned"], v("fbkc"), v("flkc"), e), keep = true)
            }
        }
        // the real cam angles of the EJ20X addresses first, else the standard advance angles of both sides
        // of this moment only: a left side of half a minute ago beside the live right one is no difference between them
        fun side(role: String) = recent(role, rr)
        val avcsInL = stuckInL.feed(side("avcsInL")?.takeIf { it in AVCS_SANE }, e.rpm)
        val avcsExL = stuckExL.feed(side("avcsExL")?.takeIf { it in AVCS_SANE }, e.rpm)
        val avcsExR = stuckExR.feed(side("avcsExR")?.takeIf { it in AVCS_SANE }, e.rpm)
        val warmRulesC = Warmup.rulesWarmC(s.carMods.thermostat)
        fun ocv(role: String) = side(role)?.takeIf { AvcsProbe.ocvSane(it, roles[role]?.desc?.startsWith(AvcsProbe.NOTE) == true) }
        camCheck(side("camInL") ?: avcsInL, side("camInR") ?: e.avcsDeg?.takeIf { avcsInL != null && it in AVCS_SANE },
            side("camExL") ?: avcsExL, side("camExR") ?: avcsExR, e, dt, warmRulesC)

        val fbkc = side("fbkc")?.takeIf { it in -16f..2f }
        val flkc = side("flkc")?.takeIf { it in -16f..2f }
        val target = targetBoost(e)
        val rearV = side("rearO2")

        // --- turbo heat and cool-down
        val gauge = e.gaugeKpa ?: 0f
        // turbo only after real boost: above 0.15 bar, below 2.5 bar (a junk 0xFF reads +127 kPa), held for 2 s
        boostMs = if (gauge in 15f..250f && (e.rpm ?: 0) > 1500) boostMs + (dt * 1000).toLong() else 0L
        if (boostMs > 2000) turboSeen = true
        // another make: its ECU doesn't say, the PIDs it lists and the boost it really makes do (see OtherTurbo)
        val otherState = otherTurboState(e)
        // turbo by what the ECU says (its ROM ID, a wastegate it reports, boost seen), not by the name typed in the settings
        val init = Repo.ecuInit.value
        if (init?.romId != romIdSeen) {
            romIdSeen = init?.romId
            romBoostSaved = false
            romTurbo = init != null && kg.forester.sg.ssm.EngineId.turbo(ctx, init, s.boostRom == init.romId)
        }
        val sport = kg.forester.sg.data.CanEcu.active
        if (sport && turboSeen && !s.linkTurbo) s.linkTurbo = true
        // real boost reaches the cards too, not only the guard. Another make over OBD-II has its own way (OtherTurbo, applied
        // at the next connection); the demo's boost is no car's
        val obdOther = kg.forester.sg.data.CarKind.other.value && Repo.obdMode.value
        if (turboSeen && !s.demo && !obdOther) {
            if (!Repo.carTurbo.value) {
                s.carTurbo = true
                val tiles = s.homeTiles
                val back = kg.forester.sg.data.HomeLayout.tilesAfterBoost(tiles)
                if (back != tiles) s.homeTiles = back
            }
            if (init != null && !romBoostSaved) { romBoostSaved = true; if (s.boostRom != init.romId) s.boostRom = init.romId }
            // a pre-1999 unit has no init: its ROM is kept the same way, and the boost's card comes at once
            if (init == null) Repo.ssm1.value?.let { m ->
                if (s.boostRom != m.romId) {
                    s.boostRom = m.romId
                    s.oldUnitCards = kg.forester.sg.ssm.SsmP1Defs.homeCards(m.rom.mbs.keys, true)
                }
            }
        }
        // a real boost reading is a turbo in any state: turboSeen stays in, so no TurboState suppresses a boost warning that exists.
        val turboCar = turboSeen || romTurbo || s.demo || (sport && s.linkTurbo) || otherState == kg.forester.sg.data.TurboState.TURBO
        val turbo = fTurbo && turboCar
        val speed = e.speedKmh ?: 0
        val idle = running && rpm < 1300 && speed < 3
        heat = when {
            !running -> (heat - dt * 1.2f).coerceAtLeast(0f)
            turboSeen && gauge in 10f..250f -> heat + dt * (gauge / 40f + if (rpm > 4000) 0.6f else 0.2f) * 2.5f
            idle -> heat - dt * 1.1f
            else -> heat - dt * 0.25f
        }.coerceIn(0f, 100f)
        // the countdown (a big card over the screen) and the voice only after real work, ≈15 s at 0.5 bar or a long
        // pull: from heat 12 one overtake before a traffic light put «не глушите» up at every stop. Once up, it counts
        // down to 12 as before
        if (!(turbo && idle)) cooldownShown = false else if (heat > 60f) cooldownShown = true
        val cooldown = if (cooldownShown && heat > 12f) heat.toInt() else 0
        if (turbo && idle && heat > 60f && !cooldownAnnounced) {
            cooldownAnnounced = true
            Alerts.raise("turbo", "Турбина горячая: дайте мотору поработать на холостых около ${heat.toInt()} секунд перед выключением", Alerts.Level.INFO, 5 * 60_000L,
                banner = false) // the countdown is on screen already
        }
        // the same moment the countdown ends (heat 12): spoken only, the header pill turns green «можно глушить»
        if (cooldownAnnounced && heat <= 12f) {
            cooldownAnnounced = false
            Alerts.clear("turbo")
            if (idle) Alerts.raise("turboOk", "Турбина остыла, можно глушить", Alerts.Level.INFO, 5 * 60_000L, banner = false)
        }
        if (!idle && heat > 60f) cooldownAnnounced = false

        // --- oil temperature and cold engine
        val c = e.coolantC
        // a real sensor: the ECU's own (FA/FB, another car's OBD PID 5C) or one on the SensorBox or a CAN channel
        val oilEcu = v("oil") ?: oilObdb.firstNotNullOfOrNull { rr[it.id] }?.toFloat() ?: kg.forester.sg.data.SensorBox.role("oil")
        e.mafGs?.let { m -> mafAvg += (m - mafAvg) * (dt / 180f).coerceAtMost(1f) }
        // the estimate is the EJ's (its gap over the coolant, its warm-up): another car shows the oil only from a sensor
        val estimate = !kg.forester.sg.data.CarKind.other.value
        if (!estimate) oilEst = null
        val oil = oilEcu ?: if (running && c != null && estimate) {
            // Most EJs have no oil temperature sensor: estimated. The oil lags the coolant by several minutes after a
            // cold start, and once warm it runs hotter than the coolant, the more so the harder the engine works
            // (a stock STI cruising at 105 km/h: oil ~106° at 90–95° coolant; the turbo is cooled by the oil too).
            // owners with a real gauge see the oil at least ~10° over the coolant once warm (drive2 feedback, 2026-10):
            // the gap starts there and grows with the load
            val warmth = ((c - 55) / 20f).coerceIn(0f, 1f) // no gap while the thermostat is still shut
            val gap = (if (turboCar) 10f + 0.3f * mafAvg else 8f + 0.25f * mafAvg).coerceAtMost(35f) * warmth
            val target = c + gap
            val o = oilEst ?: (c - 5f)
            // the driver's correction only on what is shown and judged: the estimate itself keeps its own course
            oilEstimate((o + (target - o) * (dt / 300f).coerceAtMost(1f)).also { oilEst = it }, s.oilCorrection)
        } else null
        // warm by the coolant, as the ECU sees it: every EJ ends its warm-up enrichment at 80° (a colder thermostat: a few
        // degrees under its stamp). Once warm this drive, the radiator's dip under it on a winter highway is no cold
        // engine, and the oil at 75° by a sensor (80° by the estimate, with the coolant near the line) is warm too
        val thermo = s.carMods.thermostat
        val warmC = Warmup.warmC(thermo)
        val cold = warmLatch.cold(running, c, oil, oilEcu == null, warmC, engineStart = running && !wasRunning)
        wasRunning = running
        boxAlarms(now, running, rpm, oil, e.gaugeKpa, dt, c)

        // --- thermostat: warm-up time from a cold start
        if (running && c != null) {
            if (coldStartMs == 0L && c < 45 && engineOnSince != 0L && now - engineOnSince < 120_000L) {
                coldStartMs = now; movingMsSinceCold = 0L; thermostatWarned = false
            }
            if (coldStartMs != 0L) {
                if (speed > 30) movingMsSinceCold += (dt * 1000).toLong()
                if (c >= warmC) {
                    warmupMin = (now - coldStartMs) / 60_000f
                    coldStartMs = 0L
                } else if (fCool && movingMsSinceCold > 20 * 60_000L && c < Warmup.stuckOpenC(thermo) && !thermostatWarned) {
                    thermostatWarned = true
                    Alerts.raise("thermostat", "Мотор не прогревается: 20 минут в движении, а ОЖ всего $c°. Похоже, термостат открыт", Alerts.Level.WARN, 6 * 3600_000L)
                }
            }
        } else if (!running) coldStartMs = 0L

        val atf = t?.atfC
        // the transmission's sample only while fresh: a TCU that stopped answering must not feed a gear frozen at 3
        val tFresh = t?.takeIf { wall - it.timeMs in 0L..TCU_FRESH_MS }
        val tRead = t?.takeIf { wall - it.timeMs in 0L..TCU_OLD_MS }
        val misfires = misfireCounts { v(it) }
        // a rule failing must not cost the guard's own update below
        if (rules) runCatching {
            analyzer?.process(RuleInput(e, tFresh, wall, now, skippedMerged, tRead, iam = if (fKnock) iam else null, fbkc = if (fKnock) fbkc else null, flkc = if (fKnock) flkc else null,
                iamInitial = romIam.initial, iamBoostCut = romIam.boostCut, oilC = oil, turbo = turboCar, targetBoostKpa = target, sportEcu = sport, oldUnit = Repo.ssm1.value != null, box = boxInput(), cold = cold,
                // a stream without its address leaves the last number standing (14.7 of the cruise before the pull)
                targetAfr = roles["afrTarget"]?.takeIf { now - targetAfrMs <= TARGET_FRESH_MS || sport || s.demo }?.let { p -> v("afrTarget")?.let { afrOf(it, p.units) } },
                diesel = kg.forester.sg.ssm.Fuel.current().kind == kg.forester.sg.ssm.FuelSpec.Kind.DIESEL, lpg = Repo.trip.value.lpg?.mode == FuelMode.GAS, other = kg.forester.sg.data.CarKind.other.value,
                mods = s.carMods,
                boostNormCar = if (otherState == kg.forester.sg.data.TurboState.TURBO) s.otherTurbo.car else null,
                fanLow = side("fan1")?.let { it >= 0.5f }, fan = listOf("fan1", "fan2", "fan3").mapNotNull { side(it) }.takeIf { it.isNotEmpty() }?.any { it >= 0.5f } ?: side("fanPct")?.let { it > 5f },
                ac = side("ac")?.let { it >= 0.5f }, knockSums = (1..4).map { v("ks$it") ?: return@map null }.takeIf { l -> l.all { it != null } }?.filterNotNull(),
                ecuGear = side("gearEcu")?.toInt(), automatic = Gears.automatic(s.gearbox), displacementL = ctx?.let { RulesHost.displacement(it) },
                tripPer100 = Repo.trip.value.trip?.takeIf { it.fuelKm >= 20.0 }?.per100?.toFloat(),
                profile = ctx?.let { RulesHost.profile(it) } ?: kg.forester.sg.ssm.EngineProfiles.GENERIC, avcsIdle = RulesHost.avcsIdle, atmRawKpa = atmRaw, romId = Repo.ecuInit.value?.romId,
                misfires = misfires, mafV = side("mafV")?.takeIf { it in 0f..5.2f }, afCorr2Pct = side("afCorr2"),
                fuelPumpPct = side("fpDuty")?.takeIf { it in 0f..100.5f }))
        }.onFailure { kg.forester.sg.ssm.SsmTrace.log("analyzer: $it") }
        // a fast frame of the dyno: the two that can't wait for the next full read, by what it read itself
        else if (fresh.isNotEmpty()) runCatching {
            analyzer?.pullFrame(RuleInput(e, null, wall, now, fbkc = if (fKnock) fbkc else null, turbo = turboCar, sportEcu = sport, mods = s.carMods,
                diesel = kg.forester.sg.ssm.Fuel.current().kind == kg.forester.sg.ssm.FuelSpec.Kind.DIESEL, lpg = Repo.trip.value.lpg?.mode == FuelMode.GAS,
                other = kg.forester.sg.data.CarKind.other.value), fresh)
        }.onFailure { kg.forester.sg.ssm.SsmTrace.log("analyzer: $it") }

        // --- maintenance reminder once a day when driving off
        if (fService && running && (maintenanceChecked == 0L || now - maintenanceChecked > 24 * 3600_000L)) {
            maintenanceChecked = now
            Maintenance.dueText()?.let { Alerts.raise("service", it, Alerts.Level.INFO, 24 * 3600_000L) }
        }

        // --- shift light
        Repo.shift.value = kg.forester.sg.data.RevLights.next(Repo.shift.value, s.shiftLight, s.shiftStyle, rpm,
            // a pre-1999 unit tells no revs above this, and a lamp set higher would never come on
            if (Repo.ssm1.value != null) minOf(s.shiftRpm, kg.forester.sg.ssm.SsmP1Defs.MAX_RPM) else s.shiftRpm)

        val g = Repo.guard.value
        val romRead = roles.isNotEmpty() && Repo.ecuInit.value != null
        Repo.guard.value = GuardState(
            iam = iam, iamStart = iamStart, fbkc = fbkc, flkc = flkc, targetBoostKpa = target,
            learnedDeg = v("learned")?.takeIf { it in -20f..30f },
            oilC = oil, oilEstimated = oilEcu == null, cold = cold, turbo = turbo, turboCar = turboCar, heat = heat, cooldownSec = cooldown,
            warmupMin = warmupMin ?: g.warmupMin, warmC = warmC,
            avcsInL = avcsInL, avcsExL = avcsExL, avcsExR = avcsExR,
            rearO2V = rearV, afrExt = kg.forester.sg.data.RearWb.afr(rearV, s.rearWb0, s.rearWb5),
            avcsOthersMissing = s.avcsBoth && AVCS_ROLES.keys.none { it in roles } && roles.isNotEmpty(),
            avcsOthersOld = s.avcsBoth && AVCS_ROLES.keys.any { r -> roles[r]?.let { kg.forester.sg.data.RrAge.old(it.id, kg.forester.sg.data.RrAge.SIDES_MS) } == true },
            ocvInR = ocv("ocvInR"), ocvInL = ocv("ocvInL"), ocvExR = ocv("ocvExR"), ocvExL = ocv("ocvExL"),
            thermostat = when {
                coldStartMs != 0L -> "прогрев: ${(now - coldStartMs) / 60_000} мин, ОЖ ${c ?: "—"}°"
                warmupMin != null -> "последний прогрев до %d°: %.0f мин".format(warmC, warmupMin)
                else -> ""
            },
            atmStandIn = atmRaw?.let { it !in ATM_OK } == true, afrWaiting = afrWaiting,
            coolantMax = maxOf(g.coolantMax ?: Int.MIN_VALUE, c ?: Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE },
            atfMax = maxOf(g.atfMax ?: Int.MIN_VALUE, atf ?: Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE },
            misfires = misfires,
            noIam = romRead && "iam" !in roles, noTarget = romRead && "target" !in roles,
        )
        if (rules) {
            skippedMerged = false
            // (in one step: «Сбросить мин/макс» comes from the screen's thread)
            Repo.peaks.update { peaksWith(it, e, t) }
            updateRange(e, t, now)
            val ctx = kg.forester.sg.ui.ScreenRenderer.ctxNow()
            updateTableRange(ctx, rpm)
            customAlarms(ctx, now)
        } else if (fresh.isNotEmpty()) {
            Repo.peaks.update { peaksWith(it, e, t, merged = true) }
            updateRange(e, t, now, fresh)
            val ctx = kg.forester.sg.ui.ScreenRenderer.ctxNow()
            updateTableRange(ctx, rpm, fresh)
            customAlarms(ctx, now, fresh)
        }
    }

    private var wantsKey: List<Any?>? = null
    private var wants = SlowPoll.Wants()

    /**
     * How often plain requests in turns ask for each of [watched] (see [SlowPoll] and [wantsOf]); [ticked] the ids the
     * driver chose. The same object while nothing it is made from changes.
     */
    internal fun pollWants(kline: Boolean, watched: List<RrParam>, ticked: Set<String>): SlowPoll.Wants {
        val rates = kg.forester.sg.data.PollRates.chosen.value
        val key = listOf(kline, watched, ticked, roles, directRole, rates)
        if (key != wantsKey) {
            wantsKey = key
            wants = wantsOf(roles, watched, ticked, kline, directRole, rates)
            kg.forester.sg.data.RrAge.rare = watched.filter { p -> p.addresses.isNotEmpty() && p.addresses.all { it in wants.rare } }.map { it.id }.toSet()
        }
        return wants
    }

    /** The role the manifold pressure of the last sample came from, null when it was the standard byte (see [withDirectMap]). */
    private var directRole: String? = null

    /**
     * The guard's few safety-critical values that stream on while the rest of the watched list is read apart (see
     * StreamExtras.guardIn): the knock FBKC, FLKC and IAM, then the boost and the AFR the ECU asks for (see [streamRolesOf]).
     */
    fun streamRoles(): List<RrParam> = streamRolesOf(roles, mapHigh)

    /** The rest of [watched], the most wanted first: what a stream with room for some of them takes (StreamExtras.moreRoom). */
    internal fun streamMore(watched: List<RrParam>, ticked: Set<String>): List<RrParam> {
        val w = pollWants(true, watched, ticked)
        fun rank(p: RrParam) = when {
            p.addresses.any { it in w.every } -> 0
            p.id == roles["target"]?.id || p.id == roles["afrTarget"]?.id -> 1
            p.addresses.all { it in w.rare } -> 6
            p.id in ticked -> 2
            p.addresses.any { it in w.medium } -> 3
            p.addresses.all { it in w.calm } -> 5
            else -> 4
        }
        return watched.sortedBy { rank(it) }
    }

    /** The camshafts beside the right intake, and with [level] 2 their valves' currents: they stream next to it (StreamExtras.sides). */
    fun sideRoles(level: Int): List<RrParam> = sideRolesOf(roles, level)

    /**
     * What plain requests for the whole list read in the slow round only, about once a second (EcuService, SlowRound): the
     * misfire counters, whose rises MisfireWatch counts over a minute. Requests in turns have [pollWants].
     */
    fun slowRoles(): List<RrParam> = SLOW_ROLES.mapNotNull { roles[it] }

    /**
     * What of this ROM's own values the dyno's short list can carry: the FBKC (one borrowed from a sibling ROM doesn't
     * count, its live pull needs the stale P23 too), the direct manifold pressure, the wideband on the rear O2 input (the
     * driver who has one looks at a pull's mixture by it), and the mixture the ECU asks for where the driver ticked it on
     * «Датчики»: beside the measured one it tells a late sensor from a late ECU.
     */
    class FastRoles(val fbkc: RrParam?, val map: RrParam?, val rear: RrParam?, val asked: RrParam?, private val named: Set<String>) {
        val all get() = listOfNotNull(fbkc, map, rear, asked)

        /** [DynoPoll.freshIds] of a short frame [short] in which those of [got] came. */
        fun fresh(short: EcuSnapshot, got: Collection<RrParam>): Set<String> {
            val ids = DynoPoll.freshIds(short, fbkc?.takeIf { it in got }?.id, map?.takeIf { it in got }?.id, ownMap = map != null,
                ownKnock = "fbkc" in named, own = named intersect kg.forester.sg.data.CustomParam.STAND_IN.toSet())
            return ids + listOfNotNull(rear, asked).filter { it in got }.map { "rr:${it.id}" } + (if (rear != null && rear in got) setOf("rearO2", "afrExt") else emptySet())
        }
    }

    fun fastRoles() = FastRoles(roles["fbkc"]?.takeIf { !kg.forester.sg.ssm.RomRaider.borrowed(it) }, fastMap(roles), roles["rearO2"],
        roles["afrTarget"]?.takeIf { it.id in Repo.settings.watchIds }, roles.keys.toSet())

    /** Min / max of every home card value over the trip (like BtSSM), only while the engine runs; of a merged frame what it read, [fresh]. */
    private fun updateRange(e: EcuSnapshot, t: TcuSnapshot?, nowMs: Long, fresh: Set<String>? = null) {
        if ((e.rpm ?: 0) < 400) return
        val now = rangeSample(e, t, Repo.trip.value, Repo.gps.value, Repo.guard.value)
        Repo.tripRange.update { rangeWith(it, now, fresh) }
        // the averages are by samples: a pull's short frames, 30 a second, would weigh more than the drive around it
        if (fresh != null) return
        for ((k, v) in now) tripStats.add(k, v)
        // an average moves with every sample: the screens get it once a second, their digits no faster than that
        if (nowMs - avgShownMs >= 1000L || nowMs < avgShownMs) {
            avgShownMs = nowMs
            Repo.tripAvg.value = tripStats.averages()
        }
    }

    private var tableLayouts: List<String> = emptyList()
    private var tableIds: Set<String> = emptySet()

    /** Min / max over the trip of the «Таблица» card's values that no card of their own keeps, as shown. */
    private fun updateTableRange(m: kg.forester.sg.ui.MetricCtx, rpm: Int, fresh: Set<String>? = null) {
        if (rpm < 400) return
        val layouts = listOf(Repo.homeTiles.value, Repo.myTiles.value, Repo.driveTiles.value)
        if (layouts != tableLayouts) {
            tableLayouts = layouts
            tableIds = kg.forester.sg.data.TableCfg.idsIn(layouts) - RANGE_KEYS
        }
        val old = Repo.tableRange.value
        var next: HashMap<String, Pair<Float, Float>>? = null
        for (id in tableIds) {
            if (fresh != null && !DynoPoll.isFresh(id, fresh)) continue
            val ind = kg.forester.sg.ui.Metrics.of(id, avail.orEmpty()) ?: continue
            val v = ind.read(m)?.takeIf { !it.isNaN() } ?: continue
            val key = tableKey(ind)
            val r = old[key]
            if (r != null && v in r.first..r.second) continue
            (next ?: HashMap(old).also { next = it })[key] = if (r == null) v to v else minOf(r.first, v) to maxOf(r.second, v)
        }
        // reset meanwhile: this sample is left out, the next one starts anew
        next?.let { Repo.tableRange.compareAndSet(old, it) }
    }

    private val alarmWatch = kg.forester.sg.data.AlarmWatch()
    private val unitsTold = HashSet<Int>()

    /** «Свои тревоги»: the driver's own limits, judged on the values as shown; on a merged frame those of what it read, [fresh]. */
    private fun customAlarms(m: kg.forester.sg.ui.MetricCtx, now: Long, fresh: Set<String>? = null) {
        val list = Repo.customAlarms.value
        alarmWatch.keep(list.mapTo(HashSet()) { it.id }).forEach { Alerts.clear("custom$it") }
        // the first seconds after the start: the oil pressure is still coming up
        val runs = engineOnSince > 0L && now - engineOnSince > 5000L
        for (kept in list) {
            // an old value is neither over its limit for longer nor back: it waits for the next full read
            if (fresh != null && !DynoPoll.isFresh(kept.metric, fresh)) continue
            val ind = kg.forester.sg.ui.Metrics.of(kept.metric, avail.orEmpty())
            val a = ind?.alarmNow(kept) ?: kept
            val otherUnit = ind != null && ind.unit != a.unit
            if (!a.on || otherUnit || (a.running && !runs)) {
                if (alarmWatch.rest(a) == kg.forester.sg.data.AlarmWatch.Event.CLEAR) Alerts.clear("custom${a.id}")
                if (a.on && otherUnit && unitsTold.add(a.id)) Alerts.raise("customUnits", "Своя тревога на паузе: единицы изменились, задайте порог заново", Alerts.Level.INFO, 0L)
                continue
            }
            // the last gear read, with a shift possible since: it waits for the next read
            if (ind?.old?.invoke(m) == true) continue
            val v = ind?.read(m)
            when (alarmWatch.step(a, v, now)) {
                kg.forester.sg.data.AlarmWatch.Event.RAISE -> Alerts.raise("custom${a.id}", a.text.ifBlank { "${ind?.title}: ${ind?.text(v)} ${ind?.unit}".trim() },
                    if (a.danger) Alerts.Level.DANGER else Alerts.Level.WARN, 0L)
                kg.forester.sg.data.AlarmWatch.Event.CLEAR -> Alerts.clear("custom${a.id}")
                else -> Unit
            }
        }
    }

    companion object {
        /** How long the AFR the ECU asks for stands for: a pull is over in five to eight seconds. */
        const val TARGET_FRESH_MS = 3_000L

        /** Where [Repo.tableRange] keeps a value: with its unit, so a range in miles isn't read as kilometres. */
        fun tableKey(ind: kg.forester.sg.ui.Indicator): String = "${ind.id}@${if (ind.mixture && kg.forester.sg.data.Mixture.lambda) "λ" else ind.unit}"

        /**
         * One sample of every value whose trip min / max / average is kept (Repo.tripRange, Repo.tripAvg), by card id: the
         * ids of the home, «Мой экран» and «Динамика» cards. A card of an id not here has no trip figures ([RANGE_KEYS]).
         */
        fun rangeSample(
            e: EcuSnapshot, t: TcuSnapshot?, trip: kg.forester.sg.data.TripState, gps: kg.forester.sg.data.GpsFix?, g: GuardState,
        ): Map<String, Float?> = mapOf(
            "coolant" to e.coolantC?.toFloat(), "intake" to e.intakeC?.toFloat(), "battery" to e.batteryV,
            "throttle" to e.throttlePct, "maf" to e.mafGs, "afr" to e.afr, "afcorr" to e.afCorrPct, "aflearn" to e.afLearnPct,
            "timing" to e.timingDeg, "knock" to e.knockDeg, "inj" to e.injPwMs, "wgdc" to e.wastegatePct, "boost" to e.boostBar,
            "pedal" to e.pedalPct, "avcs" to e.avcsDeg, "map" to e.mapKpa, "atm" to e.baroKpa, "alt" to e.altDutyPct,
            "atf" to t?.atfC?.toFloat(), "fuel" to trip.lhNow?.toFloat(), "per100" to trip.instPer100?.toFloat(),
            "gps" to gps?.speedKmh, "load" to e.loadGRev,
            "rpm" to e.rpm?.toFloat(), "speed" to e.speedKmh?.toFloat(),
            // the guard's own oil: read where the ECU or a sensor gives it, else estimated (the styled cards' «ПРОГРЕВ» reads it too)
            "oil" to g.oilC,
            // the other plain readings a card shows (the styled cards promise their trip figures on every one of them)
            "injDuty" to e.injDutyPct, "throttleMotor" to e.throttleMotorPct, "gaugeKpa" to e.gaugeKpa,
            "afrExt" to g.afrExt, "airHp" to kg.forester.sg.data.AirPower.hp(e), "airNm" to kg.forester.sg.data.AirPower.nm(e), "iamV" to g.iam, "fbkc" to g.fbkc, "flkc" to g.flkc, "targetBoost" to g.targetBoostKpa,
            // of now only: an average would count one read of the transmission in every sample until the next
            "lockupPct" to TcuAge.fast(t, e)?.lockUpPct, "slip" to TcuAge.fast(t, e)?.slipPct, "transfer" to TcuAge.fast(t, e)?.transferPct,
        )

        /** The trip's ranges [old] with the sample [now] in them: all of it, or of a merged frame what it read ([fresh]). */
        fun rangeWith(old: Map<String, Pair<Float, Float>>, now: Map<String, Float?>, fresh: Set<String>? = null): Map<String, Pair<Float, Float>> {
            val next = HashMap(old)
            for ((k, v) in now) {
                if (v == null || v.isNaN() || (fresh != null && !DynoPoll.isFresh(k, fresh))) continue
                val r = old[k]
                next[k] = if (r == null) v to v else minOf(r.first, v) to maxOf(r.second, v)
            }
            return next
        }

        /**
         * The trip's peaks [p] with a sample in them. A [merged] frame's old values were counted with the full read they
         * are of; what is worked out of an old one and a fresh one (the load, the mixture under boost) is left out.
         */
        fun peaksWith(p: Peaks, e0: EcuSnapshot, t: TcuSnapshot?, merged: Boolean = false): Peaks {
            fun mx(a: Float?, b: Float?) = if (a == null) b else if (b == null) a else maxOf(a, b)
            fun mxi(a: Int?, b: Int?) = if (a == null) b else if (b == null) a else maxOf(a, b)
            val e = if (merged) e0.copy(mafGs = null, lambda = null) else e0
            val lean = e.afr?.takeIf { (e.gaugeKpa ?: 0f) > 30f }
            return p.copy(
                boostBar = mx(p.boostBar, e.boostBar),
                mafGs = mx(p.mafGs, e.mafGs),
                loadGRev = mx(p.loadGRev, e.loadGRev),
                rpm = mxi(p.rpm, e.rpm),
                speedKmh = mxi(p.speedKmh, e.speedKmh),
                intakeC = mxi(p.intakeC, e.intakeC),
                coolantC = mxi(p.coolantC, e.coolantC),
                atfC = mxi(p.atfC, t?.atfC),
                knockDeg = e.knockDeg?.let { k -> p.knockDeg?.let { minOf(it, k) } ?: k },
                leanAfrUnderBoost = mx(p.leanAfrUnderBoost, lean),
            )
        }

        /** The card ids with a trip min / max / average: a card of another id shows none. */
        val RANGE_KEYS: Set<String> by lazy {
            rangeSample(EcuSnapshot(), null, kg.forester.sg.data.TripState(), null, GuardState()).keys
        }

        /**
         * The A/F byte stands at the lean end of its scale (λ 1.7, AFR 25) while the sensor warms up: A41009 does so in half
         * the samples under 60 °C, with the injectors open and no correction yet. An engine that lean would not run. With the
         * injectors shut (coasting) the same number is real, so it is left alone, and so it is on a warm engine. Asked only
         * until the sensor's first real number ([SensorWake.waits]).
         */
        fun sensorCold(e: EcuSnapshot): Boolean = (e.lambda ?: 0f) >= 1.69f && (e.afCorrPct ?: 1f) == 0f &&
            (e.injPwMs ?: 0f) >= 0.5f && (e.rpm ?: 0) >= 400 && (e.coolantC ?: 100) < 70

        /** What a barometer on the ground can read, kPa: sea level storms down to the highest passes (Ak-Baital, 4655 m, about 57). */
        val ATM_OK = 50f..110f

        /**
         * The atmosphere for the boost. Some cars read nonsense here (Tribe: emissions parts removed, 150 kPa), and the
         * boost then sat at 0 for good. A reading out of range is replaced with the manifold seen with the engine
         * stopped, then with the GPS altitude, then with sea level.
         */
        fun atmOf(raw: Float?, stillMap: Float?, altM: Double?): Float? {
            // no barometer at all: the boost then comes from the ECU's own relative pressure, as before
            if (raw == null) return null
            if (raw in ATM_OK) return raw
            stillMap?.takeIf { it in ATM_OK }?.let { return it }
            altM?.takeIf { it in -400.0..5000.0 }?.let { return (101.325 * Math.pow(1 - 2.25577e-5 * it, 5.25588)).toFloat() }
            return 101.3f
        }

        /**
         * The live timing pull. The standard byte 0x22 (P23) is the knock correction advance, KA x IAM + FBKC + FLKC:
         * it can read positive while timing is pulled, and negative from the learned FLKC alone. The pull is the
         * FBKC (E39 / E10) when the ROM has it; only without one is P23 all there is.
         */
        /** The direct pressure [withDirectMap] takes over the MAP byte: read it as fresh as the byte, or its old value freezes the boost. */
        fun <T> fastMap(roles: Map<String, T>): T? = roles["mapAbs"] ?: roles["mapRel"] ?: roles["mapRelSea"]

        /**
         * How often each of [watched] is asked for when plain requests go in turns ([SlowPoll]): by its role in [roles],
         * a value the driver ticked ([ticked]) as what moves with the pedal unless it is a temperature. [pressureRole]:
         * the ROM's own manifold pressure the boost needle lives off now ([withDirectMap]), null while it is the standard byte.
         * [rates]: the driver's own «чаще» and «реже» by metric, over all of that.
         */
        internal fun wantsOf(roles: Map<String, RrParam>, watched: List<RrParam>, ticked: Set<String>, kline: Boolean, pressureRole: String?,
            rates: Map<String, kg.forester.sg.data.PollRate> = emptyMap()): SlowPoll.Wants {
            val names = HashMap<String, MutableSet<String>>()
            for ((r, p) in roles) names.getOrPut(p.id) { HashSet() } += r
            fun of(role: String) = roles[role]?.takeIf { r -> watched.any { it.id == r.id } }
            val fbkc = of("fbkc")
            val pressure = pressureRole?.let { of(it) }
            val every = HashSet<Int>()
            val medium = HashSet<Int>()
            val calm = HashSet<Int>()
            val rare = HashSet<Int>()
            for (p in watched) {
                val r = names[p.id].orEmpty()
                val into = when {
                    // (the one of them the driver may make rarer: no rule lives off it)
                    "rearO2" in r && rates["afrExt"] == kg.forester.sg.data.PollRate.RARE -> medium
                    r.any { it in EVERY_ROLES } || (!kline && "afrTarget" in r) -> every
                    p.units == "°C" || r.any { it in CALM_ROLES } -> calm
                    p.id in ticked || r.any { it in MEDIUM_ROLES } -> medium
                    // only at hand while the standard byte is enough ([withDirectMap])
                    r.any { it in PRESSURE_ROLES } -> rare
                    else -> continue
                }
                for (a in p.addresses) into += a
            }
            val knock = HashSet<Int>()
            if (fbkc != null) {
                for (a in fbkc.addresses) knock += a
                of("flkc")?.let { for (a in it.addresses) knock += a }
                // one taken from a sibling ROM is only believed beside the standard byte (livePull)
                if (kg.forester.sg.ssm.RomRaider.borrowed(fbkc)) knock += EcuParams.KNOCK
            }
            val together = ArrayList<IntArray>()
            for (p in watched) if (p.addresses.size > 1) together += p.addresses
            // compared with each other: the fine trims with the standard bytes (fineTrim), the camshafts' sides (camCheck)
            of("afCorrHi")?.let { together += it.addresses + EcuParams.AF_CORR }
            of("afLearnHi")?.let { together += it.addresses + EcuParams.AF_LEARN }
            val sides = AVCS_ROLES.keys.mapNotNull { of(it) }.flatMap { it.addresses.toList() }
            if (sides.isNotEmpty()) together += (sides + EcuParams.AVCS).toIntArray()
            together += listOf("camInL", "camInR", "camExL", "camExR").mapNotNull { of(it) }.flatMap { it.addresses.toList() }.toIntArray()
            // the driver's choice: the addresses behind the metric, with what is compared with them
            for ((id, rate) in rates) {
                if (rate !in kg.forester.sg.data.PollRates.offered(id)) continue
                val mine = HashSet<Int>()
                // (the standard knock byte only where it is the pull)
                if (id != "knock" || fbkc == null) kg.forester.sg.data.PollRates.STANDARD[id]?.let { for (a in it) mine += a }
                kg.forester.sg.data.PollRates.ROLES[id].orEmpty().mapNotNull { of(it) }.forEach { for (a in it.addresses) mine += a }
                if (id.startsWith("rr:")) watched.firstOrNull { it.id == id.substring(3) }?.let { for (a in it.addresses) mine += a }
                for (t in together) if (t.any { it in mine }) for (a in t) mine += a
                if (rate == kg.forester.sg.data.PollRate.FAST) { every += mine; rare -= mine; continue }
                // what a role of the guard needs stays at its pace, whatever a card with the same address is set to
                mine.removeAll { it in knock || it in every || pressure?.addresses?.contains(it) == true }
                rare += mine; medium -= mine; calm -= mine
            }
            return SlowPoll.Wants(every = every, knock = knock, medium = medium, calm = calm, together = together,
                pressure = pressure?.addresses?.toHashSet().orEmpty(), rare = rare)
        }

        /**
         * [streamRoles] out of [roles], the knock ones first (a stream with little room takes them before the rest). The
         * ROM's own pressure goes before the IAM, which moves over minutes, once the standard byte nears its top ([high]);
         * until then that byte, which always streams, is enough, and the boost the ECU asks for is the one to have.
         */
        fun <T> streamRolesOf(roles: Map<String, T>, high: Boolean = false): List<T> {
            val map = listOfNotNull(fastMap(roles))
            val knock = STREAM_KNOCK.mapNotNull { roles[it] }
            val asked = listOfNotNull(roles["target"], roles["afrTarget"])
            val iam = listOfNotNull(roles["iam"])
            return (if (high) knock - iam.toSet() + map + iam + asked else knock + asked + map).distinct()
        }

        /** [sideRoles] out of [roles]. */
        fun <T> sideRolesOf(roles: Map<String, T>, level: Int): List<T> = when {
            level <= 0 -> emptySet()
            level == 1 -> AVCS_ROLES.keys
            else -> AVCS_ROLES.keys + OCV_ROLES.keys
        }.mapNotNull { roles[it] }

        /** The feedback knock correction by RomRaider's ids; a ROM with none of them has P23 only (see [livePull]). */
        val FBKC_IDS = arrayOf("E39", "E94", "E102", "E10")

        /** The knock roles of [streamRolesOf]. */
        val STREAM_KNOCK = listOf("fbkc", "flkc", "iam")

        fun livePull(p23: Float?, fbkc: Float?, own: Boolean, flkc: Float? = null): Float? = when {
            // the learned pull, deeper than what the rest shows: the FLKC alarm spoke of -3° while the trip's counter stood
            // at 0 on a ROM without an FBKC address (XV 2013). Not added to P23, which may hold it already
            !(own && fbkc != null) && flkc != null && flkc < 0f -> minOf(flkc, livePull(p23, fbkc, own) ?: 0f)
            fbkc == null -> p23
            // assumption: an address taken from a sibling ROM (RomRaider.sibling) may be wrong and read a constant 0,
            // which would hide a real pull in P23, so the deeper of the two stays as before
            !own -> if (fbkc < (p23 ?: 0f)) fbkc else p23
            // the whole knock correction without the advance KA: the live FBKC and the learned FLKC
            else -> (fbkc + (flkc ?: 0f).coerceAtMost(0f)).coerceAtMost(0f)
        }

        /**
         * Target boost relative to the atmosphere, whatever units this ROM's definition uses. Null when it can't be
         * trusted: an address borrowed from a sibling ROM (it may read a constant 0, which is about -100 kPa here), or a
         * value no boost control asks for. With the throttle closed a deep vacuum is asked for: ROM 2F04505406 has 345 mmHg
         * absolute there, -55 kPa, and until 1.0-beta37 a target under -50 counted as none: gaps in its line at every idle.
         */
        fun targetKpa(raw: Float, units: String, atmKpa: Float, sibling: Boolean): Float? {
            if (sibling) return null
            val u = units.lowercase()
            val k = when { "bar" in u -> 100f; "psi" in u -> 6.895f; "mmhg" in u -> 0.1333f; else -> 1f }
            val kpa = when {
                "sea level" in u -> raw * k + 101.3f - atmKpa
                "relative" in u -> raw * k
                else -> raw * k - atmKpa
            }
            return kpa.takeIf { it <= 300f && it + atmKpa >= TARGET_MIN_ABS_KPA }
        }

        /** An absolute pressure no engine gets down to: an address read as 0, and no target. */
        private const val TARGET_MIN_ABS_KPA = 10f

        /**
         * AFR from a fueling parameter read in its [units]: RomRaider gives "estimated AFR", "lambda" or the
         * "fuel-air equivalence ratio" (1 / lambda). Null outside what any map asks for (a wrong address).
         */
        fun afrOf(v: Float, units: String): Float? {
            val u = units.lowercase()
            val afr = when {
                "equivalence" in u -> if (v > 0f) 14.7f / v else return null
                "lambda" in u -> v * 14.7f
                else -> v
            }
            return afr.takeIf { it in 8f..20f }
        }

        /** The estimated oil temperature with the driver's correction («Поправка оценки масла», -15..+15 °C); real sensors never get it. */
        fun oilEstimate(estC: Float, correctionC: Int): Float = estC + correctionC.coerceIn(-15, 15)

        /** The standard MAP byte at its top (255 kPa absolute) with no wider parameter in its place. */
        fun mapAtLimit(mapKpa: Float?, direct: Boolean) = !direct && mapKpa != null && mapKpa >= 254.5f

        /** Whether to read the ROM's IAM constants: skipped after [FAILS] failed connections, until [RETRY_MS] have passed; a clock set back tries again. */
        fun shouldReadRomIam(failures: Int, lastTryMs: Long, nowMs: Long): Boolean =
            failures < FAILS || nowMs < lastTryMs || nowMs - lastTryMs >= RETRY_MS

        private const val FAILS = 3
        private const val RETRY_MS = 30L * 24 * 3600_000L

        /** The roles of «AVCS: обе стороны» and the RomRaider standard ids read for them (P48 at 0x3C, the right intake, is polled anyway). */
        val AVCS_ROLES = linkedMapOf("avcsInL" to "P49", "avcsExR" to "P83", "avcsExL" to "P84")

        /** The roles to read: none unless the driver asked for both sides. */
        fun avcsRoles(both: Boolean): Map<String, String> = if (both) AVCS_ROLES else emptyMap()

        /** The roles of «Ток клапанов AVCS» and the RomRaider ids read for them: intake right/left, exhaust right/left. */
        val OCV_ROLES = linkedMapOf("ocvInR" to "P52", "ocvInL" to "P53", "ocvExR" to "P87", "ocvExL" to "P88")

        /** The valve current roles to read: none unless the driver asked for them. */
        fun ocvRoles(on: Boolean): Map<String, String> = if (on) OCV_ROLES else emptyMap()


        /**
         * A trim (%) from the ROM's fine parameter [hi] (E82/E30/E81 correction, E83/E17/E48 learning) in place of the
         * standard byte's [std] (0.78 % a step): only within [tol] of it, as the same value must be (both come in one
         * poll), so a wrong address can never move a trim; with no standard byte, only a [trusted] address (the ROM's own
         * definition). A fine 0 is exactly 0: the ECU's own 0 (learning reset, open loop) reads −0.000005 through the
         * 2-byte formulas, and the checks look for exactly 0.
         */
        fun fineTrim(hi: Float?, std: Float?, tol: Float, trusted: Boolean): Float? {
            val h = hi?.takeIf { !it.isNaN() && it in -50f..50f }?.let { if (kotlin.math.abs(it) < 0.005f) 0f else it } ?: return std
            if (std == null) return if (trusted) h else null
            return if (kotlin.math.abs(h - std) <= tol) h else std
        }

        /** What of «обе стороны» beyond the right intake the ECU gives, by [ids] it offers (its capability bits). */
        fun avcsSidesGiven(ids: Set<String>): List<String> = listOfNotNull(
            "левый впускной".takeIf { "P49" in ids },
            "правый выпускной".takeIf { "P83" in ids },
            "левый выпускной".takeIf { "P84" in ids },
        )

        /**
         * The camSkew alert. Which side is which: Subaru's right (RH, bank 1: P0011, cylinders 1 and 3; on the H6 1, 3 and 5)
         * and left (LH, bank 2: P0021, cylinders 2 and 4; 2, 4 and 6), seen from the driver's seat, as RomRaider's Right and
         * Left names them. Said with the cylinders: «левый» alone reads as the driver's side to some.
         */
        fun camSkewText(kind: String, l: Float, r: Float, six: Boolean): String {
            val (lc, rc) = if (six) "цилиндры 2, 4, 6" to "цилиндры 1, 3, 5" else "цилиндры 2 и 4" to "цилиндры 1 и 3"
            return ("Левый ($lc) и правый ($rc) $kind распредвалы стоят по-разному: %.0f° и %.0f°. Так бывает, когда ремень ГРМ " +
                "перескочил на зуб или не работает клапан AVCS одной стороны. Проверьте метки ГРМ").format(l, r)
        }

        /** A standard advance angle (raw − 50) out of this is a byte the ECU doesn't fill, not a cam. */
        val AVCS_SANE = -20f..60f

        /** RomRaider's «Roughness Monitor Cylinder #1…#6». */
        val MISFIRE_IDS = listOf("P63", "P64", "P69", "P70", "P151", "P152")

        /** The roles of [slowRoles]: the misfire counters, mf1…mf6. */
        val SLOW_ROLES = MISFIRE_IDS.indices.map { "mf${it + 1}" }

        /** Roles that plain requests in turns ask for in every round: the driver's own address for a needle, what the fuel is counted from. */
        private val EVERY_ROLES = setOf("maf", "throttle", "afr", "injQty", "rearO2") + DefogLog.SWITCHES.keys.map { "sw64_$it" }
        /** Roles that move with the pedal or the road. */
        private val MEDIUM_ROLES = setOf("target", "afrTarget", "flkc", "gearEcu", "mafV", "fpDuty", "latG", "yaw", "injPw", "timing")
        /** Roles that move over many seconds, and the counters whose rises MisfireWatch adds up over a minute. */
        private val CALM_ROLES = setOf("learned", "oil", "coolant", "iat", "atm", "afLearnHi", "egtEcu") + SLOW_ROLES
        private val PRESSURE_ROLES = setOf("mapAbs", "mapRel", "mapRelSea")
        /** From here on (kPa absolute) the standard pressure byte, which ends at 255, may not be enough. */
        const val MAP_NEAR_TOP = 225f
        /** A fine trim read this much before the standard byte is still of the same moment ([withDirectMap]). */
        private const val FINE_MS = 1_500L

        /** Left and right this many degrees apart for 15 s (in the steady states of [camSteady]): a fault, not a lag. */
        const val CAM_SKEW_DEG = 12f

        /**
         * When the two sides of the same kind must sit at the same angle: a warm idle, or a warm steady cruise (one target
         * for both banks; a pedal move makes them lag for a second or so, far from the 15 s it takes to count).
         */
        fun camSteady(e: EcuSnapshot, warmC: Int): Boolean {
            val rpm = e.rpm ?: 0
            val speed = e.speedKmh ?: 0
            if ((e.coolantC ?: 0) < warmC) return false
            return (rpm in 550..1200 && speed == 0) || (rpm in 1500..4500 && speed >= 30 && (e.throttlePct ?: 100f) in 3f..50f)
        }

        /** No sample for this long: the engine was off in between (an ECU that stops answering mid-drive is back well before). */
        const val SESSION_GAP_MS = 60_000L

        /** Whether the sample at [nowMs] starts a new engine session after the one at [lastMs]: a long pause or a clock set back. */
        fun newSession(lastMs: Long, nowMs: Long): Boolean =
            lastMs != 0L && (nowMs - lastMs > SESSION_GAP_MS || nowMs < lastMs)

        /**
         * For the journal, once a ROM: an IAM of 0. On a real reading the ECU has taken all the knock advance away, a grave
         * sign, so it is shown as it is. But NTKFT86J (4E44304006) gives a raw 0 for it and for the learned timing (−64°,
         * which no engine has) in the same reads at a warm idle: bytes this ROM may not fill. What tells them apart is a
         * warm drive under load, so the line asks for one.
         */
        internal fun iamZeroNote(rom: String, iam: RrParam?, learned: Float?, learnedP: RrParam?, fbkc: Float?, flkc: Float?, e: EcuSnapshot): String {
            fun n(x: Number?) = x?.let { "%.1f".format(it.toFloat()) } ?: "none"
            val odd = learned != null && learned !in -20f..30f
            return "knock: IAM 0 on ROM $rom (${iam?.id ?: "?"}), learned timing ${n(learned)} (${learnedP?.id ?: "no parameter"}), FBKC ${n(fbkc)}, FLKC ${n(flkc)}, " +
                "P23 ${n(e.kcaDeg)}, coolant ${e.coolantC ?: "?"}, ${e.rpm ?: "?"} rpm" + (if (odd) ". The learned timing is impossible, so both may be bytes this ROM doesn't fill" else "") +
                ". To decide: this journal and the CSV of a warm drive of 10 minutes with three or four full pulls from 2000 rpm. " +
                "An IAM that leaves 0 is real; one at 0 throughout with P23 at a healthy advance under load is not"
        }

        /**
         * IAM 0…1 from the value read in the parameter's [units]: RomRaider's "raw ecu value" (E1 and the 1-byte
         * ones: the ECU's 0…16) over 16, a "multiplier" (P90, E31) as it is, a percentage over 100. A driver's own
         * definition with other units: by the size of the value, as before. Null when it is no IAM at all.
         */
        fun iamOf(v: Float, units: String): Float? {
            val u = units.lowercase()
            val x = when {
                "raw" in u -> v / 16f
                "multiplier" in u -> v
                "%" in u || "percent" in u -> v / 100f
                else -> if (v > 1.5f) v / 16f else v
            }
            return x.takeIf { it in 0f..1f }
        }
    }

    private fun targetBoost(e: EcuSnapshot): Float? {
        val p = roles["target"] ?: return null
        // held against the live boost (the error, the over- and underboost): one of half a minute ago says nothing of it
        val raw = recent("target", Repo.rrValues.value) ?: return null
        return targetKpa(raw, p.units, e.atmKpa ?: 101.3f, kg.forester.sg.ssm.RomRaider.borrowed(p))
    }

    /**
     * The ROM's own IAM constants, read once per connection (see EcuService.readRomIam); null = not read or not sane,
     * the rules then use their typical values. [initial] is where IAM starts after a reset and suppresses the low-IAM
     * alarms, so only a k/16 value of 0.4…0.8 counts; [boostCut] the IAM below which the ECU limits boost.
     */
    data class RomIam(val initial: Float? = null, val boostCut: Float? = null, val restore: Float? = null, val step: Float? = null) {
        fun checked() = copy(
            initial = initial?.takeIf { it in 0.4f..0.8f && kotlin.math.abs(it * 16f - kotlin.math.round(it * 16f)) < 0.01f },
            boostCut = boostCut?.takeIf { it in 0.3f..0.95f },
        )
    }

    @Volatile var romIam = RomIam()

    /** One IAM reading per drive, with the date: shows after which refill it went down. */
    private fun logIam(now: Long, iam: Float) {
        val s = Repo.settings
        val arr = runCatching { JSONArray(s.iamLog) }.getOrDefault(JSONArray())
        val last = if (arr.length() > 0) arr.getJSONObject(arr.length() - 1) else null
        if (last != null && kotlin.math.abs(last.getDouble("v") - iam) < 0.01 && now - last.getLong("t") < 7 * 24 * 3600_000L) return
        arr.put(JSONObject().put("t", now).put("v", iam.toDouble()))
        while (arr.length() > 60) arr.remove(0)
        s.iamLog = arr.toString()
    }
}

/**
 * Whether a value read beside the samples comes with them: in the stream or in every round. One read apart now and then
 * is not taken for a live one even right after its read, or the needle would go over to it for a moment each time.
 */
internal class LiveWith {
    private var id = ""
    private var at = Long.MIN_VALUE
    private var hits = 0
    private var misses = 0

    /** At each sample: [readAt] when value [of] was last read (null: it isn't timed, another source keeps it fresh). */
    fun sample(of: String, readAt: Long?): Boolean {
        if (of != id) { id = of; at = Long.MIN_VALUE; hits = 0; misses = 0 }
        if (readAt == null) return true
        if (readAt != at) { at = readAt; hits++; misses = 0 } else if (++misses > MISSES) hits = 0
        return hits >= HITS
    }

    companion object {
        const val HITS = 2
        /** One sample may go by without it: a round whose request for it was lost. */
        const val MISSES = 1
    }
}
