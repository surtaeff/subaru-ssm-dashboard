package kg.forester.sg

import kg.forester.sg.data.I18n
import kg.forester.sg.data.tr
import kg.forester.sg.service.Alerts
import kg.forester.sg.service.Analyzer
import kg.forester.sg.service.CoolLimits
import kg.forester.sg.service.IdleRef
import kg.forester.sg.service.LeanBoost
import kg.forester.sg.service.MemoryRuleStore
import kg.forester.sg.service.RuleInput
import kg.forester.sg.service.StreamCare
import kg.forester.sg.service.StreamPlan
import kg.forester.sg.service.TcuCalm
import kg.forester.sg.service.leanBoostText
import kg.forester.sg.service.readAgoMin
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.EngineInfo
import kg.forester.sg.ssm.EngineProfiles
import kg.forester.sg.ssm.StuckAngle
import kg.forester.sg.ssm.TcuSnapshot
import kg.forester.sg.ui.DtcRepo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The findings of the beta28 audit of the warnings: each false alarm gone, each true danger still raised. */
class Beta28RulesTest {
    /** Half-second samples with the time of day and the clock that never leaps apart. */
    private class Run(val store: MemoryRuleStore = MemoryRuleStore()) {
        val said = ArrayList<Triple<String, Alerts.Level, String>>()
        val a = Analyzer(store, { id, text, level, _ -> said += Triple(id, level, text) }) { }
        var wall = 1_000_000_000L
        var mono = 500_000L

        fun feed(seconds: Int, input: (EcuSnapshot) -> RuleInput) {
            repeat(seconds * 2) { feedOne(input) }
        }

        fun feedOne(input: (EcuSnapshot) -> RuleInput) { wall += 500; mono += 500; a.process(input(EcuSnapshot(timeMs = wall)).copy(now = wall, mono = mono)) }

        fun ids() = said.map { it.first }.toSet()
        fun levels(id: String) = said.filter { it.first == id }.map { it.second }.toSet()
        fun text(id: String) = said.last { it.first == id }.third
    }

    /** A healthy warm car cruising at 80 km/h. */
    private fun EcuSnapshot.cruise(c: Int = 90) = copy(
        coolantC = c, rpm = 2500, speedKmh = 80, timingDeg = 35f, intakeC = 25, mafGs = 18f, throttlePct = 15f, batteryV = 14.1f,
        injPwMs = 3.2f, atmKpa = 95f, mapKpa = 55f, afCorrPct = if ((timeMs / 500) % 2 == 0L) 1.5f else -1.2f, afLearnPct = 2.3f, lambda = 1f,
    )

    private fun EcuSnapshot.standing(c: Int = 90) = cruise(c).copy(rpm = 720, speedKmh = 0, throttlePct = 0f, mafGs = 2.6f, mapKpa = 33f)

    private val turbo20 = EngineProfiles.of(EngineInfo("EJ20", true, "EJ205", "ЭБУ"))
    private fun warmUp(r: Run) = r.feed(6 * 60) { RuleInput(it.cruise(), turbo = true, profile = turbo20) }

    // ---- 10: durations by the clock that never leaps

    /** Set back an hour 20 min into a drive: overheating was silent for 41 min. */
    @Test fun aClockSetBackDoesNotSilenceOverheating() {
        val r = Run()
        r.feed(20 * 60) { RuleInput(it.cruise()) }
        r.wall -= 3600_000L
        r.feed(2) { RuleInput(it.cruise(112)) }
        assertEquals(setOf(Alerts.Level.DANGER), r.levels("hot"))
    }

    /** NTKFT86J starts at 01-01 and gets its date a minute later: the pause of a hot restart was over at once. */
    @Test fun aClockSetForwardIsNeitherALongRunNorANewDrive() {
        val r = Run()
        r.feed(40) { RuleInput(it.standing(106)) }
        r.wall += 330L * 24 * 3600_000L
        r.feed(20) { RuleInput(it.standing(106)) }
        assertFalse(r.ids().contains("hot"))
        // and past the ninety seconds it does speak
        r.feed(60) { RuleInput(it.standing(106)) }
        assertTrue(r.ids().contains("hot"))
        near("the date of the last run is the new one", r.wall, r.store.lastRunMs, 60_000L)
    }

