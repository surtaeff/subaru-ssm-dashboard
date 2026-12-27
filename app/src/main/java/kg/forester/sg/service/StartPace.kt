package kg.forester.sg.service

import kg.forester.sg.ssm.SendPace

/**
 * How the bytes of a stream's start are sent to an ECU that loses some of them ([LostRequests.lossy]), learnt per ROM.
 *
 * The A41009 loses about one byte in 200 of ours with the engine running and one in 1400 with it stopped (6544 requests
 * of four cars): a processor that is late to take a byte before the next one has overwritten it would look like that,
 * and so would noise on the line. If it is the first, a pause between the bytes helps; nothing in the logs says which.
 * So each way of [SendPace] gets [TRIAL] starts by turns, then the one with the most answered is used, every
 * [RECHECK]th start going to the one tried least of those not [FAR] behind. Kept over drives ([load]/[save]: "ROM=way:answered/sent,…;…").
 */
internal class StartPace(load: () -> String = { "" }, private val save: (String) -> Unit = { }) {
    private class Score(var ok: Int = 0, var sent: Int = 0)
    private val roms = HashMap<String, Map<SendPace, Score>>()
    private var starts = 0

    init {
        load().split(';').forEach { e ->
            val rom = e.substringBefore('=').trim()
            if (rom.isEmpty() || '=' !in e) return@forEach
            val s = of(rom)
            e.substringAfter('=').split(',').forEach { w ->
                val way = SendPace.entries.firstOrNull { it.key == w.substringBefore(':') } ?: return@forEach
                val sent = w.substringAfter('/', "").toIntOrNull() ?: return@forEach
                val ok = w.substringAfter(':').substringBefore('/').toIntOrNull() ?: return@forEach
                if (sent in 1..KEPT && ok in 0..sent) s.getValue(way).let { it.ok = ok; it.sent = sent }
            }
        }
    }

    private fun of(rom: String) = roms.getOrPut(rom.uppercase()) { SendPace.entries.associateWith { Score() } }

    /** The way for the next start on [rom]. */
    @Synchronized
    fun next(rom: String): SendPace {
        val s = of(rom)
        starts++
        // by turns, the least tried first; one that has given nothing at all is not tried to the end
        s.entries.filter { (_, v) -> v.sent < TRIAL && !hopeless(v) }.minByOrNull { it.value.sent }?.let { return it.key }
        val best = best(rom)
        // not to a way far behind: it would cost a start in two each time (Z259PJUQ, 2026-12-27: 7 of 14 against 13 of 13).
        // Once the best one does worse the others are near it again, and tried again
        if (starts % RECHECK == 0) s.entries.filter { !hopeless(it.value) && share(it.value) > share(s.getValue(best)) - FAR }.minByOrNull { it.value.sent }?.let { return it.key }
        return best
    }

    /** The way with the most of its starts answered; the usual one unless another is clearly better ([MARGIN]). */
    @Synchronized
    fun best(rom: String): SendPace {
        val s = of(rom)
        val usual = share(s.getValue(SendPace.USUAL))
        val top = s.entries.maxByOrNull { share(it.value) } ?: return SendPace.USUAL
        return if (share(top.value) >= usual + MARGIN) top.key else SendPace.USUAL
    }

    /** A start sent the [way] was [answered] with frames, or let pass. True each [TELL_EVERY]th time, to write the counts down ([describe]). */
    @Synchronized
    fun result(rom: String, way: SendPace, answered: Boolean): Boolean {
        val s = of(rom).getValue(way)
        s.sent++
        if (answered) s.ok++
        // the newer starts weigh more: another cable, other weather
        if (s.sent >= KEPT) { s.sent /= 2; s.ok /= 2 }
        save(roms.entries.mapNotNull { (r, w) ->
            w.entries.filter { it.value.sent > 0 }.takeIf { it.isNotEmpty() }
                ?.joinToString(",", "$r=") { (k, v) -> "${k.key}:${v.ok}/${v.sent}" }
        }.joinToString(";"))
        return of(rom).values.sumOf { it.sent } % TELL_EVERY == 0
    }

    @Synchronized
    fun describe(rom: String): String = of(rom).entries.joinToString(", ") { (k, v) -> "${k.told} ${v.ok} of ${v.sent}" } +
        "; used: ${best(rom).told}"

    private fun hopeless(v: Score) = v.sent >= HOPELESS && v.ok == 0
    private fun share(v: Score) = (v.ok + 1.0) / (v.sent + 2.0)

    companion object {
        const val TRIAL = 16
        const val HOPELESS = 5
        const val RECHECK = 10
        const val KEPT = 120
        const val MARGIN = 0.08
        const val FAR = 0.25
        const val TELL_EVERY = 10
    }
}

/**
 * The start on its way now and what comes of it. The ones let pass are counted only when a later one is answered: with the
 * key turned off nothing is any more, whichever way it was sent, and [MUTE_FROM] in a row are a mute, not lost bytes.
 */
internal class PacedStart(private val pace: StartPace, private val log: (String) -> Unit) {
    private var now: Pair<String, SendPace>? = null
    private val passed = ArrayList<Pair<String, SendPace>>()

    /**
     * The way for a start on [rom]: the usual one but on an ECU that loses requests ([lossy]) by a cable that can do the
     * others ([paces]) with the engine running ([engineOn]; stopped, it loses next to nothing). [whole]: the full list,
     * the short one loses less and is not compared.
     */
    fun begin(rom: String, lossy: Boolean, paces: Boolean, engineOn: Boolean, whole: Boolean): SendPace {
        now = null
        if (!lossy || !paces || !engineOn) return SendPace.USUAL
        if (!whole) return pace.best(rom)
        return pace.next(rom).also { now = rom to it }
    }

    /** The start [answered] with a frame, or let pass although the line carried it. */
    fun end(answered: Boolean) {
        val n = now
        now = null
        if (!answered) {
            if (n != null) passed += n
            if (passed.size >= MUTE_FROM) passed.clear()
            return
        }
        val all = passed.map { it to false } + listOfNotNull(n).map { it to true }
        passed.clear()
        var tell: String? = null
        // and after each one let pass: a drive has few starts, and the last ones were never told of (Z259PJUQ, 2026-12-27)
        for ((s, ok) in all) if (pace.result(s.first, s.second, ok) || !ok) tell = s.first
        tell?.let { log("fast poll: starts answered on ROM $it: ${pace.describe(it)}") }
    }

    /** A new connection: what was not answered on the last one says nothing. */
    fun forget() { now = null; passed.clear() }

    private companion object { const val MUTE_FROM = 5 }
}
