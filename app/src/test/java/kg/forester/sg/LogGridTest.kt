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

    @Test fun `the table's rows are the driver's choice, all until one is taken off`() {
        val every = setOf("rpm", "map", "afr")
        assertEquals(setOf("rpm", "afr"), LogGrid.toggled(null, every, "map"))
        assertEquals(setOf("map"), LogGrid.toggled(emptySet(), every, "map"))
        assertEquals("all marked one by one is all again", null, LogGrid.toggled(setOf("rpm", "afr"), every, "map"))
        assertEquals(emptySet<String>(), LogGrid.toggled(setOf("map"), every, "map"))
    }

    @Test fun `the next log keeps the rows it has, and opens whole when it has none`() {
        val every = setOf("rpm", "map", "afr")
        assertEquals(setOf("rpm"), LogGrid.kept(setOf("rpm", "gear"), every))
        assertEquals(null, LogGrid.kept(setOf("gear"), every))
        assertEquals(null, LogGrid.kept(emptySet(), every))
        assertEquals(null, LogGrid.kept(null, every))
        assertEquals(null, LogGrid.kept(every, every))
    }

    @Test fun `a cell goes from green to red with its value`() {
        assertEquals(0f, LogGrid.heat(650f, 650f, 6450f)!!, 0f)
        assertEquals(1f, LogGrid.heat(6450f, 650f, 6450f)!!, 0f)
        assertEquals(0.5f, LogGrid.heat(3550f, 650f, 6450f)!!, 1e-6f)
        assertEquals("a row that does not change has no colour", null, LogGrid.heat(1.6f, 1.6f, 1.6f))
        assertEquals(null, LogGrid.heat(Float.NaN, 0f, 1f))
        assertEquals(null, LogGrid.heat(1f, Float.NaN, Float.NaN))
    }

    @Test fun `timing taken away and a fallen IAM are the redder the less`() {
        val knock = LogGrid.Kind.KNOCK
        assertEquals("nothing taken away", 0f, LogGrid.heat(0f, -4.29f, 0f, knock)!!, 0f)
        assertEquals("timing added", 0f, LogGrid.heat(1.4f, -1.4f, 1.4f, knock)!!, 0f)
        assertEquals("green although it is the only number there", 0f, LogGrid.heat(0f, 0f, 0f, knock)!!, 0f)
        val little = LogGrid.heat(-0.35f, -0.35f, 0f, knock)!!
        val much = LogGrid.heat(-4.29f, -4.29f, 0f, knock)!!
        assertTrue("a third of a degree is seen but not red: $little", little in 0.3f..0.45f)
        assertEquals(1f, much, 0f)
        val iam = LogGrid.Kind.IAM
        assertEquals(0f, LogGrid.heat(1f, 0.5f, 1f, iam)!!, 0f)
        assertEquals("whole through the log is green", 0f, LogGrid.heat(1f, 1f, 1f, iam)!!, 0f)
        assertEquals("a half through the log is red", 1f, LogGrid.heat(0.5f, 0.5f, 0.5f, iam)!!, 0f)
        assertEquals("yellow where the app warns", 0.5f, LogGrid.heat(0.75f, 0.75f, 1f, iam)!!, 1e-6f)
        assertTrue("one step down is not red", LogGrid.heat(0.95f, 0.95f, 1f, iam)!! < 0.15f)
        assertEquals("counted to sixteen", 0f, LogGrid.heat(16f, 8f, 16f, iam)!!, 0f)
        assertEquals(1f, LogGrid.heat(8f, 8f, 16f, iam)!!, 0f)
    }

    @Test fun `a long name gives up its unit first, then its end`() {
        val wide: (String) -> Float = { it.length.toFloat() }
        assertEquals("MAF, г/с", kg.forester.sg.ui.fitName("MAF", ", г/с", 8f, wide))
        assertEquals("Напряжение", kg.forester.sg.ui.fitName("Напряжение", ", В", 11f, wide))
        assertEquals("Загрузка…", kg.forester.sg.ui.fitName("Загрузка форсунок", ", %", 10f, wide))
        assertEquals("…", kg.forester.sg.ui.fitName("Загрузка", "", 0f, wide))
    }
}
