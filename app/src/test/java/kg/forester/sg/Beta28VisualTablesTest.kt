package kg.forester.sg

import androidx.compose.ui.unit.dp
import kg.forester.sg.ui.DtcColumns
import kg.forester.sg.ui.SensorColumns
import kg.forester.sg.ui.headStays
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** beta28, ui-visual.md 1 and 9: a table's head and rows share their columns, and a list under a tall head can be reached. */
class Beta28VisualTablesTest {
    @Test fun theCodeTablesShortColumnsHoldTheirHeads() {
        assertEquals(4, DtcColumns.size)
        // the table is ~640 dp wide beside the buttons on a small screen; «В памяти» and «Записан» take ~95 dp there
        for (i in 2..3) assertTrue(640f * DtcColumns[i] / DtcColumns.sum() >= 95f)
        assertTrue("the words get the most", DtcColumns[1] > DtcColumns.sum() / 2)
    }

    @Test fun theSensorTableHasAColumnForEachHead() {
        assertEquals(5, SensorColumns.size)
        assertTrue(SensorColumns[0] > SensorColumns[1] * 2)
        assertTrue("the reading is at least as wide as its marks", SensorColumns[2] >= SensorColumns[1] && SensorColumns[1] == SensorColumns[3])
    }

    @Test fun aSmallScreensListIsNeverUnderAPinnedHead() {
        assertTrue(headStays(600.dp, 460.dp, small = false))
        assertFalse(headStays(400.dp, 460.dp, small = false))
        // 800×480 at 7": 560 dp of room, and a head of 560 dp
        assertFalse(headStays(560.dp, 460.dp, small = true))
    }
}
