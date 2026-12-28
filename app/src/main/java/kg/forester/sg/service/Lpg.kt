package kg.forester.sg.service

import kg.forester.sg.data.Trip

/**
 * What the engine burns now with a gas system (ГБО) fitted. A 4th-generation gas ECU emulates the petrol injectors:
 * the petrol ECU goes on metering petrol (MAF, pulse width) and the gas ECU turns those pulses into gas, so the
 * app's petrol figure stays right and gas is that figure times [LpgCalc] k. SSM has no flag for it: the switch is
 * guessed the way the gas ECU makes it (see [LpgSwitch]).
 */
enum class FuelMode(val code: Int) {
    PETROL(0),
    /** Engine running on petrol, the gas ECU waiting for its reducer to warm up. */
    WAITING(1),
    GAS(2),
}

/** The driver's choice: the app guesses the switch, or the car runs on one fuel only. */
enum class LpgOverride(val key: String) {
    AUTO("auto"), PETROL("petrol"), GAS("gas");

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key } ?: AUTO
    }
}

/** What the gas ECU waits for after a start, as the driver set it in «ГБО (газ)». */
data class LpgRules(
    /** Coolant at or over this, °C. The reducer warms with the coolant and lags it, so typical units switch at 30–40. */
    val switchC: Int = LpgCalc.SWITCH_C,
    /** Seconds after the start. */
    val delayS: Int = LpgCalc.DELAY_S,
    /** Revs to cross, rpm, as the gas ECU switches on a rise in revs (pulling away); 0 = any revs. */
    val minRpm: Int = LpgCalc.MIN_RPM,
    val override: LpgOverride = LpgOverride.AUTO,
    /**
     * Revs from which the gas ECU goes back to petrol until they fall again (gt86: «до 3800 на газу, после на бензин»; an
     * injector or a reducer too small for full power); 0 = it stays on gas at any.
     */
    val petrolRpm: Int = 0,
)

/**
 * The gas ECU's switch, guessed from the petrol ECU's readings: PETROL with the engine off, WAITING from the start,
 * GAS once the coolant, the time since the start and the revs are all there; it stays on gas at idle (the gas ECU
 * doesn't switch back there) until the engine stops or the gas runs out, but for the time over [LpgRules.petrolRpm].
 * Kept in memory only: after a restart of
 * the app mid-drive it waits [LpgRules.delayS] again, a minute of gas counted as petrol at most.
 */
class LpgSwitch {
    var mode = FuelMode.PETROL
        private set
    /** When the running engine was first seen, 0 = not running. */
    private var startMs = 0L
    /** When the engine was first seen stopped, 0 = running or never seen. */
    private var offSinceMs = 0L
    private var lastMs = 0L
    /** The last coolant the ECU gave: a frame without it (OBD reads it every few cycles) must not count as warm. */
    private var coolant: Int? = null
    private var rpmNow = 0
    /** Switched over to gas, and on petrol only for the revs (see [LpgRules.petrolRpm]). */
    var overRevs = false
        private set
    /** The counted gas was gone at the last step: said once per emptying, see [Step.ranOut]. */
    private var empty = false

    /** [ranOut]: this step left gas because the counted gas is gone (the moment to say so). */
    data class Step(val mode: FuelMode, val ranOut: Boolean = false)

    /**
     * One sample. [gasLeft] is the counted gas (null: not known, never «empty»). A silence of the line longer than
     * [GAP_STOP_MS] (the trip tracker's own end of a trip) counts as a stop: the gas ECU starts over after a restart.
     */
    fun step(now: Long, engineOn: Boolean, coolantC: Int?, rpm: Int, gasLeft: Double?, enabled: Boolean, r: LpgRules): Step {
        val gapMs = if (lastMs != 0L) now - lastMs else 0L
        lastMs = now
        if (coolantC != null) coolant = coolantC
        rpmNow = rpm
        if (!enabled) { reset(); return Step(FuelMode.PETROL) }
        if (gapMs > GAP_STOP_MS) { startMs = 0L; offSinceMs = 0L; mode = FuelMode.PETROL; overRevs = false }
        if (!engineOn) {
            if (offSinceMs == 0L) offSinceMs = now
            // a stop only once it holds: one sample with no revs (a garbled answer) must not start the wait over
            if (now - offSinceMs >= STOP_MS || startMs == 0L) { startMs = 0L; mode = FuelMode.PETROL; overRevs = false }
            return Step(mode)
        }
        offSinceMs = 0L
        if (startMs == 0L) { startMs = now; mode = FuelMode.PETROL; overRevs = false }
        val out = gasLeft != null && gasLeft <= 0.0
        val auto = r.override == LpgOverride.AUTO
        val was = mode == FuelMode.GAS || overRevs
        val switched = auto && !out && (was || ready(now, r))
        overRevs = switched && r.petrolRpm > 0 && rpm >= (if (overRevs) r.petrolRpm - BACK_RPM else r.petrolRpm)
        val next = when (r.override) {
            LpgOverride.PETROL -> FuelMode.PETROL
            // the driver's word wins over the count: an empty count with gas still in the tank is a count off
            LpgOverride.GAS -> FuelMode.GAS
            LpgOverride.AUTO -> when {
                out || overRevs -> FuelMode.PETROL
                switched -> FuelMode.GAS
                else -> FuelMode.WAITING
            }
        }
        val ranOut = auto && out && was && !empty
        empty = auto && out
        mode = next
        return Step(next, ranOut)
    }

