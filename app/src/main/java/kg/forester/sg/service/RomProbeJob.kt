package kg.forester.sg.service

import android.content.Context
import kg.forester.sg.data.Repo
import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.RomFacts
import kg.forester.sg.ssm.RomProbe
import kg.forester.sg.ssm.RomRaider
import kg.forester.sg.ssm.SsmClient
import kg.forester.sg.ssm.SsmTrace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/**
 * Runs [RomProbe] for a ROM the definitions don't know, beside the polling: it waits for the engine to run a few
 * seconds, then reads a few samples under the link's lock (a whole sample in one hold, so a fast-poll stream stops once
 * a sample, not for every request), and keeps the result per ROM in the settings. Once per ROM: a ROM with nothing found
 * is tried again a week later, at most [RomProbe.RETRIES] times, or when the driver asks. What it finds joins the
 * parameter list by itself (Repo.defsVersion makes the list again).
 */
object RomProbeJob {
    /** What it is doing now, for Настройки; empty when idle. */
    val status = MutableStateFlow("")

    @Volatile private var job: Job? = null
    /** Which [start] the running job belongs to: an old one cancelled late must not clear the new one's status. */
    @Volatile private var generation = 0
    @Volatile private var last: Start? = null

    private class Start(val scope: CoroutineScope, val ctx: Context, val client: SsmClient, val init: EcuInit)

    private const val GAP_MS = 700L
    /** Requests of a sample left unanswered before the sample stops: a refusal costs a timeout each. */
    private const val REFUSALS = 3

    /** At a connection (EcuService): starts the probe if this ROM needs one and it is due. */
    fun start(scope: CoroutineScope, ctx: Context, client: SsmClient, init: EcuInit) {
        job?.cancel()
        job = null
        val gen = ++generation
        status.value = ""
        last = Start(scope, ctx.applicationContext, client, init)
        val rom = init.romId.uppercase()
        if (Repo.settings.demo || client.transport.passive || !RomRaider.needsProbe(ctx, rom)) return
        val old = RomProbe.parse(Repo.settings.romProbe)[rom]
        val now = System.currentTimeMillis()
        if (!RomProbe.due(old, now) && !RomProbe.unseen(old) && !RomProbe.untried(old, RomFacts.iam(rom))) {
            old?.let { SsmTrace.log("rom probe $rom, earlier: ${RomProbe.told(it)}", keep = true) }
            return
        }
        val tries = if (old?.version == RomProbe.VERSION && old.found == null) (old.tries + 1).coerceAtMost(RomProbe.RETRIES) else 1
        val donors = RomRaider.probeDonors(ctx, init, if (client.transport.maxReadAddrs >= RomProbe.CHUNK) RomProbe.DONORS else RomProbe.DONORS_SLOW)
        if (donors.isEmpty()) {
            save(rom, RomProbe.Entry(null, "в базе нет прошивок с тем же процессором и стандартными параметрами для сверки", now, tries = tries, seen = "-"))
            SsmTrace.log("rom probe $rom: no donors")
            return
        }
        SsmTrace.log("rom probe $rom: donors ${donors.joinToString(" ") { it.rom }}")
        job = scope.launch {
            try {
                run(client, rom, donors, tries, gen)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SsmTrace.log("rom probe $rom: $e")
            } finally {
                if (generation == gen) status.value = ""
            }
        }
    }

    /** The driver asked to probe [rom] again: the old result goes, and the probe starts now if that ECU is connected. */
    fun again(rom: String) {
        // the running probe's result, if it comes in after this, is the old one: dropped (see save)
        ++generation
        edit { it.remove(rom.uppercase()); true }
        Repo.defsVersion.value++
        val l = last ?: return
        if (l.init.romId.equals(rom, ignoreCase = true) && EcuLink.client === l.client) start(l.scope, l.ctx, l.client, l.init)
    }

    /** The driver switched what was found for [rom] on or off. */
    fun setOff(rom: String, off: Boolean) {
        val changed = edit { m ->
            val e = m[rom.uppercase()] ?: return@edit false
            m[rom.uppercase()] = e.copy(off = off)
            true
        }
        if (changed) Repo.defsVersion.value++
    }