    /** The battery off resets the ECU and the unit's clock together: the reset must not be «a year old» a minute later. */
    @Test fun aResetBeforeTheClockIsSetIsStillAReset() {
        val r = Run(MemoryRuleStore().apply { lastIam = 1f; lastAfLearn = -3.1f })
        r.feed(60) { RuleInput(it.cruise().copy(afLearnPct = 0f), turbo = true, iam = 0.5f, fbkc = 0f, flkc = 0f) }
        r.wall += 330L * 24 * 3600_000L
        r.feed(10 * 60) { RuleInput(it.cruise().copy(afLearnPct = 0f), turbo = true, iam = 0.5f, fbkc = 0f, flkc = 0f) }
        assertTrue(r.store.iamResetMs > 330L * 24 * 3600_000L)
        assertFalse(r.ids().contains("iam"))
    }

    // ---- 3: lean under boost

    private fun EcuSnapshot.pull(lambda: Float) = cruise().copy(rpm = 4500, speedKmh = 110, throttlePct = 100f, mapKpa = 195f, mafGs = 160f, injPwMs = 11f, lambda = lambda, afCorrPct = 0f)

    private fun lean(lambda: Float, more: RuleInput.() -> RuleInput = { this }): Run {
        val r = Run()
        r.feed(4) { RuleInput(it.pull(lambda), turbo = true).more() }
        return r
    }

    @Test fun aTurboSubaruLeanUnderBoostIsStillADanger() {
        assertEquals(setOf(Alerts.Level.DANGER), lean(0.90f).levels("leanBoost"))
        assertEquals("the ECU asks for 11.0 and gets 13.3", setOf(Alerts.Level.DANGER), lean(13.3f / 14.7f) { copy(targetAfr = 11f) }.levels("leanBoost"))
        assertEquals("λ 1 on boost, whatever is asked for", setOf(Alerts.Level.DANGER), lean(1f) { copy(targetAfr = 14.7f) }.levels("leanBoost"))
        assertEquals("on gas as well", setOf(Alerts.Level.DANGER), lean(0.92f) { copy(lpg = true) }.levels("leanBoost"))
        assertFalse(lean(0.80f).ids().contains("leanBoost"))
    }

    @Test fun aDieselUnderBoostIsNotLean() {
        val r = lean(1.3f) { copy(diesel = true, fuelPumpPct = 100f) }
        assertFalse(r.ids().contains("leanBoost"))
        assertFalse(r.ids().contains("fuelPump"))
    }

    @Test fun whatTheEcuItselfAsksForIsOnlyAWarning() {
        val r = lean(13.0f / 14.7f) { copy(targetAfr = 12.8f) }
        assertEquals(setOf(Alerts.Level.WARN), r.levels("leanBoost"))
        assertTrue(r.text("leanBoost"), "ЭБУ просит" in r.text("leanBoost"))
        // a wrong address is no target
        assertEquals(LeanBoost.DANGER, LeanBoost.judge(0.9f, LeanBoost.target(2f), other = false))
    }

    @Test fun anotherMakeAtLambdaOneIsOnlyRemarked() {
        assertEquals(setOf(Alerts.Level.INFO), lean(1f) { copy(other = true) }.levels("leanBoost"))
        assertEquals(setOf(Alerts.Level.DANGER), lean(1.12f) { copy(other = true) }.levels("leanBoost"))
        assertFalse("Subaru" in lean(1.12f) { copy(other = true) }.text("leanBoost"))
    }

    @Test fun onGasTheTextNamesTheGasParts() {
        val t = lean(0.92f) { copy(lpg = true) }.text("leanBoost")
        assertTrue(t, "редуктор" in t && "в пересчёте на бензин" in t && "фильтр, насос" !in t)
    }

    /** The injectors shut: a lifted foot or a limiter reads lean, and is not. */
    @Test fun aFuelCutIsNotALeanMixture() {
        val r = Run()
        r.feed(4) { RuleInput(it.pull(1.6f).copy(injPwMs = 0f), turbo = true) }
        assertFalse(r.ids().contains("leanBoost"))
    }

