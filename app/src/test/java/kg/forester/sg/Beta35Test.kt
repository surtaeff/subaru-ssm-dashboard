package kg.forester.sg

import kg.forester.sg.data.CarMods
import kg.forester.sg.data.FloatCfg
import kg.forester.sg.data.FloatList
import kg.forester.sg.data.IdleOwn
import kg.forester.sg.data.LogRole
import kg.forester.sg.data.Pace
import kg.forester.sg.data.PollPace
import kg.forester.sg.data.PollRate
import kg.forester.sg.data.PollRates
import kg.forester.sg.data.RearWb
import kg.forester.sg.data.Repo
import kg.forester.sg.data.TripRanges
import kg.forester.sg.service.EngineGuard
import kg.forester.sg.service.IdleRef
import kg.forester.sg.service.LogColumns
import kg.forester.sg.service.Peaks
import kg.forester.sg.service.SlowPoll
import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.EngineInfo
import kg.forester.sg.ui.Metrics
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The six wishes of Alexander (WRX STI EJ257, not stock, fast poll off because of the DCCD lamp), 2026-12-28. */
class Beta35Test {
    private val sti = EngineInfo("EJ25", true, "EJ257", "ROM")

    @After fun clean() {
        Repo.tripRange.value = emptyMap(); Repo.tableRange.value = emptyMap(); Repo.peaks.value = Peaks()
        IdleOwn.chosen.value = emptyMap()
    }

    // ---- 1. one button for the lowest and highest of all the cards

    @Test fun oneButtonForgetsEveryCardsMinAndMax() {
        Repo.tripRange.value = mapOf("coolant" to (20f to 97f), "boost" to (0f to 1.4f))
        Repo.tableRange.value = mapOf("afrTarget@" to (11f to 14.7f))
        Repo.peaks.value = Peaks(boostBar = 1.4f, rpm = 6800)
        assertTrue(TripRanges.any())
        TripRanges.reset()
        assertEquals(emptyMap<String, Any>(), Repo.tripRange.value)
        assertEquals(emptyMap<String, Any>(), Repo.tableRange.value)
        assertNull(Repo.peaks.value.boostBar)
        assertFalse(TripRanges.any())
    }

    /** Pressed by accident: «Вернуть» gives the old ones back, with what came since in them. */
    @Test fun theResetIsTakenBackWithWhatCameSince() {
        Repo.tripRange.value = mapOf("coolant" to (20f to 97f), "boost" to (0f to 1.4f))
        Repo.tableRange.value = mapOf("x@" to (1f to 2f))
        Repo.peaks.value = Peaks(boostBar = 1.4f, rpm = 3000, knockDeg = -1f)
        val was = TripRanges.reset()
        Repo.tripRange.value = mapOf("coolant" to (90f to 99f), "rpm" to (700f to 900f))
        Repo.peaks.value = Peaks(boostBar = 0.2f, rpm = 5000, knockDeg = -2f)
        TripRanges.back(was)
        assertEquals(mapOf("coolant" to (20f to 99f), "boost" to (0f to 1.4f), "rpm" to (700f to 900f)), Repo.tripRange.value)
        assertEquals(mapOf("x@" to (1f to 2f)), Repo.tableRange.value)
        assertEquals(1.4f, Repo.peaks.value.boostBar)
        assertEquals(5000, Repo.peaks.value.rpm)
        assertEquals(-2f, Repo.peaks.value.knockDeg)
    }

    // ---- 2. the driver's own «правильные» values of the idle table

    @Test fun ownNormsAreKeptByTheEngine() {
        val m = mapOf(IdleOwn.key("EJ257", "timing") to (18f to 24.5f), IdleOwn.key("EJ25T", "avcs") to (-5f to 0f))
        assertEquals(m, IdleOwn.parse(IdleOwn.format(m)))
        assertEquals(emptyMap<String, Any>(), IdleOwn.parse("junk;EJ257/timing=5;/=1:2;EJ257/maf=9:1"))
    }

    @Test fun ownNormReadsWhatIsTyped() {
        assertEquals(2.1f to 4.5f, IdleOwn.read("2,1", " 4.5 "))
        assertEquals(-5f to 5f, IdleOwn.read("−5", "5"))
        // the wrong way round is put right, an empty or a wrong one is none
        assertEquals(1f to 3f, IdleOwn.read("3", "1"))
        assertNull(IdleOwn.read("", "5"))
        assertNull(IdleOwn.read("a", "5"))
    }

