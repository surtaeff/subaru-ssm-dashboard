package kg.forester.sg.ecuflash

import kg.forester.sg.rom.RomDef
import kg.forester.sg.rom.RomSession

/** A table that will be another one after the write: [was] and [now] are its changed cells from the least to the greatest. */
class FlashChange(val table: String, val cells: Int, val was: String, val now: String)

object FlashChanges {
    /** What [rom] has other than [copy], table by table, and how many bytes differ outside all tables known. */
    fun of(def: RomDef, copy: ByteArray, rom: ByteArray): Pair<List<FlashChange>, Int> {
        val s = RomSession("", copy, def)
        rom.copyInto(s.bytes)
        val tables = s.changedTables().map { t ->
            if (t.switch) return@map FlashChange(t.name, 1, s.state(t, copy) ?: "?", s.state(t) ?: "?")
            val cells = s.changed(t)
            fun span(of: ByteArray): String {
                val v = cells.map { s.value(t, it, of) }
                val lo = RomSession.text(v.min(), t.scaling.decimals); val hi = RomSession.text(v.max(), t.scaling.decimals)
                return (if (lo == hi) lo else "$lo…$hi") + if (t.scaling.units.isEmpty()) "" else " ${t.scaling.units}"
            }
            FlashChange(t.name, cells.size, span(copy), span(rom))
        }
        return tables to s.compare(copy).elsewhere
    }
}
