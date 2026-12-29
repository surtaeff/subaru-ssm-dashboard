package kg.forester.sg

import kg.forester.sg.data.Refill
import kg.forester.sg.service.FuelCal
import kg.forester.sg.service.FuelCal.Outcome
import kg.forester.sg.service.LpgCalc
import kg.forester.sg.service.RefillBook
import kg.forester.sg.service.RefillDate
import kg.forester.sg.service.TankCounters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** The coefficient from full refills, and what a refill (added, changed or deleted) does to the counters. */
class RefillBookTest {
    private fun cal(k: Double, actual: Double, computed: Double, hadFull: Boolean = true, odd: Double = 0.0) =
        FuelCal.step(k, actual, computed, hadFull, odd)

    @Test fun theOwnersCoefficientFitsTheRangeNow() {
        // «не могу коэффициент расхода поправить»: 1.6 and 0.6 were dropped before (0.7–1.4)
        for (k in listOf(0.3, 0.6, 1.6, 2.2, 3.0)) assertTrue("$k", k in FuelCal.K_RANGE)
        assertFalse(0.29 in FuelCal.K_RANGE)
        assertFalse(3.01 in FuelCal.K_RANGE)
    }

    @Test fun calibrationSteps() {
        assertEquals(Outcome.FIRST, cal(1.0, 50.0, 0.0, hadFull = false).outcome)
        val little = cal(1.0, 10.0, 12.0)
        assertEquals(Outcome.TOO_LITTLE, little.outcome)
        assertEquals(1.0, little.k, 0.0)
        // 44 l in, 40 counted: k × 1.1
        val r = cal(1.0, 44.0, 40.0)
        assertEquals(Outcome.APPLIED, r.outcome)
        assertEquals(1.1, r.k, 1e-9)
        assertFalse(r.limited)
        // 1.8× off: one step is at most 1.25, the rest the next refills do; the suggestion says the whole
        val far = cal(1.0, 72.0, 40.0)
        assertEquals(Outcome.APPLIED, far.outcome)
        assertEquals(1.25, far.k, 1e-9)
        assertEquals(1.8, far.suggested!!, 1e-9)
        assertTrue(far.limited)
        // the range holds the result: past it only by a typed value
        assertEquals(3.0, cal(2.8, 48.0, 40.0).k, 1e-9)
        assertEquals(0.3, cal(0.33, 32.0, 40.0).k, 1e-9)
    }

    @Test fun aFarOffIntervalIsSkippedUntilTheNextOneSaysTheSame() {
        // 2.5× off: a data fault (a junk MAF reading) or the car? skipped, the figure kept
        val first = cal(1.0, 50.0, 20.0)
        assertEquals(Outcome.ODD, first.outcome)
        assertEquals(1.0, first.k, 0.0)
        assertEquals(2.5, first.oddK, 1e-9)
        assertEquals(2.5, first.suggested!!, 1e-9)
        // the next full tank says about the same: it is the car, k goes there at once
        val second = cal(1.0, 48.0, 20.0, odd = first.oddK)
        assertEquals(Outcome.CONFIRMED, second.outcome)
        assertEquals((2.4 + 2.5) / 2, second.k, 1e-9)
        assertEquals(0.0, second.oddK, 0.0)
        // a different far-off figure: skipped again, the new one kept
        val other = cal(1.0, 70.0, 20.0, odd = 2.5)
        assertEquals(Outcome.ODD, other.outcome)
        assertEquals(3.5, other.oddK, 1e-9)
        // an ordinary interval in between forgets the odd one
        assertEquals(0.0, cal(1.0, 44.0, 40.0, odd = 2.5).oddK, 0.0)
    }

    private fun counters(atRefill: Double = 30.0, sinceRefill: Double = 20.0, sinceFull: Double = 45.0, hadFull: Boolean = true, k: Double = 1.0) =
        TankCounters(atRefill, sinceRefill, sinceFull, hadFull, true, k, 0.0)

