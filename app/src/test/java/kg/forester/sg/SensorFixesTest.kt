package kg.forester.sg

import kg.forester.sg.data.BoxFrame
import kg.forester.sg.data.BoxPresets
import kg.forester.sg.data.BoxSlot
import kg.forester.sg.data.CanProfiles
import kg.forester.sg.data.Derived
import kg.forester.sg.data.SensorBox
import kg.forester.sg.data.TripState
import kg.forester.sg.data.Unread
import kg.forester.sg.service.EngineGuard
import kg.forester.sg.service.Gears
import kg.forester.sg.service.GuardState
import kg.forester.sg.ssm.CanImport
import kg.forester.sg.ssm.DeadValue
import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.RealDashXml
import kg.forester.sg.ssm.SsmP1Defs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The sensor audit's smaller fixes: values that were wrong or junk, each with the case that showed it. */
class SensorFixesTest {
    private fun caps(hex: String) = hex.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    // ---- S-03: the base poll without what the init rules out

    @Test fun theBasePollLeavesOutWhatTheInitRulesOut() {
        // Z259PJUQ's A41009 (hand-set bits applied): the log said «not supported by this ECU, ignored: 24 30 0D FA»
        val init = EcuInit("A41009", "2F04207006", caps("FD FE CB 0C 22 32 FE 3D 00 00 00 61 CE 54 FD BA 00 00 0C 20 00 00 00 00 80 EC 00 00 45 1E 00 80 F0 02 00 00 40 80 00 C0 00 00 00 00 00 00 C0 F3"))
        val base = EcuParams.basePoll(init).toSet()
        for (a in listOf(0x24, 0x30, 0x0D, 0xFA)) assertFalse("%02X".format(a), a in base)
        for (a in listOf(0x08, 0x0E, 0x0F, 0x13, 0x14, 0x22, 0x46, 0x3C)) assertTrue("%02X".format(a), a in base)
        assertEquals(base, (EcuParams.pollAddresses.toSet() - EcuParams.unsupported(init, EcuParams.pollAddresses)))
        // a short init (an old unit) rules out nothing past its bytes
        assertEquals(EcuParams.pollAddresses.size, EcuParams.basePoll(EcuInit("x", "y", caps("FF FF FF FF FF FF FF FF"))).size)
    }

    // ---- S-09: the AVCS byte's junk

    @Test fun avcsJunkIsNoAngle() {
        fun avcs(raw: Int) = EcuParams.decode(intArrayOf(EcuParams.AVCS), byteArrayOf(raw.toByte()), 0).avcsDeg
        assertNull(avcs(0))
        assertNull(avcs(255))
        assertEquals(10f, avcs(60)!!, 0f)
        assertEquals(-20f, avcs(30)!!, 0f)
    }

    // ---- S-04: a value the ECU never fills

    @Test fun aValueThatNeverMovesFromIdleToDrivingIsDead() {
        val d = DeadValue()
        var t = 0L
        // six minutes of 0 % from idle to 3000 rpm
        for (i in 0 until 360) { val rpm = if (i < 60) 800 else 800 + (i - 60) * 8; assertEquals(if (i * 1000L < 300_000L) 0f else null, d.feed(0f, rpm, t)); t += 1000 }
        assertTrue(d.dead)
        // it moves: alive at once
        assertEquals(12f, d.feed(12f, 2000, t)!!, 0f)
        assertFalse(d.dead)
    }

    /** «Генератор» stood at 0 % for five minutes on every car of the logs before it became a dash. */
    @Test fun anAlternatorDutyOfZeroIsNoneUntilItMoves() {
        val d = DeadValue(zeroIsNone = true)
        for (i in 0 until 10) assertNull(d.feed(0f, 800, i * 500L))
        assertFalse(d.seen)
        assertEquals(31f, d.feed(31f, 800, 5000L)!!, 0f)
        assertTrue(d.seen)
        // one that reports: a 0 is a 0 then
        assertEquals(0f, d.feed(0f, 800, 5500L)!!, 0f)
        d.reset()
        assertNull(d.feed(0f, 800, 6000L))
    }

