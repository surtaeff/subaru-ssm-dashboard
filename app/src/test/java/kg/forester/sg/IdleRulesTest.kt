package kg.forester.sg

import kg.forester.sg.addons.IdleRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdleRulesTest {
    @Test fun theScreenLoopLooksForDriversOnlyWithAnEspressifBoard() {
        assertFalse(IdleRules.screenMayBeThere(emptyList()))
        assertFalse(IdleRules.screenMayBeThere(listOf(0x0403, 0x1A86, 0x2341)))
        assertTrue(IdleRules.screenMayBeThere(listOf(0x0403, 0x303A)))
        assertEquals(5000L, IdleRules.screenPollMs(false))
        assertEquals(2000L, IdleRules.screenPollMs(true))
    }

    @Test fun theOutputsSleepWithNothingToDrive() {
        assertTrue(IdleRules.relaysIdle(0, 0, 0))
        assertFalse(IdleRules.relaysIdle(1, 0, 0))
        // an output just removed still has its «C n -» to go
        assertFalse(IdleRules.relaysIdle(0, 1, 0))
        assertFalse(IdleRules.relaysIdle(0, 0, 1))
    }

    @Test fun theLinksWaitForTheirSwitch() {
        assertTrue(IdleRules.linkIdle(enabled = false, demo = false))
        assertFalse(IdleRules.linkIdle(enabled = true, demo = false))
        assertFalse(IdleRules.linkIdle(enabled = false, demo = true))
    }
}