    private fun refill(id: Long, t: Long, l: Double, full: Boolean, gas: Boolean = false, computed: Double = 0.0, kBefore: Double = 0.0) =
        Refill(id, t, l, 60.0, full, computed, gas, kBefore)

    private fun add(c: TankCounters, l: Double, full: Boolean, t: Long, since: Double = 0.0, journal: List<Refill> = emptyList(), usable: Double = 60.0, gas: Boolean = false) =
        RefillBook.add(c, l, 60.0, full, t, gas, false, usable, since, journal, FuelCal.K_RANGE, FuelCal.MIN_COMPUTED_L, FuelCal.MIN_ACTUAL_L)

    @Test fun aFullRefillNowCalibratesAndFillsTheTank() {
        val journal = listOf(refill(2, 2_000, 10.0, false), refill(1, 1_000, 50.0, true))
        // 45 counted since the full one; 34 + 10 put in since: k × 44/45
        val r = add(counters(), 34.0, true, 3_000, journal = journal)
        assertFalse(r.journalOnly)
        assertEquals(44.0 / 45.0, r.counters.k, 1e-9)
        assertEquals(60.0, r.counters.atRefillL, 0.0)
        assertEquals(0.0, r.counters.usedSinceRefillL, 0.0)
        assertEquals(0.0, r.counters.usedSinceFullL, 0.0)
        assertEquals(45.0, r.row.odoComputedL, 0.0)
        assertEquals(1.0, r.row.kBefore, 0.0)
        assertTrue(r.note.startsWith("Калибровка"))
    }

    @Test fun theFirstFullRefillOnlyMarksTheStart() {
        val r = add(counters(hadFull = false), 40.0, true, 3_000)
        assertTrue(r.counters.hadFull)
        assertEquals(1.0, r.counters.k, 0.0)
        assertTrue(r.note.contains("Калибровка будет после следующего"))
    }

    @Test fun aPartOfATankAddsToTheLevel() {
        // 30 at the refill − 20 used + 25 = 35
        val r = add(counters(), 25.0, false, 3_000)
        assertEquals(35.0, r.counters.atRefillL, 1e-9)
        assertEquals(0.0, r.counters.usedSinceRefillL, 0.0)
        assertEquals(45.0, r.counters.usedSinceFullL, 0.0)
        // never over the tank
        assertEquals(60.0, add(counters(), 70.0, false, 3_000).counters.atRefillL, 0.0)
    }

    /** It was counted from an empty tank: 20 l put into a half full one read «В баке ≈ 20 л». */
    @Test fun aPartOfATankLeavesAnUnknownLevelUnknown() {
        val r = add(TankCounters(-1.0, 5.0, 5.0, false, false, 1.0, 0.0), 20.0, false, 3_000)
        assertEquals(-1.0, r.counters.atRefillL, 0.0)
        assertFalse(r.counters.levelKnown)
        assertEquals(0.0, r.counters.usedSinceRefillL, 0.0)
        assertEquals("the calibration's count goes on", 5.0, r.counters.usedSinceFullL, 0.0)
        assertTrue(r.note, r.note.startsWith("Добавлено") && "неизвестно" in r.note && "≈" !in r.note)
        // a full one after it: known from then on, and so is the next part
        val full = add(r.counters, 40.0, true, 4_000)
        assertEquals(60.0, full.counters.atRefillL, 0.0)
        assertTrue(full.counters.levelKnown)
        assertEquals(50.0, add(full.counters.copy(usedSinceRefillL = 20.0), 10.0, false, 5_000).counters.atRefillL, 1e-9)
        // gas the same: its level alone tells, the flag is petrol's
        val gas = add(TankCounters(-1.0, 5.0, 5.0, false, true, 1.2, 0.0), 20.0, false, 3_000, gas = true)
        assertEquals(-1.0, gas.counters.atRefillL, 0.0)
        assertTrue("неизвестно" in gas.note)
    }

