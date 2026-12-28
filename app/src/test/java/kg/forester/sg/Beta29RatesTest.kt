package kg.forester.sg

import kg.forester.sg.data.PollRate
import kg.forester.sg.data.PollRates
import kg.forester.sg.data.RrAge
import kg.forester.sg.service.EngineGuard
import kg.forester.sg.service.LiveWith
import kg.forester.sg.service.SlowPoll
import kg.forester.sg.service.StreamExtras
import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.RrExpr
import kg.forester.sg.ssm.RrParam
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pace of the values: rounds no longer than needed, the driver's own «чаще» and «реже», and how much an ECU streams. */
class Beta29RatesTest {
    @After fun clean() { RrAge.clear(); RrAge.rare = emptySet() }

    private fun ext(id: String, addr: Int, len: Int = 1, units: String = "") = RrParam(id, RrParam.Kind.STD, 1, id, id, "", addr, len, -1, units, "0.00",
        if (len == 4) "float" else "", RrExpr.parse("x"), emptyList(), emptyMap())

    /** The list of MM4VK3FK (Legacy BP5 with a DCCD, 60 addresses), as in Beta28StreamTurnsTest. */
    private val base = intArrayOf(0x08, 0x0E, 0x0F, 0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x1C, 0x20, 0x23, 0x24, 0x09, 0x0A, 0x46, 0x30, 0x29, 0x0D, 0x3C,
        0x3A, 0xFA, 0x2E)
    private val roles = linkedMapOf(
        "iam" to ext("P90", 0xF9), "fbkc" to ext("E39", 0xFF739C, 4), "flkc" to ext("P91", 0x199), "learned" to ext("P29", 0x28),
        "target" to ext("E36", 0xFF641C, 4), "afrTarget" to ext("E123", 0xFF6BD8, 4), "mapAbs" to ext("E51", 0xFF64C8, 4),
        "mapRel" to ext("E113", 0xFF64CC, 4), "mapRelSea" to ext("E89", 0xFF6996, 2), "afCorrHi" to ext("E82", 0xFF697C, 2),
        "afLearnHi" to ext("E83", 0xFF6980, 2), "gearEcu" to ext("E59", 0xFF6965), "mafV" to ext("P18", 0x1D), "fpDuty" to ext("P47", 0x3B),
        "fan1" to ext("S28", 0x65), "mf1" to ext("P63", 0xCE), "mf2" to ext("P64", 0xCF), "mf3" to ext("P69", 0xD8), "mf4" to ext("P70", 0xD9),
    )
    private val watched = roles.values.toList()
    private val read = base + watched.flatMap { it.addresses.toList() }.distinct().filter { it !in base }

    private fun wireMs(n: Int) = (13 + 4 * n) * 10_000L / 4800 + 17

    private inner class Drive(rates: Map<String, PollRate> = emptyMap(), pressure: String? = null) {
        val p = SlowPoll(kline = true).also { it.wants = EngineGuard.wantsOf(roles, watched, emptySet(), true, pressure, rates) }
        var now = 100_000L
        val sizes = ArrayList<Int>()
        val worst = HashMap<Int, Long>()
        val times = HashMap<Int, Int>()
        private val at = HashMap<Int, Long>()
        fun run(seconds: Int): Drive {
            val until = now + seconds * 1000L
            while (now < until) {
                val ask = p.plan(read, now)
                now += wireMs(ask.size)
                p.fill(read, ask, ByteArray(ask.size), now)
                if (ask.size < read.size) sizes += ask.size
                for (a in ask) { at[a]?.let { worst[a] = maxOf(worst[a] ?: 0L, now - it) }; at[a] = now; times[a] = (times[a] ?: 0) + 1 }
            }
            return this
        }
        fun perSecond(a: Int, seconds: Int) = times.getValue(a).toDouble() / seconds
    }

    /** beta28 gave this car 4.6 rounds a second: every one had 20 addresses, four of them for a pressure the standard byte has too. */
    @Test fun theNeedlesComeFasterThanInBeta28() {
        val d = Drive().run(60)
        val hz = d.perSecond(EcuParams.RPM_H, 60)
        println("MM4VK3FK: %.1f rounds a second, %.1f addresses a round".format(hz, d.sizes.average()))
        assertTrue("$hz", hz >= 5.4)
        assertTrue(d.p.everyRound(EcuParams.MAP))
        // and nothing that moves waits longer for it
        assertTrue("${d.worst[0x11]} ${d.worst[0x29]}", d.worst.getValue(0x11) <= 1_000 && d.worst.getValue(0x29) <= 1_000)
        assertTrue("${d.worst[0x08]}", d.worst.getValue(0x08) <= 3_600)
        assertTrue("${d.worst[0xFF739C]}", d.worst.getValue(0xFF739C) <= 450)
    }

