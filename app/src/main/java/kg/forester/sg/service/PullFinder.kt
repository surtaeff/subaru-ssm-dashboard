package kg.forester.sg.service

import kg.forester.sg.data.I18n
import kg.forester.sg.data.LogRole
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The full-throttle pulls of a log already written: the log holds the whole drive, so nothing has to be armed before a
 * run, it is found afterwards.
 *
 * A pull starts where the gas reaches full, as in the runs ([PerfCalc.fullGas]: the pedal, with the throttle beside it,
 * without that column the throttle alone, from [FULL_THROTTLE]). It ends where the gas falls [GAS_BACK] below that, where the revs fall
 * [RPM_BACK] under their peak (a shift: every gear is its own pull), or at a pause in the data ([Pauses]): what was not
 * recorded is not guessed. The piece told is from the lowest revs to the highest. Shorter than [MIN_S], fewer than
 * [MIN_ROWS] rows or less than [MIN_RPM] of rise is no pull.
 *
 * The peaks are those of the recorded rows: one between two rows is missed, so the rate ([Pauses.of]) belongs beside them.
 * Tried on made-up drives (see PullFinderTest): from 50 to 540 ms between rows it finds the same pulls, at a second a row
 * only the longest is left. And on two RomRaider logs of a real car (88 and 102 ms a row): all five of their pulls.
 */
object PullFinder {
    const val GAS_BACK = 5f
    /** Full by the throttle alone, %. Lower than in the runs: a car's own log in first gear on the floor says 86–91 (ecutunr's, JDMScan, 2025-10-03). */
    const val FULL_THROTTLE = 85f
    const val RPM_BACK = 300f
    const val MIN_S = 1.0
    const val MIN_ROWS = 5
    const val MIN_RPM = 1000f
    /** What the viewer shows on each side of a pull, s. */
    const val AROUND_S = 2.0
    /** A turbo's boost is told from here on, kPa: an engine without one wavers about zero. */
    private const val BOOST_KPA = 10f

    /**
     * One pull: rows [from]..[to] of the log, [startS] and [seconds] on the log's own clock. The rest is null where the log
     * has no such column: the highest boost (kPa over the atmosphere), the deepest FBKC (0 or less, degrees), the mixture at
     * the end of the pull (the middle one of its last three rows), the gear most rows were in.
     */
    data class Pull(
        val from: Int, val to: Int, val startS: Double, val seconds: Double, val rpmFrom: Float, val rpmTo: Float,
        val boostKpa: Float? = null, val fbkc: Float? = null, val afr: Float? = null, val gear: Int? = null,
    )

    /** [pulls] in the order of the log; [maxGas] the most gas seen, by the pedal or else ([byPedal] false) the throttle; [limit] what full was. */
    data class Found(val pulls: List<Pull>, val maxGas: Float, val byPedal: Boolean, val limit: Float)

    /**
     * [t]: seconds of each row, never going back; the columns are as long as [t], NaN for an empty cell, null for a column
     * the log has not. By the log's headers: rpm, pedal_pct, throttle_pct, boost_kpa, fbkc_deg, wideband_afr or afr, gear.
     * Null: no revs or no gas in the file, nothing can be told (no button then).
     */
    fun find(
        t: DoubleArray, rpm: FloatArray?, pedal: FloatArray?, throttle: FloatArray?,
        boostKpa: FloatArray? = null, fbkc: FloatArray? = null, afr: FloatArray? = null, gear: FloatArray? = null,
    ): Found? {
        if (rpm == null || rpm.none { !it.isNaN() }) return null
        val byPedal = pedal != null && pedal.any { !it.isNaN() }
        val gas = (if (byPedal) pedal else throttle?.takeIf { c -> c.any { !it.isNaN() } }) ?: return null
        val limit = if (byPedal) PerfCalc.WOT_PEDAL else FULL_THROTTLE
        val gap = Pauses.of(t)?.limitS ?: (Pauses.MIN_MS / 1000.0)
        val out = ArrayList<Pull>()
        var max = 0f
        var start = -1
        var peak = -1
        var prev = -1
        fun close() {
            if (start >= 0) pull(t, rpm, start, peak)?.let { (a, b) ->
                out += Pull(a, b, t[a], t[b] - t[a], rpm[a], rpm[b],
                    boostKpa?.let { best(it, a, b) { x, y -> x > y } }?.takeIf { it >= BOOST_KPA },
                    fbkc?.let { best(it, a, b) { x, y -> x < y } }?.coerceAtMost(0f),
                    afr?.let { atEnd(it, a, b) }, gear?.let { most(it, a, b) })
            }
            start = -1
        }
        val n = minOf(t.size, rpm.size, gas.size)
        for (i in 0 until n) {
            val g = gas[i]
            val r = rpm[i]
            // a cell with nothing in it is a row that was not measured
            if (g.isNaN() || r.isNaN()) continue
            if (g > max) max = g
            if (start >= 0 && t[i] - t[prev] > gap) close()
            prev = i
            val open = throttle?.getOrNull(i)?.takeIf { !it.isNaN() }
            fun full(slack: Float) = if (byPedal) PerfCalc.fullGas(g, open, slack) else g >= FULL_THROTTLE - slack
            if (start < 0) {
                if (full(0f)) { start = i; peak = i }
                continue
            }
            if (!full(GAS_BACK) || r < rpm[peak] - RPM_BACK) {
                close()
                if (full(0f)) { start = i; peak = i }
                continue
            }
            if (r >= rpm[peak]) peak = i
        }
        close()
        return Found(out, max, byPedal, limit)
    }

