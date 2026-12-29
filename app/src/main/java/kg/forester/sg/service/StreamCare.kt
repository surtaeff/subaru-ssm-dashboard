package kg.forester.sg.service

/**
 * Keeping a working fast-poll stream (A8 01) alive on an ECU that falls silent when it is interrupted.
 *
 * The logs of 2026-12 (B73CBUF9, Q5255HMQ, Z259PJUQ, MSK992LU: Legacy/Outback BP, ECU A41009, ROMs 2F04207406 and
 * 2F04207006) showed the stream running 297–300 s at 12–13 samples a second with no gap over 97 ms, until the app's own
 * requests stopped it: the trouble-code look every 5 min ([CodeWatch]) or the transmission read every 20 s. The restart
 * fell silent, two of those turned the stream off for the drive ([StreamRestarts]), and plain requests, which this ECU
 * answers for 9–16 s at a time, gave 0.6–0.9 samples a second with holes up to 9 s for the rest of it.
 *
 * So, on a «fragile» ROM ([fragile]): the codes are read before the stream starts and then only while it is down
 * anyway ([CodeWatch.due]), the transmission at most once a minute ([tcuGapMs]), and stream or plain requests is chosen
 * by what each one has given ([ModeScore]).
 *
 * What those silences are came out in beta28 from 6544 plain requests of the four cars: this ECU loses about one byte
 * in 200 of what we send, whatever the revs and the pause before it, and lets the whole request pass then. A start of
 * the stream is one request of 100 bytes: 39 of 100 are lost by the count, 42 by the logs. The 2 s pause learnt for it
 * changed nothing (46 % silent with it, 40 % without). So a start that got no frame is sent again at once
 * ([StreamPlan.startAgain]) and waited for as long as its bytes take, not 1.5 s ([StreamPlan.frameWaitMs]).
 */
object StreamCare {
    /** The ROMs seen falling silent on every interrupted stream (A41009, Legacy/Outback BP 2.5/3.0). */
    val KNOWN_FRAGILE = setOf("2F04207406", "2F04207006")

    /**
     * The transmission's turn on a fragile ROM while it streams (ATF temperature changes slowly). Once a minute till
     * beta24: each is a hole of 2.6 s, and about one restart in ten fell silent for 10–20 s (Z259PJUQ, 2026-12-24).
     */
    const val TCU_GAP_MS = 180_000L

    /**
     * A ROM whose stream is spared the periodic interruptions: [setting] («Беречь быстрый опрос») on, and either a
     * known one or one whose restart has fallen silent this drive ([silentRestarts]).
     */
    fun fragile(rom: String, silentRestarts: Int, setting: Boolean): Boolean =
        setting && (rom.uppercase() in KNOWN_FRAGILE || silentRestarts > 0)

    /** The same with the graphs of «Динамика» on the screen: each read is a hole of 2–3 s in them (Z259PJUQ, 2026-12-20). */
    const val TCU_GAP_GRAPHS_MS = 300_000L

    /**
     * The same on a steady road with the oil well below hot and nothing of the transmission's on the screen
     * ([StreamPlan.tcuCanWait]). On 2026-12-25 four of Z259PJUQ's eight reads, three minutes apart, ended in a restart
     * that fell silent for 6–17 s: that is what a reading nobody looks at cost.
     */
    const val TCU_GAP_CALM_MS = 600_000L

    /** The stream runs at least this many times the restart pause between two interruptions. */
    const val PAUSE_SHARE = 45

    /**
     * Oil that is getting hot is worth the breaks: at 4 °C a minute it goes from the first warning (110°) to the red one's
     * top (130°) in five minutes, and a fragile ROM read every three to five told of it at 133–141° (simulated on these
     * constants, beta28). Hence closer reads, and only then: every [ATF_HOT_MS] from 110°, from 100° while it climbs and
     * whenever it climbs fast; every [ATF_WARM_MS] from 90°; once more after [ATF_DOUBT_MS] when a reading leapt too far
     * to be believed.
     */
    const val ATF_HOT_MS = 60_000L
    const val ATF_WARM_MS = 120_000L
    const val ATF_DOUBT_MS = 10_000L

