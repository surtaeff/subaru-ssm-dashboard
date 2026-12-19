package kg.forester.sg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Where wip/addons meets the branches merged before it (beta20-int): the new presets page, the scene's 3D card, the
 * debug-only adb extras, and the preset pictures of a body that is still a pack on its way.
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
