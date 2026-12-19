package kg.forester.sg

import kg.forester.sg.service.Gears
import kg.forester.sg.service.idleMapLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The sensors review's PLAUSIBLE items with a safe fix: a manual left at «at», the car's globals on OBD-II and SSM1. */
class ReviewItemsTest {
    @Test fun theRomTellsAManual() {
        assertEquals(true, Gears.manualByRom("EDM Forester XT MT"))
        assertEquals(true, Gears.manualByRom("USDM Impreza STi 2007 6MT"))
        assertEquals(false, Gears.manualByRom("EDM Forester XT 2007 AT"))
        assertEquals(false, Gears.manualByRom("USDM Legacy GT 2005 5EAT"))
        assertEquals(false, Gears.manualByRom("USDM Outback 2.5i 2012 CVT"))
        // both in one ROM, or not said: the setting decides
        assertNull(Gears.manualByRom("USDM Impreza STi MT/AT"))
        assertNull(Gears.manualByRom("JDM Legacy 3.0R 2004"))
        assertNull(Gears.manualByRom(null))
    }

    @Test fun aManualLeftAtTheDefaultGetsTheManualsIdleLimit() {
        // the review: «at» by default and no TCU selector made the idle MAP limit 48 kPa instead of 43
        assertFalse(Gears.automatic("at", "EDM Forester XT MT"))
        assertEquals(43f, idleMapLimit(Gears.automatic("at", "EDM Forester XT MT"), null), 0f)
        // an automatic's ROM, an unknown ROM, a mixed one: as set
        assertTrue(Gears.automatic("at", "EDM Forester XT 2007 AT"))
        assertTrue(Gears.automatic("at", null))
        assertTrue(Gears.automatic("at", "USDM Impreza STi MT/AT"))
        assertEquals(48f, idleMapLimit(Gears.automatic("at", null), null), 0f)
        // «mt» set by hand is a manual whatever the ROM
        assertFalse(Gears.automatic("mt", "EDM Forester XT 2007 AT"))
    }

    @Test fun theRulesUseIt() {
        val guard = File("src/main/java/kg/forester/sg/service/EngineGuard.kt").readText()
        assertTrue(guard.contains("automatic = Gears.automatic(s.gearbox),"))
        assertFalse(guard.contains("automatic = s.gearbox != \"mt\""))
    }

    @Test fun obdAndSsm1ForgetTheLastSsmCar() {
        val svc = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        val obd = svc.substringAfter("private suspend fun obdSession(").substringBefore("Repo.tcuStatus.value = \"АКПП: недоступна")
        assertTrue(obd, obd.contains("Repo.obdMode.value = true\n            carNotFromRom()"))
        val ssm1 = svc.substringAfter("Repo.ssm1.value = match").substringBefore("EcuLink.ssm1 = null")
        assertTrue(ssm1.contains("carNotFromRom(if (match.rom.name.contains(\"SVX\")"))
        val reset = svc.substringAfter("private fun carNotFromRom(").substringBefore("private fun carFromEcu(")
        assertTrue(reset.contains("FuelCalc.cylinders = cylinders"))
        assertTrue(reset.contains("Fuel.diesel = false"))
        assertTrue(reset.contains("Gears.car = null"))
    }
}
