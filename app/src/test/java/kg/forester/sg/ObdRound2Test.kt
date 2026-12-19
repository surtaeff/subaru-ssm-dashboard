package kg.forester.sg

import kg.forester.sg.service.GuardState
import kg.forester.sg.service.LogColumns
import kg.forester.sg.service.LogRow
import kg.forester.sg.service.afterLinkLoss
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.Obd2
import kg.forester.sg.ssm.ObdLink
import kg.forester.sg.ssm.ObdMapScale
import kg.forester.sg.ssm.ObdPids
import kg.forester.sg.ssm.Obdb
import kg.forester.sg.ssm.RrParam
import kg.forester.sg.ssm.ThrottleSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Sensors round 2, OBD-II: PID 0B's scale by 4F only on the engine-off evidence (O-05), values that stop coming go
 * (O-06), full throttle by the throttle's own span (O-07), the labels (O-08), OBDb's ranges (O-09); and the CSV log's
 * misfire columns, there only with the counters.
 */
class ObdRound2Test {
    private fun b(vararg x: Int) = ByteArray(x.size) { x[it].toByte() }

    /** A CAN engine unit with [pids] whose answers are [data] (a PID missing from it isn't answered). */
    private class Car(val pids: Set<Int>) : ObdLink {
        override val name = "fake"
        override val isCan = true
        val data = HashMap<Int, ByteArray>()
        override fun request(req: ByteArray): List<ByteArray>? {
            if (req[0].toInt() != 0x01) return null
            val asked = req.drop(1).map { it.toInt() and 0xFF }
            if (asked.size == 1 && asked[0] % 0x20 == 0) {
                val base = asked[0]
                var bits = 0L
                for (p in pids + (base + 0x20)) if (p in base + 1..base + 32) bits = bits or (1L shl (31 - (p - base - 1)))
                if (pids.none { it > base }) return null
                return listOf(byteArrayOf(0x41, base.toByte(), (bits shr 24).toByte(), (bits shr 16).toByte(), (bits shr 8).toByte(), bits.toByte()))
            }
            val out = ArrayList<Byte>().apply { add(0x41) }
            for (p in asked) data[p]?.let { d -> out += p.toByte(); d.forEach { out += it } }
            return if (out.size == 1) null else listOf(out.toByteArray())
        }
        override fun close() {}
    }

    private fun rpm(r: Int) = b(r * 4 shr 8, r * 4 and 0xFF)

    // ---- O-05: PID 0B's scale

    @Test fun fourFsMapMaxIsByteDTimesTen() {
        assertEquals(340, ObdMapScale.maxOf4F(b(0, 0, 0, 0x22)))
        assertNull(ObdMapScale.maxOf4F(b(0, 0, 0, 0)))
        assertNull(ObdMapScale.maxOf4F(null))
    }

    @Test fun fourFAloneRescalesNothingTheEngineOffReadingDoes() {
        val m = ObdMapScale(340)
        assertEquals(ObdMapScale.Verdict.UNKNOWN, m.verdict)
        assertEquals(74f, m.kpa(74), 0f) // the standard way until shown otherwise
        // running: no evidence (the manifold isn't the atmosphere)
        repeat(5) { assertNull(m.see(30, 99, 800, it * 1000L)) }
        // stopped without a barometer: none either
        repeat(5) { assertNull(m.see(74, null, 0, 5000L + it * 1000L)) }
        // stopped: 74 × 340/255 = 98.7 against the barometer's 99, three times over 2 s (a steady reading: see
        // Sensors2ReviewTest for a manifold still filling)
        assertNull(m.see(74, 99, 0, 10_000L)); assertNull(m.see(74, 99, 0, 11_000L))
        assertEquals(ObdMapScale.Verdict.SCALED, m.see(75, 99, 0, 12_000L))
        assertEquals(98.7f, m.kpa(74), 0.1f)
        assertEquals(340f, m.kpa(255), 0.1f) // 2.4 bar of boost where 0B read 1.5 at most
    }

    @Test fun aUnitThatReadsTheAtmosphereOneToOneStaysStandard() {
        val m = ObdMapScale(340)
        repeat(3) { m.see(99, 99, 0, it * 1000L) }
        assertEquals(ObdMapScale.Verdict.STANDARD, m.verdict)
        assertEquals(99f, m.kpa(99), 0f)
        // and a vote that changes its mind starts over
        val n = ObdMapScale(340)
        n.see(74, 99, 0, 0L); n.see(74, 99, 0, 1000L); n.see(99, 99, 0, 2000L)
        assertEquals(ObdMapScale.Verdict.UNKNOWN, n.verdict)
    }

