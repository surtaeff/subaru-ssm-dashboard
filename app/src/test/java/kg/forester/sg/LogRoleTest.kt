package kg.forester.sg

import kg.forester.sg.data.CsvRead
import kg.forester.sg.data.LogRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LogRoleTest {
    private fun of(header: String) = CsvRead.nameAndUnit(header).let { LogRole.of(it.first, it.second) }

    @Test fun `the columns of RomRaider's logs`() {
        assertEquals(LogRole.RPM, of("Engine Speed (rpm)"))
        assertEquals(LogRole.PEDAL, of("Accelerator Pedal Angle (%)"))
        assertEquals(LogRole.THROTTLE, of("Throttle Opening Angle (%)"))
        assertEquals(LogRole.BOOST, of("Manifold Relative Pressure (bar)"))
        assertEquals(LogRole.BOOST, of("Manifold Relative Pressure (psi)"))
        assertEquals(LogRole.FBKC, of("Feedback Knock Correction (1-byte)** (degrees)"))
        assertEquals(LogRole.AFR, of("A/F Sensor #1 (AFR)"))
        assertEquals(LogRole.AFR, of("AF Sensor #1 (AFR)"))
        assertEquals(LogRole.WIDEBAND, of("Innovate Wideband AFR (AFR Gasoline)"))
        assertEquals(LogRole.GEAR, of("Gear (Calculated)* (position)"))
        assertEquals(LogRole.SPEED, of("Vehicle Speed (km/h)"))
        assertEquals(LogRole.AF_CORR, of("A/F Correction #1 (%)"))
        assertEquals(LogRole.AF_LEARN, of("A/F Learning #1 (%)"))
        assertEquals(LogRole.LOAD, of("Engine Load (Calculated) (g/rev)"))
        assertEquals(LogRole.MAF, of("Mass Airflow (g/s)"))
        assertEquals(LogRole.TIMING, of("Ignition Total Timing (degrees)"))
        assertEquals(LogRole.WGDC, of("Primary Wastegate Duty Cycle (%)"))
    }

    @Test fun `what only sounds like it is not it`() {
        for (h in listOf("Target Boost (bar)", "Boost Error* (bar)", "Manifold Absolute Pressure (bar)", "A/F Correction #3 (%)", "A/F Learning #3 (%)", "A/F Sensor #1 Resistance (ohms)",
            "Final Fueling Base (2-byte)* (estimated AFR)", "Fine Learning Knock Correction (1-byte)** (degrees)", "Requested Torque", "Throttle Sensor Voltage (V)", "Accelerator Pedal Angle (V)",
            "Zombie47 MAP from Fuel Pressure (bar)", "Secondary Wastegate Duty Cycle (%)", "Wastegate Duty Error (%)", "Intake Air Temperature Voltage (V)", "Target Ignition Timing (degrees)", "Turbine Speed (rpm)", "Idle Speed Target (rpm)", "Engine Load (Relative) (%)", "Engine Load (%)", "Boost (V)"))
            assertNull(h, of(h))
    }

    /** Its header of 2025-10-03, from ecutunr: not one unit in it. */
    @Test fun `the columns of JDMScan`() {
        assertEquals(LogRole.RPM, of("Engine Speed"))
        assertEquals(LogRole.SPEED, of("Vehicle Speed"))
        assertEquals(LogRole.THROTTLE, of("Throttle Opening Angle"))
        assertEquals(LogRole.COOLANT, of("Coolant Temperature"))
        assertEquals(LogRole.AF_CORR, of("Air/Fuel Correction #1"))
        assertEquals(LogRole.AF_LEARN, of("Air/Fuel Learning #1"))
        assertEquals(LogRole.TIMING, of("Ignition Timing"))
        assertEquals(LogRole.MAF, of("Mass Air Flow"))
        assertEquals(LogRole.BATTERY, of("Battery Voltage"))
        assertEquals(LogRole.KCA, of("Knocking Correction"))
        assertEquals(LogRole.WGDC, of("Primary Wastegate Duty Cycle"))
        for (h in listOf("Front O2 Sensor #1 Voltage", "Air Flow Sensor Voltage", "Throttle Sensor Voltage", "Atmosphere Pressure", "Idle Speed Control (ISC) Valve Steps", "Manifold Relative Pressure", "Knock Signal 1", ""))
            assertNull(h, of(h))
    }

    @Test fun `a boost without its unit is told by the vacuum at idle`() {
        fun unit(vararg v: Float) = LogRole.pressureUnit("Manifold Relative Pressure", "", v)
        assertEquals("бар", unit(-0.62f, Float.NaN, -0.76f, 1.27f))
        assertEquals("psi", unit(-9.4f, 17.5f))
        assertEquals("кПа", unit(-64f, 118f))
        assertNull("never closed the throttle: 0 to 1 of what?", unit(0.1f, 1.1f))
        assertNull("mm of mercury", unit(-480f, 700f))
        assertEquals("бар", LogRole.pressureUnit("Atmosphere Pressure", "", floatArrayOf(Float.NaN, 0.98f)))
        assertEquals("high in the mountains", "кПа", LogRole.pressureUnit("Atmosphere Pressure", "", floatArrayOf(62f)))
        assertNull(LogRole.pressureUnit("Fuel Tank Pressure", "", floatArrayOf(-0.6f, 1f)))
        assertNull("the unit is there", LogRole.pressureUnit("Boost", "psi", floatArrayOf(-0.6f, 1f)))
    }

    /** By Cobb's and Delicious Tuning's own descriptions of what is logged; no file of theirs was at hand. */
    @Test fun `names other programs give`() {
        assertEquals(LogRole.PEDAL, of("Accel Position (%)"))
        assertEquals(LogRole.PEDAL, of("Accelerator Position (%)"))
        assertEquals(LogRole.THROTTLE, of("Throttle Pos (%)"))
        assertEquals(LogRole.THROTTLE, of("Throttle Position (%)"))
        assertEquals(LogRole.AFR, of("AF Sens 1 Ratio (AFR)"))
        assertEquals(LogRole.AFR, of("A/F Sensor 1 Ratio (AFR)"))
        assertEquals(LogRole.FBKC, of("Feedback Knock (°)"))
        assertEquals(LogRole.SPEED, of("Vehicle Speed (mph)"))
        assertEquals(LogRole.RPM, of("RPM (RPM)"))
        assertEquals("the Tactrix logger's underscores", LogRole.RPM, of("Engine_Speed_(rpm)"))
        assertEquals(LogRole.BOOST, of("Manifold_Relative_Pressure_(psi)"))
        assertEquals(LogRole.AF_LEARN, of("A/F Learning 1 (%)")); assertEquals(LogRole.AF_CORR, of("AF Correction 1 (%)")); assertNull(of("TD Boost Error (psi)")); assertNull(of("Fine Knock Learn (°)"))
    }

    @Test fun `short names and Russian ones`() {
        assertEquals(LogRole.RPM, of("RPM"))
        assertEquals(LogRole.THROTTLE, of("TPS (%)"))
        assertEquals(LogRole.BOOST, of("Boost (psi)"))
        assertEquals(LogRole.AFR, of("AFR"))
        assertEquals(LogRole.RPM, of("Обороты (об/мин)"))
        assertEquals(LogRole.PEDAL, of("Accel Position (%)"))
        assertNull("a boost without its unit could be anything", of("Boost"))
    }
}
