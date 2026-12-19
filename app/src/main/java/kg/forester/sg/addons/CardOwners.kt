package kg.forester.sg.addons

import kg.forester.sg.data.TileCfg

/**
 * The cards of a switched-off add-on are hidden only where they are drawn: the layout in the settings is never
 * written, so switched on again every card is back in its place, size and look (the way the ROAD card is hidden on a
 * Subaru).
 */
object CardOwners {
    /** Whether [card] may be shown with [on] switched on: a core card always. */
    fun allowed(reg: AddonRegistry, on: Set<String>, card: String): Boolean = reg.ownerOfCard(card)?.let { it in on } ?: true

    /** [tiles] as drawn: an add-on's card switched on in the layout is drawn off. A new list; [tiles] is not changed. */
    fun hide(tiles: List<TileCfg>, allowed: (String) -> Boolean): List<TileCfg> =
        tiles.map { if (it.on && !allowed(it.id)) it.copy(on = false) else it }

    /** The cards of [tiles] switched on in the layout but hidden now: drawn as ghosts while editing. */
    fun hidden(tiles: List<TileCfg>, allowed: (String) -> Boolean): List<TileCfg> = tiles.filter { it.on && !allowed(it.id) }
}

/** The menu's screens of the add-ons that are on: the pure part of availableScreens (test 9). Never writes the menu. */
object AddonScreens {
    fun allowed(reg: AddonRegistry, on: Set<String>, screen: String): Boolean = reg.ownerOfScreen(screen)?.let { it in on } ?: true

    fun filter(reg: AddonRegistry, on: Set<String>, screens: List<String>): List<String> = screens.filter { allowed(reg, on, it) }
}
