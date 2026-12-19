package kg.forester.sg.ssm

/**
 * Standard OBD-II (SAE J1979), the fallback when the ECU does not answer Subaru's SSM: any car since the
 * 2000s speaks it, but it only has the basic parameters (no knock, no boost control, no transmission).
 */
interface ObdLink {
    val name: String
    /** CAN: up to 6 PIDs per mode 01 request, and DTC answers carry a count byte. */
    val isCan: Boolean
    /** Sends [req] (e.g. 01 0C) and returns the answer frames, each starting with the response code (41 0C …). */
    fun request(req: ByteArray): List<ByteArray>?
    /**
     * CAN 11-bit only: [req] to the unit at [tx], its answer from [rx] (manufacturer PIDs, mode 21/22, of another
     * unit than the engine). Null where the adapter can't or nobody answered.
     */
    fun requestTo(tx: Int, rx: Int, req: ByteArray): ByteArray? = null
    /** The voltage on the adapter's own supply pin (OBD pin 16, the battery), volts; null where the adapter can't tell. */
    fun adapterVolts(): Float? = null
    fun close()
}

/** OBD through an ELM327 with automatic protocol search: CAN, KWP2000 or ISO 9141, whatever the car has. */
class ElmObd(private val elm: Elm327) : ObdLink {
    private var protocol = ""
    override val name get() = "ELM327, OBD-II" + (PROTOCOLS[protocol]?.let { " ($it)" } ?: "")
    override val isCan get() = protocol in setOf("6", "7", "8", "9")

