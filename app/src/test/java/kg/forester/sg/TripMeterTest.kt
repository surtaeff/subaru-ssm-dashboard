package kg.forester.sg

import kg.forester.sg.data.MeterStep
import kg.forester.sg.data.TripMeter
import kg.forester.sg.service.FuelCalc
import kg.forester.sg.service.FuelMode
import kg.forester.sg.service.LpgCalc
import kg.forester.sg.service.TripMeterBook
import kg.forester.sg.service.TripMeterBook.Id
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/** The counters А and Б of the trip card. */
class TripMeterTest {
    private fun at(s: String) = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).parse(s)!!.time
    private fun step(km: Double = 0.0, l: Double = 0.0, s: Double = 0.0, noKm: Double = 0.0, idle: Double = 0.0) = MeterStep(km, noKm, l, l, 0.0, s, idle)

    /** The settings of a unit and its clock. */
    private class Unit1(var clock: Long) {
        val kept = HashMap<Id, String>()
        var writes = 0
        fun start() = TripMeterBook({ kept[it].orEmpty() }, { id, s -> kept[id] = s; writes++ }, { clock })
    }

    // ---- the adding ----

    @Test fun kmLitresAndTimeAddUp() {
        var m = TripMeter()
        repeat(3600) { m += step(km = 60.0 / 3600, l = 6.0 / 3600, s = 1.0) }
        assertEquals(60.0, m.km, 1e-6)
        assertEquals(10.0, m.per100!!, 1e-6)
        assertEquals(60.0, m.avgSpeed!!, 1e-6)
    }

    @Test fun aSilenceIsCountedOnce() {
        // 10 s without an answer at 72 km/h between two running samples: bridged whole, not 10 s and 2 s more
        val bridge = FuelCalc.bridgeDt(1_000, 11_000, wasRunning = true, running = true)
        assertEquals(10.0, MeterStep.engineS(true, bridge, null, FuelCalc.sampleDt(1_000, 11_000)), 1e-9)
        // 60 s with the road by GPS: its km are in, so its time is too
        assertEquals(60.0, MeterStep.engineS(true, null, 60.0, 2.0), 1e-9)
        // nobody knows the road: neither the km nor the minute
        assertEquals(2.0, MeterStep.engineS(true, null, null, 2.0), 1e-9)
        assertEquals(0.0, MeterStep.engineS(false, null, null, 0.25), 1e-9)
    }

    @Test fun kmWithoutCountedFuelStayOutOfTheAverage() {
        val m = TripMeter() + step(km = 100.0, l = 10.0, s = 3600.0) + step(km = 5.0, noKm = 5.0, s = 300.0)
        assertEquals(105.0, m.km, 1e-9)
        assertEquals(10.0, m.per100!!, 1e-9)
    }

    @Test fun noAverageWhereThereIsNone() {
        assertNull(TripMeter().per100)
        assertNull(TripMeter().avgSpeed)
        assertNull("under half a kilometre", (TripMeter() + step(km = 0.4, l = 0.5, s = 600.0)).per100)
        assertNull("a car that gives nothing to count by", (TripMeter() + step(km = 50.0, noKm = 50.0, s = 3600.0)).per100)
    }

    @Test fun petrolAndGasApart() {
        val onGas = LpgCalc.split(5.0, FuelMode.GAS, 1.2)
        val m = TripMeter() + MeterStep(50.0, 0.0, 5.0, onGas.petrolL, onGas.gasL, 3600.0, 0.0) + step(km = 10.0, l = 1.0, s = 600.0)
        assertEquals(6.0, m.fuelL, 1e-9)
        assertEquals("only what left the petrol tank", 1.0, m.petrolL, 1e-9)
        assertEquals(6.0, m.gasL, 1e-9)
        assertEquals(10.0, m.per100!!, 1e-9)
    }

    @Test fun aBadNumberDoesNotStay() {
        val m = TripMeter(km = 10.0, fuelL = 1.0) + MeterStep(Double.NaN, 0.0, Double.POSITIVE_INFINITY, -3.0, Double.NaN, 1.0, 0.0)
        assertEquals(TripMeter(km = 10.0, fuelL = 1.0, engineS = 1.0), m)
    }

    // ---- kept ----

    @Test fun jsonAndBack() {
        val m = TripMeter(at("25.12.2026 14:05"), 1240.25, 3.5, 131.4, 100.1, 37.2, 90_000.0, 1_200.0)
        assertEquals(m, TripMeter.parse(m.format()))
        assertNull(TripMeter.parse(""))
        assertNull(TripMeter.parse("{\"km\":"))
        assertNull(TripMeter.parse("{}"))
    }

    @Test fun bothBeginAtTheFirstStartAndGoOnAfterTheNext() {
        val u = Unit1(at("25.12.2026 14:05"))
        val first = u.start()
        first.add(step(km = 1.0, l = 0.1, s = 60.0))
        assertEquals(at("25.12.2026 14:05"), first.of(Id.A).value!!.sinceMs)
        assertEquals("nothing from before", 1.0, first.of(Id.B).value!!.km, 1e-9)
        first.save()
        u.clock += 86_400_000L
        val next = u.start()
        next.add(step(km = 2.0, l = 0.2, s = 60.0))
        assertEquals(3.0, next.of(Id.A).value!!.km, 1e-9)
        assertEquals(at("25.12.2026 14:05"), next.of(Id.A).value!!.sinceMs)
    }

    @Test fun aResetTouchesOneOfThem() {
        val u = Unit1(at("25.12.2026 14:05"))
        val b = u.start()
        b.add(step(km = 5.0, l = 0.5, s = 300.0))
        u.clock += 3_600_000L
        b.reset(Id.A)
        assertEquals(TripMeter(sinceMs = u.clock), b.of(Id.A).value)
        assertEquals(5.0, b.of(Id.B).value!!.km, 1e-9)
        // written at once: the unit may lose its power the next moment
        assertEquals(b.of(Id.A).value, TripMeter.parse(u.kept[Id.A]!!))
    }

    @Test fun whatCannotBeReadBeginsAnew() {
        val u = Unit1(at("25.12.2026 14:05"))
        u.kept[Id.A] = "broken"
        u.kept[Id.B] = TripMeter(sinceMs = 5, km = 7.0).format()
        val b = u.start().apply { load() }
        assertTrue(b.of(Id.A).value!!.empty)
        assertEquals(7.0, b.of(Id.B).value!!.km, 1e-9)
    }

    @Test fun nothingNewIsNotWritten() {
        val u = Unit1(at("25.12.2026 14:05"))
        val b = u.start().apply { load() }
        val before = u.writes
        b.add(step()) // the engine off
        b.save(); b.save()
        assertEquals(before, u.writes)
        b.add(step(km = 0.1, s = 5.0))
        b.save(); b.save()
        assertEquals(before + 2, u.writes)
    }

    // ---- the unit's clock ----

    @Test fun aStepOfTheClockMovesOnlyADateItGave() {
        val u = Unit1(at("25.12.2026 14:05"))
        u.start().apply { load() }
        // the next day the unit starts an hour behind; А is reset before the clock is put right
        u.clock = at("26.12.2026 08:00")
        val b = u.start().apply { load(); reset(Id.A) }
        b.shift(3_600_000L)
        assertEquals(at("26.12.2026 09:00"), b.of(Id.A).value!!.sinceMs)
        assertEquals("dated by a right clock the day before", at("25.12.2026 14:05"), b.of(Id.B).value!!.sinceMs)
    }

    @Test fun begunBeforeTheUnitHadItsDate() {
        val u = Unit1(at("01.01.2020 00:00"))
        val b = u.start()
        b.add(step(km = 1.0, s = 60.0))
        assertEquals("no date rather than 2020", 0L, b.of(Id.A).value!!.sinceMs)
        val step = at("25.12.2026 14:05") - u.clock
        u.clock += step
        b.shift(step)
        b.add(step(km = 1.0, s = 60.0))
        assertEquals(at("25.12.2026 14:05"), b.of(Id.A).value!!.sinceMs)
        assertEquals(2.0, b.of(Id.A).value!!.km, 1e-9)
    }

    // ---- where the tracker feeds them ----

    @Test fun theTrackerFeedsKeepsAndMovesThem() {
        val src = File("src/main/java/kg/forester/sg/service/TripTracker.kt").readText()
        assertEquals("added in one place, with the trip", 1, Regex("""TripMeters\.add\(""").findAll(src).count())
        assertTrue(src.substringAfter("private fun shiftClock").substringBefore("flushBucket()").contains("TripMeters.shift(d)"))
        assertTrue(src.substringAfter("private fun save(").substringBefore("val t = trip").contains("TripMeters.save()"))
        assertFalse("a reset trip leaves them", src.substringAfter("fun resetTrip()").substringBefore("fun shutdown").contains("TripMeters"))
    }
}
