package kg.forester.sg.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The journal of trouble codes: when a code came, at what mileage, and whether it is gone. It is fed by the looks the app
 * makes anyway about every five minutes for the check-engine icon (kg.forester.sg.service.CodeWatch) and by «Прочитать
 * ошибки». We learn of a code minutes after it was set, so an entry keeps the two looks it came between, not a moment.
 *
 * Pure: [State] in, [State] out. An entry belongs to a car by the engine unit's ROM id ([Entry.car], for the
 * transmission's codes too): a copy of the settings restored on another car mixes nothing.
 */
object CodeLog {
    const val ENGINE = "ecu"
    const val GEARBOX = "tcu"
    /** [Entry.car] of a car read over OBD-II starts so: it has no ROM id. */
    const val OBD = "OBD "
    const val MAX = 100
    /** More codes at once than any car has: the unit answered with something else than its codes, the look is void. */
    const val TOO_MANY = 50
    /** A code that went by itself and is back within this long is in the journal again, but it is no news to the driver. */
    const val NOT_NEWS_MS = 12 * 3_600_000L
    /** A look this recent speaks of now: every 5 min, on the move with the stream up to 15 more. */
    const val NOW_MS = 25 * 60_000L

    data class Code(val code: String, val ru: String = "", val en: String = "")

    data class Entry(
        val unit: String, val car: String, val code: String, val ru: String, val en: String,
        /** The last look without the code; null: it was there at the first look of all. */
        val afterMs: Long?,
        /** The look that found it, and the last one that still did. */
        val seenMs: Long, val lastMs: Long,
        /** The first look without it again; null: not gone as far as is known. */
        val goneMs: Long? = null,
        /** The driver cleared the unit's codes while it was there. */
        val clearedMs: Long? = null,
        val odoKm: Int? = null,
    ) {
        /** It went because it was cleared, not by itself (a clear long before the end has nothing to do with it). */
        val byClear: Boolean get() = clearedMs != null && lastMs - clearedMs < NOT_NEWS_MS
    }

    /** [entries] newest first; [looks]: the last look at a unit of a car ([key]); [counts]: how many codes an OBD-II car's unit counted. */
    data class State(val entries: List<Entry> = emptyList(), val looks: Map<String, Long> = emptyMap(), val counts: Map<String, Int> = emptyMap())

    /** [fresh]: the codes worth a warning. */
    data class Step(val state: State, val fresh: List<Entry> = emptyList())

    fun key(unit: String, car: String) = "$unit|$car"

    /** The car looked at last; empty with no look yet. */
    fun lastCar(s: State): String = s.looks.maxByOrNull { it.value }?.key?.substringAfter('|').orEmpty()

    /**
     * A look at [unit] of [car] found [codes] (all that are set now, none if none). A look that failed is not given here:
     * it says nothing. Nothing is news at the very first look, which is also the first one after the update that brought
     * the journal: what is there was there before.
     */
    fun step(s: State, unit: String, car: String, codes: List<Code>, now: Long, odoKm: Int? = null): Step {
        if (codes.size > TOO_MANY) return Step(s)
        val last = s.looks[key(unit, car)]
        val set = codes.associateBy { it.code }
        val open = HashSet<String>()
        val kept = s.entries.map { e ->
            when {
                e.unit != unit || e.car != car || e.goneMs != null -> e
                e.code in set -> { open += e.code; e.copy(lastMs = maxOf(e.lastMs, now)) }
                else -> e.copy(goneMs = maxOf(e.lastMs, now))
            }
        }
        // the clock may have been set back since the last look: a start is never after its end
        val born = set.values.filter { it.code !in open }.map { Entry(unit, car, it.code, it.ru, it.en, last?.let { l -> minOf(l, now) }, now, now, odoKm = odoKm) }
        val fresh = if (last == null) emptyList() else born.filter { b ->
            s.entries.none { it.unit == unit && it.car == car && it.code == b.code && it.goneMs != null && !it.byClear && now - it.lastMs in 0..NOT_NEWS_MS }
        }
        return Step(State(trim(born + kept), s.looks + (key(unit, car) to now), s.counts), fresh)
    }

    /** The driver cleared [unit]'s codes. They may be read on until the ignition has been off, so nothing is closed here. */
    fun cleared(s: State, unit: String, car: String, now: Long): State = s.copy(
        entries = s.entries.map { if (it.unit == unit && it.car == car && it.goneMs == null) it.copy(clearedMs = now) else it },
        counts = s.counts - car,
    )

    /**
     * An OBD-II car's unit tells only how many codes it keeps. Whether that is more than at the look before (false at the
     * first one).
     */
    fun counted(s: State, car: String, n: Int): Pair<State, Boolean> {
        val before = s.counts[car]
        return (if (before == n) s else s.copy(counts = s.counts + (car to n))) to (before != null && n > before)
    }

