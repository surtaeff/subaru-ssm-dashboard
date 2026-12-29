package kg.forester.sg.rom

import java.util.Locale

/** A table's numbers: [cols] across, [rows] down, with its axes' values (NaN where an axis has none). */
class RomGrid(val cols: Int, val rows: Int, val x: DoubleArray, val y: DoubleArray, val v: DoubleArray) {
    operator fun get(c: Int, r: Int): Double = v[r * cols + c]
}

/** What was copied: [cols] by [rows] values, line by line, in [units]. */
class RomPiece(val cols: Int, val rows: Int, val v: DoubleArray, val units: String)

/**
 * One ROM being edited: [original] as opened, [bytes] with the edits. The file it came from is never touched: [build] gives
 * the bytes for a new one, with the checksum put right and counted again.
 */
class RomSession(val name: String, val original: ByteArray, val def: RomDef) {
    val bytes: ByteArray = original.copyOf()

    /** The definition's tables that lie inside this ROM. */
    val tables: List<RomTable> = def.tables.filter { it.inside(original.size) }

    /**
     * The opened file's checksum. All of it wrong is believed only of a ROM whose definition says it has this kind: in
     * another make's the same place holds something else, and «putting it right» would spoil it.
     */
    val checksum: RomChecksum.State = RomChecksum.state(original).let {
        if (it == RomChecksum.State.BAD && !def.checksum.startsWith("subarudbw", true) && !RomChecksum.anyRight(original)) RomChecksum.State.UNKNOWN else it
    }

    private class Patch(val at: Int, val was: ByteArray)
    private val done = ArrayList<Pair<RomTable, List<Patch>>>()
    private val editable = HashMap<RomTable, Boolean>()
    val canUndo: Boolean get() = done.isNotEmpty()

    fun grid(t: RomTable, of: ByteArray = bytes): RomGrid = RomGrid(t.cols, t.rows, axis(t.x, t.cols, of), axis(t.y, t.rows, of), DoubleArray(if (t.switch) 0 else t.count) { value(t, it, of) })

    private fun axis(a: RomAxis?, n: Int, of: ByteArray): DoubleArray = DoubleArray(n) { i ->
        val s = a?.scaling
        val st = s?.storage
        if (a?.addr == null || st == null) Double.NaN else s.value(st.read(of, a.addr + i * st.bytes, s.little))
    }

    fun value(t: RomTable, cell: Int, of: ByteArray = bytes): Double = t.scaling.value(t.scaling.storage!!.read(of, t.at(cell), t.scaling.little))

    /**
     * Whether what is shown can be written back: the definition's formula there and the one back must give the same bytes for
     * every cell of the ROM as opened. A formula with a slip in it would write another number than the one on the screen.
     */
    fun editable(t: RomTable): Boolean = editable.getOrPut(t) {
        t.switch || (0 until t.count).all { i ->
            val st = t.scaling.storage!!
            val raw = st.read(original, t.at(i), t.scaling.little)
            val back = t.scaling.raw(t.scaling.value(raw))
            if (!back.isFinite()) false
            else if (st == RomStorage.FLOAT) Math.abs(back - raw) <= 1e-4 * maxOf(1.0, Math.abs(raw)) else Math.abs(back - raw) < 0.5
        }
    }

    /** [to] gives a cell's new raw number from the value and the raw one it has now; null or not a number leaves it. */
    private fun write(t: RomTable, cells: Collection<Int>, to: (Int, Double, Double) -> Double?) {
        if (t.switch || !editable(t)) return
        val st = t.scaling.storage!!
        val patches = ArrayList<Patch>()
        for (i in cells.distinct()) {
            if (i !in 0 until t.count) continue
            val at = t.at(i)
            val old = st.read(bytes, at, t.scaling.little)
            val raw = to(i, t.scaling.value(old), old)?.takeIf { it.isFinite() } ?: continue
            val was = bytes.copyOfRange(at, at + st.bytes)
            st.write(bytes, at, raw, t.scaling.little)
            if (!was.contentEquals(bytes.copyOfRange(at, at + st.bytes))) patches += Patch(at, was)
        }
        if (patches.isNotEmpty()) done += t to patches
    }

    private fun values(t: RomTable, cells: Collection<Int>, to: (Int, Double) -> Double) = write(t, cells) { i, now, _ ->
        // the same number again must not move a byte
        to(i, now).takeIf { it.isFinite() && it != now }?.let(t.scaling::raw)
    }

