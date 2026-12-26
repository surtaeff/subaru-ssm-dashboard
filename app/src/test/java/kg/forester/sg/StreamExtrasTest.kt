package kg.forester.sg

import kg.forester.sg.service.StreamExtras
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamExtrasTest {
    @Test fun silentStreamWithWatchedAddressesDropsThem() {
        val x = StreamExtras()
        // Enderold's 572: three ticked parameters, the stream with them gives no frame at all
        assertTrue(x.silent(withExtras = true, run = 0))
        assertTrue(x.dropped)
        assertTrue(x.trial)
        // the regular list alone streams: it was them, they stay out for the connection
        x.framed(withExtras = false)
        assertFalse(x.trial)
        assertTrue(x.dropped)
        // a later silence of the regular list is the ECU's, and they stay out
        assertFalse(x.silent(withExtras = false, run = 0))
        assertTrue(x.dropped)
        assertFalse(x.takeCleared())
    }

    @Test fun theRegularListSilentTooIsTheEcusMute() {
        val x = StreamExtras()
        // a mute ECU at the connection's first stream (Серёга's BP): the stream with the ticks silent, then without too
        assertTrue(x.silent(withExtras = true, run = 0))
        assertFalse(x.silent(withExtras = false, run = 0))
        assertFalse("the watched ones go back", x.dropped)
        assertFalse(x.trial)
        assertTrue(x.takeCleared())
        assertFalse(x.takeCleared())
    }

    @Test fun aListThatStreamedIsNotBlamed() {
        val x = StreamExtras()
        x.framed(withExtras = true)
        // the same list silent later: the ECU's mute (StreamRestarts), the ticked ones stay in the stream
        assertFalse(x.silent(withExtras = true, run = 0))
        assertFalse(x.dropped)
    }

    @Test fun framesBeforeTheSilenceAreNotTheListsFault() {
        val x = StreamExtras()
        assertFalse(x.silent(withExtras = true, run = 5))
        assertFalse(x.dropped)
    }

    @Test fun newTicksAreTriedInTheStreamAgain() {
        val x = StreamExtras()
        assertTrue(x.silent(withExtras = true, run = 0))
        x.listChanged()
        assertFalse(x.dropped)
        // and a frame with the regular list only proves nothing about the ticked ones
        x.framed(withExtras = false)
        assertTrue(x.silent(withExtras = true, run = 0))
    }

    @Test fun theGuardsFewStreamOnWhileTheWatchedListIsReadApart() {
        val x = StreamExtras()
        assertFalse("nothing dropped: the whole watched list streams", x.guardIn())
        assertTrue(x.silent(withExtras = true, run = 0))
        assertFalse("not while the regular list alone is on trial", x.guardIn())
        x.framed(withExtras = false)
        assertTrue("the trial over: the knock roles back in the stream", x.guardIn())
        // a frame with them: a later silence is the ECU's, they stay
        x.framed(withExtras = false, withGuard = true)
        assertFalse(x.silent(withExtras = false, run = 0, withGuard = true))
        assertTrue(x.guardIn())
    }

    @Test fun guardAddressesThatSilenceTheStreamGoOut() {
        val x = StreamExtras()
        x.silent(withExtras = true, run = 0); x.framed(withExtras = false)
        assertTrue(x.silent(withExtras = false, run = 0, withGuard = true))
        assertTrue(x.guardOut)
        assertFalse(x.guardIn())
        // the regular list alone frames: theirs, they stay out
        x.framed(withExtras = false)
        assertFalse(x.silent(withExtras = false, run = 0))
        assertTrue(x.guardOut)
        assertTrue("still dropped", x.dropped)
    }

    @Test fun theRegularListSilentAfterTheGuardsPutsThemBack() {
        val x = StreamExtras()
        x.silent(withExtras = true, run = 0); x.framed(withExtras = false)
        assertTrue(x.silent(withExtras = false, run = 0, withGuard = true))
        // the regular list alone silent too: the ECU's mute, not theirs
        assertFalse(x.silent(withExtras = false, run = 0))
        assertTrue(x.guardIn())
        // and new ticks start over
        x.listChanged()
        assertFalse(x.guardOut)
        assertFalse(x.guardIn())
    }

    @Test fun framesBeforeAGuardSilenceAreNotTheirFault() {
        val x = StreamExtras()
        x.silent(withExtras = true, run = 0); x.framed(withExtras = false)
        assertFalse(x.silent(withExtras = false, run = 4, withGuard = true))
        assertTrue(x.guardIn())
    }

    @Test fun knockRolesFirstInTheGuardsStream() {
        val roles = mapOf("iam" to "P90", "afrTarget" to "E123", "mapAbs" to "E51", "fbkc" to "E39", "flkc" to "E41",
            "target" to "E36", "mf1" to "P63")
        // then what the ECU asks for; its own pressure last, the standard byte streams anyway (first once that nears its top)
        org.junit.Assert.assertEquals(listOf("E39", "E41", "P90", "E36", "E123", "E51"),
            kg.forester.sg.service.EngineGuard.streamRolesOf(roles))
        org.junit.Assert.assertEquals(listOf("E39"), kg.forester.sg.service.EngineGuard.streamRolesOf(mapOf("fbkc" to "E39")))
        // a 4-byte float of each knock role fits the room: 12 addresses
        val base = intArrayOf(0x08, 0x0E, 0x0F)
        val groups = (0 until 4).map { k -> IntArray(4) { 0xFF6000 + k * 4 + it } }
        org.junit.Assert.assertEquals(12, StreamExtras.fit(base, groups, StreamExtras.GUARD_ROOM).size)
    }

    @Test fun wholeParametersOnly() {
        val base = intArrayOf(0x08, 0x0E, 0x0F)
        // a 1-byte one, a 4-byte RAM float, another 1-byte one; room for 3: the float doesn't fit and is left out whole
        val groups = listOf(intArrayOf(0x20), intArrayOf(0xFF6000, 0xFF6001, 0xFF6002, 0xFF6003), intArrayOf(0x21))
        assertArrayEquals(intArrayOf(0x20, 0x21), StreamExtras.fit(base, groups, 3))
        assertArrayEquals(intArrayOf(0x20, 0xFF6000, 0xFF6001, 0xFF6002, 0xFF6003, 0x21), StreamExtras.fit(base, groups, 6))
    }

    @Test fun addressesAlreadyReadCostNothing() {
        val base = intArrayOf(0x08, 0x0E, 0x0F)
        // rpm ticked on «Датчики» (0E 0F already in the regular list) and a value sharing a byte with the one before
        val groups = listOf(intArrayOf(0x0E, 0x0F), intArrayOf(0x30, 0x31), intArrayOf(0x31, 0x32))
        assertArrayEquals(intArrayOf(0x30, 0x31, 0x32), StreamExtras.fit(base, groups, 3))
        assertArrayEquals(intArrayOf(), StreamExtras.fit(base, groups, 0))
    }

    @Test fun switchOnAgainTriesTheStreamInTheRunningConnection() {
        assertTrue(StreamExtras.retryNow(seen = 0, retry = 1, fast = false, switchOn = true, kline = true))
        // nothing new, already streaming, switched off, or not a K-line
        assertFalse(StreamExtras.retryNow(seen = 1, retry = 1, fast = false, switchOn = true, kline = true))
        assertFalse(StreamExtras.retryNow(seen = 0, retry = 1, fast = true, switchOn = true, kline = true))
        assertFalse(StreamExtras.retryNow(seen = 0, retry = 1, fast = false, switchOn = false, kline = true))
        assertFalse(StreamExtras.retryNow(seen = 0, retry = 1, fast = false, switchOn = true, kline = false))
    }
}

