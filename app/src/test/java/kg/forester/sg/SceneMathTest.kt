package kg.forester.sg

import kg.forester.sg.data.Road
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

/**
 * «Ночная сцена» (design spec F1): the road and its markings, the floor, the trails, the lamps, the gear pill, the style
 * and the weak-unit fallback.
 */
class SceneMathTest {
    /** The road of a widget [w]×[h] under the SG5 (its frame 1.5 heights wide, the car 46 % of it where it meets the road). */
    private fun road(w: Float, h: Float) = Road().apply { set(w, h, 0.4641f * SceneMath.frameWidth(w, h, 1f, 0.463f, 1f)) }

    private fun floor(w: Float, h: Float, phase: Float, vx: Float = w / 2f): Pair<Array<FloatArray>, IntArray> {
        val out = Array(SceneMath.BUCKETS) { FloatArray(SceneMath.CAPACITY) }
        val n = IntArray(SceneMath.BUCKETS)
        SceneMath.dots(w, h, phase, road(w, h), vx, out, n)
        return out to n
    }

    /**
     * The models shipped: the SG5 and the GT3 R in the APK's assets, the other bodies as content packs (packs-src/, since
     * wip/addons; tools/packs/build_packs.py), each with its meta.json.
     */
    private fun bodyDirs(): List<File> {
        val assets = File("src/main/assets")
        val packs = File("../packs-src")
        val dirs = (assets.listFiles()!! + (packs.listFiles() ?: emptyArray()))
            .filter { it.isDirectory && (it.name == "car" || it.name.startsWith("car_")) && File(it, "meta.json").exists() }
        assertTrue(dirs.size >= 13)
        return dirs
    }

    private fun bodies(): List<Pair<String, JSONObject>> = bodyDirs().map { it.name to JSONObject(File(it, "meta.json").readText()) }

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

    @Test fun theDotsLieOnTheFloorBesideTheRoad() {
        val w = 700f; val h = 260f
        val road = road(w, h)
        assertTrue(road.ok)
        for (vx in listOf(w / 2f, w / 2f + 60f)) {
            val (out, n) = floor(w, h, 0.5f, vx)
            val hz = h * SceneMath.HORIZON
            for (b in 0 until SceneMath.BUCKETS) {
                var i = 0
                while (i < n[b]) {
                    val x = out[b][i]; val y = out[b][i + 1]
                    assertTrue("on the floor", y > hz && y <= h + 0.01f)
                    assertTrue("in the widget", x in 0f..w)
                    val s = road.s(y)
                    assertTrue("off the road at $x,$y (turn $vx)", kotlin.math.abs(x - road.centre(s, vx)) >= road.half(s, SceneMath.EDGE_M) - 0.01f)
                    i += 2
                }
            }
            val xs = (0 until SceneMath.BUCKETS).flatMap { b -> (0 until n[b] step 2).map { out[b][it] } }
            assertTrue("dots on both sides", xs.any { it < w / 2f - 100f } && xs.any { it > w / 2f + 100f })
        }
    }

    @Test fun everyModelStandsOnTheRoadWithRoomBesideItsWheels() {
        // the card of a 1280×720 screen, the band between the dials, a 1024×600 card, a 1920×720 card, a tall one
        val sizes = listOf(628f to 335f, 1130f to 205f, 500f to 290f, 950f to 335f, 420f to 330f)
        for ((name, meta) in bodies()) {
            assertTrue("$name says where it meets the road", meta.has("ground"))
            val g = meta.getJSONArray("ground")
            val g0 = g.getDouble(0).toFloat(); val g1 = g.getDouble(1).toFloat(); val gy = g.getDouble(2).toFloat()
            assertTrue("$name: a span and a row low in the frame", g0 < g1 && gy in 0.85f..1f)
            val carX = meta.optDouble("carX", 0.5).toFloat()
            assertEquals("$name: the car on its centre line", carX, (g0 + g1) / 2f, 0.01f)
            for ((w, h) in sizes) for (share in listOf(1f, 0.5f)) for (scale in listOf(1f, 0.6f)) {
                val frameW = SceneMath.frameWidth(w, h, share, g1 - g0 + 0.01f, scale)
                val road = Road().apply { set(w, h, (g1 - g0) * frameW) }
                // as the car is drawn: at rest, and smaller on a hard pull (the camera lags)
                for (zoom in listOf(1f, 0.93f)) {
                    val dw = frameW * zoom
                    val ox = kg.forester.sg.ui.carFrameLeft(w, dw, carX)
                    val dh = dw / 2.05f
                    val y = SceneMath.frameTop(h, dh, gy) + gy * dh
                    assertEquals("$name $w×$h: on the road's row", h * SceneMath.CONTACT, y, 0.01f)
                    val l = ox + g0 * dw
                    val r = ox + g1 * dw
                    val s = road.s(y)
                    val room = (r - l) * 0.1f
                    val vx = w / 2f
                    val what = "$name $w×$h share $share scale $scale zoom $zoom"
                    assertTrue("$what: left edge clear of the wheel", road.x(s, -SceneMath.EDGE_M, vx) < l - room)
                    assertTrue("$what: right edge clear of the wheel", road.x(s, SceneMath.EDGE_M, vx) > r + room)
                    assertTrue("$what: the markings outside the wheels", road.x(s, -SceneMath.MARK_M, vx) < l && road.x(s, SceneMath.MARK_M, vx) > r)
                    assertTrue("$what: a lane, not a motorway", road.x(s, SceneMath.EDGE_M, vx) - road.x(s, -SceneMath.EDGE_M, vx) < (r - l) * 1.8f)
                }
            }
        }
    }

