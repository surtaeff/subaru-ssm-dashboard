package kg.forester.sg.data

import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.Fuel

/**
 * The engine's power and torque of now by the air it breathes: crank hp ≈ MAF, g/s × [FACTOR] (asked for by Alexander,
 * 2026-12-28; the rule the dyno's line «по воздуху» goes by too). An estimate: it holds for a petrol engine at its rich
 * full-throttle mixture, and a changed MAF calibration changes it with the car pulling just the same. The names carry «≈».
 */
object AirPower {
    const val FACTOR = kg.forester.sg.service.DynoCalc.HP_PER_GS
    /** What the owners take, from a small turbo to a well breathing engine. */
    val CHOICES = listOf(1.15f, 1.2f, 1.25f, 1.3f)

    /** Below it the engine is starting or standing, and the torque would be a division by next to nothing. */
    private const val RUNS_RPM = 400
    /** Newton metres of one metric horsepower at one turn a minute: 735.5 W × 60 / 2π. */
    private const val NM_RPM_PER_HP = 7023.5f

    fun sane(f: Float): Float = if (f.isFinite()) f.coerceIn(1f, 1.5f) else FACTOR

    /** The driver's factor; the settings are not there in the tests. */
    val factor: Float get() = runCatching { sane(Repo.settings.airFactor) }.getOrDefault(FACTOR)

    /** Null without the MAF, and for a diesel, which breathes far more than it burns. 0 with the injectors shut. */
    fun hp(e: EcuSnapshot, factor: Float = this.factor, diesel: Boolean = Fuel.diesel): Float? {
        val maf = e.mafGs?.takeIf { it.isFinite() && !diesel } ?: return null
        val burns = (e.rpm ?: RUNS_RPM) >= RUNS_RPM && (e.injPwMs ?: 1f) > 0f
        return if (burns) maf * factor else 0f
    }

    fun nm(e: EcuSnapshot, factor: Float = this.factor, diesel: Boolean = Fuel.diesel): Float? {
        val rpm = e.rpm?.takeIf { it >= RUNS_RPM } ?: return null
        return hp(e, factor, diesel)?.let { it * NM_RPM_PER_HP / rpm }
    }
}
