package kg.forester.sg.ssm

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Raw exchange log for testers (Настройки → «Журнал обмена»): every frame to and from the adapter.
 * The last few thousand lines are always kept in memory, so a tester can send them with one button
 * without turning anything on first; with the switch on they also go to logs/ssm_trace.txt.
 */
object SsmTrace {
    @Volatile var enabled = false
    private var file: File? = null
    private var w: FileWriter? = null
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private const val KEEP = 3000
    private const val KEEP_POLL = 400
    private const val KEEP_GAPS = 300
    const val KEEP_WIRE = 600
    /** Connecting, errors, everything but the steady polling: what shows why a car does not connect. */
    private val ring = TraceRing(KEEP)
    /** The steady polling once connected: many lines a second, so only the latest are kept, apart. */
    private val pollRing = TraceRing(KEEP_POLL)
    /** How evenly fixes, samples and frames come. */
    private val gapRing = TraceRing(KEEP_GAPS, fold = false)
    /**
     * The bytes on the wire while connecting (requests, answers, timeouts): 58 % of the journal's lines in the logs of
     * 2026-12 (91 % on MGHQMW3K), which pushed the drive's start out of it within 1-2 h. Kept apart, the last
     * [KEEP_WIRE]; the main journal has a «[обмен ×N]» line where they were.
     */
    private val wireRing = TraceRing(KEEP_WIRE)
    /** Set by the service while it polls a connected ECU. */
    @Volatile var polling = false

    private val muteDepth = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * Nothing is logged while [block] runs (the normal log, the polling ring and the file alike): the frames of a read of
     * the VIN carry the VIN in pieces that no pattern can put together again. The caller logs one line of its own
     * ("VIN read ok, 17 bytes"). Every VIN read has to sit in one of these (LogMuteTest checks the sources).
     */
    inline fun <T> muted(block: () -> T): T {
        muteEnter()
        try { return block() } finally { muteExit() }
    }

    @PublishedApi internal fun muteEnter() { muteDepth.incrementAndGet() }
    @PublishedApi internal fun muteExit() { muteDepth.decrementAndGet() }

    fun init(ctx: Context) {
        if (file != null) return
        val dir = File(ctx.getExternalFilesDir(null), "logs").apply { mkdirs() }
        file = File(dir, "ssm_trace.txt")
    }

    val path: String? get() = file?.absolutePath

    /** [keep]: a rare line from elsewhere (the radio's commands) that must not drown in the polling. */
    @Synchronized
    fun log(msg: String, keep: Boolean = false) {
        if (muteDepth.get() > 0) return
        val clean = TraceRing.clean(msg)
        val stamp = fmt.format(Date())
        val line = "$stamp $clean"
        if (!keep && !polling && TraceRing.wire(clean)) {
            wireRing.add(line, clean)
            ring.wire(stamp)
            write(line)
            return
        }
        add(line, keep, clean)
    }

    private fun add(line: String, keep: Boolean, key: String = line) {
        val poll = polling && !keep
        if (poll) {
            pollRing.add(line, key)
            // the polling went on in between: the next connection's exchange is a run of its own, at its own time
            ring.endRun()
        } else ring.add(line, key)
        write(line)
    }

    private fun write(line: String) {
        if (!enabled) return
        val f = file ?: return
        runCatching {
            if (w == null || f.length() > 4_000_000) {
                w?.close()
                w = FileWriter(f, f.length() <= 4_000_000)
            }
            w!!.write(line + "\n")
            w!!.flush()
        }
    }

    /** A line on how evenly things come (see GapLog): many a minute, so apart, and no connection line is pushed out. */
    @Synchronized
    fun gap(msg: String) {
        val line = "${fmt.format(Date())} ${TraceRing.clean(msg)}"
        gapRing.add(line, line)
        write(line)
    }

    fun log(dir: String, b: ByteArray, len: Int = b.size) = log("$dir ${hexHead(b.copyOf(len), LINE_BYTES)}")

    /**
     * At most [max] bytes as hex, then how many more. Николай's Teyes CC3 (beta14, 2026-11-30): the KKL loop had
     * opened the unit's own chip, which gave about a megabyte of zeros per request, and each «timeout, got N bytes»
     * line held all of it: 12 MB of log and an OutOfMemoryError building one line.
     */
    fun hexHead(b: ByteArray, max: Int = LINE_BYTES): String =
        if (b.size <= max) b.toHex(" ") else b.copyOf(max).toHex(" ") + " … (+${b.size - max} bytes)"

    /** The longest frame (A8 with 64 addresses and its echo) is under 500 bytes. */
    const val LINE_BYTES = 512

    /** The last [n] polling lines copied into the main log: what the ECU was asked just before it fell silent. */
    @Synchronized
    fun keepPollTail(n: Int) {
        if (pollRing.isEmpty()) return
        val tail = pollRing.last(n)
        log("--- the last ${tail.size} polling lines ---", keep = true)
        // the lines carry their own stamp already: not stamped a second time
        tail.forEach { add("  $it", keep = true) }
    }

    @Synchronized
    fun clear() {
        runCatching { w?.close() }
        w = null
        file?.delete()
        ring.clear()
        pollRing.clear()
        gapRing.clear()
        wireRing.clear()
    }

    /** What the tester sends: the phone and settings first, then the recent exchange. */
    /** The first line of a report: the build and the unit. */
    fun sysLine(ctx: Context): String {
        val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
        return "CarPulse $ver, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}"
    }

