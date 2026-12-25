package kg.forester.sg

import kg.forester.sg.ssm.Elm327
import kg.forester.sg.ssm.ElmHabits
import kg.forester.sg.ssm.ElmObd
import kg.forester.sg.ssm.Obd2
import kg.forester.sg.ssm.ObdLink
import kg.forester.sg.ssm.ObdLinkMemo
import kg.forester.sg.ssm.ObdLinkNote
import kg.forester.sg.ssm.ObdPids
import kg.forester.sg.ssm.ObdSilence
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream

/**
 * OBD-II through an ELM327, the short cuts of beta28 and their way back: the engine unit asked by its own address, the
 * answer count after a request, the last connection's protocol; and a silent unit told in two requests.
 */
class ObdFastPathTest {
    /** A car on an ELM327: the engine unit and, if there is one, a gearbox that also answers what goes to everybody. */
    private class CarElm(val engine: Map<Int, String>, var gearbox: Map<Int, String> = emptyMap(), val bus: String = "A6") {
        var ownAddress = true
        var counts = true
        var on = true
        /** The bus answers when it is set by its number, without the search. */
        var alone = true
        val sent = ArrayList<String>()
        var saved = ElmHabits()
        private val can = bus.last() in '6'..'9'
        private var to = "7DF"
        private var set = "0"
        private val out = ArrayDeque<Int>()
        private val line = StringBuilder()
        private val input = object : InputStream() {
            override fun read(): Int = out.removeFirstOrNull() ?: -1
            override fun available() = out.size
        }
        private val output = object : OutputStream() {
            override fun write(b: Int) {
                if (b == '\r'.code) {
                    val cmd = line.toString(); line.clear(); sent += cmd
                    (answer(cmd) + "\r>").forEach { out.addLast(it.code) }
                } else line.append(b.toChar())
            }
        }

        fun obd(habits: ElmHabits = saved) = ElmObd(Elm327(input, output, Closeable { }), habits) { saved = it }

        /** The requests for data, without the ELM's own commands. */
        fun asked() = sent.filter { !it.startsWith("AT") }

        private fun answer(c: String): String = when {
            c == "ATZ" -> { to = "7DF"; "ELM327 v1.5" }
            c == "ATDPN" -> bus
            c.startsWith("ATSP") -> { set = c.removePrefix("ATSP"); "OK" }
            c.startsWith("ATSH") -> { to = c.removePrefix("ATSH"); "OK" }
            c.startsWith("AT") -> "OK"
            else -> data(c)
        }

        private fun data(c: String): String {
            val n = c.substringAfter(' ', "").toIntOrNull(16)
            if (n != null && !counts) return "?"
            if (!on || (set != "0" && !alone)) return "NO DATA"
            val pids = c.substringBefore(' ').drop(2).chunked(2).map { it.toInt(16) }
            val every = to == "7DF" || to == "DB33F1"
            val frames = (if (every) unit(gearbox, pids) else emptyList()) + (if (every || ownAddress) unit(engine, pids) else emptyList())
            return frames.take(n ?: 99).joinToString("\r").ifEmpty { "NO DATA" }
        }

        /** One unit's answer, a string per frame; a long one's length line goes with its first frame. */
        private fun unit(has: Map<Int, String>, pids: List<Int>): List<String> {
            val body = if (pids.size == 1 && pids[0] % 0x20 == 0) bitmap(has.keys, pids[0])
                else pids.mapNotNull { p -> has[p]?.let { "%02X".format(p) + it } }.joinToString("")
            if (body.isEmpty()) return emptyList()
            val h = "41$body"
            if (h.length <= 14 || !can) return listOf(h)
            return listOf("%03X\r0:%s".format(h.length / 2, h.take(12))) +
                h.drop(12).chunked(14).mapIndexed { i, s -> "%X:%s".format((i + 1) % 16, s.padEnd(14, '0')) }
        }

