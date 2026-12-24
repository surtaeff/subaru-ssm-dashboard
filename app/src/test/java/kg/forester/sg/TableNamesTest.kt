package kg.forester.sg

import kg.forester.sg.ui.TableNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** «Таблица»: «Коррекция A/F #1, %» stood small between large names (a tester's 10" screen). */
class TableNamesTest {
    /** About as wide as Roboto sets it, in the unit of the size. */
    private fun wide(s: String, sp: Float) = s.length * 0.55f * sp

    private fun fit(sp: Float, room: Float, vararg names: Pair<String, String>) =
        TableNames.fit(sp, room, names.map { wide(it.first, sp) }, names.map { wide(it.second, sp) })

    private val long = "Коррекция A/F #1, %" to "Коррекция A/F #1"
    private val short = "MAF, г/с" to "MAF"

    @Test fun oneSizeForAllTheOneTheLongestNeeds() {
        val f = fit(17f, 150f, short, long)
        assertTrue("smaller than the rows give: ${f.sp}", f.sp < 17f && f.sp > 17f * TableNames.FLOOR)
        assertTrue("the longest fits", wide(long.first, f.sp) <= 150.01f)
        assertEquals("no unit lost for it", listOf(false, false), f.bare)
    }

    @Test fun shortNamesKeepTheRowsSize() {
        assertEquals(17f, fit(17f, 150f, short, short).sp, 0f)
    }

    @Test fun aNarrowTableDropsTheUnitFirstAndStopsAtTheFloor() {
        // the unit off makes room: only where it is needed
        val narrow = fit(17f, 100f, short, long)
        assertEquals(listOf(false, true), narrow.bare)
        assertTrue(narrow.sp >= 17f * TableNames.FLOOR)
        assertTrue(wide(long.second, narrow.sp) <= 100.01f || narrow.sp == 17f * TableNames.FLOOR)
        // no room at all: the floor, and the text ends in «…»
        assertEquals(17f * TableNames.FLOOR, fit(17f, 20f, short, long).sp, 0.001f)
    }

    @Test fun aLowTablesNamesAreNotMadeLargerThanItsRows() {
        assertEquals(7.2f, fit(7.2f, 500f, short, long).sp, 0f)
        assertEquals(7.2f, fit(7.2f, 10f, short, long).sp, 0f)
        assertEquals(TableNames.MIN_SP, fit(10f, 10f, short, long).sp, 0f)
    }

    @Test fun theRowsTakeTheSharedSize() {
        val src = File("src/main/java/kg/forester/sg/ui/TableCard.kt").readText()
        val row = src.substring(src.indexOf("private fun TableRow("), src.indexOf("private fun tableRangeState"))
        assertTrue("FitText(name, nameSize, Modifier.weight(NAME), C.Text, min = nameSize)" in row)
        assertFalse("ind?.short" in row)
    }
}
