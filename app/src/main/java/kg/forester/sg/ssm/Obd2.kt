package kg.forester.sg.ssm

/**
 * Standard OBD-II (SAE J1979), the fallback when the ECU does not answer Subaru's SSM: any car since the
 * 2000s speaks it, but it only has the basic parameters (no knock, no boost control, no transmission).
 */
interface ObdLink {
    val name: String
    /** CAN: up to 6 PIDs per mode 01 request, and DTC answers carry a count byte. */
    val isCan: Boolean
    /**
     * Sends [req] (e.g. 01 0C) and returns the answer frames, each starting with the response code (41 0C …). Every
     * unit may answer: for the trouble codes, the readiness, the «PIDs supported» bitmaps.
     */
    fun request(req: ByteArray): List<ByteArray>?
    /**
     * CAN 11-bit only: [req] to the unit at [tx], its answer from [rx] (manufacturer PIDs, mode 21/22, of another
     * unit than the engine). Null where the adapter can't or nobody answered.
     */
    fun requestTo(tx: Int, rx: Int, req: ByteArray): ByteArray? = null
    /**
     * The gauges' polling: [req] to the engine unit alone where the link can ([askEngine]), else the same as [request].
     */
    fun requestEngine(req: ByteArray): List<ByteArray>? = request(req)
    /** The engine unit's own answer to 01 00 by its own address; null where the link can't: [requestEngine] asks every unit then. */
    fun askEngine(): ByteArray? = null
    /** The polling goes back to asking every unit, for this connection. */
    fun askEveryUnit() {}
    /** The link itself is gone (a broken socket): nothing more comes through it. */
    val broken: Boolean get() = false
    /** The voltage on the adapter's own supply pin (OBD pin 16, the battery), volts; null where the adapter can't tell. */
    fun adapterVolts(): Float? = null
    fun close()
}

/**
 * What an ELM327 and the car on it are known for from their last connection (kept by [ObdLinkMemo]): the bus found, and
 * the two ways of asking faster that this pair refused.
 */
data class ElmHabits(
    /** The bus as ATDPN says it ("3" ISO 9141, "6" CAN…), "" when not known. */
    val protocol: String = "",
    /** The answer count after a request didn't work: requests go without it. */
    val noCount: Boolean = false,
    /** The engine unit doesn't answer its own address: every unit is asked, as up to 1.0-beta27. */
    val noAddress: Boolean = false,
    /** Times in a row the car didn't answer on [protocol] tried alone and the full search found the same one. */
    val savedFails: Int = 0,
)

/**
 * OBD through an ELM327 with automatic protocol search: CAN, KWP2000 or ISO 9141, whatever the car has.
 *
 * The gauges' polling ([requestEngine]) has two short cuts over a plain request:
 * - on CAN the engine unit is asked by its own address (7E0, or 18DA10F1 on 29-bit), so a gearbox that answers too
 *   can't put its lines among the engine's;
 * - the number of answer lines goes after the request ("010C 1"), and the ELM gives the answer as soon as they have
 *   come instead of waiting out its timeout for more.
 * Either is given up for this adapter and car ([habits], told to [changed]) when the plain request of 1.0-beta27 brings
 * an answer and the short cut doesn't: no log has an OBD-II session of a real car yet.
 */
class ElmObd(private val elm: Elm327, saved: ElmHabits = ElmHabits(), private val changed: (ElmHabits) -> Unit = {}) : ObdLink {
    var habits = saved
        private set
    private var protocol = ""
    override val name get() = "ELM327, OBD-II" + (PROTOCOLS[protocol]?.let { " ($it)" } ?: "")
    override val isCan get() = protocol in setOf("6", "7", "8", "9")
    private val longIds get() = protocol == "7" || protocol == "9"

    /**
     * Resets what the SSM transports set and lets the ELM find the car's protocol. A full reset (ATZ), not ATD: the SSM
     * K-line transport left ISO 9141 at 4800 baud (ATIB48), the init bypassed (ATBI) and Subaru's header, and a clone that
     * keeps any of it after ATD never wakes a Toyota's ISO 9141 / KWP unit (5-baud init at 10400 baud). The first request
     * waits for the whole search (the slow inits take 5-7 s each, the ELM tries them in turn), and is asked once more
     * after a bus init that failed or a search that found nothing (see [firstAnswer]).
     */
    fun open(): Boolean {
        reset()
        elm.cmd("ATSP0")
        for (attempt in 1..2) {
            val r = runCatching { elm.cmd("0100", SEARCH_MS) }.getOrNull()
            when (firstAnswer(r)) {
                First.OK -> {
                    val p = askProtocol()
                    val same = savedSilent && p == habits.protocol
                    found(p)
                    if (same) {
                        val n = habits.savedFails + 1
                        SsmTrace.log("OBD: the search found the same protocol it was silent on ($n)" + if (n >= SAVED_FAILS) ", always searched from now on" else "")
                        learn(habits.copy(savedFails = n))
                    }
                    return true
                }
                // still searching when the wait ran out: a request now would only stop the search
                First.TIMEOUT -> { SsmTrace.log("OBD: no answer to 0100 in ${SEARCH_MS / 1000} s"); return false }
                First.AGAIN -> if (attempt == 1) SsmTrace.log("OBD: ${oneLine(r)} on 0100, asking once more")
            }
        }
        SsmTrace.log("OBD: no protocol found")
        return false
    }

    /**
     * The bus of the last connection tried alone, with no search: a second or two instead of up to 20 on a link that has
     * to be made again. False when it isn't known or nothing answered: the caller goes on the way it always did
     * ([open]). [fresh]: right after [Elm327.open], which has reset the ELM already.
     */
    fun openSaved(fresh: Boolean): Boolean {
        val n = habits.protocol.takeIf { it in PROTOCOLS && habits.savedFails < SAVED_FAILS } ?: return false
        if (!fresh) reset() else elm.cmd("ATH0")
        elm.cmd("ATSP$n")
        val r = cmd("0100", SAVED_MS)
        if (firstAnswer(r) == First.OK) {
            found(n)
            if (habits.savedFails > 0) learn(habits.copy(savedFails = 0))
            return true
        }
        savedSilent = true
        SsmTrace.log("OBD: ${oneLine(r)} on the last connection's protocol $n")
        // still busy with the bus: the next command would only stop it, and its own answer be taken for that one's
        if (r == null) { cmd("ATI", 1500); Thread.sleep(200) }
        return false
    }

    /** [openSaved] brought nothing on this connection. */
    private var savedSilent = false

