package kg.forester.sg.service

import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot
import java.util.Locale

/**
 * What a warning leaves in the diagnostic log: its id, its level, how it came out and the readings of that moment.
 * Up to beta27 nothing was written, so «it warned for nothing» could not be checked in 116 logs. The text stays out (an
 * own alarm's is typed by the driver), and so does everything of the place, the car's number and the phone.
 */
object AlertLog {
    /** A reading older than this says so: it is not the one the warning was judged by. */
    private const val OLD_MS = 3_000L

    /** [ageMs] how old [e] is, [atfAgeMs] how old [t] is; null: none read. */
    fun line(id: String, level: Alerts.Level, how: String, e: EcuSnapshot, ageMs: Long?, t: TcuSnapshot?, atfAgeMs: Long?): String {
        val v = ArrayList<String>()
        fun n(x: Float, digits: Int, sign: Boolean = false) = "%${if (sign) "+" else ""}.${digits}f".format(Locale.US, x)
        if (ageMs != null) {
            e.rpm?.let { v += "$it rpm" }
            e.speedKmh?.let { v += "$it km/h" }
            e.coolantC?.let { v += "ECT $it" }
            e.throttlePct?.let { v += "thr ${n(it, 0)}%" }
            e.mapKpa?.let { v += "MAP ${n(it, 0)}" }
            e.lambda?.let { v += "L ${n(it, 2)}" }
            if (e.afCorrPct != null || e.afLearnPct != null)
                v += "trim ${e.afCorrPct?.let { n(it, 1, true) } ?: "-"}/${e.afLearnPct?.let { n(it, 1, true) } ?: "-"}"
            e.batteryV?.let { v += "${n(it, 1)} V" }
            if (ageMs > OLD_MS) v += "all ${ageMs / 1000} s old"
        }
        val atf = t?.atfC
        if (atf != null) v += "ATF $atf" + (atfAgeMs?.takeIf { it > OLD_MS }?.let { " (${it / 1000} s old)" } ?: "")
        return "alert ${id.take(24)} $level, $how: " + if (v.isEmpty()) "no readings" else v.joinToString(", ")
    }

    /** [Alerts]' decision in a few words: where the warning went. */
    fun how(banner: Boolean, kept: Boolean, voice: Boolean, history: Boolean): String = when {
        !history -> "switched off by the driver"
        else -> listOfNotNull(if (banner) "banner" else if (kept) "under a red banner" else null, if (voice) "voice" else null, "journal").joinToString("+")
    }
}