    /** The ROM's own pressure is only at hand while the standard byte is enough, and in every round once it isn't. */
    @Test fun theOwnPressureIsReadRarelyUntilNeeded() {
        val d = Drive().run(60)
        assertTrue("${d.times[0xFF64C8]}", d.times.getValue(0xFF64C8) in 5..9)
        val high = Drive(pressure = "mapAbs").run(20)
        assertTrue(high.p.everyRound(0xFF64C8) && !high.p.everyRound(EcuParams.MAP))
        assertEquals(high.times[EcuParams.RPM_H], high.times[0xFF64C8])
    }

    @Test fun fasterComesInEveryRoundAndRarerMakesRoom() {
        val usual = Drive().run(60)
        val fast = Drive(mapOf("timing" to PollRate.FAST, "coolant" to PollRate.USUAL)).run(60)
        assertTrue(fast.p.everyRound(0x11))
        assertEquals(fast.times[EcuParams.RPM_H], fast.times[0x11])
        val rare = Drive(listOf("wgdc", "avcs", "alt", "afcorr", "atm", "targetBoost", "rr:E59", "rr:E123").associateWith { PollRate.RARE }).run(60)
        println("usual %.1f, rare %.1f a second".format(usual.perSecond(EcuParams.RPM_H, 60), rare.perSecond(EcuParams.RPM_H, 60)))
        assertTrue(rare.perSecond(EcuParams.RPM_H, 60) > usual.perSecond(EcuParams.RPM_H, 60) * 1.05)
        for (a in intArrayOf(0x30, 0x3C, 0x3A, 0xFF641C, 0xFF6965)) assertTrue("%X ${rare.times[a]}".format(a), rare.times.getValue(a) in 5..9)
        // the fine correction goes with the standard one it is compared with, never one without the other
        assertEquals(rare.times[0x09], rare.times[0xFF697C])
    }

    /** What the engine's alarms live off is never slower than the app's own pace, whatever is stored. */
    @Test fun nothingTheAlarmsNeedGetsRare() {
        assertFalse(PollRate.RARE in PollRates.offered("coolant"))
        assertFalse(PollRate.RARE in PollRates.offered("knock"))
        // the oil can be asked sooner since beta35, never later: its alarm lives off it
        assertEquals(listOf(PollRate.FAST, PollRate.USUAL), PollRates.offered("oil"))
        val w = EngineGuard.wantsOf(roles, watched, emptySet(), true, null, mapOf("knock" to PollRate.RARE, "coolant" to PollRate.RARE, "rr:E39" to PollRate.RARE))
        assertFalse(0xFF739C in w.rare || 0x08 in w.rare || 0x199 in w.rare)
        // in every round anyway, or not the engine unit's: no choice to offer
        for (id in listOf("rpm", "speed", "boost", "maf", "afr", "gps", "atf", "range")) assertTrue(id, PollRates.offered(id).isEmpty())
    }

    @Test fun fasterKnockTakesThePairInEveryRound() {
        val d = Drive(mapOf("knock" to PollRate.FAST)).run(20)
        assertEquals(d.times[EcuParams.RPM_H], d.times[0xFF739C])
        assertEquals(d.times[0xFF739C], d.times[0x199])
        assertFalse("the ROM has its own: the standard byte is not the pull", EcuParams.KNOCK in d.p.wants.every)
    }

    @Test fun theChoiceIsKeptAndReadBack() {
        val m = mapOf("timing" to PollRate.FAST, "rr:E36" to PollRate.RARE)
        assertEquals(m, PollRates.parse(PollRates.format(m)))
        assertEquals(emptyMap<String, PollRate>(), PollRates.parse(""))
        assertEquals(mapOf("wgdc" to PollRate.RARE), PollRates.parse("x;=f;coolant=;wgdc=r;y=z"))
        assertEquals(mapOf("rr:E36" to PollRate.RARE), PollRates.with(m, "timing", PollRate.USUAL))
    }

