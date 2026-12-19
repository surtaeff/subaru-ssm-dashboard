package kg.forester.sg

import kg.forester.sg.data.Oklch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OklchTest {
    private fun ch(c: Int, s: Int) = c shr s and 255

    @Test fun aRoundTripGivesTheColourBackWithinOneStep() {
        var worst = 0
        // 16 steps a channel: 4096 colours across the cube, the corners included
        for (r in 0..15) for (g in 0..15) for (b in 0..15) {
            val rgb = (r * 17 shl 16) or (g * 17 shl 8) or (b * 17)
            val back = Oklch.of(rgb).toRgb()
            for (s in listOf(16, 8, 0)) worst = maxOf(worst, Math.abs(ch(rgb, s) - ch(back, s)))
        }
        assertTrue("off by $worst", worst <= 1)
    }

    @Test fun theEndsAndAGrey() {
        assertEquals(1.0, Oklch.of(0xFFFFFF).l, 1e-3)
        assertEquals(0.0, Oklch.of(0x000000).l, 1e-3)
        assertTrue(Oklch.of(0x808080).c < 1e-3)
    }

    @Test fun outsideTheGamutTheChromaGivesWayNotTheHue() {
        // a very light, very saturated blue doesn't exist in sRGB: it comes back paler, still blue
        val asked = Oklch(0.9, 0.3, 264.0)
        val got = Oklch.of(asked.toRgb())
        assertEquals(0.9, got.l, 0.01)
        assertTrue(got.c < 0.3)
        assertTrue("hue ${got.h}", Oklch.hueDistance(got.h, 264.0) < 3.0)
    }

    @Test fun hueDistanceGoesTheShortWay() {
        assertEquals(20.0, Oklch.hueDistance(350.0, 10.0), 1e-9)
        assertEquals(180.0, Oklch.hueDistance(0.0, 180.0), 1e-9)
    }
}