    /** What the last two readings of the oil ask for, ms between reads; null: nothing out of the usual. [lampNew]: its lamp has just come on. */
    fun atfGapMs(lastC: Int?, beforeC: Int?, betweenMs: Long, lampNew: Boolean = false): Long? {
        if (lampNew) return ATF_DOUBT_MS
        val a = lastC ?: return null
        val rise = if (beforeC != null && betweenMs > 0L) a - beforeC else 0
        return when {
            a >= 120 && (beforeC == null || (beforeC < 120 && !AtfRise.believable(beforeC, a, betweenMs))) -> ATF_DOUBT_MS
            a >= 110 || (a >= 100 && (beforeC == null || a > beforeC)) || (a >= 80 && rise >= 8 && rise * 60_000L >= AtfRise.FAST_C_MIN * betweenMs) -> ATF_HOT_MS
            a >= 90 -> ATF_WARM_MS
            else -> null
        }
    }

    /**
     * The stream's run between two transmission reads: [base] as it was, at least [TCU_GAP_MS] on a fragile ROM
     * ([TCU_GAP_GRAPHS_MS] with [graphs] on the screen). A ROM with a learnt restart pause ([pauseMs], [RestartPause])
     * pays it at every read, so its reads are that much rarer: the pause is kept over drives and [fragile] is not, and
     * 1.0-beta20 and 21 read the transmission every 3 s with 2 s of silence after each (SVCDLGHS, NBRM9WKE: 0.9 s of
     * values in every 3.4). [atfGapMs]: hot oil wants it sooner than all that ([StreamCare.atfGapMs]).
     */
    fun tcuGapMs(base: Long, fragile: Boolean, pauseMs: Long = 0L, graphs: Boolean = false, calm: Boolean = false, atfGapMs: Long? = null): Long {
        val spared = maxOf(base, pauseMs * PAUSE_SHARE)
        val gap = if (fragile) maxOf(spared, if (calm) TCU_GAP_CALM_MS else if (graphs) TCU_GAP_GRAPHS_MS else TCU_GAP_MS) else spared
        return if (atfGapMs == null) gap else minOf(gap, maxOf(base, atfGapMs))
    }
}

/** How fast the oil of an automatic can warm up: tells a climb from a garbled byte. */
object AtfRise {
    /** Worth a closer look, °C a minute: towing, sand, a long climb. */
    const val FAST_C_MIN = 3L
    /**
     * A climb faster than this is doubted and read again; the readings are whole degrees, hence [SLACK_C]. No source: a
     * guard against a garbled byte, not a limit. After a long pause nearly any leap would pass, so [MAX_MS] of it count.
     */
    const val MAX_C_MIN = 12L
    private const val SLACK_C = 3
    private const val MAX_MS = 120_000L

    /** From [before] to [after] in [ms]: a climb the oil of a gearbox can make. */
    fun believable(before: Int, after: Int, ms: Long): Boolean = after - before <= SLACK_C + MAX_C_MIN * ms.coerceIn(0L, MAX_MS) / 60_000L
}

/**
 * Requests an ECU lets pass although the line carried them whole (our echo came back), the next one answered: bytes lost
 * on its side, not a mute. [ENOUGH] of the last [WINDOW] requests make its ROM one that loses them ([lossy]) for the
 * drive: UPS9HPYF's Legacy GT 2004 (3C04504316) lost 15 of 176, where MM4VK3FK lost 3 of 1021 and most cars none. The
 * A41009's ROMs count as such from the start ([StreamCare.KNOWN_FRAGILE]).
 */
internal class LostRequests(private val clock: () -> Long) {
    private class Seen { val last = ArrayDeque<Boolean>(); var lossyAtMs: Long? = null }
    private val roms = HashMap<String, Seen>()

    /**
     * The ECU of [rom] answered a request after it had let [lostBefore] of them pass. [MUTE_FROM] and more in a row are a
     * mute and count for nothing. True when this shows the ROM to be one that loses them, for the log.
     */
    @Synchronized
    fun answered(rom: String, lostBefore: Int = 0): Boolean {
        val s = roms.getOrPut(rom.uppercase()) { Seen() }
        val lost = lostBefore in 1 until MUTE_FROM
        if (lost) repeat(lostBefore) { s.last.addLast(true) }
        s.last.addLast(false)
        while (s.last.size > WINDOW) s.last.removeFirst()
        if (!lost || s.last.count { it } < ENOUGH) return false
        val was = lossy(rom)
        s.lossyAtMs = clock()
        return !was
    }

    @Synchronized
    fun lossy(rom: String): Boolean = rom.uppercase() in StreamCare.KNOWN_FRAGILE ||
        roms[rom.uppercase()]?.lossyAtMs?.let { MuteMemory.recent(it, clock()) } == true

