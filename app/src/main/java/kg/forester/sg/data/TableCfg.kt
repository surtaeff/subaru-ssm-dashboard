package kg.forester.sg.data

/**
 * What the «Таблица» card shows, kept in its style: "tb:<ids joined by ','>|". The ids are those of ui/Metrics.kt and may
 * hold a ':' ("rr:P165"); the closing bar parts them from the card's place in a free layout. An empty style = [DEFAULT].
 */
data class TableCfg(val ids: List<String> = DEFAULT) {
    fun format(): String = if (ids == DEFAULT) "" else PREFIX + ids.joinToString(",") + "|"

    companion object {
        const val CARD = "table"
        const val PREFIX = "tb:"
        const val MAX = 16
        val DEFAULT = listOf("afcorr", "aflearn", "flkc", "iamV", "maf", "mf1", "mf2", "mf3", "mf4")
        private val IN_LAYOUT = Regex("(?:^|;)$CARD:1:\\d+:tb:([^|;]*)\\|")

        fun parse(style: String): TableCfg {
            if (!style.startsWith(PREFIX)) return TableCfg()
            val ids = style.removePrefix(PREFIX).substringBefore('|').split(',').filter(::ok).distinct().take(MAX)
            return if (ids.isEmpty()) TableCfg() else TableCfg(ids)
        }

        private fun ok(id: String) = id.isNotBlank() && id.length <= 60 && id.none { it.isWhitespace() }

        /** Every value a table of these saved layouts shows: the guard keeps their lowest and highest over the trip. */
        fun idsIn(layouts: List<String>): Set<String> =
            DEFAULT.toSet() + layouts.flatMap { l -> IN_LAYOUT.findAll(l.removePrefix("!free;")).flatMap { m -> m.groupValues[1].split(',').filter(::ok).take(MAX) } }
    }
}

/**
 * The bytes of 0xFF an ECU gives for what it doesn't have: 255 misfires on every cylinder, an IAM of 15.9, an FLKC of +31.8.
 * They show as a dash.
 */
object Unread {
    val IAM = setOf("P90", "E31", "E96", "E111", "E1")
    val KNOCK = setOf("P91", "E41", "E95", "E101", "E12", "E39", "E94", "E102", "E10")

    /** This car's ECU has reported an alternator duty (see DeadValue): only then is its 0 a reading. */
    @Volatile var altReported = false

    /** Every counter of [counts] stuck at the byte's top: the ECU has none. One of them at 255 may be a real count. */
    fun misfires(counts: List<Int?>): Boolean = counts.size > 1 && counts.all { it == 255 }

    /** The value of parameter [id] in [units], or null when it is no reading. [all]: the other parameters' values. */
    fun clean(id: String, units: String, v: Double?, all: Map<String, Double>): Double? = when {
        v == null || v.isNaN() -> null
        id in kg.forester.sg.service.EngineGuard.MISFIRE_IDS ->
            v.takeUnless { misfires(kg.forester.sg.service.EngineGuard.MISFIRE_IDS.mapNotNull { all[it]?.toInt() }) }
        id in IAM -> v.takeIf { kg.forester.sg.service.EngineGuard.iamOf(it.toFloat(), units) != null }
        // the correction only takes timing away, or gives a couple of degrees back
        id in KNOCK -> v.takeIf { it in -20.0..20.0 }
        // the barometer (746T4Z4J answers 150 kPa) and the alternator duty, as their own cards show them
        id == "P24" && units == "kPa" -> v.takeIf { it.toFloat() in kg.forester.sg.service.EngineGuard.ATM_OK }
        id == "P46" -> v.takeIf { it != 0.0 || altReported }
        else -> v
    }

    /** [v] less those of [params] that are no reading (see [clean]): so «Датчики», the cards and the log's columns agree. */
    fun strip(v: Map<String, Double>, params: List<kg.forester.sg.ssm.RrParam>): Map<String, Double> {
        val bad = params.filter { p -> v[p.id]?.let { clean(p.id, p.units, it, v) == null } == true }
        return if (bad.isEmpty()) v else v - bad.map { it.id }.toSet()
    }
}
