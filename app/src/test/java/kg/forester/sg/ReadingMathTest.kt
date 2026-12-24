package kg.forester.sg

import kg.forester.sg.ui.DialSpot
import kg.forester.sg.ui.DialStyle
import kg.forester.sg.ui.Meter
import kg.forester.sg.ui.MeterMath
import kg.forester.sg.ui.PresetDialStyles
import kg.forester.sg.ui.ReadingMath
import kg.forester.sg.ui.ReadingPlace
import kg.forester.sg.ui.TickShape
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** «Шрифт в приборах можно пожирнее самих показаний» (a 10" landscape unit): the reading as large as its dial has room for. */
class ReadingMathTest {
    private class Scale(val format: String, val min: Float, val max: Float, val step: Float, val div: Float = 1f)

    /** Short and long numbers: «7000», «100», «14.7», «-0.85», trims with their sign. */
    private val scales = listOf(
        Scale("%.0f", 0f, 7000f, 1000f, 1000f), Scale("%.0f", 0f, 200f, 50f), Scale("%.0f", 0f, 100f, 20f), Scale("%.0f", 40f, 120f, 20f),
        Scale("%.1f", 10f, 15f, 1f), Scale("%.2f", -1f, 2f, 0.5f), Scale("%+.1f", -30f, 30f, 10f), Scale("%.0f", 0f, 4f, 1f), Scale("%.0f", -100f, 150f, 50f),
    )

    private fun own(st: DialStyle) = st.image == null && (st.lcd || st.meter != null || st.lumen != null || st.lens || st.design != null)
    private val plain = PresetDialStyles.filter { !own(it) && it.readout == null }
    private fun em(s: Scale) = ReadingMath.em(ReadingMath.widest(s.format, s.min, s.max))
    private fun place(st: DialStyle, s: Scale) = ReadingMath.plain(st, em(s), spots(st, s))
    private fun spots(st: DialStyle, s: Scale) = ReadingMath.labels(st, s.min, s.max, s.step, s.div)
    private fun was(st: DialStyle) = if (st.minimal) ReadingMath.WAS_MINIMAL else ReadingMath.WAS

    private fun covers(p: ReadingPlace, em: Float, spot: DialSpot) =
        abs(spot.x) < em * p.size / 2 + spot.halfW && abs(spot.y - p.y) < ReadingMath.HALF_DIGIT * p.size + spot.halfH

    @Test fun noDialsReadingIsSmallerThanItWas() {
        assertTrue(plain.size > 20)
        for (st in plain) for (s in scales) {
            val p = place(st, s)
            assertTrue("${st.id} ${s.max}: ${p.size}", p.size >= was(st) * 0.95f)
            assertTrue("${st.id} ${s.max}: ${p.size}", p.size <= ReadingMath.CAP)
        }
    }

    @Test fun itKeepsClearOfTheHubTheNumbersAndTheTicks() {
        for (st in plain) for (s in scales) {
            val p = place(st, s)
            val em = em(s)
            // in the middle, as before, only where the scale leaves less room over the hub than the reading had
            if (p.y == 0f && ReadingMath.hasHub(st)) { assertEquals(was(st), p.size, 0.001f); continue }
            val half = ReadingMath.HALF_DIGIT * p.size
            if (ReadingMath.hasHub(st)) assertTrue("${st.id} ${s.max}", p.y + half <= -0.075f)
            assertTrue("${st.id} ${s.max}", hypot(em * p.size / 2, abs(p.y) + half) <= ReadingMath.inside(st) + 0.001f)
            for (l in spots(st, s)) assertFalse("${st.id} ${s.max} over a number", covers(p, em, l))
        }
    }

    @Test fun onAnOrdinaryNeedleDialItIsVisiblyLarger() {
        val st = plain.first { it.band == null && !it.minimal && it.sweep == 270f && ReadingMath.hasHub(it) && it.outer == null }
        for ((s, more) in listOf(scales[0] to 1.1f, scales[1] to 1.3f, scales[4] to 1.3f))
            assertTrue("${s.max}: ${place(st, s).size}", place(st, s).size >= ReadingMath.WAS * more)
    }

    @Test fun theDriversSizeWorksBothWays() {
        val st = plain.first { it.band == null && !it.minimal && it.sweep == 270f && ReadingMath.hasHub(it) && it.outer == null }
        for (s in scales) {
            fun at(k: Float) = place(st.copy(readingScale = k), s).size
            assertTrue("${s.max}", at(0.8f) < at(1f))
            // «120%» is offered on every such dial, so it must be seen on every scale
            assertTrue("${s.max}", at(1.2f) > at(1f) * 1.02f)
            assertTrue("${s.max}", at(1.4f) >= at(1.2f) * 0.98f)
        }
        assertTrue(place(st.copy(readingScale = 1.4f), scales[0]).size > place(st, scales[0]).size * 1.1f)
        // a saved design whose one size moved both keeps at least the reading it had
        assertTrue(place(st.copy(numberScale = 1.4f), scales[1]).size >= ReadingMath.WAS * 1.4f * 0.95f)
    }

    @Test fun theUnitGoesUnderTheReadingAndTheHub() {
        for (st in plain) for (s in scales) {
            val p = place(st, s)
            val top = ReadingMath.unitTop(st, p, true)
            assertTrue(st.id, top >= p.y + ReadingMath.HALF_DIGIT * p.size)
            if (ReadingMath.hasHub(st)) { assertTrue(st.id, top > 0.075f); assertTrue(st.id, ReadingMath.unitTop(st, p, false) > 0.075f) }
        }
    }

    // ---- segment digits ----

    @Test fun aPointTakesNoDigitsRoom() {
        assertEquals(3, ReadingMath.cells("14.7"))
        assertEquals(3, ReadingMath.cells("14,7"))
        assertEquals(4, ReadingMath.cells("-0.85"))
        assertEquals(ReadingMath.lcdSize(3), ReadingMath.lcdSize(ReadingMath.cells("14.7")), 0f)
    }

    @Test fun theUnlitDigitsFollowTheScaleNotTheText() {
        assertEquals("88.8", ReadingMath.unlit("9.5", "15.0", 2))
        assertEquals("88.8", ReadingMath.unlit("--", "15.0", 2))
        assertEquals("88.8", ReadingMath.unlit("14,7", "15,0", 3))
        assertEquals("8888", ReadingMath.unlit("850", "7000", 3))
        assertEquals("888", ReadingMath.unlit("4", "4", 3))
        assertEquals("8.88", ReadingMath.unlit("0.85", "0.00", 3))
        assertEquals("-", ReadingMath.lit("—"))
    }

    @Test fun aDigitalMetersNumberStaysInTheGlass() {
        for (n in 1..6) {
            val px = ReadingMath.lcdSize(n)
            // the glass is 0.43 of the side from the centre; the digits' line is the top one of the column
            assertTrue("$n", maxOf(n, 2) * ReadingMath.SEGMENT * px / 2 < 0.33f)
            assertTrue("$n", px <= 0.26f)
        }
        // «14.7» was sized as four digits a full em wide each, «7000» too
        assertTrue(ReadingMath.lcdSize(ReadingMath.cells("14.7")) > 0.145f * 1.5f)
        assertTrue(ReadingMath.lcdSize(4) > 0.145f * 1.2f)
    }

    @Test fun aReadOutsDigitsFitItsWindow() {
        for (n in 1..6) {
            val px = ReadingMath.segmentSize(1f, 0.38f, n)
            assertTrue("$n", px * ReadingMath.SEGMENT * n <= 0.881f)
            assertTrue("$n", px < 0.38f)
        }
        for (t in listOf("5", "100", "14.7", "7000", "-0.85")) {
            val px = ReadingMath.framedSize(1f, 0.38f, ReadingMath.em(t))
            assertTrue(t, px * ReadingMath.em(t) <= 0.881f)
            assertTrue(t, px * ReadingMath.HALF_DIGIT * 2 < 0.38f)
            assertTrue("$t is larger than it was", px >= minOf(0.26f, 0.86f / (maxOf(t.length, 3) * 0.8f)) * 1.15f)
        }
    }

    // ---- the instruments of MeterDial.kt ----

    /** Half the width of the scale's end numbers: «7», «100». */
    private val ends = listOf(0.05f, 0.13f)

    @Test fun theNeedleMetersNumberIsLargerAndTheNeedleStillMissesIt() {
        for (t in listOf("5", "100", "14.7", "7000", "-0.85")) for (label in ends) {
            val em = ReadingMath.em(t)
            val px = MeterMath.needleSize(em, MeterMath.DIGIT, label)
            assertTrue(t, px >= minOf(0.36f, 0.62f / em) - 0.001f)
            assertTrue("$t beside the scale's numbers", em * px / 2 <= maxOf(0.311f, 0.467f - label))
            for (deg in 135..405) assertTrue("$t at $deg°", MeterMath.needleGap(deg.toFloat(), em * px, MeterMath.DIGIT * px) > 0f)
        }
        assertTrue(MeterMath.needleSize(ReadingMath.em("7000"), MeterMath.DIGIT, 0.05f) > 0.62f / ReadingMath.em("7000") * 1.1f)
    }

    @Test fun theNeedleMissesTheBoxedNumberToo() {
        for (cells in 1..5) {
            val w = cells * ReadingMath.SEGMENT + MeterMath.LCD_PAD
            val px = MeterMath.needleSize(w, MeterMath.LCD_H, 0.05f)
            for (deg in 135..405) assertTrue("$cells at $deg°", MeterMath.needleGap(deg.toFloat(), w * px, MeterMath.LCD_H * px) > 0f)
        }
        for (t in listOf("5", "100", "7000", "-0.85")) {
            val w = ReadingMath.em(t) + MeterMath.FRAME_PAD
            val px = MeterMath.needleSize(w, MeterMath.FRAME_H, 0.05f)
            for (deg in 135..405) assertTrue("$t at $deg°", MeterMath.needleGap(deg.toFloat(), w * px, MeterMath.FRAME_H * px) > 0f)
        }
    }

    @Test fun theRingsNumberKeepsBetweenTheScalesNumbers() {
        for (t in listOf("5", "100", "14.7", "7000", "-0.85")) for (label in listOf(0.04f, 0.11f, 0.15f)) {
            val em = ReadingMath.em(t)
            val px = MeterMath.ledSize(em, MeterMath.DIGIT, label)
            assertTrue(t, px >= minOf(0.56f, 0.98f / em) - 0.001f)
            assertTrue(t, em * px / 2 <= maxOf(0.491f, 0.70f - label))
            // its top stays under the unit's line at -0.36
            assertTrue(t, MeterMath.LED_BASE - MeterMath.DIGIT * px > -0.33f)
        }
        // a box stands on the centre and ends over the trip's figures
        for ((wide, high) in listOf(4 * ReadingMath.SEGMENT + MeterMath.LCD_PAD to MeterMath.LCD_H, 1f to MeterMath.LCD_H, 2.7f to MeterMath.FRAME_H, 1f to MeterMath.FRAME_H))
            assertTrue("$wide", MeterMath.ledSize(wide, high, 0.04f) * high / 2 < 0.25f)
    }

    // ---- what a unit test can't draw ----

    @Test fun theReadingIsBoldInEveryTheme() {
        val ui = File("src/main/java/kg/forester/sg/ui")
        val g = File(ui, "Gauges.kt").readText()
        val body = g.substring(g.indexOf("private fun DialBody("), g.indexOf("private val NoRings"))
        // T sets a number this large in a light face in the thin themes
        assertTrue("ReadingText(text" in body)
        assertFalse("T(text" in body)
        assertTrue("fontWeight = FontWeight.Bold" in g.substring(g.indexOf("private fun readingStyle("), g.indexOf("private fun rememberReadingEm(")))
        assertFalse("FontWeight.Light" in File(ui, "LensDial.kt").readText())
        val d = File(ui, "GaugeDesigns.kt").readText().lines().filter { "number(digits" in it }
        assertTrue(d.size >= 9)
        for (l in d) assertTrue(l.trim(), ", bold, " in l)
    }

    @Test fun theMeterDrawsTheTicksThePatternAndTheReadOut() {
        val m = File("src/main/java/kg/forester/sg/ui/MeterDial.kt").readText()
        for (t in listOf("TickShape.DOT", "TickShape.TRIANGLE", "facePattern(st.pattern", "ro.ghost", "ro.border")) assertTrue(t, t in m)
        assertTrue(PresetDialStyles.filter { it.meter == Meter.NEEDLE }.all { it.ticks == TickShape.LINE })
    }
}
