package kg.forester.sg.data

import java.text.DecimalFormatSymbols

/** The log's table (a row a parameter, a column a record) in numbers: what its cells say and where it stands. */
object LogGrid {
    /** How many decimals the numbers of a row have, the same in all of it: as in the file, fewer where they are large. */
    fun decimals(v: FloatArray): Int {
        var most = 0f
        var need = 0
        // a drive's log has tens of thousands of rows: a couple of thousand of them say how it was written
        val step = (v.size / 2000).coerceAtLeast(1)
        for (i in v.indices) {
            val a = kotlin.math.abs(v[i])
            if (a.isNaN()) continue
            if (a > most) most = a
            if (i % step == 0) while (need < 3 && !whole(a.toDouble() * TENS[need])) need++
        }
        return minOf(need, when { most >= 1000f -> 0; most >= 100f -> 1; most >= 10f -> 2; else -> 3 })
    }

    /** A float read from «12.34» is off by its own precision, not by a digit more. */
    private fun whole(x: Double) = kotlin.math.abs(x - Math.rint(x)) <= maxOf(1e-4, x * 2e-7)

    /** [v] with [decimals] of them; by hand, as hundreds of cells are written on every step of a finger. "" for no value. */
    fun text(v: Float, decimals: Int, comma: Char = COMMA): String {
        if (v.isNaN()) return ""
        if (v.isInfinite()) return "∞"
        val x = Math.round(kotlin.math.abs(v).toDouble() * TENS[decimals])
        val sign = if (v < 0 && x != 0L) "-" else ""
        if (decimals == 0) return sign + x
        val k = TENS[decimals].toLong()
        return sign + x / k + comma + (x % k).toString().padStart(decimals, '0')
    }

    /** The moment of a record from the start of the log, to a tenth: records come several times a second. */
    fun moment(s: Double, comma: Char = COMMA): String {
        val d = Math.round(s.coerceAtLeast(0.0) * 10)
        val x = d / 10
        val h = x / 3600
        val sec = (x % 60).toString().padStart(2, '0')
        return (if (h > 0) "$h:" + (x / 60 % 60).toString().padStart(2, '0') else "${x / 60}") + ":$sec$comma${d % 10}"
    }

    /** The first column with [row] in the middle of the [shown] ones, of [rows] in all. */
    fun centred(row: Int, shown: Float, rows: Int): Double = inside(row + 0.5 - shown / 2.0, shown, rows)

    /** The first column kept where there are records to show. */
    fun inside(first: Double, shown: Float, rows: Int): Double = first.coerceIn(0.0, (rows - shown.toDouble()).coerceAtLeast(0.0))

    /** How many charts are readable one under another in [heightDp] of the viewer: four as before, up to [MOST_CHARTS]. */
    fun charts(heightDp: Float): Int = ((heightDp - 130f) / 56f).toInt().coerceIn(4, MOST_CHARTS)

    const val MOST_CHARTS = 8
    private val TENS = doubleArrayOf(1.0, 10.0, 100.0, 1000.0)
    private val COMMA get() = DecimalFormatSymbols.getInstance().decimalSeparator
}
