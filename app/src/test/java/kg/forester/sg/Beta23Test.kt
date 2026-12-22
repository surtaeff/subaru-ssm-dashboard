package kg.forester.sg

import kg.forester.sg.data.AlarmWatch
import kg.forester.sg.data.AlarmWatch.Event
import kg.forester.sg.data.CustomAlarm
import kg.forester.sg.data.CustomAlarms
import kg.forester.sg.data.TableCfg
import kg.forester.sg.data.Unread
import kg.forester.sg.ui.MeterMath
import kg.forester.sg.ui.SparkLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The instruments with min and max, the table, the own alarms and the line of the night cards. */
class Beta23Test {
    @Test fun theNeedleNeverCoversTheNumber() {
        for (i in 0..270) {
            val deg = MeterMath.deg(i.toFloat(), 0f, 270f)
            assertTrue("$deg°: ${MeterMath.needleGap(deg)}", MeterMath.needleGap(deg) > 0f)
        }
    }

    @Test fun theLitSegmentGoesFromEndToEnd() {
        assertEquals(0, MeterMath.segment(-10f, -10f, 20f))
        assertEquals(MeterMath.SEGMENTS - 1, MeterMath.segment(20f, -10f, 20f))
        assertEquals((MeterMath.SEGMENTS - 1) / 2, MeterMath.segment(5f, -10f, 20f))
        assertEquals("over the scale: its end", MeterMath.SEGMENTS - 1, MeterMath.segment(99f, -10f, 20f))
    }

    @Test fun aTableKeepsItsLines() {
        val cfg = TableCfg(listOf("rpm", "rr:P165", "mf1"))
        assertEquals(cfg, TableCfg.parse(cfg.format()))
        assertEquals(TableCfg(), TableCfg.parse(""))
        assertEquals("", TableCfg().format())
        assertEquals(TableCfg.MAX, TableCfg.parse("tb:" + (1..40).joinToString(",") { "x$it" } + "|").ids.size)
    }

    @Test fun theTablesOfTheLayoutsAreFound() {
        val ids = TableCfg.idsIn(listOf("rpm:1:3;table:1:6:tb:rr:P165,maf|", "!free;table:1:6:tb:volts|@0.1,0.1,0.3,0.9"))
        assertTrue("$ids", ids.containsAll(TableCfg.DEFAULT + listOf("rr:P165", "volts")))
        assertEquals(TableCfg.DEFAULT.toSet(), TableCfg.idsIn(listOf("rpm:1:3")))
    }

    @Test fun whatTheEcuLacksIsNoReading() {
        assertTrue(Unread.misfires(listOf(255, 255, 255, 255)))
        assertFalse("one of them at the top may be real", Unread.misfires(listOf(255, 0, 0, 0)))
        assertFalse(Unread.misfires(listOf(null, null)))
        assertNull(Unread.clean("P91", "degrees", 31.75, emptyMap()))
        assertEquals(-2.8, Unread.clean("P91", "degrees", -2.8, emptyMap())!!, 0.0)
        assertEquals(3.0, Unread.clean("P7", "psi", 3.0, emptyMap())!!, 0.0)
    }

    private val hot = CustomAlarm(1, "coolant", above = true, limit = 100f, hyst = 3f, text = "Горячо", unit = "°C")

    @Test fun anAlarmHoldsASecondSpeaksOnceAndComesBackByItsStep() {
        val w = AlarmWatch()
        assertEquals(Event.NONE, w.step(hot, 101f, 0L))
        assertEquals(Event.NONE, w.step(hot, 99f, 500L))
        assertEquals(Event.NONE, w.step(hot, 101f, 600L))
        assertEquals("a second from the new crossing", Event.NONE, w.step(hot, 101f, 1500L))
        assertEquals(Event.RAISE, w.step(hot, 101f, 1600L))
        assertEquals(Event.NONE, w.step(hot, 98f, 2000L))
        assertEquals("trembling on the line", Event.NONE, w.step(hot, 101f, 5000L))
        assertEquals("a lost reading clears nothing", Event.NONE, w.step(hot, null, 6000L))
        assertEquals(Event.CLEAR, w.step(hot, 97f, 7000L))
        assertEquals(Event.NONE, w.rest(hot))
    }

    @Test fun oneStillUpIsSaidAgainAndGoesWithItsAlarm() {
        val w = AlarmWatch()
        w.step(hot, 105f, 0L)
        assertEquals(Event.RAISE, w.step(hot, 105f, 1000L))
        assertEquals(Event.NONE, w.step(hot, 105f, 1000L + CustomAlarms.REPEAT_MS - 1))
        assertEquals(Event.RAISE, w.step(hot, 105f, 1000L + CustomAlarms.REPEAT_MS))
        assertEquals(listOf(1), w.keep(emptySet()))
        assertEquals(emptyList<Int>(), w.keep(emptySet()))
    }

    @Test fun belowWorksTheOtherWay() {
        val low = hot.copy(above = false, limit = 11.8f, hyst = 0.4f)
        val w = AlarmWatch()
        w.step(low, 11.5f, 0L)
        assertEquals(Event.RAISE, w.step(low, 11.5f, 1000L))
        assertEquals(Event.NONE, w.step(low, 12.0f, 2000L))
        assertEquals(Event.CLEAR, w.step(low, 12.3f, 3000L))
    }

    @Test fun theNumbersOfTheEditor() {
        assertEquals(11.8f, CustomAlarms.number(" 11,8 ")!!, 0f)
        assertEquals(-5f, CustomAlarms.number("−5")!!, 0f)
        assertNull(CustomAlarms.number("много"))
    }

    @Test fun theLineKeepsTwoMinutesAndStaysFlatForNoise() {
        val log = SparkLog(120)
        for (i in 0 until 300) log.add(i.toFloat(), i * 1000L)
        val pts = log.points(299_000L, SparkLog.WINDOW_MS)
        assertEquals(120, pts.size)
        assertEquals(180f, pts.first().second, 0f)
        assertEquals(299f, pts.last().second, 0f)
        log.add(null, 300_000L)
        assertEquals("a pause: only what is young enough", 20, log.points(400_000L, SparkLog.WINDOW_MS).size)
        val (lo, hi) = SparkLog.scale(listOf(88f, 89f), 40f, 120f)
        assertEquals(10f, hi - lo, 0.001f)
        assertEquals(60f to 100f, SparkLog.scale(listOf(60f, 100f), 40f, 120f))
    }
}
