package kg.forester.sg.service

/**
 * When the engine counts as warm, by the thermostat it has («Доработки машины», CarMods.thermostat).
 *
 * On a stock EJ thermostat (82° on most, 78° on some markets' EJ255) the ECU ends its warm-up enrichment at 80° of
 * coolant (the ECT compensation tables of the EJ ROMs, Enderold's 205 and 20X), so that stays the line. A colder one
 * (TAMA 68°, 71°, 76°) holds the coolant just over its own stamp: the engine is as warm as it gets at a few degrees
 * under it, 80 is never reached on a winter highway. Only the warm-up side moves with it: the overheating limits are
 * the engine's, not the thermostat's, and stay where they are whatever is picked (a colder thermostat that still lets
 * the coolant to 102 means a bigger fault, not a smaller one).
 */
object Warmup {
    /** The stock EJ thermostat's stamp, °C. */
    const val STOCK_C = 82

    /** What «Доработки машины» offers: null = stock, then the usual stamps of the colder ones. */
    val CHOICES: List<Int?> = listOf(null, 78, 76, 71, 68)

    /** A real oil sensor at this or more: the oil is warm whatever the coolant does (a winter highway, a cold thermostat). */
    const val OIL_REAL_WARM_C = 75f

    /**
     * The guard's oil estimate at this or more, with the coolant at most [OIL_EST_COOLANT_GAP] under the warm line: the
     * estimate runs ahead of the coolant by the load, so alone it would call a cold engine warm after one fast minute.
     */
    const val OIL_EST_WARM_C = 80f
    const val OIL_EST_COOLANT_GAP = 8

    /** A restart counts as the same warm engine if the coolant is no more than this under the warm line (a stop at the shop). */
    const val RESTART_KEEP_GAP = 15

    /** The coolant from which the engine is warm: 80 on the stock thermostat, 4° under the stamp of a colder one. */
    fun warmC(thermostat: Int?): Int = if (thermostat == null) 80 else minOf(80, thermostat - 4)

    /** The «warm engine» of the knock and mixture rules: 75 on the stock thermostat, never above [warmC]. */
    fun rulesWarmC(thermostat: Int?): Int = minOf(75, warmC(thermostat))

    /** Twenty minutes on the move and the coolant still under this: the thermostat is stuck open (72 on the stock one). */
    fun stuckOpenC(thermostat: Int?): Int = (thermostat ?: STOCK_C) - 10

    /** The oil alone says warm: a sensor at 75°, or the estimate at 80° with the coolant near the warm line. */
    fun oilWarm(oil: Float?, estimated: Boolean, coolant: Int, warmC: Int): Boolean = when {
        oil == null || oil.isNaN() -> false
        !estimated -> oil >= OIL_REAL_WARM_C
        else -> oil >= OIL_EST_WARM_C && coolant >= warmC - OIL_EST_COOLANT_GAP
    }
}

/**
 * Warm once, warm for the drive: on the highway in winter the radiator takes the coolant from 80 down to 77–79
 * (Evgeniy, Daniel, 2026-11-28: «мотор не прогрет» at every overtake with the oil at 90–100°). Once the coolant has
 * reached the warm line or the oil is warm, a dip under it is no cold engine. Kept over an engine stop and a lost link
 * while the coolant stays near the line; a restart with the coolant well under it (after a stand) starts over.
 */
class WarmLatch {
    var warmed = false
        private set

    /**
     * One sample: [running] the engine turns, [coolant] °C, [oil] read or estimated, [engineStart] this is the first
     * running sample after the engine was off (or after a new session). True = the engine is still cold.
     */
    fun cold(running: Boolean, coolant: Int?, oil: Float?, oilEstimated: Boolean, warmC: Int, engineStart: Boolean): Boolean {
        if (!running || coolant == null) return false
        if (engineStart && coolant < warmC - Warmup.RESTART_KEEP_GAP) warmed = false
        if (coolant >= warmC || Warmup.oilWarm(oil, oilEstimated, coolant, warmC)) warmed = true
        return !warmed
    }

    fun reset() { warmed = false }
}
