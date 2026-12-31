package kg.forester.sg.ssm

import kg.forester.sg.data.tr
import kg.forester.sg.ssm.TcuReset.Adjustment

/**
 * «Поправки АКПП»: FreeSSM's «Adjustments» of the transmission ([TcuReset.ADJUSTMENTS]: the line pressure and the rest) read,
 * changed and written, as FreeSSM does it: one byte at a time, each answered with the byte
 * taken, then all of them read again. Unlike FreeSSM only with the engine off and the lever in P, as the reset beside it.
 *
 * A unit that runs both the engine and the 4EAT lists them among its own flag bits (an EJ202's A31008, 2026-12-31) and is
 * asked at the engine's address; FreeSSM doesn't know such units, so the values read have to make sense ([sane]). JDMScan
 * lists the same ten there and keeps to no range: the unit took +32 % of line pressure. Here FreeSSM's ranges hold.
 */
object TcuAdjust {
    /** The unit that holds them: the gearbox's own, or the [engine]'s where that one runs the gearbox. */
    fun unit(l: TcuReset.Line, engine: EcuInit?): EcuInit? = if (l.inEngine) engine else l.tcu

    fun dest(inEngine: Boolean): Int = if (inEngine) SsmClient.ECU else SsmClient.TCU

    /** Why nothing can be read or written right now, null when it can. */
    fun block(l: TcuReset.Line, unit: EcuInit?): String? {
        if (l.elm) return "Через ELM327 поправки не меняются: нужен KKL-кабель или OpenPort"
        return (TcuReset.lineBlock(l) ?: (if (unit == null) TcuReset.Block.NO_TCU else null) ?: TcuReset.carBlock(l))?.text
    }

    // ---- what is shown ----

    private val SHIFTS = listOf("1→2", "2→3", "3→4", "4→3", "4→2", "3→2")

    fun name(a: Adjustment): String = when (a.addrLow) {
        0x72 -> "Линейное давление"
        in 0x73..0x78 -> "Линейное давление при переключении " + SHIFTS[a.addrLow - 0x73]
        0x79 -> "Давление тормоза 2-4 (1)"
        in 0x7A..0x7F -> "Давление тормоза 2-4 (2), " + SHIFTS[a.addrLow - 0x7A]
        0x80 -> "Скважность муфты полного привода"
        0x81 -> "Режим для уклона (Slope Control)"
        0x82 -> "Межосевой дифференциал"
        0x171 -> "Момент муфты полного привода"
        else -> a.title
    }

    private val Adjustment.pressure get() = addrLow in 0x73..0x78 || addrLow in 0x7A..0x7F

    /** Below zero where the range wraps ([Adjustment.inRange]). */
    private fun signed(a: Adjustment, raw: Int): Int = if (a.rawMin > a.rawMax && raw >= a.rawMin) raw - 0x10000 else raw

    /** FreeSSM's scalings: *-100 %, *-100/50 of pressure, *1 % for the centre differential, s16/50 Nm. */
    fun shown(a: Adjustment, raw: Int): String {
        val v = signed(a, raw)
        fun sign(n: Int) = if (n > 0) "+" else if (n < 0) "−" else ""
        return when {
            a.addrLow == 0x81 -> if (v == 0) "разрешено" else if (v == 1) "отключено" else "не задано"
            a.addrLow == 0x82 -> "$v %"
            a.addrLow == 0x171 -> (v / 50).let { sign(it) + Math.abs(it) + " Н·м" }
            a.pressure -> (v - 100).let { sign(it) + "%.2f".format(Math.abs(it) / 50.0) + " кгс/см²" }
            else -> (v - 100).let { sign(it) + Math.abs(it) + " %" }
        }
    }

    /** The raw value a step up or down ([by] 1 or -1) from [raw]; the same one at the end of the range, its end from outside. */
    fun moved(a: Adjustment, raw: Int, by: Int): Int {
        // the torque in newton metres, everything else in the unit's own steps
        val v = signed(a, raw) + by * if (a.addrLow == 0x171) 50 else 1
        val low = if (a.rawMin > a.rawMax) a.rawMin - 0x10000 else a.rawMin
        return if (v in low..a.rawMax) v and 0xFFFF else if (a.inRange(raw)) raw else v.coerceIn(low, a.rawMax) and 0xFFFF
    }

    /**
     * The values are adjustments and not whatever else a unit may keep there. Those counted from 100 tell: most of them lie
     * around it, even where another program has left one out of its range. With none of those each has to be in its range.
     */
    fun sane(adj: List<Adjustment>, values: IntArray): Boolean {
        if (adj.isEmpty() || adj.size != values.size) return false
        val around = adj.indices.filter { adj[it].rawDefault == 100 }
        return if (around.isEmpty()) adj.indices.all { adj[it].inRange(values[it]) } else around.count { values[it] in 50..150 } * 2 > around.size
    }

    // ---- the write ----

    /** What came of a write: the one the unit did not take, if any, and what it holds now (null: no answer). */
    class Written(val refused: Adjustment?, val now: IntArray?) {
        fun done(to: IntArray): Boolean = refused == null && now != null && now.contentEquals(to)
    }

    /**
     * Writes those of [to] that differ from [old], stopping at the first byte the unit doesn't take, then reads all of
     * [adj] again: what the unit holds is said in every case. Nothing goes out while one of the changed is out of its range.
     */
    fun write(c: SsmClient, adj: List<Adjustment>, old: IntArray, to: IntArray, dest: Int): Written {
        var refused: Adjustment? = adj.indices.firstOrNull { to[it] != old[it] && !adj[it].inRange(to[it]) }?.let { adj[it] }
        if (refused == null) for (k in adj.indices) {
            if (to[k] == old[k]) continue
            val taken = TcuReset.restoreWrites(listOf(adj[k]), intArrayOf(to[k])).all { (addr, v) ->
                val echo = c.write(addr, v, dest)
                SsmTrace.log("TCU adjustment %02X=%d: ".format(addr, v) + if (echo == v) "taken" else "answer $echo", keep = true)
                echo == v
            }
            if (!taken) { refused = adj[k]; break }
        }
        return Written(refused, TcuReset.readAdjustments(c, adj, "after the change", dest))
    }

    /** What was not factory, each with its value: told by the reset, which makes them all factory. */
    fun before(adj: List<Adjustment>, old: IntArray): List<String> =
        adj.indices.filter { old[it] != adj[it].rawDefault }.map { tr(name(adj[it])) + ": " + tr(shown(adj[it], old[it])) }

    /** A value out of its range: then none of [old] is offered back ([TcuReset.offerRestore], as in FreeSSM). */
    fun leftOut(adj: List<Adjustment>, old: IntArray): Boolean = adj.size == old.size && adj.indices.any { !adj[it].inRange(old[it]) }
}
