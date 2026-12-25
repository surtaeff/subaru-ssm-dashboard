package kg.forester.sg

import androidx.compose.ui.graphics.Color
import kg.forester.sg.data.AutoDisplay
import kg.forester.sg.data.LinkState
import kg.forester.sg.data.SampleAge
import kg.forester.sg.data.SampleLog
import kg.forester.sg.data.UsualGap
import kg.forester.sg.data.noLinkText
import kg.forester.sg.service.GuardState
import kg.forester.sg.service.SpokenValue
import kg.forester.sg.service.afterLinkLoss
import kg.forester.sg.ui.ChartLines
import kg.forester.sg.ui.ChartRing
import kg.forester.sg.ui.SparkLog
import kg.forester.sg.ui.knockText
import kg.forester.sg.ui.voltPieces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** beta28, the screens' honesty: what is shown when the readings stop, and what a chart keeps of them (ui-speed.md 1, 2, 7-9, 15, 18). */
class Beta28UiFreshTest {
    // ---- the age of the values (2)

    private fun SampleAge.feed(from: Long, everyMs: Long, n: Int): Long {
        var t = from
        repeat(n) { t += everyMs; sample(t) }
        return t
    }

    @Test fun aSilenceOfTheStreamIsOldAfterTwoSeconds() {
        val a = SampleAge()
        val t = a.feed(1000L, 83L, 60)
        assertFalse(a.stale(t + 1_600))
        assertFalse(a.stale(t + 1_999))
        assertTrue(a.stale(t + 2_000))
        // and of now again with the next one
        a.sample(t + 2_500)
        assertFalse(a.stale(t + 2_500))
    }

    @Test fun aSlowCableIsNotOldBetweenItsReadings() {
        for (every in listOf(1000L, 2000L, 3000L)) {
            val a = SampleAge()
            val t = a.feed(1000L, every, 10)
            assertFalse("$every ms", a.stale(t + every * 2))
            assertTrue("$every ms", a.stale(t + every * 3))
        }
    }

    @Test fun theLimitNeverRunsAway() {
        val a = SampleAge()
        a.feed(1000L, 8000L, 10)
        assertEquals(SampleAge.MAX_MS, a.limitMs())
    }

    @Test fun beforeThePaceIsKnownItWaitsLonger() {
        val a = SampleAge()
        assertFalse("nothing came yet: dashes", a.stale(100_000L))
        a.sample(1000L)
        assertFalse(a.stale(1000L + 3_900))
        assertTrue(a.stale(1000L + 4_000))
    }

    @Test fun wipedValuesAreNotOld() {
        val a = SampleAge()
        val t = a.feed(1000L, 100L, 20)
        a.lost()
        assertFalse(a.stale(t + 60_000))
        // the outage is no interval of the link
        a.sample(t + 60_000)
        a.sample(t + 60_100)
        assertEquals(SampleAge.MIN_MS, a.limitMs())
    }

    @Test fun aLinkThatHasBecomeSlowIsKnownAfterTwoReadings() {
        val g = UsualGap()
        var t = 0L
        repeat(30) { t += 100; g.tick(t) }
        assertEquals(100L, g.ms())
        // one hole of the stream is no new pace
        t += 1500; g.tick(t)
        assertEquals(100L, g.ms())
        t += 2500; g.tick(t)
        t += 2500; g.tick(t)
        assertEquals(2500L, g.ms())
    }

    @Test fun theHeaderAndTheCarsScreenSayWhy() {
        assertEquals("нет новых данных", noLinkText(lost = false, recovering = false, stale = true))
        assertEquals("связь восстанавливается…", noLinkText(lost = false, recovering = true, stale = true))
        assertEquals("нет связи", noLinkText(lost = true, recovering = true, stale = true))
        assertNull(noLinkText(lost = false))
        assertEquals("Нет новых данных", AutoDisplay.note(true, false, LinkState.CONNECTED, stale = true))
        assertEquals("", AutoDisplay.note(true, false, LinkState.CONNECTED))
    }

