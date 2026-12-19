package kg.forester.sg

import kg.forester.sg.data.SceneMath
import kg.forester.sg.data.SceneStyle
import kg.forester.sg.data.Tier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** «Ночная сцена» (design spec F1): the floor, the streaks, the lamps, the gear pill, the style and the weak-unit fallback. */
class SceneMathTest {
    private fun floor(w: Float, h: Float, phase: Float): Pair<Array<FloatArray>, IntArray> {
        val out = Array(SceneMath.BUCKETS) { FloatArray(SceneMath.CAPACITY) }
        val n = IntArray(SceneMath.BUCKETS)
        SceneMath.dots(w, h, phase, out, n)
        return out to n
    }

    @Test fun theDotsGoDeeperRowByRowAndTheBucketsByDepth() {
        for ((w, h) in listOf(700f to 260f, 1100f to 330f, 460f to 300f)) for (phase in listOf(0f, 0.3f, 0.99f)) {
            val (out, n) = floor(w, h, phase)
            var lastMax = -1f
            for (b in 0 until SceneMath.BUCKETS) {
                var prev = -1f
                var i = 1
                while (i < n[b]) {
                    assertTrue("$w x $h bucket $b: y only grows", out[b][i] >= prev)
                    prev = out[b][i]
                    i += 2
                }
                if (n[b] > 0) {
                    assertTrue("bucket $b lies below the one before", out[b][1] >= lastMax)
                    lastMax = prev
                }
            }
            assertTrue("$w x $h something on the floor", n.sum() > 40)
        }
    }

    @Test fun theDotsLieOnTheFloorAndOutOfTheCarsLane() {
        val w = 700f; val h = 260f
        val (out, n) = floor(w, h, 0.5f)
        val hz = h * SceneMath.HORIZON
        for (b in 0 until SceneMath.BUCKETS) {
            var i = 0
            while (i < n[b]) {
                val x = out[b][i]; val y = out[b][i + 1]
                assertTrue("on the floor", y > hz && y <= h + 0.01f)
                assertTrue("in the widget", x in 0f..w)
                // the depth back from y, and the lane there
                val t = kotlin.math.sqrt((y - hz) / (h - hz))
                assertTrue("out of the lane at $x,$y", kotlin.math.abs(x - w / 2f) >= SceneMath.laneHalf(w, h, t) - 0.01f)
                i += 2
            }
        }
    }

    @Test fun theDotsFillTheArraysTheyAreGivenAndNoMore() {
        val out = Array(SceneMath.BUCKETS) { FloatArray(SceneMath.CAPACITY) }
        val keep = out.map { it }
        val n = IntArray(SceneMath.BUCKETS)
        SceneMath.dots(2400f, 600f, 0.2f, out, n) // a wide one
        for (b in 0 until SceneMath.BUCKETS) {
            assertSame("the caller's own array", keep[b], out[b])
            assertTrue(n[b] <= SceneMath.CAPACITY && n[b] % 4 == 0)
        }
        assertTrue("within the spec's budget of points", n.sum() / 2 <= (SceneMath.ROWS + 1) * SceneMath.MAX_PER_ROW)
        // the same input, the same dots (nothing left over from a previous call)
        val again = IntArray(SceneMath.BUCKETS)
        SceneMath.dots(2400f, 600f, 0.2f, out, again)
        assertEquals(n.toList(), again.toList())
    }

    @Test fun theDotsComeTowardsTheViewerWithTheRoad() {
        // a row at depth t moves to a larger t (lower on the screen) as the phase grows
        assertTrue(SceneMath.floorY(260f, (3 + 0.6f) / SceneMath.ROWS) > SceneMath.floorY(260f, (3 + 0.2f) / SceneMath.ROWS))
        assertEquals("standing: no move", 0.3f, SceneMath.phaseAfter(0.3f, 0f, 0.1f), 0f)
        // 72 km/h is 20 m/s: five rows a second; 1/30 s is a sixth of a row
        assertEquals(20f / SceneMath.ROW_M / 30f, SceneMath.phaseAfter(0f, 72f, 1f / 30f), 1e-5f)
        var p = 0f
        repeat(10_000) { p = SceneMath.phaseAfter(p, 187f, 1f / 30f); assertTrue(p in 0f..0.99999f) }
        assertTrue("a long frame never looks like going back", SceneMath.phaseAfter(0f, 250f, 2f) <= 0.45f)
    }

    @Test fun theStreakPhaseWraps() {
        for (i in 0 until SceneMath.STREAKS) for (road in listOf(0f, 0.25f, 0.999f, 1.7f, 12.3f, -0.4f)) {
            assertTrue("$i $road", SceneMath.streakPhase(road, i) in 0f..0.99999f)
        }
        assertEquals(SceneMath.streakPhase(0.1f, 5), SceneMath.streakPhase(0.6f, 5), 1e-5f) // road runs twice as fast
    }

