package kg.forester.sg

import kg.forester.sg.data.KnockCell
import kg.forester.sg.data.KnockFile
import kg.forester.sg.data.KnockPull
import kg.forester.sg.rom.RomAxis
import kg.forester.sg.rom.RomGrid
import kg.forester.sg.rom.RomKnock
import kg.forester.sg.rom.RomScaling
import kg.forester.sg.rom.RomStorage
import kg.forester.sg.rom.RomTable
import kg.forester.sg.ssm.RomProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

/** beta38: the pulls by rpm and load, the pulls over a ROM's tables, the address search's result in the log. */
class Beta38Test {
    private val head = "time,duration_s,max_pull_deg,rpm,load_g_rev,throttle_pct,speed_kmh,coolant_c,timing_deg,bump,shock_g"
    private fun row(time: String, deg: String, rpm: String, load: String, thr: String = "60.00", speed: String = "80", ect: String = "88", bump: String = "0") =
        "$time,0.5,$deg,$rpm,$load,$thr,$speed,$ect,24.00,$bump,"

    // ---- knock.csv by rpm and load

    @Test fun rowsGoByRpmThenLoad() {
        val a = row("2026-12-28 10:00:00", "-1.00", "4100", "1.80")
        val b = row("2026-12-28 10:01:00", "-2.00", "2500", "1.90")
        val c = row("2026-12-28 10:02:00", "-3.00", "2500", "0.90")
        assertEquals(listOf(head, c, b, a), KnockFile.byRpm(listOf(head, a, b, c)))
    }

    /** 900 before 4100: by the number, not by the text; a row without rpm goes to the end. */
    @Test fun rpmIsComparedAsANumber() {
        val a = row("2026-12-28 10:00:00", "-1.00", "4100", "1.80")
        val b = row("2026-12-28 10:01:00", "-1.00", "900", "0.40")
        val none = row("2026-12-28 10:02:00", "-1.00", "", "")
        assertEquals(listOf(head, b, a, none), KnockFile.byRpm(listOf(head, none, a, b)))
    }

    @Test fun anEmptyFileGivesNothing() {
        assertEquals(emptyList<String>(), KnockFile.byRpm(emptyList()))
        assertEquals(listOf(head), KnockFile.byRpm(listOf(head, "")))
    }

    // ---- which pulls count

    private fun at(s: String) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(s)!!.time

    @Test fun aRowBecomesAPull() {
        val p = KnockFile.pulls(listOf(head, row("2026-12-28 10:00:00", "-2.80", "3900", "1.85"))).single()
        assertEquals(at("2026-12-28 10:00:00"), p.ms); assertEquals(3900, p.rpm)
        assertEquals(1.85f, p.load, 1e-6f); assertEquals(-2.8f, p.deg, 1e-6f)
    }

    /** What the knock map leaves out is left out here as well. */
    @Test fun noiseIsNotCounted() {
        val lines = listOf(
            head,
            row("2026-12-28 10:00:00", "-1.00", "3900", "1.85", bump = "1"),
            row("2026-12-28 10:00:00", "-1.00", "3900", "1.85", ect = "40"),
            row("2026-12-28 10:00:00", "-1.00", "2100", "0.40"),
            row("2026-12-28 10:00:00", "-1.00", "3400", "0.80", thr = "0.00"),
            row("2026-12-28 10:00:00", "-1.00", "", "1.85"),
            row("2026-12-28 10:00:00", "-1.00", "3900", ""),
            "junk",
        )
        assertEquals(0, KnockFile.pulls(lines).size)
        assertEquals(1, KnockFile.pulls(lines + row("2026-12-28 10:00:00", "-1.00", "3400", "0.50")).size)
    }

    /** The map started over after a repair or another ROM: the pulls before it say nothing any more. */
    @Test fun olderPullsThanTheMapAreLeftOut() {
        val lines = listOf(head, row("2026-12-28 10:00:00", "-1.00", "3900", "1.85"), row("2026-12-29 10:00:00", "-2.00", "3900", "1.85"))
        assertEquals(-2f, KnockFile.pulls(lines, at("2026-12-29 00:00:00")).single().deg, 0f)
    }

    /** A file from before the last two columns. */
    @Test fun anOldFileIsRead() {
        val old = "time,duration_s,max_pull_deg,rpm,load_g_rev,throttle_pct,speed_kmh,coolant_c,timing_deg"
        assertEquals(1, KnockFile.pulls(listOf(old, "2026-12-28 10:00:00,0.5,-1.00,3900,1.85,60.00,80,88,24.00")).size)
    }

    // ---- over a ROM's table

