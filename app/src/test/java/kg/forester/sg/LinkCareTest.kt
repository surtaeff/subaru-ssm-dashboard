package kg.forester.sg

import kg.forester.sg.service.GentleConnect
import kg.forester.sg.service.GpsRetry
import kg.forester.sg.service.MuteLadder
import kg.forester.sg.service.StreamRestarts
import kg.forester.sg.service.UnitPower
import kg.forester.sg.ssm.KLineTransport
import kg.forester.sg.ssm.PollTiming
import kg.forester.sg.ssm.SsmClient
import kg.forester.sg.ssm.SsmTransport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An engine unit that answers requests of up to [limit] addresses, and none at all while [mute]. */
private class Ecu(var limit: Int = 64) : SsmTransport {
    override val name = "fake"
    override val isCan = false
    var requests = 0
    var mute = false
    override fun exchange(dest: Int, body: ByteArray): ByteArray? {
        requests++
        val n = (body.size - 2) / 3
        if (mute || n > limit) return null
        return byteArrayOf(0xE8.toByte()) + ByteArray(n) { (body[4 + it * 3].toInt() and 0xFF).toByte() }
    }
    override fun close() {}
}

/**
 * A K-line whose ECU answers [answerBytes] of each answer only (a slow answer cut off by the timeout), or streams by
 * itself what an earlier run asked for until any request comes.
 */
private class SlowLine : KLineTransport() {
    override val name = "fake KKL"
    override val quickAnswers get() = true
    @Volatile var answerBytes = Int.MAX_VALUE
    @Volatile var leftover = false
    val sentBodies = mutableListOf<ByteArray>()
    private val pump = Thread {
        while (true) {
            Thread.sleep(20)
            if (leftover) onBytes(frame(byteArrayOf(0xE8.toByte(), 0x11, 0x22, 0x33)))
        }
    }.apply { isDaemon = true; start() }

    override fun writeRaw(packet: ByteArray) {
        onBytes(packet)
        val body = packet.copyOfRange(4, packet.size - 1)
        sentBodies += body
        leftover = false
        when (body[0]) {
            0xBF.toByte() -> onBytes(frame(byteArrayOf(0xFF.toByte()) + ByteArray(8) { 0x20 }))
            0xA8.toByte() -> if (body.size > 2) {
                val f = frame(byteArrayOf(0xE8.toByte()) + ByteArray((body.size - 2) / 3) { k -> body[4 + k * 3] })
                onBytes(f.copyOf(minOf(f.size, answerBytes)))
            }
        }
    }

    fun frame(body: ByteArray): ByteArray {
        val f = byteArrayOf(0x80.toByte(), 0xF0.toByte(), SsmClient.ECU.toByte(), body.size.toByte()) + body + 0
        f[f.size - 1] = KLineTransport.checksum(f, f.size - 1)
        return f
    }

    override fun close() {}
}

class LinkCareTest {
    private val rom = "2F04207006"

    // ---- the mute ladder

    @Test fun stepsThatNeverWorkAreDroppedForTheRom() {
        val l = MuteLadder()
        assertEquals(MuteLadder.Step.values().toList(), l.steps(rom))
        // the A41009: only the line held low ever brings it back
        repeat(2) {
            l.done(rom, MuteLadder.Step.RESEND, false)
            l.done(rom, MuteLadder.Step.INIT, false)
            l.done(rom, MuteLadder.Step.LINE_LOW, true)
        }
        assertEquals(listOf(MuteLadder.Step.LINE_LOW), l.steps(rom))
        // another ECU keeps all of them
        assertEquals(3, l.steps("3C04504316").size)
    }

    @Test fun aStepThatWorkedOnceStays() {
        val l = MuteLadder()
        l.done(rom, MuteLadder.Step.RESEND, true)
        repeat(5) { l.done(rom, MuteLadder.Step.RESEND, false) }
        l.done(rom, MuteLadder.Step.INIT, false)
        assertEquals(MuteLadder.Step.values().toList(), l.steps(rom))
        // the line held low stays even when it has failed (an ECU that is really gone fails all of them)
        repeat(5) { l.done("X", MuteLadder.Step.LINE_LOW, false) }
        assertTrue(MuteLadder.Step.LINE_LOW in l.steps("X"))
    }

    // ---- the ignition, as the head unit tells it

    @Test fun accOffIsTheKeyUntilAccOnOrTheEcuAnswers() {
        var now = 1_000_000L
        val p = UnitPower { now }
        assertFalse(p.keyOff(3000))
        p.accOff()
        assertTrue(p.keyOff(3000))
        p.accOn()
        assertFalse(p.keyOff(3000))
        p.accOff()
        now += 60_000
        p.ecuAnswered()
        assertFalse(p.keyOff(3000))
    }

