package kg.forester.sg

import kg.forester.sg.data.ThumbBlank
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A captured picture with nothing in it (the layer drew nothing on that Android) against a board that is simply plain:
 * only the first switches the window to the slow way of drawing.
 */
class ThumbBlankTest {
    @Test fun nothingDrawnIsClear() {
        assertEquals(ThumbBlank.Kind.CLEAR, ThumbBlank.of(640, 346) { _, _ -> 0 })
        assertEquals(ThumbBlank.Kind.CLEAR, ThumbBlank.of(640, 346) { x, _ -> x and 0xFFFFFF })
        assertEquals(ThumbBlank.Kind.CLEAR, ThumbBlank.of(1, 346) { _, _ -> -1 })
    }

    @Test fun aPlainBoardIsFlatNotBroken() {
        // a single panel on black whose thin ring falls between the samples: all one colour, but drawn
        val ring = { x: Int, y: Int -> val dx = x - 320; val dy = y - 173; if (dx * dx + dy * dy in 14_400..14_640) 0xFFFF3B30.toInt() else 0xFF000000.toInt() }
        assertTrue(ThumbBlank.of(640, 346, ring) != ThumbBlank.Kind.CLEAR)
        assertEquals(ThumbBlank.Kind.FLAT, ThumbBlank.of(640, 346) { _, _ -> 0xFF0B0D12.toInt() })
    }

    @Test fun anyDifferenceIsAPicture() {
        assertEquals(ThumbBlank.Kind.PICTURE, ThumbBlank.of(640, 346) { x, y -> 0xFF000000.toInt() or (x * 255 / 640 shl 8) or (y * 255 / 346) })
        // the theme's backdrop under see-through cards: opaque, two colours
        assertEquals(ThumbBlank.Kind.PICTURE, ThumbBlank.of(640, 346) { x, _ -> if (x < 320) 0xFF06060E.toInt() else 0xFF14141E.toInt() })
        // something drawn on an otherwise empty layer
        assertEquals(ThumbBlank.Kind.PICTURE, ThumbBlank.of(640, 346) { x, _ -> if (x > 600) 0xFFFFFFFF.toInt() else 0 })
    }
}
