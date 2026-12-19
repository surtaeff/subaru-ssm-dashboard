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
fun currentCodes(table: List<Pair<Int, Int>>, read: Map<Int, Int>): Int = table.distinct().count { (addr, bit) ->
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
 */
class CodeWatch {
    private var nextMs = Long.MAX_VALUE

    /** [fragile]: the first look right away, before any stream (see the class). */
    fun newConnection(now: Long, fragile: Boolean = false) {
        nextMs = if (fragile) now else now + FIRST_MS
        asked = false
    }

    /**
     * Whether to look now. [streaming]: the ECU's stream is running and the look would stop it; on a [fragile] ECU it
     * waits for the stream to be down, unless the driver asked ([ask]).
     */
    fun due(now: Long, streaming: Boolean = false, fragile: Boolean = false): Boolean =
        asked || (now >= nextMs && !(fragile && streaming))

    fun done(now: Long) {
        asked = false
        nextMs = now + EVERY_MS
    }

    companion object {
        const val FIRST_MS = 8_000L
        const val EVERY_MS = 300_000L

        @Volatile private var asked = false

        /** The codes have just been read or cleared by hand: the icon follows on the next cycle. */
        fun ask() { asked = true }
    }
}
