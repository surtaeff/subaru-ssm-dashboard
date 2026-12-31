package kg.forester.sg

import kg.forester.sg.ssm.TcuAdjust
import kg.forester.sg.ssm.TcuReset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reset of the transmission's adaptations makes the adjustments factory too: what they were is told. */
class Beta51ResetTest {
    private val line = TcuReset.ADJUSTMENTS.first { it.addrLow == 0x72 }
    private val slope = TcuReset.ADJUSTMENTS.first { it.addrLow == 0x81 }
    private val centre = TcuReset.ADJUSTMENTS.first { it.addrLow == 0x82 }
    private val all = listOf(line, slope, centre)

    @Test fun onlyWhatWasChangedIsListedWithItsValue() {
        assertEquals(listOf("Линейное давление: +5 %", "Режим для уклона (Slope Control): отключено"), TcuAdjust.before(all, intArrayOf(105, 1, 100)))
        assertEquals(emptyList<String>(), TcuAdjust.before(all, intArrayOf(100, 0, 100)))
    }

    /** Another program's +32 %: nothing is put back, the +5 % beside it neither, and that is not kept silent. */
    @Test fun oneValueOutOfItsRangeLeavesAllOfThemFactory() {
        val old = intArrayOf(132, 0, 105)
        assertFalse(TcuReset.offerRestore(all, old))
        assertTrue(TcuAdjust.leftOut(all, old))
        assertEquals(listOf("Линейное давление: +32 %", "Межосевой дифференциал: 105 %"), TcuAdjust.before(all, old))
    }

    @Test fun nothingIsLeftOutWhereTheOldValuesAreOfferedOrWereFactory() {
        assertFalse(TcuAdjust.leftOut(all, intArrayOf(105, 1, 100)))
        assertFalse(TcuAdjust.leftOut(all, intArrayOf(100, 0, 100)))
        assertFalse(TcuAdjust.leftOut(emptyList(), IntArray(0)))
    }
}