    /** All three conditions of the switch hold now. A coolant the ECU never gave can't hold anything back. */
    private fun ready(now: Long, r: LpgRules): Boolean =
        (coolant ?: r.switchC) >= r.switchC && now - startMs >= r.delayS * 1000L && (r.minRpm <= 0 || rpmNow >= r.minRpm)

    /** While WAITING: what is still missing, for the header and the card. */
    fun waiting(now: Long, r: LpgRules): LpgWait? {
        if (mode != FuelMode.WAITING || startMs == 0L) return null
        val left = ((r.delayS * 1000L - (now - startMs)) / 1000.0).coerceAtLeast(0.0)
        return LpgWait(
            secondsLeft = kotlin.math.ceil(left).toInt(),
            coolantShort = (coolant ?: r.switchC) < r.switchC,
            rpmShort = r.minRpm > 0 && rpmNow < r.minRpm,
        )
    }

    /** The unit's clock went back by -[d] ms: the start moves with it (see TripTracker.shiftClock). */
    fun shift(d: Long) {
        if (startMs != 0L) startMs += d
        if (offSinceMs != 0L) offSinceMs += d
        if (lastMs != 0L) lastMs += d
    }

    fun reset() { mode = FuelMode.PETROL; startMs = 0L; offSinceMs = 0L; empty = false; overRevs = false }

    companion object {
        /** How long no revs must last to be a stop, ms. */
        const val STOP_MS = 3_000L
        /** A silence of the line this long is taken for a stop (TripTracker ends the trip after it too), ms. */
        const val GAP_STOP_MS = 120_000L
        /** Back on gas this far under [LpgRules.petrolRpm], so that revs held at the line don't switch it to and fro. */
        const val BACK_RPM = 200
    }
}

/** What the gas ECU still waits for: seconds of its delay, a cold coolant, revs to cross. */
data class LpgWait(val secondsLeft: Int, val coolantShort: Boolean, val rpmShort: Boolean)

/** The gas side as the screens show it; null in [kg.forester.sg.data.TripState] when no gas system is set up. */
data class LpgNow(
    val mode: FuelMode = FuelMode.PETROL,
    val override: LpgOverride = LpgOverride.AUTO,
    val methane: Boolean = false,
    /** Gas in the tank by the count, litres (m³ of methane); null = never set. */
    val leftL: Double? = null,
    /** What a full tank holds: its volume times the fill limit; 0 = the volume isn't set. */
    val usableL: Double = 0.0,
    val rangeKm: Double? = null,
    /** Gas per 100 km over the last [LpgCalc.RANGE_KM] on gas; null before 20 km of it. */
    val avgPer100: Double? = null,
    /** Gas burnt now, per hour and per 100 km (null standing or off gas). */
    val instLh: Double = 0.0,
    val instPer100: Double? = null,
    val wait: LpgWait? = null,
    /** The counted gas is gone: the app counts petrol until the next gas refill. */
    val empty: Boolean = false,
    val switchC: Int = LpgCalc.SWITCH_C,
    /** On petrol only for the revs: from this many ([LpgRules.petrolRpm]); 0 = not so now. */
    val overRpm: Int = 0,
)

/** Where one sample's fuel goes: the petrol tank, the gas tank, and the petrol it stands for while on gas. */
data class FuelSplit(val petrolL: Double, val gasL: Double, val gasEqL: Double)

object LpgCalc {
    const val SWITCH_C = 35
    const val DELAY_S = 60
    const val MIN_RPM = 1600

    /** Litres of propane-butane per litre of petrol: LPG has ~25 % less energy a litre, so 1.15–1.25 is usual. */
    const val PROPANE_K = 1.20
    /** m³ of methane per litre of petrol: about one. */
    const val METHANE_K = 1.00
    /** A propane tank's multivalve cuts the filling at 80 % of its volume; methane fills to its pressure. */
    const val PROPANE_FILL = 80
    const val METHANE_FILL = 100

