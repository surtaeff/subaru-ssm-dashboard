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

    /** «Начать запись»: from press to press, and not into the next drive when it was left on. */
    @Test fun theDriversOwnFileGoesFromPressToPress() {
        val h = kg.forester.sg.service.HandLog
        assertFalse(h.wanted(1_000))
        h.press(2_000)
        assertTrue(h.wanted(2_100))
        assertTrue("a lost link of a few minutes ends nothing", h.wanted(2_100 + h.FORGOTTEN_MS))
        h.press(700_000)
        assertFalse(h.wanted(700_100))
        h.press(800_000)
        assertFalse("left on with the key off", h.wanted(800_001 + h.FORGOTTEN_MS))
        assertFalse(h.on.value)
        // pressed long after the last sample (the key just turned on): counted from the press
        h.press(9_000_000)
        assertTrue(h.wanted(9_000_500))
        h.press(9_001_000)
        assertFalse(h.wanted(9_001_100))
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

    /**
     * uxfix #19 changed this on purpose: the button used to replace the usual log (with the option on only the button
     * counted); now the usual log follows «Писать лог» alone and the button writes a file of its own next to it.
     */
    @Test fun theButtonAddsAFileAndTheUsualLogGoesOn() {
        assertEquals(DefogLog.Files(auto = true, defog = false), DefogLog.files(enabled = false, logEnabled = true, recording = false))
        // the option off: no button file, whatever the trigger says
        assertEquals(DefogLog.Files(auto = false, defog = false), DefogLog.files(enabled = false, logEnabled = false, recording = true, available = true))
        // the option on: the usual log is not stopped while the button is off...
        assertEquals(DefogLog.Files(auto = true, defog = false), DefogLog.files(enabled = true, logEnabled = true, recording = false, available = true))
        // ...and both run while it is on
        assertEquals(DefogLog.Files(auto = true, defog = true), DefogLog.files(enabled = true, logEnabled = true, recording = true, available = true))
        assertEquals(DefogLog.Files(auto = false, defog = true), DefogLog.files(enabled = true, logEnabled = false, recording = true, available = true))
        // an ECU without the switch (or an OBD link): the usual log as before, no button file
        assertEquals(DefogLog.Files(auto = true, defog = false), DefogLog.files(enabled = true, logEnabled = true, recording = true, available = false))
        assertEquals(DefogLog.Files(auto = false, defog = false), DefogLog.files(enabled = true, logEnabled = false, recording = false, available = false))
    }

    @Test fun theServiceWritesEachFile() {
        val svc = java.io.File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        assertTrue(svc.contains("logger = logFile(logger, running && want.auto, extras, settled, \"\")"))
        assertTrue(svc.contains("defogLogger = logFile(defogLogger, running && want.defog, extras, settled, DefogLog.FILE_SUFFIX)"))
        assertTrue(svc.contains("handLogger = logFile(handLogger, hand, extras, settled, HandLog.FILE_SUFFIX)"))
        // every disconnect closes them all
        assertEquals("only in closeLogs", 1, Regex("logger\\?\\.close\\(\\); logger = null").findAll(svc).count())
        assertTrue(svc.contains("private fun closeLogs() { logger?.close(); logger = null; defogLogger?.close(); defogLogger = null; Repo.defogLogFile.value = null\n" +
            "        handLogger?.close(); handLogger = null; HandLog.file.value = null }"))
        // wip/uxfix review: a closed button file is no longer «being written» (it could not be deleted until the next press)
        assertTrue(svc.contains("if (defogLogger == null && Repo.defogLogFile.value != null) Repo.defogLogFile.value = null"))
        // the button's file is guarded like the usual one: not deleted while written
        assertTrue(java.io.File("src/main/java/kg/forester/sg/ui/LogViewer.kt").readText().let { v -> v.contains("Repo.defogLogFile.collectAsState().value == file.name") && v.contains("HandLog.file.collectAsState().value == file.name") })
        assertTrue(svc.contains("Housekeeping.run(this@EcuService, Repo.logFile.value, Repo.defogLogFile.value, HandLog.file.value)"))
        assertEquals("_defog", DefogLog.FILE_SUFFIX)
    }
}
