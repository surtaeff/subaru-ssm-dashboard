package kg.forester.sg.ssm

import com.hoho.android.usbserial.driver.UsbSerialPort
import java.io.IOException

data class EcuInit(
    val ssmId: String,
    val romId: String,
    val capabilities: ByteArray,
) {
    fun supports(ecuByteIndex: Int, ecuBit: Int): Boolean {
        val i = ecuByteIndex - 8
        if (i < 0 || i >= capabilities.size) return false
        return (capabilities[i].toInt() shr ecuBit) and 1 == 1
    }
}

/**
 * Carries one SSM command to a control unit and returns its answer (starting with the response code,
 * e.g. E8 for A8). The SSM commands are the same on K-line and CAN, only the framing differs.
 */
interface SsmTransport {
    /** Shown in the status line, e.g. "KKL, K-Line". */
    val name: String
    /** CAN units answer the init with 0xAA/0xEA instead of 0xBF/0xFF. */
    val isCan: Boolean
    /**
     * Another tester (a laptop on a second cable on the same K-line) is talking to the ECU: we must not, or the
     * requests collide. Meanwhile [sniffed] gives what the ECU answered it.
     */
    val passive: Boolean get() = false
    /** The latest values the ECU sent the other tester for any of [addrs], at most [maxAgeMs] old: (addresses, bytes). */
    fun sniffed(addrs: IntArray, maxAgeMs: Long): Pair<IntArray, ByteArray>? = null
    /** Addresses per read request (an ELM327 fits only one into its single frame). */
    val maxReadAddrs: Int get() = 64
    /**
     * States of the cable's control lines worth trying when the ECU stays silent: KKL cables with a chip
     * inside (VAG K+CAN Commander and the like) only pass the K-line through with DTR/RTS set their way.
     */
    val lineModes: Int get() = 1
    fun setLineMode(i: Int) {}
    fun exchange(dest: Int, body: ByteArray): ByteArray?
    fun close()
}

/**
 * K-line SSM2 framing: 80 <dest> F0 <len> <body> <checksum>, the answer comes back as 80 F0 <dest> …
 *
 * Every byte on the line is also read as a stream of frames, so a second tester on the same K-line (a laptop with its
 * own cable, for diagnostics) shows up: its requests are not ours. Then we fall silent ([passive]) and keep the
 * values the ECU sends it ([sniffed]); when it has been quiet for a few seconds we ask again ourselves.
 */
abstract class KLineTransport : SsmTransport {
    private val inbox = java.io.ByteArrayOutputStream()
    private val lock = Object()
    /** The engine unit's address on this line, see [EngineAddr]. Whoever asks says [SsmClient.ECU], whatever it is. */
    @Volatile var engine = SsmClient.ECU
    private fun wire(dest: Int) = if (dest == SsmClient.ECU) engine else dest
    @Volatile protected var ioError: Exception? = null
    override val isCan = false

    protected abstract fun writeRaw(packet: ByteArray)

    /** The serial chip's break: the K-line held low for [ms]; false when this cable cannot. */
    protected open fun breakLine(ms: Long): Boolean = false

    /**
     * Holds the K-line low for [ms] (see [breakLine]); false when this cable cannot, or the line is another device's
     * ([listenOnly]). Whatever was half heard before goes: after the break a Legacy BP log had our own init parsed
     * late, behind a half frame, and taken for another tester's request (quiet mode, then one more reconnect).
     */
    fun holdLineLow(ms: Long): Boolean {
        if (listenOnly || !breakLine(ms)) return false
        // the chip's last bytes of the break come a USB packet or two later
        Thread.sleep(BREAK_SETTLE_MS)
        synchronized(lock) { inbox.reset(); stream.reset(); sent.clear() }
        // held low for an ECU silent to our echoed requests: one that goes mute so
        longGapOn()
        return true
    }

    /**
     * Another device owns the K-line (a Blitz gauge on an OBD splitter, a laptop): nothing at all is sent, no init,
     * no stop, no break. The values are only what that device asks for (see [sniffed]).
     */
    @Volatile var listenOnly = false

    /**
     * Plain cables: this much quiet line before each request. A Legacy BP went mute (until the line was held low) on
     * requests sent 2-8 ms after the last answer, most after the transmission's; ISO 14230 asks 55 ms (P3min), but
     * that everywhere cost every KKL car a sixth of its poll rate. So [longGapMs] only after another unit's answer, and
     * on every request once this ECU has gone mute ([longGap]).
     */
    protected open val requestGapMs: Long get() = 0L

    /** «Щадящий обмен»: the line is left quiet at least this long before every request; 0: as usual. */
    @Volatile var sparseGapMs = 0L
    protected open val longGapMs: Long get() = 0L

    /** This ECU has gone mute on our requests (see [ecuMute], [holdLineLow]): [longGapMs] before each one from now on. */
    @Volatile var longGap = false

    private fun longGapOn() {
        if (longGap || longGapMs <= 0) return
        longGap = true
        SsmTrace.log("K-line: the ECU went mute, $longGapMs ms of quiet line before each request from now on")
    }

    /** The unit whose answer the line carried last (0 before any). */
    @Volatile private var lastFrom = 0

    // ---- the line as a whole
    private val stream = java.io.ByteArrayOutputStream()
    /**
     * Our latest requests (under [lock]): an echo of any of them is ours, any other request is someone else's. Not only
     * the last one: a frame parsed late (behind a garbled half) comes when the next request is already on its way.
     */
    private val sent = ArrayDeque<Pair<ByteArray, Long>>()
    @Volatile private var lastForeignMs = 0L
    /** When requests not ours were heard lately (under [lock]): one alone is not yet another tester (see [foreignAgain]). */
    private val foreignTimes = ArrayDeque<Long>()
    /** What the other tester asked last, per unit: the addresses whose values come back in that order. */
    private val pending = HashMap<Int, IntArray>()
    /** ECU memory as the other tester's answers showed it: address → (value, when). */
    private val seen = java.util.concurrent.ConcurrentHashMap<Int, Pair<Byte, Long>>()
    /** The ECU's init answer to the other tester (its ROM ID), if it asked. */
    @Volatile var sniffedInit: ByteArray? = null
        private set
    /** The ECU answering one request over and over by itself (see [startStream]): each answer's body goes here. */
    @Volatile private var streamSink: ((ByteArray) -> Unit)? = null
    @Volatile private var lastRxMs = 0L
    @Volatile private var lastTxMs = 0L
    /** Whole frames from the engine unit so far: [stopStream] goes right after one. */
    @Volatile private var ecuFrames = 0

    /** The ECU is sending its answers by itself; any other request stops that (see [exchange]). */
    val streaming: Boolean get() = streamSink != null

    override val passive: Boolean get() = listenOnly || System.currentTimeMillis() - lastForeignMs < QUIET_MS

    override fun sniffed(addrs: IntArray, maxAgeMs: Long): Pair<IntArray, ByteArray>? {
        val now = System.currentTimeMillis()
        val got = addrs.filter { a -> seen[a]?.let { now - it.second <= maxAgeMs } == true }
        if (got.isEmpty()) return null
        return got.toIntArray() to ByteArray(got.size) { seen.getValue(got[it]).first }
    }

    /** Bytes received from the line (with or without the echo of our own request). */
    protected fun onBytes(data: ByteArray) {
        synchronized(lock) {
            lock.notifyAll() // whoever waits for the answer (see awaitBytes) looks at it now, not at the end of a sleep
            lastRxMs = System.currentTimeMillis()
            // the cable hears the line, whatever these bytes are (see echoGone)
            if (data.isNotEmpty()) unheard = 0
            // while the ECU streams nobody waits in [exchange]: the answers would only pile up
            if (streamSink == null) {
                inbox.write(data); inboxMs = lastRxMs
                // a chip that is no cable (a head unit's own, see SsmTrace.hexHead) can pour bytes in without end: each
                // wait copied the whole inbox every 15 ms, a megabyte of zeros made a 2 s wait last 12 s
                if (inbox.size() > INBOX_MAX) {
                    val b = inbox.toByteArray()
                    inbox.reset(); inbox.write(b, b.size - INBOX_KEEP, INBOX_KEEP)
                }
            }
            stream.write(data)
            scan()
        }
    }

