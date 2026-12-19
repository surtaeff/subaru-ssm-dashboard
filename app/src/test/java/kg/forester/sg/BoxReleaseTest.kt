package kg.forester.sg

import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.addons.BoxRelease
import kg.forester.sg.data.LostState
import kg.forester.sg.data.OutTemplates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * «SensorBox» switched off in «Дополнениях» leaves nothing of the box on. Silence alone put the outputs in their «lost»
 * state after 3 s, and the fans' is «включить»: switched off on purpose, the fans then ran for good.
 */
class BoxReleaseTest {
    private val ino = File("../hardware/sensorbox/sensorbox.ino").readText()

    @Test fun switchedOffTheBoxIsToldAllOffAndNoFailsafe() {
        assertEquals(listOf("X", "H 0"), BoxRelease.lines(known = true, addonOn = false))
        // the add-on on (the cable out, the service stopped, the app frozen): the failsafe is what is wanted
        assertEquals(emptyList<String>(), BoxRelease.lines(known = true, addonOn = true))
        // nothing to say to a device that never answered as the box
        assertEquals(emptyList<String>(), BoxRelease.lines(known = false, addonOn = false))
    }

    @Test fun theFanTemplatesSwitchOnWhenTheAppGoesSilent() {
        // why the release is needed: these would run without it
        val fans = OutTemplates.all.filter { it.id in setOf("fan", "oilfan", "atf") }.map { it.make(1, "D5") }
        assertTrue(fans.isNotEmpty())
        assertTrue(fans.all { it.lost == LostState.ON })
    }

    @Test fun theFirmwareTakesBothLines() {
        // X: every output off now; H 0: the heartbeat disarmed, so no failsafe after the silence
        assertTrue(Regex("""cmd == 'X'\)\s*\{\s*outputsOff\(\)""").containsMatchIn(ino))
        assertTrue(ino.contains("hbArmed = ms > 0;"))
        assertTrue(Regex("""if \(hbArmed && !failsafe""").containsMatchIn(ino))
    }

    @Test fun theLinkSaysThemWhenItsSessionEnds() {
        val src = File("src/main/java/kg/forester/sg/service/SensorBoxLink.kt").readText()
        val fin = src.substring(src.indexOf("} finally {", src.indexOf("private suspend fun session(")))
        val release = fin.indexOf("BoxRelease.lines(known")
        assertTrue("the release is said in the session's finally", release in 0..400)
        assertTrue("before the port closes", release < fin.indexOf("port.close()"))
        assertTrue(fin.contains("AddonCatalog.SENSORBOX"))
        assertEquals("sensorbox", AddonCatalog.SENSORBOX)
    }
}
