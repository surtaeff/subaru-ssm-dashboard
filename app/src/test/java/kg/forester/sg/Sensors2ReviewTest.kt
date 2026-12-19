package kg.forester.sg

import kg.forester.sg.service.DynoPoll
import kg.forester.sg.service.HandBits
import kg.forester.sg.service.LockWatch
import kg.forester.sg.ssm.LockState
import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.Obd2
import kg.forester.sg.ssm.ObdLink
import kg.forester.sg.ssm.Obdb
import kg.forester.sg.ssm.RrExpr
import kg.forester.sg.ssm.RrParam
import kg.forester.sg.ssm.ObdMapScale
import kg.forester.sg.ssm.ObdScaleMemo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cases found in the review of wip/sensors2 (docs/handoff/sensors2-review-state.md): each failed before its fix. */
class Sensors2ReviewTest {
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

    // ---- O-05: PID 0B's scale only on a steady engine-off reading

    /**
     * A unit whose 4F says 340 kPa but whose 0B is the standard 1 kPa a bit (the case the engine-off check is there
     * for), connected with the engine running; then the engine stops with the key on and the manifold fills up to the
     * barometer's 95 kPa, [stepKpa] every [everyMs]. On its way it passes 71, which × 340/255 is the barometer.
     */
    private fun stopAndFill(stepKpa: Float, everyMs: Long): Pair<Obd2, Float> {
        val car = Car(setOf(0x0B, 0x0C, 0x0D, 0x11, 0x33, 0x4F))
        car.data[0x4F] = b(0, 0, 0, 0x22)
        car.data[0x0C] = rpm(800); car.data[0x0D] = b(0); car.data[0x11] = b(40)
        car.data[0x0B] = b(35); car.data[0x33] = b(95)
        val obd = Obd2(car)
        assertTrue(obd.init())
        var t = 1000L
        repeat(3) { obd.poll(t); t += everyMs }
        car.data[0x0C] = rpm(0)
        var map = 35f
        var last = 0f
        while (map < 95f) {
            map = minOf(95f, map + stepKpa)
            car.data[0x0B] = b(map.toInt())
            last = obd.poll(t)!!.mapKpa!!
            t += everyMs
        }
        // and the key stays on a few seconds more
        repeat((4000 / everyMs).toInt()) { last = obd.poll(t)!!.mapKpa!!; t += everyMs }
        return obd to last
    }

    @Test fun aManifoldFillingAfterTheEngineStopsIsNoScaleEvidence() {
        // a slow K-line-like pace: 3 kPa a poll, 200 ms apart (15 kPa/s)
        val (slow, slowMap) = stopAndFill(3f, 200L)
        assertNotEquals(ObdMapScale.Verdict.SCALED, slow.mapScale.verdict)
        assertEquals(95f, slowMap, 0.5f)
        // a fast CAN pace: 0.5 kPa a poll, 50 ms apart (10 kPa/s): the passing reading stays put for several polls
        val (fast, fastMap) = stopAndFill(0.5f, 50L)
        assertNotEquals(ObdMapScale.Verdict.SCALED, fast.mapScale.verdict)
        assertEquals(95f, fastMap, 0.5f)
        // the barometer held: the standard scale, now on evidence
        assertEquals(ObdMapScale.Verdict.STANDARD, slow.mapScale.verdict)
    }

    // ---- O-05: the scale kept per car, so a connection that starts with the engine running reads 0B right

