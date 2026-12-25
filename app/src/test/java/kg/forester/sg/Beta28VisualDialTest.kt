package kg.forester.sg

import kg.forester.sg.ui.DialSpot
import kg.forester.sg.ui.DialStyle
import kg.forester.sg.ui.PresetDialStyles
import kg.forester.sg.ui.ReadingMath
import kg.forester.sg.ui.ReadingPlace
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** beta28, ui-visual.md 10: a round dial's reading stands neither on the scale's numbers nor in the needle's way. */
class Beta28VisualDialTest {
    private class Scale(val format: String, val min: Float, val max: Float, val step: Float, val div: Float = 1f)

    private val scales = listOf(
        Scale("%.0f", 0f, 7000f, 1000f, 1000f), Scale("%.0f", 0f, 200f, 20f), Scale("%.0f", 40f, 120f, 20f), Scale("%.1f", 10f, 15f, 1f),
        Scale("%.2f", -1f, 2f, 0.5f), Scale("%+.1f", -30f, 30f, 10f), Scale("%.0f", 0f, 4f, 1f), Scale("%.0f", -100f, 150f, 50f),
    )
    private val hubbed = PresetDialStyles.filter {
        !(it.lcd || it.meter != null || it.lumen != null || it.lens || it.design != null) && ReadingMath.hasHub(it)
    }

    private fun spots(st: DialStyle, s: Scale) = ReadingMath.labels(st, s.min, s.max, s.step, s.div)
    private fun em(s: Scale) = ReadingMath.em(ReadingMath.widest(s.format, s.min, s.max))

    /** The needle, [half] to a side, over the whole of its sweep, against the box of the reading. */
    private fun needleTouches(st: DialStyle, p: ReadingPlace, w: Float, h: Float, half: Float): Boolean {
        val start = 90f + (360f - st.sweep) / 2f
        return (0..st.sweep.toInt()).any { d ->
            val a = Math.toRadians((start + d).toDouble())
            (10..90).any { t ->
                val x = t / 100f * cos(a).toFloat()
                val y = t / 100f * sin(a).toFloat()
                abs(x) < w + half && abs(y - p.y) < h + half
            }
        }
    }

    private fun check(st: DialStyle, s: Scale, p: ReadingPlace, halfW: Float, halfH: Float, half: Float) {
        val what = "${st.id} ${s.max}: $p"
        val w = halfW * p.size
        val h = halfH * p.size
        assertFalse("the needle over it, $what", needleTouches(st, p, w, h, half))
        assertTrue("off the face, $what", hypot(w, p.y + h) <= 0.975f)
        for (l: DialSpot in spots(st, s)) assertFalse("on a number of the scale, $what", abs(l.x) < w + l.halfW && abs(l.y - p.y) < h + l.halfH)
    }

    @Test fun theNumberIsClearOfTheNeedleAndTheScale() {
        val plain = hubbed.filter { it.readout == null }
        assertTrue(plain.size > 10)
        for (st in plain) for (s in scales) {
            val p = ReadingMath.clear(st, em(s), spots(st, s))
            assertTrue("${st.id} ${s.max}: $p", p.size >= 0.29f && p.size <= ReadingMath.CAP)
            check(st, s, p, em(s) / 2f, ReadingMath.HALF_DIGIT, st.needleWidth / 2f)
            // the driver's own sizes: seen, and still clear
            val big = ReadingMath.clear(st.copy(readingScale = 1.2f), em(s), spots(st, s))
            assertTrue("${st.id} ${s.max}: ${big.size} of ${p.size}", big.size > p.size * 1.02f)
            check(st, s, big, em(s) / 2f, ReadingMath.HALF_DIGIT, 0f)
            assertEquals(p.size * 0.8f, ReadingMath.clear(st.copy(readingScale = 0.8f), em(s), spots(st, s)).size, 0.001f)
        }
    }

    @Test fun theWindowIsClearToo() {
        val boxed = hubbed.filter { it.readout != null }
        assertTrue(boxed.isNotEmpty())
        for (st in boxed) for (s in scales) {
            val p = ReadingMath.window(st, spots(st, s))
            assertTrue("${st.id} ${s.max}: $p", p.size >= 0.7f)
            check(st, s, p, 0.5f, ReadingMath.WINDOW_TALL / 2f, st.needleWidth / 2f)
        }
    }

    @Test fun theUnitStandsBetweenTheHubAndTheNumber() {
        for (st in hubbed.filter { it.readout == null }) for (s in scales) {
            val p = ReadingMath.clear(st, em(s), spots(st, s))
            val top = ReadingMath.unitTop(st, p, true)
            assertTrue(st.id, top > 0.075f)
            // a line of a fifth of the radius
            assertTrue("${st.id} $p", top + 0.24f <= p.y - ReadingMath.HALF_DIGIT * p.size + 0.001f)
        }
    }
}
