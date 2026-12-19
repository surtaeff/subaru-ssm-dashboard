package kg.forester.sg

import kg.forester.sg.data.ThumbQueue
import kg.forester.sg.data.Tier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pictures in sight are drawn first, then the rest of the list, then the board's other presets; one at a time. */
class ThumbQueueTest {
    private fun drain(q: ThumbQueue<String>): List<String> = buildList {
        while (true) { val k = q.next() ?: break; add(k); q.finished(k) }
    }

    @Test fun visibleThenShownThenOthers() {
        val q = ThumbQueue<String>()
        q.plan(visible = listOf("c", "d"), shown = listOf("a", "b", "c", "d", "e"), others = listOf("x", "a", "y"))
        assertEquals(listOf("c", "d", "a", "b", "e", "x", "y"), drain(q))
    }

    @Test fun eachOnceAndDoneOnesNotAgain() {
        val q = ThumbQueue<String>()
        q.plan(listOf("a", "a"), listOf("a", "b"), listOf("b"))
        assertEquals("a", q.next())
        q.finished("a")
        q.plan(listOf("b", "a"), listOf("a", "c"), emptyList())
        assertEquals(listOf("b", "c"), drain(q))
        assertTrue(q.isDone("a") && q.isDone("b") && q.isDone("c"))
        assertEquals(0, q.waiting)
    }

    @Test fun aNewPlanPutsTheNewSightFirst() {
        val q = ThumbQueue<String>()
        q.plan(listOf("a"), listOf("a", "b", "c", "d"), emptyList())
        q.finished(q.next()!!)
        // the list scrolled: «d» came into sight
        q.plan(listOf("d"), listOf("a", "b", "c", "d"), emptyList())
        assertEquals(listOf("d", "b", "c"), drain(q))
    }

    @Test fun nothingWhilePaused() {
        val q = ThumbQueue<String>()
        q.plan(listOf("a"), listOf("b"), emptyList())
        q.paused = true
        assertNull(q.next())
        assertEquals(2, q.waiting)
        q.paused = false
        assertEquals("a", q.next())
    }

    @Test fun pacedByTheTier() {
        assertEquals(2, ThumbQueue.framesBetween(Tier.HIGH))
        assertEquals(4, ThumbQueue.framesBetween(Tier.MID))
        assertEquals(8, ThumbQueue.framesBetween(Tier.LOW))
        assertEquals(6 * 1024 * 1024, ThumbQueue.memoryBytes(Tier.LOW))
        assertEquals(16 * 1024 * 1024, ThumbQueue.memoryBytes(Tier.HIGH))
    }

    @Test fun pruneDropsTheLeastRecentlyUsed() {
        val files = (1..10).map { Triple("f$it.webp", 100L, it * 1000L) }
        assertEquals(setOf("f1.webp", "f2.webp", "f3.webp"), ThumbQueue.prune(files, maxFiles = 7, maxBytes = 10_000).toSet())
        assertEquals(setOf("f1.webp", "f2.webp", "f3.webp", "f4.webp", "f5.webp"), ThumbQueue.prune(files, maxFiles = 100, maxBytes = 500).toSet())
        assertTrue(ThumbQueue.prune(files).isEmpty())
    }
}