    @Test fun theDashesShortenAndCloseUpTowardsTheHorizon() {
        val out = FloatArray(2)
        for (m in listOf(0f, 2.5f, 8.99f, 100f, 1151f)) {
            var k = 0
            var lastNear = Float.MAX_VALUE
            var lastFar = Float.MAX_VALUE
            var lastLen = Float.MAX_VALUE
            var lastGap = Float.MAX_VALUE
            while (SceneMath.dash(k, m, out)) {
                val near = out[0]; val far = out[1]
                assertTrue("$m dash $k: near end below the far one", near > far)
                assertTrue("$m dash $k: farther than the one before", near < lastNear)
                val len = near - far
                if (k > 0) {
                    assertTrue("$m dash $k shorter than the one nearer", len < lastLen)
                    val gap = lastFar - near
                    assertTrue("$m dash $k: a gap before it", gap > 0f)
                    assertTrue("$m dash $k: the gap twice the dash, near enough", gap > len * 1.5f)
                    if (k > 1) assertTrue("$m dash $k: the gaps close up too", gap < lastGap)
                    lastGap = gap
                }
                assertTrue("$m dash $k: within the horizon's limit", far >= SceneMath.FAR_S)
                lastNear = near; lastFar = far; lastLen = len
                k++
            }
            assertTrue("$m: a road full of dashes ($k)", k >= 20)
            assertFalse("$m: the cap never cuts one off", SceneMath.dash(SceneMath.DASHES, m, out))
        }
    }

    @Test fun theDashesComeTowardsTheViewerWithTheSpeedAndStandStillParked() {
        val a = FloatArray(3); val b = FloatArray(3)
        assertEquals("parked: still", 37f, SceneMath.metresAfter(37f, 0f, 1f / 30f), 0f)
        assertEquals("72 km/h: 20 m a second", 20f / 30f, SceneMath.metresAfter(0f, 72f, 1f / 30f), 1e-5f)
        assertEquals("twice as fast, twice as far", 2 * SceneMath.metresAfter(0f, 60f, 1f / 30f), SceneMath.metresAfter(0f, 120f, 1f / 30f), 1e-5f)
        assertTrue("a long frame moves the dots less than half a row", SceneMath.metresAfter(0f, 250f, 2f) <= 0.45f * SceneMath.ROW_M + 1e-4f)
        var m = 0f
        repeat(20_000) { m = SceneMath.metresAfter(m, 187f, 1f / 30f); assertTrue(m in 0f..SceneMath.LOOP_M) }
        // a metre on: the dash is nearer (lower on the screen), both ends
        SceneMath.dash(3, 10f, a); SceneMath.dash(3, 11f, b)
        assertTrue(b[0] > a[0] && b[1] > a[1])
        // near the bottom edge the dashes and the dots pass at one pace (Z0 and ROW_M go together)
        val dashPace = 1f / SceneMath.Z0                    // ds per metre at s = 1 (s = Z0 / z)
        val dotPace = 2f / SceneMath.ROWS / SceneMath.ROW_M // d(t²) per metre at t = 1
        assertEquals(dotPace, dashPace, dotPace * 0.1f)
        // the loop's end meets its start: no jump in the dashes, the dots or the trails
        for (k in 0 until 5) { SceneMath.dash(k, 0f, a); SceneMath.dash(k, SceneMath.LOOP_M, b); assertEquals(a[0], b[0], 1e-3f) }
        assertEquals(SceneMath.rowPhase(0f), SceneMath.rowPhase(SceneMath.LOOP_M), 1e-4f)
        for (i in 0 until SceneMath.TRAILS) {
            SceneMath.trail(i, 0f, 0.5f, a); SceneMath.trail(i, SceneMath.LOOP_M - 1e-3f, 0.5f, b)
            assertEquals("trail $i", a[0], b[0], 2e-3f)
        }
    }