    private fun reset() {
        runCatching { elm.cmd("ATZ", 4000) }.onFailure { elm.cmd("ATD") }
        // the reset's echo and timeout back to what Elm327.open set (the SSM session after a failed try needs them too)
        elm.cmd("ATE0"); elm.cmd("ATL0"); elm.cmd("ATS0"); elm.cmd("ATH0")
        elm.cmd("ATAT1"); elm.cmd("ATST FF")
    }

    private fun found(p: String) {
        protocol = p
        header = ALL
        SsmTrace.log("OBD protocol $protocol")
        if (p.isNotEmpty() && p != habits.protocol) learn(habits.copy(protocol = p, savedFails = 0))
    }

    /**
     * The bus's number. Not known, a CAN car was read as a K-line one: the count byte of its trouble codes taken for a
     * code, and one PID a request. So ATDPN is asked again, and then ATDP, its name.
     */
    private fun askProtocol(): String {
        repeat(2) { protocolOf(runCatching { elm.cmd("ATDPN") }.getOrNull())?.let { return it } }
        val name = runCatching { elm.cmd("ATDP") }.getOrNull()
        return protocolNamed(name).also { SsmTrace.log("OBD: no answer to ATDPN, by its name (${oneLine(name)}): ${it.ifEmpty { "not known" }}") }
    }

    private fun learn(h: ElmHabits) { habits = h; changed(h) }

    /** The habits were another car's: what that one refused is no word about this one. */
    fun otherCar() = learn(habits.copy(noCount = false, noAddress = false, savedFails = 0))

    /** Whom the next request goes to: a unit's address, [ALL], or [UNSET] when the last change of it went unanswered. */
    private var header = ALL

    /** The socket broke (a Bluetooth "Broken pipe"): every request after it fails at once, nothing is written. */
    @Volatile private var dead: java.io.IOException? = null
    override val broken: Boolean get() = dead != null

    /**
     * [elm]'s answer to [line], null when there was none in time. A broken link is thrown, not taken for a silent
     * PID: swallowed, the poll went on writing into the dead socket (about 70 writes and two 4 s timeouts) before
     * the loss was noticed (WSW3DKP8); thrown, the poll fails at once and the reconnect starts.
     */
    private fun cmd(line: String, timeoutMs: Long): String? {
        dead?.let { throw it }
        return try {
            elm.cmd(line, timeoutMs)
        } catch (e: ElmTimeout) {
            null
        } catch (e: java.io.IOException) {
            SsmTrace.log("ELM link lost: $e")
            dead = e
            throw e
        }
    }

    /**
     * The next requests go out as [sh] says, the answers from [cra] only ("" = from every unit). False: not set (no
     * answer, or the ELM doesn't know the address), and a request now would go to another unit than meant.
     */
    private fun address(to: Int, sh: String, cra: String): Boolean {
        if (header == to) return true
        header = UNSET
        val r = cmd("ATSH$sh", 2500)
        if (r == null || (to != ALL && r.trim() == "?")) return false
        if (cmd(if (cra.isEmpty()) "ATAR" else "ATCRA$cra", 2500) == null) return false
        header = to
        return true
    }

    private fun toAll() = address(ALL, if (longIds) "DB33F1" else "7DF", "")
    private fun toEngine() = if (longIds) address(ENGINE_LONG, "DA10F1", "18DAF110") else address(ENGINE, "7E0", "7E8")

    override fun request(req: ByteArray): List<ByteArray>? {
        if (!toAll()) return null
        return good(cmd(Elm327.hex(req), 4000), req)
    }

    override fun requestTo(tx: Int, rx: Int, req: ByteArray): ByteArray? {
        if (protocol != "6" && protocol != "8") return null
        if (!address(tx, "%03X".format(tx), "%03X".format(rx))) return null
        return good(cmd(Elm327.hex(req), 3000), req)?.firstOrNull()
    }

    /** [r]'s frames that answer [req]; null for an error, silence, or an answer to something else. */
    private fun good(r: String?, req: ByteArray): List<ByteArray>? {
        if (r == null || Elm327.isError(r)) return null
        return frames(r)?.filter { it.isNotEmpty() && it[0] == (req[0] + 0x40).toByte() }?.ifEmpty { null }
    }

    // ---- the engine unit by its own address

    /** [requestEngine] goes to the engine's own address. */
    private var alone = false

    override fun askEngine(): ByteArray? {
        alone = false
        if (!isCan || habits.noAddress) return null
        val req = byteArrayOf(0x01, 0x00)
        fun own() = if (toEngine()) good(cmd("0100", 3000), req)?.firstOrNull { it.size >= 6 && it[1] == 0.toByte() } else null
        (own() ?: own())?.let {
            alone = true
            SsmTrace.log("OBD: the engine unit answers its own address, polled there")
            return it
        }
        // silent there: refused for good only when it does answer the old way right now (the ignition may have gone off)
        if (request(req) != null) noAddress("no answer from it")
        return null
    }

    override fun askEveryUnit() { alone = false }

    private fun noAddress(why: String) {
        alone = false
        SsmTrace.log("OBD: the engine's own address given up on this car ($why), every unit asked as before")
        learn(habits.copy(noAddress = true))
    }

    // ---- the answer count

    /** The count has brought an answer on this connection. */
    private var countWorks = false
    /** Answers cut short in a row, by the count given: a clone may take 1 and not 4. */
    private val countFails = HashMap<Int, Int>()
    /** Requests of the polling in a row with no answer. */
    private var silent = 0

    /** What a request to every unit brought: the lines, the bytes, how many times in a row the same. */
    private class Seen(val lines: Int, val bytes: Int, var times: Int)
    private val seen = HashMap<String, Seen>()

    private fun noCount(why: String) {
        SsmTrace.log("OBD: the answer count given up on this car ($why), the ELM's timeout waited out as before")
        learn(habits.copy(noCount = true))
    }

    /**
     * How many lines [req] brings, 0 when not known (the request goes without a count). One unit asked: by the PIDs'
     * lengths, the most it can be, so an answer with a PID left out only takes the timeout. Every unit asked (a K-line,
     * or no address of its own): what the same request brought twice in a row.
     */
    private fun countFor(req: ByteArray, hex: String): Int = when {
        habits.noCount || req[0].toInt() != 0x01 -> 0
        alone -> linesOf(req.drop(1).map { it.toInt() and 0xFF })
        else -> seen[hex]?.takeIf { it.times >= 2 }?.lines ?: 0
    }.let { if (it in 1..15) it else 0 }