    @Test fun theOwnNormJudgesInsteadOfTheFactorys() {
        val stock = IdleRef.forEngine(sti)!!
        assertEquals("EJ257", stock.key)
        val values = mapOf("timing" to 22f, "rpm" to 950f)
        assertEquals(IdleRef.Verdict.HIGH, IdleRef.judge(stock, values).first { it.row.key == "timing" }.verdict)
        val own = IdleRef.own(stock, mapOf(IdleOwn.key("EJ257", "timing") to (18f to 24.5f), IdleOwn.key("EJ20T", "rpm") to (900f to 1000f)))
        val timing = IdleRef.judge(own, values).first { it.row.key == "timing" }
        assertEquals(IdleRef.Verdict.OK, timing.verdict)
        assertEquals("10–15° (пример у исправной 16°)", timing.row.stock)
        assertTrue(timing.row.norm, "18" in timing.row.norm && "24" in timing.row.norm)
        // another engine's own norm is not this one's
        assertEquals(IdleRef.Verdict.HIGH, IdleRef.judge(own, values).first { it.row.key == "rpm" }.verdict)
        assertNull(own.rows.first { it.key == "rpm" }.stock)
        // out of the own one is out, with nothing between
        assertEquals(IdleRef.Verdict.LOW, IdleRef.judge(own, mapOf("timing" to 17f)).first { it.row.key == "timing" }.verdict)
    }

    @Test fun everyTableHasAKeyOfItsOwn() {
        val keys = listOf(EngineInfo("EJ", true, "EJ", "ROM"), EngineInfo("EJ", false, "EJ", "ROM"), EngineInfo("EJ20", true, "EJ205", "ROM"),
            sti, EngineInfo("EJ25", true, "EJ255", "ROM"), EngineInfo("EJ25", false, "EJ253", "ROM"), EngineInfo("EJ20", false, "EJ204", "ROM"))
            .map { IdleRef.forEngine(it)!!.key }
        assertEquals(keys.toString(), keys.size, keys.toSet().size)
        assertTrue(keys.toString(), keys.none { it.isEmpty() || '/' in it || ';' in it || '=' in it })
    }

    /** The AVCS warning goes by the same table: a cam that stands elsewhere on purpose is no fault. */
    @Test fun theOwnAvcsNormIsTheRulesToo() {
        IdleOwn.chosen.value = mapOf(IdleOwn.key("EJ257", "avcs") to (-2f to 18f))
        assertEquals(-2f..18f, IdleRef.avcs(sti))
        IdleOwn.chosen.value = emptyMap()
        assertEquals(-2f..10f, IdleRef.avcs(sti))
    }

    // ---- 3. how fast each card is read

    private fun plan(rates: Map<String, PollRate> = emptyMap(), kline: Boolean = true): PollPace.Plan {
        val poll = SlowPoll(kline = kline)
        poll.wants = EngineGuard.wantsOf(emptyMap(), emptyList(), emptySet(), kline, null, rates)
        return PollPace.Plan(poll.paces(EcuParams.pollAddresses))
    }

    @Test fun theDotSaysHowFastAValueIsRead() {
        val p = plan(mapOf("intake" to PollRate.RARE, "timing" to PollRate.FAST))
        assertEquals(Pace.EVERY, PollPace.of("rpm", p))
        assertEquals(Pace.EVERY, PollPace.of("boost", p))
        assertEquals(Pace.EVERY, PollPace.of("timing", p))
        assertEquals(Pace.TURNS, PollPace.of("coolant", p))
        assertEquals(Pace.TURNS, PollPace.of("wgdc", p))
        assertEquals(Pace.RARE, PollPace.of("intake", p))
        // the fast poll brings all of them in every frame
        assertEquals(Pace.EVERY, PollPace.of("coolant", p, stream = true))
        // not the engine unit's: no dot, a green one would promise something
        assertNull(PollPace.of("gps", p))
        assertNull(PollPace.of("box_A0", p))
    }

