package kg.forester.sg.data

import kg.forester.sg.service.LogColumns
import java.io.BufferedReader
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.BitSet
import java.util.Locale

/**
 * A CSV log in memory: a column is numbers (NaN where the cell was empty or a word), null when it has none at all.
 * [own]: a file of the app's, its first column ms (from the start or the epoch) or a date; else another program's, its
 * time in [timeCol]. [ms]: the time of each row, never going back. [words]: the column «type» of battery.csv.
 */
class LogTable(
    val head: List<String>, val sep: Char, val own: Boolean, val timeCol: Int, val ms: LongArray,
    private val columns: Array<FloatArray?>, val words: Array<String?>?,
) {
    val rows get() = ms.size
    fun column(c: Int): FloatArray? = columns.getOrNull(c)
}

/**
 * Reads a CSV line by line into arrays of numbers. Up to 1.0-beta27 the whole file was held as lines and once more as a
 * list of strings per cell, about 70 MB for an hour's drive, and each cell went through a regular expression: a long
 * «читаю…», and on a unit with 1-2 GB a drive of 2-3 hours could not be opened at all. Now some 9 MB an hour.
 */
object LogReader {
    /** Lines read of one file: nine hours at 12 a second. */
    const val MAX_LINES = 400_000

    /** [open] gives the file from its start (it may be read twice), [bytes] is its size; null: not a line under a header. */
    fun read(open: () -> BufferedReader, bytes: Long): LogTable? =
        when (val o = open().use { own(it, bytes) }) {
            Own.Empty -> null
            Own.Not -> open().use { foreign(it, bytes) }
            is Own.Table -> o.t
        }

    private sealed interface Own {
        object Empty : Own
        object Not : Own
        class Table(val t: LogTable) : Own
    }

    private fun own(r: BufferedReader, bytes: Long): Own {
        val first = firstLine(r) ?: return Own.Empty
        val sep = CsvRead.separator(first)
        if (sep != ',') return Own.Not
        val head = CsvRead.split(first, sep)
        val type = if ("volts" in head) head.indexOf("type") else -1
        if (type < 0 && others(head)) return Own.Not
        val b = Builder(head.size, bytes)
        val words = if (type >= 0) ArrayList<String?>() else null
        val known = HashMap<String, String>()
        val cells = Cells()
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        forEachRow(r, cells, sep) { line ->
            val s = cells.text
            val ms = cells.long(0) ?: runCatching { date.parse(cells.string(0))?.time }.getOrNull() ?: return Own.Not
            b.row(ms, line.length)
            for (c in 1 until minOf(cells.count, head.size)) {
                if (c == type) continue
                b.put(c, cell(s, cells.from(c), cells.to(c)))
            }
            words?.add(if (type < cells.count) cells.string(type).let { known.getOrPut(it) { it } } else null)
        }
        if (b.rows == 0) return Own.Empty
        return Own.Table(LogTable(head, sep, true, 0, forward(b.times()), b.columns(), words?.toTypedArray()))
    }

    /**
     * Another program's header, though its first column counts ms as ours does: no column of ours in it, and names with
     * their units. RomRaider writes such files; read as ours they had neither units nor pulls (up to 1.0-beta32).
     */
    private fun others(head: List<String>): Boolean {
        val cells = head.map { it.trim() }
        // our short names, and our full ones in Russian: «IAM» and «AFR» are everybody's words (a JDMScan log with the column
        // «IAM» was taken for ours, ecutunr, 2026-12-28)
        fun our(c: String) = c in ours || c.any { it in 'а'..'я' || it in 'А'..'Я' } && LogColumns.keyOf(c) in ours
        if (cells.any { it == LogColumns.EPOCH_MS || it == LogColumns.T_MS || our(it) || TICKED.containsMatchIn(it) }) return false
        return cells.drop(1).any { c -> CsvRead.nameAndUnit(c).let { (name, unit) -> unit.isNotEmpty() || LogRole.of(name, unit) != null } }
    }

    private val ours by lazy { LogColumns.all.mapTo(HashSet()) { it.key } }
    /** A parameter ticked on «Датчики»: "P12 Name units". */
    private val TICKED = Regex("^[PE]\\d+ ")

