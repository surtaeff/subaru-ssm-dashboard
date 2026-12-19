package kg.forester.sg

import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.data.ThemeStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review #18: a new theme's id is never one another theme has, so saving it can't go over that one. */
class ThemeIdTest {
    /** Gives the same «random» part every time: what's left to keep the ids apart is the counter. */
    private class Same : java.util.Random() {
        override fun nextInt(bound: Int): Int = 7
    }

    @Test fun manyInOneMillisecondAreAllDifferent() {
        val ids = (1..2000).map { ThemeSpec.newId(now = 1_734_567_890_123, random = Same()) }
        assertEquals(ids.size, ids.toSet().size)
        ids.forEach { assertTrue(it, ThemeSpec.isOwnId(it)) }
    }

    @Test fun aClockSetBackDoesNotRepeatAnId() {
        val later = ThemeSpec.newId(now = 1_900_000_000_000, random = Same())
        val earlier = ThemeSpec.newId(now = 1_000_000_000_000, random = Same())
        assertNotEquals(later, earlier)
    }

    @Test fun theIdHasARandomPartAndFitsTheFormat() {
        val id = ThemeSpec.newId(now = 1_734_567_890_123)
        assertTrue(id.startsWith(ThemeSpec.OWN_PREFIX))
        // the ms in base 36 (8 or 9 characters) and 4 random ones
        assertTrue(id, id.length in 2 + 8 + 4..2 + 9 + 4)
        assertTrue(ThemeSpec.isOwnId(id))
        // the ids of old installs (the ms alone) still are own ids
        assertTrue(ThemeSpec.isOwnId("t-" + 1_734_567_890_123L.toString(36)))
    }

    @Test fun aFreshIdIsNoneOfTheTakenOnes() {
        val taken = (1..50).map { ThemeSpec.newId() }.toSet()
        val fresh = ThemeSpec.freshId(taken)
        assertTrue(fresh !in taken)
    }

    @Test fun aNewThemeNeverGoesOverAnother() {
        val mine = ThemeSpec("t-abc", "Моя", "neon", accent = 0x112233)
        val list = listOf(mine)
        // an import of a theme saved here before keeps its id in the code
        val came = ThemeSpec("t-abc", "Пришедшая", "light")
        val after = ThemeStore.added(list, came)!!
        assertEquals(2, after.size)
        assertEquals(mine, after[0])
        assertNotEquals("t-abc", after[1].id)
        assertEquals("Пришедшая", after[1].name)
        assertTrue(ThemeSpec.isOwnId(after[1].id))
        // an id nobody has stays as it is
        val other = ThemeSpec("t-zzz", "Другая", "light")
        assertEquals("t-zzz", ThemeStore.added(list, other)!!.last().id)
    }

    @Test fun aFullListTakesNoNewOne() {
        val full = (1..ThemeStore.MAX_OWN).map { ThemeSpec("t-$it", "Т$it", "neon") }
        assertNull(ThemeStore.added(full, ThemeSpec("t-new", "Ещё", "neon")))
    }
}
