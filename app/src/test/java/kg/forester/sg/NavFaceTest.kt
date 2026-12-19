package kg.forester.sg

import kg.forester.sg.data.NavFace
import kg.forester.sg.data.NavFace.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The 3D widget's navigation face (design spec F2): when it shows, and what the arrival line is read as. */
class NavFaceTest {
    private val t0 = 1_766_000_000_000L

    @Test fun aHintBringsTheMapUpAndItGoesBack20sAfterTheLast() {
        val m = NavFace.Machine()
        assertFalse(m.update(t0, guiding = false, Mode.AUTO))
        assertTrue("a navigator guides", m.update(t0 + 1_000, guiding = true, Mode.AUTO))
        assertTrue(m.update(t0 + 5_000, guiding = true, Mode.AUTO))
        // the hint is gone for a moment (a tunnel, a redraw): the map stays
        assertTrue(m.update(t0 + 6_000, guiding = false, Mode.AUTO))
        assertTrue(m.update(t0 + 5_000 + NavFace.HOLD_MS - 1, guiding = false, Mode.AUTO))
        assertFalse("20 s without a hint: the car again", m.update(t0 + 5_000 + NavFace.HOLD_MS, guiding = false, Mode.AUTO))
    }

    @Test fun theButtonWinsUntilTheTripChanges() {
        val m = NavFace.Machine()
        m.update(t0, guiding = true, Mode.AUTO)
        assertFalse("the driver wants the car back", m.toggle(t0 + 1_000, guiding = true, Mode.AUTO))
        assertFalse("and keeps it while guidance goes on", m.update(t0 + 30_000, guiding = true, Mode.AUTO))
        // guidance ends, then a new route: the map comes back by itself
        assertFalse(m.update(t0 + 31_000 + NavFace.HOLD_MS, guiding = false, Mode.AUTO))
        assertTrue(m.update(t0 + 120_000, guiding = true, Mode.AUTO))
        // and with no route the button shows the map all the same, until a route starts and ends
        val n = NavFace.Machine()
        n.update(t0, guiding = false, Mode.AUTO)
        assertTrue(n.toggle(t0 + 1_000, guiding = false, Mode.AUTO))
        assertTrue(n.update(t0 + 60_000, guiding = false, Mode.AUTO))
        assertFalse(n.toggle(t0 + 61_000, guiding = false, Mode.AUTO))
    }

    @Test fun onlyByTheButtonAndNever() {
        val b = NavFace.Machine()
        assertFalse("a route alone does nothing", b.update(t0, guiding = true, Mode.BUTTON))
        assertTrue(b.toggle(t0 + 1_000, guiding = true, Mode.BUTTON))
        assertTrue("stays through the end of the route", b.update(t0 + 100_000, guiding = false, Mode.BUTTON))
        assertFalse(b.toggle(t0 + 101_000, guiding = false, Mode.BUTTON))
        val n = NavFace.Machine()
        assertFalse(n.update(t0, guiding = true, Mode.NEVER))
        assertFalse(n.toggle(t0 + 1, guiding = true, Mode.NEVER))
        assertFalse(n.update(t0 + 2, guiding = true, Mode.NEVER))
    }

    @Test fun theModeReadsBackAndAnUnknownOneIsAuto() {
        for (m in Mode.entries) assertEquals(m, Mode.of(m.id))
        assertEquals(Mode.AUTO, Mode.of(null))
        assertEquals(Mode.AUTO, Mode.of("sometimes"))
    }

    // ---- the arrival line

    @Test fun yandexsOwnLayout() {
        val e = NavFace.eta("4,2 км · 12 мин · 18:54")
        assertEquals(4200.0, e.leftM!!, 0.01)
        assertEquals(12, e.leftMin)
        assertEquals("18:54", e.arrival)
    }

    @Test fun googleInRussianAndEnglish() {
        val ru = NavFace.eta("12 мин · 4,2 км · прибытие в 18:54")
        assertEquals(4200.0, ru.leftM!!, 0.01)
        assertEquals(12, ru.leftMin)
        assertEquals("18:54", ru.arrival)
        val en = NavFace.eta("1 h 5 min · 63 km · ETA 18:54")
        assertEquals(63_000.0, en.leftM!!, 0.01)
        assertEquals(65, en.leftMin)
        assertEquals("18:54", en.arrival)
    }

