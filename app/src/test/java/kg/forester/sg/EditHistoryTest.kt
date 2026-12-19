package kg.forester.sg

import kg.forester.sg.data.EditHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditHistoryTest {
    @Test fun undoAndRedoWalkTheSteps() {
        val h = EditHistory("a")
        h.push("b"); h.push("c")
        assertEquals("b", h.undo())
        assertEquals("a", h.undo())
        assertFalse(h.canUndo)
        assertEquals("a", h.undo())
        assertEquals("b", h.redo())
        assertEquals("c", h.redo())
        assertFalse(h.canRedo)
    }

    @Test fun aNewStepDropsWhatCouldBeRedone() {
        val h = EditHistory(1)
        h.push(2); h.push(3); h.undo()
        assertTrue(h.canRedo)
        h.push(9)
        assertFalse(h.canRedo)
        assertEquals(2, h.undo())
    }

    @Test fun aDraggedSliderIsOneStep() {
        val h = EditHistory(0)
        h.push(1)
        for (v in 2..40) h.replace(v)
        assertEquals(40, h.current)
        assertEquals(0, h.undo())
    }

    @Test fun theSameStateIsNoStepAndTheOldestGoFirst() {
        val h = EditHistory(0, max = 3)
        h.push(0)
        assertFalse(h.canUndo)
        for (v in 1..10) h.push(v)
        assertEquals(9, h.undo()); assertEquals(8, h.undo()); assertEquals(7, h.undo())
        assertFalse(h.canUndo)
    }
}
