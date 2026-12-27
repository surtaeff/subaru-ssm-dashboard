package kg.forester.sg.service

/**
 * The model's phrase in parts, said while the next one is made: on the Unisoc head units (Q5255HMQ, B73CBUF9) the
 * voice made its sound slower than it plays (223 chars in 15-17 s for 14 s of sound), and every warning began 10-20 s
 * after its event, the whole phrase made before the first word. Now the first part plays as soon as it is made.
 */
object SpeechSplit {
    /** A part no longer than this (a sentence of a warning is 40-120). */
    const val MAX_CHARS = 140
    /** The first part no longer than this: it is what the driver waits for. */
    const val FIRST_MAX_CHARS = 80
    /** A shorter piece goes with its neighbour: the voice's intonation needs a whole clause. */
    const val MIN_CHARS = 20

    private val SENTENCE_END = Regex("(?<=[.!?…])\\s+")
    private val CLAUSE_END = Regex("(?<=[,;:])\\s+|\\s+(?=[—–]\\s)")

    /** [text] (already as the voice gets it, see SpeechText) in parts to make and play one after the other. */
    fun parts(text: String): List<String> {
        val t = text.trim()
        if (t.isEmpty()) return emptyList()
        val sentences = merge(t.split(SENTENCE_END).map { it.trim() }.filter { it.isNotEmpty() })
        val out = ArrayList<String>()
        for (s in sentences) {
            val max = if (out.isEmpty()) FIRST_MAX_CHARS else MAX_CHARS
            if (s.length <= max) out += s else out += byClauses(s, max)
        }
        return merge(out)
    }

    /** A long sentence cut at its commas and dashes, the pieces packed up to [max]; one with none stays whole. */
    private fun byClauses(s: String, max: Int): List<String> {
        val clauses = s.split(CLAUSE_END).map { it.trim() }.filter { it.isNotEmpty() }
        if (clauses.size < 2) return listOf(s)
        val out = ArrayList<String>()
        var cur = ""
        for (c in clauses) {
            val limit = if (out.isEmpty()) max else MAX_CHARS
            cur = when {
                cur.isEmpty() -> c
                cur.length + 1 + c.length <= limit -> "$cur $c"
                else -> { out += cur; c }
            }
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }

    /** Pieces under [MIN_CHARS] joined to the next one (the last to the one before). */
    private fun merge(parts: List<String>): List<String> {
        val out = ArrayList<String>()
        var carry = ""
        for (p in parts) {
            val joined = if (carry.isEmpty()) p else "$carry $p"
            if (joined.length < MIN_CHARS) { carry = joined; continue }
            out += joined; carry = ""
        }
        if (carry.isNotEmpty()) { if (out.isEmpty()) out += carry else out[out.size - 1] = out.last() + " " + carry }
        return out
    }
}

/**
 * How fast a voice makes its sound, per voice: the time to make it over the time it plays (RTF), an exponential
 * average kept over runs ([load]/[save]: "voice=rtf;…"). F87H4RUJ's tablet makes it at 0.47, the Unisoc units at
 * 1.07-1.26. Over [SLOW] the warnings go by the head unit's own voice when it can speak (see [Speech.say]).
 *
 * And whether the unit can carry the voice at all ([heavy]). On 8N9TN2Y8 (Allwinner K2401) Irina took 57 s to load and
 * 91 s for 7.7 s of sound, the screen drew a frame in 1-1.6 s meanwhile, and Android's own system process died twice
 * that morning, once 85 s after such a loading had begun. Such a voice is not loaded again by itself.
 */
class SpeechRtf(load: () -> String = { "" }, private val save: (String) -> Unit = { }) {
    private val rtf = HashMap<String, Double>()
    /** Seconds each voice last took to get into memory, "voice@load" in what is kept. */
    private val loadS = HashMap<String, Double>()

    init {
        load().split(';').forEach { e ->
            val v = e.substringAfter('=', "").toDoubleOrNull() ?: return@forEach
            val id = e.substringBefore('=').trim()
            if (id.isEmpty() || v <= 0) return@forEach
            if (id.endsWith(LOAD_MARK)) loadS[id.removeSuffix(LOAD_MARK)] = v else rtf[id] = v
        }
    }

    /**
     * [voice] made [soundMs] of sound in [madeMs]. Short pieces (under [MIN_SOUND_MS]) say little and are not counted.
     * [anew]: the driver tried the voice in the settings, what was known of it goes.
     */
    @Synchronized
    fun add(voice: String, madeMs: Long, soundMs: Long, anew: Boolean = false) {
        if (soundMs < MIN_SOUND_MS || madeMs < 0) return
        val r = madeMs.toDouble() / soundMs
        val old = rtf[voice].takeIf { !anew }
        rtf[voice] = if (old == null) r else old * (1 - WEIGHT) + r * WEIGHT
        keep()
    }