    /** The same on a time axis kept as floats. */
    fun find(
        t: FloatArray, rpm: FloatArray?, pedal: FloatArray?, throttle: FloatArray?,
        boostKpa: FloatArray? = null, fbkc: FloatArray? = null, afr: FloatArray? = null, gear: FloatArray? = null,
    ): Found? = find(DoubleArray(t.size) { t[it].toDouble() }, rpm, pedal, throttle, boostKpa, fbkc, afr, gear)

    /** From the lowest revs of [start]..[peak] to the peak, when that is a pull at all. */
    private fun pull(t: DoubleArray, rpm: FloatArray, start: Int, peak: Int): Pair<Int, Int>? {
        var low = start
        var rows = 0
        for (i in start..peak) {
            if (rpm[i].isNaN()) continue
            if (rpm[i] <= rpm[low]) { low = i; rows = 0 }
            rows++
        }
        return (low to peak).takeIf { rows >= MIN_ROWS && t[peak] - t[low] >= MIN_S && rpm[peak] - rpm[low] >= MIN_RPM }
    }

    private inline fun best(v: FloatArray, a: Int, b: Int, better: (Float, Float) -> Boolean): Float? {
        var r = Float.NaN
        for (i in a..minOf(b, v.size - 1)) if (!v[i].isNaN() && (r.isNaN() || better(v[i], r))) r = v[i]
        return r.takeIf { !it.isNaN() }
    }

    /** The numbers of a column and the unit they are in, as the viewer shows them. */
    class Column(val v: FloatArray, val unit: String)

    /**
     * The same by what the columns are, in whatever unit: a log of the app's shows its boost in the driver's bars and other
     * programs write bar or psi, some λ. (Up to beta32 a boost shown in bars was taken for kPa and never told.)
     */
    fun find(t: DoubleArray, columns: Map<LogRole, Column>): Found? {
        fun plain(r: LogRole) = columns[r]?.v
        fun FloatArray.times(k: Float) = if (k == 1f) this else FloatArray(size) { this[it] * k }
        val boost = columns[LogRole.BOOST]?.let { c -> LogRole.kpa(c.unit)?.let { c.v.times(it) } }
        // a gauge of its own knows better than the ECU's sensor, which stops at 11,1 on many cars
        val afr = (columns[LogRole.WIDEBAND] ?: columns[LogRole.AFR])?.let { c -> c.v.times(if (LogRole.isLambda(c.unit)) LogRole.STOICH else 1f) }
        return find(t, plain(LogRole.RPM), plain(LogRole.PEDAL), plain(LogRole.THROTTLE), boost, plain(LogRole.FBKC), afr, plain(LogRole.GEAR))
    }

    private fun atEnd(v: FloatArray, a: Int, b: Int): Float? {
        val last = ArrayList<Float>(3)
        var i = minOf(b, v.size - 1)
        while (i >= a && last.size < 3) { if (!v[i].isNaN()) last += v[i]; i-- }
        return if (last.isEmpty()) null else last.sorted()[last.size / 2]
    }

    private fun most(v: FloatArray, a: Int, b: Int): Int? {
        val seen = HashMap<Int, Int>()
        for (i in a..minOf(b, v.size - 1)) if (!v[i].isNaN()) seen[v[i].toInt()] = (seen[v[i].toInt()] ?: 0) + 1
        return seen.maxByOrNull { it.value }?.key?.takeIf { it > 0 }
    }

    /** The piece of the log to show for [p]: [AROUND_S] on each side, inside the file. */
    fun window(p: Pull, t: DoubleArray): Pair<Double, Double> =
        maxOf(t.first(), p.startS - AROUND_S) to minOf(t.last(), p.startS + p.seconds + AROUND_S)

    // ---- in words ----

    /**
     * «1 · 14:05:32 · 2600–6400 об/мин · 4,8 с · наддув до 1,12 бар · FBKC −1,4°», with the mixture and the gear if they
     * were logged. [startMs]: the wall clock of the log's zero second, null when unknown (then the time from the start).
     */
    fun text(p: Pull, number: Int, startMs: Long?): String = buildList {
        add("$number")
        add(startMs?.let { SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(it + (p.startS * 1000).toLong())) } ?: clock(p.startS))
        add("${ten(p.rpmFrom)}–${ten(p.rpmTo)} об/мин")
        add("${num(p.seconds, 1)} с")
        p.gear?.let { add("передача $it") }
        p.boostKpa?.let { add("наддув до ${num(it / 100.0, 2)} бар") }
        p.afr?.let { add("AFR в конце ${num(it.toDouble(), 1)}") }
        p.fbkc?.let { add("FBKC ${if (it > -0.05f) "0" else "−" + num(-it.toDouble(), 1)}°") }
    }.joinToString(" · ")

    /** What to say when there is none. */
    fun nothing(f: Found): String = when {
        f.maxGas >= f.limit -> "Разгонов с полным газом не найдено"
        f.byPedal -> "Педаль в этом логе нажимали не больше ${f.maxGas.toInt()} %: полного газа не было"
        // some throttle bodies stop short of the limit with the pedal on the floor
        else -> "Дроссель в этом логе не поднимался выше ${f.maxGas.toInt()} %, полный газ не определить"
    }

    private fun ten(v: Float) = Math.round(v / 10f) * 10

    private fun clock(s: Double): String {
        val x = s.toLong().coerceAtLeast(0)
        return if (x >= 3600) "%d:%02d:%02d".format(x / 3600, x / 60 % 60, x % 60) else "%d:%02d".format(x / 60, x % 60)
    }

    private fun num(v: Double, digits: Int): String =
        String.format(Locale.US, "%.${digits}f", v).let { if (I18n.english) it else it.replace('.', ',') }
}
