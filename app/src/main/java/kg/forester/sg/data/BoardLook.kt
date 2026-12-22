package kg.forester.sg.data

/**
 * How the cards with one number are drawn on a widget screen (see ui/TileLooks.kt). The ids are kept in the settings and
 * travel in presets: never change or reuse one. [CLASSIC] is the app's own card in the theme's colours, as it always was.
 */
enum class TileStyle(val id: String, val title: String, val about: String) {
    CLASSIC("", "Обычный", "Карточки в цветах темы приложения"),
    NEON("neon", "Неон", "Розовые сегменты со шкалой, мин и макс под ней"),
    ICE("ice", "Лёд", "Голубые сегменты со шкалой, мин и макс под ней"),
    RED("red", "Красный неон", "Светящиеся красные рамки, крупное число"),
    LED("led", "Синий LED", "Плотная сетка, полоска уровня сбоку"),
    COCKPIT("cockpit", "Кокпит", "Скошенные плитки с градиентной полосой"),
    NIGHT("night", "Ночь", "Тёмные карточки с графиком последних двух минут и отметкой «Норма»");

    companion object {
        fun byId(id: String?): TileStyle = entries.firstOrNull { it.id.isNotEmpty() && it.id == id } ?: CLASSIC
    }
}

/** The backgrounds drawn by the app itself (ui/Wallpapers.kt): no pictures of anyone's, nothing to download. Ids are kept. */
enum class BuiltInBg(val id: String, val title: String) {
    RED_LINES("redlines", "Красные линии"),
    WAVE("wave", "Неоновая волна"),
    HUD("hud", "HUD-сетка"),
    CARBON("carbon", "Карбон"),
    PETALS("petals", "Лепестки"),
    NIGHT_ROAD("nightroad", "Ночная трасса");

    companion object {
        fun byId(id: String?): BuiltInBg? = entries.firstOrNull { it.id == id }
    }
}

/**
 * The look of one widget screen: how its number cards are drawn and what lies behind them. Kept per screen under
 * [key] and in a preset's extras as «look». "" (see [format]) is the app as it was: the theme's cards on the theme's background.
 */
data class BoardLook(
    val tile: TileStyle = TileStyle.CLASSIC,
    /** "" none, "b:<id>" a [BuiltInBg], "f:<file>" a picture kept on this unit, [OWN_ELSEWHERE] one the sender kept. */
    val bg: String = "",
    /** The picture cut to fill the screen (true) or whole, with the theme's colour round it. */
    val fill: Boolean = true,
    /** How much darker the background is drawn, %: the cards over it must stay readable. */
    val dim: Int = DIM_DEFAULT,
    /** Softening of the background, 0…100. Not on a weak unit. */
    val blur: Int = 0,
    /** How solid the cards are over a background, %: 100 hides it under them, less lets it show through. */
    val opacity: Int = 100,
    /** The trip's lowest, average and highest under the number, where the card has room. */
    val stats: Boolean = true,
) {
    val isDefault: Boolean get() = this == BoardLook()
    val builtIn: BuiltInBg? get() = if (bg.startsWith(BUILT_IN)) BuiltInBg.byId(bg.removePrefix(BUILT_IN)) else null
    val file: String? get() = bg.takeIf { it.startsWith(FILE) }?.removePrefix(FILE)
    /** Something is drawn behind the cards. */
    val hasBg: Boolean get() = builtIn != null || file != null
    /** The cards' fill as a share of what it would be: only over a background. */
    val cardAlpha: Float get() = if (hasBg) opacity / 100f else 1f

    /** Short text for the settings and a preset; "" for the default, so a screen nobody touched keeps an empty value. */
    fun format(): String = if (isDefault) "" else listOf(
        "v=1", "t=${tile.id}", "bg=$bg", "fit=${if (fill) "c" else "w"}", "dim=$dim", "blur=$blur", "op=$opacity", "mm=${if (stats) 1 else 0}",
    ).joinToString(";")

    /** As it goes into a code or QR: a picture of this unit stays here, the code only says there was one. */
    fun portable(): BoardLook = if (file != null) copy(bg = OWN_ELSEWHERE) else this

    /** As it is taken from someone else's preset: a file name of another unit means nothing here. */
    fun fromOutside(): BoardLook = if (bg.startsWith(FILE)) copy(bg = OWN_ELSEWHERE) else this

    /** The picture is the sender's and didn't come with the code. */
    val pictureLeftBehind: Boolean get() = bg == OWN_ELSEWHERE

    companion object {
        const val BUILT_IN = "b:"
        const val FILE = "f:"
        const val OWN_ELSEWHERE = "u"
        const val DIM_DEFAULT = 35
        const val DIM_MAX = 80
        const val OPACITY_MIN = 40

        /** The settings key of [board]'s look. */
        fun key(board: String) = "look.$board"

        /** A stored file name: letters, digits, dot, dash and underscore, so it can never point out of the folder. */
        private val SAFE_FILE = Regex("[A-Za-z0-9_-]{1,64}\\.(webp|jpg|png)")

        /**
         * Read leniently: an unknown style is the usual card, an unknown background none, numbers kept in range, keys that
         * a later version adds ignored. Never throws.
         */
        fun parse(s: String?): BoardLook {
            if (s.isNullOrBlank()) return BoardLook()
            val m = HashMap<String, String>()
            s.split(';').forEach { part ->
                val i = part.indexOf('=')
                if (i > 0) m[part.substring(0, i).trim()] = part.substring(i + 1).trim()
            }
            val bg = m["bg"].orEmpty().let { b ->
                when {
                    b.startsWith(BUILT_IN) -> if (BuiltInBg.byId(b.removePrefix(BUILT_IN)) != null) b else ""
                    b.startsWith(FILE) -> if (SAFE_FILE.matches(b.removePrefix(FILE))) b else ""
                    b == OWN_ELSEWHERE -> b
                    else -> ""
                }
            }
            fun int(k: String, def: Int, lo: Int, hi: Int) = m[k]?.toIntOrNull()?.coerceIn(lo, hi) ?: def
            return BoardLook(
                tile = TileStyle.byId(m["t"]),
                bg = bg,
                fill = m["fit"] != "w",
                dim = int("dim", DIM_DEFAULT, 0, DIM_MAX),
                blur = int("blur", 0, 0, 100),
                opacity = int("op", 100, OPACITY_MIN, 100),
                stats = m["mm"] != "0",
            )
        }
    }
}

/** The screens whose cards and background follow a [BoardLook]: the three of widgets (Расход and АКПП have panels of their own). */
val LOOK_BOARDS = listOf("homeTiles", "myTiles", "driveTiles")

/** The preset extra that carries a [BoardLook]. Present means «put this look on», missing «leave the look as it is». */
const val LOOK_EXTRA = "look"