    private fun foreign(r: BufferedReader, bytes: Long): LogTable? {
        val first = firstLine(r) ?: return null
        val sep = CsvRead.separator(first)
        val head = CsvRead.split(first, sep)
        val tc = CsvRead.timeColumn(head)
        val b = Builder(head.size, bytes)
        val stamps = ArrayList<String>()
        val cells = Cells()
        forEachRow(r, cells, sep) { line ->
            b.row(0L, line.length)
            stamps += if (tc < cells.count) cells.string(tc) else ""
            for (c in 0 until minOf(cells.count, head.size)) {
                if (c == tc) continue
                val v = plain(cells.text, cells.from(c), cells.to(c))
                b.put(c, if (v.isNaN() && cells.to(c) > cells.from(c)) CsvRead.number(cells.string(c), sep) else v)
            }
        }
        if (b.rows == 0) return null
        return LogTable(head, sep, false, tc, forward(CsvRead.times(stamps, head.getOrElse(tc) { "" })), b.columns(), null)
    }

    /**
     * The rows [i0] to [i1] (as [read] counts them) with the file's header, from [r] to [w], a line at a time; how many
     * went.
     */
    fun cut(r: BufferedReader, w: Writer, sep: Char, i0: Int, i1: Int): Int {
        // the header as it is, a BOM with it
        var head = r.readLine() ?: return 0
        while (head.isBlank()) head = r.readLine() ?: return 0
        w.write(head); w.write("\n")
        val cells = Cells()
        var i = 0
        var n = 0
        forEachRow(r, cells, sep) { line ->
            if (i in i0 until i1) { w.write(line); w.write("\n"); n++ }
            if (++i >= i1) return n
        }
        return n
    }

    private fun firstLine(r: BufferedReader): String? {
        while (true) {
            val l = r.readLine() ?: return null
            if (l.isNotBlank()) return l.removePrefix("\uFEFF")
        }
    }

    /** Blank and one-cell lines are no rows: the last line of a log cut by a power loss. */
    private inline fun forEachRow(r: BufferedReader, cells: Cells, sep: Char, row: (String) -> Unit) {
        var lines = 1
        while (lines < MAX_LINES) {
            val line = r.readLine() ?: return
            if (line.isBlank()) continue
            lines++
            cells.split(line, sep)
            if (cells.count >= 2) row(line)
        }
    }

    /**
     * Time never goes back on a chart: a clock of the day that passes midnight goes on into the next one, a row out of
     * order (or a unit's clock set back) stays at the time of the one before.
     */
    internal fun forward(raw: LongArray): LongArray {
        var add = 0L
        var prev = Long.MIN_VALUE
        for (i in raw.indices) {
            var x = raw[i] + add
            if (x < prev && prev - x > 43_200_000L && raw[i] < 86_400_000L) { add += 86_400_000L; x += 86_400_000L }
            x = maxOf(x, prev)
            prev = x
            raw[i] = x
        }
        return raw
    }

    /** A cell of the app's own files: a plain number, one with an exponent (a ticked parameter over 10 million), or a word. */
    private fun cell(s: CharSequence, from: Int, to: Int): Float {
        val v = plain(s, from, to)
        if (!v.isNaN() || to <= from || s[from].isLetter()) return v
        return s.subSequence(from, to).toString().toFloatOrNull() ?: Float.NaN
    }

    /** "12", "-0.75", "+3.": NaN for anything else, an empty cell too. */
    internal fun plain(s: CharSequence, from: Int, to: Int): Float {
        var i = from
        if (i >= to) return Float.NaN
        val minus = s[i] == '-'
        if (minus || s[i] == '+') i++
        var m = 0L
        var digits = 0
        var after = -1
        while (i < to) {
            val c = s[i++]
            if (c in '0'..'9') {
                if (++digits > 18) return Float.NaN
                m = m * 10 + (c - '0')
                if (after >= 0) after++
            } else if (c == '.' && after < 0) after = 0
            else return Float.NaN
        }
        if (digits == 0) return Float.NaN
        val v = (if (after > 0) m / TENS[after] else m.toDouble()).toFloat()
        return if (minus) -v else v
    }

    private val TENS = DoubleArray(19).also { it[0] = 1.0; for (i in 1 until it.size) it[i] = it[i - 1] * 10.0 }

    /** Where the cells of a line are, trimmed; the arrays are used again for the next line. */
    private class Cells {
        var text: CharSequence = ""
            private set
        var count = 0
            private set
        private var a = IntArray(64)
        private var b = IntArray(64)

        fun from(c: Int) = a[c]
        fun to(c: Int) = b[c]
        fun string(c: Int): String = text.subSequence(a[c], b[c]).toString()