    /** A probe's result for [rom]; dropped when [gen] is no longer the running start (cancelled, or «Подобрать заново» since). */
    private fun save(rom: String, e: RomProbe.Entry, gen: Int = generation) {
        if (!edit { m -> if (gen != generation) false else { m[rom] = e; true } }) return
        Repo.defsVersion.value++
    }

    /**
     * Read, change and write [Settings.romProbe] as one step. The UI's switch and «Подобрать заново» (main thread) and the
     * probe's result (its coroutine) each wrote the whole map from what they had read: one of two close writes was lost.
     * [change] returns false to leave the setting as it was.
     */
    internal fun edit(change: (MutableMap<String, RomProbe.Entry>) -> Boolean): Boolean = editRaw(
        { Repo.settings.romProbe }, { Repo.settings.romProbe = it }, change)

    private val lock = Any()

    /** [edit] over any [get]/[put] pair: the tests give their own. */
    internal fun editRaw(get: () -> String, put: (String) -> Unit, change: (MutableMap<String, RomProbe.Entry>) -> Boolean): Boolean =
        synchronized(lock) {
            val m = RomProbe.parse(get()).toMutableMap()
            if (!change(m)) return@synchronized false
            put(RomProbe.format(m))
            true
        }

    /**
     * One sample; null when the connection is gone. The lock is taken for each request, not for the sample: one is 20-40
     * requests with 8 donors (about 3-5 s of a 4800 baud line), and held for all of them it froze the live values and
     * the guard's checks that long, nine times over. The mutex is fair, so the poll's read goes in between.
     */
    private suspend fun sample(client: SsmClient, reqs: List<IntArray>): List<ByteArray?>? {
        var refused = 0
        val out = ArrayList<ByteArray?>(reqs.size)
        for (r in reqs) {
            if (refused >= REFUSALS) { out += null; continue }
            val got = EcuLink.mutex.withLock {
                if (EcuLink.client !== client) return null
                runCatching { client.read(r) }.getOrNull()
            }
            if (got == null) refused++
            out += got
        }
        return out
    }

    private suspend fun run(client: SsmClient, rom: String, donors: List<RomProbe.Donor>, tries: Int, gen: Int) {
        status.value = "Прошивки $rom нет в базе: адреса обучения и IAM подберу по похожим прошивкам, когда двигатель поработает несколько секунд"
        // the engine running steadily: the anchors need it (MAP, load and the injector pulse say nothing with it stopped)
        var since = 0L
        while (true) {
            if (EcuLink.client !== client) return
            val rpm = Repo.live.value.rpm ?: 0
            val now = System.currentTimeMillis()
            since = if (rpm in 600..4000) (if (since == 0L) now else since) else 0L
            if (since != 0L && now - since >= 5_000L) break
            delay(1000)
        }
        status.value = "Подбираю адреса для ROM $rom: сверяю с похожими прошивками"
        // the poll by plain requests meanwhile: each of ours would stop the stream (EcuLink.sideReads)
        EcuLink.sideReads = client
        val out = (try {
            RomProbe.probe(donors, { reqs -> sample(client, reqs) }, RomRaider.standardIam(), RomFacts.iam(rom)) { delay(GAP_MS) }
        } finally {
            if (EcuLink.sideReads === client) EcuLink.sideReads = null
        }) ?: return
        val seen = (RomProbe.tallied(out.tallies) + " " + out.extra).trim()
        SsmTrace.log("rom probe $rom: anchors $seen", keep = true)
        // nothing said either way (the engine stopped meanwhile): no try counted, the next connection probes again
        if (!out.said) return
        val f = out.found
        SsmTrace.log("rom probe $rom: " + (f?.let { "donors ${it.donors}, " + RomProbe.picked(it) } ?: "nothing"), keep = true)
        save(rom, RomProbe.Entry(f, out.why, System.currentTimeMillis(), tries = if (out.mute) RomProbe.RETRIES else tries, seen = seen), gen)
    }
}