    // ---- 4: the oil of the gearbox on a ROM whose stream every read breaks

    /** The oil when each word came: [oil] by the second, reads by EcuService's own order; and how many reads it took. */
    private class Heat(val warnC: Int?, val redC: Int?, val redS: Int?, val reads: Int)

    private fun heat(fragile: Boolean, seconds: Int = 1500, graphs: Boolean = false, oil: (Int) -> Int): Heat {
        val r = Run()
        val calm = TcuCalm()
        var last = Long.MIN_VALUE / 2
        var got: TcuSnapshot? = null
        var warn: Int? = null; var red: Int? = null; var redS: Int? = null; var reads = 0
        for (i in 0 until seconds * 2) {
            val s = i / 2
            r.feedOne { e -> RuleInput(e.cruise(), tRead = got, automatic = true) }
            calm.sample(2500, 80, r.mono)
            if (warn == null && "atfWarm" in r.ids()) warn = oil(s)
            if (red == null && "atfHot" in r.ids()) { red = oil(s); redS = s }
            val live = EcuSnapshot(rpm = 2500, speedKmh = 80)
            if (StreamPlan.tcuInStream(r.mono, last, 3000L, fragile, manual = false, graphs = graphs,
                    calm = StreamPlan.tcuCanWait(false, got?.atfC, false, 80, calm.climbing()), atfGapMs = calm.atfGapMs()) &&
                calm.due(r.mono, r.mono - last, false, got, live)) {
                got = TcuSnapshot(timeMs = r.wall, atfC = oil(s), gear = 4, range = "D")
                reads++; last = r.mono; calm.read(r.mono, got)
            }
        }
        return Heat(warn, red, redS, reads)
    }

    @Test fun oilHeatingFastIsToldBeforeItIsRuined() {
        // towing: 80° and 4 °C a minute more; up to beta27 the first word on A41009 came at 133° (141° with the graphs)
        val climb = { s: Int -> 80 + s * 4 / 60 }
        for (graphs in listOf(false, true)) {
            val h = heat(fragile = true, graphs = graphs, oil = climb)
            assertNotNull(h.redC)
            assertTrue("red at ${h.redC}", h.redC!! <= 125)
            assertTrue("yellow at ${h.warnC}", h.warnC!! <= 116)
        }
    }

    @Test fun coolOilCostsAFragileStreamNoMoreThanBefore() {
        assertTrue(heat(fragile = true) { 82 }.reads <= 4) // the first, one at three minutes for its slope, then every ten
        assertNull(StreamCare.atfGapMs(88, 87, 180_000L))
        assertEquals(StreamCare.ATF_WARM_MS, StreamCare.atfGapMs(93, 93, 180_000L))
        assertEquals("steady at 101: no closer than from 90", StreamCare.ATF_WARM_MS, StreamCare.atfGapMs(101, 101, 120_000L))
        assertEquals(StreamCare.ATF_HOT_MS, StreamCare.atfGapMs(101, 97, 120_000L))
        assertEquals("a fast climb", StreamCare.ATF_HOT_MS, StreamCare.atfGapMs(92, 80, 180_000L))
        assertEquals("on an ordinary ROM nothing changes", 3000L, StreamCare.tcuGapMs(3000L, fragile = false, atfGapMs = StreamCare.ATF_HOT_MS))
        assertEquals(60_000L, StreamCare.tcuGapMs(3000L, fragile = true, pauseMs = 2000L, graphs = true, calm = true, atfGapMs = StreamCare.ATF_HOT_MS))
        assertEquals("its own setting is the floor", 90_000L, StreamCare.tcuGapMs(90_000L, fragile = true, atfGapMs = StreamCare.ATF_HOT_MS))
    }

