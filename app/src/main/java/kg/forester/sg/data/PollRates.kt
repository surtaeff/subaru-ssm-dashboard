package kg.forester.sg.data

import kotlinx.coroutines.flow.MutableStateFlow

/** How often plain requests ask for a value, by the driver's choice; [USUAL] is what the app does on its own. */
enum class PollRate(val mark: String, val title: String) { FAST("f", "чаще"), USUAL("", "обычно"), RARE("r", "реже") }

/**
 * «Опрос» in a card's menu: the driver's own pace for a value (Alexander, 2026-12-26, who drives with the fast
 * poll off because of the DCCD lamps: some values faster, others may wait). It counts where values are asked in turns
 * (service/SlowPoll: plain requests on the K-line, an ELM327); the stream brings all of them in every frame, there it only
 * decides who gets in first when the ECU takes fewer addresses than asked.
 */
object PollRates {
    /** By the metric's id (ui/Metrics: "coolant", "rr:E32"); only what differs from [PollRate.USUAL]. */
    val chosen = MutableStateFlow<Map<String, PollRate>>(emptyMap())

    fun of(id: String): PollRate = chosen.value[id] ?: PollRate.USUAL

    fun parse(s: String): Map<String, PollRate> = s.split(';').mapNotNull { part ->
        val id = part.substringBeforeLast('=', "")
        val rate = PollRate.entries.firstOrNull { it != PollRate.USUAL && it.mark == part.substringAfterLast('=') }
        if (id.isEmpty() || rate == null) null else id to rate
    }.toMap()

    fun format(m: Map<String, PollRate>): String = m.entries.filter { it.value != PollRate.USUAL }.joinToString(";") { "${it.key}=${it.value.mark}" }

    fun with(m: Map<String, PollRate>, id: String, rate: PollRate): Map<String, PollRate> = if (rate == PollRate.USUAL) m - id else m + (id to rate)

    /**
     * What the driver may choose for metric [id]: nothing where it makes no difference (asked in every round already, not
     * read from the engine unit at all), and nothing slower than usual for what the alarms of the engine live off.
     */
    fun offered(id: String): List<PollRate> = when {
        id in PROTECTED -> listOf(PollRate.FAST, PollRate.USUAL)
        id in STANDARD || id in ROLES || id.startsWith("rr:") -> PollRate.entries
        else -> emptyList()
    }

    /** The standard addresses behind a metric (ssm/EcuParams). */
    val STANDARD: Map<String, IntArray> = mapOf(
        "coolant" to intArrayOf(0x08), "intake" to intArrayOf(0x12), "battery" to intArrayOf(0x1C), "pedal" to intArrayOf(0x29),
        "avcs" to intArrayOf(0x3C), "alt" to intArrayOf(0x3A), "inj" to intArrayOf(0x20), "injDuty" to intArrayOf(0x20),
        "afcorr" to intArrayOf(0x09), "aflearn" to intArrayOf(0x0A), "timing" to intArrayOf(0x11), "atm" to intArrayOf(0x23),
        "wgdc" to intArrayOf(0x30), "knock" to intArrayOf(0x22),
        // counted from the barometer, and the tank's sender (volts on some, ohms on the others)
        "altitude" to intArrayOf(0x23), "fuelLeft" to intArrayOf(0x2E, 0x10D),
    )

    /** The guard's roles behind a metric (EngineGuard.roles). */
    val ROLES: Map<String, List<String>> = mapOf(
        "knock" to listOf("fbkc", "flkc"), "fbkc" to listOf("fbkc", "flkc"), "flkc" to listOf("fbkc", "flkc"), "iamV" to listOf("iam"),
        "targetBoost" to listOf("target"), "boostErr" to listOf("target"), "avcsL" to listOf("avcsInL"), "avcsExL" to listOf("avcsExL"),
        "avcsExR" to listOf("avcsExR"), "ocvInR" to listOf("ocvInR"), "ocvInL" to listOf("ocvInL"), "ocvExR" to listOf("ocvExR"), "ocvExL" to listOf("ocvExL"),
        "oil" to listOf("oil"), "afrExt" to listOf("rearO2"),
    ) + (1..6).associate { "mf$it" to listOf("mf$it") }

    private val PROTECTED = setOf("coolant", "oil", "knock", "fbkc", "flkc", "battery")
}
