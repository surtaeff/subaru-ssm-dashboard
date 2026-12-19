package kg.forester.sg.addons

/**
 * The rules by which an add-on that is on but not used sleeps (spec 6.2, L1–L4). Pure, for the test; the loops call
 * them.
 */
object IdleRules {
    /** Espressif: the colour screen (or a SensorBox on an ESP32-S3). */
    const val SCREEN_VID = 0x303A

    /** L1: a USB screen may be there; without one the screen loop doesn't ask the serial drivers at all. */
    fun screenMayBeThere(vendorIds: Collection<Int>): Boolean = vendorIds.any { it == SCREEN_VID }

    /** L1: how long the screen loop waits for its next look. */
    fun screenPollMs(present: Boolean): Long = if (present) 2000L else 5000L

    /** L2: the outputs' engine has nothing to drive, tell or take back: it waits for a change instead of 4 ticks a second. */
    fun relaysIdle(channels: Int, configured: Int, displays: Int): Boolean = channels == 0 && configured == 0 && displays == 0

    /** L3/L4: the loop waits for its switch instead of looking every second. */
    fun linkIdle(enabled: Boolean, demo: Boolean): Boolean = !enabled && !demo
}
