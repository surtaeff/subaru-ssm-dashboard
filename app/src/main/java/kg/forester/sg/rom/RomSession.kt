package kg.forester.sg.rom

import java.util.Locale

/** A table's numbers: [cols] across, [rows] down, with its axes' values (NaN where an axis has none). */
class RomGrid(val cols: Int, val rows: Int, val x: DoubleArray, val y: DoubleArray, val v: DoubleArray) {
    operator fun get(c: Int, r: Int): Double = v[r * cols + c]
}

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

    /** Even between the corners of the rectangle around [cells], by the axes' values: their steps are seldom the same. */
    fun smooth(t: RomTable, cells: Collection<Int>) {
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
            (g[c0, r0] * (1 - x) + g[c1, r0] * x) * (1 - y) + (g[c0, r1] * (1 - x) + g[c1, r1] * x) * y
        }
    }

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

    fun changedTables(): List<RomTable> = tables.filter { changed(it).isNotEmpty() }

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
        return Diff(tables.map { it to changed(it, o, bytes).size }.filter { it.second > 0 }, bytes.indices.count { bytes[it] != o[it] && !known[it] })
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
                    if (a == null) null else "${a.name} " + (if (v != null && v.isFinite()) text(v, a.scaling!!.decimals) else a.labels.getOrNull(if (a === t.x) i % t.cols else i / t.cols) ?: "?") }
                append("  ").append(at.joinToString(", ")).append(if (at.isEmpty()) "" else ": ")
                    .append(text(value(t, i, original), t.scaling.decimals)).append(" -> ").append(text(value(t, i), t.scaling.decimals)).append("\n")
            }
        }
    }

    companion object {
        fun text(v: Double, decimals: Int): String = if (v.isFinite()) "%.${decimals}f".format(Locale.US, v).let { if (it.trim('-', '0', '.').isEmpty()) it.removePrefix("-") else it } else "—"
    }
}

/** A rectangle of a table's cells between two corners, by their numbers. */
data class RomSelection(val from: Int, val to: Int) {
    fun cells(cols: Int): List<Int> {
        val c = minOf(from % cols, to % cols)..maxOf(from % cols, to % cols)
        val r = minOf(from / cols, to / cols)..maxOf(from / cols, to / cols)
        return r.flatMap { y -> c.map { x -> y * cols + x } }
    }

    companion object {
        /** A tap on [cell]: with [area] the rectangle stretches to it, else it alone, or nothing if it was picked alone. */
        fun tap(now: RomSelection?, cell: Int, area: Boolean): RomSelection? = when {
            area && now != null -> RomSelection(now.from, cell)
            now == RomSelection(cell, cell) -> null
            else -> RomSelection(cell, cell)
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

    /** "stock.bin" to "stock-edit1.bin", the next number that is free: the original and the earlier copies stay. */
    fun nextName(name: String, taken: Set<String>): String {
        val stem = name.substringAfterLast('/').substringBeforeLast('.').replace(Regex("""-edit\d+$"""), "").replace(Regex("""[^\p{L}\p{N} _.()-]"""), "").trim('.', ' ').ifEmpty { "rom" }
        var n = 1
        while (taken.any { it.equals("$stem-edit$n.bin", true) }) n++
        return "$stem-edit$n.bin"
    }
}