    @Test fun theStreaksStartAtTheVanishingPointsSideAndGrowWithSpeed() {
        val out = FloatArray(4)
        val w = 700f; val vx = 350f; val vy = 96f
        SceneMath.streak(3, 0.2f, 0.3f, 1f, w, vx, vy, out)
        val slow = kotlin.math.hypot(out[2] - out[0], out[3] - out[1])
        val r0 = kotlin.math.hypot(out[0] - vx, out[1] - vy)
        SceneMath.streak(3, 0.2f, 1f, 1f, w, vx, vy, out)
        val fast = kotlin.math.hypot(out[2] - out[0], out[3] - out[1])
        assertTrue("longer at speed", fast > slow)
        assertEquals("same start", r0, kotlin.math.hypot(out[0] - vx, out[1] - vy), 1e-3f)
        SceneMath.streak(3, 0.2f, 1f, 2f, w, vx, vy, out)
        assertTrue("longer while pulling", kotlin.math.hypot(out[2] - out[0], out[3] - out[1]) > fast)
    }

    @Test fun noStreaksAtACrawlAllOfThemAt100() {
        assertEquals(0f, SceneMath.streakAmount(0, 0f, 0f), 0f)
        assertEquals(0f, SceneMath.streakAmount(2, 5f, 0f), 0f)
        assertEquals(0, SceneMath.streakCount(SceneMath.streakAmount(2, 0f, 0f)))
        assertEquals(1f, SceneMath.streakAmount(100, 0f, 0f), 0f)
        assertEquals(SceneMath.STREAKS, SceneMath.streakCount(SceneMath.streakAmount(130, 0f, 0f)))
        var last = 0f
        for (v in 3..120) { val a = SceneMath.streakAmount(v, 0f, 0f); assertTrue(a >= last); last = a }
        assertTrue("pulling adds", SceneMath.streakAmount(40, 8f, 0f) > SceneMath.streakAmount(40, 0f, 0f))
        // the hues cycle, white one in seven
        assertEquals(SceneMath.STREAKS / 7 + 1, (0 until SceneMath.STREAKS).count { SceneMath.streakHue(it) == 3 })
    }

    @Test fun theLampsScaleWithTheDrawnFrame() {
        val norm = floatArrayOf(0.278f, 0.55f, 0.338f, 0.69f)
        val a = FloatArray(4); val b = FloatArray(4)
        SceneMath.tailRect(norm, 10f, 20f, 400f, 200f, a)
        SceneMath.tailRect(norm, 10f, 20f, 800f, 400f, b)
        assertEquals(10f + 0.278f * 400f, a[0], 1e-3f)
        assertEquals(20f + 0.69f * 200f, a[3], 1e-3f)
        assertEquals("twice the frame, twice the lamp", (a[2] - a[0]) * 2, b[2] - b[0], 1e-3f)
        assertEquals((a[3] - a[1]) * 2, b[3] - b[1], 1e-3f)
    }

    @Test fun theLampsFollowTheChaseViewsTurn() {
        assertEquals(0f, SceneMath.tailShift(0), 0f)
        // measured: frame +2 of the SG moves its lamps 8.8 % of the frame to the left, −2 8.6 % to the right
        assertEquals(-0.088f, SceneMath.tailShift(2), 0.006f)
        assertEquals(0.086f, SceneMath.tailShift(-2), 0.006f)
        assertEquals(0, SceneMath.frameOff(43, 43, 72))
        assertEquals(3, SceneMath.frameOff(46, 43, 72))
        assertEquals(-2, SceneMath.frameOff(41, 43, 72))
        assertEquals("across the wrap", 1, SceneMath.frameOff(0, 71, 72))
        assertEquals("the front view is half a turn away", 36, SceneMath.frameOff(7, 43, 72))
    }

    @Test fun theLampsAreBrightestWhenBraking() {
        assertEquals(0.6f, SceneMath.tailIntensity(0, 0f), 0f)
        assertEquals(0.8f, SceneMath.tailIntensity(60, 0f), 0f)
        assertEquals(1f, SceneMath.tailIntensity(60, -5f), 0f)
        assertEquals("standing, a decay of the estimate is no braking", 0.6f, SceneMath.tailIntensity(0, -5f), 0f)
    }

    @Test fun everyModelHasItsLampsWhereACarsTailIs() {
        val assets = File("src/main/assets")
        val dirs = assets.listFiles()!!.filter { it.isDirectory && (it.name == "car" || it.name.startsWith("car_")) && File(it, "meta.json").exists() }
        assertTrue(dirs.size >= 13)
        for (d in dirs) {
            val meta = JSONObject(File(d, "meta.json").readText())
            assertTrue("${d.name} has tail-lights", meta.has("tail"))
            val t = meta.getJSONArray("tail")
            assertEquals(d.name, 2, t.length())
            val l = t.getJSONArray(0); val r = t.getJSONArray(1)
            for (q in listOf(l, r)) {
                assertTrue("${d.name} a box", q.getDouble(0) < q.getDouble(2) && q.getDouble(1) < q.getDouble(3))
                assertTrue("${d.name} in the frame's tail area", q.getDouble(1) > 0.3 && q.getDouble(3) < 0.9)
            }
            val carX = meta.optDouble("carX", 0.5)
            assertTrue("${d.name} left of the centre, right of it", l.getDouble(2) < carX && r.getDouble(0) > carX)
            // mirror images about the car's centre, give or take
            assertEquals(d.name, carX - l.getDouble(0), r.getDouble(2) - carX, 0.04)
        }
    }