class StreamNeverTest {
    @Test fun threeSilentConnectionsTurnTheStreamOffForTheRun() {
        val n = kg.forester.sg.service.StreamNever()
        repeat(2) { n.silent("2F04207006") }
        assertFalse(n.off("2F04207006"))
        n.silent("2F04207006")
        assertTrue(n.off("2F04207006"))
        assertFalse("another ECU is not touched", n.off("4244307006"))
        n.clear()
        assertFalse("the switch on again tries it", n.off("2F04207006"))
    }

    @Test fun aFrameInBetweenStartsTheCountOver() {
        val n = kg.forester.sg.service.StreamNever()
        repeat(2) { n.silent("572") }
        n.streamed("572")
        repeat(2) { n.silent("572") }
        assertFalse(n.off("572"))
    }
}

class StreamNeverDriveTest {
    @Test fun anotherDriveTriesTheStreamAgain() {
        var now = 1_000_000L
        val n = kg.forester.sg.service.StreamNever { now }
        repeat(3) { n.silent("2F04207006") }
        org.junit.Assert.assertTrue(n.off("2F04207006"))
        now += kg.forester.sg.service.StreamRestarts.DRIVE_GAP_MS
        org.junit.Assert.assertFalse(n.off("2F04207006"))
    }

    @Test fun aListThatStreamedBeforeGoesBackInOnce() {
        // Z259PJUQ 2026-12-20: the 13 watched ones streamed 07:20–07:39; after the reconnect of 07:44 they stayed out
        val x = StreamExtras()
        assertTrue(x.silent(withExtras = true, run = 0))
        x.framed(withExtras = false)
        assertTrue(x.dropped)
        // not known to have streamed: they stay out
        assertFalse(x.backIn())
        x.before = true
        assertTrue(x.backIn())
        assertFalse(x.dropped)
        // silent again with them: out for the connection, no second try
        assertTrue(x.silent(withExtras = true, run = 0))
        x.framed(withExtras = false)
        assertFalse(x.backIn())
        assertTrue(x.dropped)
    }

