package kg.forester.sg.service

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A USB device has just been attached: ends the search's pause between two looks for a cable. The pause was two seconds
 * whatever happened in it (MM4VK3FK, 2026-12-25: the cable back at 33.4 s, opened at 35.1).
 */
object UsbArrival {
    private val signal = Channel<Unit>(Channel.CONFLATED)

    /** From the broadcast (WakeWatch). */
    fun came() { signal.trySend(Unit) }

    /** Waits [ms], or less when a device comes: [SETTLE_MS] after it. True when one did. */
    suspend fun waitFor(ms: Long): Boolean {
        val came = withTimeoutOrNull(ms) { signal.receive() } != null
        if (came) delay(SETTLE_MS)
        return came
    }

    /** The unit finishes its own reading of the new device first. */
    const val SETTLE_MS = 150L
}
