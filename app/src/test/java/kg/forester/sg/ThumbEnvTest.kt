package kg.forester.sg

import kg.forester.sg.data.ThumbInputs
import kg.forester.sg.data.ThumbKey
import kg.forester.sg.ui.thumbExtras
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** A preset's picture on disk is drawn again when a setting that changes how its cards look changes, not shown stale. */
class ThumbEnvTest {
    @Test fun whatElseDrawsTheCardsIsInTheKey() {
        fun key(x: Map<String, String>) = ThumbKey.of(ThumbInputs("myTiles", "myTiles/neon", "a:1:4::", "", "neon", "violet", false, false, 1100, 560, 59, extras = x))
        val base = thumbExtras(true, false, false, false, false, "at", 100, 8f, false, false, "ej20t")
        val k = key(base)
        listOf(
            thumbExtras(false, false, false, false, false, "at", 100, 8f, false, false, "ej20t"),
            thumbExtras(true, true, false, false, false, "at", 100, 8f, false, false, "ej20t"),
            thumbExtras(true, false, true, false, false, "at", 100, 8f, false, false, "ej20t"),
            thumbExtras(true, false, false, true, false, "at", 100, 8f, false, false, "ej20t"),
            thumbExtras(true, false, false, false, true, "at", 100, 8f, false, false, "ej20t"),
            thumbExtras(true, false, false, false, false, "mt", 100, 8f, false, false, "ej20t"),
            // «Размер текста», the screen's inches, miles, λ, another engine's scales
            thumbExtras(true, false, false, false, false, "at", 125, 8f, false, false, "ej20t"),
            thumbExtras(true, false, false, false, false, "at", 100, 10.1f, false, false, "ej20t"),
            thumbExtras(true, false, false, false, false, "at", 100, 8f, true, false, "ej20t"),
            thumbExtras(true, false, false, false, false, "at", 100, 8f, false, true, "ej20t"),
            thumbExtras(true, false, false, false, false, "at", 100, 8f, false, false, "ee20"),
        ).forEach { assertNotEquals(it.toString(), k, key(it)) }
        assertEquals(k, key(thumbExtras(true, false, false, false, false, "at", 100, 8f, false, false, "ej20t")))
        assertFalse(base.values.any { '|' in it })
    }
}
