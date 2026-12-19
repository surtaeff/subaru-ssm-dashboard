package kg.forester.sg

import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.addons.AddonController
import kg.forester.sg.addons.AddonStore
import kg.forester.sg.addons.CardOwners
import kg.forester.sg.addons.InstallKind
import kg.forester.sg.addons.MemoryAddonPrefs
import kg.forester.sg.data.Board
import kg.forester.sg.data.BoardOps
import kg.forester.sg.data.DriveBoard
import kg.forester.sg.data.FreeRect
import kg.forester.sg.data.FuelBoard
import kg.forester.sg.data.HomeLayout
import kg.forester.sg.data.MyBoard
import kg.forester.sg.data.TcuBoard
import kg.forester.sg.data.TileCfg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 7.6 / test 6: switching an add-on off and on again leaves every layout byte for byte, and editing a board while
 * an add-on is off leaves its cards' entries byte for byte, in the same order among themselves.
 */
class AddonLayoutRoundTripTest {
    private val reg = AddonCatalog.registry
    private val boards: List<Board> = listOf(HomeLayout.board, MyBoard, DriveBoard, TcuBoard, FuelBoard)

    /** Every card of [b] shown, the add-on ones among them; a free place each when [free]. */
    private fun everything(b: Board, free: Boolean): List<TileCfg> = b.defaults.mapIndexed { i, t ->
        t.copy(on = true, free = if (free) FreeRect((i % 5) * 0.2f, (i / 5 % 5) * 0.2f, 0.19f, 0.19f) else null)
    }

    private fun owned(b: Board) = b.defaults.map { it.id }.filter { reg.ownerOfCard(it) != null }

    /** The entries of the saved text that belong to add-ons in [off], in order. */
    private fun entries(text: String, off: Set<String>): List<String> =
        text.removePrefix("!free;").split(';').filter { e -> reg.ownerOfCard(e.substringBefore(':')) in off }

    @Test
    fun theBoardsHoldAddonCards() {
        // the round trip means something only if the boards have cards of add-ons
        assertTrue(owned(MyBoard).isNotEmpty())
        assertTrue(owned(HomeLayout.board).isNotEmpty())
    }

    @Test
    fun offThenOnLeavesTheSettingsByteForByte() {
        val settings = HashMap<String, Any?>()
        boards.forEach { b -> settings[b.key] = b.format(everything(b, false)); settings[b.key + "_free"] = b.format(everything(b, true), true) }
        settings["navOrder"] = "Home,Media,Video,Perf"; settings["navHidden"] = ""; settings["f_video"] = true
        val before = HashMap(settings)
        val prefs = MemoryAddonPrefs()
        val c = AddonController(reg) { 1_000L }
        c.start(AddonStore(prefs, reg), { InstallKind.EXISTING }, { settings["f_$it"] as? Boolean ?: true }, 100)
        reg.ids.forEach { id -> c.set(id, false) }
        // what the screens draw meanwhile: hidden, never written
        boards.forEach { b ->
            val hidden = CardOwners.hide(b.parse(settings[b.key] as String), c::cardAllowed)
            if (owned(b).isNotEmpty()) assertTrue(hidden.any { !it.on })
        }
        reg.ids.forEach { id -> c.set(id, true) }
        assertEquals(before, settings)
        // the board texts read back to themselves: nothing to normalise away on the next save
        boards.forEach { b ->
            assertEquals(settings[b.key], b.format(b.parse(settings[b.key] as String)))
            assertEquals(settings[b.key + "_free"], b.format(b.parse(settings[b.key + "_free"] as String), true))
        }
    }

    @Test
    fun editingWhileOffKeepsTheAddonEntries() {
        val off = reg.ids.toSet()
        val allowed = { card: String -> CardOwners.allowed(reg, emptySet(), card) }
        for (b in boards) for (free in listOf(false, true)) {
            val start = everything(b, free)
            val saved = b.format(start, free)
            var l = b.parse(saved)
            val shown = { t: TileCfg -> t.on && allowed(t.id) }
            val core = l.filter { reg.ownerOfCard(it.id) == null }
            if (core.size < 3) continue
            // the edits a driver can make on what is visible
            l = BoardOps.move(l, core[0].id, +1, shown)
            l = BoardOps.move(l, core[2].id, -1, shown)
            l = BoardOps.resize(l, core[1].id, +1, b.maxSpan)
            l = BoardOps.hide(l, core[2].id)
            l = BoardOps.add(l, core[2].id, free)
            l = BoardOps.hide(l, core.last().id)
            val after = b.format(l, free)
            assertNotEquals("${b.key}: the edits changed something", saved, after)
            assertEquals("${b.key} free=$free", entries(saved, off), entries(after, off))
        }
    }

    @Test
    fun moveNeverSwapsWithAHiddenCard() {
        val b = MyBoard
        val l = everything(b, false)
        val shown = { t: TileCfg -> t.on && CardOwners.allowed(reg, emptySet(), t.id) }
        val ownedAt = l.withIndex().filter { reg.ownerOfCard(it.value.id) != null }.map { it.index to it.value.id }
        assertTrue(ownedAt.isNotEmpty())
        // every visible card one step both ways: the add-on cards stay where they are
        var m = l
        l.filter { shown(it) }.forEach { t -> m = BoardOps.move(BoardOps.move(m, t.id, +1, shown), t.id, -1, shown) }
        ownedAt.forEach { (i, id) -> assertEquals(id, m[i].id) }
    }

    @Test
    fun aMoveSkipsOverAHiddenNeighbour() {
        val l = listOf(TileCfg("rpm", true), TileCfg("player", true), TileCfg("speed", true))
        val shown = { t: TileCfg -> t.on && CardOwners.allowed(reg, emptySet(), t.id) }
        val m = BoardOps.move(l, "rpm", +1, shown)
        assertEquals(listOf("speed", "player", "rpm"), m.map { it.id })
        // with media on, the player is a neighbour like any other
        val all = { t: TileCfg -> t.on && CardOwners.allowed(reg, setOf(AddonCatalog.MEDIA), t.id) }
        assertEquals(listOf("player", "rpm", "speed"), BoardOps.move(l, "rpm", +1, all).map { it.id })
    }
}
