package kg.forester.sg.ssm

import com.hoho.android.usbserial.driver.FtdiSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import java.io.IOException

/**
 * SSM1 — the pre-1999 Subaru diagnostics protocol (16-bit JECS ECUs on an L-series/XT, SVX, early Legacy Turbo,
 * EJ18/EJ20G/EJ22 SF/GC/GF, …). 1953 baud 8E1 (even parity, as FreeSSM's SerialPassThroughDiagInterface sets it; SSM2
 * is 4800 8N1), on the OBD socket's vendor pins 12 and 13 as a 5 V UART with separate lines. Not framed: one request
 * on the wire picks an address, then the ECU streams `<addr hi> <addr lo> <data>` over and over until stopped.
 * Addresses are swapped one at a time.
 *
 * ELM327 adapters cannot do 1953 baud, OpenPort 2.0 would need its own baud override: this client is for a plain
 * FTDI/CH340/CP210x serial cable.
 *
 * One reader per port: usb-serial's read with no timeout parks a single UsbRequest of the port in requestWait(), and on
 * an FTDI it does not even come back between the chip's 16 ms status packets, so a reader told to stop goes on reading
 * until a real byte comes. A second reader started next to it made every SSM1 probe of 1.0-beta14 fail at once with
 * «Waiting for USB request failed» (Kit22Rus, FT232R, 2026-11-22). So a port that already has a reader (the SSM2
 * transport's) lends it ([feed]); without one the client takes the port's one reader ([PortReader]).
 *
 * Sources: FreeSSM (GPL, https://github.com/Comer352L/FreeSSM) src/SSMP1*.cpp and SerialPassThroughDiagInterface.cpp.
 * All timings and the GET_ID acceptance rules are from that reference.
 */
class SsmP1Client(private val port: UsbSerialPort, private val feed: Feed? = null) {

    /** A reader already running on the port, lent to this client: what it reads goes to the sink while one is set. */
    interface Feed {
        fun lend(sink: ((ByteArray) -> Unit)?)
        /** The lent reader's failure, if it has stopped on one. */
        val readError: Exception?
    }

    private val inbox = java.io.ByteArrayOutputStream()
    private val lock = Object()
    @Volatile private var reading: PortReader.Attachment? = null
    @Volatile private var ioError: Exception? = null
    /** The address the ECU was last asked to stream (its echo in a stream is no ROM id), -1 before any. */
    private var streamedAddr = -1
    /** The address whose blocks were really seen since the last request, or -1: after a read that failed nobody knows what the unit streams. */
    private var seenAddr = -1

    /**
     * Whether [readByte] looks for the new address's blocks at once, with no pause after the request. Reads that fail so
     * ([QUICK_MISSES] within [QUICK_GOOD] good ones) bring the pause back for good: some unit may want its requests
     * further apart. The read after a failed one waits the pause out in any case.
     */
    @Volatile var quick = true
        private set
    private var quickMisses = 0
    private var quickGood = 0

    /** Writes the trace lines; the tests catch them here. */
    var trace: (String) -> Unit = { SsmTrace.log(it) }

    private fun onData(data: ByteArray) { synchronized(lock) { inbox.write(data) } }

    fun open(dtr: Boolean = true, rts: Boolean = true) {
        try {
            port.setParameters(BAUD, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_EVEN)
        } catch (e: Exception) {
            throw IOException("SSM1: кабель не берёт скорость 1953 бод", e)
        }
        // a unit known from before is opened here at once, with no SSM2 transport before it to set this: 16 ms of the chip's
        // own on every read
        (port as? FtdiSerialDriver.FtdiSerialPort)?.let { runCatching { it.latencyTimer = KLineTransport.FTDI_LATENCY_MS } }
        runCatching { port.dtr = dtr }
        runCatching { port.rts = rts }
        if (feed != null) { feed.lend(::onData); return }
        reading = PortReader.of(port).attach(::onData) { ioError = it }
    }

    fun close() {
        if (feed != null) { feed.lend(null); return }
        reading?.detach()
        reading = null
    }

    private fun clear() { synchronized(lock) { inbox.reset() } }

    private fun snapshot(): ByteArray = synchronized(lock) { inbox.toByteArray() }

