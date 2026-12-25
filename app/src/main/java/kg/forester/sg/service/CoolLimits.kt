package kg.forester.sg.service

/**
 * The coolant's limits, °C: from [red] an overheating engine, from [stop] one to be switched off, [warm] hotter than
 * usual, [speed] the same on the open road, [jam] what a fan should have stopped in traffic. The numbers are an EJ's
 * (thermostat 78 °C, fans at 95–97).
 *
 * Another make has its own: a map-controlled thermostat keeps many at 100–110 °C on purpose, and up to beta27 each of them
 * was «Перегрев!» all the way. So the limits stand off this car's own usual driving temperature by as much as an EJ's
 * stand off its 95°, never lower than an EJ's, red never above [RED_MAX]. Until the usual is known, red is [RED_MAX]
 * and 105° is told as something to look at.
 */
data class CoolLimits(val red: Int, val stop: Int, val warm: Int, val speed: Int, val jam: Int, val shift: Int = 0, val known: Boolean = true) {
    companion object {
        val EJ = CoolLimits(red = 105, stop = 110, warm = 102, speed = 101, jam = 100)
        const val RED_MAX = 115
        const val STOP_MAX = 120
        /** An EJ on the move sits at or under this. */
        private const val USUAL = 95
        /** No engine is taken to run hotter than this by design: a car that overheats on every drive must not teach it. */
        const val USUAL_MAX = 107f
        const val DRIVES = 2

        /** Another make: its [usual] temperature on the move over [drives] drives. */
        fun other(usual: Float, drives: Int): CoolLimits {
            if (drives < DRIVES) return CoolLimits(red = RED_MAX, stop = STOP_MAX, warm = 105, speed = Int.MAX_VALUE, jam = 105, known = false)
            val d = (usual.coerceAtMost(USUAL_MAX) - USUAL).coerceAtLeast(0f).toInt()
            return CoolLimits((EJ.red + d).coerceAtMost(RED_MAX), (EJ.stop + d).coerceAtMost(STOP_MAX), EJ.warm + d, EJ.speed + d, EJ.jam + d, d)
        }

        /** The usual after another drive whose own was [drive]: the first as it is, later ones move it by a fifth at least. */
        fun learn(usual: Float, drives: Int, drive: Float): Float {
            val v = drive.coerceAtMost(USUAL_MAX)
            return if (drives <= 0) v else usual + (v - usual) / minOf(drives + 1, 5)
        }
    }
}

/** One drive's temperature: what nine tenths of its warm minutes on the move stay at or under. */
class UsualCoolant {
    private val seconds = FloatArray(151)
    private var total = 0f
    private var done = false

    fun reset() { seconds.fill(0f); total = 0f; done = false }

    /** A sample of [dt] seconds on the move with a warm engine; once a drive, after [ENOUGH_S] of them, its temperature. */
    fun add(c: Int, dt: Float): Float? {
        if (done || c !in 60..150) return null
        seconds[c] += dt; total += dt
        if (total < ENOUGH_S) return null
        done = true
        var left = total * 0.1f
        for (t in 150 downTo 60) { left -= seconds[t]; if (left < 0f) return t.toFloat() }
        return null
    }

    companion object { const val ENOUGH_S = 600f }
}