    /**
     * What gas k may be: under half or over two and a half litres a litre of petrol is not a tuning matter, it is a
     * wrong count (k is learnt from refills like the petrol one; see [kg.forester.sg.service.FuelCal]).
     */
    val K_RANGE = 0.5..2.5
    val SWITCH_C_RANGE = 0..100
    val DELAY_RANGE = 0..900
    val RPM_RANGE = 0..5000
    /** Back on petrol: 0 = never, else over the switch to gas and never lower than this, or it would be petrol all along. */
    val PETROL_RPM_RANGE = 0..8000
    const val PETROL_RPM_LEAST = 1500
    val FILL_RANGE = 50..100
    /** Litres of a propane tank's volume or m³ of methane in the full cylinders. */
    val TANK_RANGE = 0.0..400.0

    fun defaultK(methane: Boolean) = if (methane) METHANE_K else PROPANE_K
    fun defaultFill(methane: Boolean) = if (methane) METHANE_FILL else PROPANE_FILL

    /** What a full tank holds by the count: its volume to the fill limit. */
    fun usable(tankL: Double, fillPct: Int): Double = if (tankL > 0) tankL * fillPct.coerceIn(FILL_RANGE) / 100.0 else 0.0

    /** Gas left: after the refill minus what went since; null while the level was never set. */
    fun left(atRefillL: Double, usedSinceRefillL: Double, pendingL: Double = 0.0): Double? =
        if (atRefillL < 0) null else (atRefillL - usedSinceRefillL - pendingL).coerceAtLeast(0.0)

    /**
     * [petrolEqL] (the app's petrol figure for the sample) in [mode]: on gas it is gas times [k] and no petrol, the
     * petrol tank stays as it is; warming and off it is petrol.
     */
    fun split(petrolEqL: Double, mode: FuelMode, k: Double): FuelSplit =
        if (mode == FuelMode.GAS) FuelSplit(0.0, petrolEqL * k, petrolEqL) else FuelSplit(petrolEqL, 0.0, 0.0)

    /** Distance the gas range's average covers, km of driving on gas, as [FuelCalc.RANGE_KM] for petrol. */
    const val RANGE_KM = 300.0

    /**
     * Gas per 100 km of driving on gas, for the gas range: [current] and the trips before it ([past], newest first)
     * until [RANGE_KM] on gas are covered. Before 20 km on gas, the petrol figure ([petrolPer100], the engine's)
     * times [k]; null when that isn't known yet either. Kept within sane bounds like the petrol one.
     */
    fun per100(current: Trip?, past: List<Trip>, k: Double, petrolPer100: Double?): Double? =
        measuredPer100(current, past) ?: petrolPer100?.let { it * k }

    /** As [per100], what was measured on gas only: null before 20 km of it. */
    fun measuredPer100(current: Trip?, past: List<Trip>): Double? {
        var km = 0.0
        var l = 0.0
        val trips = listOfNotNull(current) + past.filter { current == null || current.id == 0L || it.id != current.id }
        for (t in trips) {
            if (km >= RANGE_KM) break
            km += t.gasKm
            l += t.gasL
        }
        return if (km > 20 && l > 0) (l / km * 100).coerceIn(3.0, 40.0) else null
    }

    /** What the gas saved against petrol: the petrol it stands for at the petrol price, less the gas at its price. */
    fun saved(gasEqL: Double, gasL: Double, petrolPrice: Double, gasPrice: Double): Double = gasEqL * petrolPrice - gasL * gasPrice

    /** The header's mark: (on gas, its text), null on petrol, unlit while only the revs keep it on petrol. Waiting, the seconds left, else what holds the switch back. */
    fun badge(l: LpgNow): Pair<Boolean, String>? = when (l.mode) {
        FuelMode.GAS -> true to "ГАЗ"
        FuelMode.WAITING -> false to when {
            l.wait == null -> "ГАЗ"
            l.wait.secondsLeft > 0 -> "${l.wait.secondsLeft} с"
            l.wait.coolantShort -> "ОЖ"
            else -> "ГАЗ"
        }
        FuelMode.PETROL -> if (l.overRpm > 0) false to "ГАЗ" else null
    }

    /** The state in words, for the card and the mode dialog. */
    fun status(l: LpgNow, minRpm: Int): String = when {
        l.override == LpgOverride.PETROL -> "Всегда бензин (выбрано вручную)"
        l.override == LpgOverride.GAS -> if (l.mode == FuelMode.GAS) "Всегда газ (выбрано вручную)" else "Всегда газ: ждём запуска мотора"
        l.mode == FuelMode.GAS -> "На газу"
        l.mode == FuelMode.WAITING -> "Прогрев до газа" + (l.wait?.let { w ->
            listOfNotNull(
                if (w.secondsLeft > 0) "ещё ${w.secondsLeft} с" else null,
                if (w.coolantShort) "ОЖ до ${l.switchC} °C" else null,
                if (w.rpmShort) "обороты от $minRpm" else null,
            ).takeIf { it.isNotEmpty() }?.joinToString(", ", ": ")
        } ?: "")
        l.empty -> "Газ закончился по расчёту: на бензине"
        l.overRpm > 0 -> "На бензине: обороты от ${l.overRpm}"
        else -> "На бензине"
    }
}
