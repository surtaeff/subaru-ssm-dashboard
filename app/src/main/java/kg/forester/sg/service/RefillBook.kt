package kg.forester.sg.service

import kg.forester.sg.data.Refill
import kg.forester.sg.data.Repo
import kotlin.math.abs

/**
 * The coefficient learnt from full-to-full refills, the same way for petrol (Settings.fuelK) and gas (lpgK): the
 * litres really put in against the litres counted since the last full tank.
 */
object FuelCal {
    /**
     * What the petrol coefficient may be. It takes up what the count can't know: a MAF in a bigger housing or a tune
     * (often 20–40 % off), injectors other than the ones set for the count without a MAF (stock 360 cc against
     * 800 cc is ×2.2), a speed-density guess on an unknown engine. Up to ×3 either way is still such a car; past it
     * the count's inputs are wrong (the injectors, the engine size) and the coefficient would hide that. It was
     * 0.7–1.4 up to 1.0-beta19: a car further off than that could never be calibrated, and a typed 1.6 was dropped
     * while the screen said «Сохранено».
     */
    val K_RANGE = 0.3..3.0

    /** One interval moves k at most this much either way: «full» is never exactly full. */
    const val STEP_MIN = 0.8
    const val STEP_MAX = 1.25

    /** Further off than this is taken for a data fault (a junk MAF reading counted as 250 l/h) until it repeats. */
    val PLAUSIBLE = 0.5..2.0

    /** Two such intervals this close (±15 %) are the car, not a fault: then k goes to what they ask. */
    const val AGREE = 0.15

    /** Too short an interval says little: litres counted and put in at least. */
    const val MIN_COMPUTED_L = 20.0
    const val MIN_ACTUAL_L = 15.0

    enum class Outcome { FIRST, TOO_LITTLE, APPLIED, ODD, CONFIRMED }

    /**
     * [k]: the coefficient now (unchanged unless [outcome] is APPLIED or CONFIRMED); [ratio] actual / computed;
     * [suggested] what this interval alone asks for, within the range; [oddK] what to keep for the next interval
     * (see [AGREE]); [limited]: [k] stopped at the step or the range.
     */
    data class Result(val outcome: Outcome, val k: Double, val ratio: Double?, val suggested: Double?, val oddK: Double, val limited: Boolean = false)

    fun step(
        kNow: Double, actual: Double, computed: Double, hadFull: Boolean, oddK: Double,
        range: ClosedFloatingPointRange<Double> = K_RANGE, minComputed: Double = MIN_COMPUTED_L, minActual: Double = MIN_ACTUAL_L,
    ): Result {
        if (!hadFull) return Result(Outcome.FIRST, kNow, null, null, oddK)
        if (computed < minComputed || actual < minActual) {
            val ratio = if (computed > 0 && actual > 0) actual / computed else null
            return Result(Outcome.TOO_LITTLE, kNow, ratio, ratio?.let { (kNow * it).coerceIn(range) }, oddK)
        }
        val ratio = actual / computed
        val wanted = kNow * ratio
        val suggested = wanted.coerceIn(range)
        if (ratio !in PLAUSIBLE) {
            // the same far-off figure twice running is the car: taken whole, the mean of both (k was not changed
            // in between by the count; a k typed in between makes [wanted] the figure to compare, not the ratio)
            if (oddK > 0 && abs(wanted / oddK - 1) <= AGREE) {
                val mean = (wanted + oddK) / 2
                val k = mean.coerceIn(range)
                return Result(Outcome.CONFIRMED, k, ratio, suggested, 0.0, limited = k != mean)
            }
            return Result(Outcome.ODD, kNow, ratio, suggested, wanted)
        }
        val raw = kNow * ratio.coerceIn(STEP_MIN, STEP_MAX)
        val k = raw.coerceIn(range)
        return Result(Outcome.APPLIED, k, ratio, suggested, 0.0, limited = k != raw || ratio !in STEP_MIN..STEP_MAX)
    }
}

