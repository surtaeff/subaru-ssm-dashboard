package kg.forester.sg

import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.addons.AddonOps
import kg.forester.sg.addons.AddonSnapshot
import kg.forester.sg.addons.AddonUndo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonUndoTest {
    private val reg = AddonCatalog.registry
    private val all = reg.ids.toSet()

    /** A confirmed change: the state before it goes on the stack. */
    private fun AddonUndo.change(on: Set<String>, to: Set<String>, t: Long) = push(AddonSnapshot(t, on, "x")) to to

    @Test fun returningGoesBackStepByStep() {
        var u = AddonUndo().push(AddonSnapshot(1, all, "after update", base = true))
        var on = all
        u.change(on, on - "media", 2).let { u = it.first; on = it.second }
        u.change(on, on - "video", 3).let { u = it.first; on = it.second }
        val t1 = u.target(on)!!
        assertEquals(all - "media", t1.on)
        u = u.after(t1); on = t1.on
        val t2 = u.target(on)!!
        assertEquals(all, t2.on)
        u = u.after(t2); on = t2.on
        assertNull(u.target(on))
        // the base snapshot stays
        assertEquals(listOf(true), u.items.map { it.base })
    }

    @Test fun aSnapshotEqualToNowIsSkipped() {
        val u = AddonUndo().push(AddonSnapshot(1, setOf("media"), "a")).push(AddonSnapshot(2, setOf("video"), "b"))
        assertEquals(setOf("media"), u.target(setOf("video"))!!.on)
    }

    @Test fun jsonRoundTrip() {
        val u = AddonUndo().push(AddonSnapshot(1734567890000, all, "after update", base = true)).push(AddonSnapshot(1734567899999, setOf("media", "car3d"), "off video"))
        val back = AddonUndo.parse(u.toJson())
        assertEquals(u.items, back.items)
    }

    @Test fun brokenJsonIsAnEmptyStack() {
        assertTrue(AddonUndo.parse("{not json").items.isEmpty())
        assertTrue(AddonUndo.parse(null).items.isEmpty())
        assertTrue(AddonUndo.parse("").items.isEmpty())
    }

    @Test fun atMostTenAndTheBaseIsNeverPushedOut() {
        var u = AddonUndo().push(AddonSnapshot(0, all, "after update", base = true))
        for (i in 1..25) u = u.push(AddonSnapshot(i.toLong(), setOf("x$i"), "n$i"))
        assertEquals(AddonUndo.MAX, u.items.size)
        assertTrue(u.items.first().base)
        assertEquals(25L, u.items.last().at)
        assertEquals(17L, u.items[1].at)
    }

    @Test fun allOnCanBeUndone() {
        val before = setOf("media")
        val ch = AddonOps.allOn(reg, before)
        val u = AddonUndo().push(AddonSnapshot(1, before, "all on"))
        assertEquals(before, u.target(ch.on)!!.on)
    }
}