    /** The oldest go, those still there last: one that is dropped would look new at the next look. */
    private fun trim(l: List<Entry>): List<Entry> {
        if (l.size <= MAX) return l
        val out = l.toMutableList()
        while (out.size > MAX) out.removeAt(out.indexOfLast { it.goneMs != null }.takeIf { it >= 0 } ?: (out.size - 1))
        return out
    }

    // ---- kept as JSON ----

    fun format(s: State): String {
        val list = JSONArray()
        for (e in s.entries) list.put(JSONObject().put("u", e.unit).put("car", e.car).put("c", e.code).put("ru", e.ru).put("en", e.en)
            .put("a", e.afterMs).put("s", e.seenMs).put("l", e.lastMs).put("g", e.goneMs).put("x", e.clearedMs).put("km", e.odoKm))
        return JSONObject().put("e", list).put("looks", JSONObject(s.looks)).put("n", JSONObject(s.counts)).toString()
    }

    /** What can't be read is an empty journal: the next look is then a first one and warns of nothing. */
    fun parse(text: String): State = runCatching {
        if (text.isBlank()) return State()
        val o = JSONObject(text)
        fun JSONObject.time(k: String): Long? = if (has(k) && !isNull(k)) getLong(k) else null
        val l = o.getJSONArray("e")
        State(
            (0 until l.length()).map { i ->
                val e = l.getJSONObject(i)
                Entry(e.getString("u"), e.getString("car"), e.getString("c"), e.optString("ru"), e.optString("en"),
                    e.time("a"), e.getLong("s"), e.getLong("l"), e.time("g"), e.time("x"), e.time("km")?.toInt())
            },
            o.getJSONObject("looks").let { m -> m.keys().asSequence().associateWith { m.getLong(it) } },
            o.getJSONObject("n").let { m -> m.keys().asSequence().associateWith { m.getInt(it) } },
        )
    }.getOrDefault(State())

    // ---- in words ----

    /** «Появился 25.12 между 14:05 и 14:10», or that it was there from the start. */
    fun came(e: Entry): String = if (e.afterMs == null) "Был уже при первой проверке ${day(e.seenMs)} в ${time(e.seenMs)}"
        else between("Появился", e.afterMs, e.seenMs)

    /** What is known of its end. [present]: the unit was asked just now and still has it (see [presentNow]). */
    fun ended(e: Entry, present: Boolean): String = when {
        e.goneMs != null && !e.byClear -> between("Пропал", e.lastMs, e.goneMs)
        // cleared, and either gone since or not asked again yet
        e.clearedMs != null && (e.goneMs != null || e.lastMs <= e.clearedMs) -> "Сброшен ${day(e.clearedMs)} в ${time(e.clearedMs)}"
        present && e.clearedMs != null -> "Есть сейчас, хотя ${day(e.clearedMs)} в ${time(e.clearedMs)} его сбрасывали"
        present -> "Есть сейчас"
        else -> "Был при последней проверке ${day(e.lastMs)} в ${time(e.lastMs)}"
    }

    /** With a link and a recent look that still had [e]. OBD-II tells what is stored, not what is there right now. */
    fun presentNow(s: State, e: Entry, connected: Boolean, now: Long): Boolean {
        if (e.car.startsWith(OBD)) return false
        val look = s.looks[key(e.unit, e.car)] ?: return false
        return connected && e.goneMs == null && e.lastMs >= look && now - look in 0..NOW_MS
    }

    /** The warning for [fresh]: one for all the new codes of a look. */
    fun warning(fresh: List<Entry>): String {
        val names = fresh.map { it.code }.distinct()
        val list = names.take(4).joinToString(", ") + if (names.size > 4) " и ещё ${names.size - 4}" else ""
        return when {
            names.size > 1 -> "Новые коды ошибок: $list. Подробнее: экран «Ошибки»"
            fresh.first().unit == GEARBOX -> "Новый код ошибки АКПП: $list. Подробнее: экран «Ошибки»"
            else -> "Новый код ошибки двигателя: $list. Подробнее: экран «Ошибки»"
        }
    }

    private fun between(what: String, a: Long, b: Long): String = when {
        day(a) != day(b) -> "$what между ${day(a)} ${time(a)} и ${day(b)} ${time(b)}"
        time(a) == time(b) -> "$what ${day(b)} в ${time(b)}"
        else -> "$what ${day(b)} между ${time(a)} и ${time(b)}"
    }

    private fun day(ms: Long): String = SimpleDateFormat("dd.MM.yyyy", Locale.US).format(Date(ms))
    private fun time(ms: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))
}
