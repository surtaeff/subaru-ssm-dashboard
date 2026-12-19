package kg.forester.sg.addons

/** A board's cards as the driver sees them now (after the screen's factory picks): title, then (card id, on). */
class BoardCards(val title: String, val cards: List<Pair<String, Boolean>>)

/** What switching add-ons off takes away, for the confirmation. Nothing of it is deleted. */
class DisableImpact(
    val addons: List<Addon>,
    /** Screen titles gone from the menu. */
    val screens: List<String>,
    /** Board title → card titles hidden on it. */
    val widgets: List<Pair<String, List<String>>>,
    val settings: List<String>,
    val stops: List<String>,
    val warnings: List<String>,
) {
    /** The confirmation's lines, in Russian (the UI passes each through tr()). */
    fun lines(): List<String> = buildList {
        if (screens.isNotEmpty()) add("Пропадёт из меню: " + screens.joinToString(", ") + ".")
        if (widgets.isNotEmpty()) add("Скроются виджеты: " + widgets.joinToString("; ") { (b, w) -> "$b — " + w.joinToString(", ") } + ".")
        if (settings.isNotEmpty()) add("Скроются настройки: " + settings.joinToString(", ") + ".")
        if (stops.isNotEmpty()) add("Перестанет работать: " + stops.joinToString(", ") + ".")
        addAll(warnings)
    }

    companion object {
        const val NOTHING_DELETED = "Ничего не удаляется: настройки, виджеты на экранах и пресеты останутся и вернутся на свои места, когда вы снова включите дополнение."

        /**
         * What [off] takes away. [menu] is the screens in the menu now (Screen names), [screenTitle] and [cardTitle] give
         * what the driver reads.
         */
        fun of(
            reg: AddonRegistry, off: Set<String>, boards: List<BoardCards>, menu: Set<String>,
            screenTitle: (String) -> String, cardTitle: (String) -> String,
        ): DisableImpact {
            val addons = reg.all.filter { it.id in off }
            val screens = addons.flatMap { it.screens }.filter { it in menu }.map(screenTitle)
            val widgets = boards.mapNotNull { b ->
                val hit = b.cards.filter { (id, on) -> on && reg.ownerOfCard(id) in off }.map { cardTitle(it.first) }.distinct()
                if (hit.isEmpty()) null else b.title to hit
            }
            return DisableImpact(
                addons, screens, widgets,
                addons.flatMap { it.settings }.distinct(), addons.flatMap { it.stops }.distinct(), addons.mapNotNull { it.warning },
            )
        }
    }
}
