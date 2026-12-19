package kg.forester.sg

import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.RomRaider
import kg.forester.sg.ssm.TcuSnapshot
import kg.forester.sg.ui.SensorsDemo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** wip/uxfix #20: «Датчики» in the demo. */
class UxDemoSensorsTest {
    private val base = RomRaider.parseBase(File("src/main/assets/romraider_ssm.json").readText()).first

    @Test fun everyDemoIdIsARealParameter() {
        val list = SensorsDemo.params(base, automatic = true)
        assertEquals(SensorsDemo.IDS, list.map { it.id })
        assertTrue(SensorsDemo.TICKED.all { it in SensorsDemo.IDS })
        assertFalse("no ATF with a manual", SensorsDemo.params(base, automatic = false).any { it.id == "P104" })
    }

    @Test fun valuesArePlausibleAndFollowTheDrive() {
        val idle = SensorsDemo.values(EcuSnapshot(coolantC = 88, rpm = 720, speedKmh = 0, timingDeg = 13f, intakeC = 32, mafGs = 2.9f,
            throttlePct = 1.5f, batteryV = 14.1f, injPwMs = 2.05f, atmKpa = 99f, mapKpa = 33f, afCorrPct = 0.5f, afLearnPct = 2f), TcuSnapshot(atfC = 70), null)
        val pull = SensorsDemo.values(EcuSnapshot(coolantC = 90, rpm = 5200, speedKmh = 90, timingDeg = 18f, intakeC = 35, mafGs = 140f,
            throttlePct = 83f, batteryV = 14.0f, injPwMs = 10.3f, atmKpa = 99f, boostKpa = 80f), TcuSnapshot(atfC = 72), null)
        // every listed parameter has a value
        SensorsDemo.IDS.filter { it != "P122" }.forEach { assertTrue(it, idle.containsKey(it)) }
        assertEquals(720.0, idle["P8"]!!, 0.0)
        assertEquals(1.0, idle["S5"]!!, 0.0) // idle switch at idle
        assertEquals(0.0, pull["S5"]!!, 0.0)
        assertTrue(idle["P18"]!! in 1.0..2.5 && pull["P18"]!! <= 4.95) // MAF volts
        assertTrue(pull["P200"]!! > idle["P200"]!!) // g/rev rises with the load
        assertEquals(179.0, pull["P7"]!!, 0.01) // absolute = atmosphere + boost
        assertTrue(pull["P201"]!! in 30.0..60.0) // injector duty
        assertEquals(1.0, idle["P90"]!!, 0.0)
        // each value reads in its parameter's format
        val list = SensorsDemo.params(base, automatic = true).associateBy { it.id }
        assertEquals("720", list.getValue("P8").text(idle["P8"]))
    }

    @Test fun theDemoKeepsTheCarsTicks() {
        val src = File("src/main/java/kg/forester/sg/ui/SensorsScreen.kt").readText()
        assertTrue(src.contains("if (demo) demoWatch = next else s.watchIds = next"))
        assertTrue(src.contains("val demo = demoOn && carAvail.isEmpty() && demoList.isNotEmpty()"))
    }
}