    // ---- the running charts (1, 8, 9)

    private class Item(val v: Float?)
    private val read = listOf<(Item) -> Float?>({ it.v })
    private fun chart(windowMs: Long = 60_000L) = ChartLines(listOf(ChartLines.Line("x", Color.Red, 700, ChartLines.BUCKET_MS)), windowMs, 600L)

    private fun pieces(r: ChartRing, windowMs: Long = 60_000L): Int =
        r.project(FloatArray(r.capacity * 2), IntArray(r.capacity * 2), r.newestMs, windowMs, 1000f, Long.MAX_VALUE) { it }

    @Test fun aLostLinkEndsTheLineAndItsNumber() {
        var now = 10_000L
        val log = SampleLog<Item>(1200) { now }
        val c = chart()
        repeat(40) { log.add(Item(14.1f + (it % 2) * 0.1f)); now += 100 }
        c.take(log, read)
        val last = c.defs[0].ring.newestMs
        // the wipe two seconds later: an empty reading (EcuService.chartsEnd)
        now = last + 2000
        log.add(Item(null))
        c.take(log, read)
        val r = c.defs[0].ring
        assertTrue("the legend has no number", r.last.isNaN())
        assertTrue("no dot past the last reading", r.at(last + 100, c.breakMs).isNaN())
        assertTrue(r.at(last + 5000, c.breakMs).isNaN())
        assertFalse("the readings before it stay", r.at(last - 100, c.breakMs).isNaN())
    }

    /** A value that is gone gives a gap, not a point a reading: at 15 a second those pushed the line's own readings out. */
    @Test fun aLostValueDoesNotPushOutTheLine() {
        val r = ChartRing(640, 200L)
        for (i in 0 until 100) r.add(i * 70L, i.toFloat())
        val real = (0 until r.size).count { !r.valueAt(it).isNaN() }
        for (i in 100 until 2000) r.add(i * 70L, Float.NaN)
        assertEquals(real, (0 until r.size).count { !r.valueAt(it).isNaN() })
        assertEquals("the gap goes on to now", 1999 * 70L, r.newestMs)
        r.add(2000 * 70L, 5f)
        assertEquals(5f, r.last, 0f)
        assertTrue(r.valueAt(r.size - 2).isNaN())
    }

    @Test fun theDotGoesWithASilenceBeforeTheWipe() {
        val r = ChartRing(16)
        r.add(0, 1f); r.add(100, 2f)
        assertEquals(2f, r.at(1000, 1000), 0f)
        assertTrue(r.at(1101, 1000).isNaN())
    }

    @Test fun aHoleOfTheStreamIsAHoleInTheLine() {
        var now = 10_000L
        val log = SampleLog<Item>(1200) { now }
        val c = chart()
        repeat(50) { log.add(Item(it.toFloat())); now += 100 }
        now += 1100
        repeat(50) { log.add(Item(it.toFloat())); now += 100 }
        c.take(log, read)
        assertEquals(2, pieces(c.defs[0].ring))
    }

    @Test fun aSlowCableStillDrawsALine() {
        // an ELM327 with a reading every 3 s: with the fixed 2.5 s of beta27 every point was alone and nothing was drawn
        var now = 10_000L
        val log = SampleLog<Item>(1200) { now }
        val c = chart()
        repeat(20) { log.add(Item(it.toFloat())); now += 3000 }
        c.take(log, read)
        val r = c.defs[0].ring
        val out = FloatArray(r.capacity * 2)
        val runs = IntArray(r.capacity * 2)
        val n = r.project(out, runs, r.newestMs, 60_000L, 1000f, Long.MAX_VALUE) { it }
        assertTrue("the pace is known after three intervals, one line from then on", runs[(n - 1) * 2 + 1] >= 15)
        assertEquals(9000L, c.breakMs)
    }

