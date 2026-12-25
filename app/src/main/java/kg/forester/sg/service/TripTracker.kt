package kg.forester.sg.service

import kg.forester.sg.data.Bucket
import kg.forester.sg.data.GpsFix
import kg.forester.sg.data.MeterStep
import kg.forester.sg.data.Mono
import kg.forester.sg.data.Repo
import kg.forester.sg.data.Trip
import kg.forester.sg.data.TripState
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.Fuel
import kg.forester.sg.ssm.FuelSpec
import kotlin.math.abs
import kotlin.math.floor

object FuelCalc {
    // the fuel's stoichiometric ratio and density: FuelSpec (petrol 745 g/L as before, so a calibrated k stays right)

    /** Cylinders of the engine (6 on the EZ30/EZ36), for the count by the injectors; set on connecting. */
    @Volatile var cylinders = 4

    /**
     * Fuel flow in L/h from MAF. The ECU meters fuel as MAF / target AFR and then applies the
     * A/F correction + learning trims, so the trims are included (they matter on this car: an air
     * leak shows up as large positive trims). Outside closed loop the measured AFR is used as is.
     * An OBD-II unit with its own fuel rate (PID 5E) gives the number itself, the cuts included. Without a MAF it goes
     * by the injectors, without those too by the manifold pressure ([speedDensityGs]).
     * [k] is learned from real refills, whichever way the number came.
     */
    fun litersPerHour(s: EcuSnapshot, k: Double, cylinders: Int = this.cylinders, fuel: FuelSpec = Fuel.current()): Double {
        val rpm = s.rpm ?: return 0.0
        if (rpm < 300) return 0.0
        s.fuelRateLh?.takeIf { it in 0f..200f }?.let { source = "obd"; return it * k }
        if (fuel.kind == FuelSpec.Kind.DIESEL) return dieselLh(s, rpm, k, cylinders, fuel)
        val pw = s.injPwMs
        if (pw != null && pw < 0.2f && rpm > 1100) return 0.0 // deceleration fuel cut
        if (obdCut(s, rpm)) return 0.0
        if (pw == null && leanCut(s, rpm)) return 0.0
        s.mafGs?.let { source = "maf"; return byAir(it, s, k, fuel) }
        if (pw != null && pw in 0.3f..40f) return byInjectors(pw, rpm, k, s.batteryV, cylinders)
        // neither a MAF nor an injection time: the air by the manifold pressure, metered as the MAF's
        val air = speedDensityGs(s, rpm, litres()) ?: run { source = ""; return 0.0 }
        source = "map"
        return byAir(air, s, k, fuel)
    }

    /**
     * The overrun cut seen by the mixture alone, for a unit that reports neither an injection time nor PID 03 = 4
     * (some keep saying «closed loop» through the cut): λ 1.5 or leaner over idle with the throttle shut. Not with an
     * injection time: an SG's ECU sends a constant λ 1.70 while it injects 1.3–6 ms (log B73CBUF9, warm and cold).
     */
    fun leanCut(s: EcuSnapshot, rpm: Int): Boolean =
        rpm > 1100 && (s.lambda ?: 0f) >= 1.5f && (s.openingPct ?: s.throttlePct ?: s.pedalPct ?: 100f) < 5f

    /**
     * A diesel: the unit's own injection quantity (mm³ a stroke, SSM P156: one stroke per cylinder every two turns),
     * else the air over its λ × 14.5. A diesel runs at λ 1.3–4 and its throttle stays open on the overrun, so the
     * petrol way (an AFR clamped to 10–18.5, the cut by the throttle) read it 1.5–4 times high. Nothing when neither is
     * there (the trip then counts no fuel rather than a made-up one).
     */
    private fun dieselLh(s: EcuSnapshot, rpm: Int, k: Double, cylinders: Int, fuel: FuelSpec): Double {
        s.injQtyMm3?.takeIf { it in 0f..150f }?.let { q ->
            source = "inj"
            // under half a cubic millimetre is the overrun's cut (the pilot shots alone are about 1-2)
            if (q < 0.5f) return 0.0
            return q.toDouble() * cylinders * rpm / 2.0 * 60.0 / 1e6 * k
        }
        val maf = s.mafGs
        val lambda = s.lambda?.takeIf { it in 0.7f..8f }
        if (maf == null || lambda == null) { source = ""; return 0.0 }
        source = "maf"
        return maf / (fuel.stoich * lambda) * k * 3600.0 / fuel.gPerL
    }

    /** L/h of the fuel for [maf] g/s of air: the MAF's own or the one [speedDensityGs] estimates. */
    private fun byAir(maf: Float, s: EcuSnapshot, k: Double, fuel: FuelSpec = FuelSpec.PETROL): Double {
        // the measured AFR in petrol terms (a wideband's gauge reads λ × 14.7 whatever the fuel)
        val measured = s.lambda?.let { it * 14.7 } ?: estimatedEnrichedAfr(s)
        val closedLoop = measured == null || measured in 13.5..16.0
        // the fuel's own stoichiometric ratio over petrol's: E85 burns 1.5 times the mass for the same λ
        val per = fuel.stoich / FuelSpec.PETROL.stoich
        val fuelGs = if (closedLoop) {
            // stoichiometric target corrected by the short + long term trims (real ones stay within ±25 %)
            val trims = ((s.afCorrPct ?: 0f) + (s.afLearnPct ?: 0f)) / 100.0
            maf / fuel.stoich * (1 + trims.coerceIn(-0.35, 0.35))
        } else {
            // enrichment / lean: the wideband AFR is air over the fuel actually injected, trims included
            maf / (measured!!.coerceIn(10.0, 18.5) * per)
        } * k
        return fuelGs * 3600.0 / fuel.gPerL
    }

