package kg.forester.sg.data

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The driver's own norms of the idle table (Мониторинг → «Проверка»): a car that is not stock stands off the factory's
 * numbers on purpose (Alexander's STI, 2026-12-28), and the table said «вне нормы» for good. By the table's engine and the
 * row, so another car's own norms are not this one's.
 */
object IdleOwn {
    /** "EJ257/timing" to the lowest and highest that are right. */
    val chosen = MutableStateFlow<Map<String, Pair<Float, Float>>>(emptyMap())

    fun key(table: String, row: String) = "$table/$row"

    fun parse(s: String): Map<String, Pair<Float, Float>> = s.split(';').mapNotNull { part ->
        val key = part.substringBefore('=', "")
        val lo = part.substringAfter('=', "").substringBefore(':', "").toFloatOrNull()
        val hi = part.substringAfter(':', "").toFloatOrNull()
        if (key.substringBefore('/').isEmpty() || key.substringAfter('/', "").isEmpty() || lo == null || hi == null || !(lo <= hi)) null
        else key to (lo to hi)
    }.toMap()

    fun format(m: Map<String, Pair<Float, Float>>): String = m.entries.joinToString(";") { (k, v) -> "$k=${v.first}:${v.second}" }

    /** The two fields as typed, the lower first; null while one of them is no number. */
    fun read(lo: String, hi: String): Pair<Float, Float>? {
        fun num(s: String) = s.trim().replace(',', '.').replace('−', '-').toFloatOrNull()?.takeIf { it.isFinite() && it in -9999f..9999f }
        val a = num(lo) ?: return null
        val b = num(hi) ?: return null
        return minOf(a, b) to maxOf(a, b)
    }
}