    /** [req] as it went up to 1.0-beta27, without a count; what it brings from every unit is remembered. */
    private fun plain(req: ByteArray, hex: String): List<ByteArray>? {
        val raw = cmd(hex, 4000) ?: return null
        val r = good(raw, req) ?: return null
        silent = 0
        if (!alone) {
            val lines = lineCount(raw)
            val bytes = r.sumOf { it.size }
            val s = seen[hex]
            if (s != null && s.lines == lines && s.bytes == bytes) s.times++ else seen[hex] = Seen(lines, bytes, 1)
        }
        return r
    }

    override fun requestEngine(req: ByteArray): List<ByteArray>? {
        if (!(if (alone) toEngine() else toAll())) return missed(req)
        val hex = Elm327.hex(req)
        val n = countFor(req, hex)
        if (n == 0) return plain(req, hex) ?: missed(req)
        // every unit asked: another one that answers now and didn't before may take the engine's place in the count
        val whole = if (alone) 0 else seen[hex]?.bytes ?: 0
        val raw = cmd("$hex %X".format(n), 4000)
        val got = good(raw, req)
        val bytes = got?.sumOf { it.size } ?: 0
        if (got != null && bytes >= whole) {
            if (!countWorks) { countWorks = true; SsmTrace.log("OBD: answer count taken, no wait after each answer") }
            countFails.remove(n)
            silent = 0
            return got
        }
        val refused = raw?.trim() == "?"
        // it has worked: nothing at all now is the unit's silence, not the count's fault
        if (got == null && countWorks && !refused && (raw == null || Elm327.isError(raw))) return missed(req)
        val old = plain(req, hex) ?: return got ?: missed(req)
        // no more without the count: the answer itself is shorter now
        if (got != null && old.sumOf { it.size } <= bytes) return old
        val fails = (countFails[n] ?: 0) + 1
        countFails[n] = fails
        if (refused || raw == null || fails >= 2) noCount(if (raw == null) "no answer with it" else oneLine(raw))
        return old
    }

    /**
     * A request of the polling unanswered. One or two are the unit's own silence (cranking, the key off) and are not
     * asked again: the values must go quickly. Every third in a row is asked the plain way of 1.0-beta27: an answer to
     * that, and the short cut that doesn't bring one is given up.
     */
    private fun missed(req: ByteArray): List<ByteArray>? {
        silent++
        val hex = Elm327.hex(req)
        val n = countFor(req, hex)
        if (silent % 3 != 0 || (!alone && n == 0)) return null
        if (!toAll()) return null
        val old = good(cmd(hex, 4000), req) ?: return null
        silent = 0
        if (alone && !(toEngine() && good(cmd(hex, 4000), req) != null)) noAddress("silent there, answers every unit's")
        else if (n > 0 && good(cmd("$hex %X".format(n), 4000), req) == null) noCount("silent with it, answers without")
        return old
    }

    /** ATRV: the ELM's own reading of pin 16, for a car without PID 42 (an old ISO 9141 one). */
    override fun adapterVolts(): Float? = cmd("ATRV", 1500)?.let { parseVolts(it) }

    override fun close() {}

    /** What the first request (0100) brought: the car's answer, nothing worth a second try, or a reason to try again. */
    enum class First { OK, AGAIN, TIMEOUT }

    companion object {
        /** The first request's wait: the ELM's automatic search through every protocol, the slow inits included. */
        const val SEARCH_MS = 20_000L
        /** The same on a known protocol: one init, the 5-baud one at the longest. */
        const val SAVED_MS = 8_000L
        /** After so many in a row the saved protocol isn't tried alone any more. */
        const val SAVED_FAILS = 2

        private const val ALL = -1
        private const val UNSET = -2
        private const val ENGINE = 0x7E0
        private const val ENGINE_LONG = 0x18DA10F1

        /**
         * The answer to the first 0100 after ATSP0, as the ELM prints it: «SEARCHING...» and then the data, or
         * «BUS INIT: ...OK» and the data (an ISO 9141 / KWP car), or what went wrong: «UNABLE TO CONNECT» (no protocol
         * answered), «BUS INIT: ...ERROR», «NO DATA», «STOPPED» (a byte came in during the search), «?», «CAN ERROR».
         * Any of those is worth one more try (a slow unit misses the first 5-baud init now and then); null is the wait
         * running out, with the search maybe still going.
         */
        fun firstAnswer(r: String?): First {
            if (r == null) return First.TIMEOUT
            val lines = r.split('\r', '\n').map { it.trim().replace(" ", "").uppercase() }
            // the data line: 41 00 and four bytes (with ATH0; the header's bytes before it with ATH1 on some clones)
            if (lines.any { l -> l.length >= 12 && l.contains("4100") && l.all { it in "0123456789ABCDEF" } }) return First.OK
            return First.AGAIN
        }

        /** ATDPN's answer ("A6", "3") as the protocol's number, null when it is none. */
        fun protocolOf(r: String?): String? =
            r?.trim()?.uppercase()?.removePrefix("A")?.takeIf { it.length == 1 && it in PROTOCOLS }

        /** The number by ATDP's name ("AUTO, ISO 15765-4 (CAN 11/500)", "ISO 9141-2"); "" when it says none of them. */
        fun protocolNamed(r: String?): String {
            val s = r.orEmpty().uppercase()
            return when {
                "11/500" in s -> "6"; "29/500" in s -> "7"; "11/250" in s -> "8"; "29/250" in s -> "9"
                "9141" in s -> "3"
                "14230" in s -> if ("FAST" in s) "5" else "4"
                "PWM" in s -> "1"; "VPW" in s -> "2"
                else -> ""
            }
        }

        /** How many lines one unit's answer to mode 01 with [pids] takes on CAN; 0 when a PID's length isn't known. */
        fun linesOf(pids: List<Int>): Int {
            var bytes = 1
            for (p in pids) bytes += 1 + (ObdPids.LEN[p] ?: return 0)
            // a single frame holds 7, a first frame 6, each one after it 7
            return if (bytes <= 7) 1 else 1 + bytes / 7
        }

        private fun lines(r: String) = r.split('\r', '\n').map { it.trim().replace(" ", "") }
            .filter { it.isNotEmpty() && !it.startsWith("SEARCHING", true) && !it.startsWith("BUSINIT", true) }

        /** The answer lines of [r] as the ELM counts them: a frame each, the length line of a long answer not one of them. */
        fun lineCount(r: String): Int = lines(r).count { segment(it) != null || it.length > 3 }

        /**
         * The answer lines as frames. CAN multi-frame (ATCAF1) is a length line (1–3 hex digits), then "0:…", "1:…";
         * another unit's single frame may come before it, after it or between its lines (the gearbox answers a functional
         * 7DF too), and two long answers each have their own length line. Taken one by one: the old way read the first
         * line as the length, and a 41 0D 00 of the gearbox in front made the whole answer null.
         *
         * Two long answers whose lines come mixed can't be told apart (the headers are off, and both count their lines
         * 0, 1, 2): neither is taken. The start of one and the end of the other made numbers no unit had sent.
         */
        fun frames(r: String): List<ByteArray>? {
            val out = ArrayList<ByteArray>()
            var need = -1 // the length of the long answer being read, -1 = none
            var n = 0
            var mixed = false
            val data = StringBuilder()
            val all = lines(r)
            for ((i, l) in all.withIndex()) {
                val s = segment(l)
                if (s != null) {
                    if (need < 0 || mixed) continue // a segment without its length line: not to be guessed at
                    val part = l.substringAfter(':')
                    // out of turn, or a digit lost: the rest of it can't be put together
                    if (s != n % 16 || part.length % 2 != 0) { mixed = true; continue }
                    data.append(part); n++
                    val b = Elm327.bytes(data.toString())
                    if (b.size >= need) { out += b.copyOf(need); need = -1 }
                    continue
                }
                // its first segment right after it, or it is a short answer («44» to mode 04)
                val len = l.takeIf { it.length <= 3 && all.getOrNull(i + 1)?.let { n1 -> segment(n1) } == 0 }?.toIntOrNull(16)
                if (len != null) {
                    if (need >= 0) mixed = true else { need = len; n = 0; data.setLength(0) }
                    continue
                }
                Elm327.bytes(l).takeIf { it.isNotEmpty() }?.let { out += it }
            }
            return out.ifEmpty { null }
        }

        /** The number of a multi-frame segment line ("0:…" to "F:…"), null for any other line. */
        private fun segment(l: String): Int? = if (l.length > 2 && l[1] == ':') l[0].digitToIntOrNull(16) else null

        private fun oneLine(r: String?) = r.orEmpty().replace('\r', ' ').replace('\n', ' ').trim().ifEmpty { "nothing" }

        /** ATRV's answer ("12.4V", some clones "12,4V" or "12.4 V"), volts; null for an error or a value no car has. */
        fun parseVolts(r: String): Float? {
            if (Elm327.isError(r)) return null
            val m = Regex("""(\d{1,2}[.,]\d{1,2})\s*V""", RegexOption.IGNORE_CASE).find(r) ?: return null
            return m.groupValues[1].replace(',', '.').toFloatOrNull()?.takeIf { it in 5f..20f }
        }

        private val PROTOCOLS = mapOf(
            "1" to "J1850 PWM", "2" to "J1850 VPW", "3" to "ISO 9141", "4" to "KWP 5 бод", "5" to "KWP быстрый",
            "6" to "CAN 11/500", "7" to "CAN 29/500", "8" to "CAN 11/250", "9" to "CAN 29/250",
        )
    }
}

