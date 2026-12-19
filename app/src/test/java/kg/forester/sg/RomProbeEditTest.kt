package kg.forester.sg

import kg.forester.sg.service.RomProbeJob
import kg.forester.sg.ssm.RomProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/**
 * Settings.romProbe is one JSON map written whole: the probe's result (its coroutine) and the driver's switch or
 * «Подобрать заново» (main thread) each read it, changed their entry and wrote it back, so of two close writes one was lost.
 */
class RomProbeEditTest {
    private var stored = "{}"
    private fun edit(change: (MutableMap<String, RomProbe.Entry>) -> Boolean) = RomProbeJob.editRaw({ stored }, { stored = it }, change)

    @Test fun manyWritersLoseNothing() {
        val go = CountDownLatch(1)
        val roms = (0 until 40).map { "2F%08X".format(it) }
        val threads = roms.map { rom -> thread { go.await(); edit { it[rom] = RomProbe.Entry(null, "x", 1L); true } } }
        go.countDown()
        threads.forEach { it.join() }
        assertEquals(roms.toSet(), RomProbe.parse(stored).keys)
    }

    @Test fun aNoChangeLeavesTheSettingAlone() {
        edit { it["A"] = RomProbe.Entry(null, "x", 1L); true }
        val before = stored
        assertFalse(edit { false })
        assertEquals(before, stored)
        assertTrue(edit { it.remove("A"); true })
        assertTrue(RomProbe.parse(stored).isEmpty())
    }
}
