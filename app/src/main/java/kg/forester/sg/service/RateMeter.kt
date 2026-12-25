package kg.forester.sg.service

import kg.forester.sg.data.I18n

/**
 * How often a unit really answers: the arrival times of its last answers, nothing else. The needles are moved smoothly
 * between two answers, so on the screen a stream of 12 a second and one with a hole of two seconds look nearly the same.
 *
 * [tick] is called from the polling thread with a clock that never jumps (elapsedRealtime) and allocates nothing; the
 * screen asks [look] about once a second. Two answers further apart than [spanMs] are a stop, not a pause (the ignition
 * was off): the count starts over with the second one.
 */
class RateMeter(size: Int = 2048, private val spanMs: Long = 60_000L) {
    private val at = LongArray(size)
    /** Where the next time goes, and how many are held. */
    private var head = 0
    private var n = 0

    @Synchronized
    fun tick(now: Long) {
        if (n > 0) {
            val gap = now - at[(head - 1 + at.size) % at.size]
            if (gap < 0 || gap > spanMs) { head = 0; n = 0 }
        }
        at[head] = now
        head = (head + 1) % at.size
        if (n < at.size) n++
    }

    @Synchronized
    fun reset() { head = 0; n = 0 }

    /** The [i]-th time held, the oldest first. */
    private fun time(i: Int) = at[(head - n + i + at.size) % at.size]

    /** What the last [spanMs] up to [now] looked like. */
    @Synchronized
    fun look(now: Long): RateLook {
        if (n == 0) return RateLook()
        val last = time(n - 1)
        val age = (now - last).coerceAtLeast(0L)
        // silent for longer than a stop: nothing to say about the rate
        if (age > spanMs) return RateLook()
        var from = n - 1
        while (from > 0 && now - time(from - 1) <= spanMs) from--
        // the interval that began before the window ended inside it: a pause there is a pause of this minute
        val first = (from - 1).coerceAtLeast(0)
        val gaps = LongArray(n - 1 - first) { time(first + it + 1) - time(first + it) }
        if (gaps.size < MIN_ANSWERS - 1) return RateLook(answers = gaps.size + 1, ageMs = age)
        val typical = Pauses.median(gaps.copyOf())
        val limit = Pauses.limitMs(typical)
        var pauses = 0
        var longest = 0L
        for (g in gaps) if (g > limit) { pauses++; longest = maxOf(longest, g) }
        if (age > limit) { pauses++; longest = maxOf(longest, age) }
        // the last seconds only, more of them for a unit asked rarely; a silence that is already a pause counts in
        val window = maxOf(RATE_MS, RATE_ANSWERS * typical).coerceAtMost(spanMs)
        var i = n - 1
        while (i > 0 && now - time(i - 1) <= window) i--
        val took = (if (age > limit) now else last) - time(i)
        val rate = if (i == n - 1 || took <= 0L) 0.0 else (n - 1 - i) * 1000.0 / took
        return RateLook(gaps.size + 1, age, rate, typical, limit, pauses, longest)
    }

    companion object {
        /** Fewer answers than this say nothing about a rate yet. */
        const val MIN_ANSWERS = 3
        /** The rate is of the last 10 s. */
        const val RATE_MS = 10_000L
        /** Or of about this many answers when they come so rarely that 10 s hold only a few. */
        const val RATE_ANSWERS = 5L
    }
}

/** What [RateMeter] saw: [perSecond] null until there are enough answers, [ageMs] null with none at all. */
data class RateLook(
    val answers: Int = 0, val ageMs: Long? = null, val perSecond: Double? = null,
    /** The usual (median) interval and what is longer than a pause, ms. */
    val typicalMs: Long = 0L, val limitMs: Long = 0L,
    val pauses: Int = 0, val longestMs: Long = 0L,
)

/**
 * What a pause in the data is, one rule for the live link and for a log read back: longer than a second and longer than
 * four usual intervals. The factor keeps a slow adapter (one answer a second) from being nothing but pauses.
 */
object Pauses {
    const val MIN_MS = 1000L
    const val FACTOR = 4L

    fun limitMs(typicalMs: Long): Long = maxOf(MIN_MS, FACTOR * typicalMs)