    private fun scale(units: String) = RomScaling("s", units, null, null, 0, null, null, null, RomStorage.FLOAT, false)
    private fun table(xUnits: String, yUnits: String, cols: Int = 3, rows: Int = 2) = RomTable(
        "Base Timing", "Ignition", "", 1, 0, scale("degrees"),
        RomAxis("Engine Load", 0, cols, scale(xUnits), emptyList()), RomAxis("Engine Speed", 0, rows, scale(yUnits), emptyList()), false,
    )
    private fun pull(rpm: Int, load: Float, deg: Float) = KnockPull(0L, rpm, load, deg)
    private val load = doubleArrayOf(0.5, 1.0, 2.0)
    private val rpm = doubleArrayOf(2000.0, 4000.0)

    @Test fun aPullLiesOnTheNearestCell() {
        val t = table("g/rev", "RPM")
        val g = RomGrid(3, 2, load, rpm, DoubleArray(6))
        val m = RomKnock.over(t, g, listOf(pull(3900, 1.85f, -2.8f), pull(4200, 1.6f, -1f), pull(2100, 0.9f, -0.5f)))
        assertEquals(mapOf(5 to KnockCell(2, 0, -2.8f), 1 to KnockCell(1, 0, -0.5f)), m)
    }

    /** Past the table's last line the ECU keeps to it. */
    @Test fun beyondTheAxesTheEdgeIsTaken() {
        val m = RomKnock.over(table("g/rev", "RPM"), RomGrid(3, 2, load, rpm, DoubleArray(6)), listOf(pull(6800, 2.9f, -4f)))
        assertEquals(setOf(5), m.keys)
    }

    @Test fun theAxesMayStandTheOtherWay() {
        val t = table("RPM", "g/rev", 2, 3)
        val m = RomKnock.over(t, RomGrid(2, 3, rpm, load, DoubleArray(6)), listOf(pull(3900, 0.6f, -1f)))
        assertEquals(setOf(1), m.keys)
    }

    @Test fun otherTablesHaveNoPulls() {
        assertTrue(RomKnock.fits(table("g/rev", "RPM"))); assertTrue(RomKnock.fits(table("RPM", "g/rev")))
        assertFalse(RomKnock.fits(table("Degrees F", "RPM"))); assertFalse(RomKnock.fits(table("g/rev", "Degrees F")))
        assertFalse(RomKnock.fits(table("RPM", "RPM")))
        val t = table("Degrees F", "RPM")
        assertTrue(RomKnock.over(t, RomGrid(3, 2, load, rpm, DoubleArray(6)), listOf(pull(3900, 1.85f, -2.8f))).isEmpty())
    }

    /** An axis the definition gives no address for has no figures to go by. */
    @Test fun anAxisWithoutFiguresGivesNothing() {
        val g = RomGrid(3, 2, DoubleArray(3) { Double.NaN }, rpm, DoubleArray(6))
        assertTrue(RomKnock.over(table("g/rev", "RPM"), g, listOf(pull(3900, 1.85f, -2.8f))).isEmpty())
    }

    // ---- the address search

    private val day = 24 * 3600_000L

    @Test fun theLogTellsWhatAnEarlierSearchEndedWith() {
        val none = RomProbe.Entry(null, "ни одна из 5 похожих прошивок не совпала с этим ЭБУ", day / 2, tries = 2, seen = "LOAD:E2@137287=0/5")
        assertEquals("nothing on 1970-01-01, try 2 of 3: ни одна из 5 похожих прошивок не совпала с этим ЭБУ; anchors LOAD:E2@137287=0/5", RomProbe.told(none))
        val f = RomProbe.Found(listOf("1B04400405"), listOf(RomProbe.Pick("E1", 0x20118, 1, -1)), listOf(RomProbe.Anchor.LOAD))
        assertEquals("donors 1B04400405, E1@020118, found 1970-01-01", RomProbe.told(RomProbe.Entry(f, "", day / 2)))
        assertTrue(RomProbe.told(RomProbe.Entry(f, "", day / 2, off = true)).endsWith(", switched off"))
    }

    @Test fun theAnchorsOfASearchAreKept() {
        val e = RomProbe.Entry(null, "x", 1L, seen = "LOAD:E2@137287=0/5")
        assertEquals("LOAD:E2@137287=0/5", RomProbe.parse(RomProbe.format(mapOf("A" to e)))["A"]!!.seen)
        assertEquals("", RomProbe.parse("""{"A":{"v":1,"t":1,"tries":1,"why":"x"}}""")["A"]!!.seen)
    }

    /** A search that ended with nothing before its figures were kept is made once more, so that they can be seen. */
    @Test fun aSearchWithoutItsFiguresIsMadeOnceMore() {
        val old = RomProbe.Entry(null, "x", 10 * day, tries = 3)
        assertTrue(RomProbe.unseen(old))
        assertFalse(RomProbe.unseen(old.copy(seen = "LOAD:E2@137287=0/5")))
        val f = RomProbe.Found(listOf("1B04400405"), listOf(RomProbe.Pick("E1", 0x20118, 1, -1)), emptyList())
        assertFalse(RomProbe.unseen(RomProbe.Entry(f, "", 10 * day)))
        assertFalse(RomProbe.unseen(null))
    }
}