    /** One garbled byte: read again ten seconds later, and nothing is said. */
    @Test fun oneGarbledOilReadingIsNoOverheating() {
        for (junk in listOf(126, 140, 205)) {
            var given = false
            val h = heat(fragile = true) { s -> if (s >= 700 && !given) { given = true; junk } else 95 }
            assertNull("$junk", h.redC)
        }
        // and on a ROM read every few seconds
        var n = 0
        val r = Run()
        r.feed(120) { n++; RuleInput(it.cruise(), TcuSnapshot(timeMs = it.timeMs, atfC = if (n == 100) 205 else 90, gear = 4, range = "D")) }
        assertFalse(r.ids().contains("atfHot"))
    }

    /** The first reading of a gearbox already boiling: the next one, ten seconds later, says it. */
    @Test fun oilHotAtTheFirstReadingIsToldAtTheSecond() {
        val h = heat(fragile = true, seconds = 60) { 131 }
        assertTrue("${h.redS}", h.redS!! <= 15)
        assertTrue("one restart in ten falls silent: not every ten seconds", h.reads <= 3)
    }

    /** A41009 comes back 2.6 s after the read, and a reading was handed to the rules for 2.5 s: none ever got there. */
    @Test fun aReadingOlderThanTheStreamsPauseIsStillJudged() {
        val r = Run()
        r.feed(10) { RuleInput(it.cruise(), t = null, tRead = TcuSnapshot(timeMs = 999L, atfC = 118)) }
        r.feed(120) { RuleInput(it.cruise(), t = null, tRead = TcuSnapshot(timeMs = 1000L, atfC = 119)) }
        assertFalse("one reading, handed over 240 times, is one reading", r.ids().contains("atfWarm"))
        r.feed(1) { RuleInput(it.cruise(), t = null, tRead = TcuSnapshot(timeMs = 1001L, atfC = 121)) }
        assertEquals(setOf(Alerts.Level.DANGER), r.levels("atfHot"))
    }

    // ---- 11 and 14: the converter's slip and third gear held, by readings far apart

    /** [every] seconds a reading, handed over for 2.5 s as the guard does; [box] and the speed by the second. */
    private fun gearbox(r: Run, seconds: Int, every: Int, kmh: (Int) -> Int, box: (Int) -> TcuSnapshot) {
        var got: TcuSnapshot? = null
        for (i in 0 until seconds * 2) {
            if (i % (every * 2) == 0) got = box(i / 2).copy(timeMs = r.wall)
            r.feedOne { e ->
                RuleInput(e.cruise().copy(speedKmh = kmh(i / 2)), t = got?.takeIf { e.timeMs - it.timeMs <= 2500L }, tRead = got, automatic = true)
            }
        }
    }

    @Test fun aSlippingConverterIsToldWhenReadEveryEightSecondsOrMore() {
        for (every in listOf(1, 5, 8, 45)) {
            val r = Run()
            gearbox(r, 200, every, { 90 }) { TcuSnapshot(atfC = 70, gear = 4, lockUpPct = 95f, turbineRpm = 2380, range = "D") }
            assertTrue("every $every s", r.ids().contains("lockSlipF"))
        }
        // one bad reading among good ones, or two: a tip-in, not a worn clutch
        val r = Run()
        gearbox(r, 300, 8, { 90 }) { s -> TcuSnapshot(atfC = 70, gear = 4, lockUpPct = 95f, turbineRpm = if (s / 8 % 3 != 2) 2380 else 2480, range = "D") }
        assertFalse(r.ids().contains("lockSlipF"))
    }

    @Test fun twoOrdinaryMomentsInThirdAreNoFailsafe() {
        // read every three minutes: in 3rd at 8 km/h rolling up to a light, in 3rd at 85 on a hill
        val r = Run()
        gearbox(r, 900, 180, { s -> if (s < 170) 8 else 85 }) { s -> TcuSnapshot(atfC = 70, gear = if (s < 400) 3 else 4, range = "D") }
        assertFalse(r.ids().contains("limp"))
        // the real one: 3rd at every reading, also standing at a light
        val held = Run()
        gearbox(held, 900, 180, { s -> if (s / 180 == 1) 0 else 85 }) { TcuSnapshot(atfC = 70, gear = 3, range = "D") }
        assertEquals(setOf(Alerts.Level.DANGER), held.levels("limp"))
        // and read often: known within a minute
        val soon = Run()
        gearbox(soon, 60, 3, { s -> minOf(90, s * 2) }) { TcuSnapshot(atfC = 70, gear = 3, range = "D") }
        assertTrue(soon.ids().contains("limp"))
    }

