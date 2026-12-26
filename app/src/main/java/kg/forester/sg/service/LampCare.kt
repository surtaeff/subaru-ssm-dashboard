package kg.forester.sg.service

import kg.forester.sg.data.Mono

/**
 * Cars whose ABS and DCCD lamps have lit with «Быстрый опрос» ([lampRom]). Why they light is not known: on MM4VK3FK the
 * stream lit them in two starts of three, plain requests in none of five, and no byte of ours went to those units. While
 * they are lit the ABS may not work, so there the switch is off till the driver turns it on himself.
 */
object LampCare {
    /** The choice saved for «Быстрый опрос» goes once on a listed ROM: it was made before this was known. */
    fun clearDue(rom: String, done: Boolean): Boolean = lampRom(rom) && !done

    /** An Impreza STI by its ROM's name (EcuIds), not an automatic: its centre differential has the DCCD unit and lamp. */
    fun dccd(car: String?): Boolean =
        car != null && Regex("\\bSTI\\b", RegexOption.IGNORE_CASE).containsMatchIn(car) &&
            !car.contains("Forester", ignoreCase = true) && !car.trim().endsWith(" AT")

    /** Whether the driver is asked about the lamps under the switch. */
    fun marksShown(rom: String, car: String?, fastPoll: Boolean): Boolean = lampRom(rom) || (fastPoll && dccd(car))
}

/**
 * The driver's mark «лампы горят» / «не горят» with what decides it: how long the engine has run and when the stream
 * started against it. The first three starts looked like a matter of the first minute (lit with the stream 0 and 31 s
 * after the engine's start, not after 84 s); the next ones lit after 82 to 87 s too (MM4VK3FK, 2026-12-26), so it isn't.
 */
class LampLog(private val clock: () -> Long = { Mono.ms() }) {
    private var lastMs = 0L
    private var engineMs = 0L
    /** The engine was seen standing before [engineMs]: that is its start, not only the first sample of a running one. */
    private var startSeen = false
    private var standing = false
    private var streamMs = 0L
    private var streamEndMs = 0L
    /** The stream's first moment in this run of the engine. */
    private var firstStreamMs = 0L

    /** Every sample's [rpm]; a long break between them says nothing of the engine meanwhile. */
    @Synchronized fun sample(rpm: Int?) {
        val now = clock()
        if (lastMs != 0L && now - lastMs > GAP_MS) { engineMs = 0L; standing = false; firstStreamMs = 0L }
        lastMs = now
        if (rpm == null) return
        if (rpm <= 0) { engineMs = 0L; standing = true; firstStreamMs = 0L; return }
        if (engineMs == 0L) {
            engineMs = now
            startSeen = standing
            if (streamMs != 0L) firstStreamMs = now
        }
        standing = false
    }

    @Synchronized fun streamOn() {
        streamMs = clock()
        if (engineMs != 0L && firstStreamMs == 0L) firstStreamMs = streamMs
    }

    @Synchronized fun streamOff() {
        if (streamMs == 0L) return
        streamMs = 0L
        streamEndMs = clock()
    }

    /** The journal's line for a mark. */
    @Synchronized fun line(lit: Boolean): String {
        val now = clock()
        fun s(from: Long) = "${(now - from) / 1000} s"
        val engine = when {
            engineMs == 0L -> "engine not running"
            startSeen -> "engine started ${s(engineMs)} ago"
            else -> "engine running for ${s(engineMs)} at least (its start not seen)"
        }
        val stream = when {
            streamMs != 0L -> "stream on for ${s(streamMs)}"
            streamEndMs != 0L -> "stream off for ${s(streamEndMs)}"
            else -> "no stream in this run"
        }
        val first = if (firstStreamMs == 0L || engineMs == 0L) "" else
            ", first in this engine run ${(firstStreamMs - engineMs) / 1000} s after ${if (startSeen) "its start" else "its first sample"}"
        return "lamps: ABS/DCCD ${if (lit) "LIT" else "not lit"} (the driver's mark), $engine, $stream$first"
    }

    companion object {
        const val GAP_MS = 10_000L
        /** The one the service writes and the settings read. */
        val state = LampLog()
    }
}