    @Test fun whatStandsBesideTheRoadComesNearerAndLightsTheCarAsItPasses() {
        for (every in listOf(SceneMath.POST_M, SceneMath.REFLECTOR_M)) {
            assertEquals("the loop closes", 0f, SceneMath.LOOP_M % every, 0f)
            assertTrue(SceneMath.standing(1, every, 0f) < SceneMath.standing(0, every, 0f))
            assertTrue("comes on", SceneMath.standing(2, every, 5f) > SceneMath.standing(2, every, 4f))
            assertEquals("one goes, the next is in its place", SceneMath.standing(1, every, every - 1e-3f), SceneMath.standing(0, every, 0f), 1e-3f)
        }
        val pass = (0 until 480).map { SceneMath.lampPass(it / 10f) }
        assertTrue(pass.all { it in 0f..1f } && pass.max() > 0.98f && pass.min() < 0.02f)
        // brightest when a post stands on the car's row
        val at = pass.indexOf(pass.max()) / 10f
        val row = (SceneMath.CONTACT - SceneMath.HORIZON) / (1f - SceneMath.HORIZON)
        assertTrue((0..3).any { kotlin.math.abs(SceneMath.standing(it, SceneMath.POST_M, at) - row) < 0.02f })
    }

    @Test fun aRoadWithNoRoomOrNoCarIsNoRoad() {
        for ((w, h, car) in listOf(Triple(0f, 0f, 100f), Triple(700f, 0f, 100f), Triple(0f, 260f, 100f), Triple(700f, 260f, 0f), Triple(700f, 0.0001f, 5f))) {
            val road = Road().apply { set(w, h, car) }
            assertFalse("$w×$h car $car", road.ok)
            assertEquals(0f, road.half(0.5f, SceneMath.EDGE_M), 0f)
            assertFalse(road.s(h * 0.5f).isNaN() || road.y(0.5f).isNaN() || road.x(0.5f, 1f, w / 2f).isNaN())
        }
        assertEquals(0f, SceneMath.frameWidth(0f, 0f, 1f, 0.46f, 1f), 0f)
        assertTrue(road(700f, 260f).ok)
    }

    @Test fun theDotsFillTheArraysTheyAreGivenAndNoMore() {
        val out = Array(SceneMath.BUCKETS) { FloatArray(SceneMath.CAPACITY) }
        val keep = out.map { it }
        val n = IntArray(SceneMath.BUCKETS)
        SceneMath.dots(2400f, 600f, 0.2f, road(2400f, 600f), 1200f, out, n) // a wide one
        for (b in 0 until SceneMath.BUCKETS) {
            assertSame("the caller's own array", keep[b], out[b])
            assertTrue(n[b] <= SceneMath.CAPACITY && n[b] % 2 == 0)
        }
        assertTrue("within the spec's budget of points", n.sum() / 2 <= (SceneMath.ROWS + 1) * SceneMath.MAX_PER_ROW)
        // the same input, the same dots (nothing left over from a previous call)
        val again = IntArray(SceneMath.BUCKETS)
        SceneMath.dots(2400f, 600f, 0.2f, road(2400f, 600f), 1200f, out, again)
        assertEquals(n.toList(), again.toList())
    }

    @Test fun theDotsComeTowardsTheViewerWithTheRoad() {
        assertTrue(SceneMath.floorY(260f, (3 + 0.6f) / SceneMath.ROWS) > SceneMath.floorY(260f, (3 + 0.2f) / SceneMath.ROWS))
        assertEquals(0.25f, SceneMath.rowPhase(SceneMath.ROW_M * 7.25f), 1e-4f)
        var m = 0f
        repeat(10_000) { m = SceneMath.metresAfter(m, 187f, 1f / 30f); assertTrue(SceneMath.rowPhase(m) in 0f..0.99999f) }
    }