    @Test fun backInWaitsForTheTrial() {
        val x = StreamExtras()
        x.before = true
        assertFalse("nothing dropped", x.backIn())
        assertTrue(x.silent(withExtras = true, run = 0))
        // the regular list alone hasn't told yet whose silence it was
        assertFalse(x.backIn())
        x.framed(withExtras = false)
        assertTrue(x.backIn())
        // framed with them: they stream, a later silence is the ECU's
        x.framed(withExtras = true)
        assertFalse(x.silent(withExtras = true, run = 0))
        assertFalse(x.dropped)
    }

    @Test fun aListNeverSeenToStreamGetsOneSecondTry() {
        val x = StreamExtras()
        assertTrue(x.silent(withExtras = true, run = 0))
        assertFalse("still on trial", x.backIn(StreamExtras.SECOND_TRY_MS))
        x.framed(withExtras = false)
        assertFalse(x.backIn(StreamExtras.SECOND_TRY_MS - 1))
        assertFalse("a fragile ECU", x.backIn(0L))
        assertTrue(x.backIn(StreamExtras.SECOND_TRY_MS))
        assertFalse(x.dropped)
        // silent again: theirs, out for the connection
        assertTrue(x.silent(withExtras = true, run = 0))
        x.framed(withExtras = false)
        assertFalse(x.backIn(10 * StreamExtras.SECOND_TRY_MS))
        assertTrue(x.dropped)
    }

    @Test fun watchedReadApartOnAFragileEcuOnlyOnceAMinute() {
        val plan = kg.forester.sg.service.StreamPlan
        // Z259PJUQ 07:44–07:47: every 10 s the stream stopped for them, each restart after a 2 s pause, until one stayed silent
        assertFalse(plan.watchApartDue(true, 10_001, fragile = false))
        assertTrue(plan.watchApartDue(true, 30_001, fragile = false))
        assertFalse(plan.watchApartDue(true, 10_001, fragile = true))
        assertFalse(plan.watchApartDue(true, 179_000, fragile = true))
        assertTrue(plan.watchApartDue(true, 180_001, fragile = true))
        assertFalse("all in the stream and answering", plan.watchApartDue(false, 120_000, fragile = false))
    }
}
