package kg.forester.sg

import kg.forester.sg.data.BoxFrame
import kg.forester.sg.data.BoxPresets
import kg.forester.sg.data.BoxSlot
import kg.forester.sg.data.SensorBox
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B-05: an Arduino box's 5 V figure comes from its 1.1 V bandgap (1.0–1.2 V from chip to chip). One multimeter reading
 * of the 5 V pin trims it for that box; a wideband's 0–5 V output then reads right.
 */
class VccTrimTest {
    private val lc2 = BoxSlot.of("A0", BoxPresets.of("afr_lc2")!!)
    private fun frame(vccMv: Int, count: Float) = BoxFrame(0, vccMv, mapOf("A0" to count), null, 0, 0f)
    private fun nano(id: String = "1A2B") = SensorBox.parseInfo("I SENSORBOX 2 board=nano id=$id fw=7 rate=20 ch=A0,A1,A2,A3,TC0,F0", "USB")

    @After fun clean() { SensorBox.info.value = null; SensorBox.vccTrim.value = emptyMap() }

    @Test fun aTrimmedBoxReadsTheWidebandRight() {
        // the true 5 V is 5.02, the box's bandgap says 4.87; the LC-2 at a true 2.50 V = AFR 14.87
        val count = 2.5f / 5.02f * 1023f
        SensorBox.info.value = nano()
        val off = SensorBox.read(lc2, frame(4870, count)).value!!
        assertEquals(14.65f, off, 0.02f)
        assertEquals(SensorBox.Trim.OK, SensorBox.setVccTrim("1A2B", 5.02f, 4870))
        assertEquals(14.87f, SensorBox.read(lc2, frame(4870, count)).value!!, 0.01f)
        // another box on the cable: its own trim, none yet
        SensorBox.info.value = nano("7F00")
        assertEquals(off, SensorBox.read(lc2, frame(4870, count)).value!!, 0.001f)
    }

    @Test fun aTypoOrNoFigureIsRefused() {
        SensorBox.info.value = nano()
        assertEquals(SensorBox.Trim.OUT_OF_RANGE, SensorBox.setVccTrim("1A2B", 4.0f, 5000))
        assertEquals(SensorBox.Trim.OUT_OF_RANGE, SensorBox.setVccTrim("1A2B", 498f, 5000))
        assertEquals(SensorBox.Trim.NO_DATA, SensorBox.setVccTrim("1A2B", 4.98f, 0))
        assertEquals(SensorBox.Trim.NO_DATA, SensorBox.setVccTrim("1A2B", null, 5000))
        assertTrue(SensorBox.vccTrim.value.isEmpty())
        // a figure the box couldn't measure is taken as 5.00, untrimmed
        SensorBox.setVccTrim("1A2B", 5.1f, 5000)
        assertEquals(14.87f, SensorBox.read(lc2, frame(0, 511.5f)).value!!, 0.02f)
        SensorBox.clearVccTrim("1A2B")
        assertEquals(1f, SensorBox.vccTrimNow(), 0f)
    }

    @Test fun anEspBoxHasNoTrim() {
        SensorBox.info.value = SensorBox.parseInfo("I SENSORBOX 2 board=esp32s3 id=1A2B fw=7 rate=20 ch=A0,A1", "USB")
        SensorBox.vccTrim.value = mapOf("1A2B" to 1.05f)
        assertFalse(SensorBox.trimmable())
        assertEquals(1f, SensorBox.vccTrimNow(), 0f)
    }

    @Test fun ratiometricSendersDontCare() {
        SensorBox.info.value = nano()
        SensorBox.vccTrim.value = mapOf("1A2B" to 1.05f)
        val oil = BoxSlot.of("A0", BoxPresets.of("oil_p_10")!!)
        // half the supply is half scale whatever the supply is
        assertEquals(5f, SensorBox.read(oil, frame(4870, 511.5f)).value!!, 0.01f)
    }

    @Test fun theSettingsShowItForVoltInputs() {
        val ui = File("src/main/java/kg/forester/sg/ui/SensorBoxUi.kt").readText()
        assertTrue(ui.contains("if (s.p.kind == BoxKind.VOLT) BoxVccTrim()"))
        assertTrue(ui.contains("SensorBox.setVccTrim(id, typed.toF(), mv)"))
    }
}
