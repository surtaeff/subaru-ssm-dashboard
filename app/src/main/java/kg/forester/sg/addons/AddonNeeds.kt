package kg.forester.sg.addons

/** The add-ons a layout's cards belong to (spec 11): a preset with «gmeter» needs «motion», with «player» «media». */
object AddonNeeds {
    fun of(reg: AddonRegistry, cards: Collection<String>): Set<String> =
        reg.ids.filter { id -> cards.any { reg.ownerOfCard(it) == id } }.toCollection(LinkedHashSet())

    /** Of those, the ones off now: what the preset window asks to switch on. */
    fun missing(reg: AddonRegistry, cards: Collection<String>, on: Set<String>): Set<String> = of(reg, cards) - on

    /** «Медиа (Плеер), Карты (Карта с маршрутом)»: each add-on off with the cards of the preset it holds. */
    fun describe(reg: AddonRegistry, cards: Collection<String>, off: Set<String>, cardTitle: (String) -> String): List<Pair<String, List<String>>> =
        reg.all.filter { it.id in off }.map { a -> a.title to cards.filter { reg.ownerOfCard(it) == a.id }.distinct().map(cardTitle) }
}
