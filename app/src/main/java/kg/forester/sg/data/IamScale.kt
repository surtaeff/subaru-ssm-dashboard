package kg.forester.sg.data

import androidx.compose.runtime.mutableStateOf

/**
 * «IAM: 0–1 / 0–16 / как в прошивке», only where it is shown (a tuner, 2026-12-30: the ROM's own tables say 16, the log 1,
 * «в уме начинаешь думать»). As the ROM has it unless picked otherwise. Everything is read, kept, compared and logged as the share from 0 to 1, whatever the ECU
 * keeps, as the mixture is in AFR ([Mixture]): the CSV column doesn't change its meaning with a display setting.
 *
 * [ecu16] is what the last connected ECU's own tables have it as: a whole number to 16 (the JECS and 16-bit units) or a
 * float from 0 to 1 (the 32-bit ones), see [whole]. All of it is snapshot state: what reads it follows a change at once.
 */
object IamScale {
    const val ONE = "1"
    const val SIXTEEN = "16"
    const val ECU = "ecu"
    /** The unit beside a value on the scale to 16: without it a 10 doesn't say of how many. */
    const val OF16 = "из 16"

    private val modeState = mutableStateOf(ECU)
    private val ecuState = mutableStateOf(false)

    var mode: String
        get() = modeState.value
        set(v) { modeState.value = if (v == SIXTEEN || v == ONE) v else ECU }
    var ecu16: Boolean
        get() = ecuState.value
        set(v) { ecuState.value = v }

    val sixteen: Boolean get() = mode == SIXTEEN || mode == ECU && ecu16

    /** [iam], a share of 1, as the driver chose to see it. */
    fun shown(iam: Float): Float = if (sixteen) iam * 16f else iam
    val unit: String get() = if (sixteen) OF16 else ""
    /** An ECU with a float IAM may stand between two sixteenths. */
    val format: String get() = if (!sixteen) "%.2f" else if (ecu16) "%.0f" else "%.1f"
    fun text(iam: Float): String = format.format(shown(iam))

    /**
     * Whether an ECU's tables have it out of 16: by which IAM of its own the base has for its ROM ([params], everything
     * the ROM offers), E1 being the 16-bit units' whole number and the others the 32-bit ones'; a ROM without any by its
     * ID, 05 at the end being a 16-bit unit's. The standard byte doesn't say: it is out of 16 on every ECU.
     */
    fun whole(params: Set<String>, rom: String?): Boolean =
        if ("E1" in params) true else if (params.any { it in SHARES }) false else rom?.endsWith("05") == true
    private val SHARES = setOf("E31", "E96", "E111")
}
