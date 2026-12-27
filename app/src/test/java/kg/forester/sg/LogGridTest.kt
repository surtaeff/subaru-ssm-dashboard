package kg.forester.sg

import kg.forester.sg.data.LogGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.Random

class LogGridTest {
    private fun row(vararg v: String) = FloatArray(v.size) { v[it].toFloatOrNull() ?: Float.NaN }

    @Test
    fun aRowHasTheDecimalsOfItsFile() {
        assertEquals(0, LogGrid.decimals(row("845", "3536", "", "4658")))
        assertEquals(0, LogGrid.decimals(row("0", "-4", "88")))
        assertEquals(2, LogGrid.decimals(row("0.72", "-0.76", "1.16")))
        assertEquals(3, LogGrid.decimals(row("0.234", "1.9", "")))
        assertEquals(1, LogGrid.decimals(row("0.5", "2", "-1.5")))
    }

    @Test
    fun largeNumbersGiveUpDecimalsToFitTheirCell() {
        assertEquals(1, LogGrid.decimals(row("4.48", "181.25")))
        assertEquals(2, LogGrid.decimals(row("14.703", "11.02")))
        assertEquals(0, LogGrid.decimals(row("1234.56", "0.25")))
    }

    @Test
    fun nothingButGapsIsNoReasonToFail() {
        assertEquals(0, LogGrid.decimals(FloatArray(5) { Float.NaN }))
        assertEquals(0, LogGrid.decimals(FloatArray(0)))
    }

    @Test
    fun aCellIsWrittenAsFormatWouldWriteIt() {
        val rnd = Random(7)
        for (d in 0..3) repeat(2000) {
            // an even hundredth or thousandth, so that both round the same way
            val v = (rnd.nextInt(400_001) - 200_000) / 1000f
            val want = java.math.BigDecimal(v.toDouble()).setScale(d, java.math.RoundingMode.HALF_UP).toPlainString().let { if (it.toDouble() == 0.0) it.removePrefix("-") else it }
            assertEquals("$v with $d", want, LogGrid.text(v, d, '.'))
        }
        assertEquals("", LogGrid.text(Float.NaN, 2, '.'))
        assertEquals("0,05", LogGrid.text(0.05f, 2, ','))
        assertEquals("-0,25", LogGrid.text(-0.25f, 2, ','))
        // no «-0»
        assertEquals("0,0", LogGrid.text(-0.04f, 1, ','))
        assertEquals("∞", LogGrid.text(Float.POSITIVE_INFINITY, 1, ','))
    }

    @Test
    fun recordsOfOneSecondAreToldApart() {
        assertEquals("0:00,0", LogGrid.moment(0.0, ','))
        assertEquals("1:52,3", LogGrid.moment(112.34, ','))
        assertEquals("2:00,0", LogGrid.moment(119.97, ','))
        assertEquals("1:01:05,5", LogGrid.moment(3665.5, ','))
    }

    @Test
    fun theTableOpensAtTheMomentAndStaysInTheFile() {
        assertEquals(94.5, LogGrid.centred(100, 12f, 2329), 1e-9)
        assertEquals(0.0, LogGrid.centred(2, 12f, 2329), 1e-9)
        assertEquals(2317.0, LogGrid.centred(2328, 12f, 2329), 1e-9)
        // fewer records than columns
        assertEquals(0.0, LogGrid.centred(3, 12f, 5), 1e-9)
        assertEquals(0.0, LogGrid.inside(-4.0, 12f, 100), 1e-9)
        assertEquals(88.0, LogGrid.inside(400.0, 12f, 100), 1e-9)
    }

    @Test
    fun asManyChartsAsTheScreenHasRoomFor() {
        assertEquals(4, LogGrid.charts(330f)) // a phone on its side: as before
        assertEquals(8, LogGrid.charts(640f)) // a head unit with the bars away
        assertTrue(LogGrid.charts(500f) in 5..7)
        assertEquals(LogGrid.MOST_CHARTS, LogGrid.charts(2000f))
    }
}