/** OBD over a CAN transport that already does ISO-TP to the engine unit (7E0/7E8), e.g. the OpenPort 2.0. */
class CanObd(private val t: SsmTransport, adapter: String) : ObdLink {
    override val name = "$adapter, OBD-II (CAN)"
    override val isCan = true
    override fun request(req: ByteArray): List<ByteArray>? =
        t.exchange(SsmClient.ECU, req)?.takeIf { it.isNotEmpty() && it[0] == (req[0] + 0x40).toByte() }?.let { listOf(it) }

    override fun requestTo(tx: Int, rx: Int, req: ByteArray): ByteArray? =
        (t as? Op2CanTransport)?.exchangeId(tx, rx, req)?.takeIf { it.isNotEmpty() && it[0] == (req[0] + 0x40).toByte() }

    override fun close() = t.close()
}

class Obd2(val link: ObdLink) {
    /** Mode 01 PIDs the ECU says it has. */
    var supported: Set<Int> = emptySet()
        private set
    private val values = HashMap<Int, ByteArray>()
    /**
     * Requests in a row each PID was asked and not answered: at [MISSES] its last value goes (O-06; it was kept for
     * good, and a PID that stopped answering showed its last figure all drive).
     */
    private val misses = HashMap<Int, Int>()
    /** The PIDs answered in the poll under way, and those asked in it. */
    private val answered = HashSet<Int>()
    private val asked = ArrayList<Int>()
    /** The PIDs that have answered on this connection: one of them silent says something, one that never spoke nothing. */
    private val everAnswered = HashSet<Int>()
    /** What the engine unit itself has, where it is polled by its own address; null = every unit is asked. */
    private var engine: Set<Int>? = null
    /** PID 0B's scale by PID 4F and the engine-off evidence (O-05). */
    var mapScale = ObdMapScale(null)
        private set
    private val throttleSpan = ThrottleSpan()
    private val pedalSpan = ThrottleSpan()
    /** The unit has an accelerator pedal PID (49, 4A): a throttle by wire, whose PID 11 stops well short of 100 %. */
    private val byWire: Boolean get() = 0x49 in supported || 0x4A in supported

    /**
     * 0B's scale as a past connection of this car settled it ([ObdScaleMemo]), for 4F's same MAP maximum: taken until
     * this connection's own engine-off evidence comes. Called once the car is known (its VIN), after [init].
     */
    fun restoreMapScale(v: ObdMapScale.Verdict?) {
        val was = mapScale.verdict
        mapScale.restore(v)
        if (mapScale.verdict != was) SsmTrace.log("OBD 0B: ${if (mapScale.verdict == ObdMapScale.Verdict.SCALED) "scaled" else "standard"} " +
            "as on this car before (PID 4F's MAP max ${mapScale.maxKpa} kPa)")
    }
    private var multi = link.isCan
    /** A request for several PIDs has brought more than one. */
    private var sixes = false
    /** Polls in a row whose first six PIDs brought nothing while one of them alone did. */
    private var firstLost = 0
    private var slowIdx = 0
    private var slowTurn = 0
    private var cycle = 0
    /** The adapter's pin 16 voltage (ATRV) for a car without PID 42, and when it was last asked. */
    private var adapterV: Float? = null
    private var adapterVMs = 0L
    private var adapterVFails = 0

    /**
     * Ids of the extra values (OBD_xx) ticked on «Датчики»: read every cycle, the slow ones ([SLOW_EXTRA]) every
     * [SLOW_EVERY]th, the rest not at all.
     */
    @Volatile var watched: Set<String> = emptySet()