    @Test fun aRareValueIsNotOldAtOnce() {
        RrAge.note(listOf("E36", "E39"), now = 1_000)
        RrAge.rare = setOf("E36")
        assertFalse(RrAge.old("E36", now = 12_000))
        assertTrue(RrAge.old("E39", now = 12_000))
        assertTrue(RrAge.old("E36", now = 30_000))
        // over Bluetooth a turn of 8 s is the pace, not a loss
        RrAge.turnMs = 8_000
        assertFalse(RrAge.old("E39", now = 12_000))
        assertFalse(RrAge.old("E39", RrAge.SIDES_MS, now = 12_000))
        assertTrue(RrAge.old("E39", now = 14_000))
    }

    /** SVCDLGHS: E51 read apart from the stream every 15 s, its number standing in between over the live byte. */
    @Test fun aPressureReadApartIsNotTheLiveOne() {
        val l = LiveWith()
        // in the stream: with every frame, from the second on
        assertFalse(l.sample("E51", 1_000))
        for (t in 1_150L..3_000L step 150) assertTrue(l.sample("E51", t))
        // one frame without it is a lost round, the third is not
        assertTrue(l.sample("E51", 2_950)); assertFalse(l.sample("E51", 2_950).let { l.sample("E51", 2_950) })
        // read apart: one new number, then frames without
        repeat(5) { k ->
            assertFalse(l.sample("E51", 20_000L + k * 15_000))
            repeat(90) { assertFalse(l.sample("E51", 20_000L + k * 15_000)) }
        }
        // a value nobody times (the demo, another protocol) is live
        assertTrue(LiveWith().sample("E51", null))
    }

    private fun dropped() = StreamExtras().apply {
        assertTrue(silent(withExtras = true, run = 0)); framed(withExtras = false)
        framed(withExtras = false, withGuard = true)
    }

    /** An ECU that streams [limit] of the rest: how many the search ends with, and the silent streams it cost. */
    private fun search(limit: Int, left: Int = 20): Triple<StreamExtras, Int, Int> {
        val x = dropped()
        var silent = 0
        repeat(12) {
            val n = x.moreRoom(left, fragile = false)
            if (n <= limit) x.framed(withExtras = false, withGuard = true, withMore = n)
            else { silent++; assertTrue(x.silent(withExtras = false, run = 0, withGuard = true, withMore = n)) }
        }
        return Triple(x, x.moreRoom(left, fragile = false), silent)
    }

    @Test fun theStreamFindsHowMuchTheEcuTakes() {
        for (limit in 0..20) {
            val (_, n, silent) = search(limit)
            assertTrue("$limit: $n", n <= limit && n > limit - 6)
            assertTrue("$limit: $silent silent", silent <= StreamExtras.MORE_TRIES)
        }
    }

    @Test fun theSearchKeepsOffAFragileEcuAndAFreshList() {
        assertEquals(0, dropped().moreRoom(20, fragile = true))
        assertEquals("the whole list streams", 0, StreamExtras().moreRoom(20, fragile = false))
        val (x, n, _) = search(11)
        assertTrue(n > 0)
        x.listChanged()
        assertEquals(0, x.moreOk)
    }

    /** The next connection starts from what this one found out, and the whole list isn't tried again after three minutes. */
    @Test fun whatWasFoundIsKeptForTheNextConnection() {
        val (x, n, _) = search(11)
        val y = StreamExtras().apply { moreKnown(x.moreOk, x.moreBad) }
        assertTrue(y.guardIn())
        assertEquals(n, y.moreRoom(20, fragile = false))
        assertFalse(y.backIn(StreamExtras.SECOND_TRY_MS + 1))
        val z = StreamExtras().apply { moreKnown(0, 0) }
        assertFalse(z.dropped)
    }

    /** A later silence with what has streamed before is the ECU's own. */
    @Test fun aProvenShareIsNotBlamedLater() {
        val (x, n, _) = search(11)
        x.framed(withExtras = false, withGuard = true, withMore = n)
        assertFalse(x.silent(withExtras = false, run = 0, withGuard = true, withMore = n))
    }

    @Test fun theBoostTheEcuAsksForStreamsBeforeAPressureTheStandardByteHas() {
        assertEquals(listOf("E39", "P91", "P90", "E36", "E123", "E51"), EngineGuard.streamRolesOf(roles).map { it.id })
        assertEquals(listOf("E39", "P91", "E51", "P90", "E36", "E123"), EngineGuard.streamRolesOf(roles, high = true).map { it.id })
        assertArrayEquals(intArrayOf(), StreamExtras.fit(base, emptyList(), 12))
    }
}