    fun set(t: RomTable, cells: Collection<Int>, v: Double) = values(t, cells) { _, _ -> v }
    fun add(t: RomTable, cells: Collection<Int>, d: Double) = values(t, cells) { _, v -> v + d }
    /** One press of plus or minus ([dir] 1 or -1): the definition's step, but never less than the cell can hold. */
    fun step(t: RomTable, cells: Collection<Int>, dir: Int) = write(t, cells) { _, now, old ->
        val raw = t.scaling.raw(now + inc(t) * dir)
        if (t.scaling.storage == RomStorage.FLOAT || Math.rint(raw) != old) raw else old + Math.signum(raw - old)
    }

    fun inc(t: RomTable): Double = t.scaling.inc?.takeIf { it > 0 } ?: Math.pow(10.0, -t.scaling.decimals.toDouble())

    /** By [percent]: 10 is a tenth more. */
    fun scale(t: RomTable, cells: Collection<Int>, percent: Double) = values(t, cells) { _, v -> v * (1 + percent / 100) }

    /**
     * Even between the edges of the rectangle around [cells], by the axes' values: their steps are seldom the same.
     * [RomWay.BOTH] knows only the four corners, the other two each line's or column's own ends.
     */
    fun interpolate(t: RomTable, cells: Collection<Int>, way: RomWay) {
        if (cells.size < 3 || t.switch) return
        val c0 = cells.minOf { it % t.cols }; val c1 = cells.maxOf { it % t.cols }
        val r0 = cells.minOf { it / t.cols }; val r1 = cells.maxOf { it / t.cols }
        val g = grid(t)
        fun part(a: DoubleArray, i: Int, lo: Int, hi: Int): Double {
            if (hi == lo) return 0.0
            val even = (i - lo) / (hi - lo).toDouble()
            val p = (a[i] - a[lo]) / (a[hi] - a[lo])
            return if (p.isFinite() && p in 0.0..1.0) p else even
        }
        values(t, cells) { i, _ ->
            val x = part(g.x, i % t.cols, c0, c1)
            val y = part(g.y, i / t.cols, r0, r1)
            when (way) {
                RomWay.ACROSS -> (i / t.cols).let { r -> g[c0, r] * (1 - x) + g[c1, r] * x }
                RomWay.DOWN -> (i % t.cols).let { c -> g[c, r0] * (1 - y) + g[c, r1] * y }
                RomWay.BOTH -> (g[c0, r0] * (1 - x) + g[c1, r0] * x) * (1 - y) + (g[c0, r1] * (1 - x) + g[c1, r1] * x) * y
            }
        }
    }

    /** The rectangle around [cells], as values: it can go into a table of another storage, or of another ROM. */
    fun copy(t: RomTable, cells: Collection<Int>): RomPiece {
        val c = cells.minOf { it % t.cols }..cells.maxOf { it % t.cols }
        val r = cells.minOf { it / t.cols }..cells.maxOf { it / t.cols }
        return RomPiece(c.count(), r.count(), r.flatMap { y -> c.map { x -> value(t, t.cell(x, y)) } }.toDoubleArray(), t.scaling.units)
    }

    /** [p] with its first corner on the cell [at], cell for cell: the axes aren't looked at. Returns how many cells of it did not fit. */
    fun paste(t: RomTable, at: Int, p: RomPiece): Int {
        val to = LinkedHashMap<Int, Double>()
        for (y in 0 until p.rows) for (x in 0 until p.cols) {
            val c = at % t.cols + x
            val r = at / t.cols + y
            if (c < t.cols && r < t.rows) to[t.cell(c, r)] = p.v[y * p.cols + x]
        }
        values(t, to.keys) { i, _ -> to.getValue(i) }
        return p.v.size - to.size
    }

    // ---- axes

    /** One axis lies under many tables, and is read by each with its own scaling. */
    private data class AxisKey(val addr: Int, val elements: Int, val scaling: String, val across: Boolean)
    private fun key(a: RomAxis?, across: Boolean): AxisKey? = if (a?.addr == null || a.scaling?.storage == null) null else AxisKey(a.addr, a.elements, a.scaling.name, across)

    /** Every axis the ROM holds as a table of one line (or one column), so it is edited, taken back and listed like one. */
    private val axes: Map<AxisKey, RomTable> by lazy {
        val all = LinkedHashMap<AxisKey, RomTable>()
        for (t in tables) for ((a, across) in listOf(t.x to true, t.y to false)) {
            val k = key(a, across) ?: continue
            val line = RomAxis("", null, k.elements, null, emptyList())
            all.getOrPut(k) { RomTable("${a!!.name} (${t.name})", t.category, "", t.level, k.addr, a.scaling!!, line.takeIf { across }, line.takeIf { !across }, false) }
        }
        all
    }

