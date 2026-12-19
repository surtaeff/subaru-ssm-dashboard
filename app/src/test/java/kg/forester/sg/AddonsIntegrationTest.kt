package kg.forester.sg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Where wip/addons meets the branches merged before it (beta20-int): the new presets page, the scene's 3D card, the
 * debug-only adb extras, the preset pictures of a body that is still a pack on its way, and wip/3d's new bodies as packs.
 */
class AddonsIntegrationTest {
    private fun src(path: String) = File("src/main/java/kg/forester/sg/$path").readText()

    /** Both ways a preset goes on from the new page (the try-on's «Применить» and «Применить сразу») ask about its add-ons. */
    @Test fun thePresetsPageAsksForTheAddOnsAPresetNeeds() {
        val page = src("ui/PresetsPage.kt")
        assertTrue(Regex("""fun applyNow\(e: Entry\) = applyWithAddons\(addonCards\(e\)\)""").containsMatchIn(page))
        assertTrue("«Нужно: …» on the card", Regex("""AddonNeedsBadge\(addonCards\(e\)\) \{\s*PresetCard\(""").containsMatchIn(page))
        val ui = src("ui/PresetsUi.kt")
        val commit = ui.substringAfter("fun commit() {").substringBefore("\n    }\n")
        assertTrue(commit, "applyWithAddons(addonCards(s.entry))" in commit)
        assertTrue(commit, "PresetTryOn.commit(" in commit.substringAfter("applyWithAddons("))
        // the old window the add-ons once patched is gone: one place applies presets
        assertTrue("fun PresetWindow(" !in ui)
    }

    /** The scene's 3D card on «Главная» shows which body is coming, as the plain 3D car did. */
    @Test fun theSceneCardSaysWhichBodyIsComing() {
        val tile = src("ui/SceneTile.kt")
        val car = tile.substringAfter("fun CarSceneTile(").substringBefore("private fun SceneOverlay(")
        assertTrue(car, "CarPackStatus(Modifier.align(Alignment.BottomCenter))" in car)
    }

    /** settingsTab and skipSetup (with its every-add-on-on) only through the debug gate of the adb extras. */
    @Test fun theAddOnsAdbExtrasAreDebugOnly() {
        val main = src("MainActivity.kt")
        assertTrue("settingsTab" in TEST_EXTRAS)
        val gated = main.substringAfter("private fun testExtras(i: android.content.Intent) {").substringBefore("\n    }\n")
        assertTrue(gated, "Addons.controller.skipSetup()" in gated)
        assertTrue(gated, "i.getStringExtra(\"settingsTab\")" in gated)
        assertEquals("skipSetup read once, in the gate", 1, Regex("getBooleanExtra\\(\"skipSetup\"").findAll(main).count())
        assertEquals("settingsTab read once, in the gate", 1, Regex("getStringExtra\\(\"settingsTab\"").findAll(main).count())
    }

    /**
     * wip/3d's bodies are packs: the SF and the BH, chosen for their cars by themselves, are fetched by themselves too
     * (small enough, the 3D add-on's); GH and BP are only picked by hand, then fetched the same way.
     */
    @Test fun theNewBodiesComeAsPacksForTheirCars() {
        val app = if (File("src/main/assets").isDirectory) File(".") else File("app")
        val catalog = kg.forester.sg.packs.PackCatalog.parse(File(app, "src/main/assets/" + kg.forester.sg.packs.PackCatalog.ASSET).readText())
        for ((car, model) in listOf("USDM Forester 2.5L 2001 AT" to "SF", "JDM Legacy Lancaster 2001 AT" to "BH")) {
            val shown = kg.forester.sg.ui.car3dFromEcu("SG", false, car)
            assertEquals(car, model, shown)
            val id = kg.forester.sg.packs.AutoPacks.bodyPack(shown)!!
            val p = catalog[id]!!
            assertEquals(id, "car3d", p.addon)
            assertTrue("$id fetched without asking", p.size <= kg.forester.sg.packs.AutoPacks.AUTO_MAX)
            assertTrue(id, File(app, "src/main/assets/car_thumbs/$id.webp").isFile)
            assertTrue(id, !File(app, "src/main/assets/$id").exists())
        }
        for (m in listOf("GH", "BP")) {
            val p = catalog[kg.forester.sg.packs.AutoPacks.bodyPack(m)!!]!!
            assertTrue(m, p.title.endsWith("(из фото, бета)"))
        }
    }

    /** A preset's picture drawn with the SG5 stand-in is not kept for the body that arrives later. */
    @Test fun aPresetsPictureKnowsWhetherTheBodyIsHere() {
        val page = src("ui/PresetsPage.kt")
        val env = page.substringAfter("internal fun thumbEnv(").substringBefore("\n}\n")
        assertTrue(env, "car3dDir(ctx, model) != null" in env)
        assertTrue(env, "(\"body\" to if (bodyHere) \"1\" else \"0\")" in env)
        assertTrue(env, Regex("""remember\([^)]*bodyHere\)""").containsMatchIn(env))
        val still = src("ui/Frozen.kt").substringAfter("object PreviewCar").substringBefore("fun clear()")
        assertTrue(still, "PackFs.version.value" in still)
    }
}
