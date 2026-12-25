package kg.forester.sg

import kg.forester.sg.data.Trip
import kg.forester.sg.service.FuelMode
import kg.forester.sg.service.LpgCalc
import kg.forester.sg.service.LpgNow
import kg.forester.sg.service.LpgOverride
import kg.forester.sg.service.LpgRules
import kg.forester.sg.service.LpgSwitch
import kg.forester.sg.service.LpgWait
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The gas system (ГБО): the switch guessed from the readings, and the gas side's figures. */
class LpgSwitchTest {
    private val rules = LpgRules(switchC = 35, delayS = 60, minRpm = 1600)
    /** The clock of the unit: never 0 (0 is «not seen» to the switch). */
    private val t0 = 1_000_000L

    /** Feeds one sample every 500 ms from [from] for [seconds]; the last mode. */
    private fun LpgSwitch.run(from: Long, seconds: Int, coolant: Int?, rpm: Int, left: Double? = 40.0, r: LpgRules = rules, on: Boolean = true): FuelMode {
        var m = mode
        for (i in 0 until seconds * 2) m = step(from + i * 500L, on, coolant, rpm, left, true, r).mode
        return m
    }

    @Test fun offSwitchIsPetrolAlways() {
        val sw = LpgSwitch()
        repeat(400) { assertEquals(FuelMode.PETROL, sw.step(it * 500L, true, 90, 3000, 40.0, false, rules).mode) }
        assertNull(sw.waiting(200_000L, rules))
    }

    @Test fun warmsUpThenGoesOnGasOnARiseInRevsAndStaysAtIdle() {
        val sw = LpgSwitch()
        // a cold start: waiting from the first sample
        assertEquals(FuelMode.WAITING, sw.step(t0, true, 20, 900, 40.0, true, rules).mode)
        assertEquals(FuelMode.WAITING, sw.run(t0 + 500, 70, 20, 900))
        // warm, past the delay, but at idle: the gas ECU waits for the revs
        assertEquals(FuelMode.WAITING, sw.run(t0 + 70_500, 30, 40, 900))
        val w = sw.waiting(t0 + 100_000, rules)!!
        assertEquals(LpgWait(0, coolantShort = false, rpmShort = true), w)
        assertEquals(FuelMode.GAS, sw.step(t0 + 100_500, true, 40, 1800, 40.0, true, rules).mode)
        // back at idle it stays on gas
        assertEquals(FuelMode.GAS, sw.run(t0 + 101_000, 60, 45, 800))
    }

    @Test fun theDelayCountsFromTheStart() {
        val sw = LpgSwitch()
        sw.step(t0, true, 80, 2000, 40.0, true, rules)
        assertEquals(FuelMode.WAITING, sw.run(t0 + 500, 58, 80, 2000))
        assertEquals(60, sw.waiting(t0, rules)!!.secondsLeft)
        assertEquals(30, sw.waiting(t0 + 30_000, rules)!!.secondsLeft)
        assertEquals(FuelMode.GAS, sw.step(t0 + 60_000, true, 80, 2000, 40.0, true, rules).mode)
    }

    @Test fun anyRevsWithZeroAndNoCoolantNeverHoldsItBack() {
        val sw = LpgSwitch()
        val r = rules.copy(minRpm = 0)
        sw.step(t0, true, null, 800, 40.0, true, r)
        assertEquals(FuelMode.GAS, sw.run(t0 + 500, 61, null, 800, r = r))
    }

    @Test fun aFrameWithoutTheCoolantKeepsTheLastOne() {
        val sw = LpgSwitch()
        sw.step(t0, true, 20, 2000, 40.0, true, rules)
        // cold, then frames without the coolant (OBD reads it every few cycles): still cold
        assertEquals(FuelMode.WAITING, sw.run(t0 + 500, 90, null, 2000))
        assertTrue(sw.waiting(t0 + 91_000, rules)!!.coolantShort)
        assertEquals(FuelMode.GAS, sw.step(t0 + 91_000, true, 36, 2000, 40.0, true, rules).mode)
    }