/** One fuel's counters: petrol's in Settings.fuel*, gas's in Settings.lpg*. [atRefillL] -1 = never set. */
data class TankCounters(
    val atRefillL: Double,
    val usedSinceRefillL: Double,
    val usedSinceFullL: Double,
    val hadFull: Boolean,
    /** The level is known from a full tank or the driver's figure (petrol; gas always says true: its [atRefillL] alone tells). */
    val levelKnown: Boolean,
    val k: Double,
    val oddK: Double,
    /** When the driver wrote the level in, 0 = not known. What was poured in before that is in their figure already. */
    val levelMs: Long = 0L,
    /** Litres the last refill put over a full tank: counted out of [atRefillL], taken first when that refill shrinks or goes. */
    val overL: Double = 0.0,
)

/** What a full refill tells of the coefficient: litres put in against litres counted, and the k that would match. */
data class KSuggestion(val actual: Double, val computed: Double, val kThen: Double, val kThenKnown: Boolean, val k: Double)

/**
 * The refills' effect on the counters and the coefficient, for both fuels. The counters are live ([TankCounters]); the
 * journal is history. Only a refill at least as new as the newest one of its fuel moves the counters; an older one,
 * and any edit, is checked so the next calibration never compares litres and counts of different stretches.
 */
object RefillBook {
    /** Held while the counters are read and written, here and by the trip tracker's 30 s flush (no update lost). */
    val lock = Any()

    /** The running trip tracker's flush of its unsaved burn, so a refill starts from the litres up to this moment. */
    @Volatile var flush: (() -> Unit)? = null

    /** A refill with a time this much before now is «entered later»: the fuel burnt since is taken from the buckets. */
    const val LATER_MS = 2 * 60_000L

    /** [TankCounters.atRefillL] of a level nobody knows. */
    private const val UNKNOWN_L = -1.0

    data class Added(val counters: TankCounters, val row: Refill, val note: String, val journalOnly: Boolean, val levelKept: Boolean = false)

    /** The saved time of the driver's level; one from a clock that ran ahead would make every refill older than it. */
    fun levelTime(savedMs: Long, nowMs: Long): Long = if (savedMs in 1..nowMs) savedMs else 0L

    /** Units of a fuel in the notes. */
    private fun unit(gas: Boolean, methane: Boolean) = if (gas && methane) "м³" else "л"

    /**
     * A new refill. [usable]: litres a full tank holds (0 = unknown: the level is then what was left and what was put
     * in, if that was known); [since]: this fuel burnt after [timeMs] (0 for now); [journal]: this fuel's refills
     * already in the journal, newest first. A level nobody knew stays unknown after a part of a tank: counted from an
     * empty one, «В баке ≈ 20 л» was the least it could be, not what was there.
     */
    fun add(
        c: TankCounters, liters: Double, price: Double, full: Boolean, timeMs: Long, gas: Boolean, methane: Boolean,
        usable: Double, since: Double, journal: List<Refill>,
        range: ClosedFloatingPointRange<Double>, minComputed: Double, minActual: Double,
    ): Added {
        val u = unit(gas, methane)
        val newest = journal.firstOrNull()
        if (newest != null && timeMs < newest.timeMs) {
            // an older refill entered late: the counters went on from the newer one and the coefficient is left alone;
            // the journal changes as by an edit (a partial since the last full one adds to the level, a full one in
            // between makes the next calibration start over), so adding it late and editing it in agree
            val row = Refill(timeMs = timeMs, liters = liters, pricePerL = price, full = full, odoComputedL = 0.0, gas = gas, kBefore = c.k)
            val (next, notes) = afterChange(c, journal, (journal + row).sortedByDescending { it.timeMs }, null, row, usable, gas, methane)
            val head = if (notes.isEmpty()) "Заправка раньше последней в журнале: записана, остаток и коэффициент не пересчитаны"
                else "Заправка раньше последней в журнале: записана, коэффициент не пересчитан"
            return Added(next, row, (listOf(head) + notes).joinToString(". "), true)
        }
        val known = c.atRefillL >= 0 && c.levelKnown
        // the driver wrote the level in after this refill: it is in that figure, which stays as it is
        val kept = known && timeMs < c.levelMs
        // the count since the level began after the refill then, the one since the full tank holds both
        val after = since.coerceIn(0.0, (if (kept) c.usedSinceFullL else c.usedSinceRefillL).coerceAtLeast(0.0))
        val computedAt = (c.usedSinceFullL - after).coerceAtLeast(0.0)
        val row = Refill(timeMs = timeMs, liters = liters, pricePerL = price, full = full, odoComputedL = computedAt, gas = gas, kBefore = c.k)
        val leftAt = if (known) (c.atRefillL - (c.usedSinceRefillL - after)).coerceAtLeast(0.0) else 0.0
        if (full) {
            // litres put in since the previous full tank: this one and the partial ones in between
            val actual = liters + journal.takeWhile { !it.full }.sumOf { it.liters }
            val r = FuelCal.step(c.k, actual, computedAt, c.hadFull, c.oddK, range, minComputed, minActual)
            val note = calibrationNote(r, actual, computedAt, gas, u)
            if (kept) {
                val next = c.copy(usedSinceFullL = after, hadFull = true, k = r.k, oddK = r.oddK)
                return Added(next, row, note.trimEnd('.') + ". " + keptNote(gas), false, levelKept = true)
            }
            val next = c.copy(
                atRefillL = if (usable > 0) usable else if (known) leftAt + liters else UNKNOWN_L,
                usedSinceRefillL = after, usedSinceFullL = after,
                hadFull = true, levelKnown = gas || usable > 0 || known, k = r.k, oddK = r.oddK, overL = 0.0,
            )
            return Added(next, row, note, false)
        }
        if (kept) return Added(c, row, "Добавлено ${fmt(liters)} $u. " + keptNote(gas), false, levelKept = true)
        if (!known) return Added(c.copy(atRefillL = UNKNOWN_L, usedSinceRefillL = after, levelKnown = gas, overL = 0.0), row, unknownNote(liters, gas, u), false)
        val level = (leftAt + liters).let { if (usable > 0) it.coerceAtMost(usable) else it }
        val next = c.copy(atRefillL = level, usedSinceRefillL = after, overL = leftAt + liters - level)
        val where = if (gas) "В баллоне" else "В баке"
        return Added(next, row, "Добавлено ${fmt(liters)} $u. $where ≈ ${fmt(level, 0)} $u", false)
    }