    // ---- 9: the coolant of another make

    /** [drives] of 25 minutes each at [c] on the move, a night between them. */
    private fun otherMake(c: Int, drives: Int): Run {
        val r = Run()
        repeat(drives) {
            r.feed(25 * 60) { RuleInput(it.cruise(c), other = true) }
            r.wall += 8 * 3600_000L; r.mono += 8 * 3600_000L
        }
        return r
    }

    private fun Run.at(c: Int, seconds: Int = 120, other: Boolean = true): Run {
        said.clear()
        feed(seconds) { RuleInput(it.cruise(c), other = other) }
        return this
    }

    @Test fun aMapThermostatAt104IsNotOverheating() {
        // the first drive, its usual not known yet: nothing red
        assertFalse(otherMake(104, 1).ids().contains("hot"))
        val r = otherMake(104, 3)
        assertEquals(104f, r.store.coolantUsual, 1f)
        assertTrue(r.at(107).said.toString(), r.said.isEmpty())
        assertEquals(setOf(Alerts.Level.DANGER), r.at(115).levels("hot"))
    }

    @Test fun anotherMakeThatReallyOverheatsIsStillRed() {
        // not known yet: from 115, and a warning from 105
        val new = Run()
        new.feed(3 * 60) { RuleInput(it.cruise(108), other = true) }
        assertEquals(setOf(Alerts.Level.WARN), new.levels("warm102"))
        assertEquals(setOf(Alerts.Level.DANGER), new.at(116).levels("hot"))
        // one that keeps 90 has an EJ's limits
        val cool = otherMake(90, 2)
        assertEquals(setOf(Alerts.Level.DANGER), cool.at(106).levels("hot"))
        // overheating on every drive doesn't make it usual
        assertEquals("one drive at 130 moves 90 by a fifth of the way to 107", 93.4f, CoolLimits.learn(90f, 9, 130f), 0.01f)
        assertTrue(CoolLimits.other(130f, 9).red <= CoolLimits.RED_MAX)
    }

    /** The ECU went dark at the key, no sample of a stopped engine: the last drive's running time is not this one's. */
    @Test fun heatSoakAfterAHotRestartIsNotOverheating() {
        val r = Run()
        warmUp(r)
        r.wall += 12 * 60_000L; r.mono += 12 * 60_000L
        assertFalse(r.at(106, 60, other = false).ids().contains("hot"))
        // still so after the minute and a half: that is no heat soak
        assertTrue(r.at(106, 60, other = false).ids().contains("hot"))
    }

    @Test fun aSubaruKeepsItsLimits() {
        val r = Run()
        warmUp(r)
        assertEquals(setOf(Alerts.Level.DANGER), r.at(105, 5, other = false).levels("hot"))
        val speed = Run()
        warmUp(speed)
        assertFalse("100 on the road is the fans' point", speed.at(100, 180, other = false).ids().contains("hotSpeed"))
        assertTrue(speed.at(101, 30, other = false).ids().contains("hotSpeed"))
        // one garbled byte
        val junk = Run()
        warmUp(junk)
        junk.feedOne { RuleInput(it.cruise(215)) }
        junk.feed(10) { RuleInput(it.cruise(90)) }
        assertFalse(junk.ids().contains("hot"))
    }

    /** The link opened to an engine already at 112: ninety seconds of silence. */
    @Test fun anEngineFoundOverheatingOnTheMoveIsToldAtOnce() {
        val r = Run()
        r.feed(3) { RuleInput(it.cruise(112)) }
        assertEquals(setOf(Alerts.Level.DANGER), r.levels("hot"))
        // standing after a stop it is heat soak for a while
        val soak = Run()
        soak.feed(60) { RuleInput(it.standing(111)) }
        assertFalse(soak.ids().contains("hot"))
    }

    // ---- 8: the cam angle