    /** Reads the "PIDs supported" bitmaps (01 00, 01 20 … 01 C0). */
    fun init(): Boolean {
        val out = HashSet<Int>()
        var base = 0
        while (base <= 0xC0) {
            // every unit's bitmap: on CAN the gearbox answers 7DF too, and when its answer came first the engine's PIDs
            // were never asked for (and the next range not at all when the gearbox has none)
            val all = link.request(byteArrayOf(0x01, base.toByte()))?.filter { it.size >= 6 && it[1] == base.toByte() }
            if (all.isNullOrEmpty()) break
            for (a in all) out += bitmap(a, 2, base)
            if (base + 0x20 !in out) break
            base += 0x20
        }
        supported = out
        SsmTrace.log("OBD PIDs: ${out.sorted().joinToString(" ") { "%02X".format(it) }}")
        if (0x4F in out || 0x50 in out) readScales()
        if (out.isNotEmpty()) readEngine()
        return out.isNotEmpty()
    }

    /**
     * What the engine unit has by itself, where the link asks it by its own address: only those PIDs are polled there.
     * A gauge's PID that only another unit has (the bitmaps of [init] are everybody's) keeps the polling on every unit, as
     * up to 1.0-beta27: no value a car showed may go.
     */
    private fun readEngine() {
        engine = null
        val first = link.askEngine() ?: return
        val own = HashSet<Int>()
        own += bitmap(first, 2, 0)
        var base = 0x20
        while (base <= 0xC0 && base in own) {
            val a = link.requestEngine(byteArrayOf(0x01, base.toByte()))?.firstOrNull { it.size >= 6 && it[1] == base.toByte() } ?: break
            own += bitmap(a, 2, base)
            base += 0x20
        }
        val missing = (fastPids(supported) + SLOW).filter { it in supported && it !in own }
        if (missing.isNotEmpty()) {
            SsmTrace.log("OBD: the engine unit doesn't list ${missing.joinToString(" ") { "%02X".format(it) }}, every unit asked as before")
            link.askEveryUnit()
            return
        }
        engine = own
    }

    /**
     * PIDs 4F and 50 once: the maxima the unit gives the test equipment (λ, O2 volts and current, MAP; MAF). 4F's MAP
     * goes to [mapScale]; the rest is only logged, as evidence of how the units out there scale (MAF's PID 10 has two
     * bytes, 655 g/s, and no car needs more).
     */
    private fun readScales() {
        fun ask(pid: Int): ByteArray? = runCatching { link.request(byteArrayOf(0x01, pid.toByte())) }.getOrNull()
            ?.firstOrNull { it.size >= 6 && it[1] == pid.toByte() }?.copyOfRange(2, 6)
        val f = if (0x4F in supported) ask(0x4F) else null
        val m = if (0x50 in supported) ask(0x50) else null
        mapScale = ObdMapScale(ObdMapScale.maxOf4F(f))
        val u = { b: Byte -> b.toInt() and 0xFF }
        SsmTrace.log("OBD scales: " + listOfNotNull(
            f?.let { "4F λ max ${u(it[0])}, O2 max ${u(it[1])} V / ${u(it[2])} mA, MAP max ${u(it[3]) * 10} kPa" },
            m?.let { "50 MAF max ${u(it[0]) * 10} g/s" },
        ).joinToString("; ").ifEmpty { "no answer" } + if (mapScale.verdict == ObdMapScale.Verdict.UNKNOWN)
            " (0B read the standard way until the engine stopped with the key on shows its scale against PID 33)" else "")
    }

    /**
     * Where the unit lists its oxygen sensors by PID 1D (four banks of two) rather than PID 13: the O2 values' names
     * follow it (see [ObdValue.named]).
     */
    val fourBanks: Boolean get() = 0x1D in supported && 0x13 !in supported

    /** The PIDs a 4-byte "supported" bitmap at [at] marks, counted from [base] + 1. */
    private fun bitmap(a: ByteArray, at: Int, base: Int): Set<Int> {
        if (a.size < at + 4) return emptySet()
        val bits = ((a[at].toLong() and 0xFF) shl 24) or ((a[at + 1].toLong() and 0xFF) shl 16) or
            ((a[at + 2].toLong() and 0xFF) shl 8) or (a[at + 3].toLong() and 0xFF)
        return (0 until 32).filter { bits shr (31 - it) and 1L == 1L }.map { base + it + 1 }.toSet()
    }

    /** How many of the parameters this app shows the car has. */
    val polledCount get() = (FAST + SLOW).count { it in supported } + extraParams().size

    /** The standard values beyond the gauges this ECU has, for «Датчики» and the log. */
    fun extraParams(): List<RrParam> = ObdPids.EXTRA.filter { it.pid in supported }.map { it.named(fourBanks).param() }

    /** The ticked extra values as last read. */
    fun extraValues(): Map<String, Double> {
        val out = HashMap<String, Double>()
        for (v in ObdPids.EXTRA) {
            if (v.id !in watched) continue
            val d = values[v.pid] ?: continue
            v.f(d)?.takeIf { !it.isNaN() }?.let { out[v.id] = it }
        }
        return out
    }

    /**
     * One poll: the fast parameters every time, slow ones in turn ([slowOnes]), the ticked extras every time or (the
     * slow ones) every [SLOW_EVERY]th. Null when the ECU went silent, told by [SILENT] requests in a row. On the K-line
     * every PID is a request of its own (~250 ms on an ISO 9141 car), so the bank 1 short trim goes every other time
     * there too; on CAN six go in one, and the places left in the last six are filled with slow ones.
     */
    fun poll(now: Long): EcuSnapshot? {
        val c = cycle++
        val fast = fastPids(supported).filter { (multi || it != 0x06 || c % 2 == 0) && worth(it, c) }
        val extra = ObdPids.EXTRA.filter { it.id in watched && it.pid in supported }.map { it.pid }.distinct()
        // a slow one that didn't answer is asked again at once: a value gone is known in three polls, not three turns
        val again = misses.filter { it.value < MISSES }.keys.filter { it in values && (it in SLOW || it in extra) }
        val need = (fast + extraDue(extra, c).filter { worth(it, c) } + again).distinct()
        val room = if (multi) 6 - need.size % 6 else 1
        val ask = need + slowOnes(room, need, c)
        answered.clear(); asked.clear()
        val got = if (multi) pollGroups(ask) else pollOneByOne(ask)
        if (got == 0) return null
        expire(asked)
        readAdapterVolts(now)
        return decode(now)
    }

