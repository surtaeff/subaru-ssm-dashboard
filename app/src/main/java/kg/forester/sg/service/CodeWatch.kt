package kg.forester.sg.service

/**
 * What the car's units say now about trouble codes: current codes of the engine and the gearbox unit, the lamp where the
 * protocol tells it (OBD-II mode 01). Null in [kg.forester.sg.data.Repo.checkEngine] is «not known», which shows nothing.
 * The app's tables have no severity for a code, so there is one colour.
 */
data class CheckEngine(val engine: Int = 0, val gearbox: Int = 0, val mil: Boolean = false) {
    val count: Int get() = engine + gearbox
    val on: Boolean get() = mil || count > 0
}

/** The icon's rule: with no link there is no knowing, the last answer doesn't stay up. */
fun checkEngineShown(state: CheckEngine?, connected: Boolean): Boolean = connected && state?.on == true

/** How many of the [table]'s (status byte address, bit) are set in [read]. 0xFF is an address this unit doesn't have. */
fun currentCodes(table: List<Pair<Int, Int>>, read: Map<Int, Int>): Int = currentCodeKeys(table, read).size

/** Which of them: see [currentCodes]. */
fun currentCodeKeys(table: List<Pair<Int, Int>>, read: Map<Int, Int>): Set<Pair<Int, Int>> = table.filterTo(LinkedHashSet()) { (addr, bit) ->
    val b = read[addr]
    b != null && b != 0xFF && (b shr bit) and 1 == 1
}

/**
 * When the service asks the units for their codes: nothing else in the app does but the button on «Ошибки». The first
 * time [FIRST_MS] after connecting (the ECU's own start-up checks are over), then every [EVERY_MS]: one extra request
 * per unit in about 1200 of the regular ones. A read or a clear on the screen asks again at once ([ask]).
 *
 * A «fragile» ECU (see [StreamCare]: its stream falls silent when a request stops it) is read at once on connecting,
 * before its stream starts, and after that only while the stream is down anyway (the transmission's turn, a mute, plain
 * requests): the look every 5 min stopped a stream that had run 300 s, and the drive went on at a fifteenth of the rate.
 *
 * Any ECU that is about to stream is read before it too ([beforeStream]): the look at 8 s stopped the stream it had just
 * started, a hole of 2.5 s (MM4VK3FK, 2026-12-25). That early look is not the last word: «no codes» before the start-up
 * checks are over is «not known» until the look again, which waits for the stream to be down or for a standstill.
 */
class CodeWatch {
    private var nextMs = Long.MAX_VALUE
    private var connectedMs = 0L
    /** The look to come is a fragile ECU's first, made before its start-up checks are over (see [found]). */
    private var firstLook = false
    /** The stream waits when that first look finds any codes (a fragile ECU: a look later may never come). */
    private var holds = false
    /** That first look found none: the look again stops a running stream only at a standstill, [AGAIN_MS] after it was due. */
    private var again = false
    private var holdUntil = Long.MIN_VALUE
    /**
     * When a look made after an ECU's start-up checks was last answered (the same clock as [found]), and whether it found
     * codes. Kept across connections: see [found].
     */
    private var settledMs = Long.MIN_VALUE
    private var settledCodes = false

    /** [fragile]: the first look right away, before any stream (see the class). */
    fun newConnection(now: Long, fragile: Boolean = false) {
        nextMs = if (fragile) now else now + FIRST_MS
        connectedMs = now
        firstLook = fragile
        holds = fragile
        again = false
        holdUntil = Long.MIN_VALUE
        asked = false
    }

    /** The stream is about to start for the first time in this connection: the first look now, not in the middle of it. */
    fun beforeStream(now: Long) {
        if (nextMs == Long.MAX_VALUE || now >= connectedMs + FIRST_MS) return
        firstLook = true
        nextMs = minOf(nextMs, now)
    }

    /**
     * What the look just made found ([codes]: any set). A fragile ECU's first look comes before its own start-up checks
     * are over ([FIRST_MS]); a code it shows then may be gone by their end, and on a manual car the next look may come
     * only at the next mute, the icon lit meanwhile. So when that first look finds any, it is made again [FIRST_MS] after
     * the connection, and the stream waits for it ([holdsStream], plain requests meanwhile). Found none: the stream at
     * once, and the look again when it is down.
     *
     * True when that is the ECU's word for now: not the first look's, unless it says what a settled one said lately.
     */
    fun found(now: Long, codes: Boolean): Boolean {
        val first = firstLook
        firstLook = false
        if (!first || now >= connectedMs + FIRST_MS) {
            settledMs = now; settledCodes = codes
            return true
        }
        // a reconnect within the drive after a settled look (a code lit for good, the ECU mute a moment): the codes are
        // real, the ECU's start-up long over; no 8 s of plain requests at every reconnect (wip/logs2 review)
        if (settledMs != Long.MIN_VALUE && now - settledMs in 0..SETTLED_MS && settledCodes == codes) return true
        nextMs = connectedMs + FIRST_MS
        if (codes) { if (holds) holdUntil = nextMs } else again = true
        return false
    }

    /** The ECU's own start-up checks are over: only what a look finds from here on goes into the journal (CodeJournal). */
    fun startUpOver(now: Long): Boolean = now >= connectedMs + FIRST_MS

    /** The look just made got no answer: a first one is made again with the start-up over, the others in their turn. */
    fun lost(now: Long): Boolean {
        if (firstLook && now < connectedMs + FIRST_MS) nextMs = connectedMs + FIRST_MS
        return false
    }

