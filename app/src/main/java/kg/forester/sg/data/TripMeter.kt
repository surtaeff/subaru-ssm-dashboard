package kg.forester.sg.data

import org.json.JSONObject

/** What one sample adds to the counters: the same km, litres and seconds the trip takes from it. */
data class MeterStep(
    val km: Double, val noFuelKm: Double, val fuelL: Double, val petrolL: Double, val gasL: Double,
    val engineS: Double, val idleS: Double,
) {
    companion object {
        /**
         * The time the engine ran for a sample [dt] s after the last one. A bridged silence ([bridge]) counts whole, as its
         * km do; so does a longer one whose road came from GPS ([gpsGapS]), or the average speed would be too high.
         */
        fun engineS(on: Boolean, bridge: Double?, gpsGapS: Double?, dt: Double): Double = if (on) bridge ?: gpsGapS ?: dt else 0.0
    }
}

/**
 * A counter that runs on until it is reset by hand, whatever trips it holds (А and Б on «Информация о поездке»). It is
 * kept by itself and not added up from the trips: short trips are not saved, and a restored copy would turn it back.
 */
data class TripMeter(
    /** Reset at; 0: the unit's clock was not set then. */
    val sinceMs: Long = 0,
    val km: Double = 0.0,
    /** Km of [km] whose fuel nobody counted ([Trip.noFuelKm]): the average leaves them out. */
    val noFuelKm: Double = 0.0,
    /** The engine's whole burn in petrol litres, gas included; [petrolL] is what left the petrol tank, [gasL] the gas. */
    val fuelL: Double = 0.0, val petrolL: Double = 0.0, val gasL: Double = 0.0,
    val engineS: Double = 0.0, val idleS: Double = 0.0,
) {
    val fuelKm: Double get() = (km - noFuelKm).coerceAtLeast(0.0)
    val per100: Double? get() = if (fuelKm > 0.5 && fuelL > 0) fuelL / fuelKm * 100 else null
    val fuelKnown: Boolean get() = fuelL > 0
    /** By the time the engine ran, not by the clock: the counter runs for weeks. */
    val avgSpeed: Double? get() = if (engineS >= 30) km / (engineS / 3600.0) else null
    val empty: Boolean get() = km < 0.05 && fuelL < 0.05

    operator fun plus(s: MeterStep) = copy(
        km = km + good(s.km), noFuelKm = noFuelKm + good(s.noFuelKm), fuelL = fuelL + good(s.fuelL), petrolL = petrolL + good(s.petrolL),
        gasL = gasL + good(s.gasL), engineS = engineS + good(s.engineS), idleS = idleS + good(s.idleS),
    )

    fun format(): String = JSONObject().put("since", sinceMs).put("km", km).put("noKm", noFuelKm).put("l", fuelL).put("petrol", petrolL)
        .put("gas", gasL).put("s", engineS).put("idle", idleS).toString()

    companion object {
        /** One bad number would stay in the counter for good. */
        private fun good(v: Double) = if (v > 0 && !v.isInfinite()) v else 0.0

        /** Null for none yet and for what can't be read: the counter starts anew. */
        fun parse(text: String): TripMeter? = runCatching {
            val o = JSONObject(text)
            fun d(k: String) = good(o.getDouble(k))
            TripMeter(o.getLong("since").coerceAtLeast(0), d("km"), d("noKm"), d("l"), d("petrol"), d("gas"), d("s"), d("idle"))
        }.getOrNull()
    }
}
