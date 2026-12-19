package kg.forester.sg

import kg.forester.sg.data.ThumbInputs
import kg.forester.sg.data.ThumbKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A preset's picture is drawn again exactly when something it shows changed, and its key is a safe file name. */
class ThumbKeyTest {
    private val base = ThumbInputs(
        board = "myTiles", presetId = "myTiles/neon", layout = "boost:1:4::;afr:1:4::", lookFormat = "v=1;t=neon", paletteId = "neon",
        accentId = "violet", mirror = false, small = false, wDp = 1100, hDp = 560, versionCode = 59, car3d = "SG|chameleon",
        clusterSize = 1, pictureMtime = 0L, extras = mapOf("turbo" to "1", "lang" to "ru"),
    )

    @Test fun stableForTheSameInputs() {
        assertEquals(ThumbKey.of(base), ThumbKey.of(base.copy()))
    }

    @Test fun everyInputChangesIt() {
        val k = ThumbKey.of(base)
        val changed = listOf(
            base.copy(board = "driveTiles"), base.copy(presetId = "myTiles/ice"), base.copy(layout = "boost:1:6::"),
            base.copy(lookFormat = "v=1;t=ice"), base.copy(paletteId = "graphite"), base.copy(accentId = "teal"),
            base.copy(mirror = true), base.copy(small = true), base.copy(wDp = 1024), base.copy(hDp = 500),
            base.copy(versionCode = 60), base.copy(car3d = "SH|chameleon"), base.copy(car3d = "SG|red"),
            base.copy(clusterSize = 2), base.copy(pictureMtime = 1_700_000_000_000L), base.copy(extras = base.extras + ("lang" to "en")),
            base.copy(extras = base.extras + ("turbo" to "0")),
        )
        changed.forEach { assertNotEquals(it.toString(), k, ThumbKey.of(it)) }
        assertEquals("each change its own key", changed.size, changed.map { ThumbKey.of(it) }.toSet().size)
    }

    @Test fun extrasInAnyOrder() {
        val a = base.copy(extras = linkedMapOf("a" to "1", "b" to "2", "c" to "3"))
        val b = base.copy(extras = linkedMapOf("c" to "3", "a" to "1", "b" to "2"))
        assertEquals(ThumbKey.of(a), ThumbKey.of(b))
    }

    @Test fun aSafeFileName() {
        val k = ThumbKey.of(base.copy(presetId = "myTiles/Неон «мой» / ../x", layout = "a|b;c:d"))
        assertTrue(k, Regex("[0-9a-f]{40}").matches(k))
    }

    @Test fun theRendererVersionIsInIt() {
        assertTrue(ThumbKey.text(base).contains("|${ThumbKey.RENDERER_VERSION}|"))
    }
}