    /** [voice] took [ms] to get into memory. */
    @Synchronized
    fun loaded(voice: String, ms: Long) {
        loadS[voice] = ms.coerceAtLeast(1L) / 1000.0
        keep()
    }

    private fun keep() = save((rtf.entries.map { it.key to it.value } + loadS.entries.map { it.key + LOAD_MARK to it.value })
        .joinToString(";") { (k, v) -> "$k=${"%.2f".format(java.util.Locale.ROOT, v)}" })

    @Synchronized
    fun of(voice: String): Double? = rtf[voice]

    /** The voice is known to make its sound slower than [SLOW] of real time. */
    fun slow(voice: String): Boolean = (of(voice) ?: 0.0) > SLOW

    /** The unit can't carry this voice: seconds of the whole processor for each second of sound, or half a minute to load. */
    @Synchronized
    fun heavy(voice: String): Boolean = (rtf[voice] ?: 0.0) > HEAVY || (loadS[voice] ?: 0.0) > HEAVY_LOAD_S

    companion object {
        const val SLOW = 0.6
        const val WEIGHT = 0.3
        const val MIN_SOUND_MS = 800L
        /** The slowest unit where the voice is of use makes it at 1.26. */
        const val HEAVY = 3.0
        /** Unisoc units load it in 4.6-5.5 s. */
        const val HEAVY_LOAD_S = 30.0
        private const val LOAD_MARK = "@load"
    }
}

/**
 * Makes the parts one after the other on the calling thread and plays each on a thread of its own as soon as it is
 * made, so the next one is made while the one before plays. The order is kept; a failure to make a part ends the
 * phrase after what is made has played, and is thrown; a failure to play ends it too.
 */
object SpeechPipeline {
    fun <C : Any> run(parts: List<String>, make: (String) -> C?, play: (C) -> Unit) {
        if (parts.isEmpty()) return
        if (parts.size == 1) { make(parts[0])?.let(play); return }
        val q = java.util.concurrent.LinkedBlockingQueue<Any>()
        val end = Any()
        val failed = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val player = Thread({
            try {
                while (true) {
                    val c = q.take()
                    if (c === end) break
                    @Suppress("UNCHECKED_CAST") play(c as C)
                }
            } catch (t: Throwable) { failed.set(t) }
        }, "speech-play").apply { isDaemon = true; start() }
        try {
            for (p in parts) {
                if (failed.get() != null) break
                // offer: the queue has no bound, so it never waits, and an interrupted caller can't make it throw
                make(p)?.let { q.offer(it) }
            }
        } finally {
            // the player's end always goes in: put() threw on a caller with its interrupt flag set (a make() that failed
            // while interrupted), the end was lost and the player thread waited on take() for good, one per phrase
            q.offer(end)
            // the caller interrupted while the parts play: the player stops after its clip, the flag kept for the caller
            var interrupted = false
            while (player.isAlive) try { player.join() } catch (e: InterruptedException) { interrupted = true; player.interrupt() }
            if (interrupted) Thread.currentThread().interrupt()
        }
        failed.get()?.let { throw it }
    }

    /**
     * As [run], with [take] (the audio focus: the music ducked or paused) just before the first part plays and [give]
     * once after the last one, or after a failure. Never while the first part is still being made: up to 1.0-beta19 the
     * focus came with the sound only, and taken before the making it held the music quiet for seconds with nothing said
     * (RTF 1.1 on the Unisoc units). Nothing played, nothing taken.
     */
    fun <C : Any, H : Any> run(parts: List<String>, make: (String) -> C?, play: (C) -> Unit, take: () -> H, give: (H) -> Unit) {
        val held = java.util.concurrent.atomic.AtomicReference<H?>(null)
        try {
            run(parts, make) { c -> if (held.get() == null) held.set(take()); play(c) }
        } finally {
            // the player has been joined: what it took is seen here
            held.get()?.let(give)
        }
    }
}

/** When memory is short (MemoryTrim, the service's onTrimMemory): whether the voice model goes. */
object SpeechMemory {
    /**
     * [loaded] a model in memory, [unused] no phrase for a few seconds (SpeechIdle, pressure), [critical] Android about to
     * kill, [linkUp] the ECU connected (warnings may come any moment: the model stays then, unless [critical]).
     */
    fun unloads(loaded: Boolean, unused: Boolean, critical: Boolean, linkUp: Boolean): Boolean = loaded && unused && (critical || !linkUp)
}