    @Test fun aJunkCamAngleIsNoAngle() {
        val a = StuckAngle()
        // the byte stands at 45° with the engine stopped and stays there running
        assertNull(a.feed(45f, 0))
        assertNull(a.feed(45f, 800))
        assertNull(a.feed(46f, 2500))
        // it moves after all: a real one from there on
        assertEquals(20f, a.feed(20f, 2600))
        assertEquals(45f, a.feed(45f, 3000))
        // a healthy one rests near 0 with the engine off, and nothing is hidden where it wasn't seen off
        val b = StuckAngle()
        assertEquals(2f, b.feed(2f, 0))
        assertEquals(24f, b.feed(24f, 2500))
        assertEquals(24f, StuckAngle().feed(24f, 800))
        // out of any phaser's travel: F87H4RUJ's 68–70°
        assertNull(kg.forester.sg.ssm.EcuParams.decode(intArrayOf(kg.forester.sg.ssm.EcuParams.AVCS), byteArrayOf(119), 0L, emptySet()).avcsDeg)
        assertEquals(51f, kg.forester.sg.ssm.EcuParams.decode(intArrayOf(kg.forester.sg.ssm.EcuParams.AVCS), byteArrayOf(101), 0L, emptySet()).avcsDeg)
    }

    @Test fun theIdleCamAngleGoesByTheEnginesOwnTable() {
        assertEquals(-2f..10f, IdleRef.avcs(EngineInfo("EJ25", true, "EJ257", "ЭБУ")))
        assertEquals(-5f..5f, IdleRef.avcs(EngineInfo("EJ20", true, "EJ205", "ЭБУ")))
        assertEquals(-10f..10f, IdleRef.avcs(null))
        fun idleAt(deg: Float, own: ClosedFloatingPointRange<Float>): Run {
            val r = Run()
            r.feed(6 * 60) { RuleInput(it.cruise()) }
            r.feed(60) { RuleInput(it.standing().copy(avcsDeg = deg), avcsIdle = own) }
            return r
        }
        assertFalse("an EJ257 rests at about 5", idleAt(7f, -2f..10f).ids().contains("avcsIdle"))
        assertTrue("a phaser that stays out", idleAt(22f, -2f..10f).ids().contains("avcsIdle"))
        assertTrue(idleAt(7f, -5f..5f).ids().contains("avcsIdle"))
    }

    // ---- 7: the barometer

    @Test fun anImpossibleBarometerIsToldThoughAStandInTookItsPlace() {
        val r = Run()
        r.feed(4) { RuleInput(it.cruise(), atmRawKpa = 150f) }
        assertFalse(r.ids().contains("atm"))
        r.feed(4) { RuleInput(it.cruise(), atmRawKpa = 150f) }
        assertTrue(r.text("atm"), "150 кПа" in r.text("atm"))
        val pass = Run()
        pass.feed(60) { RuleInput(it.cruise().copy(atmKpa = 57f), atmRawKpa = 57f) }
        assertFalse(pass.ids().contains("atm"))
    }

    // ---- 6: a mixture learning that stops early

    /** [seconds] in closed loop with the correction swinging about [corr] and the learning at [learn], after a warm-up. */
    private fun trims(rom: String?, corr: Float, learn: Float, standing: Boolean, seconds: Int = 130): Run {
        val r = Run()
        fun e(s: EcuSnapshot) = (if (standing) s.standing() else s.cruise()).copy(afCorrPct = corr + if ((s.timeMs / 500) % 2 == 0L) 0.8f else -0.8f, afLearnPct = learn)
        warmUp(r)
        r.said.clear()
        r.feed(seconds) { RuleInput(e(it), turbo = true, profile = turbo20, romId = rom) }
        return r
    }

    @Test fun anA41009StandingWarmIsNotRich() {
        // Z259PJUQ: 61 s at idle, −19.4 % in all, the learning at its floor of −11.72
        assertFalse(trims("2F04207006", -7.7f, -11.72f, standing = true).ids().contains("rich"))
        assertEquals("another ROM: as before", setOf(Alerts.Level.WARN), trims("2F04505406", -7.7f, -11.72f, standing = true).levels("rich"))
    }

