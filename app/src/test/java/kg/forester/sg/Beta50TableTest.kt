package kg.forester.sg

import kg.forester.sg.ui.rowLook
import kg.forester.sg.ui.rowsFit
import kg.forester.sg.ui.rowsHigh
import kg.forester.sg.ui.rowsPinched
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The table of «Датчики» over the whole screen: its rows get closer, then a little smaller, for every ticked parameter to be seen at once. */
class Beta50TableTest {
    private val line = 17f; private val note = 16f
    private fun high(n: Int, notes: Int, height: Float) = rowsHigh(n, notes, line, note, rowLook(rowsFit(n, notes, height, line, note), line))

    @Test fun aFewRowsKeepTheUsualLook() {
        assertEquals(1f, rowsFit(8, 0, 416f, line, note), 0f)
        val look = rowLook(1f, line)
        assertEquals(1f, look.scale, 0f); assertEquals(7f, look.pad, 0f)
    }

    /** A phone held 14 of 21 rows (2026-12-31). */
    @Test fun twentyOneRowsFitWhereFourteenDid() {
        assertTrue("as they were", rowsHigh(21, 0, line, note, rowLook(1f, line)) > 600f)
        val look = rowLook(rowsFit(21, 0, 416f, line, note), line)
        assertTrue("all of them: ${high(21, 0, 416f)}", high(21, 0, 416f) <= 416f)
        assertTrue("and still to be read: ${look.scale}", look.scale > 0.85f)
    }

    @Test fun theRoomGoesFirstAndTheTextAfterIt() {
        val closer = rowLook(rowsFit(16, 0, 416f, line, note), line)
        assertEquals("the text stays", 1f, closer.scale, 0f)
        assertTrue("the rows are closer: ${closer.pad}", closer.pad < 7f && closer.pad >= 2f)
        val smaller = rowLook(rowsFit(22, 0, 416f, line, note), line)
        assertTrue(smaller.scale < 1f); assertEquals(2f, smaller.pad, 0f)
    }

    @Test fun nothingIsCutOffWhateverTheirNumber() {
        for (height in listOf(300f, 416f, 560f, 800f)) for (n in 1..60) for (notes in listOf(0, n / 3)) {
            val look = rowLook(rowsFit(n, notes, height, line, note), line)
            assertTrue("$n readable at $height", look.scale >= 0.79f && look.scale <= 1f)
            // what doesn't fit even so scrolls: the text of its usual size, the rows close
            if (high(n, notes, height) > height) { assertEquals(1f, look.scale, 1e-3f); assertEquals(2f, look.pad, 1e-3f) }
        }
        assertTrue("a row with a note is higher", rowsFit(16, 8, 416f, line, note) < rowsFit(16, 0, 416f, line, note))
    }

    @Test fun aPinchGoesOnFromWhatIsShown() {
        val shown = rowsFit(21, 0, 416f, line, note)
        fun row(r: Float) = rowLook(r, line).let { line * it.scale + 2 * it.pad }
        assertTrue("smaller", row(rowsPinched(shown, 0.95f, line)) < row(shown))
        assertTrue("larger", row(rowsPinched(shown, 1.05f, line)) > row(shown))
        var last = 0f
        for (i in 30..200) row(i / 100f).let { assertTrue("no jump at $i", it > last && (last == 0f || it - last < 1f)); last = it }
        assertEquals("not to a dot", 0.6f, rowLook(rowsPinched(0.5f, 0.1f, line), line).scale, 1e-3f)
        assertEquals(2f, rowsPinched(1.8f, 3f, line), 0f)
    }

    @Test fun theTableAndTheBoardKeepTheirOwnSizes() {
        val src = java.io.File("src/main/java/kg/forester/sg/data/Repo.kt").readText()
        for (key in listOf("\"sensorsScale\"", "\"sensorsRows\"")) assertTrue(key, src.contains(key))
    }
}