    /** Whole frames out of [stream]: a request of another tester marks the line busy, the ECU's answer to it is kept. */
    private fun scan() {
        val b = stream.toByteArray()
        var i = 0
        while (true) {
            while (i < b.size && b[i] != 0x80.toByte()) i++
            if (b.size - i < 4) break
            // a real header has a unit on one end: a stray 0x80 (a collision, the break) with a made-up length held
            // up every frame behind it, our own echoes then parsed late
            if (!plausible(b[i + 1].toInt() and 0xFF, b[i + 2].toInt() and 0xFF)) { i++; continue }
            val total = 5 + (b[i + 3].toInt() and 0xFF)
            if (b.size - i < total) break
            if (checksum(b.copyOfRange(i, i + total), total - 1) != b[i + total - 1]) { i++; continue }
            frame(b.copyOfRange(i, i + total))
            i += total
        }
        stream.reset()
        // keep at most one frame's worth of an unfinished tail
        if (i < b.size) stream.write(b, i, minOf(b.size - i, 300))
    }

    private fun isUnit(a: Int) = a == SsmClient.ECU || a == SsmClient.TCU || a == engine

    private fun plausible(dst: Int, src: Int) = dst != src && (isUnit(dst) || isUnit(src))

    private fun frame(f: ByteArray) {
        val dst = f[1].toInt() and 0xFF
        val src = f[2].toInt() and 0xFF
        val body = f.copyOfRange(4, f.size - 1)
        if (body.isEmpty()) return
        val now = System.currentTimeMillis()
        // a request to a unit from any tester address, not only F0 (another device may use its own)
        if (isUnit(dst) && !isUnit(src)) {
            val k = sent.indexOfFirst { it.first.contentEquals(f) && now - it.second < SENT_MAX_AGE_MS }
            if (k >= 0) { // our own echo; the ones before it never came back whole
                repeat(k + 1) { sent.removeFirst() }
                if (dst == engine) { ecuEchoes++; unechoed = 0; echoSeen = true }
                return
            }
            // the very bytes of a request of ours lately, on this connection or the one before: our own echo, late. A
            // CH340 (NWD unit, 1A86:7523) handed each new open what it still held of the closed connection, a request
            // of ours to a mute ECU 50 ms after the open: quiet mode for nothing a dozen times in one drive
            if (wasOwn(f, now)) {
                if (now - lastLateMs > 30_000) { lastLateMs = now; SsmTrace.log("K-line: our own earlier request heard late, not another tester", f) }
                return
            }
            // a garbled run of bytes whose checksum happens to fit is no read request
            if (!wellFormed(body)) return
            when (body[0].toInt() and 0xFF) {
                // A8 00 aaa aaa …: single addresses
                0xA8 -> pending[dst] = IntArray((body.size - 2) / 3) { k ->
                    ((body[2 + k * 3].toInt() and 0xFF) shl 16) or ((body[3 + k * 3].toInt() and 0xFF) shl 8) or (body[4 + k * 3].toInt() and 0xFF)
                }
                // A0 00 aaa nn: a block of nn + 1 bytes
                0xA0 -> if (body.size >= 6) {
                    val a = ((body[2].toInt() and 0xFF) shl 16) or ((body[3].toInt() and 0xFF) shl 8) or (body[4].toInt() and 0xFF)
                    pending[dst] = IntArray((body[5].toInt() and 0xFF) + 1) { a + it }
                }
                else -> pending.remove(dst)
            }
            if (!foreignAgain(now)) {
                if (now - lastOddMs > 30_000) { lastOddMs = now; SsmTrace.log("K-line: a request not ours, quiet only if more follow", f) }
                return
            }
            lastForeignMs = now
            if (lastForeignMs - lastLoggedMs > 30_000) { lastLoggedMs = lastForeignMs; SsmTrace.log("another tester on the K-line: listening", f) }
            return
        }
        if (isUnit(src) && !isUnit(dst)) { lastFrom = src; unitAnsweredMono = kg.forester.sg.data.Mono.ms() }
        // the engine unit to any tester: us, or the other device at whatever address it has
        if (src == engine && !isUnit(dst)) {
            ecuAnsweredMs = now
            ecuAnsweredMono = kg.forester.sg.data.Mono.ms()
            ecuEchoes = 0
            ecuFrames++
            when (body[0].toInt() and 0xFF) {
                0xFF -> if (passive) sniffedInit = body
                0xE8, 0xE0 -> {
                    if (!passive) { streamSink?.invoke(body); return }
                    // an answer to the other tester, not to us. Its request stays: one with the continuous flag
                    // (A8 01) is answered over and over; a new request of his replaces it
                    val asked = pending[engine] ?: return
                    if (body.size == 1 + asked.size) for (k in asked.indices) seen[asked[k]] = body[1 + k] to now
                }
            }
        }
    }

    private var lastLoggedMs = 0L
    private var lastLateMs = 0L
    private var lastOddMs = 0L

    /**
     * A request not ours at [now] (under [lock]): another tester only once [FOREIGN_CONFIRM] of them have come within
     * [FOREIGN_WINDOW_MS], or while it is already heard. A tester polls on and on, one stray frame is a leftover or a
     * garble. Frames of one burst count once: what a chip kept comes all at once, a tester's requests have the
     * ECU's answers between them.
     */
    private fun foreignAgain(now: Long): Boolean {
        while (foreignTimes.isNotEmpty() && now - foreignTimes.first() > FOREIGN_WINDOW_MS) foreignTimes.removeFirst()
        if (foreignTimes.isEmpty() || now - foreignTimes.last() >= FOREIGN_SPACING_MS) foreignTimes.addLast(now)
        return foreignTimes.size >= FOREIGN_CONFIRM || now - lastForeignMs < QUIET_MS
    }

    /** A read request has its shape: A8 <mode 0/1> and whole 3-byte addresses, A0 its one block. Other commands pass. */
    private fun wellFormed(body: ByteArray): Boolean = when (body[0].toInt() and 0xFF) {
        0xA8 -> body.size >= 5 && (body.size - 2) % 3 == 0 && (body[1].toInt() == 0 || body[1].toInt() == 1)
        0xA0 -> body.size == 6
        else -> true
    }

    /** When the engine unit last sent anything (an answer, a stream frame, the init); 0 before it ever did. */
    @Volatile var ecuAnsweredMs = 0L
        private set
    /** Our own requests to the engine unit heard back off the line since its last answer. */
    @Volatile private var ecuEchoes = 0

    /**
     * The engine unit answered on this line before, and now our requests come back off a live K-line ([ECU_MUTE_ECHOES]
     * of them) with nothing from it for [ECU_MUTE_MS]: the Legacy BP state that only a K-line held low ends (see
     * [holdLineLow]). The ignition turned off looks the same on a cable powered from the socket's pin 16 (battery, not
     * ignition): its own transceiver keeps echoing with the ECU gone (V88XSF67, FTDI). The caller tells them apart
     * (the head unit's ACC off, the ECU coming back after the recovery or not).
     */
    fun ecuMute(now: Long = kg.forester.sg.data.Mono.ms()): Boolean =
        ecuAnsweredMs > 0 && ecuEchoes >= ECU_MUTE_ECHOES && now - ecuAnsweredMono >= ECU_MUTE_MS && unechoed < NO_ECHO_REQUESTS

    /**
     * [ecuAnsweredMs] by the clock that never jumps ([kg.forester.sg.data.Mono]): the mute's 2.5 s and the silence's
     * length are measured by it (NTKFT86J's clock went from 01-01 to 11-30 in the middle of a drive).
     */
    @Volatile private var ecuAnsweredMono = 0L

    /** When any unit of the car last sent anything, by the same clock; 0 before one did. */
    @Volatile private var unitAnsweredMono = 0L

    /** How long the line has been quiet: no answer of any unit, the transmission's too; 0 when none ever came. */
    fun unitsSilentForMs(now: Long = kg.forester.sg.data.Mono.ms()): Long = if (unitAnsweredMono > 0) now - unitAnsweredMono else 0L

    /** How long the engine unit has been silent; 0 when it has never answered on this line. */
    fun ecuSilentForMs(now: Long = kg.forester.sg.data.Mono.ms()): Long = if (ecuAnsweredMs > 0) now - ecuAnsweredMono else 0L