        private fun bitmap(has: Set<Int>, base: Int): String {
            if (has.none { it > base }) return ""
            var bits = 0L
            for (p in base + 1..base + 31) if (p in has) bits = bits or (1L shl (31 - (p - base - 1)))
            if (has.any { it > base + 31 }) bits = bits or 1L
            return "%02X%08X".format(base, bits)
        }
    }

    // rpm 1000, 50 km/h, throttle, manifold, coolant 83, intake 30
    private val engine = mapOf(0x0C to "0FA0", 0x0D to "32", 0x11 to "40", 0x0B to "28", 0x05 to "7B", 0x0F to "46")

    private fun started(car: CarElm): Pair<ElmObd, Obd2> {
        val link = car.obd()
        assertTrue(link.open())
        val o = Obd2(link)
        assertTrue(o.init())
        car.sent.clear()
        return link to o
    }

    @Test fun theEngineIsAskedAloneWithTheCountOfItsLines() {
        val car = CarElm(engine, gearbox = mapOf(0x0D to "00"))
        val (_, o) = started(car)
        val s = o.poll(1_000)!!
        assertEquals(1000, s.rpm)
        assertEquals(50, s.speedKmh) // the engine's, not the gearbox's
        assertEquals(83, s.coolantC)
        assertEquals(30, s.intakeC)
        // six PIDs, 14 bytes: a first frame of 6 and two of 7
        assertTrue(car.asked().toString(), car.asked().single().endsWith(" 3"))
        assertEquals(ElmHabits("6"), car.saved)
    }

    @Test fun thirdPartyAddressesOnTwentyNineBits() {
        val car = CarElm(engine, bus = "A7")
        val link = car.obd()
        assertTrue(link.open())
        val o = Obd2(link)
        assertTrue(o.init())
        assertTrue("ATSHDA10F1" in car.sent && "ATCRA18DAF110" in car.sent)
        assertEquals(1000, o.poll(1_000)!!.rpm)
        // the codes go to every unit
        link.request(byteArrayOf(0x03))
        assertEquals(listOf("ATSHDB33F1", "ATAR", "03"), car.sent.takeLast(3))
    }

    @Test fun aCountTheAdapterDoesNotTakeIsDroppedForThisCar() {
        val car = CarElm(engine).apply { counts = false }
        val (link, o) = started(car)
        assertEquals(1000, o.poll(1_000)!!.rpm) // no value lost over it
        assertTrue(link.habits.noCount && car.saved.noCount)
        car.sent.clear()
        assertEquals(1000, o.poll(1_200)!!.rpm)
        assertFalse(car.asked().any { ' ' in it })
        // the next connection starts with it
        car.sent.clear()
        val next = Obd2(car.obd().also { it.open() }).also { it.init() }
        next.poll(1_000)
        assertFalse(car.asked().any { ' ' in it })
    }

    @Test fun anEngineThatDoesNotKnowItsAddressIsAskedWithTheRest() {
        val car = CarElm(engine).apply { ownAddress = false }
        val (link, o) = started(car)
        assertTrue(link.habits.noAddress)
        assertEquals(1000, o.poll(1_000)!!.rpm)
        assertEquals(1000, o.poll(1_200)!!.rpm)
        assertFalse(car.asked().any { ' ' in it }) // how many lines come is learned first
        car.sent.clear()
        assertEquals(1000, o.poll(1_400)!!.rpm)
        assertTrue(car.asked().toString(), car.asked().single().endsWith(" 3"))
        // the gearbox wakes up and answers first: its line may not take the engine's place in the count
        car.gearbox = mapOf(0x0D to "00")
        for (t in listOf(1_600L, 1_800L, 2_000L, 2_200L)) {
            val s = o.poll(t)!!
            assertEquals(1000, s.rpm)
            assertEquals(50, s.speedKmh)
        }
        assertTrue(car.asked().last().endsWith(" 4"))
        assertFalse(link.habits.noCount)
    }

