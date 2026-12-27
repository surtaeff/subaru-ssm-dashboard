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

    /** The table's rows after a tap on [key]; null stands for all of [every], so a log with other parameters opens whole. */
    fun toggled(rows: Set<String>?, every: Set<String>, key: String): Set<String>? {
        val now = rows ?: every
        return (if (key in now) now - key else now + key).takeIf { it.size < every.size }
    }

    /** The rows kept from another log, as far as this one has them; null (all) when it has none of them. */
    fun kept(rows: Set<String>?, every: Set<String>): Set<String>? =
        rows?.filterTo(LinkedHashSet()) { it in every }?.takeIf { it.isNotEmpty() && it.size < every.size }

    /** What a high number says of a row: nothing by itself, or that less of it is worse. */
    enum class Kind { PLAIN, KNOCK, IAM }

    /**
     * How red a cell is, from 0 (green) to 1 (red), as tuners' tables show it: by where [v] is between the row's [min] and
     * [max]. Timing taken away for knock and a fallen IAM are the other way round, the less the redder, and by scales of their
     * own: an IAM of 0,5 through the whole log is red, one of 0,95 is not. Null: no colour, the row does not change.
     */
    fun heat(v: Float, min: Float, max: Float, kind: Kind = Kind.PLAIN): Float? = when {
        v.isNaN() || min.isNaN() || max.isNaN() -> null
        // a degree here and there is seen, four and more are red; nothing taken away is green
        kind == Kind.KNOCK -> if (v < 0f) (0.3f + 0.7f * v / minOf(min, KNOCK_RED)).coerceIn(0f, 1f) else 0f
        // whole is 1, or 16 as some tables have it; yellow at 0,75, where the app warns, red at a half
        kind == Kind.IAM -> (2f - 2f * v / (if (max > 1.5f) 16f else 1f)).coerceIn(0f, 1f)
        max <= min -> null
        else -> ((v - min) / (max - min)).coerceIn(0f, 1f)
    }

    private const val KNOCK_RED = -4f
}
