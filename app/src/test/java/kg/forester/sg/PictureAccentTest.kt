package kg.forester.sg

import kg.forester.sg.data.Oklch
import kg.forester.sg.data.PictureAccent
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureAccentTest {
    @Test fun aNightPhotoWithNeonGivesTheNeon() {
        // mostly near-black and grey, a tenth hot pink
        val px = IntArray(4000) { i -> if (i % 10 == 0) 0xFF2E9A else if (i % 3 == 0) 0x202224 else 0x07080A }
        val a = PictureAccent.of(px)
        assertNotNull(a)
        assertTrue(Oklch.hueDistance(Oklch.of(a!!).h, Oklch.of(0xFF2E9A).h) < 8)
    }

    @Test fun theLargerHueWins() {
        val px = IntArray(3000) { i -> if (i % 3 == 0) 0x1E90FF else 0x2FE0A8 }
        val a = PictureAccent.of(px)!!
        assertTrue(Oklch.hueDistance(Oklch.of(a).h, Oklch.of(0x2FE0A8).h) < 10)
    }

    @Test fun aGreyPictureSuggestsNothing() {
        assertNull(PictureAccent.of(IntArray(2000) { i -> (i % 255) * 0x010101 }))
        assertNull(PictureAccent.of(IntArray(0)))
    }

    @Test fun theSuggestionIsBrightEnoughForADarkTheme() {
        val a = PictureAccent.of(IntArray(1000) { 0x3A0D5C })!!
        assertTrue(Oklch.of(a).l >= 0.6)
    }
}
