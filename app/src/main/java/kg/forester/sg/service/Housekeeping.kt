package kg.forester.sg.service

import android.content.Context
import kg.forester.sg.data.Repo
import java.io.File

/**
 * Keeps storage bounded:
 *  - detailed per-run CSV logs: kept for [Settings.logRetentionHours] (default 24 h), folder capped at 200 MB
 *  - battery.csv: last 5000 lines, knock.csv: last 2000 lines
 *  - 10 s consumption buckets: compacted to 10 min after 2 days, dropped after 35 days
 *  - 1 min voltage history: dropped after 35 days
 * Trips, refills and battery events are tiny and kept forever.
 */
object Housekeeping {
    private const val MAX_LOG_BYTES = 200L * 1024 * 1024
    private const val DAY = 86_400_000L
    /** Long-lived journals, trimmed by lines instead of deleted by age. */
    private val journals = setOf("battery.csv", "knock.csv")

    fun run(ctx: Context, currentLog: String?, defogLog: String? = null, handLog: String? = null) {
        val now = System.currentTimeMillis()
        runCatching { cleanLogs(ctx, now, setOfNotNull(currentLog, defogLog, handLog)) }
        runCatching { trimCsv(ctx, "battery.csv", 5000) }
        runCatching { trimCsv(ctx, "knock.csv", 2000) }
        runCatching { Repo.db.compact(now - 2 * DAY, now - 35 * DAY) }
        runCatching { kg.forester.sg.data.Backup.autoBackupIfDue(ctx) }
    }

    private fun cleanLogs(ctx: Context, now: Long, open: Set<String>) {
        val dir = File(ctx.getExternalFilesDir(null), "logs")
        val keepMs = Repo.settings.logRetentionHours * 3600_000L
        val files = dir.listFiles { f -> f.name.endsWith(".csv") && f.name !in journals && f.name !in open }
            ?.sortedBy { it.lastModified() } ?: return
        val remaining = files.filter { f ->
            val old = now - f.lastModified() > keepMs
            if (old) f.delete()
            !old
        }.toMutableList()
        var total = remaining.sumOf { it.length() }
        while (total > MAX_LOG_BYTES && remaining.isNotEmpty()) {
            val f = remaining.removeAt(0)
            total -= f.length()
            f.delete()
        }
    }

    /** Held while a line is added to a journal and while one is trimmed: a line added in between would be lost with the old file. */
    val journal = Any()

    private fun trimCsv(ctx: Context, name: String, keep: Int) = trimCsv(File(File(ctx.getExternalFilesDir(null), "logs"), name), keep)

    /** The header and the last [keep] lines of [f] stay. */
    internal fun trimCsv(f: File, keep: Int) {
        if (!f.exists() || f.length() < keep * 80L) return
        synchronized(journal) {
            val lines = f.readLines()
            if (lines.size > keep + 1) replace(f, listOf(lines.first()) + lines.takeLast(keep))
        }
    }

    /**
     * [lines] in place of what [f] holds, in one step: a file beside it, to the flash, then its name. Written over in place,
     * a journal of years was gone when the key was turned off in that moment.
     */
    internal fun replace(f: File, lines: List<String>) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        try {
            java.io.FileOutputStream(tmp).use { o ->
                val w = o.bufferedWriter()
                for (l in lines) { w.write(l); w.write("\n") }
                w.flush()
                o.fd.sync()
            }
            if (!tmp.renameTo(f)) throw java.io.IOException("can't rename ${tmp.name}")
        } catch (e: java.io.IOException) {
            tmp.delete()
            throw e
        }
    }
}
