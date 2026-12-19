package kg.forester.sg

import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.ui.ThemeBuild
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.unit.dp
import java.io.File

/** A theme's header «скрыта на экранах с приборами» and its rail's width (design-v2 A3/B1). */
class ThemeHeaderRailTest {
    private fun src(path: String) = File("src/main/java/kg/forester/sg/$path").readText()

    @Test fun bothComeBackAndDefaultsAreLeftOut() {
        val t = ThemeSpec("t-hr1", "Без шапки", "graphite",
            rail = ThemeSpec.RailSpec(width = ThemeSpec.RailWidth.WIDE), header = ThemeSpec.HeaderSpec(hidden = true))
        assertEquals(t, ThemeSpec.parse(t.format()))
        val json = t.format()
        assertTrue(json, json.contains("\"wd\":\"wide\"") && json.contains("\"hb\":true"))
        val plain = ThemeSpec("t-hr2", "Обычная", "graphite")
        assertFalse(plain.format().contains("wd"))
        assertFalse(plain.format().contains("hb"))
        // a theme from before these options: header shown, width as the names need
        val old = ThemeSpec.parse("""{"v":1,"id":"t-old","n":"Старая","b":"neon","rail":{"lb":false},"hd":{"cp":true,"vl":true}}""")!!
        assertEquals(ThemeSpec.RailWidth.BASE, old.rail.width)
        assertFalse(old.header.hidden)
        assertTrue(old.header.compact)
    }

    @Test fun anUnknownWidthIsTheBase() {
        val t = ThemeSpec.parse("""{"v":1,"id":"t-w","n":"W","b":"neon","rail":{"lb":true,"wd":"huge"}}""")!!
        assertEquals(ThemeSpec.RailWidth.BASE, t.rail.width)
    }

    @Test fun thePaletteCarriesThem() {
        val p = ThemeBuild.build(ThemeSpec("t-hr3", "Т", "graphite",
            rail = ThemeSpec.RailSpec(width = ThemeSpec.RailWidth.COMPACT), header = ThemeSpec.HeaderSpec(hidden = true)))
        assertTrue(p.headerHidden)
        assertEquals(0.85f, p.railScale, 0.001f)
        val q = ThemeBuild.build(ThemeSpec("t-hr4", "Т", "graphite"))
        assertFalse(q.headerHidden)
        assertEquals(1f, q.railScale, 0f)
        // the widths in order, narrow to wide
        assertTrue(ThemeSpec.RailWidth.COMPACT.scale < ThemeSpec.RailWidth.BASE.scale && ThemeSpec.RailWidth.BASE.scale < ThemeSpec.RailWidth.WIDE.scale)
    }

    @Test fun theLayoutLeavesTheHeaderOutOnlyOnTheGaugeScreensBesideARail() {
        val main = src("MainActivity.kt")
        val rule = main.substringAfter("internal fun headerHidden(").substringBefore("\n\n")
        assertTrue(rule, rule.contains("lookBoard(screen) != null") && rule.contains("navPos != \"top\"") && rule.contains("navPos != \"bottom\""))
        // «Check Engine» brings it back
        assertTrue(main.substringAfter("private fun rememberHeaderHidden(").substringBefore("\n\n").contains("!kg.forester.sg.ui.rememberCheckEngineShown()"))
        // the app and the editor's preview both
        assertEquals(2, Regex("if \\(!rememberHeaderHidden\\(screen, navPos\\)\\) \\{ TopBar").findAll(main).count())
        // the clock goes to the rail, and all the header's buttons with it: nothing needs the header (review follow-up)
        val rail = main.substringAfter("private fun NavRail(").substringBefore("\n}\n")
        assertTrue(rail.contains("if (noHeader) RailTop(railWidth(car))"))
        assertTrue(rail.contains("if (noHeader) RailFoot(railWidth(car))"))
        val top = main.substringAfter("private fun RailTop(").substringBefore("\n}\n")
        assertTrue(top.contains("LinkIcon(") && top.contains("GpsIcon(") && top.contains("DemoPill(") && top.contains("tiny = true"))
        val foot = main.substringAfter("private fun RailFoot(").substringBefore("\n}\n")
        assertTrue(foot.contains("ThemeButton(") && foot.contains("ExitButton("))
        // the exit stays out where the app is the unit's home, as in the header
        assertTrue(foot.contains("if (homeApp)"))
        // the width: an own theme's factor, never under a tap
        assertTrue(main.contains("maxOf(railNatural(car) * k, car.tap + 4.dp)"))
    }

    @Test fun theRailsSmallButtonsPairOnlyWhereTheyFit() {
        // the compact rail (a tap + 4 dp, 68 dp) one under the other; the usual (96 dp and more at labels) … the wide in pairs
        assertFalse(railPairs(68.dp))
        assertFalse(railPairs(100.dp))
        assertTrue(railPairs(112.dp))
        assertTrue(railPairs(140.dp))
        assertEquals(52f, RAIL_TOOL_H.value)
    }
}