    @Test fun scalesTooCloseToTellApartAndNoFourFStayStandard() {
        // 270 kPa: 94 reads 94 or 99.5, both within the tolerance of 99: no vote ever
        val m = ObdMapScale(270)
        repeat(10) { assertNull(m.see(94, 99, 0, it * 1000L)) }
        assertEquals(94f, m.kpa(94), 0f)
        assertEquals(ObdMapScale.Verdict.STANDARD, ObdMapScale(null).verdict)
        assertEquals(ObdMapScale.Verdict.STANDARD, ObdMapScale(260).verdict)
    }

    @Test fun obd2ReadsFourFOnceAndScalesZeroBOnTheEvidence() {
        val car = Car(setOf(0x0B, 0x0C, 0x0D, 0x11, 0x33, 0x4F))
        car.data[0x4F] = b(0, 0, 0, 0x22)
        car.data[0x0C] = rpm(0); car.data[0x0D] = b(0); car.data[0x11] = b(40)
        car.data[0x0B] = b(74); car.data[0x33] = b(99)
        val obd = Obd2(car)
        assertTrue(obd.init())
        assertEquals(340, obd.mapScale.maxKpa)
        assertEquals(74f, obd.poll(1000)!!.mapKpa!!, 0f)
        // (the engine-off reading has to hold 2 s: the review's steady check)
        obd.poll(2000)
        val s = obd.poll(3000)!!
        assertEquals(98.7f, s.mapKpa!!, 0.1f)
        // started: the scale stays for the connection
        car.data[0x0C] = rpm(800); car.data[0x0B] = b(26)
        assertEquals(34.7f, obd.poll(3200)!!.mapKpa!!, 0.1f)
    }

    // ---- O-06: a PID that stops answering

    @Test fun aValueThatStopsComingGoesAfterThreeMissedRequests() {
        val car = Car(setOf(0x0C, 0x0D, 0x11))
        car.data[0x0C] = rpm(2000); car.data[0x0D] = b(60); car.data[0x11] = b(50)
        val obd = Obd2(car)
        obd.init()
        assertEquals(60, obd.poll(0)!!.speedKmh)
        car.data.remove(0x0D)
        assertEquals(60, obd.poll(200)!!.speedKmh) // one miss: a dropped frame
        assertEquals(60, obd.poll(400)!!.speedKmh)
        assertNull(obd.poll(600)!!.speedKmh) // the third: gone
        assertEquals(2000, obd.poll(800)!!.rpm) // the rest still there
        car.data[0x0D] = b(61)
        assertEquals(61, obd.poll(1000)!!.speedKmh)
    }

    // ---- O-07: full throttle by the throttle's own span

    @Test fun aDriveByWireThrottleReachesFullOpening() {
        val t = ThrottleSpan()
        assertNull(t.opening(15.7f)) // one reading: nothing to go by yet
        assertEquals(0f, t.opening(15.7f)!!, 0.01f)
        // floored before any span is learned: 80 % absolute is 64 points over shut, past the 60 assumed
        assertEquals(100f, t.opening(80f)!!, 0.01f)
        assertEquals(100f, t.opening(80f)!!, 0.01f)
        // half pedal: (50 − 15.7) / 64.3
        assertEquals(53.3f, t.opening(50f)!!, 0.1f)
        // one bad frame of 100 % moves nothing
        t.opening(100f); t.opening(50f)
        assertEquals(100f, t.opening(80f)!!, 0.01f)
    }

    @Test fun partThrottleIsNoFullThrottleBeforeTheSpanIsKnown() {
        val t = ThrottleSpan()
        t.opening(15.7f); t.opening(15.7f)
        // 60 % absolute: 44 points over shut of the 60 taken
        assertTrue(t.opening(60f)!! < 90f)
        assertTrue(t.opening(60f)!! < 90f)
    }