    @Test fun theScreenOffCountsOnlyNextToTheSilence() {
        var now = 1_000_000L
        val p = UnitPower { now }
        p.screenOff()
        // the ECU fell silent 2 s after the screen went off: the key
        now += 5_000
        assertTrue(p.keyOff(3_000))
        // still silent a minute on: still the key; two minutes on the line gets its reset after all (a real mute next
        // to the screen going off)
        now += 60_000
        assertTrue(p.keyOff(63_000))
        now += 60_000
        assertFalse(p.keyOff(123_000))
        // the screen off while driving, a mute minutes later: not the key
        now += 10 * 60_000L
        assertFalse(p.keyOff(3_000))
        // ACC off holds as long as nothing says otherwise
        p.accOff()
        now += 3_600_000L
        assertTrue(p.keyOff(3_600_000L))
        p.accOn()
        p.screenOn()
        now = 2_000_000L
        assertFalse(p.keyOff(1_000))
    }

    @Test fun gentleOnlyForAKnownSsm2Car() {
        assertTrue(GentleConnect.on(true, rom))
        assertFalse(GentleConnect.on(true, ""))
        assertFalse(GentleConnect.on(false, rom))
    }

    // ---- review fixes (link review, 1.0-beta20)

    @Test fun anAccOffTheEcuAnsweredAfterIsNotTheKey() {
        var now = 1_000_000L
        val p = UnitPower { now }
        // a unit that sends ACC off while driving: the ECU goes on answering
        p.accOff()
        now += 500
        // an answer already on its way when it came: still the key
        p.ecuAnswered()
        assertTrue(p.keyOff(0))
        now += UnitPower.ANSWER_AFTER_MS
        p.ecuAnswered()
        // a mute ten minutes later is a mute: its recovery runs, no «ignition off» for the rest of the drive
        now += 600_000
        assertFalse(p.keyOff(3_000))
        // a real key-off: ACC off and no answer after it, for as long as it lasts
        p.accOff()
        now += 3_600_000L
        assertTrue(p.keyOff(3_600_000L))
        // the screen off while driving (a screen saver), the ECU answering on: forgotten the same way
        p.accOn()
        p.screenOff()
        now += 3_000
        p.ecuAnswered()
        now += 5_000
        assertFalse(p.keyOff(1_000))
    }

    @Test fun aMuteNothingBroughtBackTeachesTheLadderNothing() {
        val l = MuteLadder()
        val allSilent = MuteLadder.Step.values().map { it to false }
        // two key-offs on a unit that says nothing about ACC: every step silent, the ECU gone
        repeat(2) { l.episode(rom, allSilent) }
        assertEquals(MuteLadder.Step.values().toList(), l.steps(rom))
        // a mute the line held low brought back: the cheaper steps that failed in it count
        repeat(2) { l.episode(rom, listOf(MuteLadder.Step.RESEND to false, MuteLadder.Step.INIT to false, MuteLadder.Step.LINE_LOW to true)) }
        assertEquals(listOf(MuteLadder.Step.LINE_LOW), l.steps(rom))
    }

    @Test fun gentleHoldsOnlyWhileTheCableIsHeardOnTheLine() {
        assertTrue(GentleConnect.holds(true, 0))
        assertTrue(GentleConnect.holds(true, GentleConnect.ECHOLESS_ROUNDS - 1))
        // no echo round after round: another cable on the same chip, an SSM1 car, an ELM327: the search goes on
        assertFalse(GentleConnect.holds(true, GentleConnect.ECHOLESS_ROUNDS))
        assertFalse(GentleConnect.holds(false, 0))
    }

    private fun source(path: String) = java.io.File("src/main/java/kg/forester/sg/$path").readText()

    @Test fun theMuteAndAccFixesAreWiredIn() {
        val svc = source("service/EcuService.kt")
        // every sample from the car tells UnitPower the ignition is on
        val snap = svc.substring(svc.indexOf("private fun onSnapshot("), svc.indexOf("private fun extras("))
        assertTrue(snap.contains("UnitPower.state.ecuAnswered()"))
        // a second mute with no poll answered since the last recovery reconnects
        val ends = svc.substring(svc.indexOf("suspend fun muteEnds()"), svc.indexOf("try { while (scope.isActive && failures < 5"))
        assertTrue(ends.contains("if (recoveredAtCycle == cycle)"))
        assertTrue(ends.contains("recoveredAtCycle = cycle"))
        // the ladder learns per episode, and no line held low after an ACC off that came during the cheap steps
        val rec = svc.substring(svc.indexOf("private suspend fun recoverMute("), svc.indexOf("private fun initAgain("))
        assertTrue(rec.contains("muteLadder.episode(rom, results)"))
        assertFalse(rec.contains("muteLadder.done("))
        assertTrue(rec.contains("step == MuteLadder.Step.LINE_LOW && UnitPower.state.keyOff("))
    }

