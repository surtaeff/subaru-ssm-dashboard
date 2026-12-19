package kg.forester.sg.data

import org.json.JSONObject

/**
 * A theme the driver made in «Конструктор темы» (specs/design-v2.md B1): one of the built-in looks ([base], a ui.Palette id)
 * with what was changed on it. Not a second theme system: it turns into a Palette (ui/ThemeBuild.kt) and the screens'
 * looks it carries are the very [BoardLook]s of «Оформление». What is null or -1 here is the base's own.
 *
 * Colours are 0xRRGGBB. The rail's place, the text size and the tier are the unit's, not the theme's: they depend on the
 * screen and on which side the driver sits, so a theme from another car doesn't move them.
 */
data class ThemeSpec(
    val id: String,
    val name: String,
    val base: String,
    /** The one colour picked: null = the base's own, or the hue chosen in «Цвет интерфейса». */
    val accent: Int? = null,
    val bg: Int? = null,
    val surface: Int? = null,
    val text: Int? = null,
    val sub: Int? = null,
    val border: Int? = null,
    /** The menu's own bar behind the rail; null = none, as the base has it. */
    val railColor: Int? = null,
    /** Peaks and timers, where the base sets them apart from the accent. */
    val highlight: Int? = null,
    /** Board cards' corner in dp, 0..[CORNER_MAX]; -1 = the base's. */
    val corner: Int = -1,
    /** The racing chamfer; null = the base's. */
    val chamfer: Boolean? = null,
    val borders: Borders = Borders.BASE,
    /** Soft light behind the selected item: -1 the base's, 0 off, 1 on (never on a weak unit). */
    val glow: Int = -1,
    /** -1 thinner, 0 as the base, 1 bolder. */
    val weight: Int = 0,
    /** Panel titles in capitals; null = the base's. */
    val caps: Boolean? = null,
    /** The face: "" the base's, [FONTS] otherwise. */
    val font: String = "",
    val rail: RailSpec = RailSpec(),
    val header: HeaderSpec = HeaderSpec(),
    /** The screens' looks (Главная, Мой экран, Динамика) the theme puts on when applied; empty = it leaves them. */
    val looks: Map<String, BoardLook> = emptyMap(),
) {
    enum class Borders(val id: String) { BASE(""), NONE("none"), HAIRLINE("hair"), ACCENT("accent") }

    /**
     * The side menu as the theme draws it. [labels]: the screens' names under the icons (off: a narrow rail of icons, the
     * boards get the width). [style]: as the base has it, a tonal pill behind the selected icon, or each item on a plate.
     * [width]: as wide as the names need, narrower (the boards get the room) or wider (the names larger, easier to hit).
     */
    data class RailSpec(val labels: Boolean = true, val style: RailStyle = RailStyle.BASE, val width: RailWidth = RailWidth.BASE)

    enum class RailStyle(val id: String) { BASE(""), PILL("pill"), PLATES("plates"), FRAME("frame") }

    /** The rail's width against the one the names need: the factor the menu's width is multiplied by. */
    enum class RailWidth(val id: String, val scale: Float) { BASE("", 1f), COMPACT("compact", 0.85f), WIDE("wide", 1.2f) }

    /**
     * The header: [compact] without the line under the car's name; [values] the readings in it; [hidden] not on the screens
     * with gauges (Главная, Мой экран, Динамика), which get its height, the clock going to the top of the menu.
     */
    data class HeaderSpec(val compact: Boolean = false, val values: Boolean = true, val hidden: Boolean = false)

    /** The theme as text (JSON): what the settings keep and a code carries. Keys short, defaults left out. */
    fun format(): String = toJson().toString()

    fun toJson(): JSONObject = JSONObject().apply {
        put("v", VERSION)
        put("id", id)
        put("n", name)
        put("b", base)
        fun hex(k: String, v: Int?) { if (v != null) put(k, "%06X".format(v and 0xFFFFFF)) }
        hex("a", accent); hex("bg", bg); hex("sf", surface); hex("tx", text); hex("sb", sub); hex("br", border)
        hex("rc", railColor); hex("hl", highlight)
        if (corner >= 0) put("c", corner)
        chamfer?.let { put("ch", it) }
        if (borders != Borders.BASE) put("bd", borders.id)
        if (glow >= 0) put("g", glow)
        if (weight != 0) put("w", weight)
        caps?.let { put("up", it) }
        if (font.isNotEmpty()) put("f", font)
        if (rail != RailSpec()) put("rail", JSONObject().apply {
            put("lb", rail.labels); if (rail.style != RailStyle.BASE) put("st", rail.style.id)
            if (rail.width != RailWidth.BASE) put("wd", rail.width.id)
        })
        if (header != HeaderSpec()) put("hd", JSONObject().apply {
            put("cp", header.compact); put("vl", header.values); if (header.hidden) put("hb", true)
        })
        if (looks.isNotEmpty()) put("looks", JSONObject().apply { looks.forEach { (k, l) -> put(k, l.format()) } })
    }

    /** As another unit can take it: a picture of this one stays here, the theme only says there was one. */
    fun portable(): ThemeSpec = copy(looks = looks.mapValues { it.value.portable() })

    /** Taken from outside: a picture it names is no file of this unit. */
    fun fromOutside(): ThemeSpec = copy(looks = looks.mapValues { it.value.fromOutside() })

    /** Pictures of this unit the theme's looks use. */
    val files: Set<String> get() = looks.values.mapNotNull { it.file }.toSet()

    companion object {
        const val VERSION = 1
        const val NAME_MAX = 40
        const val CORNER_MAX = 28
        /** The faces a theme may set; "sys" is the system's, over a base that has its own. */
        val FONTS = listOf("sys", "condensed", "exo", "jura")
        const val OWN_PREFIX = "t-"

        /** The built-in bases; an unknown one is «Графит». Kept here so the data side needs no UI to check. */
        val BASES = listOf("graphite", "neon", "light", "studio", "midnight", "nightrace", "mint", "noir", "lagoon", "showroom", "pursuit", "canyon", "rally", "wanted")
        const val DEFAULT_BASE = "graphite"

        private val ID = Regex("t-[0-9a-z]{1,24}")

        fun isOwnId(id: String?): Boolean = id != null && ID.matches(id)

        private val ID_LOCK = Any()
        private var lastStamp = 0L
        private val RANDOM = java.util.Random()
        /** The random part of an id: 4 characters of base 36. */
        private const val SUFFIX_RANGE = 36 * 36 * 36 * 36

        /**
         * A new theme's id: the time in ms, past the last one given in this run (two themes made in one millisecond, or a
         * clock set back, don't share it), and 4 random characters, so a theme made on another unit at the same moment
         * doesn't either. 13 or 14 characters after «t-».
         */
        fun newId(now: Long = System.currentTimeMillis(), random: java.util.Random = RANDOM): String {
            val stamp = synchronized(ID_LOCK) { maxOf(now, lastStamp + 1).also { lastStamp = it } }
            return OWN_PREFIX + stamp.toString(36) + random.nextInt(SUFFIX_RANGE).toString(36).padStart(4, '0')
        }

        /** A new id none of [taken] has. */
        fun freshId(taken: Set<String>, now: Long = System.currentTimeMillis(), random: java.util.Random = RANDOM): String {
            while (true) newId(now, random).let { if (it !in taken) return it }
        }

        /** A name as the theme keeps it: one line, no control characters, [NAME_MAX] at most, never empty. */
        fun cleanName(s: String?): String {
            val t = s.orEmpty().filter { !it.isISOControl() }.trim().replace(Regex("\\s+"), " ").take(NAME_MAX).trim()
            return t.ifEmpty { "Моя тема" }
        }

        /**
         * Back from text. A later version's keys are passed by, a value out of range is held in it, an unknown base is
         * «Графит». Null when it is no theme at all (not JSON, or no id).
         */
        fun parse(s: String?): ThemeSpec? {
            if (s.isNullOrBlank()) return null
            val o = runCatching { JSONObject(s) }.getOrNull() ?: return null
            return fromJson(o)
        }

        fun fromJson(o: JSONObject): ThemeSpec? {
            val id = o.optString("id").takeIf { isOwnId(it) } ?: return null
            fun hex(k: String): Int? = o.optString(k, "").takeIf { it.length == 6 }?.toIntOrNull(16)
            fun int(k: String, def: Int, lo: Int, hi: Int): Int = if (o.has(k)) o.optInt(k, def).coerceIn(lo, hi) else def
            fun bool(k: String): Boolean? = if (o.has(k)) o.optBoolean(k) else null
            val rail = o.optJSONObject("rail")?.let { r ->
                RailSpec(
                    r.optBoolean("lb", true), RailStyle.entries.firstOrNull { it.id == r.optString("st", "") } ?: RailStyle.BASE,
                    RailWidth.entries.firstOrNull { it.id == r.optString("wd", "") } ?: RailWidth.BASE,
                )
            } ?: RailSpec()
            val header = o.optJSONObject("hd")?.let { HeaderSpec(it.optBoolean("cp", false), it.optBoolean("vl", true), it.optBoolean("hb", false)) } ?: HeaderSpec()
            val looks = o.optJSONObject("looks")?.let { l ->
                l.keys().asSequence().filter { it in LOOK_BOARDS }.associateWith { BoardLook.parse(l.optString(it)) }
            } ?: emptyMap()
            return ThemeSpec(
                id = id,
                name = cleanName(o.optString("n")),
                base = o.optString("b").takeIf { it in BASES } ?: DEFAULT_BASE,
                accent = hex("a"), bg = hex("bg"), surface = hex("sf"), text = hex("tx"), sub = hex("sb"), border = hex("br"),
                railColor = hex("rc"), highlight = hex("hl"),
                corner = int("c", -1, -1, CORNER_MAX),
                chamfer = bool("ch"),
                borders = Borders.entries.firstOrNull { it.id == o.optString("bd", "") } ?: Borders.BASE,
                glow = int("g", -1, -1, 1),
                weight = int("w", 0, -1, 1),
                caps = bool("up"),
                font = o.optString("f", "").takeIf { it in FONTS }.orEmpty(),
                rail = rail, header = header, looks = looks,
            )
        }
    }
}
