package kg.forester.sg

import android.content.ActivityNotFoundException
import kg.forester.sg.data.FilePick
import kg.forester.sg.data.FilePick.Step
import kg.forester.sg.ui.InAppPicks
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Opening and saving files on head units without a gallery or a «Файлы» app (beta20 crash on Allwinner K2401). */
class FilePickTest {
    @get:Rule val tmp = TemporaryFolder()

    @After
    fun clear() { InAppPicks.request.value = null }

    /** A head unit that answers only [has]: every other step throws as Activity.startActivityForResult does. */
    private class HeadUnit(val has: Set<Step>, val refuse: Map<Step, Exception> = emptyMap()) {
        val tried = ArrayList<Step>()
        val skipped = ArrayList<Pair<Step, Throwable>>()
        fun start(steps: List<Step>): Step? = FilePick.launchFirst(steps, { s ->
            tried += s
            refuse[s]?.let { throw it }
            if (s !in has) throw ActivityNotFoundException("No Activity found to handle $s")
        }, { s, e -> skipped += s to e })
    }

    private val image = Step.GetContent(listOf("image/*"))
    private val any = Step.GetContent(listOf("*/*"))

    @Test
    fun imagesTryTheGalleryWaysInOrder() {
        assertEquals(listOf(image, Step.OpenDocument(listOf("image/*")), Step.PickImage, any), FilePick.imageSteps(29))
        // Android 13+: the system photo picker before any file at all
        assertEquals(listOf(image, Step.OpenDocument(listOf("image/*")), Step.PickImage, Step.PhotoPicker, any), FilePick.imageSteps(33))
    }

    @Test
    fun theK2401CaseFallsThroughToTheOldGalleryPick() {
        // no GET_CONTENT image/* and no DocumentsUI, but a gallery that answers ACTION_PICK
        val u = HeadUnit(has = setOf(Step.PickImage))
        assertEquals(Step.PickImage, u.start(FilePick.imageSteps(29)))
        assertEquals(listOf(image, Step.OpenDocument(listOf("image/*")), Step.PickImage), u.tried)
        assertEquals(2, u.skipped.size)
        assertTrue(u.skipped.all { it.second is ActivityNotFoundException })
    }

    @Test
    fun noPickerAtAllLeavesItToTheAppsOwnList() {
        val u = HeadUnit(has = emptySet())
        assertNull(u.start(FilePick.imageSteps(29)))
        assertEquals(FilePick.imageSteps(29), u.tried)
        assertNull(HeadUnit(emptySet()).start(FilePick.documentSteps(listOf("*/*"))))
        assertNull(HeadUnit(emptySet()).start(FilePick.saveSteps("application/zip", "backup.zip")))
    }

    @Test
    fun aRefusedOrBrokenPickerIsSkippedNotACrash() {
        val doc = Step.OpenDocument(listOf("image/*"))
        val u = HeadUnit(has = setOf(image, doc, any), refuse = mapOf(image to SecurityException("not exported"), doc to IllegalStateException("odd ROM")))
        assertEquals(any, u.start(FilePick.imageSteps(29)))
        assertEquals(listOf(image, doc, Step.PickImage, any), u.tried)
    }

    @Test
    fun theFirstPickerThatStartsIsTheOnlyOne() {
        val u = HeadUnit(has = FilePick.imageSteps(33).toSet())
        assertEquals(image, u.start(FilePick.imageSteps(33)))
        assertEquals(listOf(image), u.tried)
    }

    @Test
    fun documentsTryOpenDocumentThenGetContent() {
        val xml = listOf("text/xml", "application/xml", "*/*")
        assertEquals(listOf(Step.OpenDocument(xml), Step.GetContent(xml), any), FilePick.documentSteps(xml))
        // «any file» is asked of each kind of picker once
        assertEquals(listOf(Step.OpenDocument(listOf("*/*")), any), FilePick.documentSteps(listOf("*/*")))
        assertEquals(listOf(Step.OpenDocument(listOf("*/*")), any), FilePick.documentSteps(emptyList()))
        // no DocumentsUI, a file manager that answers GET_CONTENT
        val u = HeadUnit(has = setOf(Step.GetContent(xml)))
        assertEquals(Step.GetContent(xml), u.start(FilePick.documentSteps(xml)))
    }

    @Test
    fun saveAsksForAPlace() {
        assertEquals(listOf(Step.CreateDocument("application/zip", "carpulse.zip")), FilePick.saveSteps("application/zip", "carpulse.zip"))
    }

    // ---- the app's own list ----

    private fun file(dir: File, name: String, modified: Long, text: String = "x") =
        File(dir, name).apply { parentFile?.mkdirs(); writeText(text); setLastModified(modified) }

