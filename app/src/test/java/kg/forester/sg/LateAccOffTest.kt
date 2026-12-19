package kg.forester.sg

import kg.forester.sg.service.MuteMemory
import kg.forester.sg.service.StreamRestarts
import kg.forester.sg.service.UnitPower
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V88XSF67 (glsx unit, 1.0-beta19), 2026-12-18: «17:25:21 ECU silent» then «17:25:28 unit: ACCOFF». The head unit
 * says the ignition is off seven seconds after the ECU went quiet: by then the silence has been counted as a stream
 * restart the ECU let pass (and, at the second one, the stream saved as off for the drive). None of it may outlive the
 * key-off: the next drive streams, and no long gap is kept for a mute the ECU never came back from.
 */
class LateAccOffTest {
    private val rom = "4244307006"

    @Test fun accOffSevenSecondsAfterTheSilence() {
        var wall = 1_000_000_000L
        var elapsed = 50_000L
        var saved: Map<String, Long> = emptyMap()
        val restarts = StreamRestarts(save = { saved = it }, clock = { wall })
        val power = UnitPower(clock = { elapsed })
        assertFalse(restarts.off(rom))
        // earlier in the drive: one real mute, the ECU came back and streamed again
        assertEquals(1, restarts.silent(rom, run = 0, frameSeen = true, ignored = 3))
        restarts.streamed(rom)
        wall += 600_000; elapsed += 600_000

        // t0: the key turned; the stream restart falls silent, the unit has said nothing yet
        val silentAtT0 = 1500L
        assertFalse(power.keyOff(silentAtT0))
        assertEquals("the second silent restart: the stream off for the drive", StreamRestarts.MAX,
            restarts.silent(rom, run = 0, frameSeen = true, ignored = 3))
        assertTrue(saved.containsKey(rom))

        // t0 + 7 s: ACCOFF
        wall += 7000; elapsed += 7000
        power.accOff()
        assertTrue("the ignition, by the unit's word", power.keyOff(silentAtT0 + 7000))
        // the recovery gives up (the ECU is not coming back): that restart is taken back, the drive's off undone
        restarts.forget(rom)
        assertFalse("nothing saved for the next drive", saved.containsKey(rom))
        assertEquals(1, restarts.silentCount(rom))

        // the next morning: ACC on, the stream again
        wall += 10 * 3600_000L; elapsed += 10 * 3600_000L
        power.accOn()
        assertFalse(restarts.off(rom))
        assertFalse(power.keyOff(0))
    }

    @Test fun anAnswerAfterTheAccOffForgetsIt() {
        var elapsed = 0L
        val power = UnitPower(clock = { elapsed })
        power.accOff()
        // a unit that says ACC off while driving: the ECU answers on, the key is not off
        elapsed += UnitPower.ANSWER_AFTER_MS
        power.ecuAnswered()
        assertFalse(power.keyOff(2500))
    }

    @Test fun theMuteMemoryOfTheDriveEndsWithIt() {
        // the early recovery (EcuService.muteEarly) needs a mute in this drive; the next morning's first timeout is no mute
        val mutedAt = 50_000L
        assertTrue(MuteMemory.recent(mutedAt, mutedAt + 7000))
        assertFalse(MuteMemory.recent(mutedAt, mutedAt + 10 * 3600_000L))
    }
}
