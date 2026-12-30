package kg.forester.sg

import kg.forester.sg.service.RulesHost
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.EngineId
import kg.forester.sg.ssm.EngineInfo
import kg.forester.sg.ssm.EngineProfiles
import kg.forester.sg.ssm.RomFacts
import kg.forester.sg.ssm.SsmP1Defs
import kg.forester.sg.ui.carHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Beta42Test {
    private val old = SsmP1Defs.Base(File("src/main/assets/ssm1_engine.json").readText())
    private fun ssm1(id: String) = EngineId.fromSsm1(old.find(id)!!, boostSeen = false)

    /** An EJ205 and an EJ20G of 2026-12-30: «EJ · турбо · объём не определён» on both. */
    @Test fun theTwoTurbosHaveTheirSize() {
        val sf5 = RomFacts.engine("1904400505")!!
        assertEquals("EJ205 · 2.0 · турбо", sf5.title)
        assertEquals("SUBARU" to "EJ205 · 2.0 · турбо", carHeader(sf5, "", "", false))
        // the EJ205's thermostat and fan, but no redline: 7000 is the Impreza's, this ROM is a Forester's
        assertEquals("EJ_T", EngineProfiles.of(sf5).key)
        assertNull(EngineProfiles.of(sf5).redlineRpm)
        assertNull(RomFacts.engine("1B04400405"))
        assertEquals("EJ20 · 2.0 · турбо", ssm1("A30113").title)
        assertFalse(sf5.asksSize || ssm1("A30113").asksSize)
    }

    @Test fun anOldUnitsSizeComesFromTheNameOfItsOwnRomOnly() {
        assertEquals("EJ20 · 2.0 · атмо", ssm1("A30117").title)
        // the US Legacy's turbo is a 2.2, the base calls it just a turbo: the driver is asked
        val legacy = old.roms.first { it.name == "1991-1994 Turbo" }
        assertEquals("EJ", EngineId.fromSsm1(SsmP1Defs.Match("723600", legacy, true), false).family)
        assertTrue(EngineId.fromSsm1(SsmP1Defs.Match("723600", legacy, true), false).asksSize)
        // taken from its family: the size of the other ROM proves nothing
        assertEquals("EJ", EngineId.fromSsm1(old.find("A30113")!!.copy(exact = false), false).family)
        val svx = EngineId.fromSsm1(SsmP1Defs.Match("742500", old.roms.first { "SVX" in it.name }, true), false)
        assertEquals("EG33 · 3.3 · атмо · шесть цилиндров", svx.title)
        assertEquals(3.3f, RulesHost.litresOf(svx.family)!!, 0f)
    }

    @Test fun theDriverSaysTheSizeOnlyWhereTheEcuToldNone() {
        val unknown = EngineInfo("EJ", true, "EJ", "ЭБУ без модели", "1900000000")
        assertTrue("объём не определён" in unknown.title && unknown.asksSize)
        assertEquals(listOf("EJ20 · 2.0 · турбо", "EJ22 · 2.2 · турбо", "EJ25 · 2.5 · турбо"), EngineId.SIZES.map { EngineId.sized(unknown, it).title })
        val said = EngineId.sized(unknown, 2.5f)
        // still offered, so the choice can be changed or taken back
        assertTrue(said.asksSize && said.sizeTyped)
        assertEquals(unknown, EngineId.sized(unknown, 0f))
        assertEquals("a size no EJ has stays the fuel count's", unknown, EngineId.sized(unknown, 1.8f))
        // what the ECU told stands, and with no ECU or a sports one nothing is asked
        val known = EngineInfo("EJ25", true, "EJ255", "ЭБУ", "5212004006", "USDM Forester XT 2006")
        assertEquals(known, EngineId.sized(known, 2.0f))
        for (s in listOf("нет", "Link", "демо", "прошлое")) assertFalse(s, EngineInfo("EJ", false, "EJ", s).asksSize)
    }

    /** «Нормально, что не на запущенном ДВС обороты что-то показывают?»: 225 with the engine off, and the log went on. */
    @Test fun anOldUnitsLeftoverSpeedIsAStoppedEngine() {
        fun rpm(v: Double) = SsmP1Defs.snapshot(mapOf("MB_EREV" to v), 1L).rpm
        assertEquals(listOf(0, 0, 0, 0), listOf(0.0, 150.0, 200.0, 225.0).map(::rpm))
        assertEquals(listOf(425, 700), listOf(425.0, 700.0).map(::rpm))
        assertNull("not answered is not stopped", SsmP1Defs.snapshot(emptyMap(), 1L).rpm)
        val run = kg.forester.sg.service.LogRun()
        assertTrue(run.running(rpm(700.0), 1_000))
        assertFalse(run.running(rpm(225.0), 2_000))
    }

    /** «Лог делит на какие-то ещё»: every parameter ticked on «Датчики» began a file of its own. */
    @Test fun tickingParametersCutsTheLogOnceNotEachTime() {
        val s = kg.forester.sg.service.LogSettle()
        assertFalse(s.settled(listOf("a"), 1_000))
        assertTrue(s.settled(listOf("a"), 100_000))
        // three ticks some seconds apart: the open file goes on until the choice has stood still
        assertFalse(s.settled(listOf("a", "b"), 101_000))
        assertFalse(s.settled(listOf("a", "b", "c"), 108_000))
        assertFalse(s.settled(listOf("a", "b", "c", "d"), 119_000))
        assertFalse(s.settled(listOf("a", "b", "c", "d"), 133_999))
        assertTrue(s.settled(listOf("a", "b", "c", "d"), 134_000))
    }

    /** The IAM of the turbo JECS units sits at one address: looked for on all of them, and on nothing else. */
    @Test fun theIamOfEveryTurboJecsIsLookedForAtItsAddress() {
        for (r in listOf("1904400505", "1204400505", "0F44500105")) assertEquals(r, listOf(0x80224A), RomFacts.iam(r))
        // the ones known to have it elsewhere are not looked at in the common place: any byte may read like an IAM there
        for ((r, at) in mapOf("1A04440105" to 0x80225E, "1a04440205" to 0x80225E, "1842100605" to 0x80246D, "2344100705" to 0x80246D, "2A12007105" to 0x805E81, "2304490005" to 0x80224A))
            assertEquals(r, listOf(at), RomFacts.iam(r))
        val base = File("src/main/assets/romraider_ssm.json").readText()
        for (r in listOf("1A04440105", "1A04440205", "1842100605", "2344100705", "2A12007105", "2304490005", "1604400405", "1944580505")) assertFalse("the base has it: $r", r in base)
        // the Denso units of 2001 on, a car without a turbo, another processor, the later numbering, no ROM ID at all
        for (r in listOf("1B04400405", "2604446305", "1904200505", "1904400506", "1404400505", "LINK", "", "19044005")) assertTrue(r, RomFacts.iam(r).isEmpty())
    }

    /** «В прошивке видишь его как 16, смотришь в лог, он там 1»: the driver picks the scale, what is kept stays a share of 1. */
    @Test fun theIamIsShownOnTheScaleTheDriverPicks() {
        val scale = kg.forester.sg.data.IamScale
        val card = kg.forester.sg.ui.Metrics.of("iamV", emptyList())!!
        try {
            scale.mode = scale.ONE; scale.ecu16 = true
            assertEquals("0.63", scale.text(0.625f).replace(',', '.')); assertEquals("", card.unit)
            assertEquals(1f, card.max, 0f); assertEquals(0.75f, card.warnBelow!!, 0f)
            assertTrue(card.warn(0.625f))

            scale.mode = scale.SIXTEEN
            assertEquals("10", scale.text(0.625f)); assertEquals("16", scale.text(1f))
            assertEquals("из 16", card.unit); assertEquals("%.0f", card.format)
            assertEquals(16f, card.max, 0f); assertEquals(0f, card.min, 0f); assertEquals(12f, card.warnBelow!!, 0f)
            assertTrue(card.warn(10f)); assertFalse(card.warn(12f))
            assertEquals(10f to 16f, kg.forester.sg.ui.shownTripRange("iamV", null, mapOf("iamV" to (0.625f to 1f))))
            // a float one may stand between two sixteenths
            scale.ecu16 = false
            assertEquals("15.5", scale.text(0.96875f).replace(',', '.'))

            scale.mode = scale.ECU
            assertEquals("1.00", scale.text(1f).replace(',', '.'))
            scale.ecu16 = true
            assertEquals("16", scale.text(1f))
            scale.mode = "nonsense"
            assertEquals("as the ROM has it, unless picked otherwise", scale.ECU, scale.mode)
        } finally { scale.mode = scale.ECU; scale.ecu16 = false }
    }

    /** Left as typed, an own alarm on the IAM would wait paused for a new limit. */
    @Test fun anOwnAlarmOnTheIamFollowsTheScale() {
        val a = kg.forester.sg.data.CustomAlarm(1, "iamV", above = false, limit = 0.75f, hyst = 0.0625f, text = "")
        val other = a.copy(id = 2, metric = "boost", unit = "")
        val c = kg.forester.sg.data.CustomAlarms
        val of16 = c.inIamScale(listOf(a, other), sixteen = true)
        assertEquals(listOf(a.copy(limit = 12f, hyst = 1f, unit = "из 16"), other), of16)
        assertEquals("already there", of16, c.inIamScale(of16, sixteen = true))
        assertEquals(listOf(a, other), c.inIamScale(of16, sixteen = false))
    }

    // ---- the boost and the mixture beside a pull in the ROM editor

    private fun knockRun(file: File, vararg k: Float, at: (EcuSnapshot, Int) -> EcuSnapshot = { s, _ -> s }): List<String> {
        val w = kg.forester.sg.service.KnockWatch(file, { _, _ -> null }, { 0f to 1f }, beeping = false)
        var t = 1_000_000_000L
        k.forEachIndexed { i, v ->
            t += 200
            w.process(at(EcuSnapshot(timeMs = t, rpm = 3900, speedKmh = 90, coolantC = 88, throttlePct = 80f, mafGs = 120f, mapKpa = 170f, atmKpa = 95f, lambda = 0.8f, knockDeg = v), i))
        }
        w.reset(t + 1000)
        return file.readLines()
    }
    private fun knockFile() = File.createTempFile("knock42", ".csv").also { it.delete(); it.deleteOnExit() }

    /** «Какой в этот момент был A/F и наддув»: those of the deepest sample, not of the first or the last one. */
    @Test fun aPullKeepsItsBoostAndMixture() {
        val lines = knockRun(knockFile(), 0f, -1f, -2.8f, -1f, 0f) { s, i -> if (i == 2) s.copy(mapKpa = 180f, lambda = 0.76f) else s }
        val p = kg.forester.sg.data.KnockFile.pulls(lines).single()
        assertEquals(-2.8f, p.deg, 1e-4f); assertEquals(85f, p.boostKpa!!, 1e-3f); assertEquals(0.76f * 14.7f, p.afr!!, 0.01f)
    }

    /** A journal of an older version goes on in place: its rows stay as they were, without the two values. */
    @Test fun anOlderKnockJournalGoesOn() {
        val old = "2026-12-28 10:00:00,0.5,-1.00,3900,1.85,60.00,80,88,24.00,0,"
        val f = knockFile()
        f.writeText("time,duration_s,max_pull_deg,rpm,load_g_rev,throttle_pct,speed_kmh,coolant_c,timing_deg,bump,shock_g\n$old\n")
        val lines = knockRun(f, 0f, -1f, 0f)
        assertEquals("time,duration_s,max_pull_deg,rpm,load_g_rev,throttle_pct,speed_kmh,coolant_c,timing_deg,bump,shock_g,boost_kpa,afr", lines[0])
        assertEquals(old, lines[1]); assertEquals(3, lines.size)
        val (a, b) = kg.forester.sg.data.KnockFile.pulls(lines)
        assertNull(a.boostKpa); assertNull(a.afr); assertEquals(75f, b.boostKpa!!, 1e-3f)
    }

    @Test fun theCellTellsTheMomentOfItsDeepestPull() {
        fun scale(u: String) = kg.forester.sg.rom.RomScaling("s", u, null, null, 0, null, null, null, kg.forester.sg.rom.RomStorage.FLOAT, false)
        fun axis(n: String, u: String, size: Int) = kg.forester.sg.rom.RomAxis(n, 0, size, scale(u), emptyList())
        val t = kg.forester.sg.rom.RomTable("Primary Open Loop Fueling", "Fueling", "", 1, 0, scale("AFR"), axis("Engine Load", "g/rev", 2), axis("Engine Speed", "RPM", 2), false)
        val g = kg.forester.sg.rom.RomGrid(2, 2, doubleArrayOf(1.0, 2.0), doubleArrayOf(2000.0, 4000.0), DoubleArray(4))
        fun pull(deg: Float, boost: Float?, afr: Float?) = kg.forester.sg.data.KnockPull(0L, 3900, 1.9f, deg, boost, afr)
        val k = kg.forester.sg.rom.RomKnock
        val cell = k.over(t, g, listOf(pull(-1f, 60f, 12f), pull(-2.8f, 85f, 11.2f), pull(-0.5f, 90f, 13f))).values.single()
        assertEquals(kg.forester.sg.data.KnockCell(3, 0, -2.8f, 85f, 11.2f), cell)
        assertEquals("наддув 85 кПа, AFR 11.2", k.moment(listOf(cell))!!.replace("11,2", "11.2"))
        assertNull("an older row", k.moment(k.over(t, g, listOf(pull(-1f, null, null))).values))
        assertEquals("разрежение 20 кПа", k.moment(k.over(t, g, listOf(pull(-1f, -20f, null))).values))
        assertNull(k.moment(emptyList()))
    }

    @Test fun theNewLinesAreInEnglishToo() {
        val i18n = kg.forester.sg.data.I18n
        fun tr(s: String) = kg.forester.sg.data.tr(s)
        i18n.install(File("src/main/assets/i18n/en.tsv").readLines())
        i18n.english = true
        try {
            assertEquals("At the deepest pull: boost 85 kPa, AFR 11.2", tr("В момент самого глубокого отката: наддув 85 кПа, AFR 11.2"))
            assertEquals("At the deepest pull: boost 0.85 bar", tr("В момент самого глубокого отката: наддув 0.85 бар"))
            assertEquals("At the deepest pull: vacuum 20 kPa", tr("В момент самого глубокого отката: разрежение 20 кПа"))
            assertEquals("of 16", tr("из 16"))
        } finally { i18n.english = false; i18n.install(emptyList()) }
    }

    /** By the base first: one 32-bit ROM ends in 05 as the 16-bit ones do, and some 16-bit ones end in 06. */
    @Test fun theFirmwaresOwnScaleIsToldByTheRom() {
        fun whole(rom: String?, vararg own: String) = kg.forester.sg.data.IamScale.whole(setOf("P8", "P90") + own, rom)
        assertTrue(whole("1904400505")); assertTrue(whole("1B04400405", "E1")); assertTrue(whole("2E14486206", "E1"))
        assertFalse(whole("2A04446305", "E31")); assertFalse(whole("4B04505107", "E31", "E96")); assertFalse(whole("4B4A346107", "E111"))
        assertFalse(whole("2F04505406")); assertFalse(whole(null))
    }

    /** The first home screen of an A30113 on a car: names cut off, and a full red bar under a 10. */
    @Test fun theStandInsHaveShortNamesAndACalmBar() {
        val avail = old.blocks(old.find("A30113")!!.rom).map { (mb, addr) -> SsmP1Defs.param(mb, addr) }
        val cards = SsmP1Defs.CARD_NAMES.keys.map { kg.forester.sg.ui.Metrics.of(it, avail)!! }
        assertEquals(listOf("Дроссель", "MAF (код)", "Лямбда-зонд", "Детонация (код)"), cards.map { it.title })
        assertEquals(listOf("В", "", "В", ""), cards.map { it.unit })
        assertTrue(cards.all { it.id.startsWith("rr:SSM1_") })
        assertEquals(255f, cards.last().max, 0f)
    }
}