    /**
     * The AFR to assume without a wideband or an A/F sensor reading: only at full throttle under boost, where the ECU
     * richens the mixture (about 12.5 at the start of boost to 11.5 from 80 kPa); null elsewhere, where 14.7 holds.
     */
    private fun estimatedEnrichedAfr(s: EcuSnapshot): Double? {
        val boost = s.boostKpa ?: return null
        // OBD's absolute throttle never reaches 90 % on a car by wire: its opening from shut to floored (O-07)
        val wot = (s.openingPct ?: s.throttlePct ?: s.pedalPct ?: 0f) >= 90f
        if (!wot || boost < 20f) return null
        return (12.5 - (boost - 20.0) / 60.0).coerceIn(11.5, 12.5)
    }

    /**
     * How the last [litersPerHour] got its number: "maf", "inj" (no MAF, by the injectors), "map" (no MAF and no
     * injection time, by the manifold pressure: [speedDensityGs]), "obd" (the unit's own PID 5E) or "" (none).
     */
    @Volatile var source = ""
        private set

    /**
     * Seconds since the previous sample, by the clock: the fast poll's ~12 samples a second each count a third of
     * the plain polling's share. A gap over 2 s (the line silent) counts as 2 s, not as burning all along.
     */
    fun sampleDt(lastMs: Long, now: Long): Double =
        if (lastMs == 0L) 0.0 else ((now - lastMs) / 1000.0).coerceIn(0.0, 2.0)

    /**
     * Longest silence between two running samples that is bridged: the engine ran all along, only answers were lost.
     * 40 s: a Legacy BP ECU (Серёга) went fully mute for about 30 s every two minutes until the line was reset.
     * A longer one, up to the trip's end after [TRIP_END_MS], is not guessed from its two ends: the km come from GPS or
     * not at all ([GpsPath]), and no fuel is made up for them (see [Trip.noFuelKm]).
     */
    const val BRIDGE_MAX_S = 40.0

    /** The engine off (or the ECU silent) for this long ends the trip, ms. */
    const val TRIP_END_MS = 120_000L

    /**
     * Seconds to count between two samples that both had the engine running when the line was silent for more than
     * the 2 s of [sampleDt] but at most [BRIDGE_MAX_S]: some ECUs (Legacy BP) skip answers for 4-9 s while the car
     * drives on, and capping those at 2 s lost about a third of the km. Null when there is nothing to bridge.
     */
    fun bridgeDt(lastMs: Long, now: Long, wasRunning: Boolean, running: Boolean): Double? {
        if (lastMs == 0L || !wasRunning || !running) return null
        val gap = (now - lastMs) / 1000.0
        return if (gap > 2.0 && gap <= BRIDGE_MAX_S) gap else null
    }

    /** A step of the clock up to this is its trimming (or a few seconds between reading it and using it), not a jump, ms. */
    const val CLOCK_STEP_MS = 5_000L

    /**
     * How far the unit's clock was set between two moments, ms (minus is back), or null when it wasn't: what the wall
     * clock moved by ([lastWall] to [wall]) less the time that really passed ([lastMono] to [mono], Mono.ms(), which
     * nobody sets and which counts sleep). Back: units that lose the time on the way and come back with a date a year
     * old; a trip then ended before it began (Enderold: a trip of -11614 h). Forward: units that start at 1 January and
     * get the date from GPS or the network with the engine already running (log NTKFT86J, from 01-01 to 11-30); the
     * trip then looked 11 months without the engine and was closed as a trip of 8000 h.
     */
    fun clockStepMs(lastWall: Long, wall: Long, lastMono: Long, mono: Long): Long? {
        if (lastWall == 0L) return null
        val step = (wall - lastWall) - (mono - lastMono)
        return if (abs(step) > CLOCK_STEP_MS) step else null
    }

    /**
     * The trip saved last ([last]) goes on after the app was stopped in the middle of it (killed, updated, crashed):
     * the same rule as with the app running, less than [TRIP_END_MS] since its engine last ran. Only in the same car
     * ([carThen] and [carNow], see TripTracker.carKey; an unknown car is not taken for the same), and not when fuel was
     * put in since ([lastRefillMs]): the litres and the price either side of a refill stay in trips of their own.
     */
    fun goesOn(last: Trip, now: Long, carThen: String, carNow: String, lastRefillMs: Long?): Boolean =
        carNow.isNotEmpty() && carNow == carThen && now - last.endMs in 0L..TRIP_END_MS &&
            (lastRefillMs == null || lastRefillMs < last.endMs)

    /** Distance the range's average consumption covers: the trips before this one too, not just this one. */
    const val RANGE_KM = 300.0
    /** Under this many km of history there is no average, and no range. */
    const val RANGE_MIN_KM = 20.0

    /**
     * The range as shown: in whole tens of km, downwards. It is good to 10–15 %, and «372 км» promised more; down,
     * because running dry is worse than a refill too early. The last 20 km to the km.
     */
    fun rangeStep(km: Double): Double = if (km < 20) floor(km) else floor(km / 10) * 10

    /**
     * l/100 km the range is counted with: [current] and the trips before it ([past], newest first) until
     * [RANGE_KM] are covered. The trip's own figure climbs with every minute in a jam (litres without km), and the
     * range taken from it fell from 71 to 30 km in ten minutes of traffic that burnt a few hundred ml.
     * Km without counted fuel don't count, nor do trips without any. Null before [RANGE_MIN_KM]: the range then says
     * «—». It was 10 l/100 for every car there: a third too far for a WRX, a third too short for a small one.
     */
    fun rangePer100(current: Trip?, past: List<Trip>): Double? {
        var km = 0.0
        var l = 0.0
        // the current trip is saved as it goes: its row in [past] is an older copy of it
        val trips = listOfNotNull(current) + past.filter { current == null || current.id == 0L || it.id != current.id }
        for (t in trips) {
            if (km >= RANGE_KM) break
            if (!t.fuelKnown) continue
            km += t.fuelKm
            l += t.fuelL
        }
        // a junk MAF reading in an old trip must not turn the range into nonsense either way
        return if (km > RANGE_MIN_KM) (l / km * 100).coerceIn(4.0, 30.0) else null
    }

