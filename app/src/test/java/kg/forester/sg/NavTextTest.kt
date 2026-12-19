package kg.forester.sg

import kg.forester.sg.data.NavFace
import kg.forester.sg.data.NavText
import kg.forester.sg.data.NavText.Fields
import kg.forester.sg.service.NavGuidance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Navigators' notifications read into a turn hint (NavText), 2GIS's among them. Only one 2GIS sample exists: the logs
 * of 2026-12 (V88XSF67, Android 10, «nav hint: ru.dublgis.dgismobile no manoeuvre in it» with no layout of its own),
 * whose shape is reproduced here; its words are not in the log and are made up. The other 2GIS shapes are the ones
 * navigators print (unverified for 2GIS itself): one line with «через», the hint in the big text or the lines only.
 */
class NavTextTest {
    @Test fun dgisAsTheLogsSawItHasNoManoeuvre() {
        // no digit in the title or the text, no layout of its own (fromViews gives nothing): no hint, as before
        assertNull(NavText.parts(Fields(title = "2ГИС", text = "Навигатор работает в фоновом режиме"), "2ГИС"))
        assertNull(NavText.parts(Fields(title = "2ГИС", text = "Ведём по маршруту"), "2ГИС"))
        assertNull(NavText.parts(Fields(title = "Маршрут построен", text = "Нажмите, чтобы вернуться в приложение"), "2ГИС"))
        // the digit of its name is no number of the road: no hint «2ГИС» where the distance goes, not even as before
        assertEquals(false, Fields(title = "2ГИС", text = "Ведём по маршруту").digits("2ГИС"))
        assertEquals(false, Fields(title = "2GIS", text = "Ведём по маршруту").digits("2ГИС", all = false))
        assertEquals(true, Fields(title = "2ГИС", big = "Через 300 м поверните").digits("2ГИС"))
        assertEquals(false, Fields(title = "2ГИС", big = "Через 300 м поверните").digits("2ГИС", all = false))
        // its shape goes to the log, never its words
        assertEquals("title(4#) text(17)", NavGuidance.shape(Fields(title = "2ГИС", text = "Ведём по маршруту"), null))
        assertEquals("title(7) big(41#)", NavGuidance.shape(Fields(title = "Маршрут", big = "Через 300 м поверните направо на Киевскую"), null))
    }

    @Test fun googleAndYandexReadAsBefore() {
        val g = NavText.parts(Fields(title = "300 м", text = "Поверните направо на ул. Ленина", sub = "12 мин · 4,2 км · 18:54"))!!
        assertEquals("300 м", g.distance)
        assertEquals("Поверните направо на ул. Ленина", g.instruction)
        assertEquals("ул. Ленина", g.street)
        assertEquals("12 мин · 4,2 км · 18:54", g.eta)
        val en = NavText.parts(Fields(title = "500 ft", text = "Turn right onto Main St", sub = "15 min · 7.2 mi · 6:54 PM ETA"))!!
        assertEquals("500 ft", en.distance)
        assertEquals("Main St", en.street)
        assertEquals("15 min · 7.2 mi · 6:54 PM ETA", en.eta)
        // Yandex's own layout as NavGuidance reads it: the street alone, its letters untouched
        val y = NavText.parts(Fields(title = "350 м", text = "ул. Ленина", sub = "12 км · 18 мин · 17:42"))!!
        assertEquals("350 м", y.distance)
        assertEquals("ул. Ленина", y.instruction)
        assertEquals("ул. Ленина", y.street)
        assertEquals("17:42", NavFace.eta(y.eta).arrival)
    }

    @Test fun theWholeHintInOneLine() {
        // the app's name in the title, «через» before the distance
        val a = NavText.parts(Fields(title = "2ГИС", text = "Через 300 м поверните направо на Киевскую"), "2ГИС")!!
        assertEquals("300 м", a.distance)
        assertEquals("Поверните направо на Киевскую", a.instruction)
        assertEquals("Киевскую", a.street)
        assertEquals("right", NavFace.kindOf(a.instruction))
        // the distance last, a decimal comma, a no-break space
        val b = NavText.parts(Fields(text = "Поверните налево через 1,2\u00A0км"))!!
        assertEquals("1,2 км", b.distance)
        assertEquals("Поверните налево", b.instruction)
        // the distance first with a comma; separators inside one field
        val c = NavText.parts(Fields(title = "Навигатор", text = "250 м, держитесь левее, проспект Чуй"))!!
        assertEquals("250 м", c.distance)
        assertEquals("Держитесь левее, проспект Чуй", c.instruction)
        assertEquals("проспект Чуй", c.street)
        val d = NavText.parts(Fields(title = "2GIS", text = "In 400 m turn left onto Abay Ave · 9 min · 18:12"), "2GIS")!!
        assertEquals("400 m", d.distance)
        assertEquals("Turn left onto Abay Ave", d.instruction)
        assertEquals("9 min · 18:12", d.eta)
    }