    /** 746T4Z4J answers 150 kPa: the boost goes by the replacement, which is no reading of the ECU's to show or log. */
    @Test fun aBarometerOutOfRangeIsNotShown() {
        val e = EcuSnapshot(mapKpa = 140f, atmKpa = 100f)
        assertEquals(100f, e.baroKpa!!, 0f)
        val standIn = e.copy(atmStandIn = true)
        assertNull(standIn.baroKpa)
        assertEquals(40f, standIn.gaugeKpa!!, 0f)
        assertNull(EngineGuard.rangeSample(standIn, null, TripState(), null, GuardState())["atm"])
        assertEquals(40f, EngineGuard.rangeSample(standIn, null, TripState(), null, GuardState()).getValue("gaugeKpa")!!, 0f)
        // the same two on «Датчики»
        assertNull(Unread.clean("P24", "kPa", 150.0, emptyMap()))
        assertEquals(99.0, Unread.clean("P24", "kPa", 99.0, emptyMap())!!, 0.0)
        Unread.altReported = false
        assertNull(Unread.clean("P46", "%", 0.0, emptyMap()))
        assertEquals(31.0, Unread.clean("P46", "%", 31.0, emptyMap())!!, 0.0)
        Unread.altReported = true
        assertEquals(0.0, Unread.clean("P46", "%", 0.0, emptyMap())!!, 0.0)
        Unread.altReported = false
    }

    @Test fun aSteadyIdleProvesNothing() {
        val d = DeadValue()
        for (i in 0 until 600) d.feed(0f, 800, i * 1000L)
        assertFalse(d.dead)
        // nor does a missing sample
        assertNull(d.feed(null, 3000, 700_000L))
        assertFalse(d.dead)
    }

    // ---- S-06: the 5EAT

    @Test fun aFiveSpeedAutomaticIsNotGuessedWithTheFourSpeedTable() {
        assertTrue(Gears.fiveSpeedAuto("JDM Legacy 3.0R 2004"))
        assertTrue(Gears.fiveSpeedAuto("USDM Legacy GT 2005 AT"))
        assertTrue(Gears.fiveSpeedAuto("USDM Tribeca 2006"))
        assertFalse(Gears.fiveSpeedAuto("JDM Forester XT 2003 AT"))
        assertFalse(Gears.fiveSpeedAuto("USDM Impreza WRX 2004 AT"))
        assertFalse(Gears.fiveSpeedAuto(null))
        val fourth = Gears.EAT4.perKmh[3]
        assertNull(Gears.estimate((fourth * 100).toInt(), 100, automatic = true, car = "JDM Legacy 3.0R 2004"))
        assertEquals(4, Gears.estimate((fourth * 100).toInt(), 100, automatic = true, car = "JDM Forester XT 2003 AT"))
    }

    @Test fun theGearGaugeTopFollowsTheBox() {
        Gears.car = "test car A"
        assertEquals(4, Gears.topSeen)
        Gears.sawGear(3); Gears.sawGear(null)
        assertEquals(4, Gears.topSeen)
        Gears.sawGear(5)
        assertEquals(5, Gears.topSeen)
        Gears.sawGear(9) // junk
        assertEquals(5, Gears.topSeen)
        Gears.car = "test car B"
        assertEquals(4, Gears.topSeen)
        Gears.car = null
    }

    // ---- C-01..C-05, C-14: SSM1

    private val ssm1 = SsmP1Defs.Base(File("src/main/assets/ssm1_engine.json").readText())

    @Test fun theStiVersionTwoHasNoWastegateFromItsSwitchByte() {
        val m = ssm1.find("744014")!!
        assertNull(m.rom.mbs["MB_WGC"])
        // its A/F correction is shown, but under a key of its own: the ini says it never changes
        assertNull(m.rom.mbs["MB_ALPHA_R"])
        assertEquals(0x1055, m.rom.mbs["MB_ALPHAU"])
        val snap = SsmP1Defs.snapshot(mapOf("MB_ALPHAU" to 5.0, "MB_EREV" to 800.0), 0)
        assertNull(snap.afCorrPct)
        assertNull(snap.wastegatePct)
    }

