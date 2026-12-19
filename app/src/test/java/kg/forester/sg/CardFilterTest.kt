package kg.forester.sg

import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.addons.BoardCards
import kg.forester.sg.addons.CardOwners
import kg.forester.sg.addons.DisableImpact
import kg.forester.sg.data.FreeRect
import kg.forester.sg.data.TileCfg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CardFilterTest {
    private val reg = AddonCatalog.registry
    private fun allowed(on: Set<String>): (String) -> Boolean = { CardOwners.allowed(reg, on, it) }

    private val tiles = listOf(
        TileCfg("rpm", true, 2), TileCfg("player", true, 4, "glass"), TileCfg("box_A0", true, 2), TileCfg("outw_3", true, 1),
        TileCfg("gmeter", false, 2), TileCfg("warp", true, 1), TileCfg("car3d", true, 5, "", FreeRect(0f, 0f, 1f, 0.5f)),
        TileCfg("boxer", true, 1),
    )

    @Test fun hidesExactlyItsIdsAndPrefixes() {
        val shown = CardOwners.hide(tiles, allowed(setOf("motion")))
        assertEquals(
            listOf("rpm" to true, "player" to false, "box_A0" to false, "outw_3" to false, "gmeter" to false, "warp" to true, "car3d" to false, "boxer" to true),
            shown.map { it.id to it.on },
        )
        // span, style and place stay: only on goes
        assertEquals(tiles.map { Triple(it.span, it.style, it.free) }, shown.map { Triple(it.span, it.style, it.free) })
    }

    @Test fun everythingOnShowsAsSaved() = assertEquals(tiles, CardOwners.hide(tiles, allowed(reg.ids.toSet())))

    @Test fun theListGivenIsNotChanged() {
        val copy = tiles.toList()
        CardOwners.hide(tiles, allowed(emptySet()))
        assertEquals(copy, tiles)
    }

    @Test fun ghostsAreTheHiddenOnes() =
        assertEquals(listOf("player", "box_A0", "outw_3", "car3d"), CardOwners.hidden(tiles, allowed(setOf("motion"))).map { it.id })

    @Test fun impactListsScreensWidgetsSettingsAndStops() {
        val boards = listOf(
            BoardCards("Главная", listOf("player" to true, "rpm" to true, "navmap" to false)),
            BoardCards("Мой экран", listOf("player" to true)),
            BoardCards("Динамика", listOf("rpm" to true)),
        )
        val i = DisableImpact.of(reg, setOf("media"), boards, setOf("Home", "Media"), { if (it == "Media") "Медиа" else it }, { if (it == "player") "Плеер" else it })
        assertEquals(listOf("Медиа"), i.screens)
        assertEquals(listOf("Главная" to listOf("Плеер"), "Мой экран" to listOf("Плеер")), i.widgets)
        val text = i.lines()
        assertEquals("Пропадёт из меню: Медиа.", text[0])
        assertEquals("Скроются виджеты: Главная — Плеер; Мой экран — Плеер.", text[1])
        assertTrue(text.any { it.startsWith("Перестанет работать: мини-плеер") })
    }

    @Test fun sensorBoxWarnsAboutItsOutputs() {
        val i = DisableImpact.of(reg, setOf("sensorbox"), emptyList(), emptySet(), { it }, { it })
        // was «Выходы платы перейдут в своё аварийное состояние»: since a5cd338 the session switches them off and
        // disarms the failsafe when the add-on goes off (a fan's «если связи нет: включить» ran it for good)
        assertTrue(i.lines().last().startsWith("Выходы платы выключатся"))
        assertTrue(i.screens.isEmpty() && i.widgets.isEmpty())
    }

    @Test fun aScreenNotInTheMenuIsNotListed() {
        val i = DisableImpact.of(reg, setOf("video"), emptyList(), setOf("Home"), { it }, { it })
        assertTrue(i.screens.isEmpty())
    }
}