    @Test fun anAddressThatStopsAnsweringIsGivenUp() {
        val car = CarElm(engine)
        val (link, o) = started(car)
        assertNotNull(o.poll(1_000))
        car.ownAddress = false
        assertNull(o.poll(1_200)) // two requests: it may as well be the key
        assertFalse(link.habits.noAddress)
        assertEquals(1000, o.poll(1_400)!!.rpm)
        assertTrue(car.saved.noAddress)
        assertEquals(1000, o.poll(1_600)!!.rpm)
    }

    @Test fun aSilentUnitIsTwoRequestsNotARound() {
        for (bus in listOf("A6", "A3")) {
            val car = CarElm(engine, bus = bus)
            val (link, o) = started(car)
            assertNotNull(o.poll(1_000))
            car.on = false
            car.sent.clear()
            assertNull(o.poll(1_200))
            assertEquals(bus, 2, car.asked().size)
            repeat(4) { assertNull(o.poll(1_400L + it)) }
            // the key turned back: nothing was given up over the silence, and what went off doesn't come back by itself
            o.forget()
            car.on = true
            assertEquals(1000, o.poll(2_000)!!.rpm)
            assertFalse(link.habits.noCount || link.habits.noAddress)
        }
    }

    @Test fun aGaugeOnlyAnotherUnitHasKeepsEveryoneAsked() {
        // the fuel level is the gearbox's (or a body unit's) here: up to beta27 it was shown, so it stays
        val car = CarElm(engine, gearbox = mapOf(0x0D to "00", 0x2F to "80"))
        val (_, o) = started(car)
        o.poll(1_000)
        assertEquals(50.2f, o.poll(1_200)!!.fuelLevelPct!!, 0.1f) // its turn among the slow ones
        assertFalse(car.sent.any { it == "ATSH7E0" })
    }

    // ---- the last connection's protocol

    @Test fun theSavedProtocolIsTriedAloneAndWithoutAnotherReset() {
        val car = CarElm(engine, bus = "A3").apply { saved = ElmHabits("3") }
        val link = car.obd()
        assertTrue(link.openSaved(fresh = true))
        assertTrue("ATSP3" in car.sent)
        assertFalse("ATZ" in car.sent || "ATSP0" in car.sent || "ATDPN" in car.sent)
        assertEquals("ELM327, OBD-II (ISO 9141)", link.name)
        // nothing known: nothing sent, the usual way
        car.sent.clear()
        assertFalse(car.obd(ElmHabits()).openSaved(fresh = true))
        assertTrue(car.sent.isEmpty())
    }

    @Test fun aSavedProtocolThatFailsTwiceIsSearchedForAgain() {
        val car = CarElm(engine, bus = "A3").apply { saved = ElmHabits("3"); alone = false }
        for (n in 1..2) {
            val link = car.obd()
            assertFalse(link.openSaved(fresh = false))
            assertTrue(link.open()) // the way of 1.0-beta27
            assertEquals(n, car.saved.savedFails)
        }
        car.sent.clear()
        assertFalse(car.obd().openSaved(fresh = false))
        assertTrue(car.sent.isEmpty())
    }