    /**
     * Resets what the SSM transports set and lets the ELM find the car's protocol. A full reset (ATZ), not ATD: the SSM
     * K-line transport left ISO 9141 at 4800 baud (ATIB48), the init bypassed (ATBI) and Subaru's header, and a clone that
     * keeps any of it after ATD never wakes a Toyota's ISO 9141 / KWP unit (5-baud init at 10400 baud). The first request
     * waits for the whole search (the slow inits take 5-7 s each, the ELM tries them in turn), and is asked once more
     * after a bus init that failed or a search that found nothing (see [firstAnswer]).
     */
    fun open(): Boolean {
        runCatching { elm.cmd("ATZ", 4000) }.onFailure { elm.cmd("ATD") }
        // the reset's echo and timeout back to what Elm327.open set (the SSM session after a failed try needs them too)
        elm.cmd("ATE0"); elm.cmd("ATL0"); elm.cmd("ATS0"); elm.cmd("ATH0")
        elm.cmd("ATAT1"); elm.cmd("ATST FF"); elm.cmd("ATSP0")
        for (attempt in 1..2) {
            val r = runCatching { elm.cmd("0100", SEARCH_MS) }.getOrNull()
            when (firstAnswer(r)) {
                First.OK -> {
                    protocol = runCatching { elm.cmd("ATDPN") }.getOrDefault("").trim().removePrefix("A")
                    SsmTrace.log("OBD protocol $protocol")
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

    /** The header [requestTo] set: the next plain request goes back to the functional 7DF. */
    private var header = -1

    /** The socket broke (a Bluetooth "Broken pipe"): every request after it fails at once, nothing is written. */
    @Volatile private var dead: java.io.IOException? = null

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

    override fun request(req: ByteArray): List<ByteArray>? {
        if (header >= 0) {
            cmd("ATSH7DF", 2500); cmd("ATAR", 2500)
            header = -1
        }
        val r = cmd(Elm327.hex(req), 4000) ?: return null
        if (Elm327.isError(r)) return null
        return frames(r)?.filter { it.isNotEmpty() && it[0] == (req[0] + 0x40).toByte() }?.ifEmpty { null }
    }

    override fun requestTo(tx: Int, rx: Int, req: ByteArray): ByteArray? {
        if (protocol != "6" && protocol != "8") return null
        if (header != tx) {
            cmd("ATSH%03X".format(tx), 2500) ?: return null
            cmd("ATCRA%03X".format(rx), 2500) ?: return null
            header = tx
        }
        val r = cmd(Elm327.hex(req), 3000) ?: return null
        if (Elm327.isError(r)) return null
        return frames(r)?.firstOrNull { it.isNotEmpty() && it[0] == (req[0] + 0x40).toByte() }
    }

    /** ATRV: the ELM's own reading of pin 16, for a car without PID 42 (an old ISO 9141 one). */
    override fun adapterVolts(): Float? = cmd("ATRV", 1500)?.let { parseVolts(it) }

    private fun frames(r: String): List<ByteArray>? = Companion.frames(r)

    override fun close() {}

    /** What the first request (0100) brought: the car's answer, nothing worth a second try, or a reason to try again. */
    enum class First { OK, AGAIN, TIMEOUT }

    companion object {
        /** The first request's wait: the ELM's automatic search through every protocol, the slow inits included. */
        const val SEARCH_MS = 20_000L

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

        /**
         * The answer lines as frames. CAN multi-frame (ATCAF1) is a length line (1–3 hex digits), then "0:…", "1:…";
         * another unit's single frame may come before it or after it (the gearbox answers a functional 7DF too), and
         * two long answers each have their own length line. Taken one by one: the old way read the first line as the
         * length, and a 41 0D 00 of the gearbox in front made the whole answer null.
         */
        fun frames(r: String): List<ByteArray>? {
            val lines = r.split('\r', '\n').map { it.trim().replace(" ", "") }
                .filter { it.isNotEmpty() && !it.startsWith("SEARCHING", true) }
            val out = ArrayList<ByteArray>()
            var i = 0
            while (i < lines.size) {
                val l = lines[i]
                if (segment(l) != null) { i++; continue } // a segment without its length line: not to be guessed at
                val len = l.takeIf { it.length <= 3 }?.toIntOrNull(16)
                if (len != null && lines.getOrNull(i + 1)?.let { segment(it) } == 0) {
                    val data = StringBuilder()
                    var j = i + 1
                    var n = 0
                    // "0:" to "F:" and round again: a segment out of turn belongs to another answer
                    while (j < lines.size && segment(lines[j]) == n % 16) { data.append(lines[j].substringAfter(':')); n++; j++ }
                    val b = Elm327.bytes(data.toString())
                    if (b.size >= len) out += b.copyOf(len)
                    i = j
                    continue
                }
                out += Elm327.bytes(l)
                i++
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
    /** The PIDs answered in the poll under way. */
    private val answered = HashSet<Int>()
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
    private var slowIdx = 0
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
        return out.isNotEmpty()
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
     * One poll: the fast parameters every time, one of the slow ones in turn, the ticked extras every time or (the
     * slow ones) every [SLOW_EVERY]th. Null when the ECU went silent. On the K-line every PID is a request of its own
     * (~250 ms on an ISO 9141 car), so the bank 1 short trim goes every other time there too.
     */
    fun poll(now: Long): EcuSnapshot? {
        val c = cycle++
        val fast = fastPids(supported).filter { multi || it != 0x06 || c % 2 == 0 }
        val slow = SLOW.filter { it in supported }
        val extra = ObdPids.EXTRA.filter { it.id in watched && it.pid in supported }.map { it.pid }.distinct()
        val ask = (fast + listOfNotNull(slow.getOrNull(slowIdx++ % slow.size.coerceAtLeast(1))) + extraDue(extra, c)).distinct()
        answered.clear()
        var got = 0
        if (multi) {
            for (group in ask.chunked(6)) got += readMany(group)
            // an ECU that only takes one PID per request answers a single one; one silent altogether (cranking, a
            // dropout) answers neither, and keeps the six at a time: it fell back for good at the first silent poll
            if (got == 0 && ask.isNotEmpty()) {
                got = readMany(listOf(ask.first()))
                if (got == 0) return null
                multi = false
                for (pid in ask.drop(1)) got += readMany(listOf(pid))
            }
        } else for (pid in ask) got += readMany(listOf(pid))
        if (got == 0) return null
        expire(ask)
        readAdapterVolts(now)
        return decode(now)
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

    /** ATRV every [ADAPTER_V_MS] when the car has no PID 42; given up after three answers that weren't a voltage. */
    private fun readAdapterVolts(now: Long) {
        if (0x42 in supported || adapterVFails >= 3 || (adapterVMs != 0L && now - adapterVMs in 0 until ADAPTER_V_MS)) return
        adapterVMs = now
        val v = link.adapterVolts()
        if (v != null) { adapterV = v; adapterVFails = 0 } else { adapterVFails++; if (adapterVFails >= 3) adapterV = null }
    }

    private fun readMany(pids: List<Int>): Int {
        val frames = link.request(byteArrayOf(0x01) + pids.map { it.toByte() }) ?: return 0
        var n = 0
        for (f in frames) {
            var i = 1
            while (i < f.size) {
                val pid = f[i].toInt() and 0xFF
                val len = ObdPids.LEN[pid] ?: break
                if (i + 1 + len > f.size) break
                values[pid] = f.copyOfRange(i + 1, i + 1 + len)
                answered += pid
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

    /** Stored (mode 03) and pending (mode 07) trouble codes; null when the ECU did not answer. */
    fun readDtcs(): Pair<List<String>, List<String>>? {
        val stored = codes(0x03) ?: return null
        return stored to (codes(0x07) ?: emptyList())
    }

    private fun codes(mode: Int): List<String>? {
        val frames = link.request(byteArrayOf(mode.toByte())) ?: return null
        val out = ArrayList<String>()
        for (f in frames) {
            // CAN: 43 <count> <pairs>; K-line/KWP: 43 <3 pairs, padded with 00 00> per frame
            val start = if (link.isCan) 2 else 1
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
        /** One per cycle in turn. */
        private val SLOW = listOf(0x05, 0x0F, 0x42, 0x33, 0x07, 0x2F, 0x49, 0x34, 0x24, 0x04)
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
