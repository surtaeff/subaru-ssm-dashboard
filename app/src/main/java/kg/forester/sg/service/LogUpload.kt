package kg.forester.sg.service

import android.content.Context
import kg.forester.sg.data.DeviceId
import kg.forester.sg.data.Repo
import kg.forester.sg.ssm.SsmTrace
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPOutputStream

/**
 * Sending the exchange log to the owner, signed with the device id (see DeviceId). Off until the person turns it on, and
 * there is no address in the app: it comes in latest.json (field "logUrl") once the owner has put a receiver up
 * (tools/log-upload/Code.gs). Every send carries this install's own key (DeviceId.key, https only): it proves nothing about
 * who a unit is, only that it is the same install as the first upload to that id. Never logged, never in the text.
 *
 * What is previewed is what is sent: [prepare] makes the one text (scrubbed by [LogScrub], gzipped) that both use.
 */
object LogUpload {
    /** Off until the person turns it on. */
    const val DEFAULT_ENABLED = false
    /** The receiver refuses a body above this. */
    const val MAX_BODY = 512 * 1024
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR
    private const val PER_DAY = 5

    data class State(val enabled: Boolean = DEFAULT_ENABLED, val endpoint: String = "", val history: List<Long> = emptyList())

    /** [text] is what the person sees and what is sent; [payload] is its body: the base64 of its gzip, as text. */
    class Prepared(val text: String, val gz: ByteArray) {
        val payload: String = base64(gz)
    }

    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    /** Standard base64 without line breaks; by hand, since the JDK Base64 class is API 26 and the units start at 25. */
    fun base64(b: ByteArray): String {
        val o = StringBuilder((b.size + 2) / 3 * 4)
        var i = 0
        while (i < b.size) {
            val n = minOf(3, b.size - i)
            val v = ((b[i].toInt() and 0xFF) shl 16) or ((if (n > 1) b[i + 1].toInt() and 0xFF else 0) shl 8) or (if (n > 2) b[i + 2].toInt() and 0xFF else 0)
            o.append(B64[(v shr 18) and 63]).append(B64[(v shr 12) and 63])
            o.append(if (n > 1) B64[(v shr 6) and 63] else '=').append(if (n > 2) B64[v and 63] else '=')
            i += 3
        }
        return o.toString()
    }

    /**
     * What the receiver said: [ok] only when it answered exactly "ok"; else [reason] for the person. [unconfirmed]: taken as
     * sent without its answer (the POST got the receiver's 302, the page after it could not be read, see [Http]).
     */
    data class Result(val ok: Boolean, val reason: String = "", val unconfirmed: Boolean = false)