    private fun send(bytes: ByteArray) {
        seenAddr = -1
        (feed?.readError ?: ioError)?.let { throw IOException(it) }
        port.write(bytes, 1000)
        // the write returns once USB has the bytes; at 1953 baud they take 5.6 ms each on the line (11 bits with the
        // parity), and FreeSSM counts its pauses from their end
        Thread.sleep(txMs(bytes.size))
    }

    /** Sends GET_ID (0x00) + address + extralen. */
    private fun sendGetId(addr: Int, extralen: Int) =
        send(byteArrayOf(CMD_GET_ID.toByte(), ((addr shr 8) and 0xFF).toByte(), (addr and 0xFF).toByte(), extralen.toByte()))

    private fun sendStopTalking() =
        send(byteArrayOf(CMD_STOP_READING.toByte(), 0, 0, 0))

    /** Sends READ_ENGINE/… (3-byte command for AirCon/4WS, 4-byte for the others, padded to 4 with 0x00). */
    private fun sendReadAddress(cmd: Int, addr: Int) {
        val three = cmd == CMD_READ_AIRCON || cmd == CMD_READ_4WS
        send(if (three) byteArrayOf(cmd.toByte(), ((addr shr 8) and 0xFF).toByte(), (addr and 0xFF).toByte())
             else byteArrayOf(cmd.toByte(), ((addr shr 8) and 0xFF).toByte(), (addr and 0xFF).toByte(), 0))
        streamedAddr = addr
    }

    /**
     * The unit's 3-byte ROM id, or null. Two flavours, as FreeSSM's getID takes them:
     * - `7x yy zz` (the 1987–96 units): the id streams over and over, a repeat confirms it;
     * - `Ax 01 zz` / `Ax 10 zz` (the 1997–98 JECS units: A30113 on the GC8 STi and Impreza GT, A30117 on the Forester):
     *   the id comes once, followed by data, so two queries that give the same three bytes confirm it.
     * The query is the one the Select Monitor sends (00 46 48 49, after a read to start the stream; confirmed on a
     * GC8 by P1kachu/ssm1-gc8), then FreeSSM's (00 00 00 00) for a unit that ignores that one.
     *
     * [verbose]: every step's bytes go to the trace (what the line carried before any request, the answer to the read,
     * to each query), so one log shows whether anything talks at 1953 baud on these pins at all.
     */
    fun getId(verbose: Boolean = false): ByteArray? {
        if (verbose) {
            clear()
            Thread.sleep(T_LISTEN_MS)
            trace("SSM1 line before any request (${T_LISTEN_MS} ms): ${heard(snapshot())}")
        }
        for ((addr, extra) in listOf(0x4648 to 0x49, 0x0000 to 0x00)) {
            val a = queryId(addr, extra, verbose) ?: continue
            if (a[0].toInt() and 0xF0 == 0x70) return a // already confirmed by its repeat
            val b = queryId(addr, extra, verbose) ?: continue
            if (a.contentEquals(b)) return a
            if (verbose) trace("SSM1 id not confirmed: ${a.toHex()} then ${b.toHex()}")
        }
        return null
    }

