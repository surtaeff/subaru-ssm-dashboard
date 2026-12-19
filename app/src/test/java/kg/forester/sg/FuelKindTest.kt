package kg.forester.sg

import kg.forester.sg.service.FuelCalc
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.Fuel
import kg.forester.sg.ssm.FuelSpec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fuel count by what the engine burns: a diesel at λ 2, E85, the overrun cut seen by the mixture alone. */
class FuelKindTest {
    @After fun petrolAgain() { Fuel.diesel = false }

    @Test fun aDieselAtLambdaTwoByItsOwnRatio() {
        // 40 g/s at λ 2: 40 / (14.5 × 2) g/s of diesel at 832 g/L; the petrol way read 10.45
        val e = EcuSnapshot(rpm = 2500, mafGs = 40f, lambda = 2f, throttlePct = 60f)
        assertEquals(5.968, FuelCalc.litersPerHour(e, 1.0, 4, FuelSpec.DIESEL), 0.02)
        assertEquals(10.45, FuelCalc.litersPerHour(e, 1.0, 4, FuelSpec.PETROL), 0.05)
    }

    @Test fun aDieselByItsInjectionQuantity() {
        // 20 mm³ a stroke, four cylinders, 2000 rpm: 4000 strokes a minute, 80 000 mm³ = 4.8 L an hour
        val e = EcuSnapshot(rpm = 2000, mafGs = 30f, lambda = 2f, injQtyMm3 = 20f)
        assertEquals(4.8, FuelCalc.litersPerHour(e, 1.0, 4, FuelSpec.DIESEL), 1e-6)
        assertEquals("inj", FuelCalc.source)
        // the overrun: nothing injected while the throttle (a diesel has none to shut) and the air stay as they were
        assertEquals(0.0, FuelCalc.litersPerHour(e.copy(injQtyMm3 = 0.2f), 1.0, 4, FuelSpec.DIESEL), 0.0)
        // neither a quantity nor a λ: no figure rather than the petrol one
        assertEquals(0.0, FuelCalc.litersPerHour(EcuSnapshot(rpm = 2000, mafGs = 30f), 1.0, 4, FuelSpec.DIESEL), 0.0)
        assertEquals("", FuelCalc.source)
        // the unit's own fuel rate (OBD-II 5E) still comes first
        assertEquals(3.1, FuelCalc.litersPerHour(e.copy(fuelRateLh = 3.1f), 1.0, 4, FuelSpec.DIESEL), 1e-6)
    }

    @Test fun aLeanOverrunWithoutInjectionTimeIsTheCut() {
        // an OBD unit saying «closed loop» (03 = 2) through the cut, the sensor at λ 1.99, throttle shut
        val cut = EcuSnapshot(rpm = 2200, mafGs = 8f, lambda = 1.99f, throttlePct = 0f, fuelSystem = 2)
        assertEquals(0.0, FuelCalc.litersPerHour(cut, 1.0, 4, FuelSpec.PETROL), 0.0)
        // with the pedal down a lean reading is a lean mixture that burns fuel
        assertTrue(FuelCalc.litersPerHour(cut.copy(throttlePct = 30f), 1.0, 4, FuelSpec.PETROL) > 1.5)
        // an SSM unit with an injection time: its λ 1.70 while it injects 2.6 ms is no cut (log B73CBUF9)
        assertTrue(FuelCalc.litersPerHour(cut.copy(lambda = 1.7f, injPwMs = 2.56f), 1.0, 4, FuelSpec.PETROL) > 1.5)
        // at idle the lean reading isn't the overrun's
        assertTrue(FuelCalc.litersPerHour(cut.copy(rpm = 800, mafGs = 2.6f), 1.0, 4, FuelSpec.PETROL) > 0.3)
    }

    @Test fun ethanolBurnsMoreForTheSameAir() {
        val e = EcuSnapshot(rpm = 2500, mafGs = 10f, throttlePct = 20f)
        assertEquals(3.287, FuelCalc.litersPerHour(e, 1.0, 4, FuelSpec.PETROL), 0.002)
        assertEquals(3.287, FuelCalc.litersPerHour(e, 1.0, 4, FuelSpec.ethanol(0.0)), 0.002)
        // E85: 9.81 by mass, 782 g/L
        assertEquals(4.688, FuelCalc.litersPerHour(e, 1.0, 4, FuelSpec.ethanol(85.0)), 0.005)
        // enriched on boost (a wideband at λ 0.8): the same proportion
        val rich = e.copy(lambda = 0.8f, throttlePct = 95f)
        val ratio = FuelCalc.litersPerHour(rich, 1.0, 4, FuelSpec.ethanol(85.0)) / FuelCalc.litersPerHour(rich, 1.0, 4, FuelSpec.PETROL)
        assertEquals(4.688 / 3.287, ratio, 0.01)
    }

    @Test fun theBlendsRatioAndDensity() {
        assertEquals(14.10, FuelSpec.ethanol(10.0).stoich, 0.01)
        assertEquals(9.81, FuelSpec.ethanol(85.0).stoich, 0.01)
        assertEquals(782.4, FuelSpec.ethanol(85.0).gPerL, 0.1)
        assertEquals(9.0, FuelSpec.ethanol(100.0).stoich, 1e-9)
        assertEquals(FuelSpec.PETROL, FuelSpec.ethanol(0.4))
        assertEquals(FuelSpec.PETROL, FuelSpec.ethanol(Double.NaN))
    }

    @Test fun aDieselShowsItsOwnAfr() {
        assertEquals(14.7f, EcuSnapshot(lambda = 1f).afr!!, 1e-4f)
        Fuel.diesel = true
        assertEquals(14.5f, EcuSnapshot(lambda = 1f).afr!!, 1e-4f)
        assertEquals(FuelSpec.DIESEL, Fuel.current())
    }
}