    /** Our requests to the engine unit heard back off the line since it last sent anything: the line is live, it lets them pass. */
    val ignoredRequests: Int get() = ecuEchoes

    /**
     * Our requests to the engine unit sent since one of them last came back off the line. [ecuEchoes] alone kept counting
     * the echoes of before: NTKFT86J and WX55SX7S (CH340) got 0 bytes back for a dozen requests, not even their own, and
     * were still taken for an ECU mute on a live line (the line held low, the long gap switched on, for nothing).
     */
    @Volatile private var unechoed = 0
    /** Our own request has come back off the line on this connection at least once: the cable does echo. */
    @Volatile private var echoSeen = false
    /**
     * Our requests to the engine unit sent since any byte at all last came off the line. Not [unechoed]: DMHB8RKL's CH340
     * lost our request's bytes and gave the ECU's answer whole (48 times in its logs), a cable that hears the line.
     */
    @Volatile private var unheard = 0

    /** The last request to the engine unit came back off the line (the line is live), and the ECU let it pass. */
    fun echoedLately(): Boolean = echoSeen && unechoed == 0 && ecuEchoes >= 1

    /** The same, or a cable that shows no echo at all (an OpenPort 2.0): nothing says the request was not on the line. */
    fun carriedLately(): Boolean = !echoSeen || echoedLately()

    /**
     * A cable that echoed has stopped: [NO_ECHO_REQUESTS] requests running came back with nothing at all, not even a
     * garbled byte or the ECU's answer. Not the ECU: the cable's power (the socket's pin 16) or its USB side. The caller
     * reopens it instead of resetting the K-line.
     */
    fun echoGone(): Boolean = echoSeen && unheard >= NO_ECHO_REQUESTS