    /**
     * OBD-II's deceleration fuel cut: PID 03 = 4 is open loop "by load or the deceleration cut" (SAE J1979), so only
     * with the throttle shut above idle: the manifold under half the atmosphere (any engine size), or without a MAP
     * the throttle under 25 %. With the pedal down the same 4 is enrichment, and that fuel counts.
     */
    fun obdCut(s: EcuSnapshot, rpm: Int): Boolean {
        if (s.fuelSystem != 4 || rpm <= 1100) return false
        val map = s.mapKpa
        if (map != null && map > 0f) return map < (s.atmKpa ?: 101f) * 0.5f
        return (s.throttlePct ?: 100f) < 25f
    }

    /**
     * For an ECU without a usable MAF (some early 2000s ones answer 0xFFFF there): one injector a cylinder, each firing
     * once per two turns, open for the pulse width less the time they take to open, at a typical flow for the
     * engine. The refills calibrate [k] as they do for the MAF way.
     */
    private fun byInjectors(pw: Float, rpm: Int, k: Double, volts: Float?, cylinders: Int): Double {
        source = "inj"
        val turbo = runCatching {
            kg.forester.sg.data.Repo.guard.value.turboCar
        }.getOrDefault(false)
        // the driver's injectors when set (a Link car's are rarely stock), else typical for the engine
        val ccPerMin = runCatching { kg.forester.sg.data.Repo.settings.injectorCc }.getOrDefault(0).takeIf { it in 100..3000 }?.toDouble()
            ?: if (turbo) TURBO_CC else runCatching { kg.forester.sg.data.Repo.settings.naInjectorCc }.getOrDefault(NA_CC).toDouble()
        val at14 = runCatching { kg.forester.sg.data.Repo.settings.injectorDeadMs }.getOrDefault(0f).takeIf { it in DEAD_RANGE }?.toDouble()
            ?: DEAD_MS_14V
        return byInjectors(pw, rpm, ccPerMin, deadTimeMs(at14, volts), cylinders) * k
    }

    /** Volumetric efficiency taken for [speedDensityGs]: a fair mean for a stock petrol engine over the rev range. */
    const val SD_VE = 0.85
    /** Displacement for [speedDensityGs] when neither the driver nor the ECU gives one, litres. */
    const val DEFAULT_LITRES = 2.0f
    /** The intake air temperature taken while the ECU has not sent one yet (OBD reads it every few cycles), °C. */
    private const val SD_IAT_C = 30

    /**
     * The air for an ECU with neither a MAF nor an injection time (an old OBD-II car on MAP alone, a K-line EJ whose
     * MAF reads 0xFFFF), g/s, by speed density: the manifold's absolute pressure (MAP, or the atmosphere plus the
     * boost byte on SSM), the intake temperature and the revs. Null without a pressure.
     */
    fun speedDensityGs(s: EcuSnapshot, rpm: Int, litres: Float): Float? {
        val map = s.mapKpa?.takeIf { it in 10f..400f }
            ?: s.boostKpa?.let { (s.atmKpa?.takeIf { a -> a in 60f..110f } ?: 101f) + it }?.takeIf { it in 10f..400f }
            ?: return null
        return speedDensityGs(map, rpm, s.intakeC ?: SD_IAT_C, litres).toFloat()
    }

    /**
     * Air mass flow, g/s, of a four-stroke of [litres] at [rpm] (one fill per two turns) with [mapKpa] absolute in the
     * manifold at [iatC]: the density P / (R T), R = 0.287 kJ/(kg K) for air, times the swept volume, times [ve].
     */
    fun speedDensityGs(mapKpa: Float, rpm: Int, iatC: Int, litres: Float, ve: Double = SD_VE): Double {
        val tK = iatC.coerceIn(-40, 120) + 273.15
        return mapKpa * litres * rpm / 120.0 / (0.287 * tK) * ve
    }

    /**
     * The displacement [speedDensityGs] goes by: the driver's (Машина и адаптер → Топливо), else the Subaru's by its
     * ECU (never the last Subaru's on another make), else [DEFAULT_LITRES]. [litresGuessed] tells the screen which.
     */
    fun litres(): Float {
        val own = runCatching { Repo.settings.engineLitres }.getOrDefault(0f).takeIf { it in LITRES_RANGE }
        val ecu = if (runCatching { kg.forester.sg.data.CarKind.other.value }.getOrDefault(true)) null
            else runCatching {
                RulesHost.displacementNow()
                    ?: Repo.ecuInit.value?.romId?.let { kg.forester.sg.ssm.EngineId.fromRomId(it)?.family }?.let { RulesHost.litresOf(it) }
            }.getOrNull()
        litresGuessed = own == null && ecu == null
        return own ?: ecu ?: DEFAULT_LITRES
    }

    /** What the driver's displacement may be, litres. */
    val LITRES_RANGE = 0.6f..8f

    /** The last [litres] was [DEFAULT_LITRES] for want of a better one. */
    @Volatile var litresGuessed = false
        private set

    /**
     * L/h of [cylinders] injectors (one each) of [ccPerMin] open [pw] ms (less [deadMs] of opening) once per two
     * turns at [rpm]: four on the flat-fours, six on the EZ30/EZ36.
     */
    fun byInjectors(pw: Float, rpm: Int, ccPerMin: Double, deadMs: Double, cylinders: Int = 4): Double =
        rpm * (pw - deadMs).coerceAtLeast(0.0) * ccPerMin * 2e-6 * cylinders / 4.0

    /**
     * The stock injectors' flow, cc/min, when the driver set none. Measured on cars that have both a MAF and the
     * injection time (the flow that burns the fuel the air asks for: warm, closed loop, [DEAD_MS_14V]). Turbo: 394 on ROM
     * 4244307006 (467 samples), near the 380 taken. Without a turbo: 365 on ROM 2F04207006 (761 samples, the middle
     * 80 % within 334–395) and 356 on ROM 2F04207406 (265 samples), both Legacy BP. It was 260 up to 1.0-beta27: more
     * than a quarter of the fuel was missing. Two ROMs of one model are little; the refills' k takes up the rest.
     */
    const val TURBO_CC = 380.0
    const val NA_CC = 360
    /** The one before, kept with a coefficient that was calibrated on it (see Settings.naInjectorCc). */
    const val NA_CC_OLD = 260