    @Test fun aShortDropOfRevsIsNotAStopButAStopIs() {
        val sw = LpgSwitch()
        sw.step(t0, true, 80, 2000, 40.0, true, rules)
        assertEquals(FuelMode.GAS, sw.run(t0 + 500, 61, 80, 2000))
        // one garbled answer (no revs) for 2 s: still on gas
        assertEquals(FuelMode.GAS, sw.run(t0 + 62_000, 2, 80, 0, on = false))
        assertEquals(FuelMode.GAS, sw.step(t0 + 64_000, true, 80, 900, 40.0, true, rules).mode)
        // the engine stopped: petrol; started again: the wait starts over
        assertEquals(FuelMode.PETROL, sw.run(t0 + 65_000, 4, 80, 0, on = false))
        assertEquals(FuelMode.WAITING, sw.step(t0 + 70_000, true, 80, 2000, 40.0, true, rules).mode)
        assertEquals(60, sw.waiting(t0 + 70_000, rules)!!.secondsLeft)
    }

    @Test fun aLongSilenceOfTheLineIsAStop() {
        val sw = LpgSwitch()
        sw.step(t0, true, 80, 2000, 40.0, true, rules)
        assertEquals(FuelMode.GAS, sw.run(t0 + 500, 61, 80, 2000))
        // the unit asleep for three minutes: the engine may have stopped and started unseen
        assertEquals(FuelMode.WAITING, sw.step(t0 + 61_000 + 180_000, true, 80, 2000, 40.0, true, rules).mode)
    }

    @Test fun gasRunningOutGoesToPetrolAndSaysSoOnce() {
        val sw = LpgSwitch()
        sw.step(t0, true, 80, 2000, 1.0, true, rules)
        assertEquals(FuelMode.GAS, sw.run(t0 + 500, 61, 80, 2000, left = 1.0))
        val out = sw.step(t0 + 62_000, true, 80, 2000, 0.0, true, rules)
        assertEquals(FuelMode.PETROL, out.mode)
        assertTrue(out.ranOut)
        repeat(20) { assertFalse(sw.step(t0 + 62_500L + it * 500, true, 80, 2000, 0.0, true, rules).ranOut) }
        // a gas refill: back on gas
        assertEquals(FuelMode.GAS, sw.step(t0 + 80_000, true, 80, 2000, 30.0, true, rules).mode)
        // an unknown level is never «empty»
        assertEquals(FuelMode.GAS, sw.step(t0 + 80_500, true, 80, 2000, null, true, rules).mode)
    }

    @Test fun theDriversChoiceWins() {
        val petrol = LpgSwitch()
        val p = rules.copy(override = LpgOverride.PETROL)
        petrol.step(t0, true, 90, 3000, 40.0, true, p)
        assertEquals(FuelMode.PETROL, petrol.run(t0 + 500, 100, 90, 3000, r = p))
        val gas = LpgSwitch()
        val g = rules.copy(override = LpgOverride.GAS)
        assertEquals(FuelMode.GAS, gas.step(t0, true, 10, 800, 0.0, true, g).mode)
        assertFalse(gas.step(t0 + 500, true, 10, 800, 0.0, true, g).ranOut)
        // engine off: petrol whatever the choice
        assertEquals(FuelMode.PETROL, gas.run(t0 + 1000, 5, 10, 0, r = g, on = false))
        // back to auto on gas: stays on gas while running (the gas ECU doesn't switch back)
        val sw = LpgSwitch()
        sw.step(t0, true, 10, 800, 40.0, true, g)
        assertEquals(FuelMode.GAS, sw.step(t0 + 500, true, 10, 800, 40.0, true, rules).mode)
    }

    @Test fun theClockGoingBackMovesTheStart() {
        val sw = LpgSwitch()
        sw.step(1_000_000, true, 80, 2000, 40.0, true, rules)
        sw.step(1_030_000, true, 80, 2000, 40.0, true, rules)
        sw.shift(-500_000)
        assertEquals(30, sw.waiting(530_000, rules)!!.secondsLeft)
        assertEquals(FuelMode.GAS, sw.step(560_000, true, 80, 2000, 40.0, true, rules).mode)
    }

    @Test fun theSplitOfASample() {
        val gas = LpgCalc.split(0.01, FuelMode.GAS, 1.2)
        assertEquals(0.0, gas.petrolL, 0.0)
        assertEquals(0.012, gas.gasL, 1e-12)
        assertEquals(0.01, gas.gasEqL, 0.0)
        for (m in listOf(FuelMode.PETROL, FuelMode.WAITING)) {
            val p = LpgCalc.split(0.01, m, 1.2)
            assertEquals(0.01, p.petrolL, 0.0)
            assertEquals(0.0, p.gasL, 0.0)
            assertEquals(0.0, p.gasEqL, 0.0)
        }
    }

