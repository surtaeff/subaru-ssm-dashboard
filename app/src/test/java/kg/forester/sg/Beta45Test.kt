package kg.forester.sg

import androidx.compose.ui.unit.dp
import com.hoho.android.usbserial.driver.UsbSerialPort
import kg.forester.sg.data.TripState
import kg.forester.sg.service.GuardState
import kg.forester.sg.service.Ssm1Plan
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.SsmP1Client
import kg.forester.sg.ssm.SsmP1Client.Companion.QUICK_MISSES
import kg.forester.sg.ssm.SsmP1Defs
import kg.forester.sg.ui.MetricCtx
import kg.forester.sg.ui.NO_VALUE_NOW
import kg.forester.sg.ui.hasValue
import kg.forester.sg.ui.headStays
import kg.forester.sg.ui.sections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

/** The old units' own order of reading, their quicker reads, and a list left without room by the head above it. */
class Beta45Test {
    /** What the log of 2026-12-30 (ROM A30113) had besides the revs, the speed and the throttle. */
    private val gf8 = listOf("MB_VB", "MB_TW", "MB_ADVS", "MB_QA", "MB_TIM", "MB_ISC", "MB_O2_R", "MB_O2_Rmin", "MB_O2_Rmax", "MB_RTRD", "MB_ALPHA_R", "MB_WGC")

    private fun gaps(keys: List<String>, slots: Int, rounds: Int = 600): Map<String, List<Int>> {
        val plan = Ssm1Plan(); val at = keys.associateWith { ArrayList<Int>() }
        for (r in 0 until rounds) plan.next(keys, slots).also { assertEquals(minOf(slots, keys.size), it.toSet().size) }.forEach { at.getValue(it) += r }
        return at.mapValues { (_, v) -> v.zipWithNext { a, b -> b - a } }
    }

    @Test fun whatLivesByTheSecondIsAskedFirst() {
        val g = gaps(gf8, Ssm1Plan.SLOTS_QUICK)
        // all alike they waited six rounds each
        for (k in listOf("MB_ADVS", "MB_QA", "MB_TIM", "MB_O2_R", "MB_RTRD")) assertTrue("$k ${g[k]!!.average()}", g[k]!!.average() <= 3.5)
        for (k in listOf("MB_ALPHA_R", "MB_WGC", "MB_ISC")) assertTrue("$k ${g[k]!!.average()}", g[k]!!.average() <= 5.0)
        // the coolant and the battery: seldom, yet never forgotten
        assertTrue(g["MB_TW"]!!.average() > 8 && g["MB_TW"]!!.max() <= 20)
        assertTrue(g["MB_VB"]!!.max() <= 14)
        // with the pause back, two a round: still ahead of the old order
        for (k in listOf("MB_ADVS", "MB_QA", "MB_TIM")) assertTrue(gaps(gf8, Ssm1Plan.SLOTS)[k]!!.average() <= 5.0)
    }

    @Test fun everyValueShowsWithinTheFirstRounds() {
        val plan = Ssm1Plan()
        assertEquals(gf8.toSet(), (1..4).flatMap { plan.next(gf8, 3) }.toSet())
        // one ticked on the way is read at once, one unticked no more
        val more = gf8 - "MB_ISC" + "MB_FPDY"
        assertTrue("MB_FPDY" in plan.next(more, 3))
        repeat(20) { assertFalse("MB_ISC" in plan.next(more, 3)) }
        // few or none to ask
        assertEquals(listOf("MB_TW"), plan.next(listOf("MB_TW"), 3))
        assertEquals(emptyList<String>(), plan.next(emptyList(), 3))
    }

    /** An old unit with the line's own pace: 5.6 ms a byte, the old address's blocks go on for [switchMs] after a request. */
    private class Unit1(val switchMs: Long, val deaf: () -> Boolean = { false }) {
        @Volatile private var sink: ((ByteArray) -> Unit)? = null
        @Volatile private var addr = -1
        @Volatile private var next = -1
        @Volatile private var nextAt = 0L
        @Volatile var running = true
        val port = Proxy.newProxyInstance(UsbSerialPort::class.java.classLoader, arrayOf(UsbSerialPort::class.java)) { _, m, a ->
            if (m.name == "write") {
                val c = a!![0] as ByteArray
                if (c[0].toInt() == 0x78 && !deaf()) { next = ((c[1].toInt() and 0xFF) shl 8) or (c[2].toInt() and 0xFF); nextAt = System.nanoTime() + (23 + switchMs) * 1_000_000 }
            }
            when (m.returnType) { java.lang.Boolean.TYPE -> false; Integer.TYPE -> 0; else -> null }
        } as UsbSerialPort
        val feed = object : SsmP1Client.Feed {
            override fun lend(sink: ((ByteArray) -> Unit)?) { this@Unit1.sink = sink }
            override val readError: Exception? = null
        }
        private val pump = Thread {
            var i = 0
            while (running) {
                Thread.sleep(5, 600_000)
                if (next >= 0 && System.nanoTime() >= nextAt) { addr = next; next = -1; i = 0 }
                val a = addr
                if (a < 0) continue
                sink?.invoke(byteArrayOf(when (i++ % 3) { 0 -> a shr 8; 1 -> a and 0xFF; else -> data(a) }.toByte()))
            }
        }.apply { isDaemon = true; start() }

        fun data(a: Int) = (a * 7 + 3) and 0xFF
    }