    /** The injectors' opening time at 14 V when the driver set none, ms. */
    const val DEAD_MS_14V = 0.6
    /** What the setting takes, ms (high-impedance injectors 0.3–1.2, old low-impedance ones up to 2). */
    val DEAD_RANGE = 0.1f..3f

    /**
     * The injectors' opening time at [volts], ms: [at14] (the time at 14 V, as data sheets and the Link's injector
     * setup give it) × (14 / V)^2.4. That is the shape of the latency tables in Subaru ROMs and of injector data
     * sheets: about 1.45× at 12 V, 2.2× at 10 V, 0.73× at 16 V; one number per car is enough, the curve does the
     * rest. The voltage is clamped to 9–16 V (an odd reading must not zero the count or double it); none = 14 V.
     * An approximation fitted to that shape, not a published formula: the refills' k takes up what it misses.
     */
    fun deadTimeMs(at14: Double, volts: Float?): Double {
        val v = (volts?.takeIf { !it.isNaN() } ?: 14f).coerceIn(9f, 16f).toDouble()
        return at14 * Math.pow(14.0 / v, 2.4)
    }
}

/**
 * The fuel left as shown, from a sender that swings by litres on a slope and in turns (Ruen16, SG: 38, 34, 38 again
 * over a week; Maxim, SG: «выезжал 45, проехав 12 км 46 стало»). On the move it only goes down, by the fuel counted as
 * burnt: whatever the sender says, the litres never rise while driving. It is set by the sender only
 *  - standing still with the engine running for [SETTLE_S] (the fuel has settled): pulled towards the sender over
 *    about [PULL_S], up by at most [RISE_MAX_L] per stop (a bigger rise is a refill);
 *  - a refill: the sender over [REFILL_L] higher for [HOLD_S], taken at once;
 *  - a real drop: the sender over [DROP_L] lower for [HOLD_S] standing, five times that on the move (a wrong level
 *    carried over, fuel drawn off).
 * [initial] is the level shown at the last stop (kept in the settings): a restart on a slope starts from it, not from
 * the slope's reading.
 */
class FuelLevelFilter(initial: Double? = null) {
    var shown: Double? = initial
        private set
    private var highS = 0.0
    private var lowS = 0.0
    private var settleS = 0.0
    /** The level when this stop's pull began: the rise at one stop is counted from it. */
    private var settleFrom: Double? = null
    /** Seconds of the sender gone in a row (null samples): a short gap leaves the counts above as they are. */
    private var goneS = 0.0

    /** The next reading is shown as it is (a point of the sender marked by hand). */
    fun reset() { shown = null; highS = 0.0; lowS = 0.0; settleS = 0.0; settleFrom = null; goneS = 0.0 }

    /** [standing]: speed 0 with the engine running; the pull towards the sender waits for [SETTLE_S] of it. */
    fun feed(sender: Double?, burntL: Double, dtS: Double, standing: Boolean = false): Double? {
        if (sender == null) {
            // the sender gone for a moment: what was shown goes on by the burnt fuel, and comes back with it
            shown = shown?.let { (it - burntL).coerceAtLeast(0.0) }
            // a dropped sample or two (a read missed) must not start the minute's hold or the stop's pull over: only a
            // gap of [GONE_S] in a row does
            goneS += dtS
            if (goneS >= GONE_S) { highS = 0.0; lowS = 0.0; settleS = 0.0; settleFrom = null }
            return null
        }
        goneS = 0.0
        val was = shown ?: return sender.also { shown = it }
        var v = (was - burntL).coerceAtLeast(0.0)
        if (sender > v + REFILL_L) {
            highS += dtS
            if (highS >= HOLD_S) return jump(sender)
        } else highS = 0.0
        if (sender < v - DROP_L) {
            // a long climb holds the sender low for minutes: on the move it takes five times as long
            lowS += if (standing) dtS else dtS / 5
            if (lowS >= HOLD_S) return jump(sender)
        } else lowS = 0.0
        if (standing) {
            settleS += dtS
            if (settleS >= SETTLE_S) {
                val from = settleFrom ?: v.also { settleFrom = it }
                v += (sender - v) * (dtS / PULL_S).coerceIn(0.0, 1.0)
                // the rise of one stop is bounded; the fall by the sender is not (it only goes where the sender is)
                v = minOf(v, from + RISE_MAX_L)
            }
        } else { settleS = 0.0; settleFrom = null }
        shown = v
        return v
    }

    private fun jump(to: Double): Double {
        highS = 0.0; lowS = 0.0; settleFrom = null
        shown = to
        return to
    }

    companion object {
        const val REFILL_L = 5.0
        const val DROP_L = 6.0
        const val HOLD_S = 60.0
        const val SETTLE_S = 30.0
        const val PULL_S = 300.0
        const val RISE_MAX_L = 2.0
        /** The sender gone this long in a row (s): the hold and pull counts start over. */
        const val GONE_S = 5.0
    }
}

/** The SensorBox fuel line's learning: points ready, share of the tank covered (null: no such input). */
val boxProgress = kotlinx.coroutines.flow.MutableStateFlow<Pair<Int, Double>?>(null)

/** Integrates samples into the current trip, buckets, fuel level and learned corrections. */
/** [onNewTrip] gets the start time of every new trip. */
class TripTracker(ctx: android.content.Context, private val onNewTrip: (Long) -> Unit = {}) {
    private val s get() = Repo.settings
    private val db get() = Repo.db

    private var trip: Trip? = null
    private var lastSampleMs = 0L
    private var lastEngineOnMs = 0L
    private var lastSpeed = 0.0
    private var lastLh = 0.0
    private var lastSampleRunning = false
    private var lastHardEventMs = 0L
    private var accelFromMs = 0L
    private var accelFromSpeed = 0.0
    private var lastSaveMs = 0L
    /** Finished trips, newest first, for the range's average: read again on each save, not on every sample. */
    private var pastTrips: List<Trip>? = null

