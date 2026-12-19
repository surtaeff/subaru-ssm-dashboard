package kg.forester.sg

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A swipe turns every body by the same angle: the same number of frames a turn and the rear view at the same frame,
 * so one finger movement shows each car from the same side (a Legacy BM shot looked turned further than the rest;
 * its frames, meta and silhouettes are the others', the shot had caught it mid-turn or after another swipe).
 */
class CarTurnStepTest {
    @Test fun everyBodyHasTheSameTurnAndRearView() {
        val assets = listOf("app/src/main/assets", "src/main/assets").map(::File).first { it.isDirectory }
        val packs = File(assets, "../../../../packs-src")
        val dirs = (assets.listFiles()!! + (packs.listFiles() ?: emptyArray()))
            .filter { it.isDirectory && (it.name == "car" || it.name.startsWith("car_")) && File(it, "meta.json").isFile }
        assertTrue(dirs.size >= 17)
        assertTrue(dirs.any { it.name == "car_bm" })
        for (d in dirs) {
            val names = d.list()!!
            assertEquals(d.name, 72, names.count { it.startsWith("car_") && it.endsWith(".webp") })
            // the frames run one way round in all: numbered 000…071 with no gap
            for (i in 0 until 72) assertTrue("${d.name} $i", "car_%03d.webp".format(i) in names)
            assertEquals(d.name, 43, JSONObject(File(d, "meta.json").readText()).getInt("driveFrame"))
        }
    }
}
