package kg.forester.sg.service

/**
 * Another app works with the same cable. Android gives a USB device to whoever claimed it last: its open cuts our
 * requests off («Queueing USB request failed»), our reopening a second later cuts off its, and neither works. 746T4Z4J on
 * 2026-12-24 had it 82 times in ten minutes. After [MANY] such failures within [WINDOW_MS] with the cable still plugged in
 * the app says so and leaves the cable alone for [PAUSE_MS] before each next try.
 */
internal class UsbTaken {
    private val at = ArrayDeque<Long>()

    /** A session ended with [message] at [now] (elapsed ms), [plugged] the cable still on the bus. The pause to make, 0: none. */
    fun failed(message: String?, now: Long, plugged: Boolean): Long {
        if (!plugged || message == null || SIGNS.none { it in message }) return 0L
        while (at.isNotEmpty() && now - at.first() > WINDOW_MS) at.removeFirst()
        at.addLast(now)
        return if (at.size >= MANY) PAUSE_MS else 0L
    }

    companion object {
        const val MANY = 3
        const val WINDOW_MS = 90_000L
        const val PAUSE_MS = 20_000L
        private val SIGNS = listOf("Queueing USB request failed", "Could not claim interface")
    }
}