    private var bucketStart = 0L
    private var bucketFuel = 0.0
    private var bucketKm = 0.0
    private var bucketGas = 0.0
    private var bucketGasEq = 0.0
    private var bucketNoFuel = 0.0

    /** The clock and Mono.ms() at the last look (see [followClock]), and the latter at the last sample. */
    private var wallMs = 0L
    private var monoMs = 0L
    private var sampleMonoMs = 0L

    /** Seconds in a row that the readings gave nothing to count the fuel by, with the engine running. */
    private var noSourceS = 0.0
    private var everCounted = false
    /** The fuel can't be counted on this car: the screens say «—» and not 0.0. */
    private var uncounted = false

    private val speedWindow = ArrayDeque<Pair<Long, Double>>()
    private var speedK = s.speedK
    private val sensorCal = FuelSensorCal(ctx)
    /** The fuel gauge wire read by the SensorBox (SG and older: the ECU has no fuel level), its line volts 0–15. */
    private val boxCal = FuelSensorCal(ctx, "fuelcal_box", 15.0)
    private var standMs = 0L
    private var standSum = 0f
    private var standN = 0
    private var standMarked = false

    init {
        // the trip in memory is gone after a restart; s.currentTripId still names its row, for [lastTrip]
        Repo.fuelSenderMarks.value = sensorCal.marked
    }
    private var sensorLeftL: Double? = null
    /** The sender's part of the tank while the tank's size isn't known; [sensorLeftL] is null then. */
    private var sensorShare: Float? = null
    /** The tank's size at the last sample, and before the first the one of the level carried over; -1: not known. */
    private var tankWas = s.fuelShownTankL
    /** Starts from the level shown at the last stop: a restart on a slope or after an ignition cycle doesn't jump. */
    private val levelFilter = FuelLevelFilter(s.fuelShownL.takeIf { it >= 0 })
    private var lhShown = 0.0
    /** Petrol burnt and not yet added to the settings' counters; on gas nothing comes here. */
    private var pendingFuel = 0.0
    /** The same for gas (ГБО). */
    private var pendingGas = 0.0
    /** The gas system's switch, guessed from the readings (see LpgSwitch). */
    private val lpg = LpgSwitch()

    private fun flushFuel() {
        if (pendingFuel <= 0.0 && pendingGas <= 0.0) return
        // under the refills' lock: a refill resets these counters, and a read-add-write across it would undo that
        synchronized(RefillBook.lock) {
            if (pendingFuel > 0.0) {
                s.usedSinceRefillL += pendingFuel
                s.usedSinceFullL += pendingFuel
                pendingFuel = 0.0
            }
            if (pendingGas > 0.0) {
                s.lpgUsedSinceRefillL += pendingGas
                s.lpgUsedSinceFullL += pendingGas
                pendingGas = 0.0
            }
        }
    }

    /** A refill is being entered: what was burnt up to now goes to the counters first. */
    @Synchronized
    fun flushNow() = flushFuel()
    private val flushRef: () -> Unit = { flushNow() }
    // after the line above: an init block runs in its place among the properties
    init { RefillBook.flush = flushRef }
    private var lastSpeedKSave = 0L