    companion object {
        const val WINDOW = 100
        const val ENOUGH = 3
        const val MUTE_FROM = 5
    }
}

/**
 * How much of a watched list each ECU streams beside the guard's few, as the search in [StreamExtras] found it, kept over
 * restarts of the app ([load]/[save]: "ROM:list=ok/bad@ms,…"). Until 1.0-beta37 it was known only within one run, and
 * the search was made over again after each start: SVCDLGHS (2026-12-28) had four pauses of one to 2.6 s in the first
 * minute of a drive. A silence in it may have been the ECU's own, so it is made anew after [KEEP_MS], after a stream
 * without a single frame ([forget]) and when the driver turns the fast poll on again ([clear]).
 */
internal class StreamMoreMemory(load: () -> String = { "" }, private val save: (String) -> Unit = { }, private val clock: () -> Long = { System.currentTimeMillis() }) {
    private data class Found(val ok: Int, val bad: Int, val atMs: Long)

    private val lists = LinkedHashMap<String, Found>().also { m ->
        load().split(',').forEach { e -> RECORD.matchEntire(e)?.destructured?.let { (key, ok, bad, at) ->
            m[key] = Found(ok.toIntOrNull() ?: return@forEach, bad.toIntOrNull() ?: return@forEach, at.toLongOrNull() ?: return@forEach)
        } }
    }

    private fun key(rom: String, addrs: IntArray) = rom.uppercase() + ":" + Integer.toHexString(addrs.sorted().hashCode())

    // either way: a head unit's clock may start years back, and be set by the GPS later
    private fun fresh(f: Found) = kotlin.math.abs(clock() - f.atMs) <= KEEP_MS

    /** How many addresses more [rom] streamed and the fewest it was silent to (0: none known); null: not known. */
    @Synchronized
    fun of(rom: String, addrs: IntArray): Pair<Int, Int>? = lists[key(rom, addrs)]?.takeIf(::fresh)?.let { it.ok to it.bad }

    @Synchronized
    fun found(rom: String, addrs: IntArray, ok: Int, bad: Int) {
        if (ok <= 0 && bad <= 0) return
        val k = key(rom, addrs)
        lists[k]?.let { if (it.ok == ok && it.bad == bad && fresh(it)) return }
        lists.remove(k)
        lists[k] = Found(ok, bad, clock())
        // the longest unchanged ones go first, whatever the clock said then
        while (lists.size > MAX) lists.remove(lists.keys.first())
        persist()
    }

    @Synchronized
    fun forget(rom: String) { if (lists.keys.removeAll { it.substringBefore(':') == rom.uppercase() }) persist() }

    @Synchronized
    fun clear() { if (lists.isNotEmpty()) { lists.clear(); persist() } }

    private fun persist() = save(lists.entries.joinToString(",") { (k, f) -> "$k=${f.ok}/${f.bad}@${f.atMs}" })

    companion object {
        const val KEEP_MS = 14 * 86_400_000L
        const val MAX = 8
        private val RECORD = Regex("([^:=,]+:[0-9a-f]+)=(\\d+)/(\\d+)@(\\d+)")
    }
}

/**
 * The pause before a stream is started again after an interruption, learnt per ROM: some ECUs may want the line quiet
 * before it. Each silent restart moves the ROM one step up [STEPS]; frames after a restart keep the step it is on. Kept
 * over drives ([load]/[save]: "ROM=ms,…"), a step only once the ECU has come back after it ([kept]): a head unit that
 * goes off with the key kills the app in the middle of the silence, and until beta27 the step the key had made was
 * already saved (MM4VK3FK: 300 to 1000 ms over one key-off; NBRM9WKE: 2 s before every restart of a stream that had
 * started 127 times of 128 without any). Not used on an ECU known to lose requests ([LostRequests]): it doesn't help it.
 *
 * [PROVEN] restarts with frames in a row try one step less ([relax]), except on the known fragile ROMs: a silence with
 * another cause left its pause for good. A step tried so and found too short is never tried again ("ROM=ms!").
 */