    /**
     * The same upload's id however often it is sent (the kept file goes again as it was): 16 hex digits of the SHA-256 of
     * the body. The receiver keeps one file per id and device (tools/log-upload/Code.gs), so a send whose answer was lost
     * and that goes again is not a second copy.
     */
    fun uploadId(payload: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.US_ASCII))
            .take(8).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    interface Sender {
        fun post(url: String, id: String, key: String, payload: String): Result
    }

    /** Only https, and only what latest.json gave. */
    fun endpointOf(raw: String?): String? = raw?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) && it.length > 12 }

    /** Not more than once an hour and 5 a day, and only when it is on and the address is known. */
    fun canAuto(s: State, now: Long): Boolean {
        if (!s.enabled || endpointOf(s.endpoint) == null) return false
        val day = s.history.filter { now - it < DAY }
        if (day.size >= PER_DAY) return false
        return day.none { now - it < HOUR }
    }

    /** The button works whenever an address is known, switch or not, and no limit applies. */
    fun canManual(endpoint: String): Boolean = endpointOf(endpoint) != null

    fun parseHistory(s: String): List<Long> = s.split(',').mapNotNull { it.trim().toLongOrNull() }

    /** The sends of the last day, and this one. */
    fun record(history: List<Long>, now: Long): List<Long> = history.filter { now - it < DAY } + now

    private fun gz(t: String) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(t.toByteArray(Charsets.UTF_8)) } }.toByteArray()

    fun prepare(sys: String, header: String, lines: String, known: Set<String>): Prepared {
        return fit(LogScrub.scrub("$sys\n$header\n\n", known), LogScrub.scrub(lines, known))
    }

    /** The longest note taken with a log. */
    const val NOTE_MAX = 300

    /** [note] as it goes: one line, cleaned like the log itself; empty when there is nothing to say. */
    fun noteLine(note: String, known: Set<String>): String =
        note.replace(Regex("\\s+"), " ").trim().take(NOTE_MAX).let { if (it.isEmpty()) "" else "Сообщение: " + LogScrub.scrub(it, known) }

    /** [p] with what the person wrote under its head: an ECU that does not answer here has an ID in another program. */
    fun withNote(p: Prepared, note: String, known: Set<String>): Prepared {
        val said = noteLine(note, known)
        val at = p.text.indexOf("\n\n")
        return if (said.isEmpty() || at < 0) p else fit(p.text.substring(0, at) + "\n" + said + "\n\n", p.text.substring(at + 2))
    }

    private fun fit(head: String, lines: String): Prepared {
        var body = lines
        var p = Prepared(head + body, gz(head + body))
        // too long (as the text the receiver gets, base64): the oldest lines go, the end of the log shows the failure
        while (p.payload.length > MAX_BODY && body.isNotEmpty()) {
            val cut = body.indexOf('\n', body.length / 4).let { if (it < 0) body.length else it + 1 }
            body = body.substring(cut)
            val text = head + "(начало журнала обрезано)\n" + body
            p = Prepared(text, gz(text))
        }
        return p
    }

    fun send(sender: Sender, url: String, id: String, key: String, p: Prepared): Result =
        runCatching { sender.post(url, id, key, p.payload) }.getOrElse { Result(false, reason(it)) }

    private fun reason(t: Throwable): String {
        SsmTrace.log("log upload: $t")
        return kg.forester.sg.data.Failure.text(t, "нет связи")
    }

    private const val PENDING = "pending.b64"

    /**
     * One POST. A failure leaves one file (replaced by the next failure) to go again at the next start, but only when
     * [keep]: with the upload off nothing stays on the unit after a failed press of the button.
     */
    fun sendOrKeep(sender: Sender, url: String, id: String, key: String, p: Prepared, dir: File, keep: Boolean): Result {
        val r = send(sender, url, id, key, p)
        if (!r.ok && keep) runCatching { dir.mkdirs(); File(dir, PENDING).writeText(p.payload) }
        return r
    }

    fun hasPending(dir: File) = File(dir, PENDING).isFile

    fun clearPending(dir: File) { File(dir, PENDING).delete() }

    fun retryPending(sender: Sender, url: String, id: String, key: String, dir: File): Result {
        val f = File(dir, PENDING)
        val body = runCatching { f.takeIf { it.isFile }?.readText() }.getOrNull() ?: return Result(false, "нет файла")
        val r = runCatching { sender.post(url, id, key, body) }.getOrElse { Result(false, reason(it)) }
        if (r.ok) f.delete()
        return r
    }

    /** What [auto] did, for the tests and the log. */
    enum class Auto { OFF, NOTHING, RETRIED, SENT, FAILED }

    /**
     * The whole of an automatic send, away from Android: the kept file if there is one (that is the one POST of this
     * attempt, never a second), else the log made by [make]. Every failure, a thrown one too, is caught here: a crash of
     * this thread must not take the ECU service down. [onTry] stores the history before the POST.
     */
    fun runAuto(sender: Sender, st: State, now: Long, id: String, key: String, dir: File, onlyPending: Boolean,
                onTry: (List<Long>) -> Unit, make: () -> Prepared): Auto = try {
        val url = endpointOf(st.endpoint)
        if (!canAuto(st, now) || url == null) Auto.OFF
        else if (hasPending(dir)) {
            onTry(record(st.history, now))
            if (retryPending(sender, url, id, key, dir).ok) Auto.RETRIED else Auto.FAILED
        } else if (onlyPending) Auto.NOTHING
        else {
            onTry(record(st.history, now))
            if (sendOrKeep(sender, url, id, key, make(), dir, keep = true).ok) Auto.SENT else Auto.FAILED
        }
    } catch (t: Throwable) {
        Auto.FAILED
    }

    /**
     * The real sender. The text goes in a POST (Apps Script runs it and answers 302 to the page with the result, whatever
     * the result was), so the redirect is not followed by the POST: its Location is read with a GET, and only the reply
     * "ok" counts; another reply is a reason, and the log was not taken. The 302 itself says the receiver has run with the
     * body: when the GET after it fails (a timeout, a 5xx), the log counts as sent, [Result.unconfirmed]. Taken as lost,
     * it went again from the kept file at the next start and the owner got it twice or three times.
     */
    object Http : Sender {
        override fun post(url: String, id: String, key: String, payload: String): Result {
            val sep = if ('?' in url) '&' else '?'
            // the key is only in this request: the redirect's GET goes to the address the receiver gave
            val first = URL("$url${sep}id=$id&key=$key&uid=${uploadId(payload)}")
            val c = first.openConnection() as HttpURLConnection
            val code: Int
            val location: String?
            val direct: String
            try {
                c.requestMethod = "POST"
                c.doOutput = true
                c.instanceFollowRedirects = false
                c.connectTimeout = 10_000; c.readTimeout = 20_000
                c.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
                val bytes = payload.toByteArray(Charsets.US_ASCII)
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
                code = c.responseCode
                location = c.getHeaderField("Location")
                direct = if (code in 200..299) readShort(c) else ""
            } finally {
                c.disconnect()
            }
            if (code in 200..299) return answer(direct)
            if (code in 301..303 || code == 307 || code == 308) {
                val to = location ?: return Result(false, "переадресация без адреса")
                val next = runCatching { URL(first, to) }.getOrNull() ?: return Result(false, "плохой адрес ответа")
                // never down to plain http, and not to somewhere else with a login page
                if (next.protocol != first.protocol) return Result(false, "ответ по другому протоколу")
                // only a redirect to the receiver's own result page says it has run: Apps Script's echo host, or the
                // receiver's own. One elsewhere (a sign-in page of a receiver not open to anyone) says nothing
                val own = next.host.equals(first.host, ignoreCase = true) || next.host.lowercase().endsWith(".googleusercontent.com")
                val g = next.openConnection() as HttpURLConnection
                try {
                    g.instanceFollowRedirects = false
                    g.connectTimeout = 10_000; g.readTimeout = 20_000
                    val gc = g.responseCode
                    // a redirect again is no result page but a sign-in or another site: not taken
                    if (gc in 300..399 || !own) return if (gc in 200..299) answer(readShort(g)) else Result(false, "ответ $gc")
                    if (gc !in 200..299) return delivered("its page answered $gc")
                    return answer(readShort(g))
                } catch (e: java.io.IOException) {
                    if (!own) throw e
                    return delivered(e.toString())
                } finally {
                    g.disconnect()
                }
            }
            return Result(false, "ответ $code")
        }

        private fun delivered(why: String): Result {
            SsmTrace.log("log upload: the receiver took the POST (302), its answer not read ($why): counted as sent", keep = true)
            return Result(true, unconfirmed = true)
        }

        private fun readShort(c: HttpURLConnection): String =
            c.inputStream.use { ins ->
                // by hand: the stream helper for this is API 33
                val buf = ByteArray(300)
                var n = 0
                while (n < buf.size) { val r = ins.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                String(buf, 0, n, Charsets.UTF_8)
            }

        private fun answer(text: String): Result {
            val t = text.trim()
            return if (t == "ok") Result(true) else Result(false, "приём ответил «${t.take(40).replace(Regex("\\s+"), " ")}»")
        }
    }

    // ---- the app side

    fun state(): State {
        val s = Repo.settings
        return State(s.logUploadEnabled, s.logEndpoint, parseHistory(s.logUploadHistory))
    }

    /** Values the app knows are private, to cut out of a log wherever they stand. */
    fun knownFrom(vin: String, carTitle: String, carSub: String, btName: String, btAddress: String, wifiHost: String,
                  tpmsWheelsJson: String, sensors: Collection<String>): Set<String> {
        val out = mutableSetOf(vin, carTitle, carSub, btName, btAddress, wifiHost.substringBefore(':'))
        runCatching { org.json.JSONObject(tpmsWheelsJson).keys().forEach { out += it } }
        out += sensors
        return out.filter { it.isNotBlank() }.toSet()
    }

    fun known(): Set<String> {
        val s = Repo.settings
        return knownFrom(Repo.vin.value, s.carTitle, s.carSub, s.btName, s.btAddress, s.wifiHost, s.tpmsWheels,
            Repo.tyres.value.values.map { it.sensor } +
                runCatching { org.json.JSONObject(s.tpmsOwn).let { o -> o.keys().asSequence().map { o.optString(it) }.toList() } }.getOrDefault(emptyList()))
    }

    /** The header of every report, the manual one too: the device id first, so that the owner finds the unit. */
    fun header(id: String, carTitle: String, gearbox: String, adapter: String, bus: String, found: String, msg: String, rom: String?) =
        "ID устройства: $id. Машина: «$carTitle», коробка $gearbox; адаптер $adapter, шина $bus; найден: ${found.ifEmpty { "—" }}; связь: $msg; ROM ${rom ?: "—"}"

    fun headerNow(ctx: Context): String {
        val s = Repo.settings
        return header(DeviceId.get(ctx), s.carTitle, s.gearbox, s.adapter, s.bus, Repo.adapterFound.value, Repo.linkMessage.value, Repo.ecuInit.value?.romId)
    }

    /** The text that will go, exactly: for the preview, the upload and the manual send and save. */
    fun prepareNow(ctx: Context): Prepared = prepare(SsmTrace.sysLine(ctx), headerNow(ctx), SsmTrace.lines() + dynoPulls() + earlierCrashes(), known() + DeviceId.key(ctx))

    private fun dynoPulls(): String = runCatching { DynoStore.reportNow() }.getOrDefault("")

    /** The crashes of the runs before this one (see [kg.forester.sg.CrashHistory]): a crash loop leaves them in no other log. */
    private fun earlierCrashes(): String = runCatching { kg.forester.sg.CrashHistory.sectionNow() }.getOrDefault("")

    private fun dir(ctx: Context) = File(ctx.cacheDir, "log-upload")

    /** The switch turned off: nothing is kept for later, the button's failed send neither. */
    fun forget(ctx: Context) { clearPending(dir(ctx)); clearManual(dir(ctx)) }

    // ---- the button

    private const val MANUAL = "manual.b64"
    /** Tries of one press when the network fails (not when the receiver refuses): the press itself, then two more. */
    const val MANUAL_TRIES = 3
    /** A log the person sent and that didn't go is tried again for this long, then let go. */
    const val MANUAL_KEEP_MS = 3 * DAY

    fun manualDelayMs(n: Int): Long = if (n <= 1) 5_000L else 20_000L

    /**
     * One POST, again after a pause while the failure is the network's (a thrown one: no connection, a timeout, a cut);
     * a receiver that answers is not asked twice. [pause] is a test's.
     */
    fun sendTries(sender: Sender, url: String, id: String, key: String, payload: String, tries: Int = MANUAL_TRIES,
                  pause: (Long) -> Unit = { Thread.sleep(it) }): Result {
        var n = 0
        while (true) {
            n++
            val thrown = runCatching { sender.post(url, id, key, payload) }
            thrown.getOrNull()?.let { return it }
            val t = thrown.exceptionOrNull()!!
            if (n >= tries || t is OutOfMemoryError) return Result(false, reason(t))
            SsmTrace.log("log upload: try $n failed: ${reason(t)}, again", keep = true)
            pause(manualDelayMs(n))
        }
    }

    /** A pressed send that failed: kept whatever the switch says (the person asked for this one), tried again later. */
    fun keepManual(dir: File, payload: String) = runCatching { dir.mkdirs(); File(dir, MANUAL).writeText(payload) }.isSuccess

    fun hasManual(dir: File) = File(dir, MANUAL).isFile

    fun clearManual(dir: File) { File(dir, MANUAL).delete() }

    /** The kept pressed send once more: true when it went (the file goes), false when it didn't or there was none. Too old: let go. */
    fun retryManual(sender: Sender, url: String, id: String, key: String, dir: File, nowMs: Long): Boolean {
        val f = File(dir, MANUAL)
        if (!f.isFile) return false
        if (nowMs - f.lastModified() > MANUAL_KEEP_MS) { f.delete(); SsmTrace.log("log upload: the kept log is 3 days old, let go", keep = true); return false }
        val body = runCatching { f.readText() }.getOrNull() ?: return false
        val r = runCatching { sender.post(url, id, key, body) }.getOrElse { Result(false, reason(it)) }
        SsmTrace.log("log upload: the kept log ${if (r.ok) "went" else "still didn't go: ${r.reason}"}", keep = true)
        if (r.ok) f.delete()
        return r.ok
    }

    /** What the button's last send came to, for the screen; it outlives the screen (a press and away still says how it went). */
    val manual = kotlinx.coroutines.flow.MutableStateFlow("")

    internal const val GOING = "Отправляю…"
    internal const val QUEUED = "Отправка уже идёт, этот журнал уйдёт сразу после неё…"
    internal const val GONE = "Отправлено"
    internal const val KEPT_GONE = "Журнал, который не ушёл в прошлый раз, отправлен"

    enum class Sent { NONE, GOING, GONE, FAILED }

    /** What [manual] says, for the picture and the colour beside the words. */
    fun sentState(said: String): Sent = when {
        said.isEmpty() -> Sent.NONE
        said == GOING || said == QUEUED -> Sent.GOING
        said == GONE || said == KEPT_GONE -> Sent.GONE
        else -> Sent.FAILED
    }

    /**
     * One send of the button's at a time: a press while one goes (another press, or the kept one tried again) waits
     * for it and goes right after, the newest press only.
     */
    internal class ManualQueue<T : Any> {
        private var busy = false
        private var queued: T? = null

        /** True: [p] goes now, the caller sends it; false: it waits behind the send going on. */
        @Synchronized fun offer(p: T): Boolean {
            if (busy) { queued = p; return false }
            busy = true
            return true
        }

        /** The worker's own turn (the kept send): false when a send goes already. */
        @Synchronized fun begin(): Boolean = if (busy) false else { busy = true; true }

        /** A send done: the one waiting, which the same worker sends next, or null and the queue is free. */
        @Synchronized fun done(): T? {
            val q = queued
            queued = null
            if (q == null) busy = false
            return q
        }

        /** The worker didn't start: nothing goes, the queue is free. */
        @Synchronized fun dropped() { busy = false; queued = null }
    }

    private val manualQueue = ManualQueue<Prepared>()

    fun failedText(reason: String) = "Не вышло: $reason. Журнал сохранён и уйдёт сам, когда будет связь"

    /** The button: at once, whatever the limits say, off the caller's thread; a failure is kept and told about. */
    fun sendManual(ctx: Context, p: Prepared, note: String = "") {
        val app = ctx.applicationContext
        if (note.isBlank()) { press(app, p); return }
        // packed again with the note: a long log takes a weak unit a while
        manual.value = GOING
        Thread({ press(app, runCatching { withNote(p, note, known() + DeviceId.key(app)) }.getOrDefault(p)) }, "log-note").apply { isDaemon = true; start() }
    }

    private fun press(app: Context, p: Prepared) {
        if (endpointOf(Repo.settings.logEndpoint) == null) { manual.value = "Не вышло: адрес приёма не известен"; return }
        if (!manualQueue.offer(p)) { manual.value = QUEUED; return }
        manual.value = GOING
        worker(app, p)
    }

    /** At the service's start and by [KeptRetry]: a pressed send that didn't go, again (switch or not: it was asked for). */
    fun retryKept(ctx: Context) {
        val app = ctx.applicationContext
        if (!hasManual(dir(app)) || !manualQueue.begin()) return
        worker(app, null)
    }

    /**
     * When the kept log is tried again. Until 1.0-beta27 once an hour: a unit on a phone's hotspot has the network for the
     * ten minutes of a drive, and «уйдёт сам, когда будет связь» came true a day later or never. Now soon after the
     * failure, then less and less often, and at once when a network comes up.
     */
    class KeptRetry {
        private var tries = 0
        private var lastMs = 0L
        @Volatile private var networkCame = false

        fun networkUp() { networkCame = true }

        /** Asked about twice a minute with [kept] (a log waits): true when it goes now. */
        fun due(kept: Boolean, now: Long): Boolean {
            if (!kept) { tries = 0; lastMs = 0L; networkCame = false; return false }
            if (lastMs == 0L) { lastMs = now; networkCame = false; return false } // the press itself has just failed
            val came = networkCame && now - lastMs >= NETWORK_GAP_MS
            if (!came && now - lastMs < waitMs(tries)) return false
            networkCame = false
            tries++; lastMs = now
            return true
        }

        companion object {
            /** A network that comes and goes (a tunnel, a weak hotspot) is no reason to send more often than this. */
            const val NETWORK_GAP_MS = 45_000L
            private val WAITS_MIN = intArrayOf(1, 2, 5, 15, 30, 60)
            fun waitMs(tries: Int): Long = WAITS_MIN[tries.coerceIn(0, WAITS_MIN.size - 1)] * 60_000L
        }
    }

    /** The watch behind [KeptRetry], for the service's life. */
    suspend fun keepRetrying(ctx: Context) {
        val app = ctx.applicationContext
        val retry = KeptRetry()
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) = retry.networkUp()
        }
        val watching = cm != null && runCatching {
            cm.registerNetworkCallback(android.net.NetworkRequest.Builder()
                .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), cb)
        }.isSuccess
        try {
            while (true) {
                kotlinx.coroutines.delay(30_000)
                if (retry.due(hasManual(dir(app)), android.os.SystemClock.elapsedRealtime())) retryKept(app)
            }
        } finally {
            if (watching) runCatching { cm?.unregisterNetworkCallback(cb) }
        }
    }

    /** The sends of the queue on one thread: the kept one first when [first] is null, then whatever was pressed meanwhile. */
    private fun worker(app: Context, first: Prepared?) {
        runCatching {
            Thread({
                if (first == null) runCatching {
                    val url = endpointOf(Repo.settings.logEndpoint)
                    if (url != null && retryManual(Http, url, DeviceId.get(app), DeviceId.key(app), dir(app), System.currentTimeMillis()))
                        manual.value = KEPT_GONE
                }
                var p = first ?: manualQueue.done()
                while (p != null) {
                    if (p !== first) manual.value = GOING
                    sendPressed(app, p)
                    p = manualQueue.done()
                }
            }, "log-send").apply { isDaemon = true; start() }
        }.onFailure { manualQueue.dropped() }
    }

    private fun sendPressed(app: Context, p: Prepared) {
        try {
            val url = endpointOf(Repo.settings.logEndpoint) ?: run { manual.value = "Не вышло: адрес приёма не известен"; return }
            val r = sendTries(Http, url, DeviceId.get(app), DeviceId.key(app), p.payload)
            if (r.ok) {
                SsmTrace.log("log upload: sent by the button", keep = true)
                manual.value = GONE
            } else {
                val kept = keepManual(dir(app), p.payload)
                SsmTrace.log("log upload: the button's send failed: ${r.reason}${if (kept) ", kept" else ""}", keep = true)
                manual.value = if (kept) failedText(r.reason) else "Не вышло: ${r.reason}. Нажмите ещё раз позже."
                Alerts.raise("log-upload", "Журнал разработчику не отправился: ${r.reason}", Alerts.Level.INFO, 0L, speak = false)
            }
        } catch (t: Throwable) {
            manual.value = "Не вышло: ${reason(t)}. Нажмите ещё раз позже."
        }
    }

    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * By itself, off the caller's thread: see [runAuto]. At the start only the kept file goes (the log of a new process is
     * empty). Nothing happens unless it is on, the address is known and the hour and day limits allow it.
     */
    fun auto(ctx: Context, why: String, onlyPending: Boolean = false) {
        if (!busy.compareAndSet(false, true)) return
        runCatching {
            Thread({
                try {
                    val now = System.currentTimeMillis()
                    val st = state()
                    if (canAuto(st, now)) {
                        if (!onlyPending) SsmTrace.log("log upload: $why", keep = true)
                        runAuto(Http, st, now, DeviceId.get(ctx), DeviceId.key(ctx), dir(ctx), onlyPending,
                            { Repo.settings.logUploadHistory = it.joinToString(",") }) { prepareNow(ctx) }
                    }
                } catch (t: Throwable) {
                } finally {
                    busy.set(false)
                }
            }, "log-upload").apply { isDaemon = true; start() }
        }.onFailure { busy.set(false) }
    }
}

