package kg.forester.sg.data

/**
 * An aftermarket wideband (AEM and the like) whose 0–5 V output is wired to the ECU's rear O2 input (Alexander's STI,
 * 2026-12-28): the ECU gives that input's voltage (RomRaider's P15, 5 mV a step), the AFR is worked out from it here and
 * stands beside the stock front sensor's. How high a voltage an ECU still tells there differs (on a forum, one that ends
 * at 2.5 V), so the settings show the voltage and the AFR of now, to be held against the gauge itself.
 */
object RearWb {
    const val PARAM = "P15"
    /** AEM X-Series, 30-0300/30-0310/30-0334: AFR = 2.375 · V + 7.3125 (its manual). */
    const val AT0 = 7.3125f
    const val AT5 = 19.1875f

    /** What a controller gives at 0 V and at 5 V, for the buttons. */
    val KNOWN = listOf(Triple("AEM X-Series", AT0, AT5), Triple("10–20 AFR", 10f, 20f), Triple("Innovate LC-2", 7.35f, 22.39f))

    /** Under this there is no signal: the gauge is off or not wired. */
    private const val DEAD_V = 0.03f

    fun afr(volts: Float?, at0: Float = AT0, at5: Float = AT5): Float? =
        volts?.takeIf { it in DEAD_V..5.2f }?.let { at0 + (at5 - at0) / 5f * it }?.takeIf { it in 5f..30f }
}
