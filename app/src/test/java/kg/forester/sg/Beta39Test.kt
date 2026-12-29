package kg.forester.sg

import kg.forester.sg.ecuflash.EcuFamily
import kg.forester.sg.ecuflash.EcuFlash
import kg.forester.sg.ecuflash.FlashRules
import kg.forester.sg.ecuflash.FlashShelf
import kg.forester.sg.rom.RomFiles
import kg.forester.sg.service.LogUpload
import kg.forester.sg.service.TouchStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** After the first read of a real ECU: the refusal of the same file says what to do, and a sent log says that it went. */
class Beta39Test {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aFileThatWasReadFromAnEcuIsKnownBeforeItIsConnected() {
        val shelf = FlashShelf(tmp.newFolder())
        val rom = simRom(EcuFamily.STI04)
        val other = rom.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        assertNull(shelf.whose(rom))
        shelf.keep("3F12594006", rom, 1L)
        assertEquals("3F12594006", shelf.whose(rom))
        // one cell changed: another file, there is something to write
        assertNull(shelf.whose(other))
    }

    @Test fun aFilePutBesideTheCopiesIsNobodysYet() {
        // the file of a write is on the shelf too, before the ECU has it
        val shelf = FlashShelf(tmp.newFolder())
        val rom = simRom(EcuFamily.STI04)
        shelf.put(rom)
        assertNull(shelf.whose(rom))
    }

    @Test fun theSameFileIsRefusedWithWhatToDoNext() {
        val rom = simRom(EcuFamily.STI04)
        val why = FlashRules.file(EcuFamily.STI04, rom, rom.copyOf(), "A2XX001B", 0x2000).orEmpty()
        assertTrue(why, why.startsWith("в блоке уже точно такая прошивка") && why.contains("edit"))
    }

    @Test fun whatTheButtonSaysOfItsSendIsUnderstood() {
        assertEquals(LogUpload.Sent.NONE, LogUpload.sentState(""))
        assertEquals(LogUpload.Sent.GOING, LogUpload.sentState(LogUpload.GOING))
        assertEquals(LogUpload.Sent.GOING, LogUpload.sentState(LogUpload.QUEUED))
        assertEquals(LogUpload.Sent.GONE, LogUpload.sentState(LogUpload.GONE))
        assertEquals(LogUpload.Sent.GONE, LogUpload.sentState(LogUpload.KEPT_GONE))
        assertEquals(LogUpload.Sent.FAILED, LogUpload.sentState(LogUpload.failedText("нет сети")))
        assertEquals(LogUpload.Sent.FAILED, LogUpload.sentState("Не вышло: нет сети. Нажмите ещё раз позже."))
        assertEquals(LogUpload.Sent.FAILED, LogUpload.sentState("Не удалось подготовить журнал"))
    }

    @Test fun thePollStandsWhileTheSectionIsOnTheScreen() {
        assertFalse(EcuFlash.busy)
        EcuFlash.onScreen(true)
        assertTrue(EcuFlash.busy)
        // the app may be closed then, and nothing is being written
        assertFalse(EcuFlash.writing)
        EcuFlash.onScreen(false)
        assertFalse(EcuFlash.busy)
    }

    @Test fun aPanelThatPressesByItselfShowsInTheLog() {
        val said = mutableListOf<String>()
        val t = TouchStats { said += it }
        for (i in 0 until 60) { t.down(i * 1000L); if (i % 10 == 0) t.more(3); t.up(i * 1000L + 8) }
        assertEquals(emptyList<String>(), said)
        t.down(61_000)
        assertEquals(listOf("touches: 66 in 61 s, 60 shorter than 40 ms, up to 3 at once"), said)
    }

    @Test fun somebodyUsingTheAppDoesNotShowInTheLog() {
        val said = mutableListOf<String>()
        val t = TouchStats { said += it }
        for (i in 0 until 200) { t.down(i * 3000L); t.up(i * 3000L + 90) }
        assertEquals(emptyList<String>(), said)
    }

    @Test fun theEditsSavedFromAFileAreFound() {
        val all = listOf("A2WC_ECU.bin", "A2WC_ECU-edit1.bin", "A2WC_ECU-edit10.bin", "A2WC_ECU-edit2.bin", "A2WC_ECU2-edit1.bin", "A2WC_ECU-edit1.txt", "other.bin")
        assertEquals(listOf("A2WC_ECU-edit10.bin", "A2WC_ECU-edit2.bin", "A2WC_ECU-edit1.bin"), RomFiles.editsOf("A2WC_ECU.bin", all))
        // an edited file that was written since: its later edits, not itself
        assertEquals(listOf("A2WC_ECU-edit10.bin", "A2WC_ECU-edit1.bin"), RomFiles.editsOf("A2WC_ECU-edit2.bin", all))
        assertEquals(emptyList<String>(), RomFiles.editsOf("other.bin", all))
    }

    @Test fun aLongNameKeepsItsEnd() {
        assertEquals("stock-edit1.bin", RomFiles.tail("stock-edit1.bin"))
        RomFiles.tail("A2XX001B_ECU_2026-12-30-edit1.bin").let { assertTrue(it, it.length == 26 && it.startsWith("…") && it.endsWith("2026-12-30-edit1.bin")) }
    }

    @Test fun anEditIsFoundUnderTheNameItWasSavedWith() {
        for (n in listOf("stock.bin", "Мой (2).bin", "a+b [x].hex")) assertEquals(listOf(RomFiles.nextName(n, setOf(n))), RomFiles.editsOf(n, listOf(n, RomFiles.nextName(n, setOf(n)))))
    }

    private fun unpacked(p: LogUpload.Prepared) = java.util.zip.GZIPInputStream(java.util.Base64.getDecoder().decode(p.payload).inputStream()).reader().readText()

    @Test fun whatThePersonWroteGoesUnderTheHeadOfTheLog() {
        val p = LogUpload.prepare("sys", "head", "12:00:00.000 x\n\n12:00:01.000 y", emptySet())
        val n = LogUpload.withNote(p, "  Другая программа видит блок,\n ID 3B12345678 ", emptySet())
        assertEquals("sys\nhead\nСообщение: Другая программа видит блок, ID 3B12345678\n\n12:00:00.000 x\n\n12:00:01.000 y", n.text)
        assertEquals(n.text, unpacked(n))
        assertTrue(LogUpload.withNote(p, " \n ", emptySet()) === p)
    }

    @Test fun theNoteIsCleanedAndKeptShort() {
        val vin = "JF1SG5" + "LR34G123456"
        val p = LogUpload.prepare("sys", "head", "12:00:00.000 x", emptySet())
        val n = LogUpload.withNote(p, "номер $vin, зовут Ласточка", setOf("Ласточка")).text
        assertTrue(n, !n.contains(vin) && !n.contains("Ласточка"))
        assertEquals("Сообщение: ".length + LogUpload.NOTE_MAX, LogUpload.noteLine("я".repeat(5000), emptySet()).length)
    }

    @Test fun aLongLogWithANoteStillFits() {
        val rnd = java.util.Random(1)
        val p = LogUpload.prepare("s", "h", (1..60_000).joinToString("\n") { "12:00:00.000 " + java.lang.Long.toHexString(rnd.nextLong()) }, emptySet())
        val n = LogUpload.withNote(p, "ID 3B12345678", emptySet())
        assertTrue("${n.payload.length}", n.payload.length <= LogUpload.MAX_BODY && n.text.contains("\nСообщение: ID 3B12345678\n\n"))
    }
}
