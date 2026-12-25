package kg.forester.sg.data

import java.util.concurrent.ConcurrentHashMap

/**
 * How long ago each of the engine unit's watched values ([Repo.rrValues]) was read. An ECU that is silent to a stream with
 * all of them has the rest read apart, every 15 to 45 s, and until 1.0-beta28 the number of that moment stood as if of now:
 * the left AVCS angle of 4QGQ9K3N showed 0–1° beside a right one that moved (2026-12-25), its log had 11° and 25° too.
 *
 * Only what moves within seconds is noted (EcuService, Watch.with): a temperature stays as it is. A value never noted
 * (the demo, another protocol, whose lists are read whole) is never old.
 */
object RrAge {
    /** Longer than the calmest turn of the plain requests (SlowPoll), shorter than any read apart from the stream. */
    const val OLD_MS = 7_000L

    /** Two values held against each other (the camshafts' sides) are of one moment only this long. */
    const val SIDES_MS = 4_000L

    private val at = ConcurrentHashMap<String, Long>()

    fun note(ids: Collection<String>, now: Long = Mono.ms()) { for (id in ids) at[id] = now }

    fun old(id: String, afterMs: Long = OLD_MS, now: Long = Mono.ms()): Boolean = at[id]?.let { now - it > afterMs } ?: false

    /** [values] for a row of the log: without those whose last read is not of this row's time. */
    fun fresh(values: Map<String, Double>, now: Long = Mono.ms()): Map<String, Double> =
        if (values.keys.none { old(it, now = now) }) values else values.filterKeys { !old(it, now = now) }

    fun clear() = at.clear()
}