        fun split(line: String, sep: Char) {
            count = 0
            if ('"' in line) {
                // quotes take the usual way
                val sb = StringBuilder()
                val cells = CsvRead.split(line, sep)
                for (c in cells) { val from = sb.length; sb.append(c); add(from, sb.length) }
                text = sb
                return
            }
            text = line
            var from = 0
            while (true) {
                val end = line.indexOf(sep, from).let { if (it < 0) line.length else it }
                var x = from
                var y = end
                while (x < y && line[x].isWhitespace()) x++
                while (y > x && line[y - 1].isWhitespace()) y--
                add(x, y)
                if (end == line.length) return
                from = end + 1
            }
        }

        private fun add(from: Int, to: Int) {
            if (count == a.size) { a = a.copyOf(count * 2); b = b.copyOf(count * 2) }
            a[count] = from
            b[count] = to
            count++
        }

        /** Whole milliseconds, null for anything else. */
        fun long(c: Int): Long? {
            var i = a[c]
            val to = b[c]
            val minus = i < to && text[i] == '-'
            if (minus) i++
            if (i >= to || to - i > 18) return null
            var v = 0L
            while (i < to) {
                val ch = text[i++]
                if (ch !in '0'..'9') return null
                v = v * 10 + (ch - '0')
            }
            return if (minus) -v else v
        }
    }

    /** The columns as they fill: the rows there will be are told from the size of the file and the lines so far. */
    private class Builder(columns: Int, private val bytes: Long) {
        private val cols = arrayOfNulls<FloatArray>(columns)
        private var ms = LongArray(FIRST)
        private var chars = 0L
        var rows = 0
            private set

        fun row(time: Long, length: Int) {
            if (rows == ms.size) grow(maxOf((bytes * rows / chars * 17 / 16 + 16).coerceAtMost(MAX_LINES.toLong()).toInt(), rows + rows / 4 + 16))
            chars += length + 1
            ms[rows++] = time
        }

        /** A cell of the row begun last. A column gets its array with its first number: many of a log have none. */
        fun put(c: Int, v: Float) {
            if (v.isNaN()) return
            val a = cols[c] ?: FloatArray(ms.size) { Float.NaN }.also { cols[c] = it }
            a[rows - 1] = v
        }

        private fun grow(to: Int) {
            ms = ms.copyOf(to)
            for (c in cols.indices) cols[c]?.let { old -> cols[c] = old.copyOf(to).also { it.fill(Float.NaN, old.size, to) } }
        }

        fun times(): LongArray = ms.copyOf(rows)

        fun columns(): Array<FloatArray?> {
            for (c in cols.indices) cols[c]?.let { if (it.size != rows) cols[c] = it.copyOf(rows) }
            return cols
        }

        private companion object {
            const val FIRST = 2048
        }
    }
}

/**
 * Before which rows of a log with the times [t] (s) the line breaks: those further than [limitS] after the row before
 * (the app's one rule of a pause, [kg.forester.sg.service.Pauses]: the breaks are the pauses the line under the file's
 * name counts). It was 5 s for any log, and a silence of the ECU of four seconds in a drive read twelve times a second
 * looked like a straight line of readings.
 */
fun logHoles(t: DoubleArray, limitS: Double): BitSet {
    val holes = BitSet(t.size)
    for (i in 1 until t.size) if (t[i] - t[i - 1] > limitS) holes.set(i)
    return holes
}

/**
 * A column with empty cells between its numbers, up to [limitS] of them: read now and then (a pull on the dyno has rows of
 * what the fast poll reads, the rest comes with each full read), so its line goes on over them. The breaks it then has:
 * [holes] and those after longer silences of its own. Null: it has no such cells and is drawn as ever.
 */
fun emptyCells(v: FloatArray, t: DoubleArray, holes: BitSet, limitS: Double = 5.0): BitSet? {
    var last = -1
    var own: BitSet? = null
    var any = false
    for (i in 0 until minOf(v.size, t.size)) {
        if (v[i].isNaN()) continue
        if (last >= 0 && i - last > 1) {
            if (t[i] - t[last] <= limitS) any = true else (own ?: (holes.clone() as BitSet).also { own = it }).set(i)
        }
        last = i
    }
    return if (any) own ?: holes else null
}

/**
 * A log's column with the lowest, highest, sum and number of each [SIZE] rows kept: a zoomed out chart and its min / mean
 * / max go by blocks instead of by the 40 000 rows of an hour on every step of two fingers. [holes]: see [logHoles].
 */
class LogBlocks(private val v: FloatArray, private val holes: BitSet) {
    private val n = (v.size + SIZE - 1) / SIZE
    private val lo = FloatArray(n)
    private val hi = FloatArray(n)
    private val sum = DoubleArray(n)
    private val count = IntArray(n)

