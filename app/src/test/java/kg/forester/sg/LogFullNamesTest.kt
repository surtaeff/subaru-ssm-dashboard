package kg.forester.sg

import kg.forester.sg.data.CsvRead
import kg.forester.sg.service.LogColumns
import kg.forester.sg.ui.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LogFullNamesTest {
    private val cols = LogColumns.all

    @Test fun fullNamesReadLikeTheOwnerAsked() {
        fun full(key: String) = LogColumns.fullName(cols.single { it.key == key })
        assertEquals("Обороты (об/мин)", full("rpm"))
        assertEquals("Темп. ОЖ (°C)", full("coolant_c"))
        assertEquals("Нагрузка (г/об)", full("load_grev"))
        assertEquals("Впрыск (мс)", full("inj_pw_ms"))
        assertEquals("Наддув (бар)", full("boost_bar"))
        assertEquals("Скорость (км/ч)", full("speed_kmh"))
        // no unit, no brackets
        assertEquals("IAM", full("iam"))
    }

    @Test fun everyFullNameIsOneCellAndLeadsBackToItsKey() {
        val full = cols.map(LogColumns::fullName)
        assertEquals("two columns share a full name: $full", full.size, full.toSet().size)
        for (c in cols) {
            val n = LogColumns.fullName(c)
            assertFalse(n, ',' in n || '"' in n)
            assertEquals(c.key, LogColumns.keyOf(n))
            assertEquals(c.key, LogColumns.keyOf(" $n "))
            // the short style reads as it always did
            assertEquals(c.key, LogColumns.keyOf(c.key))
        }
        // a ticked RomRaider parameter and the clocks are no columns of ours: left as written
        assertEquals("P12 Engine Speed rpm", LogColumns.keyOf("P12 Engine Speed rpm"))
        assertEquals(LogColumns.EPOCH_MS, LogColumns.keyOf(LogColumns.EPOCH_MS))
    }

    /** A unit written in the name («Впрыск, мс») must not be lost when it moves into the brackets. */
    @Test fun aUnitInTheNameIsTheColumnsUnit() {
        for (c in cols.filter { ", " in it.title }) assertEquals(c.title, c.title.substringAfter(", "), LogColumns.unit(c.key))
    }

    @Test fun theDefaultHeaderIsUnchanged() {
        val some = cols.filter { it.key in setOf("rpm", "coolant_c", "afr") }
        assertEquals("Time,rpm,coolant_c,afr,epoch_ms", LogColumns.header(LogColumns.names(some, full = false)))
        assertEquals("Time,Обороты (об/мин),Темп. ОЖ (°C),AFR,epoch_ms", LogColumns.header(LogColumns.names(some, full = true)))
    }

    @Test fun csvReadSplitsBothStyles() {
        val header = LogColumns.header(LogColumns.names(cols, full = true))
        assertEquals(',', CsvRead.separator(header))
        val cells = CsvRead.split(header, ',')
        assertEquals(cols.size + 2, cells.size)
        assertEquals(0, CsvRead.timeColumn(cells))
        assertEquals(cols.map { it.key }, cells.drop(1).dropLast(1).map(LogColumns::keyOf))
        // another program sees a name and a unit
        assertEquals("Обороты" to "об/мин", CsvRead.nameAndUnit("Обороты (об/мин)"))
        assertEquals("Темп. ОЖ" to "°C", CsvRead.nameAndUnit("Темп. ОЖ (°C)"))
        assertEquals(0, CsvRead.timeColumn(CsvRead.split(LogColumns.header(LogColumns.names(cols, full = false)), ',')))
    }

    @Test fun theTrackIsFoundInBothStyles() {
        val gps = cols.filter { it.key == "gps_lat" || it.key == "gps_lon" }
        for (full in listOf(false, true)) {
            val f = File.createTempFile("log", ".csv")
            try {
                f.writeText(LogColumns.header(LogColumns.names(gps, full)) + "\n" +
                    "0,42.870000,74.590000,1700000000000\n1000,42.871000,74.591000,1700000001000\n")
                val t = Track.read(f)
                assertNotNull("full=$full", t)
                assertEquals(2, t!!.size)
                assertTrue(t.any)
            } finally { f.delete() }
        }
    }
}