    @Test
    fun listShowsFoldersThenMatchingFilesNewestFirst() {
        val d = tmp.newFolder("Download")
        file(d, "old.csv", 1_000_000_000_000)
        file(d, "NEW.CSV", 1_700_000_000_000)
        file(d, "notes.txt", 1_600_000_000_000)
        file(d, ".hidden.csv", 1_800_000_000_000)
        file(d, "noext", 1_600_000_000_000)
        File(d, "zeta").mkdirs()
        File(d, "Alpha").mkdirs()
        File(d, ".thumbnails").mkdirs()

        val csv = FilePick.list(d, setOf("csv"))
        assertEquals(listOf("Alpha", "zeta", "NEW.CSV", "old.csv"), csv.map { it.name })
        assertEquals(listOf(true, true, false, false), csv.map { it.dir })
        assertEquals(1L, csv.last().size)

        val all = FilePick.list(d, emptySet())
        assertEquals(listOf("Alpha", "zeta", "NEW.CSV", "noext", "notes.txt", "old.csv"), all.map { it.name })
    }

    @Test
    fun picturesByExtension() {
        val d = tmp.newFolder("DCIM")
        file(d, "a.JPG", 3_000)
        file(d, "b.webp", 2_000)
        file(d, "c.pdf", 1_000)
        assertEquals(listOf("a.JPG", "b.webp"), FilePick.list(d, FilePick.IMAGE_EXTS).map { it.name })
        assertTrue(FilePick.matches("plate.jpeg", FilePick.IMAGE_EXTS))
        assertFalse(FilePick.matches("plate", FilePick.IMAGE_EXTS))
        assertTrue(FilePick.matches("anything", emptySet()))
    }

    @Test
    fun aMissingOrUnreadableFolderIsEmpty() {
        assertEquals(emptyList<FilePick.Entry>(), FilePick.list(File(tmp.root, "gone"), emptySet()))
        val f = file(tmp.root, "plain.txt", 1_000)
        assertEquals(emptyList<FilePick.Entry>(), FilePick.list(f, emptySet()))
    }

    @Test
    fun volumeRootFromAnAppFolder() {
        assertEquals("/storage/1A2B-3C4D", FilePick.volumeRoot("/storage/1A2B-3C4D/Android/data/kg.forester.sg/files"))
        assertEquals("/storage/emulated/0", FilePick.volumeRoot("/storage/emulated/0/Android/data/kg.forester.sg/files"))
        assertNull(FilePick.volumeRoot("/data/user/0/kg.forester.sg/files"))
    }

    @Test
    fun rootsInOrderOnceAndOnlyReadable() {
        val main = tmp.newFolder("emulated0")
        File(main, "Download").mkdirs()
        File(main, "DCIM").mkdirs()
        val usb = tmp.newFolder("USB1")
        val roots = FilePick.roots(main, listOf(main, usb, File(tmp.root, "absent"), File(main, "Download")))
        assertEquals(listOf("Загрузки", "Фото (DCIM)", "Память", "USB / карта: USB1"), roots.map { it.title })
        assertEquals(usb.absolutePath, roots.last().dir.absolutePath)
        assertEquals(emptyList<FilePick.Root>(), FilePick.roots(null, emptyList()))
    }

    @Test
    fun savedNamesAreSafeAndFree() {
        assertEquals("a_b_c.zip", FilePick.safeName("a/b:c.zip"))
        assertEquals("file", FilePick.safeName("  "))
        assertEquals("bin", FilePick.safeName("..bin"))
        val d = tmp.newFolder("CarPulse")
        assertEquals("fw.bin", FilePick.freeName(d, "fw.bin").name)
        File(d, "fw.bin").writeText("1")
        File(d, "fw (2).bin").writeText("2")
        assertEquals("fw (3).bin", FilePick.freeName(d, "fw.bin").name)
        File(d, "sensorbox").writeText("1")
        assertEquals("sensorbox (2)", FilePick.freeName(d, "sensorbox").name)
    }

    // ---- the request the app's own list answers ----

    @Test
    fun ownListAnswersOnceAndANewRequestClosesTheOld() {
        val got = ArrayList<String>()
        val a = InAppPicks.Request(InAppPicks.Kind.IMAGE, FilePick.IMAGE_EXTS) { got += "a:" + (it == null) }
        val b = InAppPicks.Request(InAppPicks.Kind.DOCUMENT, setOf("zip")) { got += "b:" + (it == null) }
        InAppPicks.open(a)
        InAppPicks.open(b)
        assertEquals(listOf("a:true"), got)
        assertEquals(b, InAppPicks.request.value)
        InAppPicks.finish(b, null)
        InAppPicks.finish(b, null)
        InAppPicks.finish(a, null)
        assertEquals(listOf("a:true", "b:true"), got)
        assertNull(InAppPicks.request.value)
    }
}