    @Test fun hoursMetresAndMilesAndAClockThatIsNoDuration() {
        assertEquals(125, NavFace.eta("2 ч 5 мин").leftMin)
        assertEquals(850.0, NavFace.eta("850 м").leftM!!, 0.01)
        assertEquals(1609.344 * 3, NavFace.eta("3 mi · 7 min").leftM!!, 0.01)
        val clockOnly = NavFace.eta("прибытие 9:05")
        assertNull("18:54 is not 18 h 54 min", clockOnly.leftMin)
        assertEquals("9:05", clockOnly.arrival)
        assertTrue(NavFace.eta("").empty)
        assertTrue(NavFace.eta("Продолжайте движение").empty)
        // «м» inside a word is no metre
        assertNull(NavFace.eta("5 минут").leftM)
        assertEquals(5, NavFace.eta("5 минут").leftMin)
    }

    /**
     * A long trip: Yandex writes «1 245 км» (thousands apart by a no-break or a thin space), Google in English «1,245 km»;
     * read as 245 km / 1.245 km the face showed a fifth of the way left. And a distance with two decimals is no clock.
     */
    @Test fun thousandsAreOneNumberAndADistanceIsNoArrivalTime() {
        for (sp in listOf(" ", "\u00A0", "\u202F", "\u2009")) {
            val e = NavFace.eta("1${sp}245${sp}км · 14${sp}ч 35${sp}мин · 19:12")
            assertEquals("separator U+%04X".format(sp[0].code), 1_245_000.0, e.leftM!!, 0.01)
            assertEquals(14 * 60 + 35, e.leftMin)
            assertEquals("19:12", e.arrival)
        }
        assertEquals(1_245_000.0, NavFace.eta("14 hr 35 min · 1,245 km · ETA 19:12").leftM!!, 0.01)
        assertEquals(12_300.0, NavFace.eta("12 300 м").leftM!!, 0.01)
        // the plain ones stay as they were
        assertEquals(4200.0, NavFace.eta("4,2 км").leftM!!, 0.01)
        assertEquals(1500.0, NavFace.eta("1.5 km").leftM!!, 0.01)
        // «10.25 km» is a distance, not 10:25; the real clock is the arrival
        val km = NavFace.eta("10.25 km · 15 min · 18:54")
        assertEquals(10_250.0, km.leftM!!, 0.01)
        assertEquals("18:54", km.arrival)
        assertNull(NavFace.eta("12.30 km").arrival)
        // the minutes are not read out of a clock written with a dot either
        assertEquals("9:05", NavFace.eta("прибытие 9.05").arrival)
    }

    @Test fun aHintWithNoArrowGetsOneFromItsWords() {
        assertEquals("right", NavFace.kindOf("Поверните направо на Киевскую"))
        assertEquals("left", NavFace.kindOf("Turn left onto Main St"))
        assertEquals("slight_left", NavFace.kindOf("Держитесь левее, проспект Чуй"))
        assertEquals("slight_right", NavFace.kindOf("Keep right at the fork"))
        assertEquals("sharp_right", NavFace.kindOf("Резко направо"))
        assertEquals("uturn_left", NavFace.kindOf("Развернитесь"))
        assertEquals("round", NavFace.kindOf("На круговом движении 2-й съезд"))
        assertEquals("straight", NavFace.kindOf("Продолжайте движение прямо"))
        assertEquals("finish", NavFace.kindOf("Вы прибыли"))
        assertNull(NavFace.kindOf("Улица Киевская"))
    }

    @Test fun progressAndDurations() {
        assertEquals(0.25f, NavFace.progress(4000.0, 3000.0)!!, 1e-5f)
        assertEquals(0f, NavFace.progress(4000.0, 5000.0)!!, 0f)
        assertNull(NavFace.progress(null, 3000.0))
        assertNull(NavFace.progress(0.0, 0.0))
        assertEquals("12 мин", NavFace.durationText(12))
        assertEquals("1 ч 05 мин", NavFace.durationText(65))
        assertEquals("2ГИС", NavFace.appName("ru.dublgis.dgismobile"))
        assertEquals("Яндекс Навигатор", NavFace.appName("ru.yandex.yandexnavi"))
        assertNull(NavFace.appName("com.example"))
    }

    @Test fun theFaceSaysTheYandexMapCannotBeEmbedded() {
        // spec F2: say it plainly in the settings, not only in the docs
        val ui = File("src/main/java/kg/forester/sg/ui/SceneTile.kt").readText()
        assertTrue("Живую карту Яндекс Навигатора встроить нельзя" in ui)
    }
}
