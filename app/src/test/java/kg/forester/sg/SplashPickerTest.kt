package kg.forester.sg

import kg.forester.sg.ui.SplashArt
import kg.forester.sg.ui.SplashPicker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** «Случайная» start-up picture (design spec D): the pick, the pool, and the pictures themselves. */
class SplashPickerTest {
    private val six = SplashArt.ids

    @Test fun thePoolIsTheOwnArtAndTheFiveNewOnes() {
        assertEquals(6, six.size)
        assertEquals(SplashArt.CARPULSE, six.first())
        assertEquals(listOf("sakura_sg", "neon_fuji", "cyber_sakura", "red_moons", "poster_fuji"), SplashArt.owner.map { it.id })
    }

    @Test fun neverTheSameTwiceInARow() {
        val r = Random(20261219)
        var last: String? = null
        repeat(10_000) {
            val p = SplashPicker.next(six, last, r.nextInt())
            assertNotEquals("roll $it", last, p)
            assertTrue(p in six)
            last = p
        }
    }

    @Test fun aPoolOfOneAlwaysGivesItAndAnEmptyOneTheOwnArt() {
        repeat(50) { assertEquals("red_moons", SplashPicker.next(listOf("red_moons"), "red_moons", it)) }
        assertEquals(SplashArt.CARPULSE, SplashPicker.next(emptyList(), null, 7))
        assertEquals(SplashArt.CARPULSE, SplashPicker.next(emptyList(), SplashArt.CARPULSE, 7))
    }

    @Test fun aLastPictureSwitchedOffSinceIsNoHurdle() {
        val pool = listOf("neon_fuji", "poster_fuji")
        val seen = HashSet<String>()
        repeat(200) { seen += SplashPicker.next(pool, "sakura_sg", it) }
        assertEquals(pool.toSet(), seen)
    }

    @Test fun theChoiceIsUniform() {
        val r = Random(7)
        val n = 60_000
        val count = HashMap<String, Int>()
        var last: String? = null
        repeat(n) {
            val p = SplashPicker.next(six, last, r.nextInt())
            count[p] = (count[p] ?: 0) + 1
            last = p
        }
        for (id in six) {
            val share = (count[id] ?: 0).toDouble() / n
            assertEquals("$id: $share", 1.0 / 6, share, 1.0 / 6 * 0.03)
        }
    }

    @Test fun aNegativeRollStillPicksFromThePool() {
        assertTrue(SplashPicker.next(six, null, Int.MIN_VALUE) in six)
        assertTrue(SplashPicker.next(six, null, -1) in six)
    }

    // ---- which pictures are switched on

    @Test fun nothingStoredMeansAllOfThemAndNoOwnPicture() {
        assertEquals(six, SplashArt.enabled("", own = true))
        assertEquals(six, SplashArt.enabled("  ", own = false))
    }

    @Test fun theStoredListKeepsTheOrderAndDropsUnknownIds() {
        assertEquals(listOf("carpulse", "red_moons"), SplashArt.enabled("red_moons,gone_one,carpulse", own = false))
        assertEquals(listOf("red_moons", "own"), SplashArt.enabled("own,red_moons", own = true))
        assertEquals("own picture deleted: out of the pool", listOf("red_moons"), SplashArt.enabled("own,red_moons", own = false))
    }

    @Test fun switchingOffAndOnAndTheLastOneStays() {
        var s = ""
        s = SplashArt.toggled(s, "carpulse", own = false)
        assertEquals(six - "carpulse", SplashArt.enabled(s, false))
        s = SplashArt.toggled(s, "carpulse", own = false)
        assertEquals(six, SplashArt.enabled(s, false))
        // down to one
        for (id in six.drop(1)) s = SplashArt.toggled(s, id, own = false)
        assertEquals(listOf("carpulse"), SplashArt.enabled(s, false))
        s = SplashArt.toggled(s, "carpulse", own = false)
        assertEquals("the last one left stays on", listOf("carpulse"), SplashArt.enabled(s, false))
    }

    @Test fun theOwnPictureJoinsThePool() {
        assertEquals(six + "own", SplashArt.enabled(SplashArt.withOwn(""), own = true))
        assertEquals(listOf("neon_fuji", "own"), SplashArt.enabled(SplashArt.withOwn("neon_fuji"), own = true))
    }

    // ---- the files: one folder, one list, small

    @Test fun thePicturesAreTheListAndSmallWebp() {
        val dir = File("src/main/assets/${SplashArt.FOLDER}")
        val files = dir.listFiles()!!.map { it.name }.sorted()
        assertEquals("the folder holds the list, nothing else", SplashArt.owner.map { "${it.id}.webp" }.sorted(), files)
        for (p in SplashArt.owner) {
            val f = File("src/main/assets/" + SplashArt.path(p.id))
            val head = f.readBytes().copyOfRange(0, 12)
            assertEquals("${p.id} RIFF", "RIFF", String(head, 0, 4))
            assertEquals("${p.id} WEBP", "WEBP", String(head, 8, 4))
            assertTrue("${p.id} ${f.length()} bytes", f.length() in 150_000..320_000)
        }
    }

    @Test fun theFocusRectsLieInsideThePictures() {
        for (p in SplashArt.owner) {
            assertTrue(p.id, p.x0 in 0 until p.x1 && p.x1 <= SplashArt.W)
            assertTrue(p.id, p.y0 in 0 until p.y1 && p.y1 <= SplashArt.H)
        }
    }
}