internal class RestartPause(load: () -> String = { "" }, private val save: (String) -> Unit = { }) {
    /** ROMs whose step below the one they are on has been tried and fell silent: they stay (first: [pauses] fills it). */
    private val held = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    private val pauses = java.util.concurrent.ConcurrentHashMap<String, Long>().also { m ->
        load().split(',').forEach { e ->
            val v = e.substringAfter('=', "")
            val ms = v.removeSuffix("!").toLongOrNull() ?: return@forEach
            val rom = e.substringBefore('=').trim()
            if (rom.isNotEmpty() && ms in STEPS) { m[rom] = ms; if (v.endsWith("!")) held += rom }
        }
    }
    /** Restarts with frames in a row at the step each ROM is on (see [relax]). */
    private val proven = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** ROMs whose step came down by [relax] and has not been proven yet. */
    private val trial = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    /** ROMs [held] since their last step, taken back with it (see [forget]). */
    private val heldByStep = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    /** ROMs whose pause has been told in the log as working, once a run. */
    private val told = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    /** The last pause of each ROM that is known to be right, while the steps made since are not known to be the ECU's (see [kept], [forget]). */
    private val stepFrom = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun pauseMs(rom: String): Long = pauses[rom] ?: 0L

    /** A restart of [rom]'s stream fell silent: the next one waits longer. Returns the new pause, not saved yet (see [kept]). */
    fun silent(rom: String): Long {
        proven.remove(rom)
        if (trial.remove(rom) && held.add(rom)) heldByStep += rom else heldByStep.remove(rom)
        val now = pauseMs(rom)
        val next = STEPS.firstOrNull { it > now } ?: STEPS.last()
        if (next != now) { stepFrom.putIfAbsent(rom, now); pauses[rom] = next; told.remove(rom) }
        return next
    }

    /** The ECU came back after that silent restart (frames, or the mute brought back): the step stays. */
    fun kept(rom: String) { if (stepFrom.remove(rom) != null) { heldByStep.remove(rom); persist() } }

    /**
     * The silent restarts since the last [kept] were not the ECU's: it never came back (the key turned off on a unit with
     * no ACC broadcast, a cable on the battery's pin 16 echoing on; see StreamRestarts.forget). The step goes: kept, three
     * key-offs over three drives put 2 s before every restart of that ROM's stream for good, at every transmission read.
     */
    fun forget(rom: String) {
        val before = stepFrom.remove(rom) ?: return
        if (heldByStep.remove(rom)) held.remove(rom)
        if (before > 0) pauses[rom] = before else pauses.remove(rom)
        told.remove(rom)
        persist()
    }

    /** Frames came after a restart of [rom]: true the first time a pause has done it (for the log). */
    fun framed(rom: String): Boolean = pauseMs(rom) > 0 && told.add(rom)

    /**
     * Frames came after a restart of [rom]: the [PROVEN]-th in a row at this pause takes it one step down. The new pause
     * then, null while it stays.
     */
    fun relax(rom: String): Long? {
        val now = pauseMs(rom)
        if (now == 0L || rom in held || rom.uppercase() in StreamCare.KNOWN_FRAGILE) return null
        val n = (proven[rom] ?: 0) + 1
        if (n < PROVEN) { proven[rom] = n; return null }
        proven.remove(rom); told.remove(rom)
        val next = STEPS.last { it < now }
        if (next > 0) pauses[rom] = next else pauses.remove(rom)
        trial += rom
        persist()
        return next
    }

    /** Every ROM's pause as far as it is known to be right: a step still open goes in as what it was made from. */
    private fun persist() = save(pauses.entries.map { (rom, ms) -> rom to (stepFrom[rom] ?: ms) }.filter { it.second > 0 }
        .joinToString(",") { (rom, ms) -> "$rom=$ms${if (rom in held && rom !in heldByStep) "!" else ""}" })

    companion object {
        /** Restarts in a row with frames that a shorter pause is tried after. */
        const val PROVEN = 5
        val STEPS = listOf(0L, 300L, 1000L, 2000L)
    }
}

/**
 * What each way of polling has given per ROM, in ECU samples a second over the time spent in it, the mutes and their
 * recovery included: an exponential average over windows of [WINDOW_MS]. [at] is called each round of the poll with
 * the mode it is in; the time since the last call goes to the mode of that call (so a mute and its recovery count
 * against the mode it happened in), [sample] counts a sample. A gap longer than [MAX_GAP_MS] (the car stood, the
 * service restarted) counts for nothing. Kept over drives ([load]/[save]: "ROM:stream:plain;…", -1 for not known).
 */
internal class ModeScore(load: () -> String = { "" }, private val save: (String) -> Unit = { }) {
    private class Rates(var stream: Double = -1.0, var plain: Double = -1.0)
    private class Acc { var ms = 0L; var n = 0.0 }

