package kg.forester.sg

import kg.forester.sg.data.TileScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** beta28, ui-visual.md 4: a bar of a value with a sign grows from zero to either side. */
class Beta28VisualBarTest {
    private fun part(v: Float, min: Float, max: Float) =
        TileScale.litPart((v - min) / (max - min), TileScale.origin(min, max))

    private fun near(from: Float, to: Float, p: Pair<Float, Float>?) {
        assertEquals(from, p!!.first, 0.001f)
        assertEquals(to, p.second, 0.001f)
    }

    @Test fun aPullOfZeroIsAnEmptyBar() {
        // «Откат по детонации», −10…2: 83 % of it was lit at 0.0
        assertNull(part(0f, -10f, 2f))
        assertNull(part(-0.01f, -10f, 2f))
    }

    @Test fun aPullGrowsToTheLeftOfZero() {
        near(0.4167f, 0.8333f, part(-5f, -10f, 2f))
        near(0.8333f, 0.9167f, part(1f, -10f, 2f))
    }

    @Test fun aTrimGrowsFromTheMiddle() {
        assertNull(part(0f, -25f, 25f))
        near(0.5f, 0.7f, part(10f, -25f, 25f))
        near(0.3f, 0.5f, part(-10f, -25f, 25f))
    }

    @Test fun aScaleFromZeroIsAsItWas() {
        near(0f, 0.25f, part(25f, 0f, 100f))
        // zero there is the start: a part of no length, drawn as the usual stub
        near(0f, 0f, part(0f, 0f, 100f))
        // and one that never gets to zero grows from its start
        near(0f, 0.5f, part(75f, 40f, 110f))
    }

    @Test fun pastTheEndsItStaysInside() {
        near(0f, 0.8333f, part(-14f, -10f, 2f))
        near(0.5f, 1f, part(40f, -25f, 25f))
    }
}