    private fun keptNote(gas: Boolean) = if (gas) "Остаток в баллоне не изменился: вы вписали его позже этой заправки"
        else "Остаток в баке не изменился: вы вписали его позже этой заправки"

    /** A part of a tank on a level nobody knew. */
    private fun unknownNote(liters: Double, gas: Boolean, u: String) =
        if (gas) "Добавлено ${fmt(liters)} $u. Сколько теперь в баллоне, неизвестно: заправьте до отсечки или впишите остаток в «Настройки → Машина и адаптер → ГБО (газ)»"
        else "Добавлено ${fmt(liters)} $u. Сколько теперь в баке, неизвестно: залейте до полного или впишите «Сейчас в баке» в «Настройки → Машина и адаптер → Топливо»"

    /** A refill at [timeMs] is the newest of its fuel's [journal] (newest first), so its price is the price now. */
    fun setsPrice(timeMs: Long, journal: List<Refill>): Boolean = journal.firstOrNull()?.let { timeMs >= it.timeMs } ?: true

    /** What a full refill's calibration did, in words; [u] the fuel's unit. */
    fun calibrationNote(r: FuelCal.Result, actual: Double, computed: Double, gas: Boolean, u: String): String {
        val what = if (gas) "Коэффициент газа" else "Коэффициент расхода"
        val where = if (gas) "«Настройки → Машина и адаптер → ГБО (газ)»" else "«Настройки → Машина и адаптер → Топливо»"
        return when (r.outcome) {
            FuelCal.Outcome.FIRST -> if (gas) "Полный баллон отмечен. Калибровка газа будет после следующей заправки до отсечки."
                else "Полный бак отмечен. Калибровка будет после следующего полного бака."
            FuelCal.Outcome.TOO_LITTLE -> if (gas) "Полный баллон отмечен. Для калибровки мало проехали на газу, коэффициент не менялся."
                else "Полный бак отмечен. Для калибровки мало проехали (нужно от 20 л), коэффициент не менялся."
            FuelCal.Outcome.APPLIED -> "Калибровка: факт ${fmt(actual)} $u, расчёт ${fmt(computed)} $u → коэф. ${fmt(r.k, 3)}" + when {
                r.ratio != null && r.ratio !in FuelCal.STEP_MIN..FuelCal.STEP_MAX ->
                    ". По этой заправке нужен ${fmt(r.suggested, 3)}: за раз коэффициент меняется не больше чем на 25 %, остальное поправят следующие"
                r.limited -> ". Это предел коэффициента: проверьте настройки расчёта (форсунки, объём мотора)"
                else -> ""
            }
            FuelCal.Outcome.ODD -> "Расчёт (${fmt(computed)} $u) слишком далёк от факта (${fmt(actual)} $u): похоже на сбой данных, " +
                "калибровка пропущена. Если расход и правда такой, впишите $what ${fmt(r.suggested, 3)} в $where. " +
                "Если следующая заправка до полного покажет то же, он поправится сам."
            FuelCal.Outcome.CONFIRMED -> "Вторая заправка до полного подряд показывает то же расхождение (факт ${fmt(actual)} $u, " +
                "расчёт ${fmt(computed)} $u): это не сбой, коэффициент поправлен до ${fmt(r.k, 3)}"
        }
    }

