package kg.forester.sg.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * The driver's own warning: [metric] (an id of ui/Metrics.kt) over or under [limit] for [HOLD_MS]. Once it has spoken it
 * waits until the value is back by [hyst] before it may speak again, so a value trembling on the line says it once.
 * [limit] is in [unit], the one shown when it was set: with other units chosen since, the alarm waits for a new limit.
 */
data class CustomAlarm(
    val id: Int, val metric: String, val above: Boolean, val limit: Float, val hyst: Float, val text: String,
    val unit: String = "", val danger: Boolean = false, val on: Boolean = true,
    /** Judged only with the engine running (oil pressure is zero with the key on). */
    val running: Boolean = true,
) {
    fun over(v: Float) = if (above) v > limit else v < limit
    fun back(v: Float) = if (above) v <= limit - hyst else v >= limit + hyst
}

object CustomAlarms {
    const val KEY = "customAlarms"
    const val MAX = 20
    const val MAX_TEXT = 80
    const val HOLD_MS = 1000L
    /** Still over after this long: said again. */
    const val REPEAT_MS = 5 * 60_000L

    fun parse(s: String): List<CustomAlarm> = if (s.isBlank()) emptyList() else runCatching {
        val a = JSONArray(s)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val limit = o.optDouble("limit", Double.NaN).toFloat()
            val metric = o.optString("metric")
            if (metric.isEmpty() || limit.isNaN() || limit.isInfinite()) return@mapNotNull null
            CustomAlarm(
                o.optInt("id", i + 1), metric, o.optBoolean("above", true), limit,
                o.optDouble("hyst", 0.0).toFloat().let { if (it.isNaN() || it < 0f) 0f else it }, o.optString("text").take(MAX_TEXT),
                o.optString("unit"), o.optBoolean("danger"), o.optBoolean("on", true), o.optBoolean("running", true),
            )
        }.distinctBy { it.id }.take(MAX)
    }.getOrDefault(emptyList())

    fun format(list: List<CustomAlarm>): String = if (list.isEmpty()) "" else JSONArray().apply {
        list.forEach { a ->
            put(JSONObject().put("id", a.id).put("metric", a.metric).put("above", a.above).put("limit", a.limit.toString().toDouble())
                .put("hyst", a.hyst.toString().toDouble()).put("text", a.text).put("unit", a.unit).put("danger", a.danger).put("on", a.on).put("running", a.running))
        }
    }.toString()

    /**
     * [list] with the lines of the pressures [mine] says are kept in kPa in bar or back, as «Давление» was switched: left
     * alone they would wait paused for a new limit. A line in another unit stays as it is.
     */
    fun inPressureUnit(list: List<CustomAlarm>, bar: Boolean, mine: (String) -> Boolean): List<CustomAlarm> {
        val (from, to) = if (bar) "кПа" to "бар" else "бар" to "кПа"
        val k = if (bar) 0.01f else 100f
        // «кПа абс.» and «кПа отн.» of the ROM's own pressures too
        return list.map {
            if ((it.unit == from || it.unit.startsWith("$from ")) && mine(it.metric)) it.copy(limit = it.limit * k, hyst = it.hyst * k, unit = it.unit.replaceFirst(from, to)) else it
        }
    }

    /** [list] with the lines of the IAM out of 16 or back, as the scale it is shown on changed ([IamScale]). */
    fun inIamScale(list: List<CustomAlarm>, sixteen: Boolean): List<CustomAlarm> {
        val (from, to) = if (sixteen) "" to IamScale.OF16 else IamScale.OF16 to ""
        val k = if (sixteen) 16f else 1 / 16f
        return list.map { if (it.metric == "iamV" && it.unit == from) it.copy(limit = it.limit * k, hyst = it.hyst * k, unit = to) else it }
    }

    /** No engine runs at λ 4 or at an AFR of 4: a mixture's line without a unit tells by it which of the two it is. */
    private const val LAMBDA_OR_AFR = 4f

    /**
     * [a], a line on the mixture, in the unit the mixture is shown in now ([unit], "" on the cards named AFR): «Смесь» may
     * have been switched since, and up to beta48 a parameter RomRaider lists in λ had its line in λ beside an AFR. Taken as
     * it was, «AFR over 13» would be judged against 0.88 and never speak. A line in any other unit stays as it is.
     */
    fun inMixture(a: CustomAlarm, unit: String, lambda: Boolean = Mixture.lambda): CustomAlarm {
        val was = when {
            Mixture.isLambdaUnit(a.unit) -> true
            Mixture.isAfrUnit(a.unit) -> false
            a.unit.isEmpty() -> a.limit < LAMBDA_OR_AFR
            else -> return a
        }
        val k = if (was == lambda) 1f else if (lambda) 1 / Mixture.STOICH else Mixture.STOICH
        return if (k == 1f && a.unit == unit) a else a.copy(limit = a.limit * k, hyst = a.hyst * k, unit = unit)
    }

    fun nextId(list: List<CustomAlarm>): Int = (list.maxOfOrNull { it.id } ?: 0) + 1

    /** What the driver typed as a number: a comma is a point; null when it is none. */
    fun number(s: String): Float? = s.trim().replace(',', '.').replace('−', '-').toFloatOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() }
}

/** Follows each alarm over the readings; pure, so the tests run it by the clock they like. */
class AlarmWatch {
    enum class Event { NONE, RAISE, CLEAR }

    private class St(val alarm: CustomAlarm) { var since = -1L; var active = false; var saidAt = 0L }
    private val states = HashMap<Int, St>()

    /** [v] null = no reading: what was up stays up, and a crossing starts its second anew. */
    fun step(a: CustomAlarm, v: Float?, now: Long): Event {
        // changed by the driver: as a new one
        val s = states[a.id]?.takeIf { it.alarm == a } ?: St(a).also { states[a.id] = it }
        if (v == null || v.isNaN()) { s.since = -1L; return Event.NONE }
        if (s.active) {
            if (a.back(v)) { s.active = false; s.since = -1L; return Event.CLEAR }
            if (a.over(v) && now - s.saidAt >= CustomAlarms.REPEAT_MS) { s.saidAt = now; return Event.RAISE }
            return Event.NONE
        }
        if (!a.over(v)) { s.since = -1L; return Event.NONE }
        if (s.since < 0L) s.since = now
        if (now - s.since < CustomAlarms.HOLD_MS) return Event.NONE
        s.active = true
        s.saidAt = now
        return Event.RAISE
    }

    /** Not judged now (the engine is off, the alarm is off): CLEAR if it was up. */
    fun rest(a: CustomAlarm): Event = if (states.remove(a.id)?.active == true) Event.CLEAR else Event.NONE

    /** The alarms that are gone from the list and were up. */
    fun keep(ids: Set<Int>): List<Int> {
        val gone = states.filterKeys { it !in ids }
        gone.keys.forEach { states.remove(it) }
        return gone.filterValues { it.active }.keys.toList()
    }
}