    @Test fun obdSnapshotsCarryTheOpeningAndTheChecksTakeIt() {
        // a car by wire (it has the pedal's PID 49): the span is taken there only (the review: a cable car's own figure)
        val car = Car(setOf(0x0C, 0x0D, 0x11, 0x49))
        car.data[0x0C] = rpm(3000); car.data[0x0D] = b(80); car.data[0x11] = b(40); car.data[0x49] = b(40)
        val obd = Obd2(car)
        obd.init()
        obd.poll(0); obd.poll(200)
        car.data[0x11] = b(204) // 80 % absolute
        obd.poll(400)
        val s = obd.poll(600)!!
        assertEquals(80f, s.throttlePct!!, 0.1f) // the gauge keeps the sensor's figure
        assertEquals(100f, s.openingPct!!, 0.1f)
        val src = File("src/main/java/kg/forester/sg/service/TripTracker.kt").readText()
        assertTrue(src.contains("(s.openingPct ?: s.throttlePct ?: s.pedalPct ?: 0f) >= 90f"))
        assertTrue(File("src/main/java/kg/forester/sg/service/EngineGuard.kt").readText().contains("e.openingPct ?: e.throttlePct)"))
        // SSM's throttle is an opening already: no second figure
        assertNull(EcuSnapshot(throttlePct = 85f).openingPct)
    }

    // ---- O-08: labels

    @Test fun fuelTypeAndFuelSystemAreWords() {
        val fuel = ObdPids.EXTRA.single { it.id == "OBD_51" }.param()
        assertEquals("Дизель", fuel.text(4.0))
        assertEquals("Бензин", fuel.text(1.0))
        assertEquals("99", fuel.text(99.0)) // a code the table doesn't have: the number
        assertEquals("—", fuel.text(null))
        val status = ObdPids.EXTRA.single { it.id == "OBD_03" }.param()
        assertEquals(ObdPids.fuelStatus(2), status.text(2.0))
        // the freeze frame's text goes the same way
        assertEquals("Дизель", ObdPids.byPid(0x51).single().text(b(4)))
    }

    @Test fun pid70SaysAbsolutePressure() {
        for (id in listOf("OBD_70", "OBD_70A")) {
            val n = ObdPids.EXTRA.single { it.id == id }.name
            assertTrue(n, n.contains("абсолютное"))
            assertFalse(n, n.startsWith("Наддув:"))
        }
    }

    @Test fun oxygenSensorsAreNamedByTheUnitsLayout() {
        val v16 = ObdPids.ALL.single { it.id == "OBD_16" }
        assertTrue(v16.named(false).name.contains("Б1 Д3"))
        assertTrue(v16.named(true).name.contains("Б2 Д1"))
        assertEquals("O2 B2S1 voltage", v16.named(true).nameEn)
        assertTrue(ObdPids.ALL.single { it.id == "OBD_1BT" }.named(true).name.contains("Б4 Д2"))
        assertTrue(ObdPids.ALL.single { it.id == "OBD_26" }.named(true).name.contains("Б2 Д1"))
        // not an O2 value: as it was
        val load = ObdPids.ALL.single { it.id == "OBD_04" }
        assertEquals(load.name, load.named(true).name)
        // a unit that lists them by PID 1D
        val car = Car(setOf(0x0C, 0x14, 0x15, 0x16, 0x1D))
        val obd = Obd2(car)
        obd.init()
        assertTrue(obd.fourBanks)
        assertTrue(obd.extraParams().single { it.id == "OBD_16" }.name.contains("Б2 Д1"))
        val two = Obd2(Car(setOf(0x0C, 0x13, 0x16))).also { it.init() }
        assertFalse(two.fourBanks)
        assertTrue(two.extraParams().single { it.id == "OBD_16" }.name.contains("Б1 Д3"))
    }

    // ---- O-09: OBDb's ranges

    private fun sig(bix: Int = 0, len: Int = 8, sign: Boolean = false, mul: Double = 1.0, div: Double = 1.0, add: Double = 0.0,
                    min: Double? = null, max: Double? = null, nullMin: Double? = null, nullMax: Double? = null, blsb: Boolean = false) =
        Obdb.Signal("S", "s", "", bix, len, blsb, sign, mul, div, add, min, max, nullMin, nullMax, "", false)

    @Test fun obdbKeepsNegativesWithoutAMin() {
        // «add −40, max 215», no min: −10 °C read as 0 before
        assertEquals(-10.0, Obdb.decode(sig(add = -40.0, max = 215.0), b(30))!!, 1e-9)
        // signed, no min
        assertEquals(-5.0, Obdb.decode(sig(sign = true, max = 127.0), b(0xFB))!!, 1e-9)
        // an unsigned value can't go under 0 anyway
        assertEquals(0.0, Obdb.decode(sig(max = 100.0), b(0))!!, 1e-9)
    }