    @Synchronized
    fun process(e: EcuSnapshot, gps: GpsFix?) {
        val now = e.timeMs
        // a garbled answer (bad line, an address this ECU maps elsewhere) must not end up in the trip and fuel totals
        if ((e.rpm ?: 0) > 10_000 || (e.speedKmh ?: 0) > 300 || (e.mafGs ?: 0f) > kg.forester.sg.ssm.MAF_CEIL) return
        followClock(now)
        closeIfStopped(now) // the trip ends after 2 min with the engine off, even while the ECU keeps answering
        val engineOn = (e.rpm ?: 0) > 300
        val bridge = FuelCalc.bridgeDt(lastSampleMs, now, lastSampleRunning, engineOn)
        val dt = FuelCalc.sampleDt(lastSampleMs, now)
        // a silence too long to bridge but shorter than the trip's end: the road by GPS, if it saw it all
        val gpsKm = if (trip != null && lastSampleMs != 0L && (now - lastSampleMs) / 1000.0 > FuelCalc.BRIDGE_MAX_S)
            GpsPath.km(sampleMonoMs, monoMs) else null
        /** The length of that silence, s, for the counters' engine time. */
        val gpsGapS = if (gpsKm != null && lastSampleRunning) (now - lastSampleMs) / 1000.0 else null
        lastSampleMs = now
        sampleMonoMs = monoMs
        lastSampleRunning = engineOn

        val gpsFresh = gps != null && now - gps.timeMs < 3000 && gps.accuracyM < 15
        learnSpeed(e, gps, gpsFresh, now, dt)
        val speed = when {
            e.speedKmh != null -> e.speedKmh * speedK
            gpsFresh -> gps!!.speedKmh.toDouble()
            else -> 0.0
        }

        val lh = if (engineOn) FuelCalc.litersPerHour(e, s.fuelK) else 0.0
        val noSource = engineOn && FuelCalc.source.isEmpty()
        if (engineOn) {
            // a value missing from a frame or two is not a car without fuel data: 3 s of it, or never any yet
            noSourceS = if (noSource) noSourceS + dt else 0.0
            if (!noSource) everCounted = true
            uncounted = noSource && (!everCounted || noSourceS >= 3.0)
        }
        // a bridged gap: the mean of both ends over the whole silence, not 2 s at the new sample's rate
        val dFuel = if (bridge != null) (lastLh + lh) / 2 * bridge / 3600.0 else lh * dt / 3600.0
        /** Km of the samples themselves, the ones the fuel was counted with. */
        val seenKm = if (bridge != null) (lastSpeed + speed) / 2 * bridge / 3600.0 else speed * dt / 3600.0
        // the km by GPS over a long silence belong to the trip, but nobody knows the litres that went on them: they are
        // marked so ([Trip.noFuelKm]) and the averages (the trip's, the range's, the charts') leave them out. Counted
        // in, they would make the car look thriftier; a guessed litre would make the count look measured
        val gapKm = gpsKm?.let { (it - seenKm).coerceAtLeast(0.0) } ?: 0.0
        val dKm = seenKm + gapKm
        val dNoFuel = if (noSource) dKm else gapKm
        // with a gas system the same petrol figure is gas times k while the gas ECU has switched: the petrol tank
        // stays as it is (a gas ECU emulates the petrol injectors, so the petrol ECU's metering goes on)
        val lpgOn = s.lpgEnabled
        val rules = if (lpgOn) s.lpgRules else LpgRules()
        val gasLeft = if (lpgOn) LpgCalc.left(s.lpgAtRefillL, s.lpgUsedSinceRefillL, pendingGas) else null
        val step = lpg.step(now, engineOn, e.coolantC, e.rpm ?: 0, gasLeft, lpgOn, rules)
        if (step.ranOut) Alerts.raise(
            "lpgEmpty", "Газ в баллоне закончился по расчёту: дальше считаю бензин. Если газ ещё есть, отметьте заправку газа " +
                "или впишите остаток в «Настройки → Машина и адаптер → ГБО (газ)»", Alerts.Level.INFO, 30 * 60_000L,
        )
        val split = LpgCalc.split(dFuel, step.mode, if (step.mode == FuelMode.GAS) s.lpgK else 1.0)
        val gasKm = if (step.mode == FuelMode.GAS) seenKm else 0.0

        if (engineOn) {
            lastEngineOnMs = now
            if (trip == null) {
                val last = lastTrip(now)
                s.currentTripId = last?.id ?: 0L
                trip = last ?: Trip(startMs = now, endMs = now, distanceKm = 0.0, fuelL = 0.0)
                onNewTrip(now)
            }
        }

        var t = trip
        if (t != null && dt > 0) {
            speedWindow.addLast(now to speed)
            while (speedWindow.isNotEmpty() && now - speedWindow.first().first > 120_000) speedWindow.removeFirst()
            val avg = speedWindow.sumOf { it.second } / speedWindow.size
            val moving = speed >= 2
            // m/s^2 over half a second at least: the fast poll's samples 80 ms apart made each 1 km/h step 3.3 m/s^2
            var accel = 0.0
            val span = (now - accelFromMs) / 1000.0
            if (span >= 0.5) {
                accel = (speed - accelFromSpeed) / 3.6 / span
                accelFromMs = now; accelFromSpeed = speed
            }
            var hardA = 0
            var hardB = 0
            if (now - lastHardEventMs > 3000) {
                if (accel > 3.0) { hardA = 1; lastHardEventMs = now }
                if (accel < -3.5) { hardB = 1; lastHardEventMs = now }
            }
            t = t.copy(
                // the trip ends when its engine stopped: the two minutes the ECU may still answer after that are not
                // driving, and they made the trip longer and its average speed lower
                endMs = if (engineOn) now else t.endMs,
                distanceKm = t.distanceKm + dKm,
                fuelL = t.fuelL + dFuel,
                noFuelKm = t.noFuelKm + dNoFuel,
                // the km by GPS over a silence stay out of the modes: each mode shows its own litres per 100 km
                cityKm = t.cityKm + if (moving && avg < 45) seenKm else 0.0,
                cityL = t.cityL + if (moving && avg < 45) dFuel else 0.0,
                hwyKm = t.hwyKm + if (moving && avg >= 75) seenKm else 0.0,
                hwyL = t.hwyL + if (moving && avg >= 75) dFuel else 0.0,
                mixKm = t.mixKm + if (moving && avg >= 45.0 && avg < 75.0) seenKm else 0.0,
                mixL = t.mixL + if (moving && avg >= 45.0 && avg < 75.0) dFuel else 0.0,
                idleS = t.idleS + if (engineOn && !moving) (bridge ?: dt) else 0.0,
                idleL = t.idleL + if (!moving) dFuel else 0.0,
                hardAccel = t.hardAccel + hardA,
                hardBrake = t.hardBrake + hardB,
                maxBoostKpa = maxOf(t.maxBoostKpa, (e.gaugeKpa ?: 0f).toDouble()),
                maxRpm = maxOf(t.maxRpm, e.rpm ?: 0),
                gasL = t.gasL + split.gasL,
                gasKm = t.gasKm + gasKm,
                gasEqL = t.gasEqL + split.gasEqL,
            )
            trip = t
            TripMeters.add(MeterStep(
                dKm, dNoFuel, dFuel, split.petrolL, split.gasL,
                engineS = MeterStep.engineS(engineOn, bridge, gpsGapS, dt), idleS = if (engineOn && !moving) (bridge ?: dt) else 0.0,
            ))
        }
        lastSpeed = speed
        lastLh = lh

        // written to the settings every 30 s, not 4 times a second (flash wear)
        if (split.petrolL > 0) pendingFuel += split.petrolL
        if (split.gasL > 0) pendingGas += split.gasL
        addToBucket(now, dFuel, dKm, split.gasL, split.gasEqL, dNoFuel)
        // another tank size: the litres the filter holds are of the old one
        val tank = s.tankL
        if (tank != tankWas) { if (tankWas >= 0) levelFilter.reset(); tankWas = tank }
        // percent of a tank nobody gave the size of: filtered as litres of a usual one, shown as a share only
        val shareOnly = e.fuelLitres == null && e.fuelLevelPct != null && tank <= 0
        if (e.fuelLitres != null) {
            sensorLeftL = e.fuelLitres.toDouble()
        } else if (e.fuelLevelPct != null) {
            // OBD-II gives the level in percent already
            sensorLeftL = e.fuelLevelPct / 100.0 * (if (shareOnly) USUAL_TANK_L else tank)
        } else if (e.fuelSensorV != null || e.fuelSensorOhm != null) {
            val known = counted()
            sensorLeftL = sensorCal.process(e.fuelSensorV, e.fuelSensorOhm, known, speed < 1, s.tankL, now)
            // a point marked by hand in the settings (the tank full or empty now) at this reading, or all of them gone
            Repo.fuelSenderMark.value?.let { l ->
                Repo.fuelSenderMark.value = null
                if (l < 0) sensorCal.reset() else sensorCal.mark(l)
                Repo.fuelSenderMarks.value = sensorCal.marked
                // the level shown goes to the new reading at once, not over the filter's ten minutes
                levelFilter.reset()
            }
        } else {
            // no level from the ECU: the gauge wire on the SensorBox, learnt the same way, if one is wired
            val line = kg.forester.sg.data.SensorBox.role("fuelLevel")
            sensorLeftL = if (line != null && line in 0.05f..15f) {
                val known = counted()
                val learnt = boxCal.process(line, null, known, speed < 1, s.tankL, now)
                // standing 15 s (the fuel in the tank settles) with the litres known from a full tank: a point by itself
                if (speed < 1 && engineOn) {
                    standMs += (dt * 1000).toLong()
                    if (standMs >= 5_000) { standSum += line; standN++ } // the first seconds the fuel still sloshes
                    if (standMs >= 15_000 && !standMarked && s.fuelLevelKnown && known != null && standN > 0) {
                        standMarked = true
                        kg.forester.sg.data.FuelLine.learn(standSum / standN, known.toFloat())
                    }
                } else { standMs = 0; standSum = 0f; standN = 0; standMarked = false }
                // marked by hand (tank filled step by step): those points win over what the refills taught
                kg.forester.sg.data.FuelLine.covered(line, s.tankL.toFloat())?.toDouble()?.let { if (s.tankL > 0) it.coerceIn(0.0, s.tankL) else it } ?: learnt
            } else null
            boxProgress.value = if (line == null) null else boxCal.progress(s.tankL)
        }
        // the sender's level goes down by the petrol only: on gas the tank's level holds
        sensorLeftL = levelFilter.feed(sensorLeftL, split.petrolL, dt, standing = engineOn && speed < 1)
        sensorShare = if (shareOnly) sensorLeftL?.let { (it / USUAL_TANK_L).toFloat().coerceIn(0f, 1f) } else null
        if (shareOnly) sensorLeftL = null

        if (now - lastSaveMs > 30_000) save(now)
        // the number on screen is smoothed over ~1.5 s; the trip totals above use the raw flow. By time, not per
        // sample: the fast poll's 12 samples a second would make it three times as jumpy
        lhShown += (lh - lhShown) * (dt / 0.8).coerceAtMost(1.0)
        publish(lhShown, speed, now, known = !engineOn || !uncounted)
    }

