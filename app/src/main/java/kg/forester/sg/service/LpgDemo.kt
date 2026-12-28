package kg.forester.sg.service

import kg.forester.sg.data.Trip
import kg.forester.sg.ssm.EcuSnapshot

/** The gas system's settings one sample goes by (read once per sample, so a test needs no settings). */
data class LpgCfg(
    val enabled: Boolean,
    val rules: LpgRules = LpgRules(),
    /** Gas a litre of petrol (see Settings.lpgK). */
    val k: Double = LpgCalc.PROPANE_K,
    val methane: Boolean = false,
    /** What a full cylinder holds, 0 when its size is not set. */
    val usableL: Double = 0.0,
) {
    companion object {
        fun of(s: kg.forester.sg.data.Settings) = LpgCfg(
            enabled = s.lpgEnabled, rules = s.lpgRules, k = s.lpgK, methane = s.lpgMethane,
            usableL = LpgCalc.usable(s.lpgTankL, s.lpgFillPct),
        )
    }
}

/**
 * The gas side for the screens, from the switch's state and the level: the same figures for a drive (TripTracker) and
 * the demos ([LpgDemo]), so a demo shows what the car would.
 */
fun lpgNowOf(
    sw: LpgSwitch, now: Long, cfg: LpgCfg, leftL: Double?, lh: Double, speed: Double, t: Trip?, past: List<Trip>, petrolPer100: Double?,
): LpgNow {
    val per100 = LpgCalc.per100(t, past, cfg.k, petrolPer100)
    val onGas = sw.mode == FuelMode.GAS
    return LpgNow(
        mode = sw.mode, override = cfg.rules.override, methane = cfg.methane, leftL = leftL,
        usableL = cfg.usableL, rangeKm = if (leftL != null && per100 != null) FuelCalc.rangeStep(leftL / per100 * 100) else null,
        avgPer100 = LpgCalc.measuredPer100(t, past),
        instLh = if (onGas) lh * cfg.k else 0.0, instPer100 = if (onGas && speed >= 20) lh * cfg.k / speed * 100 else null,
        wait = sw.waiting(now, cfg.rules), empty = leftL != null && leftL <= 0.0, switchC = cfg.rules.switchC,
        overRpm = if (sw.overRevs) cfg.rules.petrolRpm else 0,
    )
}

/**
 * The gas system (ГБО) in the demos (the demo car, the Link demo). The switch is the drive's own [LpgSwitch] with the
 * driver's rules: warm coolant, the delay from the start, the revs, «Авто / Всегда бензин / Всегда газ». The burn is
 * split the same way. As with the demo's petrol, nothing of it is the car's: the gas is counted here, in memory, never
 * in the refills' counters, the buckets or the trips' rows, and the cylinder's level is made up ([START_SHARE] of a
 * full one, as the demo's petrol tank is 62 % full) and goes down by the demo's gas only.
 */
class LpgDemo {
    private val sw = LpgSwitch()
    /** Gas the demo has burnt since it started (litres, m³ of methane): this object's only, never saved. */
    var gasL = 0.0
        private set

    val mode: FuelMode get() = sw.mode

    /** The made-up level: a full cylinder of the size set (or a common one) at [START_SHARE], less the demo's gas. */
    fun leftL(cfg: LpgCfg): Double = ((cfg.usableL.takeIf { it > 0 } ?: defaultUsable(cfg.methane)) * START_SHARE - gasL).coerceAtLeast(0.0)

    /**
     * One demo sample burning [dFuelL] litres of petrol's worth: the switch moves on and the burn is split into petrol
     * and gas (the gas only counted here). With the gas system off: all petrol, and the switch starts over.
     */
    fun step(now: Long, e: EcuSnapshot, dFuelL: Double, cfg: LpgCfg): FuelSplit {
        val rpm = e.rpm ?: 0
        val left = if (cfg.enabled) leftL(cfg) else null
        val mode = sw.step(now, rpm > 300, e.coolantC, rpm, left, cfg.enabled, cfg.rules).mode
        val split = LpgCalc.split(dFuelL, mode, if (mode == FuelMode.GAS) cfg.k else 1.0)
        gasL += split.gasL
        return split
    }

    /** What the screens show of the gas, null with the gas system off (as a drive gives it). */
    fun now(now: Long, cfg: LpgCfg, lh: Double, speed: Double, t: Trip?, petrolPer100: Double?): LpgNow? =
        if (!cfg.enabled) null else lpgNowOf(sw, now, cfg, leftL(cfg), lh, speed, t, emptyList(), petrolPer100)

    companion object {
        const val START_SHARE = 0.62
        /** A common cylinder when its size is not set: 50 L of propane at 80 %, or about 16 m³ of methane. */
        fun defaultUsable(methane: Boolean) = if (methane) 16.0 else 40.0
    }
}