    /**
     * The litres of the partial refills since the last full one ([list] newest first), and since the driver wrote the
     * level in ([sinceMs]): what the level was built of.
     */
    fun windowSum(list: List<Refill>, sinceMs: Long = 0L): Double = list.takeWhile { !it.full && it.timeMs >= sinceMs }.sumOf { it.liters }

    /**
     * The counters after a refill of this fuel was changed or deleted: [before] and [after] are this fuel's journal
     * (newest first) either side of the change, [was] and [now] the row (null: not of this fuel there). The
     * coefficient never changes here. A partial refill since the last full one moves the level by its litres. When
     * the last full refill is another one after the change, the next calibration would compare the wrong stretch:
     * it is skipped (the next full tank starts over), except for the newest refill marked full now, which starts the
     * stretch itself. A level the driver wrote in ([TankCounters.levelMs]) holds everything poured in before it: such
     * refills are history for the level (someone set the gas up, wrote its litres in, then changed the old refills from
     * petrol to gas, and every change moved the litres).
     */
    fun afterChange(c: TankCounters, before: List<Refill>, after: List<Refill>, was: Refill?, now: Refill?, usable: Double, gas: Boolean, methane: Boolean): Pair<TankCounters, List<String>> {
        val u = unit(gas, methane)
        val fullBefore = before.firstOrNull { it.full }
        val fullAfter = after.firstOrNull { it.full }
        val moved = fullBefore?.id != fullAfter?.id || fullBefore?.timeMs != fullAfter?.timeMs
        val notes = ArrayList<String>()
        if (!moved) {
            val d = windowSum(after, c.levelMs) - windowSum(before, c.levelMs)
            if (c.atRefillL < 0) return c to notes
            if (abs(d) > 1e-9) {
                // what didn't fit the tank goes before what did, or a refill put in by mistake and taken back would
                // leave less than there was (40 + 30 in a tank of 48, then − 30: 18)
                val sum = (c.atRefillL + c.overL + d).coerceAtLeast(0.0)
                val level = if (usable > 0) sum.coerceAtMost(usable) else sum
                val shown = level - c.atRefillL
                if (abs(shown) > 1e-9) notes += (if (gas) "Остаток в баллоне" else "Остаток в баке") + " поправлен на ${if (shown > 0) "+" else "−"}${fmt(abs(shown))} $u"
                return c.copy(atRefillL = level, overL = sum - level) to notes
            }
            if (abs(windowSum(after) - windowSum(before)) > 1e-9) notes += keptNote(gas)
            return c to notes
        }
        // the driver's figure is newer than both marks: it stands, whatever they say now
        val told = c.atRefillL >= 0 && maxOf(fullBefore?.timeMs ?: 0L, fullAfter?.timeMs ?: 0L) < c.levelMs
        val markedFull = !told && was != null && now != null && now.full && !was.full && after.firstOrNull()?.id == now.id && fullAfter?.id == now.id
        if (markedFull) {
            notes += "Заправка отмечена «до полного»: остаток считается от полного " + (if (gas) "баллона" else "бака") +
                ", следующая калибровка — от этой заправки"
            return c.copy(
                atRefillL = if (usable > 0) usable else c.atRefillL, usedSinceFullL = c.usedSinceRefillL, hadFull = true,
                levelKnown = usable > 0 || c.levelKnown, oddK = 0.0, overL = 0.0,
            ) to notes
        }
        notes += "Отметка «до полного» в журнале изменилась: следующая заправка до полного начнёт новый отсчёт, коэффициент по ней не изменится"
        if (c.atRefillL >= 0 && !told) notes += if (gas) "Проверьте остаток газа в настройках ГБО" else "Проверьте остаток в баке («Сейчас в баке» в настройках)"
        return c.copy(hadFull = false, oddK = 0.0) to notes
    }