    /** The unit's clock was set since the last look (see [FuelCalc.clockStepMs]): the times kept here go with it. */
    private fun followClock(now: Long) {
        val mono = Mono.ms()
        FuelCalc.clockStepMs(wallMs, now, monoMs, mono)?.let { shiftClock(it) }
        wallMs = now
        monoMs = mono
    }

    /**
     * What the car is known by, for [FuelCalc.goesOn]: the ECU's ROM on SSM, else the VIN (OBD-II), as a hash, enough to
     * tell two cars apart; empty when neither is known, and then no trip goes on after a restart.
     */
    private fun carKey(): String = Repo.ecuInit.value?.romId?.takeIf { it.isNotBlank() }?.let { "rom:$it" }
        ?: Repo.vin.value.takeIf { it.isNotBlank() }?.let { "vin:" + it.hashCode().toString(16) }.orEmpty()

    /** The trip the app was stopped in the middle of, when it goes on now; null: a new one starts. */
    private fun lastTrip(now: Long): Trip? {
        val id = s.currentTripId // 0 once a trip ended by itself or was reset by hand
        if (id == 0L) return null
        val last = db.trips(1).firstOrNull()?.takeIf { it.id == id } ?: return null
        return last.takeIf { FuelCalc.goesOn(it, now, s.tripCar, carKey(), db.refills().firstOrNull()?.timeMs) }
    }

    /**
     * The clock was set by [d] ms mid-trip (minus is back): move every time kept here by the same step, so the trip
     * goes on with its length intact instead of ending before it began or a year later, and the 2 min engine-off timer
     * still runs.
     */
    private fun shiftClock(d: Long) {
        trip = trip?.let { it.copy(startMs = it.startMs + d, endMs = it.endMs + d) }
        if (lastSampleMs != 0L) lastSampleMs += d
        if (lastEngineOnMs != 0L) lastEngineOnMs += d
        if (lastHardEventMs != 0L) lastHardEventMs += d
        if (accelFromMs != 0L) accelFromMs += d
        lastSaveMs += d
        lastSpeedKSave += d
        lpg.shift(d)
        TripMeters.shift(d)
        val w = speedWindow.map { (it.first + d) to it.second }
        speedWindow.clear(); speedWindow.addAll(w)
        flushBucket()
    }

    /** Called periodically even without ECU data so trips close when the engine stops. */
    @Synchronized
    fun tick(now: Long) {
        followClock(now)
        closeIfStopped(now)
    }

    private fun closeIfStopped(now: Long) {
        val t = trip ?: return
        if (now - lastEngineOnMs > FuelCalc.TRIP_END_MS) {
            TripMeters.save()
            s.currentTripId = 0
            if (t.distanceKm > 0.05 || t.fuelL > 0.02) {
                val id = db.upsertTrip(t)
                trip = null
                pastTrips = null
                Repo.touch()
                if (id < 0) return
            } else {
                trip = null
            }
            flushBucket()
            publish(0.0, 0.0, now)
        }
    }