    /** A full refill of a tank nobody gave the size of: what was left and what went in, not the litres of the refill before. */
    @Test fun aFullRefillOfATankOfUnknownSize() {
        assertEquals(10.0 + 34.0, add(counters(), 34.0, true, 3_000, usable = 0.0).counters.atRefillL, 1e-9)
        val unknown = add(TankCounters(-1.0, 5.0, 5.0, false, false, 1.0, 0.0), 34.0, true, 3_000, usable = 0.0).counters
        assertEquals(-1.0, unknown.atRefillL, 0.0)
        assertFalse(unknown.levelKnown)
        assertTrue("it still starts the calibration", unknown.hadFull)
    }

    @Test fun aRefillEnteredLaterCountsWhatWasBurntSince() {
        // entered two hours late: 8 l burnt since, they stay on the counters
        val r = add(counters(), 34.0, true, 3_000, since = 8.0, journal = listOf(refill(1, 1_000, 50.0, true)))
        assertEquals(8.0, r.counters.usedSinceRefillL, 0.0)
        assertEquals(8.0, r.counters.usedSinceFullL, 0.0)
        // the calibration compares the stretch up to the refill: 45 − 8 counted then
        assertEquals(37.0, r.row.odoComputedL, 0.0)
        assertEquals(34.0 / 37.0, r.counters.k, 1e-9)
        // more burnt «since» than since the last refill (the buckets and the counters disagree): held to the counters
        assertEquals(20.0, add(counters(), 10.0, false, 3_000, since = 99.0).counters.usedSinceRefillL, 0.0)
    }

    @Test fun aRefillOlderThanTheNewestGoesToTheJournalOnly() {
        val c = counters()
        val r = add(c, 30.0, true, 500, journal = listOf(refill(1, 1_000, 50.0, true)))
        assertTrue(r.journalOnly)
        assertEquals(c, r.counters)
        assertEquals(500L, r.row.timeMs)
        assertTrue(r.note.contains("остаток и коэффициент не пересчитаны"))
        // a partial one after the last full tank, entered after a newer refill: its litres are in the tank now
        val journal = listOf(refill(3, 2_000, 10.0, false), refill(1, 1_000, 50.0, true))
        val part = add(c, 15.0, false, 1_500, journal = journal)
        assertTrue(part.journalOnly)
        assertEquals(45.0, part.counters.atRefillL, 1e-9)
        assertEquals(c.usedSinceRefillL, part.counters.usedSinceRefillL, 0.0)
        assertEquals(c.k, part.counters.k, 0.0)
        assertTrue(part.note, part.note.contains("поправлен на +15"))
        // a full one in between: the stretch since the last full tank is no longer the counted one, the next calibration starts over
        val full = add(c, 15.0, true, 1_500, journal = journal)
        assertFalse(full.counters.hadFull)
        assertEquals(c.k, full.counters.k, 0.0)
        assertEquals(c.atRefillL, full.counters.atRefillL, 0.0)
    }

    @Test fun gasUsesItsOwnRangeAndUnit() {
        val c = TankCounters(-1.0, 0.0, 30.0, true, true, 1.2, 0.0)
        val r = RefillBook.add(c, 36.0, 30.0, true, 3_000, true, false, 48.0, 0.0, listOf(refill(1, 1_000, 40.0, true, gas = true)), LpgCalc.K_RANGE, 15.0, 10.0)
        // 36 in, 30 counted: 1.2 × 1.2
        assertEquals(1.44, r.counters.k, 1e-9)
        assertEquals(48.0, r.counters.atRefillL, 0.0)
        assertTrue(r.row.gas)
    }

    @Test fun theNoteOfASkippedCalibrationSaysWhatToDo() {
        val r = FuelCal.step(1.0, 50.0, 20.0, true, 0.0)
        val n = RefillBook.calibrationNote(r, 50.0, 20.0, false, "л")
        assertTrue(n, n.contains("2.500") || n.contains("2,500"))
        assertTrue(n, n.contains("Топливо"))
        assertTrue(n, n.contains("следующая заправка до полного"))
    }

    // ---- changes in the journal

