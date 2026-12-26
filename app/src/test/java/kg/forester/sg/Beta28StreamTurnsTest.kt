package kg.forester.sg

import kg.forester.sg.service.EngineGuard
import kg.forester.sg.service.HandBits
import kg.forester.sg.service.LogColumns
import kg.forester.sg.service.ModeScore
import kg.forester.sg.service.SlowPoll
import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.RrExpr
import kg.forester.sg.ssm.RrParam
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * beta28: plain requests on a K-line in turns, on the list the DCCD car reads (MM4VK3FK, ROM 4D42594006: 60 addresses,
 * 559 ms a round, 1.8 a second) and on the A41009's.
 */
class Beta28StreamTurnsTest {
    private fun ext(id: String, addr: Int, len: Int = 1, units: String = "") = RrParam(id, RrParam.Kind.STD, 1, id, id, "", addr, len, -1, units, "0.00",
        if (len == 4) "float" else "", RrExpr.parse("x"), emptyList(), emptyMap())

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
    private fun wants(pressure: String? = "mapAbs", kline: Boolean = true, ticked: Set<String> = emptySet(), list: List<RrParam> = watched) =
        EngineGuard.wantsOf(roles, list, ticked, kline, pressure)

    /** A plain round of [n] addresses on the K-line: 13 + 4 a address bytes at 4800 baud, the ECU's 10 ms and our gap. */
    private fun wireMs(n: Int) = (13 + 4 * n) * 10_000L / 4800 + 17

    private class Drive(val p: SlowPoll, val list: IntArray, val msFor: (Int) -> Long, val standing: Boolean = false) {
        var now = 100_000L
        val asks = ArrayList<IntArray>()
        val worst = HashMap<Int, Long>()
        private val at = HashMap<Int, Long>()
        fun round(lost: Boolean = false): IntArray {
            val ask = p.plan(list, now, standing)
            now += msFor(ask.size)
            asks += ask
            if (lost) return ask
            p.fill(list, ask, ByteArray(ask.size), now)
            for (a in ask) { at[a]?.let { worst[a] = maxOf(worst[a] ?: 0L, now - it) }; at[a] = now }
            return ask
        }
        fun run(seconds: Int) { round(); val until = now + seconds * 1000L; while (now < until) round() }
        fun worstOf(vararg a: Int) = a.maxOf { worst[it] ?: Long.MAX_VALUE }
    }

    private fun drive(w: SlowPoll.Wants = wants(), list: IntArray = read, round: Int = SlowPoll.KLINE_ROUND, msFor: (Int) -> Long = ::wireMs) =
        Drive(SlowPoll(kline = true).also { it.wants = w; it.round = round }, list, msFor)

    @Test fun theDccdCarsListIsWhatItsLogsHave() {
        assertEquals(60, read.size)
        assertEquals(559L, wireMs(60) + 15) // the log's round: 10 to 15 ms more of our own polling
    }

    @Test fun theNeedlesComeNearlyFiveTimesASecond() {
        val d = drive()
        d.run(60)
        val hot = intArrayOf(0x0E, 0x0F, 0x10, 0x15, 0x13, 0x14, 0x46) + roles.getValue("mapAbs").addresses
        assertEquals(hot.toSet(), read.filter { d.p.everyRound(it) }.toSet())
        for (ask in d.asks) assertTrue(hot.all { it in ask })
        val rounds = d.asks.drop(1)
        assertTrue("${rounds.maxOf { it.size }}", rounds.all { it.size <= SlowPoll.KLINE_ROUND })
        assertTrue("${d.worstOf(*hot)} ms", d.worstOf(*hot) <= 215)
    }

    @Test fun theRestComesByItsOwnPace() {
        val d = drive()
        d.run(60)
        assertTrue("knock ${d.worstOf(0xFF739C, 0x199)}", d.worstOf(0xFF739C, 0x199) <= 450)
        val pedal = intArrayOf(0x11, 0x29, 0x20, 0x0D, 0x1D, 0x3B, 0xFF6965) + roles.getValue("target").addresses + roles.getValue("afrTarget").addresses
        assertTrue("pedal ${d.worstOf(*pedal)}", d.worstOf(*pedal) <= 1_300)
        assertTrue("slow ${d.worstOf(0x30, 0x3C, 0x09, 0xF9, 0x65)}", d.worstOf(0x30, 0x3C, 0x09, 0xF9, 0x65) <= 2_000)
        val spare = spare()
        assertTrue("all ${d.worstOf(*spare.second)}", d.worstOf(*spare.second) <= 3_300)
        // the two pressures the one in use stands for are only kept at hand (beta29)
        assertTrue("spare ${d.worstOf(*spare.first)}", d.worstOf(*spare.first) in 7_000L..11_000L)
    }

    /** The ROM's pressures nobody uses while its absolute one is there, and all the other addresses. */
    private fun spare(): Pair<IntArray, IntArray> {
        val out = (roles.getValue("mapRel").addresses + roles.getValue("mapRelSea").addresses).toSet()
        return read.filter { it in out }.toIntArray() to read.filter { it !in out }.toIntArray()
    }