    @Test fun aSpikeOfOneFrameIsOnTheChart() {
        // 15 readings a second for a minute, one of them a knock of -8 degrees
        var now = 100_000L
        val log = SampleLog<Item>(1200) { now }
        val c = chart()
        for (i in 0 until 900) { log.add(Item(if (i == 451) -8f else if (i % 3 == 0) 0.5f else 0f)); now += 66 }
        c.take(log, read)
        val r = c.defs[0].ring
        val all = (0 until r.size).map { r.valueAt(it) }
        assertEquals(-8f, all.min(), 0f)
        assertTrue("the whole minute is there", r.timeAt(0) <= 100_000L + 66)
        assertTrue("${r.size} points", r.size <= 2 * 60_000 / 200 + 3)
        for (i in 1 until r.size) assertTrue("in order of time", r.timeAt(i) > r.timeAt(i - 1))
        assertEquals("the newest reading is the last point", now - 66, r.newestMs)
    }

    @Test fun aStepKeepsItsLowestAndHighest() {
        val r = ChartRing(32, 200L)
        for ((i, v) in listOf(5f, 1f, 9f, 4f, 6f, 3f).withIndex()) r.add(1000L + i * 30, v)
        r.add(1200L, 7f)
        assertEquals(listOf(1f, 9f, 7f), (0 until r.size).map { r.valueAt(it) })
        // a gap keeps the two sides apart
        r.add(1210L, Float.NaN)
        r.add(1220L, 8f)
        assertEquals(5, r.size)
    }

    // ---- the cards (7, 9, 15, 18)

    @Test fun noReadingOfTheKnockIsNoCleanBill() {
        assertEquals("—", knockText(null))
        assertEquals("нет", knockText(0f))
        assertEquals("нет", knockText(-0f))
        assertEquals("%.1f°".format(-2.8f), knockText(-2.8f))
    }

    @Test fun theNightLineHasHoles() {
        val log = SparkLog(120)
        for (i in 0 until 10) log.add(80f, i * 1000L)
        for (i in 10 until 20) log.add(null, i * 1000L)
        for (i in 20 until 30) log.add(90f, i * 1000L)
        assertEquals(listOf(10, 10), log.pieces(29_000L, SparkLog.WINDOW_MS).map { it.size })
        // the card off the screen for ten seconds: nothing was kept, nothing is drawn across
        for (i in 40 until 45) log.add(90f, i * 1000L)
        assertEquals(listOf(10, 10, 5), log.pieces(44_000L, SparkLog.WINDOW_MS).map { it.size })
    }

    @Test fun theVoltageHistoryStandsAtItsTimes() {
        val h = 3_600_000L
        val step = 600_000L
        val from = 1_000_000L * step
        val to = from + 24 * h
        // twenty minutes in the evening, a night parked, twenty minutes in the morning
        val evening = listOf(from + 2 * h to 14.0, from + 2 * h + step to 14.1)
        val morning = listOf(from + 14 * h to 12.4, from + 14 * h + step to 14.2)
        val p = voltPieces(evening + morning, from, to, step)
        assertEquals(2, p.size)
        assertEquals(2f / 24, p[0][0].first, 0.005f)
        assertEquals(14f / 24, p[1][0].first, 0.005f)
        assertEquals(12.4f, p[1][0].second, 0.001f)
        // one step missed (an app update) is no hole
        assertEquals(1, voltPieces(listOf(from to 14.0, from + 2 * step to 14.0), from, to, step).size)
    }

    @Test fun aLostLinkSaysNothingAboutTheRom() {
        val g = GuardState(noIam = true, noTarget = true).afterLinkLoss()
        assertFalse(g.noIam)
        assertFalse(g.noTarget)
        // nor does a car not connected yet
        assertFalse(GuardState().noIam)
    }

    @Test fun nothingToSayHasNoUnit() {
        assertEquals("Напряжение 14,1 вольт", SpokenValue.of("Напряжение", "14,1", "вольт"))
        assertEquals("Напряжение: нет данных", SpokenValue.of("Напряжение", null, "вольт"))
    }
}
