package kg.forester.sg

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** «Не гасить экран»: on unless turned off, the window follows the switch at once, and the switch is in «Экран». */
class KeepScreenOnTest {
    private fun src(path: String) = File("src/main/java/kg/forester/sg/$path").readText()

    @Test fun onByDefaultAndKeptInRepo() {
        val repo = src("data/Repo.kt")
        assertTrue(repo.contains("p.getBoolean(\"keepScreenOn\", true)"))
        assertTrue(repo.contains("Repo.keepScreenOn.value = v"))
        assertTrue(repo.contains("keepScreenOn.value = settings.keepScreenOn"))
    }

    /**
     * The window's flag and the root view's keepScreenOn both (some phones' firmware drops the flag), set at once on a
     * change of the switch and again on every return to the app (beta20: applyKeepScreenOn, onResume).
     */
    @Test fun windowFollowsTheSetting() {
        val act = src("MainActivity.kt")
        assertTrue(act.contains("Repo.keepScreenOn.collect { applyKeepScreenOn(it) }"))
        assertTrue(Regex("""fun applyKeepScreenOn\(on: Boolean\) \{\s+if \(on\) window\.addFlags\([\w.]*FLAG_KEEP_SCREEN_ON\)\s+else window\.clearFlags\([\w.]*FLAG_KEEP_SCREEN_ON\)\s+window\.decorView\.keepScreenOn = on""")
            .containsMatchIn(act))
        val resume = act.substring(act.indexOf("override fun onResume()"))
        assertTrue(resume.substring(0, resume.indexOf("\n    }")).contains("applyKeepScreenOn(Repo.keepScreenOn.value)"))
    }

    @Test fun switchIsInTheScreenPanel() {
        val ui = src("ui/LogSettingsScreens.kt")
        val panel = ui.substring(ui.indexOf("PanelTitle(Lucide.Monitor, \"Экран\")"), ui.indexOf("SettingsSection(\"Единицы\")"))
        assertTrue(panel.contains("SwitchRow(\"Не гасить экран\""))
        assertTrue(panel.contains("Repo.settings.keepScreenOn = it"))
    }
}
