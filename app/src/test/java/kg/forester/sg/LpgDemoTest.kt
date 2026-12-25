package kg.forester.sg

import kg.forester.sg.data.Trip
import kg.forester.sg.service.Demo
import kg.forester.sg.service.FuelCalc
import kg.forester.sg.service.FuelMode
import kg.forester.sg.service.LpgCalc
import kg.forester.sg.service.LpgCfg
import kg.forester.sg.service.LpgDemo
import kg.forester.sg.service.LpgOverride
import kg.forester.sg.service.LpgRules
import kg.forester.sg.ssm.EcuSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The gas system (ГБО) in the demos: switched as on a drive, shown on the screens, never counted as the car's. */
class LpgDemoTest {
    private val on = LpgCfg(enabled = true, rules = LpgRules(switchC = 35, delayS = 60, minRpm = 1600), k = 1.2, usableL = 40.0)
    /** The demo's own cycle starts at a whole multiple of 140 s: idle first, then the pull. */
    private val t0 = 140_000L * 10_000

    private class Run(val modes: List<FuelMode>, val gasL: Double, val trip: Trip, val last: kg.forester.sg.service.LpgNow?, val d: LpgDemo, val atSpeedOnGas: kg.forester.sg.service.LpgNow?)

    /** The demo loop's sums for [seconds] of the demo car, a sample each 250 ms. */
    private fun drive(cfg: LpgCfg, seconds: Int, d: LpgDemo = LpgDemo(), from: Long = t0): Run {
        var trip = Trip(startMs = from, endMs = from, distanceKm = 0.0, fuelL = 0.0)
        val modes = ArrayList<FuelMode>()
        var gas = 0.0
        var last: kg.forester.sg.service.LpgNow? = null
        var atSpeed: kg.forester.sg.service.LpgNow? = null
        var prev = from
        for (i in 0..seconds * 4) {
            val now = from + i * 250L
            val snap = Demo.ecu(now).first
            val lh = Demo.litersPerHour(snap)
            val v = snap.speedKmh ?: 0
            val dtH = (now - prev) / 3_600_000.0
            prev = now
            val split = d.step(now, snap, lh * dtH, cfg)
            gas += split.gasL
            trip = trip.copy(distanceKm = trip.distanceKm + v * dtH, fuelL = trip.fuelL + lh * dtH, gasL = trip.gasL + split.gasL, gasEqL = trip.gasEqL + split.gasEqL,
                gasKm = trip.gasKm + if (d.mode == FuelMode.GAS) v * dtH else 0.0)
            modes += d.mode
            last = d.now(now, cfg, lh, v.toDouble(), trip, FuelCalc.rangePer100(trip, emptyList()) ?: 10.0)
            if (d.mode == FuelMode.GAS && v >= 20) atSpeed = last
        }
        return Run(modes, gas, trip, last, d, atSpeed)
    }

    @Test fun theDemoCarWarmsUpToGasAndThenRunsOnIt() {
        val r = drive(on, 280)
        // a start: waiting for the delay first, as a car does
        assertEquals(FuelMode.WAITING, r.modes.first())
        assertTrue(r.modes.take(4 * 59).all { it == FuelMode.WAITING })
        // the delay over with the revs up (cruising at 60 s): gas, and gas it stays at the red light
        val first = r.modes.indexOf(FuelMode.GAS)
        assertTrue("on gas at sample $first", first >= 4 * 60)
        assertTrue(r.modes.drop(first).all { it == FuelMode.GAS })
        // the screens: the header mark «ГАЗ», the card «На газу», the three home values with numbers
        val l = r.last!!
        assertEquals(true to "ГАЗ", LpgCalc.badge(l))
        assertEquals("На газу", LpgCalc.status(l, on.rules.minRpm))
        assertNotNull(l.leftL); assertNotNull(l.rangeKm)
        assertNotNull(r.atSpeedOnGas!!.instPer100)
        assertTrue(r.atSpeedOnGas.instLh > 0)
        // the burn split as on a drive: gas = petrol's worth × k, the level down by the demo's gas
        assertTrue(r.gasL > 0)
        assertEquals(r.trip.gasEqL * on.k, r.trip.gasL, 1e-9)
        assertEquals(40.0 * LpgDemo.START_SHARE - r.gasL, l.leftL!!, 1e-9)
        assertTrue(r.trip.gasKm > 0 && r.trip.gasKm < r.trip.distanceKm)
    }

    @Test fun waitingShowsTheSecondsLeftInTheHeader() {
        val r = drive(on, 10)
        val l = r.last!!
        assertEquals(FuelMode.WAITING, l.mode)
        assertEquals(false to "50 с", LpgCalc.badge(l))
    }

