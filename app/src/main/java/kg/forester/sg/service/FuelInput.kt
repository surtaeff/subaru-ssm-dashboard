package kg.forester.sg.service

import java.util.Locale

/**
 * The fuel forms' figures as typed: a comma or a point, checked against what the count can use. Nothing is saved
 * while any is wrong, and each wrong one says so (the coefficient was dropped quietly outside 0.7–1.4 while the
 * form said «Сохранено»).
 */
object FuelInput {
    /** A number typed with a comma or a point; null for anything else (blank too). */
    fun number(text: String): Double? = text.trim().replace(',', '.').takeIf { it.isNotEmpty() }?.toDoubleOrNull()?.takeIf { it.isFinite() }

    /** As the forms write a range: «0,3–3,0» in Russian (the translation keeps the digits). */
    fun span(r: ClosedFloatingPointRange<Double>, digits: Int = 1): String =
        "${num(r.start, digits)}–${num(r.endInclusive, digits)}"

    private fun num(v: Double, digits: Int) = String.format(Locale("ru"), "%.${digits}f", v)

    /** One field: blank (null, no error), the value, or what is wrong with it. */
    data class Field(val value: Double?, val error: String?)

    fun field(text: String, name: String, range: ClosedFloatingPointRange<Double>, digits: Int = 0, blankError: Boolean = false): Field {
        if (text.isBlank()) return Field(null, if (blankError) "$name: впишите число (${span(range, digits)})" else null)
        val v = number(text) ?: return Field(null, "$name: «${text.trim()}» — не число")
        if (v !in range) return Field(null, "$name: от ${num(range.start, digits)} до ${num(range.endInclusive, digits)} (вписано ${text.trim()})")
        return Field(v, null)
    }

    /** What «Топливо» saves: null = leave as it is (blank, or the coefficient not touched); [errors] empty to save. */
    data class FuelForm(
        val tankL: Double?, val price: Double?, val k: Double?, val injectorCc: Int, val deadMs: Float, val leftL: Double?,
        val errors: List<String>,
    )

    val TANK_RANGE = 0.0..300.0
    val PRICE_RANGE = 0.0..1_000_000.0
    val CC_RANGE = 100.0..3000.0

    /**
     * [kShown]: the coefficient's text as the form opened with it. Unchanged, it is not written back: a full refill
     * may have calibrated it meanwhile, and saving the tank or the price must not undo that.
     */
    fun fuelForm(tank: String, price: String, k: String, kShown: String, cc: String, dead: String, left: String): FuelForm {
        val errors = ArrayList<String>()
        val t = field(tank, "Объём бака", TANK_RANGE).also { it.error?.let(errors::add) }
        val p = field(price, "Цена топлива", PRICE_RANGE, 2).also { it.error?.let(errors::add) }
        val kv = if (k.trim() == kShown.trim()) Field(null, null)
        else field(k, "Коэффициент расхода", FuelCal.K_RANGE, 1, blankError = true).also { it.error?.let(errors::add) }
        val c = field(cc, "Форсунки, cc/мин (пусто — штатные)", CC_RANGE).also { it.error?.let(errors::add) }
        val deadRange = FuelCalc.DEAD_RANGE.start.toDouble()..FuelCalc.DEAD_RANGE.endInclusive.toDouble()
        val d = field(dead, "Время открытия форсунок, мс (пусто — 0,6)", deadRange, 1).also { it.error?.let(errors::add) }
        val tankNow = t.value ?: number(tank)
        val leftRange = 0.0..(tankNow?.takeIf { it > 0 } ?: TANK_RANGE.endInclusive)
        val l = field(left, "Сейчас в баке", leftRange).also { it.error?.let(errors::add) }
        return FuelForm(t.value, p.value, kv.value, c.value?.toInt() ?: 0, d.value?.toFloat() ?: 0f, l.value, errors)
    }

    /** What «ГБО (газ)» saves; as [FuelForm]. */
    data class LpgForm(
        val switchC: Int?, val delayS: Int?, val minRpm: Int?, val tank: Double?, val fillPct: Int?, val k: Double?,
        val price: Double?, val left: Double?, val errors: List<String>, val petrolRpm: Int? = null,
    )

    fun lpgForm(
        switchC: String, delayS: String, minRpm: String, tank: String, fillPct: String, k: String, kShown: String,
        price: String, left: String, methane: Boolean, petrolRpm: String = "0",
    ): LpgForm {
        val errors = ArrayList<String>()
        fun ints(r: IntRange) = r.first.toDouble()..r.last.toDouble()
        val c = field(switchC, "Температура переключения", ints(LpgCalc.SWITCH_C_RANGE), blankError = true).also { it.error?.let(errors::add) }
        val d = field(delayS, "Задержка после запуска", ints(LpgCalc.DELAY_RANGE), blankError = true).also { it.error?.let(errors::add) }
        val r = field(minRpm, "Обороты переключения", ints(LpgCalc.RPM_RANGE), blankError = true).also { it.error?.let(errors::add) }
        val t = field(tank, if (methane) "Газа в полных баллонах" else "Объём баллона", LpgCalc.TANK_RANGE).also { it.error?.let(errors::add) }
        val f = field(fillPct, "Заправка до", ints(LpgCalc.FILL_RANGE), blankError = true).also { it.error?.let(errors::add) }
        val kv = if (k.trim() == kShown.trim()) Field(null, null)
        else field(k, "Коэффициент газа", LpgCalc.K_RANGE, 1, blankError = true).also { it.error?.let(errors::add) }
        val p = field(price, "Цена газа", PRICE_RANGE, 2).also { it.error?.let(errors::add) }
        val b = field(petrolRpm, "Обороты возврата на бензин", ints(LpgCalc.PETROL_RPM_RANGE), blankError = true).also { it.error?.let(errors::add) }
        val least = maxOf(LpgCalc.PETROL_RPM_LEAST, r.value?.toInt() ?: 0)
        if (b.value != null && b.value > 0 && b.value <= least) errors += "Обороты возврата на бензин: больше $least или 0"
        val usable = LpgCalc.usable(t.value ?: 0.0, f.value?.toInt() ?: 100)
        val l = field(left, "Сейчас в баллоне", 0.0..(usable.takeIf { it > 0 } ?: LpgCalc.TANK_RANGE.endInclusive)).also { it.error?.let(errors::add) }
        return LpgForm(
            c.value?.toInt(), d.value?.toInt(), r.value?.toInt(), t.value, f.value?.toInt(), kv.value, p.value, l.value, errors, b.value?.toInt(),
        )
    }
}
