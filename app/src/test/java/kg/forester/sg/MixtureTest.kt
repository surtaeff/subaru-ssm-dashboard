package kg.forester.sg

import kg.forester.sg.data.Displays
import kg.forester.sg.data.Mixture
import kg.forester.sg.data.Relays
import kg.forester.sg.data.SensorBox
import kg.forester.sg.service.LogColumns
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MixtureTest {
    @Before fun clean() { Mixture.lambda = false; SensorBox.slots.value = emptyList(); Relays.channels.value = emptyList() }
    @After fun after() { Mixture.lambda = false }

    @Test fun afrStaysAfrUntilLambdaIsChosen() {
        assertEquals(14.7f, Mixture.shown(14.7f), 0f)
        assertEquals("%.1f".format(14.7f), Mixture.text(14.7f))
        assertEquals("AFR ШДК", Mixture.label("AFR ШДК"))
        assertEquals("%.1f", Mixture.format("%.1f"))
    }

    @Test fun lambdaIsAfrOverPetrolStoichiometry() {
        Mixture.lambda = true
        assertEquals(1.0f, Mixture.shown(14.7f), 1e-6f)
        assertEquals(0.8f, Mixture.shown(11.76f), 1e-4f)
        assertNull(Mixture.shown(null as Float?))
        // two decimals, whatever the AFR format was
        assertEquals("%.2f", Mixture.format("%.1f"))
        assertEquals("%.2f".format(1.0f), Mixture.text(14.7f))
        assertEquals("%.2f".format(0.82f), Mixture.text(12.054f))
        assertEquals("—", Mixture.text(null))
        assertEquals("—", Mixture.text(Float.NaN))
    }

    @Test fun scaleEndsAndLinesConvertInOrder() {
        Mixture.lambda = true
        val (lo, hi) = Mixture.shownRange(10f, 20f)
        assertEquals(10f / 14.7f, lo, 1e-6f)
        assertEquals(20f / 14.7f, hi, 1e-6f)
        assertTrue(lo < hi)
    }

    @Test fun namesSayLambda() {
        Mixture.lambda = true
        assertEquals("λ", Mixture.label("AFR"))
        assertEquals("Смесь (λ)", Mixture.label("Смесь (AFR)"))
        assertEquals("λ ШДК (USB)", Mixture.label("AFR ШДК (USB)"))
        assertEquals("График: смесь (λ)", Mixture.label("График: смесь (AFR)"))
        // only the word: another name is left alone
        assertEquals("AFRX", Mixture.label("AFRX"))
        assertEquals("Коррекция A/F", Mixture.label("Коррекция A/F"))
    }

    @Test fun unitsWrittenAsAfrAreTheMixture() {
        assertTrue(Mixture.isAfrUnit("AFR"))
        assertTrue(Mixture.isAfrUnit(" afr "))
        assertFalse(Mixture.isAfrUnit("λ"))
        assertFalse(Mixture.isAfrUnit("%"))
        assertEquals("AFR", Mixture.unit("AFR"))
        Mixture.lambda = true
        assertEquals("λ", Mixture.unit("AFR"))
        assertEquals("", Mixture.unit(""))
        assertEquals("°C", Mixture.unit("°C"))
    }

    @Test fun theBoxScreensShowLambdaToo() {
        assertEquals(" 14.7", Displays.tmText("afr", 14.7f))
        Mixture.lambda = true
        assertEquals(" 1.00", Displays.tmText("afr", 14.7f))
        assertEquals(" 0.80", Displays.tmText("afr", 11.76f))
        // another value is not touched
        assertEquals(" 1.23", Displays.tmText("boost", 1.234f))
    }

    @Test fun theLogKeepsAfrAndAddsLambdaOnlyWhenChosen() {
        val plain = LogColumns.offered(widebandOn = false, lambda = false).map { it.key }
        assertTrue("afr" in plain)
        assertFalse(LogColumns.LAMBDA in plain)
        val withLambda = LogColumns.offered(widebandOn = false, lambda = true).map { it.key }
        assertTrue("afr" in withLambda)
        assertTrue(LogColumns.LAMBDA in withLambda)
        // a column added later goes after the old ones, so everybody's files keep their columns where they were
        assertEquals(withLambda.last(), LogColumns.LAMBDA)
        val wb = LogColumns.offered(widebandOn = true, lambda = true).map { it.key }
        assertTrue(wb.indexOf(LogColumns.LAMBDA) < wb.indexOf("wideband_afr"))
    }
}