    /** The knock card shows FBKC + FLKC: the ECU moves a pull from one to the other, so both are always of the same round. */
    @Test fun fbkcAndFlkcAreAlwaysOfTheSameRound() {
        val d = drive()
        d.run(30)
        val fbkc = roles.getValue("fbkc").addresses
        for (ask in d.asks) assertEquals(fbkc.all { it in ask }, 0x199 in ask)
        // strictly every second round
        d.asks.drop(1).forEachIndexed { i, ask -> assertEquals(i % 2 == 1, 0x199 in ask) }
        val age = d.p.ages(read, d.now).knock!!.toLong()
        assertTrue("$age", age == if (0x199 in d.asks.last()) 0L else wireMs(d.asks.last().size))
    }

    @Test fun aValueOfSeveralBytesIsNeverCut() {
        val d = drive()
        d.run(60)
        for (p in watched.filter { it.addresses.size > 1 }) for (ask in d.asks) assertEquals(p.id, 1, p.addresses.map { it in ask }.distinct().size)
        // and what is compared is of one round: the fine trims with the standard bytes
        for (ask in d.asks) {
            assertEquals(0x09 in ask, 0xFF697C in ask)
            assertEquals(0x0A in ask, 0xFF6980 in ask)
        }
    }

    /** An FBKC taken from a sibling ROM is believed only beside the standard byte (EngineGuard.livePull): 0x22 with it. */
    @Test fun aBorrowedFbkcBringsTheStandardByteAlong() {
        val sibling = roles.getValue("fbkc").copy(desc = kg.forester.sg.ssm.RomRaider.SIBLING_NOTE)
        val w = EngineGuard.wantsOf(roles + ("fbkc" to sibling), watched.map { if (it.id == "E39") sibling else it }, emptySet(), true, "mapAbs")
        assertTrue(EcuParams.KNOCK in w.knock)
        assertFalse(EcuParams.KNOCK in wants().knock)
    }

    /** Until the ROM's own pressure has given a sane value, the needle lives off the standard byte. */
    @Test fun thePressureOfTheNeedleIsTheOneThatWorks() {
        val d = drive(wants(pressure = null))
        d.run(5)
        assertTrue(d.p.everyRound(EcuParams.MAP))
        assertFalse(d.p.everyRound(0xFF64C8))
        // the absolute one out of its range, the relative one taken: that one is in every round
        val r = drive(wants(pressure = "mapRel"))
        r.run(5)
        assertTrue(r.p.everyRound(0xFF64CC))
        assertFalse(r.p.everyRound(0xFF64C8))
    }

    @Test fun theDriversTicksMoveUpButNotATemperature() {
        val egt = ext("P75", 0x4F, units = "°C")
        val roughness = ext("P148", 0x8D)
        val w = wants(ticked = setOf("P75", "P148"), list = watched + egt + roughness)
        assertTrue(0x8D in w.medium)
        assertTrue(0x4F in w.calm && 0x4F !in w.medium)
        assertFalse(0x8D in wants(list = watched + roughness).medium)
    }

    /** The starter's dip in the battery's voltage is under a second. */
    @Test fun theBatteryComesEveryRoundWhileTheEngineStands() {
        val d = Drive(SlowPoll(kline = true).also { it.wants = wants() }, read, ::wireMs, standing = true)
        d.run(10)
        assertTrue(d.asks.all { EcuParams.BATTERY in it })
        assertTrue(d.worstOf(EcuParams.BATTERY) <= 225)
    }

    /** After the stream or a job of the ECU's own: whatever is older than the limit is read in the first round. */
    @Test fun nothingOlderThanTheLimitIsShown() {
        val d = drive()
        d.run(10)
        val before = d.p.ages(read, d.now)
        assertTrue("${before.oldest}", before.oldest <= SlowPoll.RARE_MS)
        d.now += 4_000
        d.round()
        val rest = spare().second
        val ages = d.p.ages(read, d.now)
        assertTrue(rest.all { ages.of(it) <= SlowPoll.LIMIT_MIN_MS + 600 })
        d.now += SlowPoll.BREAK_MS + 100
        assertArrayEquals(read, d.round())
        assertEquals(0, d.p.ages(read, d.now).oldest)
    }

    /**
     * An ECU that lets requests pass, 28 of 100 short ones and more of the long (the A41009): a lost round no longer asks
     * for everything again, the longest request of all.
     */
    @Test fun aLostRoundIsFollowedByAShortOne() {
        val d = drive(SlowPoll.Wants(), base)
        repeat(5) { d.round() }
        repeat(3) { assertTrue(d.round(lost = true).size <= SlowPoll.KLINE_ROUND) }
        assertTrue(d.round().size <= SlowPoll.KLINE_ROUND)
    }