    @Test fun obdbNullBoundsAreTestedBeforeTheRange() {
        // max 100 and «255 = no value»: clamped to 100 it was never null
        assertNull(Obdb.decode(sig(max = 100.0, nullMax = 255.0), b(0xFF)))
        assertEquals(50.0, Obdb.decode(sig(max = 100.0, nullMax = 255.0), b(50))!!, 1e-9)
        assertNull(Obdb.decode(sig(add = -40.0, min = -40.0, max = 215.0, nullMin = -40.0), b(0)))
    }

    @Test fun obdbFarOutOfRangeIsNoReadingJustOutIsHeld() {
        // a percent: 255 × 100/255.0 = 100 exactly, 102 is held at 100, 0xFFFF of a 16-bit percent is no reading
        assertEquals(100.0, Obdb.decode(sig(mul = 100.0, div = 255.0, max = 100.0), b(255))!!, 1e-9)
        assertEquals(100.0, Obdb.decode(sig(max = 100.0), b(102))!!, 1e-9)
        assertNull(Obdb.decode(sig(len = 16, max = 100.0), b(0xFF, 0xFF)))
        assertNull(Obdb.decode(sig(sign = true, min = -10.0, max = 10.0), b(0x80)))
        // the existing set's values (ObdDiagTest) unchanged: a 16-bit LSB-first volt
        assertEquals(12.496, Obdb.decode(sig(bix = 8, len = 16, blsb = true, div = 1000.0, max = 20.0), b(0x82, 0xD0, 0x30))!!, 1e-9)
    }

    // ---- misfire columns in the CSV log

    private val beta19Keys = LogColumns.offered(widebandOn = false, lpgOn = false, lambda = false, misfireCylinders = 0).map { it.key }

    @Test fun misfireColumnsOnlyWithTheCountersAndAfterTheRest() {
        assertTrue(beta19Keys.none { it.startsWith("misfire") })
        val four = LogColumns.offered(widebandOn = false, lpgOn = false, lambda = false, misfireCylinders = 4).map { it.key }
        assertEquals(beta19Keys, four.take(beta19Keys.size))
        assertEquals((1..4).map { "misfire_c$it" }, four.drop(beta19Keys.size))
        val all = LogColumns.offered(widebandOn = true, lpgOn = true, lambda = true, misfireCylinders = 6).map { it.key }
        assertEquals(listOf("fuel_mode", "gas_lh") + (1..6).map { "misfire_c$it" }, all.takeLast(8))
        // the guard's state as the tests have it: no counters, no columns (LogHeaderBeta19Test's header)
        assertTrue(LogColumns.offered(widebandOn = true, lpgOn = true, lambda = true).none { it.group == LogColumns.MISFIRE })
    }

    @Test fun misfireColumnsWriteTheCounters() {
        val cols = LogColumns.offered(widebandOn = false, lpgOn = false, lambda = false, misfireCylinders = 4).filter { it.group == LogColumns.MISFIRE }
        val row = LogRow(EcuSnapshot(timeMs = 5, rpm = 800), null, 0.0, null, GuardState(misfires = listOf(0, 3, null, 12)), elapsedMs = 0L)
        assertEquals(listOf("0", "3", "", "12"), cols.map { it.get(row) })
        for (c in cols) {
            val n = LogColumns.fullName(c)
            assertFalse(n, ',' in n)
            assertEquals(c.key, LogColumns.keyOf(n))
        }
    }

    @Test fun aTickedCounterIsNoTwinOfItsColumn() {
        val p63 = RrParam(id = "P63", kind = RrParam.Kind.STD, target = 1, name = "Misfire 1", nameEn = "Misfire cylinder 1", desc = "",
            addr = 0xCE, len = 1, bit = -1, units = "count", format = "0", storage = "", expr = null, deps = emptyList(), conversions = emptyMap())
        val on = LogColumns.offered(widebandOn = false, lpgOn = false, lambda = false, misfireCylinders = 4).map { it.key }.toSet()
        assertTrue(LogColumns.extras(listOf(p63), mapOf("mf1" to "P63"), setOf("P63"), setOf("P63"), on).isEmpty())
        // the columns switched off: the ticked one is logged as before
        assertEquals(listOf(p63), LogColumns.extras(listOf(p63), mapOf("mf1" to "P63"), setOf("P63"), setOf("P63"), on - "misfire_c1"))
    }

    @Test fun theGuardPublishesTheCountersAndALostLinkDropsThem() {
        assertNull(GuardState(misfires = listOf(1, 2)).afterLinkLoss().misfires)
        val src = File("src/main/java/kg/forester/sg/service/EngineGuard.kt").readText()
        assertTrue(src.contains("misfires = misfires,"))
    }
}
