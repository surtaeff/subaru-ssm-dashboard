package kg.forester.sg

import kg.forester.sg.ui.nameRooms
import kg.forester.sg.ui.rowNameSp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The names of the cards in one row: one size for all of them. */
class Beta28VisualNamesTest {
    @Test fun `short names keep the label size`() {
        assertEquals(18f, rowNameSp(listOf(60f, 90f), listOf(200f, 200f), 18f, 12f), 0.001f)
        assertEquals(18f, rowNameSp(emptyList(), emptyList(), 18f, 12f), 0.001f)
    }

    @Test fun `the longest name sets the size of all`() {
        val sp = rowNameSp(listOf(60f, 240f, 120f), listOf(200f, 200f, 200f), 18f, 12f)
        // it fits with the 3 % to spare that FitText asks for before it shrinks a text itself
        assertTrue(240f * sp / 18f * 1.03f <= 200f)
        assertTrue(sp > 14f)
    }

    @Test fun `one name far too long does not make the others unreadable`() =
        assertEquals(12f, rowNameSp(listOf(60f, 900f), listOf(200f, 200f), 18f, 12f), 0.001f)

    @Test fun `a label smaller than the least stays as it is`() =
        assertEquals(10f, rowNameSp(listOf(900f), listOf(200f), 10f, 12f), 0.001f)

    @Test fun `a card's room is its share of the row`() {
        // four of four columns, 12 between them
        assertEquals(listOf(159f, 159f, 159f, 159f), nameRooms(listOf(1, 1, 1, 1), 4, 1000f, 12f, 82f))
        // two cards and the empty rest of the row
        assertEquals(listOf(162f, 162f), nameRooms(listOf(1, 1), 4, 1000f, 12f, 82f))
        // a stretched row: the cards share all of it
        assertEquals(listOf(247f, 576f), nameRooms(listOf(1, 2), 0, 999f, 12f, 82f).map { Math.round(it).toFloat() })
    }
}