    @Test fun theWordsInTheTitleTheDistanceInTheText() {
        val p = NavText.parts(Fields(title = "Поверните направо", text = "800 м"))!!
        assertEquals("800 м", p.distance)
        assertEquals("Поверните направо", p.instruction)
    }

    @Test fun theHintOnlyInTheBigTextOrTheLines() {
        val big = NavText.parts(Fields(title = "2ГИС", text = "Ведём по маршруту", big = "Через 150 м резко налево\nПрибытие в 17:42"), "2ГИС")!!
        assertEquals("150 м", big.distance)
        assertEquals("Резко налево", big.instruction)
        assertEquals("Прибытие в 17:42", big.eta)
        assertTrue(Fields(big = "Через 150 м").digits("2ГИС"))
        val lines = NavText.parts(Fields(title = "2ГИС", lines = listOf("1,5 км", "На круговом движении 2-й съезд", "25 мин")), "2ГИС")!!
        assertEquals("1,5 км", lines.distance)
        assertEquals("round", NavFace.kindOf(lines.instruction))
        // the roundabout's exit is no street
        assertEquals("", lines.street)
        assertEquals("25 мин", lines.eta)
    }

    @Test fun numbersInNamesAreNoDistance() {
        assertNull(NavText.distanceIn("ул. 8 Марта"))
        assertNull(NavText.distanceIn("трасса М5 «Урал»"))
        // a distance inside the words, neither leading, after «через» nor last: not the turn's
        assertNull(NavText.distanceIn("Поверните на 2 км дорогу направо"))
        val p = NavText.parts(Fields(title = "300 м", text = "Поверните налево на ул. 8 Марта"))!!
        assertEquals("300 м", p.distance)
        assertEquals("ул. 8 Марта", p.street)
        // only the arrival line: a time and a route distance are no manoeuvre
        assertNull(NavText.parts(Fields(title = "2ГИС", text = "12 мин · 4,2 км")))
    }

    @Test fun theSideIsTheManoeuvresNotTheStreets() {
        assertEquals("sharp_right", NavFace.kindOf("Резко направо на Левобережную"))
        assertEquals("right", NavFace.kindOf("Поверните направо на Кольцевую"))
        assertEquals("left", NavFace.kindOf("Turn left onto Wright St"))
        assertEquals("round", NavFace.kindOf("Съезд с кольца на ул. Ленина"))
        assertEquals("round", NavFace.kindOf("Въезд на кольцо"))
        assertEquals("slight_left", NavFace.kindOf("Плавный поворот налево"))
        assertEquals("slight_right", NavFace.kindOf("Держитесь правой полосы"))
        assertEquals("finish", NavFace.kindOf("Вы приехали"))
        assertEquals("finish", NavFace.kindOf("Конец маршрута"))
        assertNull(NavFace.kindOf("Ведём по маршруту"))
        assertNull(NavFace.kindOf("Copyright 2GIS"))
    }

    @Test fun dgisDashboardTimesEachAsWhatItIs() {
        val e = NavFace.etaOf("12 км", "18 мин", "17:42")
        assertEquals(12_000.0, e.leftM!!, 0.01)
        assertEquals(18, e.leftMin)
        assertEquals("17:42", e.arrival)
        // «1:05» left is an hour and five minutes; joined into one line it was read as the arrival
        val h = NavFace.etaOf("120 км", "1:05", "19:12")
        assertEquals(65, h.leftMin)
        assertEquals("19:12", h.arrival)
        assertEquals("1:05", NavFace.eta("120 км · 1:05 · 19:12").arrival)
        assertEquals(95, NavFace.etaOf("", "1 ч 35 мин", "").leftMin)
        assertTrue(NavFace.etaOf("", "", "").empty)
    }

    @Test fun theNavUisGiveAHintWithNoArrowOneFromItsWords() {
        val ui = File("src/main/java/kg/forester/sg/ui")
        for (f in listOf("ClusterNav.kt", "HomeWidgets.kt", "SceneNav.kt")) {
            val src = File(ui, f).readText()
            assertTrue("$f: kindOf for a hint with no arrow", "if (n.icon == null)" in src && "NavFace.kindOf(n.text)" in src)
        }
        assertTrue(File(ui, "SceneNav.kt").readText().contains("NavFace.etaOf(dg.total, dg.remaining, dg.arrival)"))
    }
}
