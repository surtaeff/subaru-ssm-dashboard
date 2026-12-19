package kg.forester.sg

import kg.forester.sg.addons.ModelCredits
import kg.forester.sg.ui.CarModels3d
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every 3D model the app shows has its authors in the app, as in the README. */
class ModelCreditsTest {
    private val root = File(if (File("src/main").isDirectory) ".." else ".")

    @Test fun everyBodyHasACredit() {
        val ids = CarModels3d.map { it.first }
        assertEquals(ids.toSet(), ModelCredits.bodies.map { it.id }.toSet())
        assertEquals("one line per body", ModelCredits.bodies.size, ModelCredits.bodies.map { it.id }.toSet().size)
        ModelCredits.bodies.forEach { c -> assertTrue(c.id, c.model != null || c.photos.isNotEmpty()) }
    }

    @Test fun everyShippedBodyFolderIsOneOfThem() {
        val dirs = (File(root, "packs-src").list()!!.toList() + File(root, "app/src/main/assets").list()!!.toList())
            .filter { it.startsWith("car_") && it != "car_thumbs" && it != "car_tint" }
        dirs.forEach { d -> assertTrue(d, ModelCredits.bodies.any { "car_" + it.id.lowercase() == d }) }
        File(root, "packs-src").list()!!.filter { it.startsWith("engine_") }.forEach { assertTrue(it, ModelCredits.of(it) != null) }
    }

    @Test fun theSourcesAreAsInTheReadme() {
        val readme = File(root, "README.md").readText()
        val sources = ModelCredits.bodies.flatMap { listOfNotNull(it.model) + it.photos } + ModelCredits.engines.mapNotNull { it.model }
        sources.filter(ModelCredits::complete).forEach { s ->
            assertTrue(s.url, readme.contains(s.url))
            assertTrue(s.author, readme.contains(s.author))
            assertTrue(s.licence, readme.contains(s.licence) || s.licence == "общественное достояние" && readme.contains("общественное достояние"))
        }
        // the one whose source nobody wrote down: shown as such, not invented; a new one must not join it
        assertEquals(listOf("GD"), ModelCredits.bodies.filter { c -> (listOfNotNull(c.model) + c.photos).any { !ModelCredits.complete(it) } }.map { it.id })
    }

    @Test fun theLinesSayWhatCcByAsks() {
        val sf = ModelCredits.lines(ModelCredits.of("SF")!!)
        assertEquals("«Subaru Forester 1997» · goldenblack4 · Sketchfab · CC BY 4.0", sf[0])
        assertTrue(sf.contains("изменено для приложения"))
        assertEquals("modified for the app", ModelCredits.lines(ModelCredits.of("SF")!!, en = true)[1])
        val bh = ModelCredits.lines(ModelCredits.of("BH")!!)
        assertTrue(bh[0].contains("TripoSG"))
        assertTrue(bh.drop(1).all { it.startsWith("фото: «Subaru LEGACY Lancaster6 (BH)") && it.endsWith("Tokumeigakarinoaoshima · Wikimedia Commons · CC0") })
        assertTrue(ModelCredits.lines(ModelCredits.of("VA")!!).any { it.contains("некоммерческое") })
        assertTrue(ModelCredits.lines(ModelCredits.of("GH")!!, en = true).last().endsWith("public domain"))
        assertTrue(ModelCredits.lines(ModelCredits.of("GD")!!)[0].contains("не записаны"))
        // in the 3D card's details
        assertTrue(File(root, "app/src/main/java/kg/forester/sg/ui/AddonsScreen.kt").readText().contains("if (id == AddonCatalog.CAR3D) ModelCreditsList()"))
    }
}
