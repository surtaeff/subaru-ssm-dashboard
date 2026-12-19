package kg.forester.sg

import androidx.compose.ui.graphics.Color
import kg.forester.sg.data.SceneStyle
import kg.forester.sg.data.ThemeDefaults
import kg.forester.sg.ui.Palette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * wip/d2-scene × wip/d2-theme: a new install starts in «Графит» (ThemeDefaults: settings empty, installed not updated)
 * and with «Авто по теме» behind the 3D car; everyone else keeps their look and the classic scene. One rule for both.
 */
class ThemeSceneDefaultTest {
    @Test fun aNewInstallGetsTheNightSceneOfItsGraphite() {
        assertEquals("graphite", ThemeDefaults.firstTheme(empty = true, firstInstall = 1000L, lastUpdate = 1000L))
        val scene = SceneStyle.initial(null, newInstall = true)
        assertEquals(SceneStyle.AUTO, scene)
        // «Авто по теме» in «Графит», a dark theme (as SceneTile tells it): the night scene
        assertEquals(SceneStyle.NIGHT, SceneStyle.resolve(scene, dark = Palette.GRAPHITE.hair == Color.White))
    }

    @Test fun everyoneElseKeepsTheClassicScene() {
        // updated, restored settings, unknown times: no «Графит», and unset is the classic scene
        assertEquals(null, ThemeDefaults.firstTheme(true, 1000L, 2000L))
        assertEquals(null, ThemeDefaults.firstTheme(false, 1000L, 1000L))
        assertEquals(SceneStyle.CLASSIC, SceneStyle.initial(null, newInstall = false))
    }

    /** Both written in the one branch of the start; the scene's unset value no longer hangs on when it is first read. */
    @Test fun theSettingsWriteBothFromTheOneRule() {
        val repo = File("src/main/java/kg/forester/sg/data/Repo.kt").readText()
        val init = repo.substring(repo.indexOf("class Settings private constructor("), repo.indexOf("var tankL"))
        val branch = init.substringAfter("ThemeDefaults.firstTheme(empty,").substringBefore("\n    }")
        assertTrue(branch, "putString(\"uiTheme\", it)" in branch && "putString(\"car3dScene\", SceneStyle.initial(null, newInstall = true).id)" in branch)
        val getter = repo.substringAfter("var car3dScene: String").substringBefore("set(v)")
        assertTrue(getter, "SceneStyle.initial(null, newInstall = false)" in getter && "setupDone" !in getter)
    }
}