    private fun queryId(addr: Int, extra: Int, verbose: Boolean): ByteArray? {
        sendStopTalking()
        Thread.sleep(T_IC_WAIT_MS)
        clear()
        sendReadAddress(CMD_READ_ENGINE, 0x0000)
        if (verbose) {
            // the unit's stream of address 0000 (`00 00 dd` over and over) shows an SSM1 unit even if it ignores GET_ID
            Thread.sleep(T_STREAM_LOOK_MS)
            val s = snapshot()
            trace("SSM1 78 00 00 00 → ${heard(s)}" + if (streams(s, 0x0000)) ", the unit streams address 0000" else "")
        } else Thread.sleep(T_IC_WAIT_MS)
        clear()
        sendGetId(addr, extra)
        val deadline = System.currentTimeMillis() + T_ID_TOTAL_MS
        var found: ByteArray? = null
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            val r = extractId(snapshot(), streamedAddr) ?: continue
            if (r.second) { found = r.first; break }
            found = r.first
        }
        if (verbose) trace("SSM1 00 %02X %02X %02X → ${heard(snapshot())}".format((addr shr 8) and 0xFF, addr and 0xFF, extra) +
            (found?.let { ", id ${it.toHex()}" } ?: ""))
        return found
    }

    /**
     * Reads one memory byte at [addr] by switching the ECU's stream to that address and taking its 3-byte blocks
     * `<hb> <lb> <data>` (see [value]). Returns null on a switch timeout.
     *
     * [cmd] is one of CMD_READ_ENGINE / CMD_READ_TRANSMISSION / ...; the engine ECU is the usual one.
     * This changes the ECU's streaming address, so to read many values call it in a round-robin over them.
     */
    fun readByte(addr: Int, cmd: Int = CMD_READ_ENGINE, timeoutMs: Long = T_READ_TIMEOUT_MS): Int? {
        val old = seenAddr
        sendReadAddress(cmd, addr)
        // the old address's last blocks can't pass for the new one's, so there is nothing to wait out (40 ms of some 125)
        val now = quick && cmd == CMD_READ_ENGINE && old >= 0 && !mixable(old, addr)
        if (!now) Thread.sleep(T_IC_WAIT_MS)
        clear()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(T_LOOK_MS)
            value(snapshot(), addr)?.let { seenAddr = addr; if (now) quickRead(true); return it }
        }
        if (now) quickRead(false)
        return null
    }

    private fun quickRead(good: Boolean) {
        if (good) { if (++quickGood >= QUICK_GOOD) { quickGood = 0; quickMisses = 0 }; return }
        if (++quickMisses < QUICK_MISSES) return
        quick = false
        trace("SSM1: reads with no pause after the request fail, the pause is back")
    }

    /** Sends STOP_READING (0x12). The ECU stops streaming after the current message. */
    fun stop() { runCatching { sendStopTalking() } }

    companion object {
        /**
         * FreeSSM's acceptance, from the front of [buf] (at most MAX_BYTES_DROPPED stray bytes skipped): a `7x` head
         * whose three bytes repeat (true: confirmed), or an `Ax 01|10` head (false: one sighting, the caller asks again).
         * [streamed]: the address the unit streamed last; its own blocks (`dd hi lo` read from the middle, a data byte
         * of 7x) repeat as well and are no id.
         *
         * C-04: FreeSSM's definitions also list `F8 14 xx` (1989 L series and XT), which that head can never match: taken
         * here like a `7x` one, only when its three bytes repeat (how those units answer is UNVERIFIED: no log has one).
         * Its `BE 00 00` (1987 L series) is no id at all: FreeSSM marks it «no real RomID, depends on SSM protocol
         * (SSM0pre88)», a protocol this client doesn't speak, so it stays unmatched.
         */
        internal fun extractId(buf: ByteArray, streamed: Int = -1): Pair<ByteArray, Boolean>? {
            for (i in 0 until minOf(buf.size, MAX_BYTES_DROPPED + 1)) {
                val h = buf[i].toInt() and 0xF0
                if ((h == 0x70 || (buf[i].toInt() and 0xFF) == 0xF8) && buf.size - i >= 6) {
                    val id = buf.copyOfRange(i, i + 3)
                    if (streamed >= 0 && (id[1].toInt() and 0xFF) == (streamed shr 8) and 0xFF && (id[2].toInt() and 0xFF) == streamed and 0xFF) continue
                    for (j in i + 3..buf.size - 3) if (buf[j] == id[0] && buf[j + 1] == id[1] && buf[j + 2] == id[2]) return id to true
                } else if (h == 0xA0 && buf.size - i >= 3 && (buf[i + 1].toInt() == 0x01 || buf[i + 1].toInt() == 0x10)) {
                    return buf.copyOfRange(i, i + 3) to false
                }
            }
            return null
        }

        /**
         * The data byte of [addr] out of a stream: `hi lo dd` twice in a row with the same `dd`, or the middle value of
         * three blocks in a row (revs on the move have another byte in every block, and the read timed out; one byte
         * spoiled on the way isn't the middle one). Null: neither yet.
         */
        internal fun value(b: ByteArray, addr: Int): Int? {
            val hb = ((addr shr 8) and 0xFF).toByte()
            val lb = (addr and 0xFF).toByte()
            for (k in 0..b.size - 6) {
                if (b[k] == hb && b[k + 1] == lb && b[k + 3] == hb && b[k + 4] == lb && b[k + 2] == b[k + 5]) {
                    return b[k + 2].toInt() and 0xFF
                }
            }
            for (k in 0..b.size - 9) {
                if ((0..2).all { b[k + 3 * it] == hb && b[k + 3 * it + 1] == lb }) return (0..2).map { b[k + 3 * it + 2].toInt() and 0xFF }.sorted()[1]
            }
            return null
        }

        /**
         * Blocks of the address [old] read from the middle could look like blocks of [addr]: `lo dd hi` as `hi lo dd`
         * when the old low byte is the new high one, `dd hi lo` when the old high byte is the new low one.
         */
        internal fun mixable(old: Int, addr: Int): Boolean =
            (old and 0xFF) == (addr shr 8) and 0xFF || (old shr 8) and 0xFF == addr and 0xFF

        /**
         * The unit streams [addr]: its `hi lo` comes back every third byte, at least three times. Not a run of zeros alone:
         * that is what a line held low (a break) or a floating input gives, and it would pass for address 0000.
         */
        internal fun streams(b: ByteArray, addr: Int): Boolean {
            if (b.all { it.toInt() == 0 }) return false
            val hb = ((addr shr 8) and 0xFF).toByte()
            val lb = (addr and 0xFF).toByte()
            for (k in 0..b.size - 8) if (b[k] == hb && b[k + 1] == lb && b[k + 3] == hb && b[k + 4] == lb && b[k + 6] == hb && b[k + 7] == lb) return true
            return false
        }

        /** "12 bytes: 00 00 3C 00 00 3C …" for the trace (at most [HEARD_MAX] of them shown). */
        internal fun heard(b: ByteArray): String =
            if (b.isEmpty()) "nothing" else "${b.size} bytes: " + b.copyOf(minOf(b.size, HEARD_MAX)).toHex(" ") +
                (if (b.size > HEARD_MAX) " …" else "") + if (b.size > 1 && b.all { it.toInt() == 0 }) " (zeros only: a line held low or floating?)" else ""

        /** How long [n] bytes take on the line at 1953 baud 8E1 (11 bits each), rounded up. */
        internal fun txMs(n: Int): Long = (n * 11 * 1000 + BAUD - 1L) / BAUD

        const val BAUD = 1953

        // Command bytes (FreeSSM src/SSMP1base.h)
        const val CMD_GET_ID = 0x00
        const val CMD_STOP_READING = 0x12
        const val CMD_READ_ENGINE = 0x78
        const val CMD_READ_TRANSMISSION = 0x45
        const val CMD_READ_CRUISECONTROL = 0xCC
        const val CMD_READ_AIRCON = 0x89
        const val CMD_READ_AIRCON2 = 0xAC
        const val CMD_READ_4WS = 0x92
        const val CMD_READ_ABS = 0xAB
        const val CMD_READ_AIRSUSP = 0x66
        const val CMD_READ_POWERSTEERING = 0x95
        const val CMD_WRITE = 0xAA

        // Timings (FreeSSM src/SSMP1base.h and procedures)
        const val T_IC_WAIT_MS = 40L
        const val T_ID_RECSTART_MAX_MS = 300L
        /** How often [readByte] looks at what has come: a block takes 17 ms on the line. */
        const val T_LOOK_MS = 8L
        const val QUICK_MISSES = 3
        const val QUICK_GOOD = 20
        /** Total time for GET_ID: FreeSSM uses (T_ID_RECSTART_MAX + 1000*3*8/1953)*2 ≈ 630 ms. */
        const val T_ID_TOTAL_MS = 700L
        /** Max stray bytes to drop while waiting for the ID head byte. */
        const val MAX_BYTES_DROPPED = 15
        /** A single memory byte: 1953 baud, 3 bytes per block ≈ 59/s, so 500 ms catches several. */
        const val T_READ_TIMEOUT_MS = 500L
        /** [getId] verbose: the quiet line listened to first, and the stream of address 0000 looked at (FreeSSM's T_RECDATA_CHANGE_MAX is 150). */
        const val T_LISTEN_MS = 250L
        const val T_STREAM_LOOK_MS = 200L
        const val HEARD_MAX = 24
    }
}
