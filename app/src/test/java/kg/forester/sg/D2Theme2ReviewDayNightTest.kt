package kg.forester.sg

import kg.forester.sg.data.DayNight
import kg.forester.sg.data.DayNight.Mode
import kg.forester.sg.data.DayNight.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Calendar
import java.util.TimeZone

/** wip/d2-theme2 review: the day/night switch's place without summer time, the unit's night mode trusted while seen. */
class D2Theme2ReviewDayNightTest {
    private fun src(path: String) = File("src/main/java/kg/forester/sg/$path").readText()

    private fun utc(y: Int, m: Int, d: Int, h: Int, min: Int = 0): Long = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear(); set(y, m - 1, d, h, min)
    }.timeInMillis

    // ---- the time zone's middle without summer time

    @Test fun noPlaceKnownInSummerTimeTheThemeIsNotAnHourEarly() {
        val berlin = TimeZone.getTimeZone("Europe/Berlin")
        val evening = utc(2026, 7, 1, 18, 30) // 20:30 CEST, the sun still up at 15°E
        // before: the offset with summer time in it, the place taken 15° east, night at 20:30
        val withSummer = berlin.getOffset(evening)
        assertEquals(2 * 3_600_000, withSummer)
        assertEquals(Phase.NIGHT, DayNight.Engine().step(Mode.AUTO, 0, evening, withSummer, null, false, null, null))
        // now: the zone's standard middle
        assertEquals(3_600_000, DayNight.sunZoneOffset(berlin))
        assertEquals(15.0, DayNight.zoneLongitude(DayNight.sunZoneOffset(berlin)), 0.0)
        assertEquals(Phase.DAY, DayNight.Engine().step(Mode.AUTO, 0, evening, DayNight.sunZoneOffset(berlin), null, false, null, null))
        // the same all year, and where there is no summer time nothing changes
        assertEquals(DayNight.sunZoneOffset(berlin), berlin.rawOffset)
        assertEquals(6 * 3_600_000, DayNight.sunZoneOffset(TimeZone.getTimeZone("Asia/Bishkek")))
        val tick = src("ui/DayNightUi.kt").substringAfter("private fun dayNightTick(").substringBefore("\n}\n")
        assertTrue(tick.contains("DayNight.sunZoneOffset(java.util.TimeZone.getDefault())"))
        assertFalse(tick.contains("getOffset("))
    }

    // ---- the unit's night mode trusted while it is seen to change, not for ever

    @Test fun aUnitSeenToChangeOnceAndStuckSinceGoesBackToTheSun() {
        val now = utc(2026, 12, 1, 18, 0)
        assertFalse("never seen", DayNight.trusted(0L, now))
        assertTrue(DayNight.trusted(now - 3_600_000L, now))
        assertTrue(DayNight.trusted(now - DayNight.TRUST_MS, now))
        assertFalse("a week and more", DayNight.trusted(now - DayNight.TRUST_MS - 1, now))
        // a unit's clock behind the one it was seen at (no time from the net or GPS yet): still recent
        assertTrue(DayNight.trusted(now + 86_400_000L, now))
        // the first builds' «1»: long ago, looked at again
        assertFalse(DayNight.trusted(1L, now))
        // the stuck unit at midnight in Бишкек: before, trusted for ever, day by its stuck «day»; now the sun says night
        val midnight = utc(2026, 12, 1, 18, 0)
        assertEquals(Phase.DAY, DayNight.Engine().step(Mode.AUTO, 0, midnight, 6 * 3_600_000, false, true, 42.87, 74.59))
        assertEquals(Phase.NIGHT, DayNight.Engine().step(Mode.AUTO, 0, midnight, 6 * 3_600_000, false,
            DayNight.trusted(midnight - 30L * 86_400_000L, midnight), 42.87, 74.59))
        // wired: each change seen is the new time; the tick asks with the wall clock
        val ui = src("ui/DayNightUi.kt")
        assertTrue(ui.contains("DayNightPrefs.systemSeenAt = System.currentTimeMillis()"))
        // the trust itself goes through Engine.step(cfg, …), run in D2Theme2BehaviourTest
        assertTrue(ui.contains("engine.step(cfg, android.os.SystemClock.elapsedRealtime(), utc, zone, systemNight, DayNightPrefs.systemSeenAt,"))
    }
}