    init {
        for (b in 0 until n) {
            var l = Float.POSITIVE_INFINITY; var h = Float.NEGATIVE_INFINITY; var s = 0.0; var k = 0
            for (i in b * SIZE until minOf(v.size, (b + 1) * SIZE)) {
                val x = v[i]
                if (x.isNaN()) continue
                if (x < l) l = x
                if (x > h) h = x
                s += x; k++
            }
            lo[b] = l; hi[b] = h; sum[b] = s; count[b] = k
        }
    }

    /** min, mean, max and how many of the numbers in the rows from [i0] to [i1]; NaN, NaN, NaN, 0 without any. */
    fun stats(i0: Int, i1: Int): FloatArray {
        var mn = Float.POSITIVE_INFINITY; var mx = Float.NEGATIVE_INFINITY; var s = 0.0; var k = 0
        walk(i0, i1, { b -> if (count[b] > 0) { mn = minOf(mn, lo[b]); mx = maxOf(mx, hi[b]); s += sum[b]; k += count[b] } }) { i ->
            val x = v[i]
            if (!x.isNaN()) { if (x < mn) mn = x; if (x > mx) mx = x; s += x; k++ }
        }
        return if (k == 0) floatArrayOf(Float.NaN, Float.NaN, Float.NaN, 0f) else floatArrayOf(mn, (s / k).toFloat(), mx, k.toFloat())
    }

    /** The first row from [i0] to [i1] with the lowest or the [highest] value; null without any. */
    fun extreme(i0: Int, i1: Int, highest: Boolean): Int? {
        val st = stats(i0, i1)
        val want = if (highest) st[2] else st[0]
        if (want.isNaN()) return null
        walk(i0, i1, { b ->
            if (count[b] > 0 && (if (highest) hi[b] else lo[b]) == want) return (b * SIZE until (b + 1) * SIZE).first { v[it] == want }
        }) { i -> if (v[i] == want) return i }
        return null
    }

    /**
     * The line of the rows from [i0] to [i1] with the times [t], as [columns] columns from [w0] to [w1]: pieces without a
     * hole or an empty cell, each of them triples of column, lowest, highest. [bridge]: empty cells don't end a piece, only
     * the holes do (a value read now and then: the line between its reads).
     */
    fun pieces(t: DoubleArray, i0: Int, i1: Int, w0: Double, w1: Double, columns: Float, bridge: Boolean = false): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        var piece = FloatArray(96)
        var k = 0
        var col = -1; var l = 0f; var h = 0f
        val scale = columns / (w1 - w0)
        fun columnOf(i: Int) = ((t[i] - w0) * scale).toInt()
        fun flush() {
            if (col < 0) return
            if (k + 3 > piece.size) piece = piece.copyOf(piece.size * 2)
            piece[k++] = col.toFloat(); piece[k++] = l; piece[k++] = h
            col = -1
        }
        fun end() { flush(); if (k > 0) { out += piece.copyOf(k); k = 0 } }
        fun take(c: Int, low: Float, high: Float) {
            if (c != col) { flush(); col = c; l = low; h = high } else { if (low < l) l = low; if (high > h) h = high }
        }
        fun row(i: Int) {
            if (holes[i]) end()
            if (v[i].isNaN()) { if (!bridge) end(); return }
            take(columnOf(i), v[i], v[i])
        }
        fun block(b: Int) {
            val from = b * SIZE
            val unbroken = holes.nextSetBit(from).let { it < 0 || it >= from + SIZE }
            if (count[b] == 0) { if (!bridge || !unbroken) end(); return }
            val whole = count[b] == SIZE && unbroken
            if (whole && columnOf(from) == columnOf(from + SIZE - 1)) { take(columnOf(from), lo[b], hi[b]); return }
            for (i in from until from + SIZE) row(i)
        }
        walk(i0, i1, { block(it) }) { row(it) }
        end()
        return out
    }

    /** The rows from [i0] to [i1]: whole blocks by [block], the rest by [row]. */
    private inline fun walk(i0: Int, i1: Int, block: (Int) -> Unit, row: (Int) -> Unit) {
        val to = i1.coerceAtMost(v.size)
        var i = i0.coerceAtLeast(0)
        while (i < to) {
            if (i % SIZE == 0 && i + SIZE <= to) { block(i / SIZE); i += SIZE } else { row(i); i++ }
        }
    }

    companion object {
        const val SIZE = 64
    }
}
