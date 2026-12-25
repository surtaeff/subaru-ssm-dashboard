package kg.forester.sg

import kg.forester.sg.service.AlertOutside
import kg.forester.sg.service.AlertOutside.ALL
import kg.forester.sg.service.AlertOutside.DANGER
import kg.forester.sg.service.AlertOutside.OFF
import kg.forester.sg.service.Alerts.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertOutsideTest {
    private fun show(mode: String, level: Level, banner: Boolean = true, visible: Boolean = false, demo: Boolean = false) =
        AlertOutside.show(mode, level, banner, visible, demo)

    @Test
    fun whatEachChoiceLetsOut() {
        val out = listOf(OFF, DANGER, ALL).associateWith { m -> Level.values().filter { show(m, it) } }
        assertEquals(emptyList<Level>(), out[OFF])
        assertEquals(listOf(Level.DANGER), out[DANGER])
        // information is never worth a card over the map
        assertEquals(listOf(Level.WARN, Level.DANGER), out[ALL])
    }

    @Test
    fun notWhileTheBannerIsSeenNorForAKindSwitchedOffNorInTheDemo() {
        assertFalse(show(ALL, Level.DANGER, visible = true))
        assertFalse(show(ALL, Level.DANGER, banner = false))
        assertFalse(show(ALL, Level.DANGER, demo = true))
        assertTrue(show(ALL, Level.DANGER))
    }

    @Test
    fun aYellowOneNeverTakesTheCardFromARedOne() {
        val c = AlertOutside.Card()
        assertTrue(c.take("rich", Level.WARN, there = false))
        assertTrue(c.take("hot", Level.DANGER, there = true))
        assertFalse(c.take("rich", Level.WARN, there = true))
        // another danger does
        assertTrue(c.take("oilPress", Level.DANGER, there = true))
        // the red one was swiped away
        assertTrue(c.take("rich", Level.WARN, there = false))
    }

    @Test
    fun theEndOfAnotherConditionLeavesTheCard() {
        val c = AlertOutside.Card()
        c.take("custom1", Level.DANGER, there = false)
        assertFalse(c.over("turbo"))
        assertFalse(c.take("rich", Level.WARN, there = true))
        assertTrue(c.over("custom1"))
        // and it is over once
        assertFalse(c.over("custom1"))
        assertTrue(c.take("rich", Level.WARN, there = true))
    }
}