    @Test fun theScaleSettledBeforeIsTakenAtOnceAndStillChecked() {
        val vin = "JF1GH7KS0BG000000"
        assertEquals("vin:$vin", ObdScaleMemo.key(vin, "ECM 1234"))
        assertEquals("ecu:ECM 1234", ObdScaleMemo.key(null, "ECM 1234"))
        assertNull(ObdScaleMemo.key(null, " "))
        var memo = ObdScaleMemo.put("", "vin:$vin", 340, ObdMapScale.Verdict.SCALED)
        memo = ObdScaleMemo.put(memo, "vin:OTHER", 340, ObdMapScale.Verdict.STANDARD)
        assertEquals(ObdMapScale.Verdict.SCALED, ObdScaleMemo.get(memo, "vin:$vin", 340))
        assertNull(ObdScaleMemo.get(memo, "vin:$vin", 300)) // another 4F: another unit
        assertNull(ObdScaleMemo.get(memo, null, 340))
        // the latest wins, KEEP at most
        memo = ObdScaleMemo.put(memo, "vin:$vin", 340, ObdMapScale.Verdict.STANDARD)
        assertEquals(ObdMapScale.Verdict.STANDARD, ObdScaleMemo.get(memo, "vin:$vin", 340))
        repeat(30) { memo = ObdScaleMemo.put(memo, "vin:$it", 340, ObdMapScale.Verdict.SCALED) }
        assertEquals(ObdScaleMemo.KEEP, memo.lines().size)

        // connected with the engine running: the kept scale reads 0B from the first poll
        val car = Car(setOf(0x0B, 0x0C, 0x0D, 0x11, 0x33, 0x4F))
        car.data[0x4F] = b(0, 0, 0, 0x22)
        car.data[0x0C] = rpm(800); car.data[0x0D] = b(0); car.data[0x11] = b(40)
        car.data[0x0B] = b(26); car.data[0x33] = b(99)
        val obd = Obd2(car)
        obd.init()
        obd.restoreMapScale(ObdMapScale.Verdict.SCALED)
        assertEquals(34.7f, obd.poll(1000)!!.mapKpa!!, 0.1f)
        // this connection's own evidence still counts: stopped, 0B reads the barometer 1:1 for 2 s
        car.data[0x0C] = rpm(0); car.data[0x0B] = b(99)
        for (t in 2000L..5000L step 500L) obd.poll(t)
        assertEquals(ObdMapScale.Verdict.STANDARD, obd.mapScale.verdict)
        assertEquals(99f, obd.poll(5500)!!.mapKpa!!, 0f)
        // a unit with no 4F (or one saying 255 kPa) is never scaled, whatever was kept
        val plain = ObdMapScale(null)
        plain.restore(ObdMapScale.Verdict.SCALED)
        assertEquals(ObdMapScale.Verdict.STANDARD, plain.verdict)
        assertFalse(plain.needsEvidence)
    }

    // ---- O-07: full throttle by the span only where the throttle has an offset at shut

    @Test fun aThrottleThatSpansZeroToHundredIsNoFullThrottleAtHalfOpening() {
        // by wire (pedal PID 49), but the unit gives PID 11 from 0 % shut
        val car = Car(setOf(0x0C, 0x0D, 0x11, 0x49))
        car.data[0x0C] = rpm(3000); car.data[0x0D] = b(80); car.data[0x11] = b(0); car.data[0x49] = b(40)
        val obd = Obd2(car)
        obd.init()
        obd.poll(0); obd.poll(200)
        car.data[0x11] = b(140) // 55 %: the first time the pedal goes past half in this connection
        obd.poll(400)
        val s = obd.poll(600)!!
        assertTrue("opening ${s.openingPct}", (s.openingPct ?: s.throttlePct!!) < 90f)
    }

    @Test fun aCableThrottleKeepsItsOwnFigure() {
        // no pedal PID: a cable, 12 % shut, 90 % floored; 70 % now before it was ever floored in this connection
        val car = Car(setOf(0x0C, 0x0D, 0x11))
        car.data[0x0C] = rpm(3000); car.data[0x0D] = b(80); car.data[0x11] = b(31)
        val obd = Obd2(car)
        obd.init()
        obd.poll(0); obd.poll(200)
        car.data[0x11] = b(179) // 70 %
        obd.poll(400)
        val s = obd.poll(600)!!
        assertTrue("opening ${s.openingPct}", (s.openingPct ?: s.throttlePct!!) < 90f)
    }

