package kg.forester.sg.ssm

import org.json.JSONObject

/**
 * The pre-1999 engine units that speak SSM1: assets/ssm1_engine.json, built by tools/ssm1/build_ssm1.py from FreeSSM
 * (SSM1defs_Engine.xml) and SelectMonitor.ini. A unit is found by its 3-byte ROM id: the entry whose first two bytes
 * match and whose range holds the third; failing that, the closest entry of the same first two bytes (the same family
 * shares its map: A30111, A30113 and A30117 all keep their values at 0x0007…0x0022), marked [Match.exact] = false.
 */
object SsmP1Defs {

    /** A measuring block: what a byte at an address means. [formula] is FreeSSM's, operators left to right. */
    data class Mb(val key: String, val en: String, val unit: String, val formula: String, val precision: Int) {
        val ru: String get() = RU[key] ?: RU[baseKey(key)] ?: en
        fun value(raw: Int): Double? = scale(raw.toDouble(), formula)
    }

    data class DcBlock(val cur: Int?, val mem: Int?, val bits: Map<Int, String>)

    data class Rom(
        val b1: Int, val b2: Int, val from: Int, val to: Int, val name: String, val source: String,
        val mbs: Map<String, Int>, val dc: List<DcBlock>, val clear: Pair<Int, Int>?,
        /**
         * Null: [dc] is from a published table. Otherwise its place was found on a car by these codes, the rest of the bits
         * are as in a unit alike and may be wrong ([Ssm1Codes]).
         */
        val seen: Set<String>? = null,
        /** Where such a unit keeps its codes as a whole: a bit there that [dc] has no code for counts too. */
        val area: List<IntRange> = emptyList(),
    )

    data class Dtc(val code: String, val en: String)

    data class Match(val romId: String, val rom: Rom, val exact: Boolean)

    class Base(json: String) {
        val mbs: Map<String, Mb>
        val dtcs: Map<String, Dtc>
        val roms: List<Rom>

        init {
            val o = runCatching { JSONObject(json) }.getOrDefault(JSONObject())
            val m = o.optJSONObject("mbs")
            mbs = m?.keys()?.asSequence()?.associate { k ->
                val x = m.getJSONObject(k)
                k to Mb(k, x.optString("en"), x.optString("unit"), x.optString("f"), x.optInt("p"))
            }.orEmpty()
            val d = o.optJSONObject("dtcs")
            dtcs = d?.keys()?.asSequence()?.associate { k -> val x = d.getJSONObject(k); k to Dtc(x.optString("code"), x.optString("en")) }.orEmpty()
            val a = o.optJSONArray("roms")
            roms = (0 until (a?.length() ?: 0)).map { i ->
                val r = a!!.getJSONObject(i)
                val mb = r.optJSONObject("mb")
                val dc = r.optJSONArray("dc")
                val clear = r.optJSONArray("clear")
                Rom(
                    r.optInt("b1"), r.optInt("b2"), r.optInt("from"), r.optInt("to"), r.optString("name"), r.optString("src"),
                    mb?.keys()?.asSequence()?.associate { it to mb.getInt(it) }.orEmpty(),
                    (0 until (dc?.length() ?: 0)).map { j ->
                        val b = dc!!.getJSONObject(j)
                        val bits = b.optJSONObject("bits")
                        DcBlock(
                            if (b.isNull("cur")) null else b.optInt("cur"), if (b.isNull("mem")) null else b.optInt("mem"),
                            bits?.keys()?.asSequence()?.associate { it.toInt() to bits.getString(it) }.orEmpty(),
                        )
                    },
                    clear?.takeIf { it.length() == 2 }?.let { it.getInt(0) to it.getInt(1) },
                    r.optJSONArray("seen")?.let { s -> (0 until s.length()).map { s.getString(it) }.toSet() },
                    r.optJSONArray("area")?.let { x -> (0 until x.length()).map { x.getJSONArray(it).let { y -> y.getInt(0)..y.getInt(1) } } }.orEmpty(),
                )
            }
        }

        /** The entry for [romId] ("A30113"), exact or the family's closest; null when the family is unknown. */
        fun find(romId: String): Match? {
            val id = romId.uppercase()
            if (id.length < 6) return null
            val b1 = id.substring(0, 2).toIntOrNull(16) ?: return null
            val b2 = id.substring(2, 4).toIntOrNull(16) ?: return null
            val b3 = id.substring(4, 6).toIntOrNull(16) ?: return null
            val family = roms.filter { it.b1 == b1 && it.b2 == b2 }
            family.firstOrNull { b3 in it.from..it.to }?.let { return Match(id, it, true) }
            val near = family.minByOrNull { minOf(kotlin.math.abs(b3 - it.from), kotlin.math.abs(b3 - it.to)) } ?: return null
            return Match(id, near, false)
        }