    private val journal = listOf(
        refill(4, 4_000, 10.0, false), refill(3, 3_000, 15.0, false), refill(2, 2_000, 50.0, true, computed = 48.0, kBefore = 1.1),
        refill(1, 1_000, 45.0, true),
    )

    private fun change(before: List<Refill>, was: Refill?, now: Refill?, c: TankCounters = counters()): Pair<TankCounters, List<String>> {
        val after = (before.filter { it.id != was?.id } + listOfNotNull(now)).sortedByDescending { it.timeMs }
        return RefillBook.afterChange(c, before, after, was, now, 60.0, false, false)
    }

    @Test fun litresOfAPartialSinceTheLastFullMoveTheLevel() {
        val (c, notes) = change(journal, journal[0], journal[0].copy(liters = 12.5))
        assertEquals(32.5, c.atRefillL, 1e-9)
        assertTrue(c.hadFull)
        assertEquals(1, notes.size)
        // its date moved but still after the last full one: nothing to change
        assertEquals(counters(), change(journal, journal[1], journal[1].copy(timeMs = 3_500)).first)
        // deleted: the level goes down by it
        assertEquals(15.0, change(journal, journal[1], null).first.atRefillL, 1e-9)
    }

    @Test fun anOlderRefillChangesNothing() {
        // the litres of the full one before the last: history only
        val (c, notes) = change(journal, journal[3], journal[3].copy(liters = 40.0))
        assertEquals(counters(), c)
        assertTrue(notes.isEmpty())
    }

    @Test fun theLastFullOneChangedStartsTheCalibrationOver() {
        // deleted: the next full refill would compare the wrong stretch, so it doesn't calibrate
        val (c, notes) = change(journal, journal[2], null)
        assertFalse(c.hadFull)
        assertEquals(1.0, c.k, 0.0)
        assertTrue(notes.first().contains("новый отсчёт"))
        // unmarked as full, or moved before the older full one: the same
        assertFalse(change(journal, journal[2], journal[2].copy(full = false)).first.hadFull)
        assertFalse(change(journal, journal[2], journal[2].copy(timeMs = 500)).first.hadFull)
    }

    @Test fun theNewestMarkedFullStartsTheStretchItself() {
        val (c, notes) = change(journal, journal[0], journal[0].copy(full = true))
        assertTrue(c.hadFull)
        assertEquals(60.0, c.atRefillL, 0.0)
        assertEquals(c.usedSinceRefillL, c.usedSinceFullL, 0.0)
        assertTrue(notes.first().contains("до полного"))
        // an older partial marked full: the stretch can't be known, start over
        assertFalse(change(journal, journal[1], journal[1].copy(full = true)).first.hadFull)
    }

    @Test fun anEditNeverChangesTheCoefficient() {
        for ((was, now) in listOf(journal[0] to journal[0].copy(liters = 30.0), journal[2] to null, journal[0] to journal[0].copy(full = true))) {
            assertEquals(1.0, change(journal, was, now, counters(k = 1.0)).first.k, 0.0)
        }
    }

    // ---- the level the driver wrote in, and refills older than it

    /** Gas: 40 l written in at 5 000, a tank of 48. */
    private val told = TankCounters(40.0, 0.0, 0.0, false, true, 1.2, 0.0, levelMs = 5_000)

    private fun gasChange(c: TankCounters, before: List<Refill>, was: Refill?, now: Refill?): Pair<TankCounters, List<String>> {
        val after = (before.filter { it.id != (was ?: now)?.id } + listOfNotNull(now)).sortedByDescending { it.timeMs }
        return RefillBook.afterChange(c, before, after, was, now, 48.0, true, false)
    }

