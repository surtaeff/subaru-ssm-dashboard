package kg.forester.sg

import kg.forester.sg.data.Mono
import kg.forester.sg.service.AlertLog
import kg.forester.sg.service.Alerts
import kg.forester.sg.service.Alerts.Level
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The banner, the cooldowns and the log line of a warning (beta28 audit, findings 2, 10 and 13). */
class AlertsBannerTest {
    private val real = Mono.clock

    /** Each test a hundred hours after the one before: the cooldowns outlive a test. */
    @Before fun on() { ms += 100 * 3600_000L; Mono.clock = { ms }; Alerts.dismiss() }
    @After fun off() { Alerts.dismiss(); Mono.clock = real }

    private fun raise(id: String, level: Level, cooldownMs: Long = 2 * 60_000L) = Alerts.raise("t28$id", id, level, cooldownMs, speak = false)
    private val shown get() = Alerts.current.value?.text

    @Test fun aNoteDoesNotTakeTheRedBannersPlace() {
        raise("hot", Level.DANGER)
        ms += 3_000L
        raise("note", Level.INFO)
        assertEquals("hot", shown)
        raise("yellow", Level.WARN)
        assertEquals("hot", shown)
        // both are in the journal all the same
        assertEquals(listOf("yellow", "note", "hot"), Alerts.history.value.take(3).map { it.text })
        // another red one is the news
        raise("oil", Level.DANGER)
        assertEquals("oil", shown)
    }

    @Test fun theRedOneGoesWhenItsReasonIsOverOrItIsTapped() {
        raise("hot", Level.DANGER)
        Alerts.clear("t28hot")
        assertNull(shown)
        raise("yellow", Level.WARN)
        assertEquals("yellow", shown)
        raise("oil", Level.DANGER)
        Alerts.dismiss()
        raise("note", Level.INFO)
        assertEquals("note", shown)
    }

    @Test fun anOldRedOneMakesRoomAfterItsTime() {
        raise("hot", Level.DANGER, cooldownMs = 2 * 60_000L)
        ms += 119_000L
        raise("a", Level.WARN)
        assertEquals("hot", shown)
        ms += 2_000L
        raise("b", Level.WARN)
        assertEquals("b", shown)
        // a warning over a warning: the newer, as before; a note waits for its six seconds
        raise("c", Level.WARN)
        assertEquals("c", shown)
        raise("d", Level.INFO)
        assertEquals("c", shown)
        ms += 6_000L
        raise("e", Level.INFO)
        assertEquals("e", shown)
    }

    @Test fun howLongEachOneHolds() {
        assertEquals(60_000L, Alerts.holdMs(Level.DANGER, 10_000L))
        assertEquals(10 * 60_000L, Alerts.holdMs(Level.DANGER, 30 * 60_000L))
        assertEquals("an own alarm has no cooldown", 10 * 60_000L, Alerts.holdMs(Level.DANGER, 0L))
        assertFalse(Alerts.keepsBanner(null, 0L, 0L, Level.INFO))
        assertFalse(Alerts.keepsBanner(Level.WARN, 0L, 6_000L, Level.DANGER))
    }

    /** The unit's clock may leap by years between two raises: the cooldown is not taken by it. */
    @Test fun theCooldownGoesByTheClockThatNeverLeaps() {
        raise("same", Level.WARN, cooldownMs = 60_000L)
        ms += 59_000L
        raise("same", Level.WARN, cooldownMs = 60_000L)
        assertEquals(1, Alerts.history.value.count { it.text == "same" })
        ms += 2_000L
        raise("same", Level.WARN, cooldownMs = 60_000L)
        assertEquals(2, Alerts.history.value.count { it.text == "same" })
        // a worse one passes at once
        raise("same", Level.DANGER, cooldownMs = 60_000L)
        assertEquals(3, Alerts.history.value.count { it.text == "same" })
        // the journal shows the time of day
        assertTrue(Alerts.history.value.first().timeMs > 1_600_000_000_000L)
    }

    @Test fun theLogLineHasTheReadingsAndNoText() {
        val e = EcuSnapshot(timeMs = 1L, rpm = 2500, speedKmh = 80, coolantC = 106, throttlePct = 12f, mapKpa = 55f, lambda = 1f, afCorrPct = 1.5f, afLearnPct = -2.3f, batteryV = 14.1f)
        assertEquals(
            "alert hot DANGER, banner+voice+journal: 2500 rpm, 80 km/h, ECT 106, thr 12%, MAP 55, L 1.00, trim +1.5/-2.3, 14.1 V, ATF 88 (170 s old)",
            AlertLog.line("hot", Level.DANGER, AlertLog.how(true, true, true, true), e, 200L, TcuSnapshot(atfC = 88), 170_000L),
        )
        assertEquals("alert run INFO, under a red banner+journal: no readings",
            AlertLog.line("run", Level.INFO, AlertLog.how(false, true, false, true), EcuSnapshot(), null, null, null))
        assertEquals("switched off by the driver", AlertLog.how(true, true, true, false))
        assertTrue(AlertLog.line("hot", Level.DANGER, "x", e, 9_000L, null, null).endsWith("all 9 s old"))
    }

    private companion object { var ms = 50_000L }
}