    /** What the stream has no room for is read apart, every 15 to 45 s: no green dot for that. */
    @Test fun aValueReadApartFromTheStreamIsNotFast() {
        kg.forester.sg.data.RrAge.clear()
        val now = kg.forester.sg.data.Mono.ms()
        kg.forester.sg.data.RrAge.note(listOf("E32"), now - 20_000)
        kg.forester.sg.data.RrAge.note(listOf("E33"), now)
        assertEquals(Pace.RARE, PollPace.of("rr:E32", PollPace.Plan(), stream = true))
        assertEquals(Pace.EVERY, PollPace.of("rr:E33", PollPace.Plan(), stream = true))
        kg.forester.sg.data.RrAge.clear()
    }

    /** At home, with no link and no plan yet, the dots go by the driver's choice. */
    @Test fun withNoPlanTheChoiceIsShown() {
        val none = PollPace.Plan()
        assertEquals(Pace.EVERY, PollPace.of("rpm", none))
        assertEquals(Pace.TURNS, PollPace.of("coolant", none))
        assertEquals(Pace.RARE, PollPace.of("rr:E32", none, mapOf("rr:E32" to PollRate.RARE)))
        assertEquals(Pace.EVERY, PollPace.of("iamV", none, mapOf("iamV" to PollRate.FAST)))
    }

    /** A value of the ROM's own is found by its addresses, a role by the parameter that has it. */
    @Test fun rolesAndParametersAreFoundByTheirAddresses() {
        val p = PollPace.Plan(mapOf(0xFF1000 to 0, 0xFF2000 to SlowPoll.RARE_MS), mapOf("iam" to intArrayOf(0xFF2000)))
        assertEquals(Pace.RARE, PollPace.of("iamV", p))
        assertEquals(Pace.EVERY, PollPace.of("rr:E32", p, params = mapOf("E32" to intArrayOf(0xFF1000))))
    }

    /** A card of several values («Таблица», «Спорт-дисплей») is as fast as its slowest one. */
    @Test fun aCardOfManyGoesByItsSlowest() {
        val p = plan(mapOf("intake" to PollRate.RARE))
        assertEquals(Pace.RARE, PollPace.ofAll(listOf("rpm", "coolant", "intake", "gps"), p))
        assertEquals(Pace.TURNS, PollPace.ofAll(listOf("rpm", "coolant"), p))
        assertNull(PollPace.ofAll(listOf("gps"), p))
    }

    /** «Не у всех виджетов возможно менять»: the tank, the oil's own sensor and the altitude by the barometer can be too. */
    @Test fun moreCardsCanBeMadeFasterOrRarer() {
        for (id in listOf("fuelLeft", "altitude", "afrExt")) assertEquals(id, PollRate.entries.toList(), PollRates.offered(id))
        assertEquals(emptyList<PollRate>(), PollRates.offered("rpm"))
    }

    // ---- 4. an AEM wired to the rear O2 input, beside the stock sensor

    @Test fun theRearInputsVoltsAreTheGaugesAfr() {
        assertEquals(12.0625f, RearWb.afr(2f)!!, 0.001f)
        // the older 30-4110: 10 at 0 V, 20 at 5 V
        assertEquals(14.7f, RearWb.afr(2.35f, 10f, 20f)!!, 0.001f)
        // no signal, or no such voltage: a dash, not the richest or the leanest number
        assertNull(RearWb.afr(null))
        assertNull(RearWb.afr(0f))
        assertNull(RearWb.afr(5.4f))
    }

    /** In every request while it is on, unless the driver himself makes it rarer. */
    @Test fun theRearInputIsReadFastUnlessMadeRarer() {
        val rear = kg.forester.sg.ssm.RrParam("P15", kg.forester.sg.ssm.RrParam.Kind.STD, 1, "P15", "P15", "", 0x18, 2, -1, "V", "0.00", "", kg.forester.sg.ssm.RrExpr.parse("x/200"), emptyList(), emptyMap())
        fun pace(rates: Map<String, PollRate>): Pace? {
            val poll = SlowPoll(kline = true)
            poll.wants = EngineGuard.wantsOf(mapOf("rearO2" to rear), listOf(rear), emptySet(), true, null, rates)
            return PollPace.of("afrExt", PollPace.Plan(poll.paces(EcuParams.pollAddresses + rear.addresses), mapOf("rearO2" to rear.addresses)), rates)
        }
        assertEquals(Pace.EVERY, pace(emptyMap()))
        assertEquals(Pace.RARE, pace(mapOf("afrExt" to PollRate.RARE)))
    }

