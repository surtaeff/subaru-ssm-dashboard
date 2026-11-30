package kg.forester.sg.service

/**
 * Which USB serial device is the ECU cable when there are several. Николай's Teyes CC3 (D4RSX67W, beta14 log of
 * 2026-11-30) lists its own `0403:6015 NATIONS N32L40x Port`, a microcontroller that takes FTDI's ids, next to his
 * FT232R VAG-COM cable. The KKL pick took the first serial device, the unit's chip: every write timed out, the reads
 * brought a megabyte of zeros, and only a unit reboot (another order on its USB) brought the cable back.
 *
 * So a head unit's own chip ([isUnitChip]) goes last, and a device whose writes keep timing out is passed over for
 * [WEDGED_MS] ([wedge]) when another device that may be a cable is plugged in. A cable that wedges with only the unit's
 * chip beside it is not passed over: it gets its resets as before (Evgen's FT232R after ACC off/on). A change of the
 * USB device list (a re-plug, a hub event) forgets what was passed over.
 */
class UsbPick(private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() }) {
    /** Passed over, by deviceName, and since when. */
    private val wedged = HashMap<String, Long>()
    private var present: Set<String>? = null

    /** The devices now plugged in, by deviceName: a change forgets which ones were passed over. */
    fun seen(names: Set<String>) {
        if (names == present) return
        present = names
        wedged.clear()
    }

    fun isWedged(device: String): Boolean {
        val at = wedged[device] ?: return false
        if (clock() - at in 0 until WEDGED_MS) return true
        wedged.remove(device)
        return false
    }

    /**
     * [items] with the cable candidates first: those neither passed over nor a unit's own chip, then the unit's chips,
     * the passed over ones last. Stable: within each group the order the system gave.
     */
    fun <T> order(items: List<T>, name: (T) -> String, unitChip: (T) -> Boolean): List<T> =
        items.sortedBy { if (isWedged(name(it))) 2 else if (unitChip(it)) 1 else 0 }

    /**
     * Writes to [device] keep timing out: passed over when one of [candidates] (deviceName to whether it is a unit's
     * own chip, as the last pick had them) may be a cable and is not passed over itself. False, nothing changed, when
     * there is no such other device.
     */
    fun wedge(device: String, candidates: Map<String, Boolean>): Boolean {
        if (candidates.none { (n, unit) -> n != device && !unit && !isWedged(n) }) return false
        wedged[device] = clock()
        return true
    }

    companion object {
        /** How long a device whose writes timed out is passed over: then it is tried again in its turn. */
        const val WEDGED_MS = 120_000L

        private val N32 = Regex("""\bN32[A-Z]\d""", RegexOption.IGNORE_CASE)

        /**
         * A head unit's own USB serial chip, never a diagnostic cable: Nations Technologies' N32 microcontrollers
         * (Teyes CC3 «NATIONS N32L40x Port», on FTDI's 0403:6015).
         */
        fun isUnitChip(manufacturer: String?, product: String?): Boolean =
            manufacturer?.contains("NATIONS", ignoreCase = true) == true || (product != null && N32.containsMatchIn(product))
    }
}
