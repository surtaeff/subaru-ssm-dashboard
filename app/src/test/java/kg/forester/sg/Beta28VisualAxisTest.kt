package kg.forester.sg

import kg.forester.sg.ui.axisLabelTop
import kg.forester.sg.ui.evenMarks
import kg.forester.sg.ui.labelRows
import kg.forester.sg.ui.roundStep
import kg.forester.sg.ui.spacedLabels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** beta28, ui-visual.md 2 and 8: a chart's numbers stand on their lines, off the curves and off each other. */
class Beta28VisualAxisTest {
    @Test fun aNumbersMiddleIsOnItsLine() {
        val room = 200
        val line = 20
        // the plot is half a line in at either end; its lines are at 10, 55, 100, 145 and 190
        for ((i, y) in listOf(10, 55, 100, 145, 190).withIndex()) for (label in listOf(18, 20, 22)) {
            assertEquals(y.toFloat(), axisLabelTop(i / 4f, room, line, label) + label / 2f, 0.51f)
        }
    }

    @Test fun marksAreSpacedEvenly() {
        assertEquals(listOf(0f to "15", 0.5f to "12", 1f to "9"), evenMarks(listOf("15", "12", "9")))
        assertEquals(listOf(0.5f to "0"), evenMarks(listOf("0")))
    }

    @Test fun aLabelWithNoRoomBesideTheLastIsLeftOut() {
        val lefts = spacedLabels(listOf(0f, 40f, 60f, 100f), listOf(20f, 20f, 20f, 20f), 105f, 4f)
        // the first and the last are moved in from the edges, the third would touch the second
        assertEquals(0f, lefts[0])
        assertEquals(30f, lefts[1])
        assertNull(lefts[2])
        assertEquals(85f, lefts[3])
    }

    @Test fun theStepIsRoundAndKeepsToItsRoom() {
        assertEquals(0.2, roundStep(0.9, 5), 1e-9)
        assertEquals(50.0, roundStep(210.0, 5), 1e-9)
        assertEquals(1.0, roundStep(5.0, 5), 1e-9)
        for (span in listOf(0.7, 3.0, 17.0, 140.0, 251.0)) for (most in 1..8) assertTrue("$span in $most", span / roundStep(span, most) <= most + 1e-6)
    }

    @Test fun shiftTimesCloseTogetherGoToTheSecondRowOrAreLeftOut() {
        val centres = listOf(100f, 120f, 300f)
        val widths = listOf(50f, 50f, 50f)
        val two = labelRows(centres, widths, 0f, 400f, 5f, 2)
        assertEquals(0, two[0]!!.first)
        assertEquals(1, two[1]!!.first)
        assertEquals(0, two[2]!!.first)
        val one = labelRows(centres, widths, 0f, 400f, 5f, 1)
        assertNull(one[1])
        assertNotNull(one[2])
        // never over the units at the ends of the first row
        val near = labelRows(listOf(20f, 330f), listOf(50f, 50f), 0f, 400f, 5f, 1, 40f to 60f)
        assertTrue(near[0]!!.second >= 40f)
        assertTrue(near[1]!!.second + 50f <= 340f)
    }
}
