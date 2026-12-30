package kg.forester.sg

import kg.forester.sg.data.DiagReport
import kg.forester.sg.data.DiagReport.Code
import kg.forester.sg.data.DiagReport.Input
import kg.forester.sg.data.DiagReport.Read
import kg.forester.sg.data.I18n
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

class DiagReportTest {
    private fun at(s: String) = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).parse(s)!!.time
    private val now = at("25.12.2026 17:10")
    private val full = Input(
        version = "1.0-beta28", nowMs = now, car = "Forester XT · 2.0 турбо", rom = "2F12785606", vin = "JF1SG5LR54G012345", mileage = "182340 км",
        engine = Read(at("25.12.2026 17:08"), listOf(
            Code("P0420", "Катализатор", now = true, stored = true),
            Code("P0117", "Датчик ОЖ, низкий сигнал", now = true, stored = false, idle = true),
        )),
        live = listOf("Температура ОЖ" to "88 °C", "IAM" to "1,00"),
        journal = List(12) { "P042$it · двигатель" },
    )

    @After fun russian() { I18n.english = false; I18n.install(emptyList()) }

    @Test fun aFullReport() {
        val t = DiagReport.text(full).lines()
        assertEquals("Отчёт CarPulse 1.0-beta28, 25.12.2026 17:10", t[0])
        assertTrue("Двигатель, прочитано 25.12.2026 17:08, кодов: 2" in t)
        assertTrue("P0420 (есть сейчас, в памяти): Катализатор" in t)
        // the false one is in it, and marked
        val i = t.indexOf("P0117 (есть сейчас): Датчик ОЖ, низкий сигнал")
        assertTrue(i > 0)
        assertEquals("На этой прошивке ЭБУ этот признак ставится и у исправных машин", t[i + 1])
        // a unit nobody asked is not a clean one
        assertTrue("АКПП: коды не читались" in t)
        assertTrue("Температура ОЖ: 88 °C" in t)
        assertEquals("the last ten of the journal", 10, t.count { it.endsWith("· двигатель") })
        assertEquals("Показания взяты из блоков управления. «Кодов нет» не значит, что машина исправна.", t.last())
    }

    @Test fun theVinIsCutUnlessAskedFor() {
        val t = DiagReport.text(full)
        assertTrue(t.contains("VIN: JF1SG5•••••••••••"))
        assertFalse(t.contains("012345"))
        assertTrue(DiagReport.text(full.copy(showVin = true)).contains("VIN: JF1SG5LR54G012345"))
        assertFalse(DiagReport.text(full.copy(vin = "")).contains("VIN"))
        assertEquals("ABC", DiagReport.hidden("ABC"))
    }

    @Test fun nothingReadAndNoLink() {
        val t = DiagReport.text(Input(version = "1", nowMs = now)).lines()
        assertTrue("Двигатель: коды не читались" in t)
        assertTrue("АКПП: коды не читались" in t)
        assertTrue("Показаний нет: ЭБУ не на связи" in t)
        assertFalse(t.any { "журнала" in it })
    }

    @Test fun oneUnitReadAndClean() {
        val t = DiagReport.text(full.copy(engine = Read(now, emptyList()), hasGearbox = false)).lines()
        assertTrue("Двигатель, прочитано 25.12.2026 17:10: кодов нет" in t)
        assertFalse(t.any { it.startsWith("АКПП") })
    }

    /** OBD-II tells stored from pending, not whether the fault is there now, and not every unit answers about the pending. */
    @Test fun anObdCarsCodesAreCalledWhatTheyAre() {
        val t = DiagReport.text(full.copy(engine = Read(now, listOf(Code("P0420", "Катализатор", true, true), Code("P0171", "Бедная смесь", true, false)), obd = true))).lines()
        assertTrue("P0420 (записан): Катализатор" in t)
        assertTrue("P0171 (ожидает подтверждения): Бедная смесь" in t)
        assertFalse(t.any { "есть сейчас" in it })
        val part = DiagReport.text(full.copy(engine = Read(now, emptyList(), obd = true, partly = true))).lines()
        assertTrue("Двигатель, прочитано 25.12.2026 17:10: записанных кодов нет" in part)
        assertTrue("Ожидающие коды блок не отдал" in part)
    }

    @Test fun theDemoSaysSoFirst() {
        assertEquals("ДЕМО, данные выдуманы", DiagReport.text(full.copy(demo = true)).lines()[0])
    }

    @Test fun english() {
        I18n.install(File("src/main/assets/i18n/en.tsv").readLines())
        I18n.english = true
        val t = DiagReport.text(full.copy(engine = Read(now, listOf(Code("P0420", "CATALYST", true, true))), car = "Forester XT", mileage = "182340 km", journal = emptyList()))
        assertFalse(t, t.any { it in 'Ѐ'..'ӿ' })
        assertTrue(t, t.contains("Engine, read 25.12.2026 17:10, codes: 1"))
        assertTrue(t, t.contains("P0420 (present now, stored): CATALYST"))
    }

    /** A pre-1999 unit with unknown code addresses: «коды не читались» said nothing though the map had been taken. */
    @Test fun aUnitWithoutKnownCodesGivesItsMap() {
        val old = Input(version = "1", nowMs = now, hasGearbox = false)
        val map = DiagReport.Memory(now, listOf("0000: 01 0B", "0010: 00 83"), listOf("0045 00→08 (bit 4)"))
        val t = DiagReport.text(old.copy(memory = map)).lines()
        val i = t.indexOf("Двигатель: адреса кодов ошибок у этого блока пока неизвестны")
        assertTrue(i > 0)
        assertEquals(listOf("Карта памяти блока, снята 25.12.2026 17:10:", "0000: 01 0B", "0010: 00 83", "С прошлой карты изменилось: 0045 00→08 (bit 4)"), t.subList(i + 1, i + 5))
        assertFalse(t.any { "не читались" in it })
        assertTrue("Карта памяти блока не снята" in DiagReport.text(old.copy(memory = DiagReport.Memory())).lines())
        assertFalse(DiagReport.text(old.copy(memory = map.copy(changed = null))).contains("С прошлой карты"))
        // its codes were found on a car: they go first, the map after them
        val seen = DiagReport.text(old.copy(memory = map.copy(seen = setOf("45")), engine = DiagReport.Read(now, listOf(DiagReport.Code("45", "Датчик давления", now = true, stored = true))))).lines()
        val at = seen.indexOf("45 (есть сейчас, в памяти): Датчик давления")
        assertTrue(at > 0)
        assertEquals(listOf("Коды этого блока проверены на машине не все (45), остальные номера взяты с похожих блоков", "Карта памяти блока, снята 25.12.2026 17:10:", "0000: 01 0B"), seen.subList(at + 1, at + 4))
        assertFalse(seen.any { "неизвестны" in it })
    }
}
