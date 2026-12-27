package kg.forester.sg

import com.hoho.android.usbserial.driver.UsbSerialPort
import kg.forester.sg.service.PacedStart
import kg.forester.sg.service.StartPace
import kg.forester.sg.ssm.KklTransport
import kg.forester.sg.ssm.SendPace
import kg.forester.sg.ssm.SsmClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The three ways to send a stream's start to an ECU that loses bytes, and how the app settles on one. */
class StartPaceTest {
    private val rom = "2F04207006"

    private fun drive(p: StartPace, starts: Int, rnd: Random, chance: (SendPace) -> Double): Map<SendPace, Int> {
        val used = HashMap<SendPace, Int>()
        repeat(starts) {
            val w = p.next(rom)
            used.merge(w, 1, Int::plus)
            p.result(rom, w, rnd.nextDouble() < chance(w))
        }
        return used
    }

    @Test fun eachWayGetsItsTurns() {
        val p = StartPace()
        val first = (1..9).map { p.next(rom).also { w -> p.result(rom, w, true) } }
        SendPace.entries.forEach { w -> assertEquals(3, first.count { it == w }) }
    }

    /** What the logs give for the usual way (6 of 10) against a gap that would save nearly all of them. */
    @Test fun theBetterWayIsFoundInADriveOrTwo() {
        var right = 0
        repeat(200) { seed ->
            val p = StartPace()
            drive(p, 120, Random(seed)) { if (it == SendPace.SPACED) 0.95 else 0.6 }
            if (p.best(rom) == SendPace.SPACED) right++
        }
        assertTrue("$right of 200", right >= 190)
    }

    @Test fun aWayThatNeverWorksCostsFiveStarts() {
        val p = StartPace()
        val used = drive(p, 300, Random(1)) { if (it == SendPace.TWO_STOP) 0.0 else 0.6 }
        assertEquals(StartPace.HOPELESS, used[SendPace.TWO_STOP])
    }

    @Test fun noDifferenceKeepsTheUsualWay() {
        val p = StartPace()
        SendPace.entries.forEach { w -> repeat(20) { p.result(rom, w, it % 5 < 3) } }
        assertEquals(SendPace.USUAL, p.best(rom))
    }

    @Test fun keptOverDrivesAndPerRom() {
        var saved = ""
        val p = StartPace(save = { saved = it })
        repeat(20) { p.result(rom, SendPace.USUAL, it % 2 == 0); p.result(rom, SendPace.SPACED, true) }
        val again = StartPace(load = { saved })
        assertEquals(SendPace.SPACED, again.best(rom))
        assertEquals(SendPace.USUAL, again.best("2F04207406"))
        assertTrue(again.describe(rom), again.describe(rom).startsWith("as usual 10 of 20, 2 stop bits 0 of 0, a gap after each byte 20 of 20"))
        // what isn't its own is passed over
        assertEquals(SendPace.USUAL, StartPace(load = { "x;=;$rom=u:9/3,q:1/2,g:/" }).best(rom))
    }

    /** Z259PJUQ, 2026-12-27: 7 of 14 as usual, 13 of 13 and 13 of 13 the others. */
    @Test fun aWayFarBehindIsLeftAlone() {
        val p = StartPace(load = { "$rom=u:8/16,s:16/16,g:16/16" })
        val used = drive(p, 100, Random(1)) { if (it == SendPace.USUAL) 0.5 else 1.0 }
        assertEquals(null, used[SendPace.USUAL])
        assertEquals("the two good ones are both kept in sight", 2, used.size)
        // the good one goes bad (another cable): the usual one gets its turns again
        val later = drive(p, 400, Random(2)) { if (it == SendPace.USUAL) 0.5 else 0.4 }
        assertTrue("$later", (later[SendPace.USUAL] ?: 0) > 20)
    }

    @Test fun theCountsStayFresh() {
        val p = StartPace()
        repeat(StartPace.KEPT) { p.result(rom, SendPace.SPACED, true) }
        assertEquals(SendPace.SPACED, p.best(rom))
        repeat(StartPace.KEPT) { p.result(rom, SendPace.SPACED, false) }
        assertFalse(p.best(rom) == SendPace.SPACED)
    }

    private fun PacedStart.begin(engineOn: Boolean = true, whole: Boolean = true) = begin(rom, lossy = true, paces = true, engineOn = engineOn, whole = whole)

    @Test fun onlyWhereItCanHelp() {
        val p = PacedStart(StartPace(load = { "$rom=u:1/20,s:1/20,g:20/20" })) { }
        assertEquals("an ECU that loses nothing", SendPace.USUAL, p.begin(rom, lossy = false, paces = true, engineOn = true, whole = true))
        assertEquals("a cable that can't", SendPace.USUAL, p.begin(rom, lossy = true, paces = false, engineOn = true, whole = true))
        assertEquals("the engine stopped", SendPace.USUAL, p.begin(engineOn = false))
        assertEquals("the short list goes the way found best", SendPace.SPACED, p.begin(whole = false))
    }