    @Synchronized
    fun resetTrip() {
        val now = System.currentTimeMillis()
        followClock(now)
        trip?.let { if (it.distanceKm > 0.05) db.upsertTrip(it) }
        pastTrips = null
        trip = trip?.let { Trip(startMs = now, endMs = now, distanceKm = 0.0, fuelL = 0.0) }
        s.currentTripId = 0
        onNewTrip(now)
        Repo.touch()
        publish(0.0, 0.0, now, known = !uncounted)
    }

    @Synchronized
    fun shutdown() {
        val now = System.currentTimeMillis()
        followClock(now)
        flushFuel()
        save(now)
        flushBucket()
        if (RefillBook.flush === flushRef) RefillBook.flush = null
    }

    /**
     * Everything counted up to now to the disk, the trip going on: before the head unit is asked for another source, which
     * may end the app (service/audio/SourceSwitch). The 10 s bucket under way is written as it stands and keeps counting:
     * its row is replaced when it is full, so nothing is counted twice and nothing is lost.
     */
    @Synchronized
    fun saveNow() {
        save(System.currentTimeMillis())
        // what comes after it in the same 10 s is added to the row (see Db.addBucket)
        flushBucket()
    }

    private fun save(now: Long) {
        lastSaveMs = now
        flushFuel()
        TripMeters.save()
        // the level shown, for the next start (see FuelLevelFilter); -1: none to carry over (marked anew, no sender)
        val shown = levelFilter.shown ?: -1.0
        if (kotlin.math.abs(shown - s.fuelShownL) >= 0.05) s.fuelShownL = shown
        if (tankWas != s.fuelShownTankL) s.fuelShownTankL = tankWas
        pastTrips = null
        val t = trip ?: return
        if (t.distanceKm < 0.05 && t.fuelL < 0.02) return
        val id = db.upsertTrip(t.copy(id = s.currentTripId))
        if (s.currentTripId == 0L) {
            s.currentTripId = id
        }
        trip = t.copy(id = s.currentTripId)
        carKey().let { if (it != s.tripCar) s.tripCar = it }
        Repo.touch()
    }

    private fun learnSpeed(e: EcuSnapshot, gps: GpsFix?, gpsFresh: Boolean, now: Long, dt: Double) {
        val ecu = e.speedKmh ?: return
        if (!gpsFresh || gps == null) return
        if (ecu < 40 || gps.speedKmh < 40) return
        if (abs(ecu * speedK - lastSpeed) > 3) return // only steady driving
        val ratio = (gps.speedKmh / ecu).toDouble()
        if (ratio !in 0.85..1.15) return
        // 0.5 % per quarter second, by time: the fast poll's 12 samples a second must not learn three times as fast
        val a = (dt / 0.25 * 0.005).coerceAtMost(0.02)
        speedK = speedK * (1 - a) + ratio * a
        if (now - lastSpeedKSave > 60_000) {
            s.speedK = speedK; lastSpeedKSave = now
        }
    }

    private fun addToBucket(now: Long, dFuel: Double, dKm: Double, dGas: Double, dGasEq: Double, dNoFuel: Double) {
        val slot = now / 10_000 * 10_000
        if (bucketStart != 0L && slot != bucketStart) flushBucket()
        if (bucketStart == 0L) bucketStart = slot
        bucketFuel += dFuel
        bucketKm += dKm
        bucketGas += dGas
        bucketGasEq += dGasEq
        bucketNoFuel += dNoFuel
    }

    private fun flushBucket() {
        if (bucketStart != 0L && (bucketFuel > 0 || bucketKm > 0)) {
            db.addBucket(Bucket(bucketStart, bucketFuel, bucketKm, bucketGas, bucketGasEq, bucketNoFuel))
        }
        bucketStart = 0L; bucketFuel = 0.0; bucketKm = 0.0; bucketGas = 0.0; bucketGasEq = 0.0; bucketNoFuel = 0.0
    }

    /** The litres left by the refills and the count since; null when the level at the refill isn't known or nothing is counted. */
    private fun counted(): Double? =
        if (s.fuelAtRefillL < 0 || s.levelGuessed || uncounted) null else (s.fuelAtRefillL - s.usedSinceRefillL - pendingFuel).coerceAtLeast(0.0)

    /** [known] false: this car gives nothing to count the fuel by, [lh] says nothing. */
    private fun publish(lh: Double, speed: Double, now: Long, known: Boolean = true) {
        // the learned fuel sender wins when the ECU has one; otherwise count from the refills (SG). Where nothing is
        // counted the litres after a refill would stand still however far the car drives: nothing then ([counted])
        val left = sensorLeftL ?: counted()
        val tank = s.tankL
        val t = trip
        val past = pastTrips ?: db.trips(100).also { pastTrips = it }
        val avg = FuelCalc.rangePer100(t, past)
        Repo.trip.value = TripState(
            trip = t,
            instLh = lh, instKnown = known,
            // below 20 km/h litres per 100 km shoot past 100 when pulling away: show litres per hour there
            instPer100 = if (known && speed >= 20) lh / speed * 100 else null,
            fuelLeftL = left,
            fuelFromSensor = sensorLeftL != null,
            fuelShare = if (left != null && tank > 0) (left / tank).toFloat().coerceIn(0f, 1f) else sensorShare,
            // «—» until there is an average of this car's own (see [FuelCalc.rangePer100])
            rangeKm = if (left != null && avg != null) FuelCalc.rangeStep(left / avg * 100) else null,
            lpg = if (s.lpgEnabled) lpgNow(lh, speed, now, t, past, avg) else null,
        )
    }

    /** The gas side for the screens: the count's level and range, the burn now while on gas, what the switch waits for. */
    private fun lpgNow(lh: Double, speed: Double, now: Long, t: Trip?, past: List<Trip>, petrolPer100: Double?): LpgNow =
        lpgNowOf(lpg, now, LpgCfg.of(s), LpgCalc.left(s.lpgAtRefillL, s.lpgUsedSinceRefillL, pendingGas), lh, speed, t, past, petrolPer100)

    private companion object {
        /** A tank to run the level's filter on (its thresholds are litres) while the real size isn't known. */
        const val USUAL_TANK_L = 60.0
    }
}