        /** The blocks this unit has that carry a formula (a few of FreeSSM's are listed without one), by address. */
        fun blocks(rom: Rom): List<Pair<Mb, Int>> =
            rom.mbs.mapNotNull { (k, addr) -> mbs[k]?.takeIf { it.formula.isNotEmpty() }?.let { it to addr } }.sortedBy { it.second }
    }

    @Volatile private var base: Base? = null

    fun base(ctx: android.content.Context): Base = base ?: synchronized(this) {
        base ?: Base(runCatching { ctx.assets.open("ssm1_engine.json").bufferedReader().use { it.readText() } }.getOrDefault("{}")).also { base = it }
    }

    /**
     * FreeSSM's scaling: [formula] is a chain of operations applied strictly left to right ("*8/100", "-128*100/128",
     * "*-64/450+45/10"); an operand may carry its own sign. Null for a formula it can't read.
     */
    fun scale(x: Double, formula: String): Double? {
        if (formula.isEmpty() || formula[0] !in "+-*/") return null
        var v = x
        var i = 0
        while (i < formula.length) {
            val op = formula[i]
            if (op !in "+-*/") return null
            var j = i + 1
            if (j < formula.length && formula[j] in "+-") j++ // the operand's own sign
            while (j < formula.length && (formula[j].isDigit() || formula[j] == '.')) j++
            val n = formula.substring(i + 1, j).toDoubleOrNull() ?: return null
            if (n == 0.0) return null
            v = when (op) { '+' -> v + n; '-' -> v - n; '*' -> v * n; else -> v / n }
            i = j
        }
        return v
    }

    /** "MB_O2_Rmax_SVX" → "MB_O2": the value a variant measures. */
    fun baseKey(key: String): String = key.split('_').take(2).joinToString("_")

    /** The app's names, in the words of the SSM2 screens; a variant without its own name takes its base's. */
    private val RU = mapOf(
        "MB_VB" to "Напряжение АКБ",
        "MB_VSP" to "Скорость",
        "MB_EREV" to "Обороты",
        "MB_TW" to "Температура ОЖ",
        "MB_ADVS" to "Угол опережения зажигания",
        "MB_QA" to "Датчик расхода воздуха (напряжение)",
        "MB_LDATA" to "Нагрузка (данные ЭБУ)",
        "MB_THV" to "Датчик дросселя (напряжение)",
        "MB_TIM" to "Длительность впрыска",
        "MB_ISC" to "Клапан холостого хода (ISC)",
        "MB_O2" to "Лямбда-зонд (напряжение)",
        "MB_O2_Rmax" to "Лямбда-зонд, максимум",
        "MB_O2_Rmin" to "Лямбда-зонд, минимум",
        "MB_O2_R_SVX" to "Лямбда-зонд правый (напряжение)",
        "MB_O2_Rmax_SVX" to "Лямбда-зонд правый, максимум",
        "MB_O2_Rmin_SVX" to "Лямбда-зонд правый, минимум",
        "MB_O2_L_SVX" to "Лямбда-зонд левый (напряжение)",
        "MB_O2_Lmax_SVX" to "Лямбда-зонд левый, максимум",
        "MB_O2_Lmin_SVX" to "Лямбда-зонд левый, минимум",
        "MB_ALPHA" to "Коррекция смеси по лямбде",
        "MB_ALPHA_R_SVX" to "Коррекция смеси, правый ряд",
        "MB_ALPHA_L_SVX" to "Коррекция смеси, левый ряд",
        "MB_RTRD" to "Коррекция по детонации",
        "MB_WGC" to "Клапан управления наддувом",
        "MB_FPDY" to "Производительность бензонасоса",
        "MB_CPCP" to "Клапан продувки адсорбера",
        "MB_COADJ" to "Подстройка CO",
        "MB_ALT" to "Отключение генератора",
        "MB_BARO.P" to "Атмосферное давление",
        // values the sources doubt: shown as they are, kept out of the common snapshot (see tools/ssm1/build_ssm1.py)
        "MB_ADVSRAW" to "Угол зажигания (сырое значение, не градусы)",
        "MB_RTRDRAW" to "Коррекция по детонации (сырое значение, не градусы)",
        "MB_ALPHAU" to "Коррекция смеси (адрес не подтверждён)",
        // the A301xx units' airflow: where it is is known, how many g/s a step is worth is not
        "MB_QARAW" to "Расход воздуха (сырое значение, не г/с)",
        "MB_MAPREL" to "Наддув (давление во впуске относительно атмосферы)",
        "MB_BAROKPA" to "Атмосферное давление",
    )

