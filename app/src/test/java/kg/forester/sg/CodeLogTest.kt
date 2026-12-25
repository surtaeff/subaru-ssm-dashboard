package kg.forester.sg

import kg.forester.sg.data.CodeLog
import kg.forester.sg.data.CodeLog.Code
import kg.forester.sg.data.CodeLog.ENGINE
import kg.forester.sg.data.CodeLog.GEARBOX
import kg.forester.sg.data.FalseCodes
import kg.forester.sg.service.CodeJournal
import kg.forester.sg.service.CodeWatch
import kg.forester.sg.service.currentCodeKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class CodeLogTest {
    private val rom = "2F12785606"
    private fun at(s: String) = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).parse(s)!!.time
    private val t0 = at("25.12.2026 14:05")
    private val five = 5 * 60_000L
    private val lean = Code("P0171", "Слишком бедная смесь", "SYSTEM TOO LEAN")
    private val cat = Code("P0420", "Катализатор", "CATALYST")

    private fun CodeLog.State.look(vararg c: Code, at: Long, unit: String = ENGINE, car: String = rom, odo: Int? = null) =
        CodeLog.step(this, unit, car, c.toList(), at, odo)

    @Test fun theFirstLookAfterTheUpdateWarnsOfNothing() {
        // a car that has driven with P0420 for a year gets the update: the code is written down, nobody is alarmed
        val r = CodeLog.State().look(cat, at = t0)
        assertTrue(r.fresh.isEmpty())
        val e = r.state.entries.single()
        assertNull(e.afterMs)
        assertEquals("Был уже при первой проверке 25.12.2026 в 14:05", CodeLog.came(e))
        // nor at the looks that follow
        assertTrue(r.state.look(cat, at = t0 + five).fresh.isEmpty())
    }

    @Test fun aNewCodeIsToldOnceAndKeepsTheTwoLooksItCameBetween() {
        var s = CodeLog.State().look(at = t0).state
        val r = s.look(cat, at = t0 + five, odo = 182_340)
        assertEquals(listOf("P0420"), r.fresh.map { it.code })
        val e = r.state.entries.single()
        assertEquals("Появился 25.12.2026 между 14:05 и 14:10", CodeLog.came(e))
        assertEquals(182_340, e.odoKm)
        s = r.state
        val again = s.look(cat, lean, at = t0 + 2 * five)
        assertEquals("only the second one is new", listOf("P0171"), again.fresh.map { it.code })
        assertEquals(2, again.state.entries.size)
        assertEquals("newest first", "P0171", again.state.entries[0].code)
    }

    @Test fun aCodeThatWentAndCameBack() {
        var s = CodeLog.State().look(at = t0).state.look(cat, at = t0 + five).state
        s = s.look(at = t0 + 2 * five).state
        val gone = s.entries.single()
        assertEquals("Пропал 25.12.2026 между 14:10 и 14:15", CodeLog.ended(gone, present = false))
        // back within the day: a second entry, but no second warning for a code that comes and goes
        val back = s.look(cat, at = t0 + 3 * five)
        assertEquals(2, back.state.entries.size)
        assertTrue(back.fresh.isEmpty())
        // back the next day it is news again
        val later = s.look(cat, at = t0 + 30 * 3_600_000L)
        assertEquals(1, later.fresh.size)
    }

    @Test fun aLookAcrossDaysSaysBothDays() {
        val s = CodeLog.State().look(at = t0).state.look(cat, at = at("26.12.2026 09:10")).state
        assertEquals("Появился между 25.12.2026 14:05 и 26.12.2026 09:10", CodeLog.came(s.entries.single()))
    }

    @Test fun theUnitsAndTheCarsAreApart() {
        var s = CodeLog.State().look(at = t0).state
        // the gearbox's first look comes later: its code was there before, for all we know
        val g = s.look(Code("P0705"), at = t0 + five, unit = GEARBOX)
        assertTrue(g.fresh.isEmpty())
        s = g.state
        // the engine having none closes nothing of the gearbox's
        s = s.look(at = t0 + 2 * five).state
        assertNull(s.entries.single { it.unit == GEARBOX }.goneMs)
        // the settings restored on another car: its codes are a first look of their own, the other car's stay as they are
        val other = s.look(cat, at = t0 + 3 * five, car = "4452594107")
        assertTrue(other.fresh.isEmpty())
        assertEquals(2, other.state.entries.size)
        assertNull(other.state.entries.single { it.unit == GEARBOX }.goneMs)
        // with no link the journal is still about the car looked at last
        assertEquals("4452594107", CodeLog.lastCar(other.state))
        assertEquals("", CodeLog.lastCar(CodeLog.State()))
    }

    @Test fun aClearedCode() {
        val s = CodeLog.State().look(at = t0).state.look(cat, at = t0 + five).state
        val pressed = at("25.12.2026 17:02")
        val c = CodeLog.cleared(s, ENGINE, rom, pressed)
        assertEquals("Сброшен 25.12.2026 в 17:02", CodeLog.ended(c.entries.single(), present = false))
        // read on until the ignition has been off: no new code, and it says so
        val still = c.look(cat, at = pressed + 60_000)
        assertTrue(still.fresh.isEmpty())
        assertEquals(1, still.state.entries.size)
        assertEquals("Есть сейчас, хотя 25.12.2026 в 17:02 его сбрасывали", CodeLog.ended(still.state.entries.single(), present = true))
        val off = still.state.look(at = pressed + five)
        assertEquals("Сброшен 25.12.2026 в 17:02", CodeLog.ended(off.state.entries.single(), present = false))
        // a cleared code that comes again is worth a warning the same day
        assertEquals(1, off.state.look(cat, at = pressed + 2 * five).fresh.size)
        // one that outlived its clear for days and then went, went by itself
        val days = still.state.look(cat, at = pressed + 3 * 24 * 3_600_000L).state.look(at = pressed + 3 * 24 * 3_600_000L + five).state
        assertTrue(CodeLog.ended(days.entries.single(), false).startsWith("Пропал"))
    }

    @Test fun presentOnlyWithALinkAndARecentLook() {
        val s = CodeLog.State().look(at = t0).state.look(cat, at = t0 + five).state
        val e = s.entries.single()
        assertTrue(CodeLog.presentNow(s, e, connected = true, now = t0 + 2 * five))
        assertFalse(CodeLog.presentNow(s, e, connected = false, now = t0 + 2 * five))
        assertFalse(CodeLog.presentNow(s, e, connected = true, now = t0 + 3_600_000L))
        assertEquals("Был при последней проверке 25.12.2026 в 14:10", CodeLog.ended(e, present = false))
        // OBD-II keeps a code stored long after the fault: never «есть сейчас»
        val obd = CodeLog.State().look(cat, at = t0, car = CodeLog.OBD + "1f").state
        assertFalse(CodeLog.presentNow(obd, obd.entries.single(), connected = true, now = t0 + 1000))
    }

    @Test fun aClockSetBackTurnsNoIntervalRound() {
        val s = CodeLog.State().look(at = t0).state.look(cat, at = t0 - 3_600_000L).state
        val e = s.entries.single()
        assertTrue(e.afterMs!! <= e.seenMs)
        val gone = s.look(at = t0 - 2 * 3_600_000L).state.entries.single()
        assertTrue(gone.goneMs!! >= gone.lastMs)
    }

    @Test fun aHundredEntriesTheOldestClosedOnesGo() {
        var s = CodeLog.State().look(cat, at = t0).state
        for (i in 1..250) s = s.look(cat, *(if (i % 2 == 1) arrayOf(lean) else emptyArray<Code>()), at = t0 + i * five).state
        assertEquals(CodeLog.MAX, s.entries.size)
        // the one still there is the oldest of all and stays: dropped, it would look new
        assertEquals(1, s.entries.count { it.code == "P0420" })
        assertTrue(s.look(cat, at = t0 + 251 * five).fresh.isEmpty())
    }

    @Test fun anAnswerThatIsNoCodesIsVoid() {
        val s = CodeLog.State().look(at = t0).state
        val junk = Array(CodeLog.TOO_MANY + 1) { Code("P%04d".format(it)) }
        val r = s.look(*junk, at = t0 + five)
        assertEquals(s, r.state)
        assertTrue(r.fresh.isEmpty())
    }

    @Test fun theNumberOfCodesOfAnObdCar() {
        val (first, a) = CodeLog.counted(CodeLog.State(), "OBD 1", 2)
        assertFalse("the first look", a)
        assertFalse(CodeLog.counted(first, "OBD 1", 2).second)
        assertFalse(CodeLog.counted(first, "OBD 1", 1).second)
        assertTrue(CodeLog.counted(first, "OBD 1", 3).second)
        assertFalse("another car", CodeLog.counted(first, "OBD 2", 3).second)
        // cleared: the count starts over with the next look
        assertFalse(CodeLog.counted(CodeLog.cleared(first, ENGINE, "OBD 1", t0), "OBD 1", 3).second)
    }

    @Test fun keptAsJsonAndBack() {
        var s = CodeLog.State().look(cat, at = t0).state.look(cat, lean, at = t0 + five, odo = 1000).state
        s = CodeLog.cleared(s, ENGINE, rom, t0 + five + 1).look(lean, at = t0 + 2 * five).state
        s = CodeLog.counted(s, "OBD 1", 3).first
        assertEquals(s, CodeLog.parse(CodeLog.format(s)))
        assertEquals(CodeLog.State(), CodeLog.parse(""))
        assertEquals(CodeLog.State(), CodeLog.parse("{broken"))
        assertEquals(CodeLog.State(), CodeLog.parse("{}"))
    }

    @Test fun theWarningNamesTheCodesAndTheUnit() {
        fun fresh(unit: String, vararg c: String) = c.map { CodeLog.Entry(unit, rom, it, "", "", 1, 2, 2) }
        assertEquals("Новый код ошибки двигателя: P0420. Подробнее: экран «Ошибки»", CodeLog.warning(fresh(ENGINE, "P0420")))
        assertEquals("Новый код ошибки АКПП: P0705. Подробнее: экран «Ошибки»", CodeLog.warning(fresh(GEARBOX, "P0705")))
        assertEquals("Новые коды ошибок: P0420, P0171. Подробнее: экран «Ошибки»", CodeLog.warning(fresh(ENGINE, "P0420", "P0171")))
        assertTrue(CodeLog.warning(fresh(ENGINE, "P1", "P2", "P3", "P4", "P5", "P6")).contains("P4 и ещё 2."))
    }

    // ---- a look that says nothing ----

    @Test fun aLookBeforeTheUnitsOwnChecksIsNotWrittenDown() {
        val w = CodeWatch()
        w.newConnection(0, fragile = true)
        assertFalse("right after connecting", w.found(100, codes = true))
        assertTrue("made again after the start-up checks", w.found(CodeWatch.FIRST_MS, codes = true))
        val usual = CodeWatch()
        usual.newConnection(0)
        assertTrue(usual.found(CodeWatch.FIRST_MS, codes = false))
    }

    @Test fun aHeadUnitsClockThatIsNotSetYet() {
        // it starts at 01.01 and is put right a minute later
        assertFalse(CodeJournal.clockRight(at("01.01.2020 00:01"), 0L))
        assertFalse(CodeJournal.clockRight(at("01.01.2027 00:01"), at("20.03.2027 10:00")))
        assertTrue(CodeJournal.clockRight(at("20.03.2027 10:05"), at("20.03.2027 10:00")))
    }

    // ---- bits that mean nothing on a ROM ----

    @Test fun theFalseCoolantCodeOfOneRom() {
        assertTrue(FalseCodes.known("2F04207406", gearbox = false, addr = 0x91, bit = 0))
        assertTrue(FalseCodes.known("2f04207406", gearbox = false, addr = 0x91, bit = 0))
        // its neighbours, the other unit, another ROM of the same family and no ROM at all are what they say
        assertFalse(FalseCodes.known("2F04207406", gearbox = false, addr = 0x91, bit = 1))
        assertFalse(FalseCodes.known("2F04207406", gearbox = false, addr = 0x8F, bit = 0))
        assertFalse(FalseCodes.known("2F04207406", gearbox = true, addr = 0x91, bit = 0))
        assertFalse(FalseCodes.known("2F04207006", gearbox = false, addr = 0x91, bit = 0))
        assertFalse(FalseCodes.known(null, gearbox = false, addr = 0x91, bit = 0))
    }

    @Test fun itIsP0117InTheTableAndTheRegularLookLeavesItOut() {
        val table = org.json.JSONArray(java.io.File("src/main/assets/ssm_dtc.json").readText())
        val codes = (0 until table.length()).map { table.getJSONObject(it) }.filter { it.getString("tmp") == "0x91" && it.getInt("bit") == 0 }.map { it.getString("code") }
        assertEquals(listOf("P0117"), codes)
        // as DtcRepo.readCurrent does it: both bits set, one of them real
        val set = currentCodeKeys(listOf(0x91 to 0, 0x91 to 1, 0x8E to 2), mapOf(0x91 to 0b11, 0x8E to 0))
        assertEquals(setOf(0x91 to 0, 0x91 to 1), set)
        assertEquals(listOf(0x91 to 1), set.filterNot { (a, b) -> FalseCodes.known("2F04207406", false, a, b) })
    }
}