    /** The recent exchange as it goes into the report. */
    @Synchronized
    fun lines(): String = buildString {
        ring.forEach { append(it).append('\n') }
        if (wireRing.isNotEmpty()) {
            append("\n--- обмен с адаптером при подключении (последние ${wireRing.size}) ---\n")
            wireRing.forEach { append(it).append('\n') }
        }
        if (gapRing.isNotEmpty()) {
            append("\n--- интервалы GPS, опроса и кадров карты ---\n")
            gapRing.forEach { append(it).append('\n') }
        }
        if (pollRing.isNotEmpty()) {
            append("\n--- последние запросы опроса ---\n")
            pollRing.forEach { append(it).append('\n') }
        }
    }

    /** The share sheet for [text] (LogUpload.prepareNow: scrubbed, with the device id); writes the file, so not on the main thread. */
    fun shareIntent(ctx: Context, text: String): Intent {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val f = File(dir, "carpulse-log.txt")
        f.writeText(text)
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "CarPulse: журнал обмена")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, "Отправить журнал").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Copy into Download/CarPulse for head units without a messenger; returns where, or null. */
    @Suppress("DEPRECATION")
    fun saveToDownloads(ctx: Context, report: String): String? = runCatching {
        val name = "log-" + SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date()) + ".txt"
        val text = report.toByteArray()
        if (Build.VERSION.SDK_INT >= 29) {
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/CarPulse")
            }) ?: return null
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(text) } ?: return null
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CarPulse")
            dir.mkdirs()
            File(dir, name).writeBytes(text)
        }
        "Download/CarPulse/$name"
    }.getOrNull()
}

fun ByteArray.toHex(sep: String): String = joinToString(sep) { "%02X".format(it.toInt() and 0xFF) }

/**
 * One of [SsmTrace]'s rings: the last [cap] lines, a line the same as the one before folded into it («… ×N, last
 * 08:12:03.456»: the first line's time, then the last one's) when [fold], and a run of wire lines kept elsewhere shown
 * as one «[обмен ×N]» line ([wire]). Not thread-safe: SsmTrace holds its lock around it.
 */
internal class TraceRing(private val cap: Int, private val fold: Boolean = true) {
    private val q = ArrayDeque<String>(minOf(cap, 1024))
    /** The last line's text without its time, and how many times it has come running. */
    private var lastKey: String? = null
    private var lastLine = ""
    private var repeats = 0
    /** The «[обмен ×N]» line at the end: its stamp and count. */
    private var wireStamp: String? = null
    private var wireCount = 0

    val size: Int get() = q.size
    fun isEmpty() = q.isEmpty()
    fun isNotEmpty() = q.isNotEmpty()
    fun forEach(f: (String) -> Unit) = q.forEach(f)
    fun last(n: Int): List<String> = q.takeLast(n)

    fun add(line: String, key: String) {
        wireStamp = null
        if (fold && key == lastKey && q.isNotEmpty()) {
            repeats++
            q.removeLast()
            // the time of the last one too: «gps silent ×40» said when it began, not whether it was still going on
            val stamp = if (line.length > key.length && line.endsWith(key)) line.substring(0, line.length - key.length).trim() else ""
            q.addLast("$lastLine ×$repeats" + if (stamp.isNotEmpty()) ", last $stamp" else "")
            return
        }
        lastKey = key; lastLine = line; repeats = 1
        push(line)
    }

    /** A wire line went to the wire ring at [stamp]: counted on the «[обмен ×N]» line here. */
    fun wire(stamp: String) {
        lastKey = null
        if (wireStamp != null && q.isNotEmpty()) {
            wireCount++
            q.removeLast()
        } else { wireStamp = stamp; wireCount = 1 }
        push("$wireStamp [обмен ×$wireCount]")
    }

    /** Lines went elsewhere in between (the polling ring): the next wire line starts a «[обмен ×N]» line of its own. */
    fun endRun() { wireStamp = null }

    private fun push(line: String) {
        if (q.size >= cap) q.removeFirst()
        q.addLast(line)
    }

    fun clear() { q.clear(); lastKey = null; repeats = 0; wireStamp = null; wireCount = 0 }

    companion object {
        private val WIRE = listOf("TX ", "TX,", "RX ", "RX,", "K TX", "K RX", "CAN TX", "CAN RX", ">> ", "<< ", "timeout, got ")

        /**
         * Bytes on the wire, not an event. CanTx's verdict on a frame the driver sent («CAN TX SENT via CANable: …»,
         * «CAN TX POWERTRAIN via …») is an event: it stays in the journal.
         */
        fun wire(msg: String): Boolean = (msg == "TX" || msg == "RX" || WIRE.any { msg.startsWith(it) }) && !CAN_VERDICT.containsMatchIn(msg)

        private val CAN_VERDICT = Regex("^CAN TX [A-Z_]+ via ")

        /**
         * Control characters as «·»: NUL and the like came into the journal from a USB product string (C-Media) and an
         * ELM327's garbage on a KKL cable, and made the sent log a binary file to grep. Tabs stay; line breaks too.
         */
        fun clean(msg: String): String {
            if (msg.none { bad(it) }) return msg
            val b = StringBuilder(msg.length)
            for (c in msg) b.append(if (bad(c)) '·' else c)
            return b.toString()
        }

        private fun bad(c: Char) = (c < ' ' && c != '\t' && c != '\n') || c == '\u007F' || c in '\u0080'..'\u009F'
    }
}