    /** «Щадящий обмен»: requests of eight with 250 ms of quiet before each, the needles about once a second instead of every 2.8 s. */
    @Test fun gentleExchangeHasTheNeedlesOnceASecond() {
        fun gentleMs(n: Int): Long { val parts = (n + 7) / 8; return parts * 277L + n * 4 * 10_000L / 4800 + 17 }
        assertTrue("before: ${gentleMs(60)}", gentleMs(60) > 2_600)
        val d = drive(round = SlowPoll.roundFor(8, gentle = true), msFor = ::gentleMs)
        d.run(60)
        assertTrue("${d.worstOf(0x0E, 0x15, 0xFF64C8)}", d.worstOf(0x0E, 0x15, 0xFF64C8) <= 1_100)
        assertTrue("${d.asks.drop(1).maxOf { it.size }}", d.asks.drop(1).all { it.size <= SlowPoll.GENTLE_ROUND })
        val (spare, rest) = spare()
        assertTrue("${d.worstOf(*rest)}", d.worstOf(*rest) <= 9_500)
        assertTrue("${d.worstOf(*spare)}", d.worstOf(*spare) <= 20_000)
    }

    @Test fun aRoundFitsWhatTheEcuTakesInOneRequest() {
        assertEquals(20, SlowPoll.roundFor(0, false))
        assertEquals(20, SlowPoll.roundFor(33, false))
        assertEquals(16, SlowPoll.roundFor(16, false))
        assertEquals(24, SlowPoll.roundFor(12, false))
        assertEquals(24, SlowPoll.roundFor(8, false))
        assertEquals(24, SlowPoll.roundFor(8, true))
    }

    /** The same litres for a drive whether the ECU is asked for everything or in turns: the air, the revs and the mixture are in every round. */
    @Test fun theTripsFuelIsTheSame() {
        fun maf(ms: Long) = 20.0 + 15.0 * kotlin.math.sin(ms / 700.0) + 8.0 * kotlin.math.sin(ms / 2_900.0)
        fun litres(d: Drive): Double {
            d.round()
            var last = d.now; var held = maf(last); var sum = 0.0
            while (d.now < 100_000L + 300_000L) {
                val ask = d.round()
                if (EcuParams.MAF_H in ask) held = maf(d.now)
                sum += held * (d.now - last)
                last = d.now
            }
            return sum / (d.now - 100_000L)
        }
        val turns = litres(drive())
        val whole = litres(Drive(SlowPoll(kline = true).also { it.round = 64 }, read, ::wireMs))
        assertEquals(1.0, turns / whole, 0.01)
    }

    /** A short round is a part of the whole list: five of them a second do not beat a stream of everything seven times a second. */
    @Test fun aShortRoundCountsForItsShare() {
        val p = SlowPoll(kline = true)
        assertEquals(1.0 / 3, p.share(read, IntArray(20)), 1e-6)
        assertEquals(1.0, p.share(read, read), 1e-6)
        val m = ModeScore()
        var t = 0L
        fun run(stream: Boolean, stepMs: Long, share: Double) { repeat((60_000 / stepMs).toInt()) { m.at("R", stream, t); m.sample(share); t += stepMs }; m.at("R", null, t) }
        run(stream = true, stepMs = 144, share = 1.0)
        run(stream = false, stepMs = 210, share = p.share(read, IntArray(20)))
        assertEquals(true, m.preferStream("R"))
        assertEquals(1.6, m.rate("R", false)!!, 0.1)
    }

    /** Ten readings make a hand-set bit's 0xFF junk: a byte carried over ten rounds is one of them. */
    @Test fun aCarriedByteIsNotAReading() {
        fun caps(vararg bits: Pair<Int, Int>) = ByteArray(48).also { b -> bits.forEach { (byte, bit) -> b[byte - 8] = (b[byte - 8].toInt() or (1 shl bit)).toByte() } }
        val h = HandBits { }
        val own = arrayOf(8 to 6, 8 to 0, 9 to 6, 9 to 4)
        h.setup(EcuInit("A41009", "2F04207006", caps(*own)), EcuInit("A41009", "2F04207006", caps(*own, 12 to 5)), base, emptyList(), emptyList())
        val d = drive(SlowPoll.Wants(), base)
        var fresh = 0
        repeat(200) {
            val ask = d.round()
            if (EcuParams.FUEL_LEVEL_V in ask) fresh++
            h.see(ask, ByteArray(ask.size) { -1 }, d.now)
            assertEquals("after $fresh readings", fresh < HandBits.READS, h.state(12 to 5) == HandBits.State.PROBING)
        }
        assertTrue(fresh >= HandBits.READS)
    }

    @Test fun theLogSaysHowOldAValueIs() {
        assertTrue(LogColumns.offered(widebandOn = false, turns = false).none { it.group == LogColumns.TURNS })
        val on = LogColumns.offered(widebandOn = false, turns = true).map { it.key }
        assertEquals(listOf("age_knock_ms", "age_timing_ms", "age_max_ms"), on.takeLast(3))
        val d = drive()
        d.run(5)
        val s = EcuParams.decode(read, ByteArray(read.size), 0L, ages = d.p.ages(read, d.now))
        assertEquals(0, s.ageMs(EcuParams.RPM_H, EcuParams.RPM_L))
        assertEquals(0, s.ageMs(0x123456)) // not read at all: none of the sample
        assertNotEquals(0, s.ages!!.oldest)
        assertEquals(0, EcuParams.decode(read, ByteArray(read.size), 0L).ageMs(EcuParams.COOLANT))
    }
}