    private val UNITS = mapOf("V" to "В", "km/h" to "км/ч", "rpm" to "об/мин", "ms" to "мс", "kg/h" to "кг/ч", "kPa" to "кПа")
    fun unitRu(u: String) = UNITS[u] ?: u

    /** The id a block has as a parameter on «Датчики», in the log and on the cards. */
    const val PREFIX = "SSM1_"

    fun param(mb: Mb, addr: Int): RrParam = RrParam(
        id = PREFIX + mb.key, kind = RrParam.Kind.EXT, target = 1, name = mb.ru, nameEn = mb.en,
        desc = "SSM1, адрес 0x%04X".format(addr), addr = addr, len = 1, bit = -1,
        units = unitRu(mb.unit), format = if (mb.precision <= 0) "0" else "0." + "0".repeat(mb.precision),
        storage = "", expr = null, deps = emptyList(), conversions = emptyMap(), gauge = GAUGE[baseKey(mb.key)]?.takeIf { !mb.key.endsWith("_SVX") },
    )

    /** The bars of the cards, of what the sensors give; a warmed-up lambda probe stays under a volt. */
    private val GAUGE = mapOf(
        "MB_THV" to (0f to 5f), "MB_QA" to (0f to 5f), "MB_O2" to (0f to 1f), "MB_VB" to (10f to 15f), "MB_EREV" to (0f to 7000f),
        "MB_TW" to (40f to 110f), "MB_ADVS" to (-10f to 50f), "MB_TIM" to (0f to 20f), "MB_ALPHA" to (-25f to 25f), "MB_RTRDRAW" to (0f to 255f),
        "MB_QARAW" to (0f to 255f), "MB_MAPREL" to (-100f to 125f), "MB_BAROKPA" to (50f to 110f),
    )

    /**
     * These units don't clear the engine speed when the engine stops, they keep the last one they measured: an A30113 on a
     * car stood at 150, 200 and 225 with the ignition on and the engine off (2026-12-30). Below this nothing runs, a
     * starter at most.
     */
    const val TURNING_RPM = 300

    /**
     * The blocks that fill the common snapshot, so the home screen, the log and the trips work as on SSM2. Only those
     * whose unit is the snapshot's, the A301xx pressures among them: the airflow, throttle and O2 voltages stay parameters
     * of their own (a voltage taken for g/s or % would make the fuel and load figures up).
     */
    fun snapshot(values: Map<String, Double>, now: Long): EcuSnapshot {
        // two banks (the SVX's right and left trims): their mean, not whichever the map gives first
        fun v(base: String) = values.entries.filter { baseKey(it.key) == base }.map { it.value }.takeIf { it.isNotEmpty() }?.average()
        val atm = v("MB_BAROKPA")?.toFloat()
        // a unit without the sensor (an engine with no turbo) gives a bare 0 or 255 there: no vacuum is as deep, and a
        // steady 1.35 bar would make a turbo of it
        val gauge = v("MB_MAPREL")?.toFloat()?.takeIf { it > -100f && it < 135f }
        return EcuSnapshot(
            timeMs = now,
            rpm = v("MB_EREV")?.toInt()?.let { if (it < TURNING_RPM) 0 else it },
            speedKmh = v("MB_VSP")?.toInt(),
            coolantC = v("MB_TW")?.toInt(),
            batteryV = v("MB_VB")?.toFloat(),
            timingDeg = v("MB_ADVS")?.toFloat(),
            injPwMs = v("MB_TIM")?.toFloat(),
            afCorrPct = v("MB_ALPHA")?.toFloat(),
            wastegatePct = v("MB_WGC")?.toFloat(),
            atmKpa = atm,
            boostKpa = gauge,
            mapKpa = if (atm != null && atm in 50f..110f && gauge != null) atm + gauge else null,
        )
    }

    /**
     * The cards whose unit these ECUs don't have, with the block of the same sensor: the throttle and the airflow in
     * volts, the lambda probe instead of an AFR, the knock correction. Such a card shows the block, by its own name and unit.
     */
    private val STAND_INS = mapOf(
        "throttle" to setOf("MB_THV"), "maf" to setOf("MB_QA", "MB_QARAW"), "afr" to setOf("MB_O2"), "knock" to setOf("MB_RTRD", "MB_RTRDRAW"),
    )

    /** The stand-in's name on a card, where the parameter's own is cut off: the unit beside the number says the rest. */
    val CARD_NAMES = mapOf("throttle" to "Дроссель", "maf" to "MAF", "afr" to "Лямбда-зонд", "knock" to "Детонация (код)")