    @Test fun tankLevelAndUsable() {
        assertEquals(48.0, LpgCalc.usable(60.0, 80), 1e-9)
        assertEquals(0.0, LpgCalc.usable(0.0, 80), 0.0)
        // a fill outside 50..100 is held to it
        assertEquals(60.0, LpgCalc.usable(60.0, 120), 1e-9)
        assertNull(LpgCalc.left(-1.0, 3.0))
        assertEquals(40.0, LpgCalc.left(48.0, 7.5, 0.5)!!, 1e-9)
        assertEquals(0.0, LpgCalc.left(5.0, 7.0)!!, 0.0)
        assertEquals(1.20, LpgCalc.defaultK(false), 0.0)
        assertEquals(1.00, LpgCalc.defaultK(true), 0.0)
        assertEquals(80, LpgCalc.defaultFill(false))
        assertEquals(100, LpgCalc.defaultFill(true))
    }

    private fun trip(id: Long, gasKm: Double, gasL: Double) = Trip(id = id, startMs = 0, endMs = 0, distanceKm = gasKm, fuelL = gasL / 1.2, gasKm = gasKm, gasL = gasL, gasEqL = gasL / 1.2)

    @Test fun gasAverageOverThreeHundredKmOnGas() {
        val past = (10L downTo 1L).map { trip(it, 40.0, 5.2) } // 13 l/100 on gas
        assertEquals(13.0, LpgCalc.measuredPer100(null, past)!!, 1e-9)
        // under 20 km on gas: none measured, the petrol figure times k
        assertNull(LpgCalc.measuredPer100(trip(0, 10.0, 1.3), emptyList()))
        assertEquals(12.0, LpgCalc.per100(trip(0, 10.0, 1.3), emptyList(), 1.2, 10.0)!!, 1e-9)
        // and with no petrol figure yet either: nothing to count the range with
        assertNull(LpgCalc.per100(trip(0, 10.0, 1.3), emptyList(), 1.2, null))
        // the current trip's saved row counted once
        val cur = trip(11, 30.0, 3.0)
        assertEquals(LpgCalc.measuredPer100(cur, past), LpgCalc.measuredPer100(cur, listOf(trip(11, 20.0, 2.0)) + past))
        // within sane bounds
        assertEquals(40.0, LpgCalc.measuredPer100(null, listOf(trip(1, 30.0, 30.0)))!!, 0.0)
    }

    @Test fun savingsAgainstPetrol() {
        // 10 l of petrol's worth burnt as 12 l of gas: 10 × 60 − 12 × 30
        assertEquals(240.0, LpgCalc.saved(10.0, 12.0, 60.0, 30.0), 1e-9)
    }

    @Test fun theHeaderMarkAndTheStatus() {
        assertNull(LpgCalc.badge(LpgNow(mode = FuelMode.PETROL)))
        assertEquals(true to "ГАЗ", LpgCalc.badge(LpgNow(mode = FuelMode.GAS)))
        assertEquals(false to "42 с", LpgCalc.badge(LpgNow(mode = FuelMode.WAITING, wait = LpgWait(42, true, true))))
        assertEquals(false to "ОЖ", LpgCalc.badge(LpgNow(mode = FuelMode.WAITING, wait = LpgWait(0, true, true))))
        assertEquals(false to "ГАЗ", LpgCalc.badge(LpgNow(mode = FuelMode.WAITING, wait = LpgWait(0, false, true))))
        assertEquals("На газу", LpgCalc.status(LpgNow(mode = FuelMode.GAS), 1600))
        assertEquals(
            "Прогрев до газа: ещё 12 с, ОЖ до 35 °C, обороты от 1600",
            LpgCalc.status(LpgNow(mode = FuelMode.WAITING, wait = LpgWait(12, true, true)), 1600),
        )
        assertEquals("Газ закончился по расчёту: на бензине", LpgCalc.status(LpgNow(mode = FuelMode.PETROL, empty = true), 1600))
        assertEquals("Всегда бензин (выбрано вручную)", LpgCalc.status(LpgNow(override = LpgOverride.PETROL), 1600))
    }
}
