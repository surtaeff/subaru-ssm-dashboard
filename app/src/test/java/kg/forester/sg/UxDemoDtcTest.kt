package kg.forester.sg

import kg.forester.sg.ui.DtcDemo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** wip/uxfix #24: demo codes on «Ошибки»; nothing reaches a unit. */
class UxDemoDtcTest {
    @Test fun twoEngineCodesOnePendingOneStoredClearedByTheClear() {
        DtcDemo.reset()
        val h = DtcDemo.hits(tcu = false)
        assertEquals(listOf("P0171", "P0420"), h.map { it.def.code })
        assertTrue(h[0].current && !h[0].memorized) // pending
        assertTrue(!h[1].current && h[1].memorized) // stored
        assertEquals("Демо: найдено 2, коды выдуманы", DtcDemo.status(h))
        assertTrue(DtcDemo.hits(tcu = true).isEmpty())
        DtcDemo.clear(tcu = true)
        assertEquals(2, DtcDemo.hits(tcu = false).size) // the gearbox's clear leaves the engine's
        DtcDemo.clear(tcu = false)
        assertTrue(DtcDemo.hits(tcu = false).isEmpty())
        // «Ошибок нет» shows the green check (DtcEmpty)
        assertTrue(DtcDemo.status(emptyList()).endsWith("ошибок нет", ignoreCase = true))
        DtcDemo.reset()
        assertEquals(2, DtcDemo.hits(tcu = false).size)
    }

    @Test fun theDemoNeverAsksAUnit() {
        val src = File("src/main/java/kg/forester/sg/ui/DtcScreen.kt").readText()
        // the read: the demo returns before any DtcRepo call
        val read = src.substringAfter("    fun readNow() {")
        assertTrue(read.indexOf("if (Repo.demoOn.value) {") in 0 until read.indexOf("DtcRepo."))
        // the clear: the demo returns before the launch that sends the command
        val clear = src.substringAfter("if (confirmClear) {")
        assertTrue(clear.indexOf("return@TextButton") in 0 until clear.indexOf("DtcRepo.clear"))
        assertTrue(File("src/main/java/kg/forester/sg/service/EcuService.kt").readText().contains("kg.forester.sg.ui.DtcDemo.reset()"))
    }
}
