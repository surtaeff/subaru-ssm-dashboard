package kg.forester.sg

import kg.forester.sg.data.CustomGauge
import kg.forester.sg.ui.DialOptions
import kg.forester.sg.ui.DialPart
import kg.forester.sg.ui.GaugeDesign
import kg.forester.sg.ui.Lumen
import kg.forester.sg.ui.Meter
import kg.forester.sg.ui.PresetDialStyles
import kg.forester.sg.ui.Readout
import kg.forester.sg.ui.parts
import kg.forester.sg.ui.ownWindow
import kg.forester.sg.ui.reading
import kg.forester.sg.ui.readingNow
import kg.forester.sg.ui.readingSizes
import kg.forester.sg.ui.scaled
import androidx.compose.ui.graphics.Color
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * «Свой дизайн»: a tester tapped ticks, patterns and centre digits on a needle dial with a red rim, and nothing changed.
 * An option is offered only where the dial's drawing goes by it, and a size says what it sizes.
 */
class DialPartsTest {
    private fun style(id: String) = PresetDialStyles.first { it.id == id }
    private val lcd = Readout(Color.Black, Color.White, Color.Gray, Color.White)
    private val special = setOf(DialPart.TICKS, DialPart.PATTERN, DialPart.READOUT)

    @Test fun theNeedleMeterHasWhatTheTesterTapped() {
        val p = style("meter_needle_dark").parts()
        assertTrue(p.containsAll(special + DialPart.SCALE_SIZE + DialPart.READING_SIZE + DialPart.RIM + DialPart.NEEDLE))
        // it has no lit arc and no glow
        assertFalse(DialPart.ACCENT in p)
        assertFalse(DialPart.GLOW in p)
        assertTrue(DialPart.ACCENT in style("meter_needle_dark").copy(readout = lcd).parts())
        val ring = style("meter_led_blue").parts()
        assertFalse(DialPart.TICKS in ring)
        assertTrue(DialPart.PATTERN in ring && DialPart.READOUT in ring)
    }

    @Test fun instrumentsThatDrawThemselvesOfferOnlyTheirOwn() {
        for (st in PresetDialStyles) {
            val p = st.parts()
            assertTrue(st.id, DialPart.READING_SIZE in p && DialPart.SCALE in p)
            if (st.lens || st.lcd || st.lumen != null) assertTrue(st.id, p.none { it in special })
            if (st.lcd) assertFalse(st.id, DialPart.NEEDLE in p || DialPart.SCALE_SIZE in p || DialPart.MARKS in p)
            if (st.design != null) assertFalse(st.id, DialPart.TICKS in p || DialPart.PATTERN in p)
        }
        assertTrue(DialPart.NEEDLE in PresetDialStyles.first { it.lumen == Lumen.CARBON }.parts())
        assertFalse(DialPart.NEEDLE in PresetDialStyles.first { it.lumen == Lumen.ARC }.parts())
        assertFalse(DialPart.SCALE_SIZE in PresetDialStyles.first { it.lumen == Lumen.HUD }.parts())
        assertFalse(DialPart.SCALE_SIZE in PresetDialStyles.first { it.design == GaugeDesign.DOUBLE }.parts())
        assertFalse(DialPart.RIM in PresetDialStyles.first { it.design == GaugeDesign.CHROME }.parts())
    }

    @Test fun aPictureMakesAnyBaseThePlainDialWithEverything() {
        for (st in PresetDialStyles) assertTrue(st.id, st.copy(image = "a.png").parts().containsAll(special + DialPart.SCALE_SIZE + DialPart.GLOW))
    }

    @Test fun aPlainNumberIsAChoiceOnlyWhereTheBaseShowsAnotherOne() {
        assertFalse(style("meter_needle_dark").ownWindow())
        assertTrue(PresetDialStyles.first { it.readout != null }.ownWindow())
        assertTrue(PresetDialStyles.first { it.design == GaugeDesign.HUD_BLUE }.ownWindow())
        assertFalse(PresetDialStyles.first { it.design == GaugeDesign.HUD_BLUE }.copy(image = "a.png").ownWindow())
    }

    @Test fun largerSizesOnlyWhereThereIsRoom() {
        for (st in PresetDialStyles) {
            val sizes = st.readingSizes()
            assertTrue(st.id, 100 in sizes && sizes == sizes.sorted())
            assertEquals(st.id, 100, st.readingNow())
        }
        assertEquals(100, style("meter_needle_dark").readingSizes().last())
        // an old design at 140 % shows its reading at the largest there is
        assertEquals(100, style("meter_needle_dark").copy(numberScale = 1.4f).readingNow())
        assertEquals(PresetDialStyles.count { it.meter == Meter.NEEDLE }, 3)
    }

    // ---- two sizes where there was one ----

    @Test fun anOldSizeStillMovesBoth() {
        val st = DialOptions.parse("defi|z120").on(PresetDialStyles.first())
        assertEquals(1.2f, st.numberScale, 0f)
        assertNull(st.readingScale)
        assertEquals(1.2f, st.reading, 0f)
        val old = CustomGauge.fromJson(JSONObject("""{"id":4,"name":"Мой","base":"meter_needle_dark","numberPct":140}"""))
        assertEquals(140, old.numberPct)
        assertNull(old.readingPct)
        assertFalse(old.toJson().has("readingPct"))
    }

    @Test fun theScalesSizeLeavesTheReadingAlone() {
        val o = DialOptions("defi").scaled(140, 100)
        assertEquals(DialOptions("defi", numberPct = 140, readingPct = 100), o)
        val st = o.on(PresetDialStyles.first())
        assertEquals(1.4f, st.numberScale, 0f)
        assertEquals(1f, st.reading, 0f)
        // the reading of an id saved at 120 % for both stays at 120
        assertEquals(DialOptions("defi", numberPct = 80, readingPct = 120), DialOptions.parse("defi|z120").scaled(80, 120))
        assertEquals(DialOptions("defi", numberPct = 80, readingPct = 85), DialOptions.parse("defi|z120|r85").scaled(80, 85))
        // a tap on the size it has changes nothing
        assertEquals(DialOptions("defi"), DialOptions("defi").scaled(null, 100))
        val g = CustomGauge(1, "x", numberPct = 120)
        assertEquals(g.copy(numberPct = null, readingPct = 120), g.scaled(null, 120))
        assertEquals(g, g.scaled(120, 120))
    }

    @Test fun theNewSizeIsSaved() {
        val g = CustomGauge(7, "Мой", "meter_led_red", ticks = "DOT", image = "p.png", numberPct = 80, readingPct = 85)
        assertEquals(g, CustomGauge.fromJson(JSONObject(g.toJson().toString())))
    }

    @Test fun theDesignerAsksThePartsAndNamesTheSizes() {
        val ui = File("src/main/java/kg/forester/sg/ui")
        val d = File(ui, "GaugeDesigner.kt").readText()
        for (p in DialPart.entries - setOf(DialPart.SCALE, DialPart.MARKS, DialPart.READING_SIZE)) assertTrue(p.name, "DialPart.${p.name} in parts" in d)
        for (f in listOf("GaugeDesigner.kt", "Gauges.kt")) {
            val s = File(ui, f).readText()
            assertTrue(f, "\"Размер цифр шкалы\"" in s && "\"Размер показания\"" in s)
            assertFalse(f, "\"Размер цифр\"" in s)
        }
    }
}