    /** The stream waits for the start-up look again (see [found]). */
    fun holdsStream(now: Long): Boolean = now < holdUntil

    /**
     * Whether to look now. [streaming]: the ECU's stream is running and the look would stop it; on a [fragile] ECU it
     * waits for the stream to be down, unless the driver asked ([ask]). On the others a look on the move is a hole of
     * 1.6 s in every needle (746T4Z4J, 2026-12-24: every 5 min to the second): it waits for a standstill, [MOVING_MS] at most.
     */
    fun due(now: Long, streaming: Boolean = false, fragile: Boolean = false, moving: Boolean = false): Boolean =
        asked || (now >= nextMs && !(fragile && streaming) && !(streaming && moving && now < nextMs + MOVING_MS) &&
            !(streaming && again && now < nextMs + AGAIN_MS))

    /** The driver asked for a look (see [ask]). */
    val askedNow: Boolean get() = asked

    fun done(now: Long) {
        asked = false
        again = false
        nextMs = now + EVERY_MS
        holdUntil = Long.MIN_VALUE
    }

    /** A look begun in parts ([CodeParts]) came to nothing, the stream gone: made whole now, not in [EVERY_MS]. */
    fun cutShort(now: Long) { nextMs = minOf(nextMs, now) }

    companion object {
        const val FIRST_MS = 8_000L
        const val EVERY_MS = 300_000L
        /** On the move with the stream running a look that is due waits this long for the car to stop. */
        const val MOVING_MS = 15 * 60_000L
        /** The look again after a first one that found none waits this long for the stream to be down by itself. */
        const val AGAIN_MS = 60_000L
        /** A settled look's codes stand for a reconnect's first look this long (a drive's reconnects, not the next one). */
        const val SETTLED_MS = 10 * 60_000L

        @Volatile private var asked = false

        /** The codes have just been read or cleared by hand: the icon follows on the next cycle. */
        fun ask() { asked = true }
    }
}

/**
 * The look at the codes beside a running stream, a part at a time. Whole, it is four requests on a car with an automatic,
 * made in the transmission's stop with the watched ones read apart after them: SVCDLGHS (2026-12-28, 16:01:25) had two
 * seconds without a value and a hole in every graph of «Динамика», every five minutes. A part is a stop of its own,
 * shorter than what breaks a line (ChartLines.MIN_BREAK_MS), and the stream runs [RAN_MS] before the next one.
 * Not on a fragile ECU, whose every restart is a risk: it is asked while the stream is down anyway ([CodeWatch.due]).
 */
internal class CodeParts {
    class Part(val tcu: Boolean, val addrs: IntArray)

    enum class After {
        MORE,
        /** All read: [engine] and, if it was asked and answered, [gearbox]. */
        DONE,
        /** The engine unit did not answer: the look says nothing. */
        LOST,
    }

    private val left = ArrayDeque<Part>()
    private var sinceMs = 0L

    val going: Boolean get() = left.isNotEmpty()

    /** The status bytes read, by address; null: not known. */
    var engine: Map<Int, Int>? = null
        private set
    var gearbox: Map<Int, Int>? = null
        private set
    private val got = HashMap<Boolean, HashMap<Int, Int>>()

    /** A new look at [engine]'s addresses, then at [gearbox]'s (null: no such unit to ask). False: there is nothing to ask. */
    fun start(now: Long, engine: List<Int>, gearbox: List<Int>?): Boolean {
        left.clear()
        got.clear()
        engine.chunked(ADDRS).forEach { left += Part(false, it.toIntArray()) }
        gearbox?.chunked(ADDRS)?.forEach { left += Part(true, it.toIntArray()) }
        sinceMs = now
        this.engine = if (engine.isEmpty()) emptyMap() else null
        this.gearbox = if (gearbox?.isEmpty() == true) emptyMap() else null
        return going
    }

    /** The part to read now, the stream having run [ranMs] since it last started; null: not yet, or none left. */
    fun next(now: Long, ranMs: Long): Part? = left.firstOrNull()?.takeIf { ranMs >= RAN_MS || now - sinceMs >= LATE_MS }

    /** [raw]: what came for [part] ([next]'s), null for no answer. */
    fun take(now: Long, part: Part, raw: ByteArray?): After {
        sinceMs = now
        if (raw == null || raw.size < part.addrs.size) {
            if (!part.tcu) { left.clear(); engine = null; return After.LOST }
            // the gearbox's word is not known then, the engine's stands
            left.clear()
            got.remove(true)
        } else {
            left.removeFirst()
            val into = got.getOrPut(part.tcu) { HashMap() }
            part.addrs.forEachIndexed { i, a -> into[a] = raw[i].toInt() and 0xFF }
        }
        if (going) return After.MORE
        got[false]?.let { engine = it }
        got[true]?.let { gearbox = it }
        return After.DONE
    }

    /** The look is given up. True if one was going on. */
    fun drop(): Boolean = going.also { left.clear() }

    companion object {
        /** Addresses in a part: with the stop and the restart of a stream of 58 it is 0.9 s without a value. */
        const val ADDRS = 20
        /** About halfway between two turns of the transmission (every 15 s at the closest while it isn't on the screen). */
        const val RAN_MS = 7_000L
        /** A stream that never runs that long («АКПП» open: a turn every 3 s): a part all the same after this. */
        const val LATE_MS = 30_000L
    }
}