    /** The axis of [t] as a table; null when its definition gives names, or nothing, in place of values. */
    fun axis(t: RomTable, across: Boolean): RomTable? = key(if (across) t.x else t.y, across)?.let(axes::get)

    /** The tables that an edit of [axis] moves; none when it is no axis. */
    fun owners(axis: RomTable): List<RomTable> = if (axes.values.none { it === axis }) emptyList() else tables.filter { t -> listOfNotNull(t.x, t.y).any { it.addr == axis.addr } }

    /** 1 when every value is above the one before, -1 when below, 0 when neither. */
    private fun order(t: RomTable, of: ByteArray): Int {
        val v = DoubleArray(t.count) { value(t, it, of) }
        return when { v.size < 2 -> 0; (1 until v.size).all { v[it] > v[it - 1] } -> 1; (1 until v.size).all { v[it] < v[it - 1] } -> -1; else -> 0 }
    }

    /** Edited axes whose values no longer go one way as they did: the ECU would look for its place in the table wrongly. */
    fun disordered(): List<RomTable> = changedAxes().filter { a -> order(a, original).let { it != 0 && it != order(a, bytes) } }

    private fun changedAxes(a: ByteArray = original, b: ByteArray = bytes): List<RomTable> = axes.values.filter { changed(it, a, b).isNotEmpty() }.distinctBy { it.addr }

    /** The bytes the ROM was opened with again. */
    fun revert(t: RomTable, cells: Collection<Int>) {
        if (t.switch) { put(t, t.span.first, original.copyOfRange(t.span.first, t.span.last + 1)); return }
        val n = t.scaling.storage!!.bytes
        val patches = cells.distinct().filter { it in 0 until t.count }.mapNotNull { i ->
            val at = t.at(i)
            val was = bytes.copyOfRange(at, at + n)
            original.copyInto(bytes, at, at, at + n)
            if (was.contentEquals(bytes.copyOfRange(at, at + n))) null else Patch(at, was)
        }
        if (patches.isNotEmpty()) done += t to patches
    }

    private fun put(t: RomTable, at: Int, b: ByteArray) {
        val was = bytes.copyOfRange(at, at + b.size)
        if (was.contentEquals(b)) return
        b.copyInto(bytes, at)
        done += t to listOf(Patch(at, was))
    }

    /** Takes the last edit back; the table it was in, to show it: it need not be the one on the screen. */
    fun undo(): RomTable? {
        val (t, patches) = done.removeLastOrNull() ?: return null
        patches.asReversed().forEach { it.was.copyInto(bytes, it.at) }
        return t
    }

    // ---- switches

    /** The state [of] has now; null: bytes the definition has no name for. */
    fun state(t: RomTable, of: ByteArray = bytes): String? = t.scaling.states.firstOrNull { (_, b) -> b.indices.all { of[t.addr + it] == b[it] } }?.first

    fun setState(t: RomTable, state: String) {
        // of two variants of one state the one the ROM was opened with
        val all = t.scaling.states.filter { it.first == state }
        val b = all.firstOrNull { (_, b) -> b.indices.all { original[t.addr + it] == b[it] } } ?: all.firstOrNull() ?: return
        put(t, t.addr, b.second)
    }

    // ---- what is changed

    fun changed(t: RomTable, a: ByteArray = original, b: ByteArray = bytes): Set<Int> {
        fun differ(from: Int, n: Int) = (from until from + n).any { a[it] != b[it] }
        return if (t.switch) { if (differ(t.span.first, t.span.last - t.span.first + 1)) setOf(0) else emptySet() }
        else (0 until t.count).filterTo(LinkedHashSet()) { differ(t.at(it), t.scaling.storage!!.bytes) }
    }

    fun changedTables(): List<RomTable> = tables.filter { changed(it).isNotEmpty() } + changedAxes()

    /** The edited cells outside the limits the definition gives: allowed, but worth another look. */
    fun odd(t: RomTable): List<Int> = if (t.switch) emptyList() else changed(t).filter { i ->
        val v = value(t, i)
        val slack = 0.5 * Math.pow(10.0, -t.scaling.decimals.toDouble())
        t.scaling.min?.let { v < it - slack } == true || t.scaling.max?.let { v > it + slack } == true
    }