    @Test fun theExternalAfrIsAValueOfItsOwn() {
        val ind = Metrics.of("afrExt", emptyList())
        assertNotNull(ind)
        assertTrue(ind!!.mixture)
        assertTrue("afrExt" in EngineGuard.RANGE_KEYS)
        assertEquals(LogRole.WIDEBAND, LogRole.ofKey("afr_ext"))
        assertTrue(LogColumns.offered(widebandOn = false, lpgOn = false, lambda = false, misfireCylinders = 0, turns = false, rearWb = true).any { it.key == "afr_ext" })
        assertFalse(LogColumns.offered(widebandOn = false, lpgOn = false, lambda = false, misfireCylinders = 0, turns = false, rearWb = false).any { it.key == "afr_ext" })
        assertTrue("afr_ext" in LogColumns.tunerKeys(listOf("rpm", "afr", "afr_ext"), false, true, false))
    }

    // ---- 5. «Доработки машины» in plain words

    @Test fun everyModSaysItsStateAndWhatItChanges() {
        assertEquals(6, CarMods.PARTS.size)
        for (p in CarMods.PARTS) {
            assertNotEqualsText(p.yes, p.no)
            assertTrue(p.key, p.what.length > 40)
            val none = CarMods()
            assertFalse(p.key, p.on(none))
            assertTrue(p.key, p.on(p.flip(none)))
            assertEquals(p.key, none, p.flip(p.flip(none)))
        }
        // pressed: the catalyst is gone, the downpipe is fitted
        assertEquals("снят", CarMods.PARTS.first { it.key == "catFront" }.yes)
        assertEquals("стоит", CarMods.PARTS.first { it.key == "catFront" }.no)
        assertTrue(CarMods.TUNE_HINT, "Stage 1" in CarMods.TUNE_HINT && "одинаков" in CarMods.TUNE_HINT)
    }

    private fun assertNotEqualsText(a: String, b: String) = assertTrue("$a / $b", a.isNotBlank() && b.isNotBlank() && a != b)

    // ---- 6. floating widgets

    @Test fun floatingWidgetsAreKept() {
        val l = listOf(FloatCfg("coolant", 0.02f, 0.1f), FloatCfg("rr:E32", 0.5f, 0.75f, 2))
        assertEquals(l, FloatList.parse(FloatList.format(l)))
        assertEquals(emptyList<FloatCfg>(), FloatList.parse("junk;;coolant@x"))
    }

    @Test fun aWidgetIsAddedOnceAndTheyDoNotLieOnEachOther() {
        var l = FloatList.add(emptyList(), "coolant")
        l = FloatList.add(l, "boost")
        assertEquals(listOf("coolant", "boost"), l.map { it.id })
        assertTrue(l[0].x != l[1].x || l[0].y != l[1].y)
        assertEquals(l, FloatList.add(l, "boost"))
        repeat(20) { l = FloatList.add(l, "v$it") }
        assertEquals(FloatList.MAX, l.size)
        assertEquals(listOf("boost"), FloatList.remove(l, "coolant").take(1).map { it.id })
    }

    @Test fun aWidgetStaysOnTheScreen() {
        val l = FloatList.add(emptyList(), "coolant")
        assertEquals(1f to 0f, FloatList.place(l, "coolant", 1.4f, -0.2f)[0].let { it.x to it.y })
        assertEquals(2, FloatList.resize(FloatList.resize(FloatList.resize(l, "coolant", 1), "coolant", 1), "coolant", 1)[0].size)
        assertEquals(0, FloatList.resize(FloatList.resize(l, "coolant", -1), "coolant", -1)[0].size)
    }

    /** Over the other apps only: over CarPulse's own cards they would hide what they repeat. */
    @Test fun theyAreShownOverOtherAppsOnly() {
        val l = FloatList.add(emptyList(), "coolant")
        assertEquals(l, FloatList.shown(on = true, allowed = true, appVisible = false, l))
        assertEquals(emptyList<FloatCfg>(), FloatList.shown(on = true, allowed = true, appVisible = true, l))
        assertEquals(emptyList<FloatCfg>(), FloatList.shown(on = true, allowed = false, appVisible = false, l))
        assertEquals(emptyList<FloatCfg>(), FloatList.shown(on = false, allowed = true, appVisible = false, l))
    }
}
