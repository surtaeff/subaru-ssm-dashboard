package kg.forester.sg.service

import kg.forester.sg.data.GpsFix
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * The passes of the start/finish point. A pass is the nearest point of the way between two fixes, not the nearest fix:
 * at a fix a second the car is up to 15 m from the line at the nearest one, and a lap was off by 0.3 s for that alone
 * (0.8 s in one of twenty). It counts within [PASS_M] of the point, and is known once the car is [AWAY_M] away again.
 */
class LapLine {
    private var ms = 0L
    private var arrived = 0L
    private var x = 0.0
    private var y = 0.0
    private var away = false
    private var best = Double.MAX_VALUE
    private var bestMs = 0L
    private val steps = ArrayDeque<Long>()

    /** The fixes come five a second or oftener: hundredths of a lap mean something. */
    val fine: Boolean get() = steps.size >= 5 && steps.sorted()[steps.size / 2] <= FINE_STEP_MS

    /** The unit's clock was set since the last fix: the times before it can't be compared with those after. */
    var clockSet = false
        private set

    fun reset() {
        ms = 0L; arrived = 0L; away = false; best = Double.MAX_VALUE; bestMs = 0L; steps.clear(); clockSet = false
    }

    /** A fix with the line at [lat], [lon]; when it shows that the line was passed, the time of that (as [GpsFix.timeMs]), else null. */
    fun feed(f: GpsFix, lat: Double, lon: Double): Long? {
        clockSet = false
        val la = f.lat ?: return null
        val lo = f.lon ?: return null
        // the network's place is a district, a fix off by 50 m no better
        if (f.network || f.accuracyKnown && f.accuracyM >= MAX_ACCURACY_M) return null
        if (ms != 0L && f.arrivedMs != 0L && arrived != 0L && abs((f.timeMs - ms) - (f.arrivedMs - arrived)) > FuelCalc.CLOCK_STEP_MS) {
            reset(); clockSet = true
        }
        if (f.timeMs <= ms) return null
        val nx = (lo - lon) * M_PER_DEG * cos(Math.toRadians((la + lat) / 2))
        val ny = (la - lat) * M_PER_DEG
        val step = f.timeMs - ms
        if (ms != 0L && step <= MAX_STEP_MS) {
            steps.addLast(step); while (steps.size > 9) steps.removeFirst()
            if (away) {
                // the nearest point of the straight way from the last fix to this one
                val dx = nx - x; val dy = ny - y
                val len2 = dx * dx + dy * dy
                val t = if (len2 > 0) (-(x * dx + y * dy) / len2).coerceIn(0.0, 1.0) else 1.0
                near(hypot(x + dx * t, y + dy * t), ms + (step * t).roundToLong())
            }
        } else {
            steps.clear()
            if (away) near(hypot(nx, ny), f.timeMs)
        }
        ms = f.timeMs; arrived = f.arrivedMs; x = nx; y = ny
        if (hypot(nx, ny) <= AWAY_M) return null
        val pass = bestMs.takeIf { best < PASS_M }
        away = true; best = Double.MAX_VALUE; bestMs = 0L
        return pass
    }

    private fun near(m: Double, at: Long) { if (m < best) { best = m; bestMs = at } }

    companion object {
        const val PASS_M = 25.0
        const val AWAY_M = 60.0
        private const val M_PER_DEG = 111_320.0
        private const val MAX_ACCURACY_M = 50f
        /** Fixes further apart than this say nothing of the way between them. */
        private const val MAX_STEP_MS = 3_000L
        /** 5 Hz, with the receiver's jitter. */
        private const val FINE_STEP_MS = 220L

        /** «1:23,45», or «1:23,4» unless [fine]: a second digit after the comma from a slow receiver is made up. */
        fun text(sec: Float, fine: Boolean): String {
            val unit = if (fine) 100 else 10
            val n = (sec.toDouble() * unit).roundToInt().coerceAtLeast(0)
            val min = n / (60 * unit)
            return (if (fine) "%d:%05.2f" else "%d:%04.1f").format(min, (n - min * 60 * unit) / unit.toDouble())
        }
    }
}