    /** [elsewhere]: bytes that differ in no known table, the checksums aside. */
    class Diff(val tables: List<Pair<RomTable, Int>>, val elsewhere: Int)

    fun compareProblem(o: ByteArray): String? = when {
        o.size != original.size -> "другой размер образа"
        def.internalIdAt != null && !RomDefs.fits(o, def.internalId, def.internalIdAt) -> "другая прошивка, таблицы в ней лежат по другим адресам"
        else -> null
    }

    /** The tables this ROM, as edited, has other than [o]. */
    fun compare(o: ByteArray): Diff {
        val known = java.util.BitSet(bytes.size)
        for (t in tables) {
            known.set(t.span.first, t.span.last + 1)
            for (a in listOfNotNull(t.x, t.y)) a.addr?.let { known.set(it, it + a.elements * a.scaling!!.storage!!.bytes) }
        }
        RomChecksum.span(bytes.size).let { if (!it.isEmpty()) known.set(it.first, it.last + 1) }
        return Diff((tables + changedAxes(o, bytes)).map { it to changed(it, o, bytes).size }.filter { it.second > 0 }, bytes.indices.count { bytes[it] != o[it] && !known[it] })
    }

    /** The ROM to save; null when its checksum is not known, or does not come out right after all. */
    fun build(): ByteArray? {
        if (checksum == RomChecksum.State.UNKNOWN || RomChecksum.state(bytes) == RomChecksum.State.UNKNOWN) return null
        val out = bytes.copyOf()
        RomChecksum.fix(out)
        return out.takeIf { RomChecksum.state(it) == RomChecksum.State.OK || RomChecksum.state(it) == RomChecksum.State.OFF }
    }

    /** Every change in words, saved beside the ROM: what was and what is. */
    fun changesText(): String = buildString {
        append("CarPulse, ${def.internalId}").append(if (def.car.isEmpty()) "" else ", ${def.car}").append("\n").append(name).append("\n")
        for (t in changedTables()) {
            append("\n").append(t.name).append(if (t.scaling.units.isEmpty()) "" else " (${t.scaling.units})").append("\n")
            if (t.switch) { append("  ${state(t, original) ?: "?"} -> ${state(t) ?: "?"}\n"); continue }
            val g = grid(t)
            for (i in changed(t)) {
                val at = listOf(t.x to g.x.getOrNull(i % t.cols), t.y to g.y.getOrNull(i / t.cols)).mapNotNull { (a, v) ->
                    val n = if (a === t.x) i % t.cols else i / t.cols
                    // a cell of an axis has only its number
                    if (a == null) null else if (a.name.isEmpty()) "${n + 1}" else "${a.name} " + (if (v != null && v.isFinite()) text(v, a.scaling!!.decimals) else a.labels.getOrNull(n) ?: "?") }
                append("  ").append(at.joinToString(", ")).append(if (at.isEmpty()) "" else ": ")
                    .append(text(value(t, i, original), t.scaling.decimals)).append(" -> ").append(text(value(t, i), t.scaling.decimals)).append("\n")
            }
        }
    }

    companion object {
        fun text(v: Double, decimals: Int): String = if (v.isFinite()) "%.${decimals}f".format(Locale.US, v).let { if (it.trim('-', '0', '.').isEmpty()) it.removePrefix("-") else it } else "—"
    }
}

/** Which way [RomSession.interpolate] goes: from the four corners, or line by line, or column by column. */
enum class RomWay { BOTH, ACROSS, DOWN }

/** A rectangle of a table's cells between two corners, by their numbers. */
data class RomSelection(val from: Int, val to: Int) {
    fun cells(cols: Int): List<Int> {
        val c = minOf(from % cols, to % cols)..maxOf(from % cols, to % cols)
        val r = minOf(from / cols, to / cols)..maxOf(from / cols, to / cols)
        return r.flatMap { y -> c.map { x -> y * cols + x } }
    }

    /** The ways to interpolate that would change something here: between two neighbours there is nothing to put. */
    fun ways(cols: Int): List<RomWay> {
        val across = kotlin.math.abs(from % cols - to % cols) >= 2
        val down = kotlin.math.abs(from / cols - to / cols) >= 2
        return listOfNotNull(RomWay.BOTH.takeIf { across && down }, RomWay.ACROSS.takeIf { across }, RomWay.DOWN.takeIf { down })
    }