    @Test fun theGentleConnectFailSafeIsWiredIn() {
        val svc = source("service/EcuService.kt")
        // gentle mode: levels, SSM1 and the ELM327 question go by GentleConnect.holds
        assertTrue(svc.contains("if (!GentleConnect.holds(levelsKept, noEchoRounds)) transport.setLineMode(lineMode)"))
        assertTrue(svc.contains("!p1Kkl.openPort13 && !GentleConnect.holds(gentle, noEchoRounds)"))
        assertTrue(svc.contains("GentleConnect.on(s.gentleConnect, s.lastRomId) && elmAskAgain != id"))
        // a car marked as another make gets its K-line OBD-II try on a KKL although a Subaru's ROM is remembered
        assertTrue(svc.contains("(Repo.settings.lastRomId.isEmpty() || kg.forester.sg.data.CarKind.other.value)"))
    }

    // ---- a silent stream restart that was the key after all

    @Test fun aRestartTheEcuNeverCameBackFromIsTakenBack() {
        val store = HashMap<String, Map<String, Long>>()
        val r = StreamRestarts(load = { store["k"] ?: emptyMap() }, save = { store["k"] = it }, clock = { 1_000_000L })
        assertEquals(1, r.silent(rom, run = 0, frameSeen = true, ignored = 3))
        r.forget(rom)
        assertEquals(3000L, r.tcuGapMs(rom, 3))
        r.streamed(rom)
        assertEquals(1, r.silent(rom, run = 0, frameSeen = true, ignored = 3))
        r.streamed(rom)
        assertEquals(2, r.silent(rom, run = 0, frameSeen = true, ignored = 3))
        assertEquals(setOf(rom), store["k"]!!.keys)
        // the second one was a key-off: the stream stays on for the next drive
        r.forget(rom)
        assertFalse(r.off(rom))
        assertTrue(store["k"]!!.isEmpty())
        // a frame since: nothing pending to take back
        r.streamed(rom)
        r.forget(rom)
        assertEquals(20_000L, r.tcuGapMs(rom, 3))
    }

    // ---- GPS

    @Test fun gpsWaitsLongerEachTimeAndNotAtAllWithLocationOff() {
        val g = GpsRetry()
        // fixes come: nothing to do
        assertEquals(GpsRetry.Act.NONE, g.next(5_000, 600_000, true))
        // a minute without one: again, then after 2, 4 … minutes
        assertEquals(GpsRetry.Act.SUBSCRIBE, g.next(70_000, 70_000, true))
        assertEquals(GpsRetry.Act.NONE, g.next(130_000, 60_000, true))
        assertEquals(GpsRetry.Act.SUBSCRIBE, g.next(200_000, 125_000, true))
        assertEquals(240_000L, g.nextGapMs)
        repeat(10) { g.next(10_000_000, 10_000_000, true) }
        assertEquals(30 * 60_000L, g.nextGapMs)
        // location off in Android (F87H4RUJ, «enabled []»): told once, nothing more
        assertEquals(GpsRetry.Act.PROVIDERS_OFF, g.next(10_000_000, 10_000_000, false))
        assertEquals(GpsRetry.Act.NONE, g.next(10_000_000, 10_000_000, false))
        // switched on: at once, and from a minute again
        assertEquals(GpsRetry.Act.SUBSCRIBE, g.next(10_000_000, 10_000_000, true))
        assertEquals(60_000L, g.nextGapMs)
    }

    // ---- the read size

    @Test fun aLearntLimitIsTriedWholeAgainAndEnds() {
        val ecu = Ecu(limit = 12)
        val c = SsmClient(ecu)
        var now = 0L
        c.clock = { now }
        val addrs = IntArray(23) { it + 1 }
        assertNull(c.read(addrs))
        c.read(addrs)!!
        assertEquals(11, c.ecuReadLimit)
        // the ECU takes all 23 again (it was a mute, not a limit): the first try of the whole request a minute on
        ecu.limit = 64
        now += 30_000
        ecu.requests = 0
        c.read(addrs)!!
        assertEquals(3, ecu.requests)
        now += 31_000
        ecu.requests = 0
        assertArrayEquals(ByteArray(23) { (it + 1).toByte() }, c.read(addrs))
        assertEquals(0, c.ecuReadLimit)
        assertEquals(1, ecu.requests)
    }

    @Test fun aRealLimitIsTriedLessAndLessOften() {
        val ecu = Ecu(limit = 32)
        val c = SsmClient(ecu)
        var now = 0L
        c.clock = { now }
        val addrs = IntArray(64) { it + 1 }
        c.read(addrs); c.read(addrs)!!
        assertEquals(32, c.ecuReadLimit)
        // tried after 1 min (1 request lost, then the 2 halves), then 2 min later, not in between
        now += 60_000
        ecu.requests = 0; c.read(addrs)!!; assertEquals(3, ecu.requests)
        now += 60_000
        ecu.requests = 0; c.read(addrs)!!; assertEquals(2, ecu.requests)
        now += 60_000
        ecu.requests = 0; c.read(addrs)!!; assertEquals(3, ecu.requests)
        assertEquals(32, c.ecuReadLimit)
    }