    @Test fun theMemoPerAdapter() {
        var text = ""
        fun note(key: String) = ObdLinkNote(key, { text }, { text = it })
        val a = note("bt 00:11")
        assertFalse(a.memo.obdFirst(other = true, subaru = false)) // the first connection as it was
        a.habits(ElmHabits("3", noCount = true))
        assertTrue(note("bt 00:11").memo.obdFirst(other = true, subaru = false))
        // a car with no VIN: twice silent to SSM
        assertFalse(a.memo.obdFirst(other = false, subaru = false))
        a.ssmSilent(); a.ssmSilent()
        assertTrue(note("bt 00:11").memo.obdFirst(other = false, subaru = false))
        assertFalse(a.memo.obdFirst(other = false, subaru = true))
        assertEquals(ObdLinkMemo(), note("bt 22:33").memo)
        // the car's name: first learned, then another one's
        assertFalse(a.car("ecu:ECM 1"))
        assertFalse(a.car("ecu:ECM 1"))
        assertFalse(a.car(null))
        assertEquals(ObdLinkMemo(ElmHabits("3", noCount = true), 2, "ecu:ECM 1"), note("bt 00:11").memo)
        assertTrue(a.car("ecu:ECM 2"))
        // the VIN came this time, and the next time it did not: the same car all along
        assertFalse(a.car("vin:JF1AA00000X000001"))
        assertFalse(a.car("ecu:ECM 2"))
        assertFalse(a.car("vin:JF1AA00000X000001"))
        assertTrue(a.car("vin:JF1AA00000X000002"))
        assertEquals(0, a.memo.alone)
        // an SSM ECU on it: nothing of that holds
        note("wifi 192.168.0.10").habits(ElmHabits("6"))
        a.ssmAnswered()
        assertEquals(ObdLinkMemo(), note("bt 00:11").memo)
        assertEquals("6", note("wifi 192.168.0.10").memo.habits.protocol)
        repeat(20) { note("bt $it").habits(ElmHabits("6")) }
        assertEquals(ObdLinkMemo.KEEP, text.lines().size)
    }

    @Test fun theProtocolByItsName() {
        assertEquals("6", ElmObd.protocolOf("A6"))
        assertEquals("3", ElmObd.protocolOf("3"))
        assertNull(ElmObd.protocolOf("?"))
        assertNull(ElmObd.protocolOf(null))
        assertEquals("6", ElmObd.protocolNamed("AUTO, ISO 15765-4 (CAN 11/500)"))
        assertEquals("9", ElmObd.protocolNamed("ISO 15765-4 (CAN 29/250)"))
        assertEquals("3", ElmObd.protocolNamed("AUTO, ISO 9141-2"))
        assertEquals("5", ElmObd.protocolNamed("ISO 14230-4 (KWP FAST)"))
        assertEquals("", ElmObd.protocolNamed("?"))
    }

    // ---- the answer's lines

    @Test fun linesOfAnAnswer() {
        assertEquals(1, ElmObd.linesOf(listOf(0x0C, 0x0D))) // 6 bytes
        assertEquals(1, ElmObd.linesOf(listOf(0x0C, 0x10))) // 7: still a single frame
        assertEquals(2, ElmObd.linesOf(listOf(0x0C, 0x0D, 0x05))) // 8
        assertEquals(2, ElmObd.linesOf(listOf(0x0C, 0x10, 0x34))) // 12
        assertEquals(3, ElmObd.linesOf(listOf(0x0C, 0x0D, 0x11, 0x0B, 0x05, 0x0F))) // 14
        assertEquals(0, ElmObd.linesOf(listOf(0x0C, 0xFE)))
        assertEquals(3, ElmObd.lineCount("SEARCHING...\r410D32\r008\r0:410C0FA00D32\r1:055A0000000000"))
    }

    private fun b(vararg x: Int) = ByteArray(x.size) { x[it].toByte() }

    @Test fun aFrameBetweenTheLinesOfALongAnswer() {
        val f = ElmObd.frames("008\r0:410C0FA00D32\r410D00\r1:055A0000000000")!!
        assertEquals(2, f.size)
        assertArrayEquals(b(0x41, 0x0D, 0x00), f[0])
        assertArrayEquals(b(0x41, 0x0C, 0x0F, 0xA0, 0x0D, 0x32, 0x05, 0x5A), f[1])
    }

    @Test fun twoLongAnswersMixedGiveNothingRatherThanAWrongNumber() {
        assertNull(ElmObd.frames("008\r0:410C0FA00D32\r008\r0:410C00000D00\r1:055A0000000000\r1:05280000000000"))
        // a digit lost on the way
        assertNull(ElmObd.frames("008\r0:410C0FA00D3\r1:055A0000000000"))
        assertNull(ElmObd.frames("410C0FA"))
        // a line missing in the middle
        assertNull(ElmObd.frames("014\r0:410C0FA00D32\r2:055A0000000000"))
        // the short answer to mode 04 is no length
        assertArrayEquals(b(0x44), ElmObd.frames("44")!!.single())
    }