    @Test fun aDriveByWireThrottleStillReachesFullOpening() {
        val car = Car(setOf(0x0C, 0x0D, 0x11, 0x49))
        car.data[0x0C] = rpm(3000); car.data[0x0D] = b(80); car.data[0x11] = b(40); car.data[0x49] = b(40)
        val obd = Obd2(car)
        obd.init()
        obd.poll(0); obd.poll(200)
        car.data[0x11] = b(204) // 80 % absolute, floored
        obd.poll(400)
        assertEquals(100f, obd.poll(600)!!.openingPct!!, 0.1f)
    }

    // ---- S-07: a whole km/h tick of the speed is no change of speed

    @Test fun aOneKmhTickOfTheSpeedDoesNotStartTheLockUpCountOver() {
        val w = LockWatch()
        var t = 10_000L
        var last = LockState.UNKNOWN
        // a steady 90.5 km/h, read in whole km/h: 90 and 91 by turns every 1.5 s; the ECU and the TCU read together twice a second
        for (i in 0 until 16) {
            val speed = if ((i / 3) % 2 == 0) 90 else 91
            last = w.step(95f, 2200, 2500, speed, t - 100, t).lock
            t += 500
        }
        assertEquals(LockState.SLIPPING, last)
        // a real 3 km/h a second still isn't a steady speed
        val a = LockWatch()
        t = 10_000L
        val seen = ArrayList<LockState>()
        for (i in 0 until 16) { seen += a.step(95f, 2200, 2500, 90 + (i * 3) / 2, t - 100, t).lock; t += 500 }
        assertTrue(seen.toString(), LockState.SLIPPING !in seen)
    }

    // ---- O-09: OBDb's min and max as its own decoder takes them; «no reading» only for a unit's «not available»

    private fun sig(len: Int = 8, sign: Boolean = false, mul: Double = 1.0, add: Double = 0.0, min: Double? = null, max: Double? = null) =
        Obdb.Signal("S", "s", "", 0, len, false, sign, mul, 1.0, add, min, max, null, null, "", false)

    @Test fun obdbValuesOutsideADisplayRangeAreHeldNotLost() {
        // a min and no max: below the min passes as it did (a signed value at −5 with «min 0»)
        assertEquals(-5.0, Obdb.decode(sig(sign = true, min = 0.0), b(0xFB))!!, 1e-9)
        assertEquals(-12.0, Obdb.decode(sig(add = -40.0, min = 0.0), b(28))!!, 1e-9)
        // a max that is a gauge's range: 8500 rpm on «max 8000» is 8000 as OBDb shows it, not «—»
        assertEquals(8000.0, Obdb.decode(sig(len = 16, max = 8000.0), b(0x21, 0x34))!!, 1e-9)
        assertEquals(100.0, Obdb.decode(sig(max = 100.0), b(150))!!, 1e-9)
        // a unit's «not available», all ones (a signed value's sign bit alone), past the range: no reading
        assertNull(Obdb.decode(sig(len = 11, mul = 1.0, max = 300.0), b(0xFF, 0xE0)))
        assertNull(Obdb.decode(sig(sign = true, min = -10.0, max = 10.0), b(0x80)))
        // the same all ones inside the range is a reading (255 on «max 255»)
        assertEquals(255.0, Obdb.decode(sig(max = 255.0), b(0xFF))!!, 1e-9)
    }

    // ---- S-05: a cold A/F sensor's 0 at key-on is no junk

