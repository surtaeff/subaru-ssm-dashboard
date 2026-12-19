package kg.forester.sg.ui

import kg.forester.sg.service.GuardState
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.RrParam
import kg.forester.sg.ssm.TcuSnapshot
import kotlin.math.sqrt

/**
 * «Датчики» in the demo (uxfix #20): a short list of a Forester EJ's usual RomRaider parameters, real names and
 * units from the base, with values that follow the demo drive. Nothing is asked of a car and nothing is kept: the
 * ticks are the screen's own while the demo runs, the car's choice ([kg.forester.sg.data.Repo.Settings.watchIds])
 * stays as it was.
 */
internal object SensorsDemo {
    /** What the demo lists, in this order; P104 (ATF) only with an automatic. */
    val IDS = listOf(
        "P8", "P9", "P2", "P11", "P1", "P200", "P12", "P18", "P7", "P25", "P24", "P13", "P30", "P10", "P23", "P90",
        "P21", "P201", "P3", "P4", "P58", "P17", "P122", "P104", "S4", "S5", "S7", "S9", "S20",
    )

    /** Ticked when the demo opens the screen: the numbers a tuner looks at first. */
    val TICKED = setOf("P8", "P2", "P12", "P10", "P23", "P90", "P17", "P104")

    fun params(all: List<RrParam>, automatic: Boolean): List<RrParam> {
        val byId = all.filter { it.target != 2 || it.id == "P104" }.associateBy { it.id }
        return IDS.filter { automatic || it != "P104" }.mapNotNull { byId[it] }
    }

    /** The demo drive's values under the parameters' ids, in their first units (as RomRaider decodes them). */
    fun values(e: EcuSnapshot, t: TcuSnapshot?, g: GuardState?): Map<String, Double> {
        val rpm = e.rpm?.toDouble() ?: return emptyMap()
        val maf = e.mafGs?.toDouble()
        val throttle = e.throttlePct?.toDouble()
        val atm = e.atmKpa?.toDouble() ?: 99.0
        val rel = e.boostKpa?.toDouble() ?: e.mapKpa?.let { it - atm }
        val m = LinkedHashMap<String, Double>()
        fun put(id: String, v: Double?) { if (v != null && !v.isNaN()) m[id] = v }
        put("P8", rpm)
        put("P9", e.speedKmh?.toDouble())
        put("P2", e.coolantC?.toDouble())
        put("P11", e.intakeC?.toDouble())
        put("P1", e.engineLoadPct?.toDouble() ?: throttle?.let { (it * 0.8 + 18).coerceAtMost(100.0) })
        put("P200", maf?.takeIf { rpm > 0 }?.let { it * 60 / rpm })
        put("P12", maf)
        put("P18", maf?.let { (0.9 + 0.45 * sqrt(it)).coerceAtMost(4.95) })
        put("P7", e.mapKpa?.toDouble() ?: rel?.let { atm + it })
        put("P25", rel)
        put("P24", atm)
        put("P13", throttle)
        put("P30", e.pedalPct?.toDouble() ?: throttle)
        put("P10", e.timingDeg?.toDouble())
        put("P23", e.kcaDeg?.toDouble() ?: 0.0)
        put("P90", g?.iam?.toDouble() ?: 1.0)
        put("P21", e.injPwMs?.toDouble())
        put("P201", e.injPwMs?.let { rpm * it / 1200 })
        put("P3", e.afCorrPct?.toDouble())
        put("P4", e.afLearnPct?.toDouble())
        put("P58", e.lambda?.toDouble() ?: 1.0)
        put("P17", e.batteryV?.toDouble())
        put("P122", g?.oilC?.toDouble())
        put("P104", t?.atfC?.toDouble())
        val stopped = (e.speedKmh ?: 0) == 0
        put("S4", if (stopped) 1.0 else 0.0)
        put("S5", if ((throttle ?: 0.0) < 2) 1.0 else 0.0)
        put("S7", 1.0)
        put("S9", 0.0)
        put("S20", 0.0)
        return m
    }
}
