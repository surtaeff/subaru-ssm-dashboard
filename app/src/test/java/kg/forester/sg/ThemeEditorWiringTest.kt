package kg.forester.sg

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * How the theme editor is wired into the app (design-v2 B3/B4), read off the sources: the parts are Compose and Android
 * and have no JVM test of their own, so these keep the promises that matter from being lost in a later edit.
 */
class ThemeEditorWiringTest {
    private fun src(path: String) = File("src/main/java/kg/forester/sg/$path").readText()

    @Test fun theEditorReplacesTheAppInsteadOfComposingItTwice() {
        val main = src("MainActivity.kt")
        val at = main.indexOf("kg.forester.sg.ui.ThemeEditor.session != null")
        assertTrue("App opens the editor", at > 0)
        // first thing in the layout, before the narrow and the wide one, and it returns
        assertTrue(at < main.indexOf("if (maxWidth < 900.dp)"))
        assertTrue(main.substring(at, at + 300).contains("return@BoxWithConstraints"))
        assertTrue(main.contains("internal fun AppPreview(screen: Screen)"))
    }

    @Test fun editingIsForAParkedCar() {
        val e = src("ui/ThemeEditor.kt")
        assertTrue(e.contains("const val MOVING_KMH = 5"))
        // the demo's made-up drive doesn't lock it: the car stands (review: the same rule, read through derivedStateOf so a
        // sample doesn't recompose the page)
        assertTrue(e.contains("derivedStateOf { !demo && (sample.value.speedKmh ?: 0) > ThemeEditor.MOVING_KMH }"))
        assertTrue(e.contains("Редактор доступен на стоянке"))
    }

    @Test fun leavingWithoutSavingPutsEverythingBack() {
        val e = src("ui/ThemeEditor.kt")
        val cancel = e.substringAfter("fun cancel()").substringBefore("\n    }")
        assertTrue(cancel.contains("BoardLooks.set(b, l)"))
        assertTrue(cancel.contains("C.applyPalette(s.before)"))
        // the draft's looks never reach the settings while editing
        assertTrue(e.contains("BoardLooks.set(b, l, persist = false)"))
        // a look change with no colour change still reaches the preview
        assertTrue(e.contains("LaunchedEffect(draft.looks, comparing)"))
    }

    @Test fun theDraftIsAppliedWithoutBeingStored() {
        val e = src("ui/ThemeEditor.kt")
        assertTrue(e.contains("C.applyPalette(if (comparing) before else palette)"))
        assertFalse(e.contains("Repo.settings.uiTheme ="))
    }

    @Test fun theThemeSheetOffersOwnThemesAndTheEditor() {
        val p = src("ui/ThemePicker.kt")
        assertTrue(p.contains("\"Мои темы\""))
        assertTrue(p.contains("\"Создать тему\""))
        assertTrue(p.contains("ThemeStore.MAX_OWN"))
        listOf("\"Изменить\"", "\"Дублировать\"", "\"Поделиться\"", "\"Удалить\"").forEach { assertTrue(it, p.contains(it)) }
        assertTrue(p.contains("ThemeImportDialog"))
        // a sheet's close is an icon, not the text chip «Готово»
        assertFalse(p.substringAfter("fun ThemeDialog(").substringBefore("\n}\n").contains("Chip(\"Готово\""))
        assertTrue(src("ui/LookSheet.kt").contains("ThemeEditor.openForCurrent()"))
    }

    @Test fun aSliderDragIsOneUndoStep() {
        val tabs = src("ui/ThemeEditorTabs.kt")
        assertTrue(tabs.contains("if (first) push(it) else replace(it)"))
    }

    @Test fun glowAndBlurStayOffOnAWeakUnit() {
        val tabs = src("ui/ThemeEditorTabs.kt")
        assertTrue(tabs.contains("if (C.flat) SettingHint(\"Свечение на этой магнитоле выключено"))
        assertTrue(tabs.contains("if (C.flat) SettingHint(\"Размытие на этой магнитоле выключено"))
    }
}