    private val rates = HashMap<String, Rates>().also { m ->
        load().split(';').forEach { e ->
            val p = e.split(':')
            if (p.size == 3 && p[0].isNotBlank()) m[p[0]] = Rates(p[1].toDoubleOrNull() ?: -1.0, p[2].toDoubleOrNull() ?: -1.0)
        }
    }
    private val acc = HashMap<Pair<String, Boolean>, Acc>()
    private var lastRom = ""
    /** The mode of the round going on; null: one that counts to neither (see [at]). */
    private var lastMode: Boolean? = null
    private var lastMs = -1L

    /**
     * A round of the poll of [rom] in [stream] mode at [now] (elapsed ms); the round before took the time since, in its
     * mode. [stream] null: this round counts to neither, its time and its sample left out: a side job's reads on the
     * link (RomProbe), the dyno's short list, the wait for the codes' start-up look. A RomProbe read counted as the
     * stream's (the loop's mode stayed «fast» while it read plain) and pulled the stream's rate down.
     */
    @Synchronized
    fun at(rom: String, stream: Boolean?, now: Long) {
        val last = lastMode
        if (lastMs >= 0 && lastRom == rom && last != null) {
            val d = now - lastMs
            if (d in 0..MAX_GAP_MS) add(rom, last, d, 0.0)
        }
        lastRom = rom; lastMode = stream; lastMs = now
    }

    /**
     * One sample delivered in the mode of the last [at] (none counted in a round of neither): [share] of the whole list
     * where only a part of it was asked for (SlowPoll). Counted as whole ones, five short rounds a second beat a stream of
     * everything seven times a second, on an ECU whose stream was the better by far.
     */
    @Synchronized
    fun sample(share: Double = 1.0) { val m = lastMode ?: return; if (lastMs >= 0) add(lastRom, m, 0, share) }

    private fun add(rom: String, stream: Boolean, ms: Long, n: Double) {
        val a = acc.getOrPut(rom to stream) { Acc() }
        a.ms += ms; a.n += n
        if (a.ms < WINDOW_MS) return
        val rate = a.n * 1000.0 / a.ms
        a.ms = 0; a.n = 0.0
        val r = rates.getOrPut(rom) { Rates() }
        val old = if (stream) r.stream else r.plain
        val new = if (old < 0) rate else old * (1 - WEIGHT) + rate * WEIGHT
        if (stream) r.stream = new else r.plain = new
        save(rates.entries.joinToString(";") { "${it.key}:${fmt(it.value.stream)}:${fmt(it.value.plain)}" })
    }

    private fun fmt(v: Double) = if (v < 0) "-1" else "%.2f".format(java.util.Locale.ROOT, v)

    /** Samples a second in [stream] mode for [rom], null while not known. */
    @Synchronized
    fun rate(rom: String, stream: Boolean): Double? = rates[rom]?.let { if (stream) it.stream else it.plain }?.takeIf { it >= 0 }

    /**
     * True when the stream has given at least [BETTER] times what plain requests have, false when it has given less than
     * they have, null while either is unknown or in between (the switch then is left to the old rules).
     */
    @Synchronized
    fun preferStream(rom: String): Boolean? {
        val s = rate(rom, true) ?: return null
        val p = rate(rom, false) ?: return null
        return when {
            s >= p * BETTER && s > 0 -> true
            s < p -> false
            else -> null
        }
    }

    /** For the log: "stream X/s, plain Y/s". */
    fun describe(rom: String): String =
        "stream ${rate(rom, true)?.let { "%.1f".format(java.util.Locale.ROOT, it) } ?: "?"}/s, plain ${rate(rom, false)?.let { "%.1f".format(java.util.Locale.ROOT, it) } ?: "?"}/s"

    companion object {
        const val WINDOW_MS = 20_000L
        const val MAX_GAP_MS = 30_000L
        const val WEIGHT = 0.3
        const val BETTER = 2.0
    }
}

/**
 * How long a mute of an ECU is remembered for starting the next recovery early (EcuService.muteEarly): a drive, as
 * [StreamRestarts.DRIVE_GAP_MS] counts one. Elapsed-time clock: a head unit that boots with its clock at 01-01 and sets
 * it later (NTKFT86J) must not end or stretch it.
 */
object MuteMemory {
    const val DRIVE_MS = 30 * 60_000L

