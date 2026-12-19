package kg.forester.sg

import kg.forester.sg.data.ThumbMemory
import kg.forester.sg.data.ThumbQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The presets window's pictures in memory: the cards in sight keep theirs while the rest of the board's are drawn behind
 * them, one let go comes back when its card is seen again, and all of them go when the window closes.
 */
class ThumbMemoryTest {
    // a picture of 640×346 ARGB, as on a 1280×720 unit with three columns
    private val one = 640L * 346 * 4
    private fun mem(pictures: Int) = ThumbMemory<String, Long>(one * pictures) { it }

    @Test fun theCardsInSightKeepTheirPicturesWhileTheRestAreDrawn() {
        val m = mem(18)
        val inSight = (1..6).map { "v$it" }
        val board = inSight + (1..25).map { "p$it" }
        val q = ThumbQueue<String>()
        q.plan(inSight, board, board)
        while (true) {
            val k = q.next() ?: break
            m.put(k, one, inSight)
            q.finished(k)
        }
        inSight.forEach { assertNotNull("$it in sight", m[it]) }
        assertTrue(m.bytes <= one * 18)
        assertEquals(18, m.size)
    }

    @Test fun anLruAloneLostTheFirstOnes() {
        // what the window did before: the first pictures drawn (the cards in sight) were the first let go
        val m = mem(18)
        val board = (1..31).map { "p$it" }
        val gone = board.flatMap { m.put(it, one) }
        assertEquals((1..13).map { "p$it" }, gone)
        assertNull(m["p1"])
    }

    @Test fun theLeastRecentlyUsedGoFirst() {
        val m = mem(3)
        m.put("a", one); m.put("b", one); m.put("c", one)
        m["a"]
        assertEquals(listOf("b"), m.put("d", one))
        assertEquals(listOf("c"), m.put("e", one, keep = listOf("a")))
        assertNotNull(m["a"])
    }

    @Test fun moreInSightThanRoomKeepsThemAll() {
        // a big screen's cards outweigh a weak unit's budget: the ones seen stay, nothing else does
        val m = mem(2)
        val inSight = listOf("a", "b", "c")
        m.put("x", one)
        inSight.forEach { m.put(it, one, inSight) }
        assertNull(m["x"])
        inSight.forEach { assertNotNull(m[it]) }
    }

    @Test fun theSameKeyAgainIsNoGrowth() {
        val m = mem(3)
        m.put("a", one); m.put("a", one); m.put("a", one)
        assertEquals(one, m.bytes)
        assertEquals(1, m.size)
    }

    @Test fun clearLetsAllGo() {
        val m = mem(5)
        listOf("a", "b", "c").forEach { m.put(it, one) }
        assertEquals(setOf("a", "b", "c"), m.clear().toSet())
        assertEquals(0L, m.bytes)
        assertEquals(0, m.size)
        assertNull(m["a"])
    }

    @Test fun aPictureLetGoComesBackWhenItsCardIsSeenAgain() {
        val q = ThumbQueue<String>()
        val kept = mutableSetOf<String>()
        q.plan(listOf("a", "b"), listOf("a", "b", "c"), emptyList()) { it in kept }
        while (true) { val k = q.next() ?: break; kept += k; q.finished(k) }
        // memory let «a» go while the rest were drawn; the list scrolls back to it
        kept -= "a"
        q.plan(listOf("a", "b"), listOf("a", "b", "c"), emptyList()) { it in kept }
        assertEquals("a", q.next())
        q.finished("a"); kept += "a"
        assertNull(q.next())
        // let go but not in sight: it waits until its card is
        kept -= "c"
        q.plan(listOf("a", "b"), listOf("a", "b", "c"), listOf("c")) { it in kept }
        assertNull(q.next())
    }

    @Test fun aPictureThatFailedIsNotTriedOnEveryScroll() {
        val q = ThumbQueue<String>()
        q.plan(listOf("a"), listOf("a"), emptyList()) { false }
        assertEquals("a", q.next())
        q.finished("a", ok = false)
        q.plan(listOf("a"), listOf("a"), emptyList()) { false }
        assertNull(q.next())
        assertTrue(q.isDone("a"))
    }
}