    /**
     * What full refill [row] says of the coefficient ([list]: its fuel's journal, newest first, with it): the litres
     * put in since the previous full one against [Refill.odoComputedL] counted then, times the k of that time. Null for
     * a partial one, the first full one, too short a stretch, or a row that doesn't know its k ([Refill.kBefore] 0: rows
     * of 1.0-beta19 and older, or moved to the other fuel). [kNow] can't stand in for it: the refill's own calibration
     * already moved k, so «kNow × actual / computed» would apply the same correction a second time (k 1.0, 50 l in
     * against 40 counted → 1.25 at the refill, then «Применить 1,563»).
     */
    fun suggestion(row: Refill, list: List<Refill>, kNow: Double, range: ClosedFloatingPointRange<Double>, minComputed: Double): KSuggestion? {
        if (!row.full || row.kBefore <= 0) return null
        val i = list.indexOfFirst { it.id == row.id }
        if (i < 0) return null
        val older = list.drop(i + 1)
        if (older.none { it.full }) return null
        val computed = row.odoComputedL
        if (computed < minComputed) return null
        val actual = row.liters + older.takeWhile { !it.full }.sumOf { it.liters }
        val kThen = row.kBefore
        return KSuggestion(actual, computed, kThen, true, (kThen * actual / computed).coerceIn(range))
    }

    // ---- on the settings and the database

    private val s get() = Repo.settings

    fun counters(gas: Boolean): TankCounters = if (gas)
        TankCounters(s.lpgAtRefillL, s.lpgUsedSinceRefillL, s.lpgUsedSinceFullL, s.lpgHadFull, true, s.lpgK, s.lpgOddK, levelTime(s.lpgLevelMs, System.currentTimeMillis()), s.lpgOverL)
    else TankCounters(s.fuelAtRefillL, s.usedSinceRefillL, s.usedSinceFullL, s.hadFullRefill, s.fuelLevelKnown, s.fuelK, s.fuelOddK, levelTime(s.fuelLevelMs, System.currentTimeMillis()), s.fuelOverL)

    /** Writes what changed only: the tracker adds its burn to the used-since counters every 30 s. */
    private fun store(gas: Boolean, was: TankCounters, c: TankCounters) {
        if (gas) {
            if (c.atRefillL != was.atRefillL) s.lpgAtRefillL = c.atRefillL
            if (c.usedSinceRefillL != was.usedSinceRefillL) s.lpgUsedSinceRefillL = c.usedSinceRefillL
            if (c.usedSinceFullL != was.usedSinceFullL) s.lpgUsedSinceFullL = c.usedSinceFullL
            if (c.hadFull != was.hadFull) s.lpgHadFull = c.hadFull
            if (c.k != was.k) s.lpgK = c.k
            if (c.oddK != was.oddK) s.lpgOddK = c.oddK
            if (c.overL != was.overL) s.lpgOverL = c.overL
        } else {
            if (c.atRefillL != was.atRefillL) s.fuelAtRefillL = c.atRefillL
            if (c.usedSinceRefillL != was.usedSinceRefillL) s.usedSinceRefillL = c.usedSinceRefillL
            if (c.usedSinceFullL != was.usedSinceFullL) s.usedSinceFullL = c.usedSinceFullL
            if (c.hadFull != was.hadFull) s.hadFullRefill = c.hadFull
            if (c.levelKnown != was.levelKnown) s.fuelLevelKnown = c.levelKnown
            if (c.k != was.k) s.fuelK = c.k
            if (c.oddK != was.oddK) s.fuelOddK = c.oddK
            if (c.overL != was.overL) s.fuelOverL = c.overL
            // a new count from a full tank with nothing calibrated: no reason to keep the old injector size
            if (c.k == 1.0 && c.oddK == 0.0 && c.usedSinceFullL < 1.0) s.naInjectorCc = FuelCalc.NA_CC
        }
    }

    /** What a full tank of this fuel holds by the settings; 0 = unknown. */
    fun usable(gas: Boolean): Double = if (gas) LpgCalc.usable(s.lpgTankL, s.lpgFillPct) else s.tankL.coerceAtLeast(0.0)

