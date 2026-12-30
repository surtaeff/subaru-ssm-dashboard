package kg.forester.sg.data

import java.text.SimpleDateFormat
import java.util.Locale

/** A finished pull as logs/knock.csv has it, at its deepest point. */
class KnockPull(val ms: Long, val rpm: Int, val load: Float, val deg: Float, val boostKpa: Float? = null, val afr: Float? = null)

/** Reads logs/knock.csv ([kg.forester.sg.service.KnockWatch] writes it): the pulls for a ROM's tables, and the file by rpm and load. */
object KnockFile {
    /** Of the columns only this file has: the name and the unit for the log viewer, which showed them as «max_pull_deg». */
    val TITLES: Map<String, Pair<String, String>> = mapOf(
        "duration_s" to ("Длительность отката" to "с"), "max_pull_deg" to ("Откат" to "°"), "load_g_rev" to ("Нагрузка" to "г/об"),
        "bump" to ("Похоже на кочку" to ""), "shock_g" to ("Толчок" to "g"),
    )

    private class Columns(head: String) {
        private val names = head.split(',').map { it.trim() }
        val time = names.indexOf("time"); val deg = names.indexOf("max_pull_deg"); val rpm = names.indexOf("rpm"); val load = names.indexOf("load_g_rev")
        val throttle = names.indexOf("throttle_pct"); val speed = names.indexOf("speed_kmh"); val coolant = names.indexOf("coolant_c"); val bump = names.indexOf("bump")
        val boost = names.indexOf("boost_kpa"); val afr = names.indexOf("afr")
    }

    /**
     * The pulls since [sinceMs] that count, by the rules of the knock map (Analyzer.knockMap): not marked as a bump, not on
     * a lifted foot, not at a light load ([KnockMap.noise]; [faint]: with those that counted up to beta46), not on a cold
     * engine. The file doesn't say which came at an automatic's shift.
     */
    fun pulls(lines: List<String>, sinceMs: Long = 0L, faint: Boolean = false): List<KnockPull> {
        val c = Columns(lines.firstOrNull() ?: return emptyList())
        val clock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return lines.drop(1).mapNotNull { l ->
            val f = l.split(',')
            fun num(i: Int) = f.getOrNull(i)?.trim()?.toFloatOrNull()
            val rpm = num(c.rpm)?.toInt() ?: return@mapNotNull null
            val load = num(c.load) ?: return@mapNotNull null
            val deg = num(c.deg) ?: return@mapNotNull null
            val ms = f.getOrNull(c.time)?.let { runCatching { clock.parse(it)?.time }.getOrNull() } ?: return@mapNotNull null
            val lifted = num(c.throttle)?.let { it < 1f } == true && rpm > 1300 && (num(c.speed) ?: 0f) > 10f
            val noise = num(c.bump) == 1f || lifted || (if (faint) load < 0.75f && rpm < 3000 else KnockMap.noise(rpm, load)) || (num(c.coolant) ?: 0f) < 60f
            if (noise || ms < sinceMs) null else KnockPull(ms, rpm, load, deg, num(c.boost), num(c.afr))
        }
    }

    /** The whole file with its rows by rpm, and by load where the rpm is the same; rows without them last. The columns stay as they are. */
    fun byRpm(lines: List<String>): List<String> {
        val c = Columns(lines.firstOrNull() ?: return emptyList())
        fun num(l: String, i: Int) = l.split(',').getOrNull(i)?.trim()?.toFloatOrNull() ?: Float.MAX_VALUE
        return lines.take(1) + lines.drop(1).filter { it.isNotBlank() }.sortedWith(compareBy({ num(it, c.rpm) }, { num(it, c.load) }))
    }
}
