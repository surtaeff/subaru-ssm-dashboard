package kg.forester.sg.service

import kg.forester.sg.data.I18n
import kg.forester.sg.data.LogRole
import java.util.Locale

/**
 * One log over another in the viewer, mostly a pull over a pull (asked for by ecutunr, 2026-12-27). Each keeps its own
 * clock; [shift] seconds are added to the second one's to lay it on the first.
 */
object LogCompare {
    /** The revs both pulls are laid together at are this far over the higher of their starts: the first rows still waver. */
    private const val IN_RPM = 200f
    /** A value of the second log is told only this near to the moment asked for, s: past its end, or in its pause, there is none. */
    const val NEAR_S = 2.0

    /** When the revs of rows [from]..[to] first come up to [at], s, by the two rows around it; null when they never do. */
    fun crossing(t: DoubleArray, rpm: FloatArray, from: Int, to: Int, at: Float): Double? {
        var prev = -1
        for (i in from..minOf(to, rpm.size - 1)) {
            val r = rpm[i]
            if (r.isNaN()) continue
            if (r >= at) return if (prev < 0) (if (r == at) t[i] else null) else t[prev] + (t[i] - t[prev]) * (at - rpm[prev]) / (r - rpm[prev])
            prev = i
        }
        return null
    }

    /**
     * What to add to the second log's time for its pull [b] to lie on the pull [a] of the first: both pass the same revs at
     * the same moment. Pulls with no revs in common are laid start on start.
     */
    fun shift(ta: DoubleArray, rpmA: FloatArray?, a: PullFinder.Pull, tb: DoubleArray, rpmB: FloatArray?, b: PullFinder.Pull): Double {
        val at = maxOf(a.rpmFrom, b.rpmFrom) + IN_RPM
        val x = rpmA?.let { crossing(ta, it, a.from, a.to, at) }
        val y = rpmB?.let { crossing(tb, it, b.from, b.to, at) }
        return if (x != null && y != null) x - y else a.startS - b.startS
    }

    /**
     * The second log's clock bent so that its pull [b] passes every rpm when the pull [a] of the first does: then boost lies
     * over boost at the same revs, however long each took. Outside the revs both have, it goes on by its own clock. Null:
     * no revs in common.
     */
    fun byRpm(ta: DoubleArray, rpmA: FloatArray, a: PullFinder.Pull, tb: DoubleArray, rpmB: FloatArray, b: PullFinder.Pull): DoubleArray? {
        // rows of [b] by when [a] was at the revs reached by then; a dip does not turn the time back
        val at = DoubleArray(b.to - b.from + 1) { Double.NaN }
        var top = Float.NaN
        for (i in b.from..b.to) {
            val r = rpmB[i]
            if (r.isNaN()) continue
            if (top.isNaN() || r > top) top = r
            if (top >= a.rpmFrom && top <= a.rpmTo) crossing(ta, rpmA, a.from, a.to, top)?.let { at[i - b.from] = it }
        }
        val first = at.indexOfFirst { !it.isNaN() }
        val last = at.indexOfLast { !it.isNaN() }
        if (first < 0 || last == first) return null
        // rows without revs stand between their neighbours
        var prev = first
        for (k in first + 1..last) if (!at[k].isNaN()) {
            for (m in prev + 1 until k) at[m] = at[prev] + (at[k] - at[prev]) * (m - prev) / (k - prev)
            prev = k
        }
        val before = at[first] - tb[b.from + first]
        val after = at[last] - tb[b.from + last]
        return DoubleArray(tb.size) { i ->
            val k = i - b.from
            if (k < first) tb[i] + before else if (k > last) tb[i] + after else at[k]
        }
    }

    /** How long each pull took over the revs both have, [from] to [to], in whole hundreds. */
    data class Common(val from: Int, val to: Int, val first: Double, val second: Double)

    /** Null where less than a thousand revs are in common: the time says little there. */
    fun common(ta: DoubleArray, rpmA: FloatArray, a: PullFinder.Pull, tb: DoubleArray, rpmB: FloatArray, b: PullFinder.Pull): Common? {
        val from = Math.ceil(maxOf(a.rpmFrom, b.rpmFrom) / 100.0).toInt() * 100
        val to = Math.floor(minOf(a.rpmTo, b.rpmTo) / 100.0).toInt() * 100
        if (to - from < 1000) return null
        fun time(t: DoubleArray, r: FloatArray, p: PullFinder.Pull): Double? {
            val x = crossing(t, r, p.from, p.to, from.toFloat()) ?: return null
            return (crossing(t, r, p.from, p.to, to.toFloat()) ?: return null) - x
        }
        return Common(from, to, time(ta, rpmA, a) ?: return null, time(tb, rpmB, b) ?: return null)
    }