    /**
     * A plain cable answers as fast as the line carries it: a read the unit has answered before gets a timeout for its
     * length ([readTimeoutMs]) instead of the 2 s for a first answer. Off for adapters that frame the bytes themselves.
     */
    protected open val quickAnswers: Boolean get() = false
    /**
     * How long the first init waits. An awake unit answers one in at most 323 ms (160 inits in the logs); until beta27 each
     * try waited 2 s, so a car switched on just after one had begun was found that much later. The second try has the 2 s.
     */
    val initWaitMs: Long get() = if (quickAnswers) INIT_QUICK_MS else ANSWER_WAIT_MS
    /** The line quiet for this long after our stop: the stream has ended. */
    protected open val streamQuietMs: Long get() = STREAM_QUIET_MS
    /** Any byte has come off the line since the cable was opened. */
    val heardAny: Boolean get() = lastRxMs > 0
    /** Units that have answered a plain read (A8 00) on this line. */
    private val answeredReads = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Int, Boolean>()) // newKeySet needs API 24
    /** Our own request has come back at the start of the answer before: this cable echoes. */
    @Volatile private var cableEchoes = false

    /**
     * Sends a read request with the continuous flag (A8 01, RomRaider's «fast poll»): the ECU then answers it again
     * and again without waiting to be asked, about three times as often as request and answer in turn. Each answer's
     * body (E8 …) goes to [sink] until [stopStream] or any other request.
     */
    @Synchronized
    fun startStream(dest: Int, body: ByteArray, pace: SendPace = SendPace.USUAL, sink: (ByteArray) -> Unit): Boolean {
        if (passive) return false
        ioError?.let { throw IOException(it) }
        val packet = packet(wire(dest), body)
        // the restart right after the transmission's answer is where a Legacy BP fell silent most
        keepGap(wire(dest))
        if (passive) return false
        synchronized(lock) { inbox.reset() }
        SsmTrace.log(if (pace == SendPace.USUAL) "TX stream" else "TX stream (${pace.told})", packet)
        streamSink = sink
        send(packet, pace)
        kg.forester.sg.service.LampLog.state.streamOn()
        return true
    }

    /**
     * Stops the ECU's stream: any request does it. Then waits for the line to go quiet, so an answer still on its way
     * is not taken for the next request's. The request may collide with an answer on the single wire, so it is sent
     * again while the ECU keeps talking.
     */
    @Synchronized
    fun stopStream(): Boolean {
        if (streamSink == null) return true
        streamSink = null
        kg.forester.sg.service.LampLog.state.streamOff()
        // another tester's request has already stopped it, and ours would garble his
        if (passive) return true
        ioError?.let { throw IOException(it) }
        val stop = packet(engine, byteArrayOf(0xA8.toByte(), 0x00))
        repeat(3) {
            // into the pause after a whole frame: the line is busy nearly all the time (a 33-address frame takes 81 ms
            // at 4800 baud, one comes every 80 ms), and a stop sent at any moment landed inside one every time
            afterFrame(STOP_WAIT_MS)
            // quiet already (a start the ECU let pass, a stream that ended by itself): only the stop's own bytes to wait
            // for, with a gap behind them, or the next start would come on their heels
            val quiet = System.currentTimeMillis() - lastRxMs > streamQuietMs
            // the chip's stop bits stay as they are: setting them takes longer than the pause it has to fall into
            send(stop, null)
            val deadline = tick() + 600
            while (tick() < deadline) {
                val now = System.currentTimeMillis()
                val left = if (quiet) STOP_SENT_MS - (now - lastTxMs) else streamQuietMs - (now - maxOf(lastRxMs, lastTxMs))
                if (left <= 0) {
                    synchronized(lock) { inbox.reset(); stream.reset() }
                    SsmTrace.log("stream stopped")
                    return true
                }
                Thread.sleep(left.coerceIn(1L, STREAM_QUIET_MS))
            }
        }
        synchronized(lock) { inbox.reset() }
        SsmTrace.log("stream: the ECU keeps sending")
        return false
    }

    /**
     * One stop for a process about to die: into the pause after a frame like [stopStream]'s, but with no wait for the
     * silence and without its lock (see EcuLink.stopStreamOnCrash). The stream stays marked as running.
     */
    fun stopUnlocked() {
        if (streamSink == null || passive || ioError != null) return
        afterFrame(CRASH_STOP_WAIT_MS)
        writeRaw(packet(engine, byteArrayOf(0xA8.toByte(), 0x00)))
    }

    /** Waits (at most [maxMs]) for the engine unit to finish a frame; at once when the line is quiet. */
    private fun afterFrame(maxMs: Long) {
        val n = ecuFrames
        val until = System.currentTimeMillis() + maxMs
        while (ecuFrames == n) {
            val now = System.currentTimeMillis()
            if (now >= until || now - lastRxMs > streamQuietMs) return
            Thread.sleep(1)
        }
    }

    /**
     * Quiet since the last byte either way before a request to [dest]: [requestGapMs], or [longGapMs] after another
     * unit's answer (0x18 → 0x10 and back) or for an ECU that has gone mute. At most [GAP_WAIT_MAX_MS] when the line
     * keeps talking.
     */
    private fun keepGap(dest: Int) {
        val gap = if (longGap || (lastFrom != 0 && lastFrom != dest)) maxOf(longGapMs, requestGapMs, sparseGapMs) else maxOf(requestGapMs, sparseGapMs)
        if (gap <= 0) return
        val until = System.currentTimeMillis() + GAP_WAIT_MAX_MS + sparseGapMs
        while (true) {
            val now = System.currentTimeMillis()
            val wait = minOf(maxOf(lastRxMs, lastTxMs) + gap, until) - now
            if (wait <= 0) return
            Thread.sleep(wait)
        }
    }

    /** The cable can send its bytes further apart (see [SendPace]); others only as usual. */
    open val paces: Boolean get() = false

    /** One packet with its bytes [pace] apart; null: however the last one was, nothing of the chip's is touched. */
    protected open fun writePaced(packet: ByteArray, pace: SendPace?) = writeRaw(packet)

    private fun send(packet: ByteArray, pace: SendPace? = SendPace.USUAL) {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            if (packet.size > 1 && (packet[1].toInt() and 0xFF) == engine) { unechoed++; unheard++ }
            sent.addLast(packet to now)
            while (sent.size > SENT_KEPT) sent.removeFirst()
            rememberOwn(packet, now)
        }
        if (paces) writePaced(packet, pace) else writeRaw(packet)
        lastTxMs = System.currentTimeMillis()
    }

    /**
     * The last request that timed out had the start of the unit's answer behind our echo, only not all of it in time:
     * the unit answers that many addresses, slowly (DMHB8RKL's A11009 right after the init: 6 of 24 bytes in 2 s, and
     * the read size halved for the rest of the run on it). Not a limit to learn (see SsmClient.read).
     */
    @Volatile var lastMissAnswered = false
        private set

    /**
     * The engine unit streaming to nobody before our first request: an app run that died with the stream on (DMHB8RKL,
     * CH340: the init collided with its frames and went unanswered, a reconnect each time). Stopped the way [stopStream]
     * stops ours; false when nothing streams.
     */
    @Synchronized
    fun stopLeftoverStream(): Boolean {
        if (passive || streamSink != null || ecuFrames == 0 || System.currentTimeMillis() - lastRxMs > STREAM_QUIET_MS) return false
        SsmTrace.log("K-line: the ECU streams with nobody asking (an earlier run's stream?), stopping it")
        streamSink = {}
        return stopStream()
    }

    override fun exchange(dest: Int, body: ByteArray): ByteArray? = exchange(dest, body, ANSWER_WAIT_MS)

    /** [exchange] with an answer waited for at most [maxMs] when the unit hasn't answered such a request before. */
    @Synchronized
    fun exchange(dest: Int, body: ByteArray, maxMs: Long): ByteArray? = exchangeWire(wire(dest), body, maxMs)

    /** [dest] as it is on the line. */
    private fun exchangeWire(dest: Int, body: ByteArray, maxMs: Long): ByteArray? {
        lastMissAnswered = false
        // someone else has the line: asking now would garble both
        if (passive) return null
        // the ECU streams (the trouble codes screen, the transmission asking in between): stop it first. Still
        // talking: our request would only collide with its frames on the one wire, and a stream frame taken for
        // the answer gave made-up trouble codes and a silent TCU
        if (!stopStream()) return null
        val packet = packet(dest, body)

        ioError?.let { throw IOException(it) }
        keepGap(dest)
        if (passive) return null
        synchronized(lock) { inbox.reset() }
        SsmTrace.log("TX", packet)
        val sentMs = System.currentTimeMillis()
        send(packet)

        // 2 s like RomRaider and FreeSSM: older (16-bit) ECUs can be slow with the first answer. A plain read that this
        // unit has answered before, on a plain cable: as long as the line needs plus a margin (they come in 60-250 ms;
        // a Legacy BP that let one in ten pass froze the gauges 2 s each time)
        val plainRead = body.size >= 5 && body[0] == 0xA8.toByte() && body[1] == 0x00.toByte()
        val waitMs = if (quickAnswers && plainRead && dest in answeredReads) readTimeoutMs(packet.size, (body.size - 2) / 3) else maxMs
        val deadline = tick() + waitMs
        var all = ByteArray(0)
        while (true) {
            val left = deadline - tick()
            if (left <= 0) break
            val rest = packet.size - all.size
            when {
                // the rest of our own echo is still on its way: no look at every few bytes of it
                all.isNotEmpty() && rest > 2 && startsWith(packet, all, 0) -> Thread.sleep(minOf(left, rest * 10_000L / 4800))
                // a chip pouring bytes in without end (see onBytes): not at each of them
                all.size > INBOX_KEEP / 4 -> Thread.sleep(minOf(left, 15L))
                else -> awaitBytes(all.size, left)
            }
            var rxMs = 0L
            all = synchronized(lock) { rxMs = inboxMs; inbox.toByteArray() }
            val resp = stripEcho(all, packet)
            if (resp == null) {
                val lost = echoLost(all, packet, dest, body, sentMs, rxMs) ?: continue
                SsmTrace.log("RX, our echo lost", all)
                answeredReads += dest
                return lost
            }
            if (resp.size >= 4) {
                val start = indexOfHeader(resp, dest)
                if (start < 0) continue
                val len = resp[start + 3].toInt() and 0xFF
                val total = 4 + len + 1
                if (resp.size - start >= total) {
                    val frame = resp.copyOfRange(start, start + total)
                    SsmTrace.log("RX", all)
                    if (checksum(frame, total - 1) != frame[total - 1]) {
                        SsmTrace.log("bad checksum")
                        return null
                    }
                    if (plainRead && len > 0 && frame[4] == 0xE8.toByte()) answeredReads += dest
                    return frame.copyOfRange(4, 4 + len)
                }
            }
        }
        SsmTrace.log("timeout, got ${all.size} bytes: ${SsmTrace.hexHead(all)}")
        if (all.size >= packet.size && all.copyOf(packet.size).contentEquals(packet)) heardEcho = true
        stripEcho(all, packet)?.let { after -> if (after !== all && indexOfHeader(after, dest) >= 0) lastMissAnswered = true }
        if (dest == engine && ecuMute()) longGapOn()
        return null
    }

    /**
     * Our own request came back off the line since the last [heardEcho] = false: the cable sits on a K-line with 12 V on
     * it (the ignition on). A head unit's own USB-serial chip, or the line with the ignition off, gives nothing back.
     */
    @Volatile var heardEcho = false

    private fun stripEcho(all: ByteArray, packet: ByteArray): ByteArray? {
        if (all.size < packet.size) return null
        val at = if (startsWith(all, packet, 0)) 0
            // with the short timeouts an answer may come late, just before our next request's echo: on a cable that
            // echoes, only what follows our own request is its answer
            else if (quickAnswers && cableEchoes) (1..all.size - packet.size).firstOrNull { startsWith(all, packet, it) } ?: return null
            else return all // no echo (cable without loopback)
        if (at == 0) cableEchoes = true
        return all.copyOfRange(at + packet.size, all.size)
    }

    /**
     * Waits for [inbox] to hold more than the [seen] bytes looked at already, at most [ms]: woken by the byte itself. The
     * look every 15 ms it replaces cost a plain request 7-15 ms, one in ten of the time of a short one.
     */
    private fun awaitBytes(seen: Int, ms: Long) {
        synchronized(lock) { if (inbox.size() == seen) lock.wait(ms.coerceIn(1L, ANSWER_WAIT_MS)) }
    }

    /** The clock of the waits here: the wall clock may jump in the middle of one (NTKFT86J: a year), and a wait would never end. */
    private fun tick(): Long = System.nanoTime() / 1_000_000L

    /** When the last bytes went into [inbox]. */
    @Volatile private var inboxMs = 0L

    /**
     * The answer to a plain read whose echo the cable lost: a CH340 on an NWD unit dropped our whole request (or its
     * first bytes, or the answer's header) and gave the ECU's answer whole, six times in a row, so six timeouts, «ECU
     * silent» and a reconnect while the ECU answered every one. Taken only when it is the very answer this request
     * wants (E8 and a byte per address, the checksum right with a lost header filled in), it is the last thing that
     * came, what came before it is only a piece of our own request, and it ended no sooner than the line could carry
     * our request and it ([sentMs], [rxMs]): an earlier request's late answer ends before that.
     */
    private fun echoLost(all: ByteArray, packet: ByteArray, dest: Int, body: ByteArray, sentMs: Long, rxMs: Long): ByteArray? {
        if (!(quickAnswers && cableEchoes) || body.size < 5 || body[0] != 0xA8.toByte() || body[1] != 0.toByte()) return null
        // our echo still on its way, whole so far
        if (startsWith(packet, all, 0)) return null
        val n = (body.size - 2) / 3
        val total = 6 + n
        val head = byteArrayOf(0x80.toByte(), 0xF0.toByte(), dest.toByte(), (1 + n).toByte())
        for (lost in 0..4) {
            val size = total - lost
            if (all.size < size) continue
            val at = all.size - size
            if (!startsWith(all, head.copyOfRange(lost, 4), at)) continue
            val frame = head.copyOf(lost) + all.copyOfRange(at, all.size)
            if (frame[4] != 0xE8.toByte() || checksum(frame, total - 1) != frame[total - 1]) continue
            if (!pieceOf(all.copyOf(at), packet)) continue
            if (rxMs - sentMs < (packet.size + size) * 10_000L / 4800 - ECHO_LOST_SLACK_MS) continue
            return frame.copyOfRange(4, total - 1)
        }
        return null
    }

    /** [b] is [packet] with bytes missing (none at all, its head, its tail, or some in between). */
    private fun pieceOf(b: ByteArray, packet: ByteArray): Boolean {
        var j = 0
        for (x in b) {
            while (j < packet.size && packet[j] != x) j++
            if (j == packet.size) return false
            j++
        }
        return true
    }

    private fun startsWith(b: ByteArray, p: ByteArray, from: Int): Boolean {
        if (b.size - from < p.size) return false
        for (i in p.indices) if (b[from + i] != p[i]) return false
        return true
    }

    private fun indexOfHeader(b: ByteArray, dest: Int): Int {
        for (i in 0..b.size - 4) {
            if (b[i] == 0x80.toByte() && b[i + 1] == 0xF0.toByte() && b[i + 2] == dest.toByte()) return i
        }
        return -1
    }

    companion object {
        /** The other tester quiet this long: the line is ours again. */
        const val QUIET_MS = 3000L
        /** The wait for a first answer, and for the first try of the init (see [initWaitMs]). */
        const val ANSWER_WAIT_MS = 2000L
        const val INIT_QUICK_MS = 600L
        /** Silent this long, with [ECU_MUTE_ECHOES] of our requests heard back: see [ecuMute]. */
        const val ECU_MUTE_MS = 2500L
        /** Requests running with no echo at all after which an echoing cable counts as gone quiet (see [echoGone]). */
        const val NO_ECHO_REQUESTS = 2
        const val ECU_MUTE_ECHOES = 3
        /**
         * The margin of a quick read over the time its bytes take on the line. The answers of 15 cars' logs (about 16,000
         * plain reads, FTDI and CH340 cables, 1.0-beta14…20) came at most 201 ms after their wire time (p99 under 65 ms
         * but on one CH340 phone); 600 ms left an ignored request costing ~0.8 s before the retry that answers (Z259PJUQ,
         * 2026-12-20 07:47–07:50: a third of the plain requests of the A41009, ~1 sample a second).
         */
        const val QUICK_MARGIN_MS = 400L
        /** A plain cable's quiet line before a request, and the long one (see [requestGapMs]). */
        const val REQUEST_GAP_MS = 15L
        const val LONG_GAP_MS = 55L
        const val GAP_WAIT_MAX_MS = 500L
        /** The longest wait for a stream frame to end before the stop goes anyway (two frames of 64 addresses). */
        const val STOP_WAIT_MS = 300L
        const val CRASH_STOP_WAIT_MS = 200L
        /** No byte this long: the stream has stopped (see [streamQuietMs] for the plain cables). */
        const val STREAM_QUIET_MS = 120L
        /** The stop's 7 bytes on the line and a request's gap. */
        const val STOP_SENT_MS = 30L
        /** An FTDI hands over what it has every [FTDI_LATENCY_MS]; the stream's frames come 5-6 ms apart. */
        const val FTDI_QUIET_MS = 60L
        /** A chip that may hand over 32 bytes at a time (a CH340): those take 67 ms on the line. */
        const val CHIP_QUIET_MS = 90L
        /**
         * An FTDI keeps received bytes back for this long, 16 ms as it comes out of the box: at the end of every answer.
         * Not 1: at 4800 baud each byte would be a transfer of its own, 480 a second.
         */
        const val FTDI_LATENCY_MS = 4
        const val BREAK_SETTLE_MS = 50L
        /** The inbox past this many bytes keeps only its last [INBOX_KEEP]: an echo and an answer take under 1 KB. */
        const val INBOX_MAX = 8192
        const val INBOX_KEEP = 2048
        /** Our requests kept for their echoes (see [sent]), and for how long. */
        const val SENT_KEPT = 8
        const val SENT_MAX_AGE_MS = 10_000L
        /** Requests not ours that make another tester (see [foreignAgain]): this many, within this time, this far apart. */
        const val FOREIGN_CONFIRM = 2
        const val FOREIGN_WINDOW_MS = 5000L
        const val FOREIGN_SPACING_MS = 20L
        /** Our requests remembered across connections (see [wasOwn]), and for how long. */
        const val OWN_KEPT = 64
        const val OWN_MAX_AGE_MS = 120_000L
        /** USB and clocks: an answer whose echo was lost may seem to end this much before the line could carry it. */
        const val ECHO_LOST_SLACK_MS = 10L

        /**
         * Our latest requests on any K-line connection of this run: a new connection's transport starts with an empty
         * [sent], while the cable may still hand it the echoes of the one before (see [frame]).
         */
        private val own = ArrayDeque<Pair<ByteArray, Long>>()

        private fun rememberOwn(packet: ByteArray, now: Long) = synchronized(own) {
            own.addLast(packet to now)
            while (own.size > OWN_KEPT) own.removeFirst()
        }

        private fun wasOwn(f: ByteArray, now: Long): Boolean = synchronized(own) {
            own.any { now - it.second < OWN_MAX_AGE_MS && it.first.contentEquals(f) }
        }

        /** Tests: a run with no requests of ours before. */
        internal fun forgetOwn() = synchronized(own) { own.clear() }

        /**
         * The wait for the answer to a plain read of [addrs] addresses sent as [packetBytes]: the request's echo and the
         * answer (6 bytes and one per address) at 4800 baud, 10 bits a byte, plus [QUICK_MARGIN_MS]. 8 addresses: ~0.5 s.
         */
        fun readTimeoutMs(packetBytes: Int, addrs: Int): Long =
            QUICK_MARGIN_MS + (packetBytes + addrs + 6) * 10_000L / 4800

        fun checksum(b: ByteArray, len: Int): Byte {
            var s = 0
            for (i in 0 until len) s += b[i].toInt() and 0xFF
            return s.toByte()
        }

        /** One request as it goes out on the K-line: 80 <dest> F0 <len> <body> <checksum>. */
        fun packet(dest: Int, body: ByteArray): ByteArray {
            val packet = ByteArray(body.size + 5)
            packet[0] = 0x80.toByte()
            packet[1] = dest.toByte()
            packet[2] = 0xF0.toByte()
            packet[3] = body.size.toByte()
            body.copyInto(packet, 4)
            packet[packet.size - 1] = checksum(packet, packet.size - 1)
            return packet
        }
    }
}