    @Test fun theGearPillSaysOnlyWhatIsKnown() {
        assertEquals("D4", SceneMath.gearLabel("D", 4, null))
        assertEquals("M2", SceneMath.gearLabel("M", 2, null))
        assertEquals("D", SceneMath.gearLabel("D", null, null))
        assertEquals("R", SceneMath.gearLabel("R", 1, null))
        assertEquals("P/N", SceneMath.gearLabel("P/N", 0, null))
        assertEquals("4", SceneMath.gearLabel(null, null, "4"))
        assertNull(SceneMath.gearLabel(null, null, null))
    }

    @Test fun theStyleFollowsTheThemeOnAutoAndOldUsersKeepTheClassic() {
        assertEquals(SceneStyle.NIGHT, SceneStyle.resolve(SceneStyle.AUTO, dark = true))
        assertEquals(SceneStyle.CLASSIC, SceneStyle.resolve(SceneStyle.AUTO, dark = false))
        assertEquals(SceneStyle.NIGHT, SceneStyle.resolve(SceneStyle.NIGHT, dark = false))
        assertEquals("a new install", SceneStyle.AUTO, SceneStyle.initial(null, newInstall = true))
        assertEquals("an update", SceneStyle.CLASSIC, SceneStyle.initial(null, newInstall = false))
        assertEquals(SceneStyle.NIGHT, SceneStyle.initial("night", newInstall = false))
        assertEquals("an unknown value", SceneStyle.CLASSIC, SceneStyle.of("disco"))
    }

    @Test fun theOverlayKeepsClearOfTheDialsLyingOverTheCar() {
        val car = kg.forester.sg.data.FreeRect(0f, 0f, 1f, 0.36f)
        // the free layout made from the 3D block: the dials as squares at the sides
        val tach = kg.forester.sg.data.FreeRect(0.012f, 0.02f, 0.16f, 0.32f)
        val speedo = kg.forester.sg.data.FreeRect(1f - 0.012f - 0.16f, 0.02f, 0.16f, 0.32f)
        val below = kg.forester.sg.data.FreeRect(0f, 0.4f, 0.3f, 0.3f)
        val corner = kg.forester.sg.data.FreeRect(0.8f, 0.3f, 0.2f, 0.2f) // only its top sixth over the car
        val span = SceneMath.clearSpan(car, listOf(tach, speedo, below, corner))
        assertEquals(0.172f, span[0], 1e-4f)
        assertEquals(0.828f, span[1], 1e-4f)
        assertEquals("nothing over it: all of it", listOf(0f, 1f), SceneMath.clearSpan(car, listOf(below)).toList())
        // a car card half the width, the dial over its left part
        val half = kg.forester.sg.data.FreeRect(0.5f, 0f, 0.5f, 0.4f)
        assertEquals(0.2f, SceneMath.clearSpan(half, listOf(kg.forester.sg.data.FreeRect(0.5f, 0f, 0.1f, 0.4f)))[0], 1e-4f)
        // a card over all of it still leaves the middle
        val all = SceneMath.clearSpan(car, listOf(kg.forester.sg.data.FreeRect(0f, 0f, 0.9f, 0.36f)))
        assertEquals(0.45f, all[0], 0f)
    }

    @Test fun aWeakUnitGetsTheStillPicture() {
        assertTrue(SceneMath.still(Tier.LOW))
        assertFalse(SceneMath.still(Tier.MID))
        assertFalse(SceneMath.still(Tier.HIGH))
        assertEquals(0f, SceneMath.hz(Tier.LOW, 20f), 0f)
        assertEquals("capped at 30", 30f, SceneMath.hz(Tier.HIGH, 1000f), 0f)
        assertEquals(30f, SceneMath.hz(Tier.MID, 30f), 0f)
    }

    /**
     * A card squeezed to no height (a short window, fixed rows taking all of it) still draws: with h = 0 the dot gap was
     * 0, «as many as fit» overflowed an Int, and the row loop never ended — the UI thread hung on the draw.
     */
    @Test(timeout = 5_000) fun aFloorWithNoHeightOrWidthHasNoDotsAndEnds() {
        for ((w, h) in listOf(700f to 0f, 0f to 260f, 0f to 0f, 700f to -1f, 700f to 0.0001f)) {
            val (_, n) = floor(w, h, 0.4f)
            assertEquals("$w x $h", 0, n.sum())
        }
        // a sliver still gets its few dots, as before
        assertTrue(floor(700f, 3f, 0.4f).second.sum() > 0)
    }
}
