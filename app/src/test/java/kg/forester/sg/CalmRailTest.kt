package kg.forester.sg

import androidx.compose.ui.unit.dp
import kg.forester.sg.ui.Ui
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The review of wip/d2-theme: the calm menu that scrolls ends across an icon, never across a name (01-home-graphite.png had
 * «АКПП» cut in two under the divider).
 */
class CalmRailTest {
    @Test fun aListThatFitsKeepsItsItems() {
        assertEquals(70f, Ui.railPeekHeight(600.dp, 7, 70.dp, 3.dp).value, 0f)
    }

    @Test fun aListThatScrollsShowsTheNextIconOnly() {
        // the rooms of a 10" 1280×720 and a 7" 1024×600 rail, and a few more, with 8 to 12 items
        for (room in listOf(420, 470, 538, 560, 600, 640)) for (n in 8..12) for (natural in listOf(64, 70, 76)) {
            if (n * (natural + 3) <= room) continue // all fit: nothing scrolls
            val h = Ui.railPeekHeight(room.dp, n, natural.dp, 3.dp)
            assertTrue("never shorter", h.value >= natural - 0.01f)
            assertTrue("at most a sixth taller: $room/$n/$natural → $h", h.value <= natural * 1.17f + 3f)
            val slot = h.value + 3f
            val shown = room / slot - kotlin.math.floor(room / slot)
            // what shows of the item cut at the bottom: its top 45 %, the pill and the icon in it, not the name below
            assertEquals("$room/$n/$natural", Ui.RAIL_PEEK, shown, 0.01f)
        }
    }
}