    /** The name of the card [card] that [p] stands in for: a bare number says «код», as the knock correction does. */
    fun cardName(card: String, p: RrParam): String =
        if (p.id == PREFIX + "MB_QARAW") "MAF (код)" else CARD_NAMES.getValue(card)

    /** The block [key] stands in for the card [card] (the probe's own reading, not its minimum or maximum). */
    private fun standsIn(card: String, key: String) =
        baseKey(key) in STAND_INS[card].orEmpty() && "max" !in key && "min" !in key

    /** [key] is shown by a card in place of its own value, so it is read whether ticked or not. */
    fun standsIn(key: String): Boolean = STAND_INS.keys.any { standsIn(it, key) }

    /**
     * What a recording gets beside its regular columns: the ticked ones of [params], and the blocks the cards show in
     * place of a value of their own. Those are read anyway, and up to beta44 were in no log unless ticked on «Датчики»: a
     * ride of an A30113 with every column of the log on had no throttle, no airflow, no lambda and no knock in it.
     */
    fun logged(params: List<RrParam>, ticked: Set<String>): List<RrParam> =
        params.filter { it.id in ticked || standsIn(it.id.removePrefix(PREFIX)) }

    /** The regular column of a log that has the block [id] («SSM1_MB_EREV») already, if any; an SVX's banks are their own. */
    fun column(id: String): String? =
        if (!id.startsWith(PREFIX) || id.endsWith("_SVX")) null else COLUMNS[baseKey(id.removePrefix(PREFIX))]

    private val COLUMNS = mapOf(
        "MB_EREV" to "rpm", "MB_VSP" to "speed_kmh", "MB_TW" to "coolant_c", "MB_VB" to "battery_v", "MB_ADVS" to "timing_deg",
        "MB_TIM" to "inj_pw_ms", "MB_ALPHA" to "af_corr_pct", "MB_WGC" to "wgdc_pct", "MB_MAPREL" to "boost_kpa", "MB_BAROKPA" to "atm_kpa",
    )

    /** A block's column in a log, «SSM1_MB_QA Airflow sensor voltage В»: its id, the app's name and the unit; null for any other. */
    fun ofHeader(head: String): Triple<String, String, String>? {
        val m = Regex("^($PREFIX(MB_\\S+))(?: (.*))?$").find(head.trim()) ?: return null
        val key = m.groupValues[2]
        val rest = m.groupValues[3]
        val unit = rest.substringAfterLast(' ', "").takeIf { it in LOG_UNITS }.orEmpty()
        return Triple(m.groupValues[1], RU[key] ?: RU[baseKey(key)] ?: rest.removeSuffix(unit).trim().ifEmpty { key }, unit)
    }

    private val LOG_UNITS = UNITS.values.toSet() + setOf("%", "°", "°C", "mmHg")

    /** What [card] shows on a pre-1999 unit: its block among the parameters it gives ([avail]); null on any other. */
    fun standIn(card: String, avail: List<RrParam>): RrParam? =
        if (card !in STAND_INS || avail.firstOrNull()?.id?.startsWith(PREFIX) != true) null
        else avail.firstOrNull { standsIn(card, it.id.removePrefix(PREFIX)) }

    /**
     * The home cards a unit with the blocks [keys] fills, in the usual order; the fuel is counted by the injectors.
     * [boostSeen]: this very ROM has shown a real boost. The boost's card is for a turbo alone, by a wastegate the unit
     * drives or by that: the A301xx of a turbo Forester may take the map of the one listed without a wastegate.
     */
    fun homeCards(keys: Set<String>, boostSeen: Boolean = false): List<String> {
        val has = keys.map(::baseKey).toSet()
        fun card(id: String, vararg base: String) = id.takeIf { base.any { it in has } }
        return listOfNotNull(
            card("boost", "MB_MAPREL").takeIf { boostSeen || "MB_WGC" in has },
            card("coolant", "MB_TW"), card("battery", "MB_VB"), card("throttle", "MB_THV"), card("maf", "MB_QA", "MB_QARAW"), card("afr", "MB_O2"),
            card("afcorr", "MB_ALPHA"), card("timing", "MB_ADVS"), card("knock", "MB_RTRD", "MB_RTRDRAW"),
            card("inj", "MB_TIM"), card("injDuty", "MB_TIM"), card("wgdc", "MB_WGC"), card("fuel", "MB_TIM"),
            card("rpm", "MB_EREV"), card("speed", "MB_VSP"), "gps",
        )
    }

    /** The highest revs these units can tell: one byte of 25 rpm. Above it the number stands still. */
    const val MAX_RPM = 6375

    /** The order a round reads in: the gauges' own values first, every round; the rest one or two per round. */
    val FAST = setOf("MB_EREV", "MB_VSP", "MB_THV")
}