    // ---- the poll's order

    /** A K-line unit: a PID a request, [dead] ones listed and never answered. */
    private class KLine(val pids: Set<Int>, val dead: Set<Int> = emptySet()) : ObdLink {
        override val name = "test"
        override val isCan = false
        val asked = ArrayList<Int>()
        override fun request(req: ByteArray): List<ByteArray>? {
            if (req[0].toInt() != 1) return null
            val p = req[1].toInt() and 0xFF
            if (p % 0x20 == 0) {
                var bits = 0L
                for (x in pids) if (x in p + 1..p + 32) bits = bits or (1L shl (31 - (x - p - 1)))
                return listOf(byteArrayOf(0x41, p.toByte(), (bits shr 24).toByte(), (bits shr 16).toByte(), (bits shr 8).toByte(), bits.toByte()))
            }
            asked += p
            if (p in dead) return null
            return listOf(byteArrayOf(0x41, p.toByte()) + ByteArray(ObdPids.LEN[p] ?: 1) { 0x50 })
        }
        override fun close() {}
    }

    @Test fun theCoolantAndTheLambdaTakeEveryOtherTurn() {
        val slow = setOf(0x05, 0x0F, 0x33, 0x07, 0x2F, 0x04, 0x34, 0x24)
        val car = KLine(slow + setOf(0x0C, 0x0D, 0x20))
        val o = Obd2(car).also { assertTrue(it.init()) }
        repeat(40) { o.poll(1_000L + it * 1_500L) }
        assertEquals(10, car.asked.count { it == 0x05 }) // one in ten before: 4
        assertEquals(10, car.asked.count { it == 0x34 })
        assertEquals(0, car.asked.count { it == 0x24 }) // the same sensor's other PID
        for (p in listOf(0x0F, 0x33, 0x07, 0x2F, 0x04)) assertEquals(4, car.asked.count { it == p })
        // still one slow request a round
        assertEquals(40 * 3, car.asked.size)
        // 34 is listed and dead: 24 gives the lambda
        val other = KLine(slow + setOf(0x0C, 0x0D, 0x20), dead = setOf(0x34))
        val p = Obd2(other).also { it.init() }
        repeat(40) { p.poll(1_000L + it * 1_500L) }
        assertTrue(other.asked.count { it == 0x24 } >= 4)
        assertNotNull(p.poll(99_000)!!.lambda)
    }

    @Test fun twoDeadPidsSideBySideDoNotHideTheRest() {
        val dead = HashSet<Int>()
        val car = KLine(setOf(0x0C, 0x0D, 0x0E, 0x10, 0x11, 0x0B), dead)
        val o = Obd2(car).also { it.init() }
        o.poll(1_000)
        // two of the fast ones stop answering for good
        val order = car.asked.distinct()
        dead += order[1]; dead += order[2]
        repeat(6) { o.poll(2_000L + it * 1_000L) }
        car.asked.clear()
        o.poll(9_000)
        assertTrue(order.last() in car.asked)
    }

    // ---- when the values go

    @Test fun theValuesOfASilentUnitGoInTwoSecondsOrARoundAndAHalf() {
        val can = ObdSilence()
        for (t in 1_000L..3_000L step 200L) assertFalse(can.good(t))
        assertFalse(can.silent(4_200)) // 1.2 s: a dropout
        assertTrue(can.silent(5_100))
        assertFalse(can.silent(6_000)) // once
        assertTrue(can.good(7_000)) // they are back
        assertFalse(can.good(7_200))
        // an ISO 9141 car with a round of 2 s: its values are 2 s old all the time, 2.5 s is no silence
        val slow = ObdSilence()
        for (t in 1_000L..9_000L step 2_000L) slow.good(t)
        assertFalse(slow.silent(11_500))
        assertTrue(slow.silent(12_100))
        // never answered: nothing to take off
        assertFalse(ObdSilence().silent(60_000))
    }
}