    @Test fun aLimitSetOnPurposeIsNeverTriedWhole() {
        val ecu = Ecu()
        val c = SsmClient(ecu)
        var now = 0L
        c.clock = { now }
        c.presetReadLimit(8, reprobe = false)
        now += 3_600_000
        c.read(IntArray(24) { it + 1 })!!
        assertEquals(3, ecu.requests)
        assertEquals(8, c.ecuReadLimit)
    }

    @Test fun twoMissesOfARequestAnsweredBeforeTeachNoLimit() {
        val ecu = Ecu()
        val c = SsmClient(ecu)
        val addrs = IntArray(23) { it + 1 }
        c.read(addrs)!!
        ecu.mute = true
        repeat(3) { assertNull(c.read(addrs)) }
        ecu.mute = false
        c.read(addrs)!!
        assertEquals(0, c.ecuReadLimit)
    }

    @Test fun aSlowAnswerCutOffIsNoLimit() {
        KLineTransport.forgetOwn()
        val line = SlowLine()
        val c = SsmClient(line)
        val addrs = IntArray(23) { it + 1 }
        // the answer's start comes, its end too late: twice
        line.answerBytes = 8
        assertNull(c.read(addrs))
        assertTrue(line.lastMissAnswered)
        assertNull(c.read(addrs))
        line.answerBytes = Int.MAX_VALUE
        c.read(addrs)!!
        assertEquals(0, c.ecuReadLimit)
    }

    // ---- a stream left running by an earlier run

    @Test fun aLeftoverStreamIsStoppedBeforeTheInit() {
        KLineTransport.forgetOwn()
        val line = SlowLine()
        assertFalse(line.stopLeftoverStream())
        line.leftover = true
        Thread.sleep(150)
        assertTrue(line.stopLeftoverStream())
        assertFalse(line.leftover)
        // the stop is an A8 00 of no address, as the transport's own stop
        assertArrayEquals(byteArrayOf(0xA8.toByte(), 0x00), line.sentBodies.first())
        assertTrue(SsmClient(line).init() != null)
    }

    // ---- the USB reset after write timeouts

    @Test fun theEndpointHaltIsClearedBeforeTheBusReset() {
        val soft = kg.forester.sg.service.UsbResetStep.FTDI_SOFT
        val clear = kg.forester.sg.service.UsbResetStep.CLEAR_HALT
        val bus = kg.forester.sg.service.UsbResetStep.BUS
        // an FTDI: its own soft reset, then the standard clear, the bus reset last
        assertEquals(listOf(soft, clear, bus), kg.forester.sg.service.EcuService.usbResetPlan(3, ftdi = true))
        // a CH340 or PL2303 has no soft reset: the clear for three passes, no longer straight to the bus reset
        assertEquals(listOf(clear, bus), kg.forester.sg.service.EcuService.usbResetPlan(3, ftdi = false))
        assertEquals(listOf(clear, bus), kg.forester.sg.service.EcuService.usbResetPlan(5, ftdi = false))
        assertEquals(listOf(bus), kg.forester.sg.service.EcuService.usbResetPlan(6, ftdi = false))
        assertEquals(listOf(bus), kg.forester.sg.service.EcuService.usbResetPlan(10, ftdi = true))
    }

    // ---- the poll's timing line

    @Test fun theWireTimeOfAReadAt4800Baud() {
        // 23 addresses in one request: 76 bytes out, 29 back, 105 bytes of 10 bits
        assertEquals(218.75, PollTiming.wireMs(3L * 23 + 7 + 23 + 6), 0.01)
        val t = PollTiming(everyMs = 60_000)
        assertNull(t.line(0))
        t.add(23, 3, 400, (3L * 8 + 7) * 2 + (3L * 7 + 7) + 8 + 6 + 8 + 6 + 7 + 6, ok = true)
        t.add(23, 3, 420, (3L * 8 + 7) * 2 + (3L * 7 + 7) + 8 + 6 + 8 + 6 + 7 + 6, ok = false)
        assertNull(t.line(30_000))
        val line = t.line(60_000)!!
        assertTrue(line, line.startsWith("SSM poll: 23 addresses in 3.0 requests took 410 ms, of that 273 ms is 4800-baud wire time"))
        assertTrue(line, line.endsWith("(2 reads in 60 s, 1 missed)"))
        // nothing new in the next minute: no line
        assertNull(t.line(120_000))
    }
}