/**
 * Tells a fault from a key-off: the log goes by itself only if the engine clearly ran up to the last sample, and the link
 * is still down 30 s later on a unit that has been running all that time. Once per connection.
 *
 * On a key-off the ECU goes dark while the engine still idles, so the last samples are what tells them apart: standing
 * at idle, the rpm falling or the voltage dropping is a shutdown; moving (above 5 km/h) or well above idle with a steady
 * rpm is a running engine whose ECU stopped answering.
 */
class FaultWatch(
    /** Speed and battery of the sample just given to [sample] (rpm, now): the service puts it in Repo.live before. */
    private val live: () -> Triple<Int?, Int?, Float?> = {
        kg.forester.sg.data.Repo.live.value.let { Triple(it.rpm, it.speedKmh, it.batteryV) }
    },
) {
    data class Sample(val t: Long, val rpm: Int, val speedKmh: Int?, val volts: Float?)

    private val recent = ArrayDeque<Sample>()
    private var fired = false

    fun sample(rpm: Int?, now: Long) {
        val l = runCatching { live() }.getOrNull()
        // only when it is the same sample: else speed and voltage are unknown, not wrong
        if (l != null && l.first == rpm) sample(rpm, l.second, l.third, now) else sample(rpm, null, null, now)
    }

    fun sample(rpm: Int?, speedKmh: Int?, volts: Float?, now: Long) {
        recent.addLast(Sample(now, rpm ?: 0, speedKmh, volts))
        while (recent.size > 2 && now - recent.first().t > WINDOW_MS) recent.removeFirst()
    }

    fun newConnection() { recent.clear(); fired = false }

    /** The data stopped: does it look like a fault (and not like the key turned off)? */
    fun looksLikeFault(): Boolean = !fired && judge(recent.toList())

    /** 30 s on: still down on a running unit (not slept through: at most a minute and a half passed)? Fires once. */
    fun confirm(linkUp: Boolean, waitedMs: Long): Boolean {
        if (fired || linkUp || waitedMs < 30_000 || waitedMs > 90_000) return false
        fired = true
        return true
    }

    companion object {
        /** How far back the last samples are looked at. */
        const val WINDOW_MS = 3000L
        /** A warm Subaru idles at 650 to 850 rpm; a cold one higher, hence the margin. */
        const val IDLE_RPM = 850
        const val RUNNING_RPM = IDLE_RPM + 300

        /**
         * The last samples of a connection (oldest first): true when the engine clearly ran when they stopped. Too old
         * a last sample (over 2 s before the end of the window) or an rpm at 500 or below: the engine was not running.
         */
        fun judge(samples: List<Sample>): Boolean {
            val last = samples.lastOrNull() ?: return false
            val high = samples.lastOrNull { it.rpm > 500 } ?: return false
            if (last.t - high.t > 2000 || last.rpm <= 500) return false
            val window = samples.filter { last.t - it.t <= WINDOW_MS }
            // the battery: the alternator stops or the ECU's supply sags as the key goes
            val volts = window.mapNotNull { it.volts }
            if (volts.size >= 2 && volts.max() - volts.last() >= 0.7f) return false
            val moving = (last.speedKmh ?: 0) > 5
            val maxRpm = window.maxOf { it.rpm }
            val falling = maxRpm - last.rpm >= 250
            if (moving) return true
            // standing: rpm coming down is the engine stopping, and at idle a key-off looks the same as a hang
            return !falling && last.rpm > RUNNING_RPM
        }
    }
}