    companion object {
        /** The cell at [x], [y] of the whole table laid out in cells of [cellW] by [cellH]; past an edge, the last one before it. */
        fun under(x: Float, y: Float, cellW: Float, cellH: Float, cols: Int, rows: Int): Int =
            (y / cellH).toInt().coerceIn(0, rows - 1) * cols + (x / cellW).toInt().coerceIn(0, cols - 1)

        /** A tap on [cell]: with [area] the rectangle stretches to it, else it alone, or nothing if it was picked alone. */
        fun tap(now: RomSelection?, cell: Int, area: Boolean): RomSelection? = when {
            area && now != null -> RomSelection(now.from, cell)
            now == RomSelection(cell, cell) -> null
            else -> RomSelection(cell, cell)
        }
    }
}

/** How large a table's cells are drawn, in dp: the heading column, a cell's width and height, the figures. */
data class RomCells(val head: Float, val w: Float, val h: Float, val font: Float) {
    companion object {
        const val MIN = .4f
        const val MAX = 1.6f

        /** 1 is made for a finger on a head unit. */
        fun zoomed(z: Float, chars: Int = 5): RomCells = z.coerceIn(MIN, MAX).let { RomCells(76 * it, 72 * it, 48 * it, font(17 * it, 72 * it, chars)) }

        /** [size], or as much of it as a cell [w] wide takes with [chars] in the longest figure: a figure cut off is a wrong one. */
        private fun font(size: Float, w: Float, chars: Int): Float = minOf(size, (w - 2) / (chars.coerceAtLeast(1) * .58f))

        /** All of the table in [width] by [height] if it can still be read, its lines closer together than its columns; [chars] in the longest figure. Cells of whole pixels at [density]. */
        fun whole(width: Float, height: Float, cols: Int, rows: Int, chars: Int, density: Float = 1f): RomCells {
            fun pixels(v: Float) = kotlin.math.floor(v * density) / density
            val w = pixels((width / (cols + 1)).coerceIn(28f, 72f))
            val h = pixels((height / (rows + 1)).coerceIn(11f, 48f))
            return RomCells(w, w, h, font(minOf(17f, h * .7f), w, chars).coerceAtLeast(6f))
        }
    }
}

/** The files around it: what may be opened, and what a copy is called. */
object RomFiles {
    /** 160 and 192 KB are the 16-bit ones, the rest 32-bit (SH7055, SH7058, SH72531, SH7059). */
    private val SIZES = setOf(0x28000, 0x30000, 0x80000, 0x100000, 0x140000, 0x180000)
    const val MAX = 0x200000

    /** Why [b] is no ROM image; null: it can be opened. */
    fun problem(name: String, b: ByteArray): String? = when {
        b.size >= 2 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() -> "это архив, распакуйте его"
        b.isNotEmpty() && b[0] == ':'.code.toByte() && b.take(40).all { it in 10..126 } -> "это текстовый Intel HEX, нужен двоичный образ, как его сохраняет ECUFlash"
        b.size !in SIZES -> "размер ${b.size} байт не похож на прошивку Subaru: бывает 160, 192, 512, 1024, 1280 или 1536 КБ"
        b.all { it == b[0] } -> "файл пустой, в нём повторяется один байт"
        else -> null
    }

    private fun stem(name: String) = name.substringAfterLast('/').substringBeforeLast('.').replace(Regex("""-edit\d+$"""), "").replace(Regex("""[^\p{L}\p{N} _.()-]"""), "").trim('.', ' ').ifEmpty { "rom" }

    /** A long [name] by its end: «edit1» stands there, and it is what tells the file from the one it was made of. */
    fun tail(name: String, most: Int = 26): String = if (name.length <= most) name else "…" + name.takeLast(most - 1)

    /** Of the files [all], those with edits saved from [name], the newest number first; [name] itself is not one. */
    fun editsOf(name: String, all: List<String>): List<String> {
        val own = Regex(Regex.escape(stem(name)) + """-edit(\d+)\.bin""", RegexOption.IGNORE_CASE)
        return all.filter { !it.equals(name, true) }.mapNotNull { n -> own.matchEntire(n)?.let { n to (it.groupValues[1].toIntOrNull() ?: 0) } }
            .sortedByDescending { it.second }.map { it.first }
    }

    /** "stock.bin" to "stock-edit1.bin", the next number that is free: the original and the earlier copies stay. */
    fun nextName(name: String, taken: Set<String>): String {
        val stem = stem(name)
        var n = 1
        while (taken.any { it.equals("$stem-edit$n.bin", true) }) n++
        return "$stem-edit$n.bin"
    }
}
