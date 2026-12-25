package kg.forester.sg

import kg.forester.sg.data.CanChannel
import kg.forester.sg.data.CanChannels
import kg.forester.sg.data.CanEcu
import kg.forester.sg.ssm.CanBroadcast
import kg.forester.sg.ssm.CanBus
import kg.forester.sg.ssm.CanFrame
import kg.forester.sg.ssm.CanLogRecorder
import kg.forester.sg.ssm.CanReplay
import kg.forester.sg.ssm.CanTx
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** What comes off the CAN and is not the car: an input with no sensor, a log played back, another make's frames. */
class CanHonestyTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private val now = 5_000_000L
    private val sink = CanReplay.sink

    @Before fun setUp() {
        ThemeTestSettings.fresh()
        CanChannels.save(emptyList())
        CanChannels.clearValues()
        CanBroadcast.clear()
    }

    @After fun tearDown() {
        CanReplay.stop()
        CanReplay.sink = sink
        CanChannels.save(emptyList())
        CanChannels.clearValues()
        CanBroadcast.clear()
        ThemeTestSettings.done()
    }

    private fun channel(id: String, canId: Int, role: String, units: String, formula: String = "x") =
        CanChannel(id, "t", canId, false, -1, 0, 2, true, false, formula, units, 0, role)

    @Test fun zeroFromAnInputWithNoSensorIsNoOilPressure() {
        val oilP = channel("C71", 0x471, "oilP", "кПа")
        val egt = channel("C72", 0x472, "egt", "°C")
        CanChannels.save(listOf(oilP, egt))
        CanChannels.feed(0x471, false, bytes(0, 0), now)
        CanChannels.feed(0x472, false, bytes(0, 0), now)
        assertTrue(CanChannels.roleValues("oilP", now).isEmpty())
        assertTrue(CanChannels.waits(oilP))
        assertEquals(0.0, CanChannels.values(now)["C71"]!!, 0.0) // the value itself is shown as it comes
        assertEquals(1, CanChannels.roleValues("egt", now).size) // the exhaust alarms at the other end
        CanEcu.active = true
        assertNull(CanEcu.role("oilP", now))
        CanEcu.active = false
        // 300 kPa: the sensor is there, and its zero is a zero from now on, after a restart too
        CanChannels.feed(0x471, false, bytes(0x01, 0x2C), now)
        assertEquals(300f to "кПа", CanChannels.roleValues("oilP", now).single())
        CanChannels.feed(0x471, false, bytes(0, 0), now)
        assertEquals(0f to "кПа", CanChannels.roleValues("oilP", now).single())
        assertFalse(CanChannels.waits(oilP))
        assertTrue((ThemeTestSettings.prefs.m["canProven"] as String).contains("C71"))
        // other bytes are another sensor
        assertTrue(CanChannels.waits(oilP.copy(byte = 2)))
    }

    @Test fun oilTemperatureOfAnOpenInputIsNone() {
        CanChannels.save(listOf(channel("C73", 0x473, "oil", "°C", "x-50")))
        CanChannels.feed(0x473, false, bytes(0, 0), now)
        assertTrue(CanChannels.roleValues("oil", now).isEmpty())
        CanChannels.feed(0x473, false, bytes(0, 140), now)
        assertEquals(90f, CanChannels.roleValues("oil", now).single().first, 0.01f)
        CanChannels.feed(0x473, false, bytes(0, 0), now) // unplugged
        assertTrue(CanChannels.roleValues("oil", now).isEmpty())
    }

    @Test fun aLogPlayedBackIsNotTheCar() {
        CanChannels.save(listOf(channel("C74", 0x474, "egt", "°C")))
        val log = File.createTempFile("replay", ".csv")
        val seen = ArrayList<Int>()
        val tap = CanBus.Listener { f, _, _ -> synchronized(seen) { seen += f.id } }
        CanBus.listeners += tap
        try {
            CanLogRecorder(log).apply { add(CanFrame(0x123, false, bytes(1)), 1000L); close() }
            CanReplay.sink = { _, _ -> }
            CanReplay.start(log)
            assertTrue(CanReplay.active)
            // 950 °C from the file: on the channels' list, not to the guard, the tiles or the log
            CanChannels.feed(0x474, false, bytes(0x03, 0xB6), now)
            assertEquals(950.0, CanChannels.values(now)["C74"]!!, 0.0)
            assertTrue(CanChannels.roleValues("egt", now).isEmpty())
            assertEquals(mapOf("P8" to 1.0), CanChannels.withValues(mapOf("P8" to 1.0, "C74" to 20.0), now))
            // the car's own frames wait
            CanBus.live(CanFrame(0x475, false, bytes(1)), now)
            assertFalse(synchronized(seen) { 0x475 in seen })
            CanReplay.stop()
            assertFalse(CanReplay.active)
            assertTrue(CanChannels.values(now).isEmpty())
            CanBus.live(CanFrame(0x475, false, bytes(1)), now)
            assertTrue(synchronized(seen) { 0x475 in seen })
        } finally {
            CanReplay.stop()
            CanBus.listeners -= tap
            log.delete()
        }
    }

    @Test fun aReplayStartedOverAnotherOneStaysOn() {
        val log = File.createTempFile("replay", ".csv")
        try {
            CanLogRecorder(log).apply { repeat(5) { add(CanFrame(0x123, false, bytes(it)), 1000L + it * 10L) }; close() }
            CanReplay.sink = { _, _ -> }
            CanReplay.start(log)
            Thread.sleep(50)
            CanReplay.start(log)
            Thread.sleep(200) // the first one's end must not switch the second one off
            assertTrue(CanReplay.active)
        } finally { CanReplay.stop(); log.delete() }
    }

    @Test fun nothingIsSentToAnEnginesBusWhileALogPlays() {
        val old = CanTx.policy
        val f = CanFrame(0x500, false, bytes(1))
        try {
            kg.forester.sg.ssm.LinkDash.reset()
            CanTx.policy = { CanTx.Policy(enabled = true, simulate = true, allowed = setOf(CanTx.key(0x500, false)), roles = mapOf(0 to CanTx.Role.SENSOR)) }
            assertEquals(CanTx.Verdict.SIMULATED, CanTx.send(f, now))
            CanTx.ecuHeard() // the session found the ECU's stream; the replay forgets the stream, the gate does not
            assertEquals(CanTx.Verdict.POWERTRAIN, CanTx.send(f, now + 2000))
        } finally {
            CanTx.policy = old
            CanTx.clearLog()
        }
    }

    @Test fun aSubaruIsKnownByThreeOfItsIds() {
        for (id in listOf(0x140, 0x360)) CanBroadcast.feed(id, ByteArray(8), now)
        for (id in 0x200..0x230) CanBroadcast.feed(id, ByteArray(8), now)
        assertTrue(CanBroadcast.fresh(now))
        assertFalse(CanBroadcast.known(now))
        CanBroadcast.feed(0xD1, ByteArray(8), now)
        assertTrue(CanBroadcast.known(now))
        assertFalse(CanBroadcast.known(now + 5000))
    }
}