    /** A mute at [atMs] still counts at [nowMs] (both SystemClock.elapsedRealtime). */
    fun recent(atMs: Long, nowMs: Long): Boolean = nowMs - atMs in 0..DRIVE_MS

    /** A silence the ECU answered again within this long (a reconnect's init) was a mute, not the key. */
    const val CONFIRM_MS = 60_000L
}

/**
 * The mutes of each ROM this drive, for EcuService.muteEarly. Only real ones: the ECU answered again after it, the
 * recovery bringing it back ([back]) or the next connection's init within [MuteMemory.CONFIRM_MS] ([answered]). Up to
 * 1.0-beta20's review every recovery tried counted, the ignition turned off among them: after a stop at a shop the key-
 * off ladder of the drive before made the next key-off start its recovery a second after the silence.
 */
internal class MuteSeen(private val clock: () -> Long) {
    private val seen = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val tried = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** A recovery of [rom]'s silence starts: a mute or the key, not known yet. */
    fun trying(rom: String) { tried[rom] = clock() }

    /** The recovery brought the ECU back: a mute. */
    fun back(rom: String) { tried.remove(rom)?.let { seen[rom] = it } ?: run { seen[rom] = clock() } }

    /** [rom] answered an init: a recovery that failed shortly before was a mute all the same (the reconnect did it). */
    fun answered(rom: String) {
        val at = tried.remove(rom) ?: return
        if (clock() - at in 0..MuteMemory.CONFIRM_MS) seen[rom] = at
    }

    /** [rom] went mute earlier in this drive. */
    fun recent(rom: String): Boolean = seen[rom]?.let { MuteMemory.recent(it, clock()) } == true
}

/**
 * The stream's decisions in the poll loop, apart from the line: EcuService asks these at the same points, and
 * StreamReplayTest replays the A41009 drives of the logs (B73CBUF9, Q5255HMQ, Z259PJUQ) through them.
 */
internal object StreamPlan {
    /** Silent restarts in a row with not one frame between them: the stream goes for the connection whatever the score. */
    const val SILENT_IN_ROW_MAX = 3

    /**
     * The stream stopped for the watched parameters read apart (left out of it, or not answering): this often at most.
     * Every 10 s till beta23, a hole of 0.8–1 s in the values each time (4QGQ9K3N, 2026-12-23).
     */
    const val WATCH_APART_MS = 30_000L

    /**
     * At a start of the stream the watched ones read apart are read again when that was [sinceMs] ago, or are a new list.
     * Not in a stop for the codes ([codesStop]): the two together are a hole in the graphs (see [CodeParts]).
     */
    fun watchAtStart(sinceMs: Long, newList: Boolean, codesStop: Boolean = false): Boolean = newList || (sinceMs >= WATCH_AT_START_MS && !codesStop)
    /**
     * Whether a start reads watched ones apart: those not in the stream at all ([inStream] false), or the few [leftOut] of
     * it because a request carries 64 addresses. The running stream is stopped for both ([watchApartDue]); up to beta36 the
     * start read only the first, so the second were due again after every frame (746T4Z4J, 2026-12-29: 75 values a minute).
     */
    fun apartAtStart(inStream: Boolean, leftOut: Boolean, sinceMs: Long, newList: Boolean, codesStop: Boolean = false): Boolean =
        (!inStream || leftOut) && watchAtStart(sinceMs, newList, codesStop)
    /** Just under the shortest usual gap of the transmission's turns ([TcuCalm.EVENT_GAP_MS]): each of those brings them too. */
    const val WATCH_AT_START_MS = 14_000L

    /**
     * The running stream is to be stopped now for the watched parameters ([watchApart]: some are left out of it or
     * don't answer), [sinceMs] after they were last read: every [WATCH_APART_MS], but on a fragile ROM only with the
     * transmission's turn, at most every [StreamCare.TCU_GAP_MS]. Z259PJUQ (2F04207006, beta20, 2026-12-20 07:44–07:47)
     * had its 13 watched ones out of the stream after a silence: the stream stopped every 10 s for them, each restart
     * after the learnt 2 s pause, and at 07:47:34 one restart fell silent for good (plain requests, ~1 sample a
     * second, for the rest of the drive). Every start reads them anyway (the transmission's turn, a mute). The guard's
     * knock and boost roles stay in the stream meanwhile (StreamExtras.guardIn), so the knock beeps don't wait a minute.
     */
    fun watchApartDue(watchApart: Boolean, sinceMs: Long, fragile: Boolean, pauseMs: Long = 0L, withTcu: Boolean = false): Boolean =
        watchApart && sinceMs > StreamCare.tcuGapMs(if (withTcu) WATCH_WITH_TCU_MS else WATCH_APART_MS, fragile, pauseMs)

