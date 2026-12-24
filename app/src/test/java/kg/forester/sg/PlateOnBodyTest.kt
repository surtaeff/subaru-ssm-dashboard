package kg.forester.sg

import kg.forester.sg.data.PlateLevels
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** The number plate on the 3D car: where it sits on the SH (testers: «номер поднять»), and the copy of it that is drawn. */
class PlateOnBodyTest {
    private val packs = File("../packs-src")

    /** The rear plate's corners in the frame seen from straight behind (TL TR BR BL, 0..1 of the frame). */
    private fun rear(body: String): List<Pair<Double, Double>> {
        val drive = JSONObject(File(packs, "$body/meta.json").readText()).getInt("driveFrame")
        val quad = JSONArray(File(packs, "$body/plates.json").readText()).getJSONObject(drive).getJSONArray("rear")
        return (0 until quad.length()).map { quad.getJSONArray(it).getDouble(0) to quad.getJSONArray(it).getDouble(1) }
    }

    @Test fun theShPlateIsInTheHatchsRecessUnderTheEmblem() {
        for (body in listOf("car_sh", "car_shna")) {
            val q = rear(body)
            // it lay at 0.681 to 0.737, over the joint of the hatch and the bumper; the emblem ends at about 0.57
            assertTrue("$body top ${q[0].second}", q[0].second in 0.575..0.60)
            assertTrue("$body foot ${q[3].second}", q[3].second < 0.66)
            assertEquals("$body is in the middle", 0.5, (q[0].first + q[1].first) / 2, 0.005)
        }
        // as on the Foresters around it
        for (body in listOf("car_sgna", "car_sk")) assertTrue(body, abs(rear(body)[0].second - rear("car_sh")[0].second) < 0.03)
    }

    @Test fun theShPlateIsShownWhereverTheHatchFacesTheCamera() {
        for (body in listOf("car_sh", "car_shna")) {
            val frames = JSONArray(File(packs, "$body/plates.json").readText())
            assertEquals(72, frames.length())
            assertEquals(body, (30..56).toList(), (0 until 72).filter { frames.getJSONObject(it).has("rear") })
        }
    }

    // ---- the copies of the plate ----

    private fun quad(w: Float, h: Float, lean: Float = 0f) = floatArrayOf(10f, 20f + lean, 10f + w, 20f, 10f + w, 20f + h, 10f, 20f + h + lean)

    @Test fun theCopiesGoDownByAStepOfTheRootOfTwo() {
        val sizes = PlateLevels.sizes(1040, 226)
        assertEquals(1040 to 226, sizes.first())
        assertEquals(520 to 113, sizes[2])
        for (i in 1 until sizes.size) assertEquals(1.414f, sizes[i - 1].first.toFloat() / sizes[i].first, 0.02f)
        assertTrue(sizes.last().first >= PlateLevels.MIN_W && sizes.last().second >= PlateLevels.MIN_H)
        assertTrue("down to the plate of a small card", sizes.last().first < 60)
        // a very wide or very small picture still has its first copy
        assertEquals(listOf(30 to 5), PlateLevels.sizes(30, 5))
    }

    @Test fun theCopyIsWithinAFifthOfTheSizeItIsDrawnAt() {
        val widths = PlateLevels.sizes(1040, 226).map { it.first }.toIntArray()
        for (w in listOf(60f, 80f, 100f, 115f, 140f, 200f, 400f, 900f)) {
            val got = widths[PlateLevels.pick(widths, 226, quad(w, w * 226f / 1040f))]
            assertTrue("$w px gets $got", got / w in 0.83f..1.2f)
        }
        // larger than the picture: the picture itself; next to nothing: the smallest, and no crash
        assertEquals(0, PlateLevels.pick(widths, 226, quad(3000f, 650f)))
        assertEquals(widths.size - 1, PlateLevels.pick(widths, 226, quad(0f, 0f)))
    }

    @Test fun aTurnedPlateIsMeasuredByBothSides() {
        val widths = PlateLevels.sizes(1040, 226).map { it.first }.toIntArray()
        val straight = PlateLevels.pick(widths, 226, quad(200f, 43f))
        val turned = PlateLevels.pick(widths, 226, quad(100f, 43f))
        assertTrue("smaller than the straight one, larger than its width alone asks for", turned in straight..PlateLevels.pick(widths, 226, quad(100f, 21.7f)))
        assertTrue(turned > straight)
    }

    @Test fun theCarDrawsTheCopiesNotTheBigPicture() {
        val viewer = File("src/main/java/kg/forester/sg/ui/CarViewer.kt").readText()
        assertTrue("Plate.levels.collectAsState()" in viewer)
        assertTrue("levels.of(plateDst)" in viewer)
    }
}
