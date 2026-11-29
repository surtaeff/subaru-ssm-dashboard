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
}