    /**
     * The same where the transmission is read ([withTcu] above): its turn stops the stream every 15 to 45 s anyway, and the
     * watched ones are read in that stop ([watchAtStart]). A stop of their own only when no turn came for this long.
     * 4QGQ9K3N on beta27 (log of 2026-12-25, 00:36-00:47 by its clock): its ECU streams 35 addresses and is silent to 46,
     * so 23 watched ones were read apart, and 19 stops of 64 were for them alone, seconds from one for the transmission.
     */
    const val WATCH_WITH_TCU_MS = 60_000L

    /** The stream that came up only with the short list ([short], see [shortStart]) and has run [ranMs]: started anew with the whole one. */
    fun fullAgainDue(short: Boolean, ranMs: Long): Boolean = short && ranMs >= FULL_AGAIN_MS
    const val FULL_AGAIN_MS = 20_000L

    /** At a connection: [off] no stream; [byScore] its restarts fell silent this drive, but the score says stream. */
    data class Start(val off: Boolean, val byScore: Boolean)

    fun atConnection(restartsOff: Boolean, usbGuilty: Boolean, never: Boolean, prefer: Boolean?): Start {
        val byScore = restartsOff && !usbGuilty && !never && prefer == true
        return Start((restartsOff && !byScore) || usbGuilty || never, byScore)
    }

    enum class AfterSilent {
        /** Not counted (the key, a first mute going on): nothing changes. */
        NOT_COUNTED,
        /** Counted, the stream goes on (the transmission less often, the next restart after a pause). */
        NOTED,
        /** Counted to the limit, but plain requests give this ECU far less ([ModeScore]): the stream stays. */
        STAYS,
        /** Plain requests for this ROM this drive. */
        OFF,
    }

    /** A silent stream restart: [n] this drive's count with it (0: not counted), [prefer] ModeScore's say, [inRow] see [SILENT_IN_ROW_MAX]. */
    fun afterSilent(n: Int, prefer: Boolean?, inRow: Int): AfterSilent = when {
        n >= StreamRestarts.MAX && prefer == true && inRow < SILENT_IN_ROW_MAX -> AfterSilent.STAYS
        n >= StreamRestarts.MAX || inRow >= SILENT_IN_ROW_MAX -> AfterSilent.OFF
        n > 0 -> AfterSilent.NOTED
        else -> AfterSilent.NOT_COUNTED
    }

    /** A mute brought back on plain requests that the restarts turned on: the stream again when it gives far more. */
    fun streamAgain(fast: Boolean, offByRestarts: Boolean, fastPollOn: Boolean, prefer: Boolean?): Boolean =
        !fast && offByRestarts && fastPollOn && prefer == true

    /**
     * The transmission's turn after a frame (its request stops the stream): [baseGapMs] apart, three minutes on a fragile
     * ECU, one with its oil hot ([atfGapMs], see [StreamCare.atfGapMs]).
     */
    fun tcuInStream(now: Long, lastTcuMs: Long, baseGapMs: Long, fragile: Boolean, manual: Boolean, pauseMs: Long = 0L, graphs: Boolean = false, calm: Boolean = false, atfGapMs: Long? = null): Boolean =
        !manual && now - lastTcuMs >= StreamCare.tcuGapMs(baseGapMs, fragile, pauseMs, graphs, calm, atfGapMs)

    /**
     * The transmission can wait ([StreamCare.TCU_GAP_CALM_MS]): nothing of it is [shown], its oil was at [atfC] when last
     * read, far from hot, its lamp off, and the car rolls on at a road speed. Slow going (snow, sand, a jam) heats the oil
     * in minutes and keeps the usual gap, and so does an oil not read yet. From 70° also one still [climbing]
     * ([TcuCalm.climbing]): 80° at 4 °C a minute more is 120° ten minutes later.
     */
    fun tcuCanWait(shown: Boolean, atfC: Int?, lamp: Boolean, speedKmh: Int?, climbing: Boolean = false): Boolean =
        !shown && !lamp && atfC != null && atfC < (if (climbing) 70 else 85) && (speedKmh ?: 0) >= 40