    fun range(gas: Boolean) = if (gas) LpgCalc.K_RANGE else FuelCal.K_RANGE

    /** The least stretch a calibration takes: a methane tank holds some 15–20 m³ in all. */
    fun minComputed(gas: Boolean) = if (gas && s.lpgMethane) 8.0 else FuelCal.MIN_COMPUTED_L
    private fun minActual(gas: Boolean) = if (gas && s.lpgMethane) 6.0 else FuelCal.MIN_ACTUAL_L

    /** Adds a refill of [liters] at [timeMs] (now unless entered later); the note for the screen. */
    fun add(liters: Double, price: Double, full: Boolean, timeMs: Long, gas: Boolean, nowMs: Long = System.currentTimeMillis()): String {
        flush?.invoke()
        val note = synchronized(lock) {
            val journal = Repo.db.refills(gas)
            // the price of today's petrol: an older refill entered late brings an older price, which the costs from now
            // on must not take
            if (setsPrice(timeMs, journal)) { if (gas) s.lpgPrice = price else s.pricePerL = price }
            val since = if (timeMs < nowMs - LATER_MS) Repo.db.usedSince(timeMs).let { if (gas) it.second else it.first } else 0.0
            // counted from a tank of 60 l nobody confirmed: kept for the day its size is entered, not told
            val guessed = !gas && s.levelGuessed
            val c = counters(gas)
            val r = add(c, liters, price, full, timeMs, gas, s.lpgMethane, usable(gas), since, journal, range(gas), minComputed(gas), minActual(gas))
            store(gas, c, r.counters)
            Repo.db.addRefill(r.row)
            if (!gas && full && !r.journalOnly && !r.levelKept && !s.tankEntered && (s.tankL > 0 || guessed || r.counters.atRefillL < 0)) s.fullOfDefaultTank()
            if (guessed && !full && !r.journalOnly) unknownNote(liters, gas, unit(gas, false)) else r.note
        }
        Repo.touch()
        return note
    }

    /** [now] replaces the row of its id; the notes for the screen. */
    fun edit(now: Refill): List<String> {
        val was = Repo.db.refills().firstOrNull { it.id == now.id } ?: return emptyList()
        return change(was, now)
    }

    fun delete(was: Refill): List<String> = change(was, null)

    private fun change(was: Refill, now: Refill?): List<String> {
        flush?.invoke()
        val notes = synchronized(lock) {
            val before = Repo.db.refills()
            if (now != null) Repo.db.updateRefill(now) else Repo.db.deleteRefill(was.id)
            val after = Repo.db.refills()
            val out = ArrayList<String>()
            for (gas in listOfNotNull(was.gas, now?.gas).distinct()) {
                val c = counters(gas)
                val (next, n) = afterChange(
                    c, before.filter { it.gas == gas }, after.filter { it.gas == gas },
                    was.takeIf { it.gas == gas }, now?.takeIf { it.gas == gas }, usable(gas), gas, s.lpgMethane,
                )
                store(gas, c, next)
                // the newest one marked «до полного» now, see [add]
                if (!gas && now?.full == true && !was.full && next.hadFull && s.levelGuessed) s.fullOfDefaultTank()
                out += n
            }
            out
        }
        Repo.touch()
        return notes
    }

    /** The coefficient of this fuel set from a suggestion, by the driver's tap. */
    fun applyK(gas: Boolean, k: Double) {
        synchronized(lock) {
            if (gas) { s.lpgK = k; s.lpgOddK = 0.0 } else { s.fuelK = k; s.fuelOddK = 0.0 }
        }
        Repo.touch()
    }

    /** As the screens' fmt, kept here so the logic has no UI in it. */
    private fun fmt(v: Double?, digits: Int = 1): String =
        if (v == null || v.isNaN() || v.isInfinite()) "—" else "%.${digits}f".format(v)
}

/** A refill's date and time as the steppers change it (the head unit's own date picker is a phone's, often missing). */
object RefillDate {
    /**
     * [ms] moved by [delta] of [field] (a java.util.Calendar field: the day carries into the month, as a calendar does),
     * never past [nowMs]: a refill can't be in the future.
     */
    fun shift(ms: Long, field: Int, delta: Int, nowMs: Long): Long {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = ms; add(field, delta) }
        return minOf(c.timeInMillis, nowMs)
    }
}