    @Test fun anAfSensorReadingZeroBeforeItWarmsUpIsNotLeftOut() {
        fun caps(vararg bits: Pair<Int, Int>) = ByteArray(48).also { c ->
            bits.forEach { (byte, bit) -> c[byte - 8] = (c[byte - 8].toInt() or (1 shl bit)).toByte() }
        }
        val own = arrayOf(8 to 6, 8 to 0, 9 to 4)
        val raw = EcuInit("A41009", "2F04207006", caps(*own))
        val applied = EcuInit("A41009", "2F04207006", caps(*own, 15 to 5)) // A/F sensor 1, bit 15.5 by hand
        val h = HandBits { }
        val list = intArrayOf(EcuParams.COOLANT, EcuParams.RPM_H, EcuParams.RPM_L, EcuParams.AF_SENSOR)
        h.setup(raw, applied, list, emptyList(), emptyList())
        // key on, engine off: the sensor not heated yet reads 0 (decode gives no λ for it anyway)
        repeat(12) { i -> h.see(intArrayOf(EcuParams.AF_SENSOR), b(0), i * 300L) }
        // started and warm: a real λ 1.00
        h.see(intArrayOf(EcuParams.AF_SENSOR), b(0x80), 10_000L)
        assertFalse(h.hides(EcuParams.AF_SENSOR))
        assertEquals(1f, EcuParams.decode(intArrayOf(EcuParams.AF_SENSOR), b(0x80), 0, h.skipping(emptySet())).lambda!!, 0.001f)
        // a junk byte of 0xFF is still told
        val j = HandBits { }
        j.setup(raw, applied, list, emptyList(), emptyList())
        repeat(10) { i -> j.see(intArrayOf(EcuParams.AF_SENSOR), b(0xFF), i * 300L) }
        assertEquals(HandBits.State.JUNK, j.state(15 to 5))
    }

    // ---- S-05: a parameter listed later is looked at too; the dyno's short list keeps a value still looked at

    @Test fun aParameterListedLaterIsLookedAtAndTheDynoKeepsItsShortList() {
        fun caps(vararg bits: Pair<Int, Int>) = ByteArray(48).also { c ->
            bits.forEach { (byte, bit) -> c[byte - 8] = (c[byte - 8].toInt() or (1 shl bit)).toByte() }
        }
        // the ECU's own: coolant 8.6, rpm 8.0, speed 9.7; the throttle 9.3 by hand
        val own = arrayOf(8 to 6, 8 to 0, 9 to 7)
        val raw = EcuInit("A41009", "2F04207006", caps(*own))
        val applied = EcuInit("A41009", "2F04207006", caps(*own, 9 to 3, 10 to 6))
        val h = HandBits { }
        val list = intArrayOf(EcuParams.COOLANT, EcuParams.RPM_H, EcuParams.RPM_L, EcuParams.SPEED, EcuParams.THROTTLE)
        h.setup(raw, applied, list, emptyList(), emptyList())
        // looked at: its value hidden, but the dyno's short list keeps it (the decode's skip set left the dyno without one)
        assertTrue(h.hides(EcuParams.THROTTLE))
        assertNull(DynoPoll.shortList(list, h.skipping(emptySet()), 10))
        assertNotNull(DynoPoll.shortList(list, h.skippingJunk(emptySet()), 10))
        // found junk: out of the short list as well
        repeat(10) { i -> h.see(intArrayOf(EcuParams.THROTTLE), b(0xFF), i * 300L) }
        assertNull(DynoPoll.shortList(list, h.skippingJunk(emptySet()), 10))
        // the MAF voltage behind bit 10.6, listed once another logger profile is picked while connected
        val mafV = RrParam("P18", RrParam.Kind.STD, 1, "P18", "P18", "", 0x1D, 1, -1, "", "0.00", "", RrExpr.parse("x/50"),
            emptyList(), emptyMap(), capByte = 10, capBit = 6)
        h.extend(listOf(mafV), listOf(mafV))
        assertTrue("P18" in h.hiddenIds())
        repeat(10) { i -> h.see(intArrayOf(0x1D), b(0xFF), 10_000L + i * 300L) }
        assertEquals(HandBits.State.JUNK, h.state(10 to 6))
        // what was found before stays as it was
        assertEquals(HandBits.State.JUNK, h.state(9 to 3))
        h.extend(listOf(mafV), listOf(mafV))
        assertEquals(HandBits.State.JUNK, h.state(10 to 6))
    }
}
