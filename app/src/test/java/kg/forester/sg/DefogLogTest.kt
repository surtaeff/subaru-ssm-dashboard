package kg.forester.sg

import kg.forester.sg.service.DefogLog
import kg.forester.sg.service.DefogLog.Trigger.Event.START
import kg.forester.sg.service.DefogLog.Trigger.Event.STOP
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DefogLogTest {
    private fun bits(byte: Int, known: Set<Int> = (0..7).toSet()) = (0..7).associateWith { b -> if (b in known) ((byte shr b) and 1).toFloat() else null }

    @Test fun theSwitchIsBitFiveOfByte0x64InRomRaider() {
        val sw = JSONObject(File("src/main/assets/romraider_ssm.json").readText()).getJSONArray("switches")
        val byId = (0 until sw.length()).map { sw.getJSONObject(it) }.associateBy { it.getString("id") }
        val s20 = byId.getValue("S20")
        assertEquals("Rear Defogger Switch", s20.getString("n"))
        assertEquals(0x64, s20.getInt("a"))
        assertEquals(DefogLog.BIT, s20.getInt("bit"))
        // the other bits read with it are that byte's switches, so the byte is one address
        for ((bit, id) in DefogLog.SWITCHES) {
            assertEquals(id, 0x64, byId.getValue(id).getInt("a"))
            assertEquals(id, bit, byId.getValue(id).getInt("bit"))
        }
    }

    @Test fun theDefoggerFromTheByte() {
        assertEquals(true, DefogLog.defogOf(bits(0b0010_0000)))
        assertEquals(false, DefogLog.defogOf(bits(0b1101_1111)))
        assertEquals(true, DefogLog.defogOf(bits(0b1110_0000)))
        // 0xFF: some ECUs give it there, no switch state
        assertNull(DefogLog.defogOf(bits(0xFF)))
        // with fewer bits known 0xFF can't be told: the bit is taken as it is
        assertEquals(true, DefogLog.defogOf(bits(0xFF, setOf(5, 4))))
        assertEquals(true, DefogLog.defogOf(bits(0xFF, setOf(5))))
        // no defogger bit: nothing known
        assertNull(DefogLog.defogOf(bits(0x20, setOf(0, 1, 2))))
        assertNull(DefogLog.defogOf(emptyMap()))
        assertNull(DefogLog.defogOf(mapOf(5 to Float.NaN)))
    }

    @Test fun aPressStartsAndAReleaseStops() {
        val t = DefogLog.Trigger()
        // the first reading is where it stands
        assertNull(t.feed(false))
        assertNull(t.feed(true))
        assertEquals(START, t.feed(true))
        assertNull(t.feed(true))
        assertNull(t.feed(false))
        assertEquals(STOP, t.feed(false))
        assertEquals(false, t.on)
    }

    @Test fun oneBadReadingStartsNothing() {
        val t = DefogLog.Trigger()
        t.feed(false)
        assertNull(t.feed(true))
        assertNull(t.feed(false))
        assertNull(t.feed(true))
        assertNull(t.feed(false))
        assertEquals(false, t.on)
        // an unreadable byte (0xFF) neither counts nor breaks a press
        assertNull(t.feed(true))
        assertNull(t.feed(null))
        assertEquals(START, t.feed(true))
    }

    @Test fun aDefoggerLeftOnStartsNothing() {
        val t = DefogLog.Trigger()
        assertNull(t.feed(true))
        assertNull(t.feed(true))
        assertNull(t.feed(true))
        assertEquals(true, t.on)
        // off, then on again: that is a press
        t.feed(false); assertEquals(STOP, t.feed(false))
        t.feed(true); assertEquals(START, t.feed(true))
        // after a key-off the button is read anew
        t.reset()
        assertNull(t.feed(true))
        assertNull(t.feed(true))
    }

    @Test fun theOptionDecidesWhetherTheLogRuns() {
        assertTrue(DefogLog.logWanted(enabled = false, logEnabled = true, recording = false))
        assertFalse(DefogLog.logWanted(enabled = false, logEnabled = false, recording = true))
        // with the option on only the button counts, whatever «Писать лог» says
        assertFalse(DefogLog.logWanted(enabled = true, logEnabled = true, recording = false, available = true))
        assertTrue(DefogLog.logWanted(enabled = true, logEnabled = false, recording = true, available = true))
        // an ECU without the switch (or an OBD link) logs as before: the option leaves nobody without a log
        assertTrue(DefogLog.logWanted(enabled = true, logEnabled = true, recording = false, available = false))
        assertFalse(DefogLog.logWanted(enabled = true, logEnabled = false, recording = false, available = false))
    }
}