    /** The margin over the wire time for the first frame, and over three frames of a running stream. */
    const val FIRST_FRAME_MARGIN_MS = 200L
    const val NEXT_FRAME_MARGIN_MS = 100L
    /** The dyno's short list: three of its frames are less than a stall of a head unit. */
    const val NEXT_FRAME_MIN_MS = 250L
    /** The wait for the first frame of an ECU not known to stream, as it always was. */
    const val FIRST_EVER_MS = 1500L
    /** The bytes of our start of [addrs] addresses and of one frame, at 4800 baud. */
    private fun startMs(addrs: Int) = (3L * addrs + 7 + addrs + 6) * 10_000 / 4800
    private fun frameMs(addrs: Int) = (addrs + 6L) * 10_000 / 4800 + 6

    /**
     * How long to wait for a frame of a stream of [addrs] addresses that has given [run] since its start: three frames
     * and a little while it runs (over that by itself: never in 14 220 s of the logs' streams), the start's bytes and the
     * frame's for the first one (31 addresses: 0.49 s). 1.5 s, as it was for all of them, only for an ECU that has not
     * been seen to stream ([seen]) nor is known to lose requests ([lossy]), on its last try ([tries]: starts sent again
     * so far).
     */
    fun frameWaitMs(addrs: Int, run: Int, tries: Int, seen: Boolean, lossy: Boolean): Long = when {
        run > 0 -> (3 * frameMs(addrs) + NEXT_FRAME_MARGIN_MS).coerceAtLeast(NEXT_FRAME_MIN_MS)
        seen || lossy || tries < RESENDS -> startMs(addrs) + FIRST_FRAME_MARGIN_MS
        else -> FIRST_EVER_MS
    }

    /** How often a start with no frame is sent again before anything is made of the silence: any ECU once, one that loses requests four times. */
    const val RESENDS = 1
    const val RESENDS_LOSSY = 4

    /**
     * A start of the stream got no frame though the line [carried] it: sent again now ([tries] so far). A lost byte, not a
     * mute: counted neither against the ECU nor for a longer pause.
     */
    fun startAgain(tries: Int, lossy: Boolean, carried: Boolean): Boolean = carried && tries < (if (lossy) RESENDS_LOSSY else RESENDS)

    /**
     * The start with [tries] silent ones before it goes with the short list ([SHORT_STREAM] addresses at most: the regular
     * ones and the guard's few). Every byte less is a chance more: 42 of 100 are lost with 31 addresses, 28 with 20. Not
     * from the first one: the values the driver ticked would be minutes old until the next restart.
     */
    fun shortStart(tries: Int): Boolean = tries >= SHORT_FROM
    const val SHORT_FROM = 3
    const val SHORT_STREAM = 20

    /** What is left of a restart's learnt [pauseMs] when the line has been quiet for [silentMs] already: it wants the quiet, not the wait. */
    fun restLeft(pauseMs: Long, silentMs: Long): Long = (pauseMs - silentMs.coerceAtLeast(0L)).coerceIn(0L, maxOf(pauseMs, 0L))

    /** A stream with no frame at all from an ECU that is known to stream is tried again this long after it. */
    const val NO_STREAM_RETRY_MS = 15_000L

    /**
     * A connection's first stream gave no frame ([sinceMs] ago) and plain requests go on: tried again when [prefer] says
     * the stream has given this ECU far more. Z259PJUQ (2F04207006) reconnected at 19:51 into a mute, its first stream was
     * silent, and that was taken for «doesn't stream»: 40 min at a sample a second after 12 a second. A minute's wait
     * till beta24: on 2026-12-24 the same car went mute on plain requests three times within each (0.8 samples a second).
     */
    fun retryNoStream(prefer: Boolean?, sinceMs: Long): Boolean = prefer == true && sinceMs >= NO_STREAM_RETRY_MS

    /**
     * Before the stream (re)starts, the line quiet anyway: a fragile ECU's transmission turn when it is due, so the first
     * one doesn't stop the stream right after its first frame (it did at every connection, Z259PJUQ 2026-12-03).
     */
    fun tcuBeforeStart(now: Long, lastTcuMs: Long, baseGapMs: Long, fragile: Boolean, manual: Boolean, atfGapMs: Long? = null): Boolean =
        fragile && tcuInStream(now, lastTcuMs, baseGapMs, fragile, manual, atfGapMs = atfGapMs)
}
