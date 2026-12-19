package kg.forester.sg

import kg.forester.sg.data.DayNight
import kg.forester.sg.data.DayNight.Mode
import kg.forester.sg.data.DayNight.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Calendar
import java.util.TimeZone

/** «Днём / ночью»: the sun worked out here, the switch that doesn't flicker, the settings that come back. */
class DayNightTest {
    private fun utc(y: Int, m: Int, d: Int, h: Int, min: Int = 0): Long = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear(); set(y, m - 1, d, h, min)
    }.timeInMillis

    // Бишкек
    private val lat = 42.87
    private val lon = 74.59
    private val zone = 6 * 3_600_000

    @Test fun theSunIsWhereItShouldBe() {
        // the summer solstice at local noon (07:03 UTC): 90 − 42.87 + 23.44 = 70.6°
        assertEquals(70.6, DayNight.sunElevation(lat, lon, utc(2026, 6, 21, 7, 3)), 0.6)
        // the winter one: 90 − 42.87 − 23.44 = 23.7°
        assertEquals(23.7, DayNight.sunElevation(lat, lon, utc(2026, 12, 21, 7, 0)), 0.6)
        // the equator at the equinox, noon at Greenwich
        assertEquals(89.5, DayNight.sunElevation(0.0, 0.0, utc(2026, 3, 20, 12, 7)), 1.0)
        // local midnight: well under
        assertTrue(DayNight.sunElevation(lat, lon, utc(2026, 6, 21, 19, 0)) < -20)
    }

    @Test fun sunsetAndSunriseComeAtTheirHours() {
        // Бишкек on 1 October: sunset about 18:47 local (12:47 UTC), the theme some 8 minutes after it, at −2°;
        // sunrise on the 2nd about 07:00 (01:00 UTC), the theme some 8 minutes after it, at +0.5°
        val set = DayNight.nextChange(lat, lon, utc(2026, 10, 1, 6, 0), Phase.DAY)!!
        assertEquals(utc(2026, 10, 1, 12, 55).toDouble(), set.toDouble(), 15 * 60_000.0)
        val rise = DayNight.nextChange(lat, lon, utc(2026, 10, 1, 18, 0), Phase.NIGHT)!!
        assertEquals(utc(2026, 10, 2, 1, 8).toDouble(), rise.toDouble(), 15 * 60_000.0)
        // the polar summer at Мурманск's latitude far north: no night for a day
        assertNull(DayNight.nextChange(78.0, 15.0, utc(2026, 6, 21, 0, 0), Phase.DAY))
    }

    @Test fun theBandBetweenDayAndNightKeepsWhatWasThere() {
        assertEquals(Phase.NIGHT, DayNight.bySun(Phase.DAY, -3.0))
        assertEquals(Phase.DAY, DayNight.bySun(Phase.NIGHT, 1.0))
        assertEquals(Phase.DAY, DayNight.bySun(Phase.DAY, -1.0))
        assertEquals(Phase.NIGHT, DayNight.bySun(Phase.NIGHT, -1.0))
        assertEquals(Phase.NIGHT, DayNight.bySun(Phase.NIGHT, 0.0))
    }

    @Test fun aWholeDayIsTwoSwitchesEvenWithAPlaceThatJumps() {
        val e = DayNight.Engine()
        var switches = 0
        var last: Phase? = null
        val start = utc(2026, 10, 1, 0, 0)
        for (minute in 0 until 24 * 60) {
            // a network fix and a GPS one, 0.3° apart, taking turns
            val jitter = if (minute % 2 == 0) 0.3 else -0.3
            val p = e.step(Mode.AUTO, minute * 60_000L, start + minute * 60_000L, zone, null, false, lat + jitter, lon + jitter)
            if (last != null && p != last) switches++
            last = p
        }
        assertEquals(2, switches)
        assertEquals(DayNight.Source.SUN, e.source)
    }

    @Test fun theUnitsSignalMustHoldBeforeItSwitches() {
        val e = DayNight.Engine()
        val noon = utc(2026, 10, 1, 7, 0)
        assertEquals(Phase.DAY, e.step(Mode.AUTO, 0, noon, zone, false, true, lat, lon))
        // a tunnel's mouth: the lights on for 8 s, then off
        assertEquals(Phase.DAY, e.step(Mode.AUTO, 400_000, noon, zone, true, true, lat, lon))
        assertEquals(Phase.DAY, e.step(Mode.AUTO, 408_000, noon, zone, false, true, lat, lon))
        assertEquals(Phase.DAY, e.step(Mode.AUTO, 420_000, noon, zone, false, true, lat, lon))
        // on for good: once it held 15 s
        assertEquals(Phase.DAY, e.step(Mode.AUTO, 500_000, noon, zone, true, true, lat, lon))
        assertEquals(Phase.DAY, e.step(Mode.AUTO, 510_000, noon, zone, true, true, lat, lon))
        assertEquals(Phase.NIGHT, e.step(Mode.AUTO, 515_000, noon, zone, true, true, lat, lon))
        assertEquals(DayNight.Source.SYSTEM, e.source)
        // off again soon after: the switch keeps for five minutes
        assertEquals(Phase.NIGHT, e.step(Mode.AUTO, 540_000, noon, zone, false, true, lat, lon))
        assertEquals(Phase.NIGHT, e.step(Mode.AUTO, 700_000, noon, zone, false, true, lat, lon))
        assertEquals(Phase.DAY, e.step(Mode.AUTO, 515_000 + DayNight.MIN_DWELL_MS, noon, zone, false, true, lat, lon))
    }

    @Test fun aUnitNeverSeenToChangeItsNightModeSaysNothing() {
        val e = DayNight.Engine()
        // stuck at «night» (a dark system theme), but noon in Бишкек
        assertEquals(Phase.DAY, e.step(Mode.AUTO, 0, utc(2026, 10, 1, 7, 0), zone, true, false, lat, lon))
        assertEquals(DayNight.Source.SUN, e.source)
    }

    @Test fun noPlaceKnownGoesByTheTimeZone() {
        val e = DayNight.Engine()
        // 23:00 local in UTC+6
        assertEquals(Phase.NIGHT, e.step(Mode.AUTO, 0, utc(2026, 10, 1, 17, 0), zone, null, false, null, null))
        assertEquals(DayNight.Source.ZONE, e.source)
        assertEquals(90.0, DayNight.zoneLongitude(zone), 0.0)
    }

    @Test fun theDriversPickCountsAtOnceAndSoDoesAuto() {
        val e = DayNight.Engine()
        val noon = utc(2026, 10, 1, 7, 0)
        assertEquals(Phase.DAY, e.step(Mode.AUTO, 0, noon, zone, null, false, lat, lon))
        assertEquals(Phase.NIGHT, e.step(Mode.NIGHT, 1_000, noon, zone, null, false, lat, lon))
        assertEquals(DayNight.Source.MANUAL, e.source)
        // back to «Авто» a second later: day at once, no five minutes' wait
        assertEquals(Phase.DAY, e.step(Mode.AUTO, 2_000, noon, zone, null, false, lat, lon))
    }

    @Test fun theSettingsComeBack() {
        val c = DayNight.Config(on = true, day = "mint", night = "t-abc123", mode = Mode.NIGHT)
        assertEquals(c, DayNight.Config.parse(c.format()))
        assertEquals(DayNight.Config(), DayNight.Config.parse(null))
        assertEquals(DayNight.Config(), DayNight.Config.parse("{не то"))
        assertEquals(Mode.AUTO, DayNight.Config.parse("""{"on":true,"m":"sometimes"}""").mode)
        assertEquals("graphite", c.copy(night = "graphite").themeFor(Phase.NIGHT))
        assertEquals("mint", c.themeFor(Phase.DAY))
    }

    @Test fun thePlaceIsKeptOnlyWhenItMoved() {
        assertEquals(42.87 to 74.59, DayNight.parsePlace("42.870,74.590"))
        assertNull(DayNight.parsePlace(""))
        assertNull(DayNight.parsePlace("95,10"))
        assertNull(DayNight.parsePlace("x,y"))
        assertTrue(DayNight.placeMoved(null, 1.0, 1.0))
        assertFalse(DayNight.placeMoved(42.87 to 74.59, 42.9, 74.6))
        assertTrue(DayNight.placeMoved(42.87 to 74.59, 43.5, 74.6))
    }

    @Test fun theSwitchIsWiredWhereItShouldBe() {
        val main = File("src/main/java/kg/forester/sg/MainActivity.kt").readText()
        assertTrue(main.substringAfter("fun App()").substringBefore("BoxWithConstraints(").contains("DayNightRunner()"))
        val ui = File("src/main/java/kg/forester/sg/ui/DayNightUi.kt").readText()
        // never under the theme editor
        assertTrue(ui.substringAfter("private fun dayNightTick(").contains("if (ThemeEditor.session != null) return"))
        // the night's choice is of dark themes only
        assertTrue(ui.contains("all.filter(::isDark)"))
        val sheet = File("src/main/java/kg/forester/sg/ui/ThemePicker.kt").readText()
        assertTrue(sheet.substringAfter("fun ThemeDialog(").substringBefore("\n}\n").contains("DayNightSection()"))
        assertNotNull(Regex("chooseTheme\\(p\\.id, isDark\\(p\\)\\)").find(sheet))
    }

    @Test fun aSavedOrDeletedThemeKeepsThePairRight() {
        val e = File("src/main/java/kg/forester/sg/ui/ThemeEditor.kt").readText()
        // saved in the editor with the pair on: it becomes the phase's theme, not put back by the switch
        assertTrue(e.substringAfter("fun save(t: ThemeSpec)").substringBefore("\n    }").contains("chooseTheme(saved.id, isDark(ThemeBuild.build(saved))) { ThemeStore.apply(saved) }"))
        // deleted: its base takes its place in the pair, a dark one at night
        val store = File("src/main/java/kg/forester/sg/data/ThemeStore.kt").readText()
        val del = store.substringAfter("fun delete(id: String)").substringBefore("\n    }\n")
        assertTrue(del.contains("DayNightPrefs.set("))
        assertTrue(del.contains("DayNight.DEFAULT_NIGHT"))
    }
}