    /** Sorts [v]. */
    internal fun median(v: LongArray): Long {
        if (v.isEmpty()) return 0L
        v.sort()
        return v[v.size / 2]
    }

    /**
     * The same for a log: [t] are the times of its rows in seconds, never going back. Null when it can't be told: fewer
     * than three rows, or a usual interval of nothing (a file whose clock counts whole seconds).
     */
    fun of(t: DoubleArray): LogRate? {
        if (t.size < RateMeter.MIN_ANSWERS) return null
        val gaps = DoubleArray(t.size - 1) { t[it + 1] - t[it] }
        val typical = gaps.copyOf().also { it.sort() }[gaps.size / 2]
        if (!(typical > 0.0)) return null
        val limit = maxOf(MIN_MS / 1000.0, FACTOR * typical)
        var pauses = 0
        var longest = 0.0
        for (g in gaps) if (g > limit) { pauses++; longest = maxOf(longest, g) }
        return LogRate(1.0 / typical, limit, pauses, longest)
    }

    fun of(t: FloatArray): LogRate? = of(DoubleArray(t.size) { t[it].toDouble() })
}

/**
 * A log's usual rate, rows a second, and its [pauses] longer than [limitS] (the longest of them [longestS]). A chart
 * breaks its line where two rows are further apart than [limitS]: what was not measured is not drawn.
 */
data class LogRate(val perSecond: Double, val limitS: Double, val pauses: Int, val longestS: Double)

/** [RateLook] and [LogRate] in words. */
object RateText {
    /** «11,8 в секунду», «раз в 2,8 с», «нет ответа 12 с»; «—» with no answer at all. */
    fun rate(r: RateLook): String {
        val age = r.ageMs ?: return "—"
        if (age >= maxOf(SILENT_MS, r.limitMs)) return "нет ответа ${seconds(age / 1000.0)} с"
        val v = r.perSecond ?: return "измеряю…"
        return every(v)
    }

    /** «нет», or «2, самая длинная 2,6 с». */
    fun pauses(r: RateLook): String = when {
        r.ageMs == null -> "—"
        r.perSecond == null -> "измеряю…"
        r.pauses == 0 -> I18n.pick("нет", "none")
        else -> "${r.pauses}, самая длинная ${seconds(r.longestMs / 1000.0)} с"
    }

    /**
     * The transmission: the app itself asks it rarely, and less when nothing on the screen needs it, so a silence is not
     * a failure here, only an old value.
     */
    fun gearbox(r: RateLook): String {
        val age = r.ageMs ?: return "—"
        if (age >= maxOf(SILENT_MS, r.limitMs)) return "ответ ${ago(age)} назад"
        val v = r.perSecond ?: return "измеряю…"
        return every(v)
    }

    /** For the line under a log's name: «11,8 строк/с · паузы: 4, до 2,6 с», «11,8 строк/с · без пауз». */
    fun log(r: LogRate): String {
        val rate = if (r.perSecond >= 0.95) "${number(r.perSecond)} строк/с" else "строка раз в ${seconds(1 / r.perSecond)} с"
        return rate + " · " + if (r.pauses == 0) "без пауз" else "паузы: ${r.pauses}, до ${seconds(r.longestS)} с"
    }

    private fun every(perSecond: Double): String = when {
        perSecond <= 0.0 -> "—"
        perSecond >= 0.95 -> "${number(perSecond)} в секунду"
        else -> "раз в ${seconds(1 / perSecond)} с"
    }

    private fun ago(ms: Long) = if (ms < 120_000L) "${seconds(ms / 1000.0)} с" else "${ms / 60_000L} мин"

    /** Tenths up to ten seconds («2,8», «5»), whole ones above. */
    private fun seconds(s: Double) =
        if (s < 9.95) number(s).removeSuffix(",0").removeSuffix(".0") else String.format(java.util.Locale.US, "%.0f", s)

    private fun number(v: Double): String =
        String.format(java.util.Locale.US, "%.1f", v).let { if (I18n.english) it else it.replace('.', ',') }

    /** «нет ответа» is said from here on: a shorter silence only lowers the rate. */
    const val SILENT_MS = 3000L
}