    /**
     * Six PIDs a request. The first six unanswered, one of them is asked alone: nothing either and the unit is silent
     * (cranking, a dropout, the key off), and the rest isn't waited for. An answer, and nothing for any of the sixes:
     * an ECU that only takes one PID per request. One silent altogether keeps the six at a time: it fell back for good
     * at the first silent poll.
     */
    private fun pollGroups(ask: List<Int>): Int {
        val own = engine
        // a ticked value only another unit has: every unit asked, in a request of its own
        val groups = ask.filter { own == null || it in own }.chunked(6).map { it to false } +
            ask.filter { own != null && it !in own }.chunked(6).map { it to true }
        var got = 0
        var single = 0
        var most = 0 // what a request for several brought
        for ((group, all) in groups) {
            asked += group
            var n = readMany(group, all)
            if (n == 0 && got == 0) {
                n = readMany(listOf(group.first()), all)
                if (n == 0) return 0
                single = n
            } else if (group.size > 1) most = maxOf(most, n)
            got += n
        }
        if (most > 1) sixes = true
        when {
            single == 0 -> firstLost = 0
            most == 0 -> {
                // it has answered several at once before: one lost answer is no proof that it can't
                multi = sixes && ++firstLost < MISSES
                got += pollOneByOne(ask.filter { it !in answered })
            }
            // the first six keep failing while one of them alone answers: one of the six doesn't go with the others
            ++firstLost >= MISSES -> { multi = false; SsmTrace.log("OBD: the first six PIDs get no answer together, one at a time from now on") }
        }
        return got
    }

    /**
     * A request per PID. [SILENT] in a row that have answered before and don't now: the unit is silent, the rest isn't
     * asked. It was, each to its timeout: the last values stayed on the screen as live for 20 s and more. One that was
     * silent in the poll before too doesn't count: two dead ones side by side would keep the rest from being asked.
     */
    private fun pollOneByOne(ask: List<Int>): Int {
        var got = 0
        var silent = 0
        for (pid in ask) {
            if (pid !in asked) asked += pid
            val n = readMany(listOf(pid), engine?.let { pid !in it } ?: false)
            got += n
            if (n > 0) silent = 0 else if (pid in everAnswered && pid !in misses && ++silent >= SILENT) break
        }
        return got
    }

    /** A PID that is listed and never answers costs its timeout: asked every [DEAD_EVERY]th poll after [DEAD] misses. */
    private fun worth(pid: Int, cycle: Int) = (misses[pid] ?: 0) < DEAD || cycle % DEAD_EVERY == 0

    /**
     * [n] of the slow PIDs, in turn, with every other turn for the coolant or the lambda (each was one in ten: every 20 s
     * on an ISO 9141 car). Not 24 while 34, the same sensor's, answers. [taken] are asked in this poll anyway.
     */
    private fun slowOnes(n: Int, taken: List<Int>, cycle: Int): List<Int> {
        val lambda34 = 0x34 in supported && (misses[0x34] ?: 0) < MISSES
        val all = SLOW.filter { it in supported && it !in taken && !(it == 0x24 && lambda34) && worth(it, cycle) }
        if (all.size <= n) return all
        val often = all.filter { it in OFTEN }
        val rest = all - often.toSet()
        val out = LinkedHashSet<Int>()
        while (out.size < n) {
            val t = slowTurn++
            out += if (rest.isEmpty() || (often.isNotEmpty() && t % 2 == 0)) often[(t / 2) % often.size] else rest[slowIdx++ % rest.size]
        }
        return out.toList()
    }

    /**
     * O-06: each PID [asked] and not answered counts a miss, [MISSES] in a row and its last value goes; an answer
     * clears the count. Only a poll that brought something counts (a silent unit is the session's to judge).
     */
    private fun expire(asked: List<Int>) {
        for (pid in asked) {
            if (pid in answered) { misses.remove(pid); continue }
            val n = (misses[pid] ?: 0) + 1
            misses[pid] = n
            if (n >= MISSES) values.remove(pid)
        }
    }

    /** The unit has been silent and the screen's values went: what it said before is not to come back with its next answer. */
    fun forget() { values.clear(); adapterV = null; adapterVMs = 0L }

    /** ATRV every [ADAPTER_V_MS] when the car has no PID 42; given up after three answers that weren't a voltage. */
    private fun readAdapterVolts(now: Long) {
        if (0x42 in supported || adapterVFails >= 3 || (adapterVMs != 0L && now - adapterVMs in 0 until ADAPTER_V_MS)) return
        adapterVMs = now
        val v = link.adapterVolts()
        if (v != null) { adapterV = v; adapterVFails = 0 } else { adapterVFails++; if (adapterVFails >= 3) adapterV = null }
    }

    /** [pids] in one request, to the engine unit (or [all] of them); how many PIDs came back. */
    private fun readMany(pids: List<Int>, all: Boolean = false): Int {
        val req = byteArrayOf(0x01) + pids.map { it.toByte() }
        val frames = (if (all) link.request(req) else link.requestEngine(req)) ?: return 0
        var n = 0
        for (f in frames) {
            var i = 1
            val seen = HashSet<Int>()
            while (i < f.size) {
                val pid = f[i].toInt() and 0xFF
                // one that wasn't asked, or came already: a byte was lost on the way, what follows is not where it seems
                if (pid !in pids || !seen.add(pid)) break
                val len = ObdPids.LEN[pid] ?: break
                if (i + 1 + len > f.size) break
                values[pid] = f.copyOfRange(i + 1, i + 1 + len)
                answered += pid
                everAnswered += pid
                n++
                i += 1 + len
            }
        }
        return n
    }

    private fun decode(now: Long): EcuSnapshot {
        fun a(pid: Int) = values[pid]?.get(0)?.toInt()?.and(0xFF)
        fun ab(pid: Int) = values[pid]?.takeIf { it.size >= 2 }?.let { ((it[0].toInt() and 0xFF) shl 8) or (it[1].toInt() and 0xFF) }
        val rpm = ab(0x0C)?.let { it / 4 }
        val map0B = a(0x0B)
        if (map0B != null) mapScale.see(map0B, a(0x33), rpm, now)?.let { v ->
            SsmTrace.log("OBD 0B with the engine stopped: $map0B against the barometer's ${a(0x33)} kPa, PID 4F's MAP max " +
                "${mapScale.maxKpa} kPa: " + if (v == ObdMapScale.Verdict.SCALED) "0B taken at %.3f kPa a bit".format(java.util.Locale.US, mapScale.k) else "0B is 1 kPa a bit")
        }
        val throttle = a(0x11)?.let { it * 100f / 255f }
        val pedal = a(0x49)?.let { it * 100f / 255f }
        return EcuSnapshot(
            timeMs = now,
            coolantC = a(0x05)?.let { it - 40 },
            rpm = rpm,
            speedKmh = a(0x0D),
            timingDeg = a(0x0E)?.let { it / 2f - 64f },
            intakeC = a(0x0F)?.let { it - 40 },
            mafGs = ab(0x10)?.let { it / 100f },
            throttlePct = throttle,
            batteryV = ab(0x42)?.let { it / 1000f } ?: adapterV,
            atmKpa = a(0x33)?.toFloat(),
            mapKpa = map87(values[0x87]) ?: map0B?.let { mapScale.kpa(it) },
            afCorrPct = a(0x06)?.let { (it - 128) * 100f / 128f },
            afLearnPct = a(0x07)?.let { (it - 128) * 100f / 128f },
            lambda = (ab(0x34) ?: ab(0x24))?.takeIf { it != 0 }?.let { it * 2f / 65536f },
            pedalPct = pedal,
            fuelLevelPct = a(0x2F)?.let { it * 100f / 255f },
            fuelSystem = a(0x03),
            fuelRateLh = ab(0x5E)?.let { it / 20f },
            engineLoadPct = a(0x04)?.let { it * 100f / 255f },
            // both spans learn from every reading; the throttle's is the one taken where the unit has PID 11, and only
            // on a car by wire (a cable car's absolute throttle spans more than the span assumes: see ThrottleSpan)
            openingPct = throttleSpan.opening(throttle).let { t -> pedalSpan.opening(pedal).let { p -> if (throttle != null) t?.takeIf { byWire } else p } },
        )
    }