    @Test fun oldRefillsMadeGasLeaveTheTypedLevelAlone() {
        // the gas system set up, the litres in its tank written in, then the old refills changed from petrol to gas
        val old = refill(1, 1_000, 30.0, false, gas = true)
        val (c, notes) = gasChange(told, emptyList(), null, old)
        assertEquals(told, c)
        assertTrue(notes.toString(), notes.single().contains("не изменился"))
        // the wrong one, put back; its litres corrected; deleted: the level is still the driver's
        assertEquals(told, gasChange(told, listOf(old), old, null).first)
        assertEquals(told, gasChange(told, listOf(old), old, old.copy(liters = 15.0)).first)
        // nothing of the level in it: nothing to say
        assertTrue(gasChange(told, listOf(old), old, old.copy(pricePerL = 40.0)).second.isEmpty())
    }

    @Test fun aRefillAfterTheTypedLevelStillMovesIt() {
        val new = refill(2, 6_000, 5.0, false, gas = true)
        assertEquals(45.0, gasChange(told, emptyList(), null, new).first.atRefillL, 1e-9)
        val with = told.copy(atRefillL = 45.0)
        assertEquals(43.0, gasChange(with, listOf(new), new, new.copy(liters = 3.0)).first.atRefillL, 1e-9)
        // its date put before the driver's figure: it is in that figure
        assertEquals(40.0, gasChange(with, listOf(new), new, new.copy(timeMs = 4_000)).first.atRefillL, 1e-9)
    }

    @Test fun whatDidntFitTheTankComesOffFirst() {
        // no typed level: 30 l on 40 in a tank of 48, and back again. It was 18 l then
        val c0 = told.copy(levelMs = 0)
        val r = refill(1, 1_000, 30.0, false, gas = true)
        val full = gasChange(c0, emptyList(), null, r).first
        assertEquals(48.0, full.atRefillL, 1e-9)
        assertEquals(22.0, full.overL, 1e-9)
        assertEquals(c0, gasChange(full, listOf(r), r, null).first)
        // less by a part of it only
        assertEquals(45.0, gasChange(full, listOf(r), r, r.copy(liters = 5.0)).first.atRefillL, 1e-9)
        // the same for a refill just added and deleted
        val added = add(counters(atRefill = 55.0, sinceRefill = 0.0), 20.0, false, 3_000)
        assertEquals(60.0, added.counters.atRefillL, 1e-9)
        assertEquals(15.0, added.counters.overL, 1e-9)
        assertEquals(55.0, RefillBook.afterChange(added.counters, listOf(added.row), emptyList(), added.row, null, 60.0, false, false).first.atRefillL, 1e-9)
        // the next refill starts from what is in the tank
        assertEquals(0.0, add(added.counters.copy(usedSinceRefillL = 30.0), 10.0, false, 4_000).counters.overL, 0.0)
    }

    @Test fun aRefillEnteredWithATimeBeforeTheTypedLevel() {
        // poured in, the level written in, the refill entered after that with its own time
        val part = add(counters(atRefill = 40.0, sinceRefill = 2.0).copy(levelMs = 5_000), 15.0, false, 4_000, since = 3.0)
        assertEquals(40.0, part.counters.atRefillL, 0.0)
        assertEquals(2.0, part.counters.usedSinceRefillL, 0.0)
        assertTrue(part.levelKept)
        assertTrue(part.note, part.note.contains("не изменился"))
        // a full one calibrates as ever, the level stays the driver's
        val full = add(counters(atRefill = 58.0, sinceRefill = 2.0, sinceFull = 43.0).copy(levelMs = 5_000), 44.0, true, 4_000, since = 3.0)
        assertEquals(58.0, full.counters.atRefillL, 0.0)
        assertEquals(2.0, full.counters.usedSinceRefillL, 0.0)
        assertEquals(3.0, full.counters.usedSinceFullL, 0.0)
        assertEquals(40.0, full.row.odoComputedL, 0.0)
        assertEquals(1.1, full.counters.k, 1e-9)
        assertTrue(full.levelKept)
        // after it: as before
        assertFalse(add(counters().copy(levelMs = 2_000), 34.0, true, 3_000).levelKept)
    }