/** Tactrix OpenPort 1.3 (M, S and U versions): an FTDI K-line cable with Tactrix product ids. */
object OpenPort13 {
    const val VID = 0x0403
    val PIDS = intArrayOf(0xCC48, 0xCC49, 0xCC4A)

    fun matches(vid: Int, pid: Int) = vid == VID && pid in PIDS
}

/**
 * Plain USB KKL cable (CH340/FTDI/PL2303/CP210x) or OpenPort 1.3: the K-line is the serial port itself, 4800 8N1.
 * DTR and RTS start on (RTS off for the OpenPort 1.3, as RomRaider does); the other combinations are tried
 * while the ECU stays silent, both off being what Windows programs leave them at. [fixedLines]: the driver picked the
 * levels (Settings.kklLevels), nothing changes them.
 */
class KklTransport(
    val port: UsbSerialPort, val openPort13: Boolean = false, val fixedLines: Boolean = false,
    /** An FTDI only: it sends each byte as it gets it and takes new stop bits without a reset. */
    override val paces: Boolean = port is com.hoho.android.usbserial.driver.FtdiSerialDriver.FtdiSerialPort,
) : KLineTransport(), SsmP1Client.Feed {
    private val modes = levelsOf(openPort13)
    /** The levels this cable answered on before (see [open]): [setLineMode] counts from them. */
    private var base = 0
    private var mode = 0

    /** The DTR/RTS combination set now, as an index of this cable's list. */
    val lineMode: Int get() = mode

    /** The DTR/RTS levels set now, for the journal. */
    val levels: String get() = modes[mode].let { (d, r) -> "DTR ${if (d) 1 else 0} RTS ${if (r) 1 else 0}" }
    override val name: String
        get() = (if (openPort13) "OpenPort 1.3, K-Line" else "KKL, K-Line") +
            if (mode == 0) "" else modes[mode].let { (d, r) -> ", DTR ${if (d) 1 else 0} RTS ${if (r) 1 else 0}" }
    override val lineModes get() = modes.size
    override val quickAnswers get() = true
    private val ftdi = port as? com.hoho.android.usbserial.driver.FtdiSerialDriver.FtdiSerialPort
    override val streamQuietMs get() = if (ftdi != null) FTDI_QUIET_MS else CHIP_QUIET_MS
    override val requestGapMs get() = REQUEST_GAP_MS
    override val longGapMs get() = LONG_GAP_MS
    /** This transport on the port's one reader (see [PortReader]), from [open] to [close]. */
    private var reading: PortReader.Attachment? = null
    /** Another protocol on this port for a while (the SSM1 probe): this reader's bytes go there, not to the K-line. */
    @Volatile private var lentTo: ((ByteArray) -> Unit)? = null

    /** The DTR/RTS levels of line mode [i]. */
    fun lines(i: Int): Pair<Boolean, Boolean> = if (fixedLines) modes[mode] else modes[i.mod(modes.size)]

    /**
     * Lends this transport's reader (see [SsmP1Client]: one reader per port, a second one next to it fails). On the
     * return ([sink] null) the K-line's 4800 8N1 and line levels are set again.
     */
    override fun lend(sink: ((ByteArray) -> Unit)?) {
        lentTo = sink
        if (sink == null) {
            port.setParameters(4800, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            twoStop = false
            applyMode(mode)
        }
    }

    override val readError: Exception? get() = ioError

    /** What this transport's reader got: to the borrower while lent, else to the K-line. */
    internal fun received(data: ByteArray) {
        val sink = lentTo
        if (sink != null) sink(data) else onBytes(data)
    }

    /** The [i]-th combination counted from the levels the cable opened with. */
    override fun setLineMode(i: Int) { if (!fixedLines) applyMode((base + i).mod(modes.size)) }

    private fun applyMode(m: Int) {
        mode = m
        val (d, r) = modes[mode]
        runCatching { port.dtr = d }
        runCatching { port.rts = r }
        // once, and again only when they change: every reopen wrote the same line before
        val line = "lines: $levels"
        if (line != told) { told = line; SsmTrace.log(line) }
    }

    /** [start]: the line levels the ECU answered on through this cable before (an index of its list). */
    fun open(start: Int = 0) {
        port.setParameters(4800, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        ftdi?.let { runCatching { it.latencyTimer = FTDI_LATENCY_MS } }
        base = start.mod(modes.size)
        applyMode(base)
        reading = PortReader.of(port).attach(::received) { ioError = it }
    }

    override fun writeRaw(packet: ByteArray) = port.write(packet, 1000)

    /** The chip adds a second stop bit now (see [SendPace.TWO_STOP]). */
    @Volatile private var twoStop = false

    override fun writePaced(packet: ByteArray, pace: SendPace?) {
        val two = if (pace == null) twoStop else pace == SendPace.TWO_STOP
        if (two != twoStop) {
            port.setParameters(4800, 8, if (two) UsbSerialPort.STOPBITS_2 else UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            twoStop = two
        }
        if (pace != SendPace.SPACED) return writeRaw(packet)
        for (i in packet.indices) {
            val at = System.nanoTime()
            port.write(byteArrayOf(packet[i]), 1000)
            // from this byte's own time: a late one doesn't make the next ones hurry
            if (i < packet.lastIndex) while (true) {
                val left = SendPace.BYTE_MS * 1_000_000L - (System.nanoTime() - at)
                if (left <= 0) break
                Thread.sleep(left / 1_000_000L, (left % 1_000_000L).toInt())
            }
        }
    }

    override fun breakLine(ms: Long): Boolean = runCatching {
        port.setBreak(true)
        try { Thread.sleep(ms) } finally { port.setBreak(false) }
        true
    }.onFailure { SsmTrace.log("break: $it") }.getOrDefault(false)

    /** Lets go of the port's reader (it keeps running for the next user); the port itself is closed by whoever opened it. */
    override fun close() {
        reading?.detach()
        reading = null
    }

    companion object {
        /** The line levels last written to the journal (see [applyMode]). */
        @Volatile private var told = ""

        /** The DTR/RTS combinations of a cable in the order they are tried. */
        fun levelsOf(openPort13: Boolean): List<Pair<Boolean, Boolean>> = if (openPort13) listOf(true to false, true to true, false to false, false to true)
        else listOf(true to true, false to false, true to false, false to true)
    }
}

class SsmClient(val transport: SsmTransport) {

    fun init(dest: Int = ECU): EcuInit? {
        val (cmd, ok) = if (transport.isCan) 0xAA to 0xEA else 0xBF to 0xFF
        // the engine unit gets one more try on K-line: just woken up, it may let the first request pass unanswered
        // (not the transmission: its retries every minute would freeze the gauges twice as long)
        val ask = byteArrayOf(cmd.toByte())
        val kl = transport as? KLineTransport
        // the quick wait is the first of two tries: the transmission has one only, and it is waited for as before
        val first = if (kl != null && dest == ECU) kl.exchange(dest, ask, kl.initWaitMs) else transport.exchange(dest, ask)
        val data = first
            ?: (if (transport.isCan || dest != ECU) null else transport.exchange(dest, ask))
            ?: return null
        return initOf(data, ok)
    }

    /**
     * The engine unit asked for at [addrs] after a silent [init] (see [EngineAddr]), one quick try each. The address that
     * answered stays the transport's; none: it is as it was.
     */
    fun initAt(addrs: List<Int>): EcuInit? {
        val kl = transport as? KLineTransport ?: return null
        val was = kl.engine
        for (a in addrs) {
            kl.engine = a
            kl.exchange(ECU, byteArrayOf(0xBF.toByte()), kl.initWaitMs)?.let { initOf(it, 0xFF) }?.let { return it }
        }
        kl.engine = was
        return null
    }

    /** Where the engine unit answers on this line, see [EngineAddr]; its usual address on CAN. */
    val engineAt: Int get() = (transport as? KLineTransport)?.engine ?: ECU

    private fun initOf(data: ByteArray, ok: Int): EcuInit? {
        if (data.size < 9 || data[0] != ok.toByte()) return null
        return EcuInit(
            ssmId = data.copyOfRange(1, 4).toHex(),
            romId = data.copyOfRange(4, 9).toHex(),
            capabilities = data.copyOfRange(9, data.size),
        )
    }

    /** The engine unit's own limit of addresses per request, learnt this connection; 0 while it takes the cable's. */
    @Volatile var ecuReadLimit = 0
        private set
    private var longMisses = 0
    /** The most addresses one request to the engine unit has had answered on this client (see [readChunk]'s retry). */
    @Volatile private var provenChunk = 0

    /** The clock of the whole-request tries below; the tests move it. */
    internal var clock: () -> Long = { System.currentTimeMillis() }

    /**
     * A limit learnt (or carried over) is tried whole again now and then: a mute or a slow answer can teach one the ECU
     * does not have (DMHB8RKL's A11009 «reading by 11», then by 8 for the rest of the run, three times the requests and
     * the mutes with them). [REPROBE_FIRST_MS] after it was set, then twice as long each time it fails, at most
     * [REPROBE_MAX_MS]. Off for a limit set on purpose (a cable that drops off USB on long frames).
     */
    private var reprobe = true
    private var reprobeAtMs = 0L
    private var reprobeGapMs = REPROBE_FIRST_MS

    private fun limitSet(limit: Int) {
        ecuReadLimit = limit
        reprobeGapMs = REPROBE_FIRST_MS
        reprobeAtMs = clock() + reprobeGapMs
    }

    /**
     * The limit learnt on an earlier connection to the same ECU this session ([SsmClient] is made anew for each one):
     * a Legacy BP learnt 25 → 12 → 8 again after every reconnect, two more 2 s timeouts each step. [reprobe] false:
     * a limit set on purpose, never tried whole again.
     */
    fun presetReadLimit(limit: Int, reprobe: Boolean = true) {
        if (limit <= 0 || ecuReadLimit > 0) return
        limitSet(limit.coerceAtLeast(MIN_SPLIT))
        this.reprobe = reprobe
        provenChunk = maxOf(provenChunk, ecuReadLimit)
    }

    private fun step(dest: Int): Int {
        val max = transport.maxReadAddrs.coerceAtLeast(1)
        return if (dest == ECU && ecuReadLimit > 0) minOf(ecuReadLimit, max) else max
    }

    /**
     * Some engine units take only so many addresses in one request and never answer a longer one: a Legacy GT 2004
     * (ROM 3C04504316) let all 64 of 1.0's list pass in silence, every cycle a 2 s timeout, while one by one they all
     * answered. Two such misses in a row: half as many per request, down to [MIN_SPLIT], for this connection.
     */
    fun read(addresses: IntArray, dest: Int = ECU): ByteArray? {
        if (dest != ECU) return readLearning(addresses, dest)
        val t0 = clock()
        val r0 = requests
        val w0 = wireBytes
        val out = readLearning(addresses, dest)
        if (transport is KLineTransport) timing.add(addresses.size, requests - r0, clock() - t0, wireBytes - w0, out != null)
        timing.line(clock())?.let { SsmTrace.log(it) }
        return out
    }

    private fun readLearning(addresses: IntArray, dest: Int): ByteArray? {
        wholeAgain(addresses, dest)?.let { return it }
        val step = step(dest)
        readSplit(addresses, dest, step)?.let { if (dest == ECU && minOf(addresses.size, step) > MIN_SPLIT) longMisses = 0; return it }
        val size = minOf(addresses.size, step)
        if (dest != ECU || transport.passive || size <= MIN_SPLIT || transport.maxReadAddrs <= MIN_SPLIT) return null
        // a mute ECU lets every request pass, short or long: nothing to learn from it (a Legacy BP went 25 → 12 → 8
        // this way and read by 8 for the rest of the drive, although its 33-address stream worked)
        val kl = transport as? KLineTransport
        if (kl?.ecuMute() == true) { longMisses = 0; return null }
        // as many addresses answered in one request on this connection, or the answer heard starting: a lost or slow
        // answer, not a limit
        if (size <= provenChunk || kl?.lastMissAnswered == true) { longMisses = 0; return null }
        if (++longMisses < 2) return null
        longMisses = 0
        val limit = (size / 2).coerceAtLeast(MIN_SPLIT)
        // kept only when the shorter requests do get answers: an ECU silent to them too is not over a limit
        val parts = readSplit(addresses, dest, limit) ?: return null
        limitSet(limit)
        SsmTrace.log("ECU: no answer to $size addresses in one request, reading by $ecuReadLimit")
        return parts
    }

    /** See [reprobe]: the whole request once, when due; its answer ends the limit. */
    private fun wholeAgain(addresses: IntArray, dest: Int): ByteArray? {
        if (dest != ECU || !reprobe || ecuReadLimit <= 0 || addresses.size <= ecuReadLimit) return null
        if (addresses.size > transport.maxReadAddrs || transport.passive) return null
        val now = clock()
        if (now < reprobeAtMs) return null
        readOnce(addresses, dest)?.let { proven(addresses.size); return it }
        reprobeGapMs = minOf(reprobeGapMs * 2, REPROBE_MAX_MS)
        reprobeAtMs = clock() + reprobeGapMs
        SsmTrace.log("ECU: still no answer to ${addresses.size} addresses in one request, reading by $ecuReadLimit " +
            "(next try in ${reprobeGapMs / 1000} s)")
        return null
    }

    /**
     * The addresses of the values longer than a byte in what is asked for, one array for each, besides the standard
     * [PAIRS]: [readSplit] keeps each of them in one request. Given by who knows the list (EcuService: the watched ones).
     */
    @Volatile var wholeValues: () -> List<IntArray> = { emptyList() }

    /** In even parts of at most [step], cut between values only (see [cuts]): the bytes of one value are of one moment. */
    private fun readSplit(addresses: IntArray, dest: Int, step: Int): ByteArray? {
        if (addresses.size <= step) return readChunk(addresses, dest)
        val out = java.io.ByteArrayOutputStream(addresses.size)
        var from = 0
        for (to in cuts(addresses, step, if (dest == ECU) PAIRS + wholeValues() else emptyList())) {
            out.write(readChunk(addresses.copyOfRange(from, to), dest) ?: return null)
            from = to
        }
        return out.toByteArray()
    }

    /**
     * [n] addresses answered in one request (a stream frame): a lower limit learnt earlier was wrong, the ECU mute
     * a moment then. Requests go whole again; a real limit is learnt anew.
     */
    private fun proven(n: Int) {
        if (n > provenChunk) provenChunk = n
        if (ecuReadLimit in 1 until n) {
            SsmTrace.log("ECU: $n addresses answered in one request, no longer reading by $ecuReadLimit")
            ecuReadLimit = 0
            reprobe = true
        }
    }

    /**
     * One request, asked once more when the engine unit lets it pass although it has answered as many addresses before:
     * a Legacy BP lost one request in ten at random, and a read in several parts lost the whole cycle with any of them.
     * Not the first long request (that one may be over the unit's limit, see [read]), not a cable of one address
     * per request (ELM) nor while another tester talks.
     */
    private fun readChunk(addresses: IntArray, dest: Int): ByteArray? {
        readOnce(addresses, dest)?.let {
            if (dest == ECU && addresses.size > provenChunk) provenChunk = addresses.size
            return it
        }
        if (dest != ECU || addresses.size > provenChunk || transport.passive || transport.maxReadAddrs <= MIN_SPLIT) return null
        return readOnce(addresses, dest)
    }

    /** The engine unit answered a plain read after it had let so many of them pass, our echo of each back whole (see LostRequests). */
    @Volatile var onAnswered: (Int) -> Unit = {}
    private var passed = 0
    /** Addresses the engine unit has answered on this connection: a request with any other one may be refused, not lost. */
    private val known = HashSet<Int>()

    private fun countPassed(kl: KLineTransport, addresses: IntArray, ok: Boolean) {
        if (ok) {
            for (a in addresses) known.add(a)
            val n = passed; passed = 0; onAnswered(n)
        } else if (!kl.echoedLately()) passed = PASSED_UNKNOWN // the cable's, not the ECU's: these count for nothing
        else if (addresses.size <= provenChunk && addresses.all { it in known } && !kl.lastMissAnswered) passed++
    }

    private fun readOnce(addresses: IntArray, dest: Int): ByteArray? {
        requests++
        wireBytes += 3 * addresses.size + 7
        val data = transport.exchange(dest, readBody(addresses, 0x00))
        if (dest == ECU) (transport as? KLineTransport)?.let { countPassed(it, addresses, data != null) }
        if (data == null) return null
        // exactly one byte per address: a longer E8 frame is the stream's or another request's answer, not ours
        if (data.isEmpty() || data[0] != 0xE8.toByte() || data.size != 1 + addresses.size) return null
        wireBytes += addresses.size + 6
        return data.copyOfRange(1, 1 + addresses.size)
    }

    // what the plain reads cost on the wire, for [timing]
    private var requests = 0L
    private var wireBytes = 0L
    private val timing = PollTiming()

    /** A8 <mode> aaa aaa …: mode 0 is one answer, 1 the continuous one. */
    private fun readBody(addresses: IntArray, mode: Int): ByteArray {
        val body = ByteArray(2 + addresses.size * 3)
        body[0] = 0xA8.toByte()
        body[1] = mode.toByte()
        addresses.forEachIndexed { i, a ->
            body[2 + i * 3] = (a shr 16).toByte()
            body[3 + i * 3] = (a shr 8).toByte()
            body[4 + i * 3] = a.toByte()
        }
        return body
    }

    /**
     * K-line only: the engine unit answers [addresses] over and over by itself (see [KLineTransport.startStream]),
     * [onValues] gets the bytes of each answer in their order. False when the cable can't or the list is too long
     * for one request.
     */
    fun startStream(addresses: IntArray, pace: SendPace = SendPace.USUAL, onValues: (ByteArray) -> Unit): Boolean {
        val kt = transport as? KLineTransport ?: return false
        if (addresses.isEmpty() || addresses.size > kt.maxReadAddrs) return false
        return kt.startStream(ECU, readBody(addresses, 0x01), pace) { b ->
            if (b.size == 1 + addresses.size && b[0] == 0xE8.toByte()) {
                proven(addresses.size)
                onValues(b.copyOfRange(1, 1 + addresses.size))
            }
        }
    }

    fun stopStream() = (transport as? KLineTransport)?.stopStream()

    /** The stream still runs: no other request has stopped it. */
    val streaming: Boolean get() = (transport as? KLineTransport)?.streaming == true

    /** Unanswered A0 block reads in a row on this connection: at [BLOCK_MISSES] [readBlock] gives up for the rest of it. */
    @Volatile private var blockMisses = 0

    /** Block reads are still worth a try here: a K-line cable (not an ELM327's one-address frame, not CAN), not refused twice. */
    val blockReads: Boolean get() = blockMisses < BLOCK_MISSES && !transport.isCan && transport.maxReadAddrs > 1

    /**
     * SSM2 block read (A0, read-only like A8): [len] (1..[BLOCK_MAX]) bytes from [address] on in one request, where A8
     * needs 3 request bytes for every one (RomRaider's SSMProtocol: READ_MEMORY_COMMAND). Null when unanswered or not [blockReads]:
     * then the caller reads by A8 ([read]). Additive: the A8 path knows nothing of it.
     */
    fun readBlock(address: Int, len: Int, dest: Int = ECU): ByteArray? {
        if (len !in 1..BLOCK_MAX || !blockReads || transport.passive) return null
        val got = blockAnswer(transport.exchange(dest, blockBody(address, len)), len)
        blockMisses = if (got == null) blockMisses + 1 else 0
        if (blockMisses == BLOCK_MISSES) SsmTrace.log("ECU: no answer to block reads (A0), reading by addresses (A8)")
        return got
    }

    /** SSM2 single write (B8): the byte the unit says it took (the F8 answer), null with no or a malformed answer. */
    fun write(address: Int, value: Int, dest: Int = ECU): Int? {
        val data = transport.exchange(dest, writeBody(address, value)) ?: return null
        if (data.size < 2 || data[0] != 0xF8.toByte()) return null
        return data[1].toInt() and 0xFF
    }

    fun close() = transport.close()

    companion object {
        const val ECU = 0x10
        const val TCU = 0x18
        /** [passed] once a request got lost on the way: far over what counts as lost (LostRequests.MUTE_FROM). */
        private const val PASSED_UNKNOWN = 1000
        /** The fewest addresses per request [read] goes down to. */
        const val MIN_SPLIT = 8

        /** The standard two-byte values: rpm, MAF, the front, the rear and the second front O2 sensor. */
        private val PAIRS = listOf(intArrayOf(0x0E, 0x0F), intArrayOf(0x13, 0x14), intArrayOf(0x16, 0x17), intArrayOf(0x18, 0x19), intArrayOf(0x1A, 0x1B))

        /**
         * Where [addresses] are cut into requests of at most [step], the end of each: as few and as even as can be (33 by
         * 12 is 11+11+11, by 8 it is 6+6+7+7+7, not 8+8+8+8+1), but never inside one of [values]. Its bytes from two
         * requests are of two moments: at a warm idle of 2.5 g/s MAF_H as the last of one request and MAF_L as the first
         * of the next, 160 ms later, read 0.00 and then 5.09 g/s (Z259PJUQ, 2026-12-10). A value wider than [step] (a
         * cable of one address per request) can't be kept whole.
         */
        internal fun cuts(addresses: IntArray, step: Int, values: List<IntArray>): List<Int> {
            val size = addresses.size
            val free = BooleanArray(size + 1) { true }
            if (step > 1 && values.isNotEmpty()) {
                val at = HashMap<Int, Int>(size * 2)
                addresses.forEachIndexed { i, a -> if (a !in at) at[a] = i }
                for (v in values) {
                    var lo = size
                    var hi = -1
                    for (a in v) { val i = at[a] ?: continue; if (i < lo) lo = i; if (i > hi) hi = i }
                    if (hi - lo in 1 until step) for (i in lo + 1..hi) free[i] = false
                }
            }
            val parts = (size + step - 1) / step
            for (n in parts..size) even(size, step, n, free)?.let { return it }
            // values that overlap over more than [step]: nothing keeps them whole
            return even(size, step, parts, BooleanArray(size + 1) { true }) ?: listOf(size)
        }

        /** At most [parts] parts cut at the [free] places nearest to even ones, or null when they don't do. */
        private fun even(size: Int, step: Int, parts: Int, free: BooleanArray): List<Int>? {
            val out = ArrayList<Int>(parts)
            var from = 0
            for (left in parts downTo 1) {
                if (from == size) break
                val want = from + (size - from) / left
                val to = (from + 1..minOf(from + step, size)).filter { free[it] && size - it <= (left - 1) * step }
                    .minByOrNull { kotlin.math.abs(it - want) } ?: return null
                out += to
                from = to
            }
            return out
        }

        /** A learnt limit's first try of the whole request (see [reprobe]), and the longest gap between two. */
        const val REPROBE_FIRST_MS = 60_000L
        const val REPROBE_MAX_MS = 10 * 60_000L

        /** Bytes per A0 block: the answer (E0 and the data, 129 bytes) stays well inside its length byte and a 2 s wait at 4800 baud. */
        const val BLOCK_MAX = 128
        const val BLOCK_MISSES = 2

        /** A0 00 <address, 3 bytes> <len − 1>: on the line 80 10 F0 06 A0 00 a2 a1 a0 n cs. */
        fun blockBody(address: Int, len: Int) = byteArrayOf(
            0xA0.toByte(), 0x00,
            (address shr 16).toByte(), (address shr 8).toByte(), address.toByte(),
            (len - 1).toByte(),
        )

        /** The data of an A0 answer: E0 and exactly [len] bytes; anything else (another frame, a short one) is none. */
        fun blockAnswer(data: ByteArray?, len: Int): ByteArray? =
            data?.takeIf { it.size == 1 + len && it[0] == 0xE0.toByte() }?.copyOfRange(1, 1 + len)

        /** B8 <address, 3 bytes> <value>: one byte written, the way FreeSSM's writeDatabyte sends it. */
        fun writeBody(address: Int, value: Int) = byteArrayOf(
            0xB8.toByte(),
            (address shr 16).toByte(), (address shr 8).toByte(), address.toByte(),
            value.toByte(),
        )
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02X".format(it.toInt() and 0xFF) }

/**
 * Once a minute, what the plain reads of the engine unit cost: «23 addresses in 1.0 requests took 260 ms, of that 219 ms
 * is 4800-baud wire time». A slow ECU (the A41009 mute reports) shows as the time beyond the wire's.
 */
internal class PollTiming(private val everyMs: Long = 60_000L) {
    private var reads = 0
    private var missed = 0
    private var addrs = 0L
    private var requests = 0L
    private var elapsedMs = 0L
    private var wire = 0L
    private var sinceMs = -1L

    /** One read of [addresses] in [requests] requests (retries and halves counted), [elapsedMs] long, [wireBytes] on the wire. */
    fun add(addresses: Int, requests: Long, elapsedMs: Long, wireBytes: Long, ok: Boolean) {
        if (requests <= 0) return
        reads++
        if (!ok) missed++
        addrs += addresses
        this.requests += requests
        this.elapsedMs += elapsedMs
        wire += wireBytes
    }

    /** The line for the journal when a minute is over and there were reads in it, else null. */
    fun line(now: Long): String? {
        if (sinceMs < 0) sinceMs = now
        if (now - sinceMs < everyMs) return null
        val windowS = (now - sinceMs) / 1000
        sinceMs = now
        if (reads == 0) return null
        val r = reads.toDouble()
        val text = "SSM poll: %d addresses in %.1f requests took %d ms, of that %d ms is 4800-baud wire time (%d reads in %d s%s)".format(
            java.util.Locale.ROOT, Math.round(addrs / r), requests / r, Math.round(elapsedMs / r), Math.round(wireMs(wire) / r),
            reads, windowS, if (missed > 0) ", $missed missed" else "")
        reads = 0; missed = 0; addrs = 0; requests = 0; elapsedMs = 0; wire = 0
        return text
    }

    companion object {
        /** [bytes] at 4800 baud, 10 bits a byte (start, 8 data, stop). A read of n addresses: 3n+7 out, n+6 back. */
        fun wireMs(bytes: Long): Double = bytes * 10 * 1000.0 / 4800
    }
}
