package kg.forester.sg

import kg.forester.sg.ui.LogoScale
import kg.forester.sg.ui.SplashFrame
import kg.forester.sg.ui.StartSteps
import kg.forester.sg.ui.car3dAutomatic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SplashFrameTest {
    private val sizes = listOf(1024f to 600f, 1280f to 720f, 1920f to 720f, 1920f to 1080f, 800f to 480f, 1080f to 1920f, 720f to 1280f, 1080f to 2400f, 2560f to 720f)

    @Test fun theWindowsShapePicksThePicture() {
        assertSame(SplashFrame.LANDSCAPE, SplashFrame.artFor(1024f, 600f))
        assertSame(SplashFrame.PORTRAIT, SplashFrame.artFor(600f, 1024f))
    }

    @Test fun thePictureCoversEveryWindowWithoutStretching() {
        for ((w, h) in sizes) {
            val a = SplashFrame.artFor(w, h)
            val c = SplashFrame.cover(a, w, h)
            assertTrue("$w x $h left", c.left <= 0.5f)
            assertTrue("$w x $h top", c.top <= 0.5f)
            assertTrue("$w x $h right", c.left + a.w * c.scale >= w - 0.5f)
            assertTrue("$w x $h bottom", c.top + a.h * c.scale >= h - 0.5f)
        }
    }

    @Test fun theLogoStaysInTheFrameAtTheBriefsSizes() {
        for ((w, h) in listOf(1024f to 600f, 1920f to 720f, 1080f to 1920f, 720f to 1280f)) {
            val a = SplashFrame.artFor(w, h)
            val c = SplashFrame.cover(a, w, h)
            assertTrue("$w x $h", c.x(a.focusX0) >= -0.5f && c.x(a.focusX1) <= w + 0.5f)
            assertTrue("$w x $h", c.y(a.focusY0) >= -0.5f && c.y(a.focusY1) <= h + 0.5f)
        }
    }

    @Test fun theLoaderIsNeverCropped() {
        for ((w, h) in sizes) {
            val a = SplashFrame.artFor(w, h)
            val c = SplashFrame.cover(a, w, h)
            val b = SplashFrame.bar(a, c, w, h)
            assertTrue("$w x $h x0 ${b.x0}", b.x0 >= 0f)
            assertTrue("$w x $h x1 ${b.x1}", b.x1 <= w)
            assertTrue("$w x $h y0 ${b.y0}", b.y0 >= 0f)
            assertTrue("$w x $h word ${b.wordY1}", b.wordY1 <= h)
            assertTrue("$w x $h has room", b.x1 - b.x0 > w * 0.3f)
        }
    }

    @Test fun theLoaderLiesExactlyOnItsPlaceWhereNothingCutsIt() {
        val a = SplashFrame.LANDSCAPE
        val c = SplashFrame.cover(a, 1024f, 600f)
        val b = SplashFrame.bar(a, c, 1024f, 600f)
        assertEquals(c.x(a.barX0), b.x0, 0.01f)
        assertEquals(c.y(a.barY0), b.y0, 0.01f)
        assertEquals(c.x(a.barX1), b.x1, 0.01f)
        assertEquals(c.y(a.wordY1), b.wordY1, 0.01f)
    }

    @Test fun theBarGoesByRealStepsOnly() {
        assertEquals(0f, SplashFrame.share(0), 0f)
        assertEquals(1f, SplashFrame.share(StartSteps.TOTAL), 0f)
        assertTrue(SplashFrame.share(1) < SplashFrame.share(2))
    }

    // Was «whoNeverPickedGetsCarPulse…»: beta20 makes «Случайная» the default for whoever never picked a start-up screen
    // (design spec D, the owner's request); a stored «carpulse» (picked on purpose) stays. The mode list moved to
    // SplashSettings.kt with the new screen; every old mode is still offered.
    @Test fun whoNeverPickedGetsRandomAndWhoPickedKeepsIt() {
        val repo = File("src/main/java/kg/forester/sg/data/Repo.kt").readText()
        assertTrue("p.getString(\"splashMode\", \"random\")" in repo)
        val modes = kg.forester.sg.ui.splashModes.map { it.first }
        for (mode in listOf("random", "carpulse", "route", "subaru", "car", "custom", "name")) assertTrue(mode, mode in modes)
    }

    // ---- the new pictures of «Случайная» (spec D)

    private val windows = listOf(1024f to 600f, 1280f to 720f, 1280f to 800f, 2000f to 1200f)

    @Test fun everyNewPictureKeepsItsCarAndFaceInTheCrop() {
        for (p in kg.forester.sg.ui.SplashArt.owner) for ((w, h) in windows) {
            val placed = SplashFrame.place(p.art, w, h)
            val c = placed.cover
            assertTrue("${p.id} $w x $h covers", c.left <= 0.5f && c.top <= 0.5f && c.left + placed.drawnW >= w - 0.5f && c.top + placed.drawnH >= h - 0.5f)
            val fx0 = c.x(p.x0); val fx1 = c.x(p.x1); val fy0 = c.y(p.y0); val fy1 = c.y(p.y1)
            // inside, or (wider than the window) centred on it
            val inX = fx0 >= -0.5f && fx1 <= w + 0.5f
            val centredX = kotlin.math.abs((fx0 + fx1) / 2f - w / 2f) < 1f
            val inY = fy0 >= -0.5f && fy1 <= h + 0.5f
            val centredY = kotlin.math.abs((fy0 + fy1) / 2f - h / 2f) < 1f
            assertTrue("${p.id} $w x $h x: $fx0..$fx1", inX || centredX)
            assertTrue("${p.id} $w x $h y: $fy0..$fy1", inY || centredY)
            assertTrue("${p.id} $w x $h no ambient below 2:1", !placed.ambient)
        }
    }

    @Test fun anUltraWideWindowShowsThePictureWholeWithItsGlowBeside() {
        for ((w, h) in listOf(1920f to 720f, 2560f to 720f)) {
            val placed = SplashFrame.place(kg.forester.sg.ui.SplashArt.owner.first().art, w, h)
            assertTrue(placed.ambient)
            assertEquals("fit by height", h, placed.drawnH, 0.5f)
            assertEquals(0f, placed.cover.top, 0.01f)
            assertEquals("centred", w / 2f, placed.cover.left + placed.drawnW / 2f, 0.5f)
            assertTrue("a band on each side", placed.leftBand > 0f && placed.rightBand < w)
            assertEquals("the bands meet the picture", placed.cover.left + placed.drawnW, placed.rightBand, 0.01f)
            assertEquals("and are as wide as each other", placed.leftBand, w - placed.rightBand, 0.5f)
        }
        // 2:1 itself is still a cover
        assertTrue(!SplashFrame.place(kg.forester.sg.ui.SplashArt.owner.first().art, 1440f, 720f).ambient)
    }

    @Test fun theLoaderPillStaysInTheWindowAndClearOfTheBottom() {
        for ((w, h) in sizes + windows) for (density in listOf(1f, 1.5f, 2f, 3f)) {
            val p = SplashFrame.pill(w, h, density)
            assertTrue("$w x $h @$density left", p.x0 >= 0f)
            assertTrue("$w x $h @$density right", p.x1 <= w)
            assertTrue("$w x $h @$density top", p.y0 >= 0f)
            assertTrue("$w x $h @$density 26 dp clear of the bottom", h - p.y1 >= 26f * density - 0.01f)
            assertEquals("$w x $h @$density centred", w / 2f, (p.x0 + p.x1) / 2f, 0.5f)
        }
        val p = SplashFrame.pill(1280f, 720f, 1f)
        assertEquals("600 dp where there is room", 600f, p.x1 - p.x0, 0.01f)
        assertEquals(96f, p.y1 - p.y0, 0.01f)
    }

    @Test fun theWideSidesGlowIsBlurredNotBlocky() {
        val w = 9; val h = 5
        val px = IntArray(w * h) { 0xFF000000.toInt() }
        px[2 * w + 4] = 0xFFFFFFFF.toInt()
        SplashFrame.boxBlur(px, w, h, 1)
        val mid = px[2 * w + 4] and 255
        val near = px[2 * w + 5] and 255
        val corner = px[1 * w + 3] and 255
        assertTrue("spread: $mid $near $corner", mid in 20..40 && near == mid && corner == mid)
        assertEquals("far away untouched", 0, px[0] and 255)
        assertEquals("alpha kept", 0xFF, px[2 * w + 4] ushr 24)
        // a flat picture stays flat, edges included
        val flat = IntArray(w * h) { 0xFF336699.toInt() }
        SplashFrame.boxBlur(flat, w, h, 3)
        assertTrue(flat.all { it == 0xFF336699.toInt() })
    }

    @Test fun theOwnCarPulseArtKeepsItsBar() {
        assertSame(SplashFrame.Overlay.BAR_IN_ART, SplashFrame.LANDSCAPE.overlay)
        for (p in kg.forester.sg.ui.SplashArt.owner) assertSame(SplashFrame.Overlay.PILL, p.art.overlay)
    }

    @Test fun thePicturesAreSmallAndNotTheFullPng() {
        val res = File("src/main/res/drawable-nodpi")
        for (n in listOf("splash_carpulse_land.webp", "splash_carpulse_port.webp")) {
            val f = File(res, n)
            assertTrue(n, f.exists() && f.length() < 220_000)
        }
    }

    // ---- logos

    @Test fun aLogoShrinksByHalvesThenTheLastStep() {
        assertEquals(listOf(300 to 148, 150 to 74, 110 to 54), LogoScale.steps(600, 296, 110, 54))
        assertEquals(listOf(107 to 64), LogoScale.steps(214, 128, 107, 64).take(1))
        assertEquals(emptyList<Pair<Int, Int>>(), LogoScale.steps(100, 50, 100, 50))
    }

    @Test fun aLogoFitsItsBoxAndIsNeverBlownUp() {
        assertEquals(162 to 80, LogoScale.fit(600, 296, 200, 80))
        assertEquals(214 to 128, LogoScale.fit(214, 128, 1000, 1000))
    }

    @Test fun sharpeningLiftsAnEdgeAndLeavesTheOutlineAlone() {
        val dark = 0xFF202020.toInt()
        val light = 0xFF808080.toInt()
        val px = IntArray(25) { if (it % 5 >= 3) light else dark }
        val out = LogoScale.sharpen(px, 5, 5)
        assertTrue("the light side of the edge lighter", (out[5 + 3] and 0xFF) > 0x80)
        assertTrue("the dark side darker", (out[5 + 2] and 0xFF) < 0x20)
        assertEquals("the rim of the picture untouched", px[0], out[0])
        val clear = IntArray(25) { if (it == 12) 0xFF808080.toInt() else 0 }
        assertEquals("next to transparency no halo", clear.toList(), LogoScale.sharpen(clear, 5, 5).toList())
    }

    // ---- «Автоматически»

    @Test fun automaticGoesBackToTheEcusModel() {
        assertEquals("no ROM seen yet: as it is", "SK", car3dAutomatic("SK", "", null))
        assertEquals("a sports ECU says nothing of the model", "SK", car3dAutomatic("SK", "LINK", null))
        assertEquals("the ECU names no car", kg.forester.sg.ui.CAR3D_UNKNOWN, car3dAutomatic("SK", "A1B2", null))
        assertEquals("the ECU names one", kg.forester.sg.ui.car3dFromEcu("SK", false, "Forester SH"), car3dAutomatic("SK", "A1B2", "Forester SH"))
    }
}