    @Test fun aQuickReadNeverTakesTheOldAddressForTheNewOne() {
        // the GF8's own addresses and pairs whose blocks could mix; a unit that switches at once and a slow one
        for (switchMs in listOf(0L, 60L)) {
            val u = Unit1(switchMs)
            val c = SsmP1Client(u.port, u.feed).apply { trace = {} }
            c.open()
            try {
                for (a in listOf(0x0009, 0x0008, 0x0011, 0x0007, 0x000A, 0x1300, 0x0013, 0x1313, 0x0009, 0x1009, 0x0910))
                    assertEquals("%04X".format(a), u.data(a), c.readByte(a))
                assertTrue(c.quick)
            } finally { u.running = false; c.close() }
        }
        // the very shifts: from 0x0913 the blocks 09 13 dd read as 13 dd 09
        assertTrue(SsmP1Client.mixable(0x0913, 0x1340))
        assertTrue(SsmP1Client.mixable(0x4009, 0x1340))
        assertFalse(SsmP1Client.mixable(0x0009, 0x0008))
    }

    @Test fun aQuickReadIsQuickerAndGivesUpWhereItFails() {
        var picky = false; var n = 0
        lateinit var c: SsmP1Client
        // a unit that leaves every other request out while they come without the pause
        val v = Unit1(10) { picky && c.quick && ++n % 2 == 0 }
        val said = ArrayList<String>()
        c = SsmP1Client(v.port, v.feed).apply { trace = { said += it } }
        c.open()
        try {
            fun ms(first: Int, second: Int): Long { c.readByte(first); val t = System.nanoTime(); repeat(6) { c.readByte(if (it % 2 == 0) second else first) }; return (System.nanoTime() - t) / 6_000_000 }
            // 0x0100 and 0x0001 could mix, so they wait the pause out
            val quick = ms(0x0009, 0x0008); val paused = ms(0x0100, 0x0001)
            assertTrue("quick $quick ms, paused $paused ms", quick < paused)
            assertTrue(c.quick)
            picky = true
            val back = (1..12).map { val a = 0x0008 + it % 2; c.readByte(a) to v.data(a) }
            assertFalse(c.quick)
            assertEquals(1, said.count { "pause is back" in it })
            // a request left out gives no value, never the old address's; from there on every read is good
            back.forEach { (got, right) -> assertTrue("$got, not $right", got == null || got == right) }
            assertEquals(QUICK_MISSES, back.count { it.first == null })
        } finally { v.running = false; c.close() }
    }

    @Test fun aHeadThatFillsThePanelGoesUpWithItsList() {
        // «Лог» on an XV's unit: 640 dp of room, a head pinned from 620 dp and as tall as the panel
        assertTrue(headStays(640.dp, 620.dp, small = false))
        assertFalse(headStays(640.dp, 620.dp, small = false, head = 640.dp))
        assertFalse(headStays(640.dp, 620.dp, small = false, head = 560.dp))
        assertTrue(headStays(900.dp, 620.dp, small = false, head = 640.dp))
    }

    @Test fun whatTheCarGivesComesFirstInTheLists() {
        val all = listOf("rpm" to "Двигатель", "iamV" to "Зажигание", "coolant" to "Двигатель", "timing" to "Зажигание")
        val none: ((Pair<String, String>) -> Boolean)? = null
        assertEquals(listOf("Двигатель", "Зажигание"), sections(all, { it.second }, none).map { it.first })
        val s = sections(all, { it.second }) { it.first != "iamV" }
        assertEquals(listOf("Двигатель", "Зажигание", NO_VALUE_NOW), s.map { it.first })
        assertEquals(listOf("iamV"), s.last().second.map { it.first })
        // a whole group without values has no heading of its own; everything there, or nothing yet: the plain list
        assertEquals(listOf("Двигатель", NO_VALUE_NOW), sections(all, { it.second }) { it.second == "Двигатель" }.map { it.first })
        assertEquals(listOf("Двигатель", "Зажигание"), sections(all, { it.second }) { true }.map { it.first })
        assertEquals(listOf("Двигатель", "Зажигание"), sections(all, { it.second }) { false }.map { it.first })
    }

    @Test fun anOldUnitsCardsAreJudgedByTheBlocksItSends() {
        val base = SsmP1Defs.Base(File("src/main/assets/ssm1_engine.json").readText())
        val avail = base.blocks(base.find("A30113")!!.rom).map { (mb, a) -> SsmP1Defs.param(mb, a) }
        val values = mapOf("MB_EREV" to 800.0, "MB_TW" to 85.0, "MB_THV" to 0.5, "MB_QARAW" to 8.0)
        val ctx = MetricCtx(SsmP1Defs.snapshot(values, 1L), null, TripState(), null, GuardState(), values.mapKeys { SsmP1Defs.PREFIX + it.key })
        for (id in listOf("rpm", "coolant", "throttle", "maf")) assertTrue(id, hasValue(id, avail, ctx, noGearbox = true))
        for (id in listOf("iamV", "atf", "gear")) assertFalse(id, hasValue(id, avail, ctx, noGearbox = true))
        // the gearbox of a later car is read only while it is shown; a card that is no value (the map) is always there
        assertTrue(hasValue("atf", emptyList(), MetricCtx(EcuSnapshot(rpm = 800), null, TripState(), null, GuardState(), emptyMap()), noGearbox = false))
        assertTrue(hasValue("navmap", avail, ctx, noGearbox = true))
    }
}