    /**
     * Stored (mode 03) and pending (mode 07) trouble codes; null when the ECU did not answer. The pending ones are null
     * on their own when only they weren't read (or the unit has no mode 07): that is not "none".
     */
    fun readDtcs(): Pair<List<String>, List<String>?>? {
        val stored = codes(0x03) ?: return null
        return stored to codes(0x07)
    }

    private fun codes(mode: Int): List<String>? {
        val frames = link.request(byteArrayOf(mode.toByte())) ?: return null
        val out = ArrayList<String>()
        for (f in frames) {
            // CAN: 43 <count> <pairs>; K-line/KWP: 43 <3 pairs, padded with 00 00> per frame. By the length too: with
            // the count it is even, and an ELM whose bus isn't known made a code out of the count
            val start = if (link.isCan || f.size % 2 == 0) 2 else 1
            var i = start
            while (i + 1 < f.size) {
                val hi = f[i].toInt() and 0xFF
                val lo = f[i + 1].toInt() and 0xFF
                if (hi != 0 || lo != 0) out += dtc(hi, lo)
                i += 2
            }
        }
        return out.distinct()
    }

    /** Mode 04: clears the codes and the check engine light (also resets the readiness monitors). */
    fun clearDtcs(): Boolean = link.request(byteArrayOf(0x04)) != null

    /** Mode 01 PID 01: the check engine light, the number of stored codes and the readiness monitors. */
    fun readiness(): ObdPids.Readiness? {
        val all = link.request(byteArrayOf(0x01, 0x01))?.filter { it.size >= 6 && it[1] == 0x01.toByte() }
            ?.mapNotNull { ObdPids.readiness(it.copyOfRange(2, 6)) }
        return ObdPids.merge(all.orEmpty())
    }

    /** The values the ECU kept when the first stored code was set (mode 02, frame 0). */
    data class FreezeFrame(val dtc: String?, val values: List<Pair<String, String>>)

    fun freezeFrame(): FreezeFrame? {
        fun ask(pid: Int): ByteArray? = link.request(byteArrayOf(0x02, pid.toByte(), 0x00))
            ?.firstOrNull { it.size >= 3 && it[1] == pid.toByte() }
            // 42 <pid> <frame> <data>; some K-line units leave the frame number out
            ?.let { f -> if (f.size >= 3 + (ObdPids.LEN[pid] ?: 0)) f.copyOfRange(3, f.size) else f.copyOfRange(2, f.size) }
        val code = ask(0x02) ?: return null
        val dtc = if (code.size >= 2 && (code[0].toInt() != 0 || code[1].toInt() != 0)) dtc(code[0].toInt() and 0xFF, code[1].toInt() and 0xFF) else null
        if (dtc == null) return FreezeFrame(null, emptyList())
        val has = HashSet<Int>()
        var base = 0
        while (base <= 0x40) {
            val bm = link.request(byteArrayOf(0x02, base.toByte(), 0x00))?.firstOrNull { it.size >= 7 && it[1] == base.toByte() } ?: break
            has += bitmap(bm, 3, base)
            if (base + 0x20 !in has) break
            base += 0x20
        }
        // no bitmap from the unit: the PIDs it has live are the best guess
        val want = FREEZE.filter { if (has.isEmpty()) it in supported else it in has }
        val out = ArrayList<Pair<String, String>>()
        for (pid in want) {
            val d = ask(pid) ?: continue
            if (pid == 0x03) { out += "Топливная система" to ObdPids.fuelStatus(d[0].toInt() and 0xFF); continue }
            for (v in ObdPids.byPid(pid).map { it.named(fourBanks) }) v.text(d)?.let { out += v.name to it }
        }
        return FreezeFrame(dtc, out)
    }

    /** Mode 06: the results of the last on-board tests (catalyst, O2 sensors, EGR, misfire…). Null when the unit has none. */
    fun testResults(): List<ObdPids.TestResult>? {
        val out = ArrayList<ObdPids.TestResult>()
        if (link.isCan) {
            val mids = HashSet<Int>()
            var base = 0
            while (base <= 0xE0) {
                val bm = link.request(byteArrayOf(0x06, base.toByte()))?.firstOrNull { it.size >= 6 && it[1] == base.toByte() } ?: break
                mids += bitmap(bm, 2, base)
                if (base + 0x20 !in mids) break
                base += 0x20
            }
            for (mid in mids.filter { it % 0x20 != 0 }.sorted()) {
                val f = link.request(byteArrayOf(0x06, mid.toByte()))?.firstOrNull() ?: continue
                out += ObdPids.testsCan(f)
            }
        } else {
            val tids = link.request(byteArrayOf(0x06, 0x00))?.firstOrNull { it.size >= 6 }?.let { bitmap(it, 2, 0) } ?: return null
            for (tid in tids.filter { it % 0x20 != 0 }.sorted()) {
                link.request(byteArrayOf(0x06, tid.toByte()))?.forEach { f -> ObdPids.testsKline(f)?.let { out += it } }
            }
        }
        return out.ifEmpty { null }
    }

    /** Mode 09: what the engine unit says about the car and itself. */
    data class VehicleInfo(val vin: String?, val calIds: List<String>, val cvns: List<String>, val ecuName: String?)