    @Test fun theDriversRulesAndChoiceHold() {
        // a cold-start rule above the demo's 88 °C: no gas, the card says why
        val hot = on.copy(rules = on.rules.copy(switchC = 95))
        val r = drive(hot, 200)
        assertTrue(r.modes.none { it == FuelMode.GAS })
        assertTrue(r.last!!.wait!!.coolantShort)
        assertEquals(0.0, r.gasL, 0.0)
        // «Всегда бензин»: never gas; «Всегда газ»: gas from the start
        assertTrue(drive(on.copy(rules = on.rules.copy(override = LpgOverride.PETROL)), 200).modes.all { it == FuelMode.PETROL })
        assertTrue(drive(on.copy(rules = on.rules.copy(override = LpgOverride.GAS)), 5).modes.all { it == FuelMode.GAS })
    }

    @Test fun withTheGasSystemOffNothingOfItShows() {
        val r = drive(LpgCfg(enabled = false), 200)
        assertNull(r.last)
        assertEquals(0.0, r.gasL, 0.0)
        assertTrue(r.modes.all { it == FuelMode.PETROL })
    }

    @Test fun theLevelIsMadeUpAndOnlyTheDemosGasTakesFromIt() {
        val d = LpgDemo()
        // the cylinder's size set: 62 % of a full one; not set: a common cylinder
        assertEquals(40.0 * 0.62, d.leftL(on), 1e-9)
        assertEquals(LpgDemo.defaultUsable(false) * 0.62, d.leftL(on.copy(usableL = 0.0)), 1e-9)
        assertEquals(LpgDemo.defaultUsable(true) * 0.62, d.leftL(on.copy(usableL = 0.0, methane = true)), 1e-9)
        // run dry: the switch goes back to petrol as a car's count would
        val tiny = on.copy(usableL = 0.01, rules = on.rules.copy(delayS = 0, minRpm = 0))
        val r = drive(tiny, 60, d)
        assertEquals(0.0, d.leftL(tiny), 0.0)
        assertEquals(FuelMode.PETROL, r.modes.last())
        assertTrue(r.last!!.empty)
    }

    @Test fun aStoppedEngineStartsTheWaitOver() {
        val d = LpgDemo()
        drive(on.copy(rules = on.rules.copy(override = LpgOverride.GAS)), 5, d)
        val off = EcuSnapshot(timeMs = t0 + 6_000, rpm = 0, coolantC = 88)
        for (i in 0..20) d.step(t0 + 6_000 + i * 250L, off.copy(timeMs = t0 + 6_000 + i * 250L), 0.0, on)
        assertEquals(FuelMode.PETROL, d.mode)
    }

    private fun src(path: String): String {
        val root = listOf("src/main/java/kg/forester/sg", "app/src/main/java/kg/forester/sg").map(::File).first { it.exists() }
        return File(root, path).readText()
    }

    @Test fun theDemosGasIsNeverTheCars() {
        // the demo's gas lives in LpgDemo alone: no refill counter, no bucket, no trip row, no settings written
        val demo = src("service/LpgDemo.kt")
        for (w in listOf("lpgUsedSince", "lpgAtRefill", "pendingGas", "addBucket", "upsertTrip", "Repo.db", "Repo.settings")) {
            assertTrue("$w in LpgDemo.kt", w !in demo)
        }
        // the demo loop and the Link demo feed it and only show its figures
        val svc = src("service/EcuService.kt")
        val loop = svc.substringAfter("private suspend fun demoLoop()").substringBefore("demo off:")
        assertTrue(loop.contains("demoLpg.step(now, snap, l, lpgCfg)"))
        assertTrue(loop.contains("lpg = demoLpg.now("))
        for (w in listOf("lpgUsedSince", "upsertTrip", "addBucket", "tracker.process")) assertTrue("$w in the demo loop", w !in loop)
        assertTrue(svc.contains("if (!Repo.linkDemo.value) tracker.process(snap, Repo.gps.value)"))
        assertTrue(svc.contains("else linkDemoLpg(snap, now)"))
        val link = svc.substringAfter("private fun linkDemoLpg(").substringBefore("/** Everything a fresh sample feeds")
        for (w in listOf("lpgUsedSince", "upsertTrip", "addBucket", "tracker.")) assertTrue("$w in the Link demo's gas", w !in link)
        // the Link demo's gas goes when it ends; the demo's with the whole TripState
        assertTrue(svc.contains("canSession(it, 500) { Repo.linkDemo.value } }\n                linkDemoLpgOff()"))
        // the drive and the demos show the gas through the same figures
        assertTrue(src("service/TripTracker.kt").contains("lpgNowOf(lpg, now, LpgCfg.of(s)"))
    }
}
