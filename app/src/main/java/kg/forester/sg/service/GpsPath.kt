package kg.forester.sg.service

import kg.forester.sg.data.GpsFix
import kotlin.math.cos
import kotlin.math.hypot

/**
 * The last good GPS fixes, for the road covered while the ECU was silent for longer than [FuelCalc.BRIDGE_MAX_S]: the
 * car drives on, and the trip lost those km (0.65 km in 41 s at 60 km/h, 1.3 km in 78 s). The time is Mono.ms(), so a
 * clock set on the way changes nothing here.
 */
object GpsPath {
    class Fix(val ms: Long, val kmh: Float, val lat: Double, val lon: Double)

    /** Worse than this, a fix is not used (the trip's own rule for GPS speed too), m. */
    const val GOOD_M = 15f
    /** A good fix must be this near each end of the silence, ms. */
    const val NEAR_MS = 3_000L
    /** The longest stretch between two good fixes, ms: past it (a tunnel) nobody knows how the car drove. */
    const val HOLE_MS = 10_000L
    private const val KEEP_MS = 150_000L

    private val fixes = ArrayDeque<Fix>()

    /** Every fix from the receiver; two a second are kept. The network's place, one without a speed or a poor one is not. */
    @Synchronized
    fun add(f: GpsFix) {
        val lat = f.lat ?: return
        val lon = f.lon ?: return
        if (f.network || !f.speedKnown || !f.accuracyKnown || f.accuracyM >= GOOD_M || f.arrivedMs == 0L) return
        fixes.lastOrNull()?.let { if (f.arrivedMs - it.ms < 400) return }
        fixes.addLast(Fix(f.arrivedMs, f.speedKmh, lat, lon))
        while (f.arrivedMs - fixes.first().ms > KEEP_MS) fixes.removeFirst()
    }

    /** Km driven from [fromMs] to [toMs] (Mono.ms()), null when GPS can't tell. */
    @Synchronized
    fun km(fromMs: Long, toMs: Long): Double? = km(fixes, fromMs, toMs)

    /**
     * The speed of [list] (oldest first) summed over the time from [fromMs] to [toMs]. The speed and not the steps
     * between the places: a car standing at the lights "walks" a hundred metres a minute by its places, its GPS speed
     * stays at zero. Null without a good fix near both ends, with a hole in between, with an impossible speed, and when
     * the straight line from the first place to the last is longer than the road (a fix thrown aside).
     */
    fun km(list: List<Fix>, fromMs: Long, toMs: Long): Double? {
        if (toMs <= fromMs) return null
        val first = list.lastOrNull { it.ms <= fromMs && fromMs - it.ms <= NEAR_MS }
            ?: list.firstOrNull { it.ms > fromMs && it.ms - fromMs <= NEAR_MS } ?: return null
        val last = list.lastOrNull { it.ms <= toMs && toMs - it.ms <= NEAR_MS } ?: return null
        val way = list.filter { it.ms in first.ms..last.ms }
        if (way.size < 2 || way.any { it.kmh !in 0f..300f }) return null
        // the ends don't fall on a fix: from the start at the first one's speed (less what lies before the start), the same at the end
        var sum = first.kmh.toDouble() * (first.ms - fromMs) + last.kmh.toDouble() * (toMs - last.ms)
        for ((a, b) in way.zipWithNext()) {
            if (b.ms - a.ms > HOLE_MS) return null
            sum += (a.kmh + b.kmh) / 2.0 * (b.ms - a.ms)
        }
        val km = (sum / 3_600_000.0).coerceAtLeast(0.0)
        return if (straightKm(first, last) > km * 1.1 + 0.05) null else km
    }

    /** Fine over the few km of a silence. */
    private fun straightKm(a: Fix, b: Fix): Double =
        hypot((b.lat - a.lat) * 111.32, (b.lon - a.lon) * 111.32 * cos(Math.toRadians((a.lat + b.lat) / 2)))
}