    fun vehicleInfo(): VehicleInfo {
        val vin = vinInfo()?.let { vinOf(it) }
        val cal = info(0x04)?.let { d -> d.toList().chunked(16).map { c -> ascii(c.toByteArray()) }.filter { it.isNotEmpty() } } ?: emptyList()
        val cvn = info(0x06)?.let { d -> d.toList().chunked(4).filter { it.size == 4 }.map { it.toByteArray().toHex() } } ?: emptyList()
        val name = info(0x0A)?.let { ascii(it) }?.ifEmpty { null }
        return VehicleInfo(vin, cal, cvn, name)
    }

    /** The unit's name (09 0A) and its first calibration id (09 04) in one line, null when it gives neither. */
    fun ecuIds(): String? {
        val name = info(0x0A)?.let { ascii(it) }?.ifEmpty { null }
        val cal = info(0x04)?.let { d -> d.toList().chunked(16).map { c -> ascii(c.toByteArray()) }.firstOrNull { it.isNotEmpty() } }
        return ecuLine(name, cal)
    }

    /** The VIN alone (mode 09 PID 02), read once at the start of a session. */
    fun vin(): String? = vinInfo()?.let { vinOf(it) }

    /** The raw VIN data: the frames of it are not logged (SsmTrace.muted), they spell the VIN out. */
    private fun vinInfo(): ByteArray? = SsmTrace.muted { info(0x02) }

    /**
     * Mode 09 data of [pid]: on CAN one answer 49 <pid> <count> <data>, before CAN several 49 <pid> <n> <4 bytes>
     * that go in the order of n.
     */
    private fun info(pid: Int): ByteArray? {
        val frames = link.request(byteArrayOf(0x09, pid.toByte()))?.filter { it.size >= 3 && it[1] == pid.toByte() } ?: return null
        if (frames.isEmpty()) return null
        return if (link.isCan) frames.first().copyOfRange(3, frames.first().size)
        else frames.distinctBy { it[2] }.sortedBy { it[2].toInt() and 0xFF }.flatMap { it.copyOfRange(3, it.size).toList() }.toByteArray()
    }

    companion object {
        /** «ECM-EngineControl · CALID 12345678», for Настройки; null with neither. */
        fun ecuLine(name: String?, calId: String?): String? =
            listOfNotNull(name?.trim()?.ifEmpty { null }, calId?.trim()?.ifEmpty { null }?.let { "CALID $it" }).joinToString(" · ").ifEmpty { null }

        /** Every cycle: what the gauges and the fuel calculation need. */
        private val FAST = listOf(0x0C, 0x0D, 0x10, 0x11, 0x0B, 0x0E, 0x06)

        /**
         * Extras that change slowly (the trims of bank 2, temperatures, distances): read every [SLOW_EVERY]th poll.
         * Each was half a second a cycle on an ISO 9141 car (WSW3DKP8's 08/09).
         */
        val SLOW_EXTRA = setOf(0x08, 0x09, 0x1F, 0x21, 0x30, 0x31, 0x3C, 0x3D, 0x3E, 0x3F, 0x46, 0x4D, 0x4E, 0x51, 0x52,
            0x5C, 0x67, 0x68, 0xA6)
        const val SLOW_EVERY = 4
        /** Requests in a row a PID may go unanswered before its last value goes (see [expire]). */
        const val MISSES = 3
        /** Requests in a row unanswered that make the unit silent (see [poll]). */
        const val SILENT = 2
        /** Misses after which a listed PID is only asked now and then ([worth]), every so many polls. */
        private const val DEAD = 10
        private const val DEAD_EVERY = 10
        /** How often ATRV is asked, ms. */
        const val ADAPTER_V_MS = 5_000L

        /** The [extra] PIDs to read in poll number [cycle]: the slow ones spread over [SLOW_EVERY] polls, one share each. */
        fun extraDue(extra: List<Int>, cycle: Int): List<Int> {
            val slow = extra.filter { it in SLOW_EXTRA }
            return extra.filter { it !in SLOW_EXTRA || slow.indexOf(it) % SLOW_EVERY == cycle % SLOW_EVERY }
        }

        /**
         * What is asked every cycle of a unit that has [supported]: [FAST], plus the fuel: its own fuel rate (PID 5E)
         * when it has one, else the fuel system status (PID 03) that tells the deceleration cut. Never a PID the unit
         * does not list: on K-line every PID is a request of its own.
         */
        fun fastPids(supported: Set<Int>): List<Int> =
            FAST.map { if (it == 0x0B && 0x87 in supported) 0x87 else it }.filter { it in supported } +
                listOfNotNull(if (0x5E in supported) 0x5E else 0x03.takeIf { it in supported })

        /**
         * PID 87's manifold pressure, kPa: sensor A at 1/32 kPa up to 2048 (J1979-DA), where the unit has it. PID 0B
         * is one byte, 255 kPa at most (1.5 bar of boost), and a unit may scale it by PID 4F (see [ObdMapScale]); 87
         * says it as it is. Null when the bits say sensor A isn't there.
         */
        fun map87(d: ByteArray?): Float? {
            if (d == null || d.size < 3 || d[0].toInt() and 0x01 == 0) return null
            return (((d[1].toInt() and 0xFF) shl 8) or (d[2].toInt() and 0xFF)) / 32f
        }
        /** In turn, a few per cycle ([slowOnes]). */
        private val SLOW = listOf(0x05, 0x0F, 0x42, 0x33, 0x07, 0x2F, 0x49, 0x34, 0x24, 0x04)
        /** Of those, the ones that take every other turn: the coolant and the lambda. */
        private val OFTEN = listOf(0x05, 0x34, 0x24)
        /** What the freeze frame is asked for (when the unit kept it). */
        private val FREEZE = listOf(0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10,
            0x11, 0x1F, 0x2F, 0x33, 0x42, 0x43, 0x44, 0x45, 0x46, 0x49, 0x5C, 0x5E)

        /** Two DTC bytes as text: the top two bits are the letter (P, C, B, U). */
        fun dtc(hi: Int, lo: Int): String = "PCBU"[hi shr 6] + "%X%X%02X".format((hi shr 4) and 3, hi and 0xF, lo)

        /** Printable characters only (the padding zeros and spaces of mode 09 dropped at the ends). */
        fun ascii(b: ByteArray): String = b.map { (it.toInt() and 0xFF).toChar() }
            .joinToString("") { if (it in ' '..'~') it.toString() else " " }.trim().replace(Regex(" {2,}"), " ")

        /** A VIN out of mode 09 PID 02 data: the last 17 letters and digits (the K-line answer starts with three zeros). */
        fun vinOf(d: ByteArray): String? {
            val s = d.map { (it.toInt() and 0xFF).toChar() }.filter { it.isLetterOrDigit() && it.code < 128 }.joinToString("")
            return s.takeLast(17).takeIf { it.length == 17 }?.uppercase()
        }
    }
}
