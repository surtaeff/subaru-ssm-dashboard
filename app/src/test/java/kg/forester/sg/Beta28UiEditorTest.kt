package kg.forester.sg

import kg.forester.sg.data.BoardOps
import kg.forester.sg.data.CardSnap
import kg.forester.sg.data.FreeRect
import kg.forester.sg.data.HomeLayout
import kg.forester.sg.data.TileCfg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The free layout (beta28): a card stays where it is dropped, and the cards of the rows change places by dragging. */
class Beta28UiEditorTest {

    /** A 1024 × 540 dp area: 12 dp is 1.2 % of its width and 2.2 % of its height. */
    private fun snap(grid: String = "10x6", others: List<FreeRect> = emptyList()) =
        CardSnap(CardSnap.cells(grid), others, 12f / 1024, 12f / 540, 56f / 1024, 40f / 540)

    @Test fun aCardStaysWhereItIsDropped() {
        // in the middle of a cell: it jumped to the nearest one, 5 % of the width away
        val r = FreeRect(0.25f, 0.25f, 0.33f, 0.29f)
        assertEquals(r, snap().moved(r).rect)
        assertNull(snap().moved(r).lineX)
        assertEquals(r, snap("").moved(r).rect)
        assertEquals("with no grid not even near a line", FreeRect(0.305f, 0.17f, 0.2f, 0.2f), snap("").moved(FreeRect(0.305f, 0.17f, 0.2f, 0.2f)).rect)
    }

    @Test fun nearALineItSticksToIt() {
        val p = snap().moved(FreeRect(0.308f, 0.34f, 0.25f, 0.21f))
        assertEquals(0.3f, p.rect.x, 1e-6f); assertEquals(0.3f, p.lineX!!, 1e-6f)
        assertEquals(1f / 3, p.rect.y, 1e-6f)
        assertEquals("its size is its own", 0.25f, p.rect.w, 0f)
        // the right edge is nearer a line than the left one
        val q = snap().moved(FreeRect(0.245f, 0.25f, 0.35f, 0.1f))
        assertEquals(0.6f, q.rect.x + q.rect.w, 1e-6f); assertEquals(0.6f, q.lineX!!, 1e-6f)
        // the end of the area is reached by any width
        val e = snap().moved(FreeRect(0.69f, 0f, 0.3037f, 0.2f)).rect
        assertEquals(1f, e.x + e.w, 1e-6f)
    }

    @Test fun anotherCardsEdgeIsALineToo() {
        val other = FreeRect(0.043f, 0.05f, 0.21f, 0.37f)
        val p = snap(others = listOf(other)).moved(FreeRect(0.258f, 0.43f, 0.2f, 0.2f))
        assertEquals("beside it", other.x + other.w, p.rect.x, 1e-6f)
        assertEquals("under it", other.y + other.h, p.rect.y, 1e-6f)
    }

    @Test fun sizingSticksByTheEdge() {
        val s = snap()
        // not on the grid at its left: its right edge comes to the line, not its width to whole cells
        assertEquals(0.6f, s.sized(FreeRect(0.133f, 0.1f, 0.472f, 0.1f)).rect.let { it.x + it.w }, 1e-6f)
        assertEquals(0.42f, s.sized(FreeRect(0.133f, 0.1f, 0.42f, 0.1f)).rect.w, 1e-6f)
        assertEquals("not past the edge", 0.867f, s.sized(FreeRect(0.133f, 0.1f, 3f, 0.1f)).rect.w, 1e-6f)
        assertEquals("nor to nothing", 56f / 1024, s.sized(FreeRect(0.133f, 0.1f, -1f, 0.1f)).rect.w, 1e-6f)
        // a card saved at the very edge: there was an exception (a range with its end before its start)
        assertEquals(0.02f, s.sized(FreeRect(0.99f, 0.1f, 0.3f, 0.1f)).rect.w, 1e-6f)
    }

    @Test fun whateverIsDraggedStaysInside() {
        val r = java.util.Random(3)
        repeat(3000) {
            val others = List(r.nextInt(5)) { FreeRect(r.nextFloat() * 0.7f, r.nextFloat() * 0.7f, 0.05f + r.nextFloat() * 0.25f, 0.05f + r.nextFloat() * 0.25f) }
            val s = snap(listOf("8x5", "10x6", "12x8", "")[r.nextInt(4)], others)
            val w = 0.06f + r.nextFloat() * 0.94f; val h = 0.08f + r.nextFloat() * 0.92f
            val at = FreeRect(r.nextFloat() * (1f - w), r.nextFloat() * (1f - h), w, h)
            val m = s.moved(at).rect
            assertTrue("$at to $m", m.x >= 0f && m.y >= 0f && m.x + m.w <= 1.0001f && m.y + m.h <= 1.0001f)
            assertTrue("no further than 12 dp: $at to $m", Math.abs(m.x - at.x) <= 12.1f / 1024 && Math.abs(m.y - at.y) <= 12.1f / 540)
            val z = s.sized(at.copy(w = r.nextFloat() * 2 - 0.5f, h = r.nextFloat() * 2 - 0.5f)).rect
            assertTrue("$z", z.w > 0f && z.h > 0f && z.x + z.w <= 1.0001f && z.y + z.h <= 1.0001f)
        }
    }

    @Test fun aLayoutOfBeta27OpensAsItWas() {
        val saved = "!free;coolant:1:1::0.1000,0.1667,0.2000,0.1667;boost:1:1:arc:0.3050,0.1750,0.3300,0.2850;intake:0:1::"
        val list = HomeLayout.parse(saved)
        assertEquals(FreeRect(0.1f, 0.1667f, 0.2f, 0.1667f), list[0].free)
        assertEquals(FreeRect(0.305f, 0.175f, 0.33f, 0.285f), list[1].free)
        assertTrue(HomeLayout.board.format(list, true).startsWith("!free;coolant:1:1::0.1000,0.1667,0.2000,0.1667;boost:1:1:arc:0.3050,0.1750,0.3300,0.2850;"))
        // one card moved: the other keeps its place to the last digit
        val moved = BoardOps.place(list, "boost", FreeRect(0.41f, 0.2f, 0.33f, 0.285f))
        assertEquals(list[0].free, moved.first { it.id == "coolant" }.free)
        // the grid somebody chose, and «без привязки», are read as before
        assertEquals(10 to 6, CardSnap.cells("10x6")); assertNull(CardSnap.cells("")); assertNull(CardSnap.cells("0x6"))
        val repo = File("src/main/java/kg/forester/sg/data/Repo.kt").readText()
        assertTrue(repo.contains("p.getString(\"freeGrid\", \"10x6\")"))
    }

    @Test fun twoCardsOfTheRowsChangePlaces() {
        val l = listOf(TileCfg("a", true), TileCfg("off", false), TileCfg("b", true, 2, "arc"), TileCfg("c", true))
        assertEquals(listOf("c", "off", "b", "a"), BoardOps.swap(l, "a", "c").map { it.id })
        val s = BoardOps.swap(l, "b", "a")
        assertEquals(listOf("b", "off", "a", "c"), s.map { it.id })
        assertEquals("each keeps its width and look", TileCfg("b", true, 2, "arc"), s[0])
        assertSame(l, BoardOps.swap(l, "a", "a")); assertSame(l, BoardOps.swap(l, "a", "nobody"))
    }
}