    @Test fun aNonLinearAdvanceIsNoDegrees() {
        // 0x1323 is FreeSSM's MB_ADVS_NONLINEAR (no formula): the 1992-94 Legacy NA ini entries read it as degrees
        val m = ssm1.find("7232A5")!!
        assertNull(m.rom.mbs["MB_ADVS"])
        assertEquals(0x1323, m.rom.mbs["MB_ADVSRAW"])
        assertNull(SsmP1Defs.snapshot(mapOf("MB_ADVSRAW" to 40.0), 0).timingDeg)
    }

    @Test fun anSvxTrimIsTheMeanOfItsBanks() {
        val s = SsmP1Defs.snapshot(mapOf("MB_ALPHA_R_SVX" to 6.0, "MB_ALPHA_L_SVX" to -2.0), 0)
        assertEquals(2f, s.afCorrPct!!, 1e-6f)
    }

    // ---- C-06, C-13: CAN

    @Test fun aWidebandWarmingUpSendsNoMixture() {
        val p = CanProfiles.byKey("aem_x")!!
        val db = CanImport.parse(File("src/main/assets/can_profiles/${p.asset}").readText())
        val c = CanProfiles.channel(db, p.picks.first { it.signal == "Lambda" && it.afr }, "C1")!!
        fun frame(valid: Boolean) = byteArrayOf(0x27, 0x10, 0, 0, 140.toByte(), 0, if (valid) 0x80.toByte() else 0, 0)
        assertEquals(14.7, c.decode(frame(true))!!, 1e-9)
        assertNull(c.decode(frame(false)))
        val r = CanProfiles.byKey("rusefi_wbo")!!
        val rdb = CanImport.parse(File("src/main/assets/can_profiles/${r.asset}").readText())
        val rc = CanProfiles.channel(rdb, r.picks.first { it.signal == "Lambda" && !it.afr }, "C1")!!
        assertEquals(0.85, rc.decode(byteArrayOf(0xA0.toByte(), 1, 0x34, 0x21, 0, 0, 0, 0))!!, 1e-9)
        assertNull(rc.decode(byteArrayOf(0xA0.toByte(), 0, 0x34, 0x21, 0, 0, 0, 0)))
    }

    @Test fun theHaltechBrakePedalIsReadAsTheBrakePedal() {
        val xml = File("src/main/assets/can_profiles/haltech_v3_can.xml").readText()
        assertFalse(xml.contains("tragetId"))
        val db = RealDashXml.parse(xml)
        // by RealDash's input 230, not by the comment's «brake pedal» a misspelt attribute fell back to
        assertTrue(db.messages.flatMap { it.signals }.any { it.name == "Brake pedal" })
    }

    // ---- B-01, B-04, B-06: SensorBox

    @Test fun aWidebandOutsideItsWindowReadsNothing() {
        BoxPresets.loadText(File("../hardware/sensorbox/sensors-catalog.json").readText())
        val s = BoxSlot.of("A0", BoxPresets.of("afr_aem_x")!!)
        fun at(volts: Float) = SensorBox.read(s, BoxFrame(0, 5000, mapOf("A0" to volts / 5f * 1023f), null, 0, null))
        assertNotNull(at(2.0f).value)
        // the AEM's 0.5–4.5 V: under it the controller warms up or reports an error
        assertNull(at(0.2f).value)
        assertEquals(SensorBox.VOLT_OUT, at(0.2f).problem)
        assertNull(at(4.8f).value)
    }

    @Test fun theDividerIsTakenOutOfAResistance() {
        assertEquals(10_000f, SensorBox.unloaded(10_000f, false), 0f)
        // 10 kΩ beside 250 kΩ reads 9615 Ω: the sensor's own is 10 kΩ again
        assertEquals(10_000f, SensorBox.unloaded(1f / (1f / 10_000f + 1f / 250_000f), true), 1f)
        assertEquals(300_000f, SensorBox.unloaded(300_000f, true), 0f)
    }

    @Test fun anAbsoluteUnitIsTold() {
        assertTrue(Derived.isAbsolute("бар абс"))
        assertTrue(Derived.isAbsolute("kPa (abs)"))
        assertTrue(Derived.isAbsolute("psia"))
        assertFalse(Derived.isAbsolute("бар"))
        assertFalse(Derived.isAbsolute("psi"))
        assertEquals(2.5f, Derived.bar(250f, "кПа абс"), 1e-6f)
        assertEquals(1f, Derived.bar(14.5038f, "psia"), 1e-3f)
    }
}
