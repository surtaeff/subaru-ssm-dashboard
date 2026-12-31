package kg.forester.sg.data

import androidx.compose.runtime.mutableStateOf

/**
 * «Смесь: AFR / λ»: the mixture as the air-fuel ratio or as lambda, only where it is shown. Everything is read, kept,
 * logged and compared in AFR, as the app always had it: the ECU's A/F sensor value is λ × 14.7 already
 * ([kg.forester.sg.ssm.EcuSnapshot.afr]), and a SensorBox or CAN wideband with the «afr» role is set up in AFR. So λ is
 * AFR / [STOICH] with petrol's 14.7, the same factor the app reads them with; a wideband controller's own λ (the USB
 * LC-2's) is taken as it is, whatever stoichiometry the controller is set to.
 *
 * The CSV log keeps its AFR column (tuning tools and the app's own analyses read it, and a column must not change its
 * meaning with a display setting); λ has a column of its own to tick. Relay rules stay in AFR, the unit they were typed in.
 *
 * [lambda] is snapshot state, as [DistanceUnits.miles] is: what reads it follows a change at once.
 */
object Mixture {
    /** Petrol's stoichiometric air-fuel ratio: the factor the app turns the ECU's λ into AFR with. */
    const val STOICH = 14.7f

    /** λ is printed with two decimals (0.82, 1.00): the third is below what a wideband holds steady. */
    const val LAMBDA_FORMAT = "%.2f"

    private val state = mutableStateOf(false)

    var lambda: Boolean
        get() = state.value
        set(v) { state.value = v }

    /** [afr] as the driver chose to see it. */
    fun shown(afr: Float): Float = if (lambda) afr / STOICH else afr
    fun shown(afr: Float?): Float? = afr?.let { shown(it) }

    /** A line or a scale end given in AFR, as shown; the two ends of a range keep their order (λ is AFR scaled, not inverted). */
    fun shownRange(lo: Float, hi: Float): Pair<Float, Float> = shown(lo) to shown(hi)

    /** The format of a value: [afrFormat] while it is AFR. */
    fun format(afrFormat: String): String = if (lambda) LAMBDA_FORMAT else afrFormat

    /** A value's text: «14.7» or «1.00», a dash for none. */
    fun text(afr: Float?, afrFormat: String = "%.1f"): String = afr?.takeIf { !it.isNaN() }?.let { format(afrFormat).format(shown(it)) } ?: "—"

    /** A unit written as AFR (RomRaider's «estimated AFR», a CAN channel's «AFR»): such a value is the mixture. */
    fun isAfrUnit(units: String): Boolean = units.trim().equals("AFR", ignoreCase = true)

    /** A unit written as λ (RomRaider's «lambda»). */
    fun isLambdaUnit(units: String): Boolean = units.trim().let { it.equals("lambda", ignoreCase = true) || it == "λ" }

    /** The unit beside a mixture value: none for AFR (the name says it), «λ» for an AFR unit turned into lambda. */
    fun unit(afrUnit: String): String = if (lambda && isAfrUnit(afrUnit)) "λ" else afrUnit

    private val AFR_WORD = Regex("""\bAFR\b""")

    /** A title or a label naming AFR, with λ in its place: «Смесь (AFR)» → «Смесь (λ)», «AFR ШДК» → «λ ШДК». */
    fun label(text: String): String = if (!lambda) text else AFR_WORD.replace(text, "λ")
}