    @Test fun theKeyTurnedOffCountsForNothing() {
        var saved = ""
        val p = PacedStart(StartPace(save = { saved = it })) { }
        repeat(3) { p.begin(); p.end(false) }
        p.forget()
        p.begin(); p.end(true)
        assertEquals(1, Regex("/(\\d+)").findAll(saved).sumOf { it.groupValues[1].toInt() })
        // let pass and then answered: lost bytes
        p.begin(); p.end(false); p.begin(); p.end(true)
        assertEquals(3, Regex("/(\\d+)").findAll(saved).sumOf { it.groupValues[1].toInt() })
        // five in a row are a mute
        repeat(5) { p.begin(); p.end(false) }
        p.begin(); p.end(true)
        assertEquals(4, Regex("/(\\d+)").findAll(saved).sumOf { it.groupValues[1].toInt() })
    }

    @Test fun theCountsAreToldEveryTenStarts() {
        val told = mutableListOf<String>()
        val p = PacedStart(StartPace()) { told += it }
        repeat(30) { p.begin(); p.end(true) }
        assertEquals(3, told.size)
        assertEquals("fast poll: starts answered on ROM $rom: as usual 10 of 10, 2 stop bits 10 of 10, a gap after each byte 10 of 10; used: as usual", told.last())
    }

    /** A drive has few starts: up to beta31 the ones let pass at its end were in no line of the log. */
    @Test fun aStartLetPassIsToldAtOnce() {
        val told = mutableListOf<String>()
        val p = PacedStart(StartPace()) { told += it }
        p.begin(); p.end(true)
        assertEquals("answered at once: nothing to tell", 0, told.size)
        // the one let pass is counted with the next answered, which goes the same way
        p.begin(); p.end(false); p.begin(); p.end(true)
        assertEquals(1, told.size)
        assertTrue(told[0], told[0].contains("as usual 1 of 1, 2 stop bits 1 of 2, a gap after each byte 0 of 0"))
    }

    /** What the cable is told and given: [writes] with the time of each, [stops] the stop bits as they were set. */
    private class Cable {
        val writes = mutableListOf<Pair<Long, ByteArray>>()
        val stops = mutableListOf<Int>()
        val port: UsbSerialPort = java.lang.reflect.Proxy.newProxyInstance(
            UsbSerialPort::class.java.classLoader, arrayOf(UsbSerialPort::class.java),
        ) { _, m, args ->
            when (m.name) {
                "setParameters" -> { stops += args!![2] as Int; null }
                "write" -> { writes += System.nanoTime() to (args!![0] as ByteArray).copyOf(); null }
                else -> when (m.returnType) { java.lang.Boolean.TYPE -> false; Integer.TYPE -> 0; else -> null }
            }
        } as UsbSerialPort
    }

    @Test fun theBytesAreTheSameWhicheverWay() {
        val addrs = IntArray(10) { 0x08 + it }
        val sent = SendPace.entries.map { way ->
            val c = Cable()
            val t = KklTransport(c.port, paces = true)
            assertTrue(SsmClient(t).startStream(addrs, way) { })
            if (way == SendPace.SPACED) {
                assertEquals(37, c.writes.size)
                val gaps = c.writes.zipWithNext { a, b -> (b.first - a.first) / 1_000_000.0 }
                assertTrue("never closer than a byte takes: ${gaps.min()}", gaps.min() >= SendPace.BYTE_MS - 0.1)
            } else assertEquals(1, c.writes.size)
            assertEquals(if (way == SendPace.TWO_STOP) listOf(UsbSerialPort.STOPBITS_2) else emptyList<Int>(), c.stops)
            c.writes.flatMap { it.second.toList() }
        }
        assertEquals(sent[0], sent[1])
        assertEquals(sent[0], sent[2])
    }

    @Test fun theStopLeavesTheStopBitsAndTheNextRequestPutsThemBack() {
        val c = Cable()
        val t = KklTransport(c.port, paces = true)
        val s = SsmClient(t)
        assertTrue(s.startStream(intArrayOf(8, 9), SendPace.TWO_STOP) { })
        s.stopStream()
        assertEquals(listOf(UsbSerialPort.STOPBITS_2), c.stops)
        assertTrue(s.startStream(intArrayOf(8, 9), SendPace.USUAL) { })
        assertEquals(listOf(UsbSerialPort.STOPBITS_2, UsbSerialPort.STOPBITS_1), c.stops)
    }

    @Test fun anotherCableIsSentToAsBefore() {
        val c = Cable()
        assertFalse(KklTransport(c.port).paces)
        assertTrue(SsmClient(KklTransport(c.port)).startStream(intArrayOf(8, 9), SendPace.SPACED) { })
        assertEquals(1, c.writes.size)
        assertTrue(c.stops.isEmpty())
    }
}
