package kg.forester.sg

import kg.forester.sg.ui.Palette
import kg.forester.sg.ui.ThemeThumbs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The theme sheet's real pictures (d2-theme2 follow-up to item 8): the built-in themes' shipped as small webp assets made
 * by tools/theme-thumbs.sh, the own themes' read from the editor's preview at a save, kept beside the backgrounds and in
 * backups, gone with the theme; the sketch where there is none.
 */
class ThemeThumbsTest {
    private fun src(path: String) = File("src/main/java/kg/forester/sg/$path").readText()

    @Test fun everyBuiltInThemeHasItsPicture() {
        val dir = File("src/main/assets/${ThemeThumbs.ASSETS}")
        Palette.all.forEach { p ->
            val f = File(dir, "${p.id}.webp")
            assertTrue("no picture for ${p.id}: run tools/theme-thumbs.sh", f.isFile)
            assertTrue("${p.id}: ${f.length()} B", f.length() in 1..40L * 1024)
            // a webp: RIFF....WEBP
            val head = f.readBytes().copyOfRange(0, 12)
            assertEquals("RIFF", String(head, 0, 4, Charsets.US_ASCII))
            assertEquals("WEBP", String(head, 8, 4, Charsets.US_ASCII))
        }
        // nothing left over of a theme that is gone
        val ids = Palette.all.map { it.id }.toSet()
        dir.listFiles()?.forEach { assertTrue("left over: ${it.name}", it.nameWithoutExtension in ids) }
    }

    @Test fun theScriptTakesThemInTheOrderOfTheList() {
        val script = File("../tools/theme-thumbs.sh").readText()
        assertTrue(script.contains("val all = listOf"))
        assertTrue(script.contains("app/src/main/assets/theme-thumbs"))
        assertTrue(script.contains("MAX=40960"))
    }

    @Test fun anOwnThemesPictureIsTheEditorsPreviewKeptWithTheTheme() {
        val e = src("ui/ThemeEditor.kt")
        // read before the save (the page goes with it), written off the main thread
        val save = e.substringAfter("onSave = {").substringBefore("onClose =")
        assertTrue(save.contains("val shot = PreviewGrab.shot()"))
        assertTrue(save.contains("ThemeThumbs.store(saved.id, shot)"))
        // the preview recorded into the layer on every unit, not only the weak ones
        assertTrue(e.contains("layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }) { preview(screen) }"))
        val store = src("data/ThemeStore.kt")
        assertTrue(store.substringAfter("fun delete(id: String)").substringBefore("\n    }\n").contains("ThemeThumbs.forget(id)"))
        assertTrue(store.substringAfter("fun duplicate(id: String)").substringBefore("\n    }\n").contains("ThemeThumbs.copy(id, it.id)"))
        // in backups with the backgrounds
        assertTrue(src("data/Backup.kt").contains("\"${ThemeThumbs.DIR}\")"))
        // the sheet: the picture, else the sketch
        val sheet = src("ui/ThemePicker.kt").substringAfter("internal fun ThemeThumbnail(").substringBefore("\n}\n")
        assertTrue(sheet.contains("ThemeThumbs.load(ctx, p.id, tint, version)"))
        assertTrue(sheet.contains("else ThemeSketch(p, modifier)"))
    }

    @Test fun picturesAreSmall() {
        assertEquals(320, ThemeThumbs.WIDTH)
        assertTrue(ThemeThumbs.QUALITY in 60..90)
    }
}
