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

    // ---- a picker that started but never came up ----

    /** One pick on a unit where every step but [absent] starts; the launch ids count up. */
    private class Pick(steps: List<Step>, val dead: FilePick.Dead = FilePick.Dead(), val absent: Set<Step> = emptySet()) {
        val chain = FilePick.Chain(steps, dead, FilePick::key)
        val launched = ArrayList<Step>()
        val known = ArrayList<Step>()
        fun next(now: Long): Step? = chain.next(now, { s ->
            if (s in absent) throw ActivityNotFoundException("$s")
            launched += s
            launched.size - 1
        }, known = { known += it })
    }

    private val openImage = Step.OpenDocument(listOf("image/*"))

    @Test
    fun aStubThatCancelsAtOnceIsPassedAndRemembered() {
        // the K2401 on beta21: GET_CONTENT image/* throws, OPEN_DOCUMENT is a stub
        val p = Pick(FilePick.imageSteps(29), absent = setOf(image))
        assertEquals(openImage, p.next(0))
        p.chain.paused()  // the system pauses us for the stub too, without a window
        assertEquals(FilePick.Verdict.NEXT, p.chain.result(0, 300, chosen = false))
        assertEquals(Step.PickImage, p.next(300))
        // the next one never shows at all
        assertTrue(p.chain.timeout(1))
        assertEquals(any, p.next(2_800))
        p.chain.stopped()
        assertEquals(FilePick.Verdict.ANSWER, p.chain.result(2, 3_000, chosen = false))

        val again = Pick(FilePick.imageSteps(29), p.dead, absent = setOf(image))
        assertEquals(any, again.next(0))
        assertEquals(listOf(openImage, Step.PickImage), again.known)
    }

    @Test
    fun aRealCancelIsAnAnswer() {
        // hidden by a window, however short
        val p = Pick(listOf(openImage, any))
        p.next(0)
        p.chain.stopped()
        assertEquals(FilePick.Verdict.ANSWER, p.chain.result(0, 900, chosen = false))
        // a dialog that never hid us, closed after a while
        val q = Pick(listOf(openImage, any))
        q.next(0)
        q.chain.paused()
        assertEquals(FilePick.Verdict.ANSWER, q.chain.result(0, FilePick.QUICK_MS, chosen = false))
        assertTrue(FilePick.anyAlive(listOf(openImage), q.dead, FilePick::key))
    }

    @Test
    fun aFileAtOnceIsAnAnswer() {
        val p = Pick(listOf(openImage, any))
        p.next(0)
        assertEquals(FilePick.Verdict.ANSWER, p.chain.result(0, 50, chosen = true))
        assertEquals(FilePick.Verdict.IGNORE, p.chain.result(0, 60, chosen = true))
    }

    @Test
    fun aLateAnswerOfAStepGivenUpIsDropped() {
        val p = Pick(listOf(openImage, any))
        p.next(0)
        assertTrue(p.chain.timeout(0))
        assertEquals(any, p.next(2_500))
        assertEquals(FilePick.Verdict.IGNORE, p.chain.result(0, 2_600, chosen = true))
        assertEquals(any, p.chain.current)
        assertEquals(FilePick.Verdict.ANSWER, p.chain.result(1, 2_700, chosen = true))
    }

    @Test
    fun theTimerLeavesAPickerThatCameUp() {
        val p = Pick(listOf(openImage, any))
        p.next(0)
        assertTrue(p.chain.trying)
        p.chain.paused()
        assertFalse(p.chain.trying)
        assertFalse(p.chain.timeout(0))
        // the timer of a step before says nothing about the one that is up
        val q = Pick(listOf(openImage, any))
        q.next(0)
        q.chain.result(0, 100, chosen = false)
        q.next(100)
        assertFalse(q.chain.timeout(0))
        assertEquals(any, q.chain.current)
    }

    @Test
    fun aDeadSaveGoesToTheFallbackEveryTime() {
        val p = Pick(FilePick.saveSteps("application/zip", "a.zip"))
        p.next(0)
        assertEquals(FilePick.Verdict.NEXT, p.chain.result(0, 200, chosen = false))
        assertNull(p.next(200))
        // another file, the same dead picker
        val b = Pick(FilePick.saveSteps("text/csv", "b.csv"), p.dead)
        assertNull(b.next(0))
        assertEquals(0, b.launched.size)
        assertFalse(FilePick.anyAlive(FilePick.saveSteps("text/csv", "b.csv"), p.dead, FilePick::key))
        assertTrue(FilePick.anyAlive(FilePick.imageSteps(29), p.dead, FilePick::key))
    }

    @Test
    fun anAnswerFromTheOwnListEndsTheSystemPick() {
        val p = Pick(listOf(openImage, any))
        p.next(0)
        p.chain.finish()
        assertFalse(p.chain.timeout(0))
        assertEquals(FilePick.Verdict.IGNORE, p.chain.result(0, 5_000, chosen = true))
        assertNull(p.next(5_000))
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