    @Test fun marksOfFullBeforeTheTypedLevel() {
        val r = refill(1, 1_000, 30.0, false, gas = true)
        val (c, notes) = gasChange(told, listOf(r), r, r.copy(full = true))
        // full then, not now
        assertEquals(40.0, c.atRefillL, 0.0)
        assertFalse(c.hadFull)
        assertFalse(notes.toString(), notes.any { it.contains("Проверьте") || it.contains("считается от полного") })
        // without a typed level the driver is still asked to look at it
        assertTrue(gasChange(told.copy(levelMs = 0, hadFull = true), listOf(r.copy(full = true)), r.copy(full = true), null).second.any { it.contains("Проверьте") })
    }

    @Test fun theTimeOfTheTypedLevelFromAWrongClock() {
        assertEquals(5_000L, RefillBook.levelTime(5_000, 9_000))
        assertEquals(0L, RefillBook.levelTime(50_000, 9_000))
        assertEquals(0L, RefillBook.levelTime(0, 9_000))
    }

    @Test fun theSuggestionOfAFullRefill() {
        // the full one of id 2: 50 in since the full one before, 48 counted at k 1.1 → 1.1 × 50/48
        val s = RefillBook.suggestion(journal[2], journal, 1.3, FuelCal.K_RANGE, FuelCal.MIN_COMPUTED_L)
        assertNotNull(s)
        assertEquals(1.1 * 50 / 48, s!!.k, 1e-9)
        assertTrue(s.kThenKnown)
        // partial, the first full one, too short a stretch: none
        assertNull(RefillBook.suggestion(journal[0], journal, 1.0, FuelCal.K_RANGE, 20.0))
        assertNull(RefillBook.suggestion(journal[3], journal, 1.0, FuelCal.K_RANGE, 20.0))
        assertNull(RefillBook.suggestion(journal[2].copy(odoComputedL = 5.0), listOf(journal[2].copy(odoComputedL = 5.0), journal[3]), 1.0, FuelCal.K_RANGE, 20.0))
        // a row from before the coefficient was kept: none. Today's k can't stand in, the refill's own calibration
        // already moved it: k 1.0, 50 in against 40 counted made 1.25 at the refill, and 1.25 × 50/40 = 1.5625 would
        // apply the same correction twice
        val old = journal[2].copy(kBefore = 0.0, odoComputedL = 40.0)
        assertNull(RefillBook.suggestion(old, listOf(old, journal[3]), 1.25, FuelCal.K_RANGE, 20.0))
    }

    @Test fun onlyTheNewestRefillSetsThePrice() {
        // an older refill entered late carries an older price: the price for the costs from now on stays
        assertTrue(RefillBook.setsPrice(5_000, journal))
        assertTrue(RefillBook.setsPrice(journal[0].timeMs, journal))
        assertFalse(RefillBook.setsPrice(journal[0].timeMs - 1, journal))
        assertTrue(RefillBook.setsPrice(1, emptyList()))
    }

    @Test fun theDateSteppersCarryAndStopAtNow() {
        val c = Calendar.getInstance().apply { set(2026, Calendar.OCTOBER, 31, 23, 58, 0); set(Calendar.MILLISECOND, 0) }
        val t = c.timeInMillis
        val far = t + 10 * 86_400_000L
        val next = Calendar.getInstance().apply { timeInMillis = RefillDate.shift(t, Calendar.DAY_OF_MONTH, 1, far) }
        assertEquals(Calendar.NOVEMBER, next.get(Calendar.MONTH))
        assertEquals(1, next.get(Calendar.DAY_OF_MONTH))
        val m = Calendar.getInstance().apply { timeInMillis = RefillDate.shift(t, Calendar.MINUTE, 5, far) }
        assertEquals(3, m.get(Calendar.MINUTE))
        assertEquals(0, m.get(Calendar.HOUR_OF_DAY))
        // a refill can't be in the future
        assertEquals(t, RefillDate.shift(t, Calendar.HOUR_OF_DAY, 1, t))
        assertEquals(t - 86_400_000L, RefillDate.shift(t, Calendar.DAY_OF_MONTH, -1, t))
    }
}