    @Test fun anA41009ReallyRichStillSpeaks() {
        val r = trims("2F04207006", -5.6f, -11.72f, standing = false)
        assertEquals(setOf(Alerts.Level.WARN), r.levels("rich"))
        assertTrue(r.text("rich"), "на пределе этой прошивки (−11" in r.text("rich"))
        assertEquals("red as ever, standing too", setOf(Alerts.Level.DANGER), trims("2F04207006", -15f, -11.72f, standing = true).levels("rich"))
        // and lean, NBRM9WKE's +19.5 %
        assertEquals(setOf(Alerts.Level.WARN), trims("2F04207006", 5f, 14.5f, standing = false).levels("lean"))
    }

    @Test fun anOldGearboxReadingHasItsAge() {
        assertEquals(null, readAgoMin(1_000_000L, 1_050_000L))
        assertEquals(3, readAgoMin(1_000_000L, 1_190_000L))
        assertEquals("never read", null, readAgoMin(0L, 1_000_000L))
        assertEquals("the clock was put back", null, readAgoMin(1_000_000L, 400_000L))
    }

    // ---- the English of what is new

    @Test fun theNewWarningsReadAsEnglish() {
        val said = listOf(
            leanBoostText(14.7f, null, LeanBoost.NOTE, other = true), leanBoostText(12.9f, 12.8f, LeanBoost.WARN), leanBoostText(13.3f, 11f),
            leanBoostText(13.3f, null, lpg = true), leanBoostText(16.1f, null, other = true),
            trims("2F04207006", -5.6f, -11.72f, standing = false).text("rich"), trims(null, -15f, -11.72f, standing = false).text("rich"),
            "На ходу ОЖ 102°, это больше обычного. Снизьте нагрузку, на остывшем моторе проверьте уровень антифриза",
            "После долгой стоянки антифриз -4°, а воздух 15°. Если машина не стояла на солнце, один из датчиков врёт, и от этого хуже пуск и расход",
            "Пропуски зажигания сразу в нескольких цилиндрах (1, 3). Так бывает от общей причины: бедная смесь (подсос воздуха, давление топлива), плохой бензин, старые свечи",
            DtcRepo.partStatus(0), DtcRepo.partStatus(2),
            "Далее", "Продолжить", "Не для этой машины", "Не удалось скачать", "код 4", "2 Мбит", "500 кбит",
            "На холостых мотор берёт много воздуха для этих оборотов: 6.1 г/с на 710 об/мин, для 2.0 л обычно около 3.1. С другим корпусом датчика на впуске (отмечен в доработках) так и бывает: перекалибруйте ДМРВ в прошивке. Кондиционер и обогревы тоже добавляют",
            "На холостых мотор берёт много воздуха для этих оборотов: 6.1 г/с на 710 об/мин, для 2.0 л обычно около 3.1. Если смесь при этом в норме, датчик расхода воздуха завышает: проверьте его, трубку и калибровку в прошивке. Кондиционер и обогревы тоже добавляют",
            "На холостых датчик видит мало воздуха: 1.6 г/с на 710 об/мин, для 2.0 л обычно около 3.1. С другим корпусом датчика на впуске (отмечен в доработках) перекалибруйте ДМРВ в прошивке. Иначе ищите подсос воздуха после датчика или грязный датчик",
            "На холостых датчик видит мало воздуха: 1.6 г/с на 710 об/мин, для 2.0 л обычно около 3.1. Так бывает при подсосе воздуха после датчика расхода или когда сам датчик грязный",
            "После сброса ЭБУ заново подбирает угол зажигания, IAM сейчас 0.50. Это нормально. Сброс случается, когда снимают клемму аккумулятора или стирают ошибки. Первые 50–100 км поездите спокойно, без полного газа на холодном моторе",
        )
        I18n.install(java.io.File("src/main/assets/i18n/en.tsv").readLines())
        I18n.english = true
        try {
            for (t in said) tr(t).let { en -> assertFalse(en, en.any { it in 'А'..'я' }) }
        } finally {
            I18n.english = false
            I18n.install(emptyList())
        }
    }

    private fun near(why: String, a: Long, b: Long, within: Long) = assertTrue("$why: $a, $b", kotlin.math.abs(a - b) <= within)
}