    @Test fun noTrailsBelow25AllOfThemAt100() {
        assertEquals(0f, SceneMath.trailAmount(0, 0f, 0f), 0f)
        assertEquals("a crawl, even pulling", 0f, SceneMath.trailAmount(24, 8f, 0f), 0f)
        assertEquals(0, SceneMath.trailCount(SceneMath.trailAmount(10, 0f, 0f)))
        assertTrue(SceneMath.trailCount(SceneMath.trailAmount(25, 0f, 0f)) in 1..8)
        assertEquals(1f, SceneMath.trailAmount(100, 0f, 0f), 0f)
        assertEquals(SceneMath.TRAILS, SceneMath.trailCount(SceneMath.trailAmount(130, 0f, 0f)))
        var last = 0f
        for (v in 25..120) { val a = SceneMath.trailAmount(v, 0f, 0f); assertTrue(a >= last); last = a }
        assertTrue("pulling adds", SceneMath.trailAmount(40, 8f, 0f) > SceneMath.trailAmount(40, 0f, 0f))
        assertEquals("white one in seven", (0 until SceneMath.TRAILS).count { it % 7 == 3 }, (0 until SceneMath.TRAILS).count { SceneMath.trailHue(it) == 3 })
    }

    @Test fun theTrailsLieOnTheRoadAndRunTowardsTheViewer() {
        val a = FloatArray(3); val b = FloatArray(3)
        assertTrue("both sides", SceneMath.trailX.any { it < -2f } && SceneMath.trailX.any { it > 2f })
        assertTrue("some far out on the floor", SceneMath.trailX.any { kotlin.math.abs(it) > 6f })
        for (i in 0 until SceneMath.TRAILS) {
            SceneMath.trail(i, 200f, 0.3f, a)
            assertTrue("$i: head nearer than its tail", a[0] > a[1])
            assertTrue("$i: past the horizon, at most under the bottom edge", a[1] > 0f && a[0] <= SceneMath.Z0 / SceneMath.TRAIL_NEAR_M + 1e-4f)
            SceneMath.trail(i, 200f, 1f, b)
            assertEquals("$i: the same head", a[0], b[0], 1e-6f)
            assertTrue("$i: longer at speed", b[1] < a[1])
            SceneMath.trail(i, 200.5f, 1f, b)
            // half a metre on: nearer, unless it went round to the start again
            assertTrue("$i: comes on", b[0] > a[0] || b[0] <= SceneMath.Z0 / (SceneMath.TRAIL_FAR_M - 1f))
            assertTrue("$i: fades in", a[2] in 0f..1f)
        }
        // never a bare side: over a whole loop at full speed, at least three on each side lie where they are seen on a
        // card (beside the car: |x|·s past the car's half, 0.9 m at its depth; inside the card's half-width, ~1.9 m·s)
        var m = 0f
        while (m < SceneMath.LOOP_M) {
            val seen = IntArray(2)
            for (i in 0 until SceneMath.TRAILS) {
                SceneMath.trail(i, m, 1f, a)
                val x = kotlin.math.abs(SceneMath.trailX[i])
                if (x * minOf(a[0], 1f) > 0.79f && x * a[1] < 1.9f) seen[if (SceneMath.trailX[i] < 0f) 0 else 1]++
            }
            assertTrue("at $m: ${seen[0]} left, ${seen[1]} right", seen[0] >= 3 && seen[1] >= 3)
            m += 1.5f
        }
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
        assertEquals(SceneMath.SIDE_LIGHTS, SceneMath.tailIntensity(0, 0f), 0f)
        assertEquals("driving is no braking", SceneMath.SIDE_LIGHTS, SceneMath.tailIntensity(60, 0f), 0f)
        assertTrue("side lights far under the brake lights", SceneMath.SIDE_LIGHTS < 0.5f)
        assertEquals(1f, SceneMath.tailIntensity(60, -5f), 0f)
        assertEquals("standing, a decay of the estimate is no braking", SceneMath.SIDE_LIGHTS, SceneMath.tailIntensity(0, -5f), 0f)
    }

    @Test fun everyModelHasItsLampsWhereACarsTailIs() {
        for (d in bodyDirs()) {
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
        assertEquals(SceneStyle.ROAD, SceneStyle.resolve(SceneStyle.of("road"), dark = false))
        assertEquals(listOf(SceneStyle.NIGHT, SceneStyle.ROAD), SceneStyle.entries.filter { it.dark })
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

    @Test fun aWeakUnitGetsThePlainSceneAndItMoves() {
        assertTrue(SceneMath.plain(Tier.LOW))
        assertFalse(SceneMath.plain(Tier.MID))
        assertFalse(SceneMath.plain(Tier.HIGH))
        assertEquals("a weak one: 15, and never none", 15f, SceneMath.hz(Tier.LOW, 20f), 0f)
        assertEquals("a strong one: 60", 60f, SceneMath.hz(Tier.HIGH, 1000f), 0f)
        assertEquals("the rest: 30", 30f, SceneMath.hz(Tier.MID, 1000f), 0f)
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