    /** «2600–6400 об/мин: 5,45 с, в первом 6,80 с». */
    fun commonText(c: Common): String = "${c.from}–${c.to} об/мин: ${sec(c.second)}, в первом ${sec(c.first)}"

    private fun sec(s: Double) = String.format(Locale.US, "%.2f", s).let { if (I18n.english) it else it.replace('.', ',') } + " с"

    /** The pull the moment [at] is in, else the nearest to it; null when there are none. */
    fun pullAt(pulls: List<PullFinder.Pull>, at: Double): PullFinder.Pull? =
        pulls.minByOrNull { p -> maxOf(p.startS - at, at - (p.startS + p.seconds), 0.0) }

    /** What of the first log to show for pull [a] with [b] on it: both whole, with the same room around as a pull alone has. */
    fun window(a: PullFinder.Pull, b: PullFinder.Pull, shift: Double, t: DoubleArray): Pair<Double, Double> {
        val from = minOf(a.startS, b.startS + shift) - PullFinder.AROUND_S
        val to = maxOf(a.startS + a.seconds, b.startS + b.seconds + shift) + PullFinder.AROUND_S
        return maxOf(t.first(), from) to minOf(t.last(), to)
    }

    /** What a parameter is known by: its column, its name, its unit, and what it is when that is known ([LogRole]). */
    data class Name(val key: String, val title: String, val unit: String, val role: LogRole? = null)

    private fun metric(role: LogRole): String = when (role) {
        LogRole.SPEED -> "км/ч"
        LogRole.COOLANT, LogRole.INTAKE -> "°C"
        LogRole.BATTERY -> "В"
        LogRole.LOAD -> "г/об"
        LogRole.MAF -> "г/с"
        LogRole.AF_CORR, LogRole.AF_LEARN, LogRole.WGDC -> "%"
        LogRole.TIMING, LogRole.KCA -> "°"
        else -> ""
    }

    /** The place of the same parameter in the other log, and what its numbers are multiplied by to be in the same unit. */
    data class Twin(val at: Int, val times: Float)

    /**
     * The same parameter in the other log: the same column, else the same name («A/F Sensor #1» of one program is
     * «AF Sensor #1» of another), else the same thing by [LogRole]: revs are revs whoever wrote them. Pressures and speeds are
     * brought to one unit; other parameters in another unit are not the same, as on one scale they would tell a difference there is
     * none of. Null: the log has not got it.
     */
    fun twin(of: Name, among: List<Name>): Twin? {
        fun times(n: Name): Float? {
            LogRole.factor(n.unit, of.unit)?.let { return it }
            if (of.role == n.role && (of.role == LogRole.AFR || of.role == LogRole.WIDEBAND)) return when (LogRole.isLambda(n.unit) to LogRole.isLambda(of.unit)) {
                true to false -> LogRole.STOICH
                false to true -> 1 / LogRole.STOICH
                else -> 1f
            }
            val blank = n.unit.isBlank() || of.unit.isBlank()
            // JDMScan writes the units or leaves them out, the names are the same (ecutunr's logs of October and November 2026);
            // a pressure is left out then: 1 of what, bar or kPa?
            if (of.role == null || of.role != n.role) return 1f.takeIf {
                blank && of.role == null && n.role == null && LogRole.plain(n.title) == LogRole.plain(of.title) && LogRole.kpa(n.unit + of.unit) == null
            }
            if (LogRole.oneScale(of.role)) return 1f
            // one of them has no unit written (JDMScan writes none): what the app's own logs are in
            return if (blank) metric(of.role).let { m -> LogRole.factor(n.unit.ifBlank { m }, of.unit.ifBlank { m }) } else null
        }
        fun by(same: (Name) -> Boolean): Twin? {
            among.forEachIndexed { i, n -> if (same(n)) times(n)?.let { return Twin(i, it) } }
            return null
        }
        val name = LogRole.plain(of.title)
        return by { it.key == of.key } ?: by { name.isNotEmpty() && LogRole.plain(it.title) == name } ?: by { of.role != null && it.role == of.role }
    }

    /** One step of the arrows, s: a twentieth of a second on a pull, more where minutes are shown. */
    fun step(window: Double): Double = maxOf(0.05, Math.round(window / 200 * 20) / 20.0)

    /** «+0,35 с»: the second log is shown so much later than by its own clock. */
    fun shiftText(s: Double): String {
        val digits = if (kotlin.math.abs(s) < 1000) 2 else 0
        val x = String.format(Locale.US, "%.${digits}f", kotlin.math.abs(s))
        val sign = if (x.all { it == '0' || it == '.' }) "" else if (s < 0) "−" else "+"
        return sign + (if (I18n.english) x else x.replace('.', ',')) + " с"
    }
}
