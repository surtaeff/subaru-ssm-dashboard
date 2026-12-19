package kg.forester.sg.data

/**
 * The 3D widget's navigation face («Ночная сцена», F2): when a navigator guides, the widget shows a map with the next
 * manoeuvre instead of the car. This is the part that decides when, and what the arrival line says; the drawing is in
 * ui/SceneNav.kt.
 *
 * What the widget can and cannot show: the live window of Yandex Navigator (or any other app) cannot be put inside
 * CarPulse — Android lets only the system (a head unit's own launcher is part of its firmware) embed another app's
 * screen. 2GIS hands its route map out to dashboards (see DgisDashboard), the others only their notification: the arrow,
 * the distance, the street and the arrival. So the face is our own map with their hints, and «Открыть рядом» puts the
 * navigator itself beside CarPulse.
 */
object NavFace {
    /** The face stays this long after guidance ends: a hint missing for a moment is no reason to swap the widget. */
    const val HOLD_MS = 20_000L

    /** «Навигация в виджете»: by itself when a navigator guides, only by the button, or never. */
    enum class Mode(val id: String) {
        AUTO("auto"), BUTTON("button"), NEVER("never");

        companion object {
            fun of(id: String?): Mode = entries.firstOrNull { it.id == id } ?: AUTO
        }
    }

    /**
     * Which face the widget shows, step by step ([update] with each new state, [toggle] on the button). In [Mode.AUTO]
     * guidance brings the map up and it goes back [HOLD_MS] after the last hint; the button overrides that until guidance
     * starts or ends anew. In [Mode.BUTTON] only the button switches; [Mode.NEVER] always shows the car.
     */
    class Machine {
        var showing = false
            private set
        private var lastGuidedMs = Long.MIN_VALUE / 2
        private var wasGuiding = false
        /** The driver's own choice by the button, while it holds: true the map, false the car. */
        private var manual: Boolean? = null

        fun update(nowMs: Long, guiding: Boolean, mode: Mode): Boolean {
            if (guiding) lastGuidedMs = nowMs
            val active = guiding || nowMs - lastGuidedMs < HOLD_MS
            // guidance starting or really over: the button's choice was for the trip before
            if (active != wasGuiding) { if (mode == Mode.AUTO) manual = null; wasGuiding = active }
            showing = when (mode) {
                Mode.NEVER -> false
                Mode.BUTTON -> manual ?: false
                Mode.AUTO -> manual ?: active
            }
            return showing
        }

        fun toggle(nowMs: Long, guiding: Boolean, mode: Mode): Boolean {
            if (mode == Mode.NEVER) return false
            manual = !showing
            return update(nowMs, guiding, mode)
        }
    }

    /** What is left of the route as a navigator writes it: metres, minutes, arrival time «18:54»; each null if not given. */
    data class Eta(val leftM: Double?, val leftMin: Int?, val arrival: String?) {
        val empty get() = leftM == null && leftMin == null && arrival == null
    }

    /** The spaces navigators put between a number and its unit or between thousands: plain, no-break, narrow no-break, thin. */
    internal const val SP = "[\\s\\u00A0\\u202F\\u2009]"
    /** «1 245» (thousands apart, as Yandex writes a long trip), «4,2» / «1.5», «1,245» (English thousands): see [number]. */
    internal const val NUM = "(?<![\\d:.,])((?:\\d{1,3}(?:[ \\u00A0\\u202F\\u2009]\\d{3})+(?:,\\d+)?)|\\d+(?:[.,]\\d+)?)"
    internal const val UNIT = "(км|km|м|m|mi|миль|ft|фут)(?![a-zа-яё])"
    internal val DIST = Regex("$NUM$SP*$UNIT", RegexOption.IGNORE_CASE)
    internal val HOURS = Regex("(\\d+)$SP*(ч|час|часа|часов|h|hr|hrs|hour|hours)(?![a-zа-яё])", RegexOption.IGNORE_CASE)
    internal val MINUTES = Regex("(\\d+)$SP*(мин|минут|минуты|min|mins|minute|minutes)(?![a-zа-яё])", RegexOption.IGNORE_CASE)
    /** «18:54», «9.05»; not «10.25 km», a distance with two decimals. */
    internal val CLOCK = Regex("(?<!\\d)([01]?\\d|2[0-3])[:.]([0-5]\\d)(?!\\d)(?!$SP*$UNIT)", RegexOption.IGNORE_CASE)
    private val ENGLISH_THOUSANDS = Regex("\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?")

    /** A number as written: the spaces between its thousands dropped; «1,245» (English thousands) or «4,2» (a decimal comma). */
    private fun number(s: String): Double? {
        val t = s.filter { it.isDigit() || it == ',' || it == '.' }
        return (if (ENGLISH_THOUSANDS.matches(t)) t.replace(",", "") else t.replace(',', '.')).toDoubleOrNull()
    }

    /**
     * The arrival line of Yandex («4,2 км · 12 мин · 18:54», its own layout's three fields), Google Maps («12 мин · 4,2 км
     * · прибытие в 18:54», «1 h 5 min · 63 km · ETA 18:54») or 2GIS: picked apart into an [Eta]. A manoeuvre's own
     * distance («через 300 м») is not the route's: give only the arrival part.
     */
    fun eta(text: String): Eta {
        if (text.isBlank()) return Eta(null, null, null)
        val dist = DIST.find(text)?.let { m ->
            val n = number(m.groupValues[1]) ?: return@let null
            when (m.groupValues[2].lowercase()) {
                "км", "km" -> n * 1000.0
                "mi", "миль" -> n * 1609.344
                "ft", "фут" -> n * 0.3048
                else -> n
            }
        }
        // a clock time is no duration: «18:54» must not be read as hours and minutes left
        val noClock = CLOCK.replace(text, " ")
        val h = HOURS.find(noClock)?.groupValues?.get(1)?.toIntOrNull()
        val m = MINUTES.find(noClock)?.groupValues?.get(1)?.toIntOrNull()
        val minutes = if (h == null && m == null) null else (h ?: 0) * 60 + (m ?: 0)
        val clock = CLOCK.find(text)?.let { "%d:%s".format(it.groupValues[1].toInt(), it.groupValues[2]) }
        return Eta(dist, minutes, clock)
    }

    /**
     * A manoeuvre's kind from its words, for a navigator that sends no arrow picture (or one we can't read): the ids of
     * ClusterNav's turnIcon. Null when the words say nothing of a direction. The side is read before the street
     * («Резко направо на Левобережную» is a right turn), and a street named after a ring road is no roundabout.
     */
    fun kindOf(text: String): String? {
        val t = text.lowercase()
        // the manoeuvre's clause: the first one between commas that says one («At the fork, keep right»: up to the review
        // of wip/logs2 only the first clause was read, and «At the end of the road, turn left» had no arrow)
        val clauses = t.split(',')
        for (c in clauses) kindOfClause(c, t)?.let { return it }
        return null
    }

    /** [kindOf] for one [clause] of the lowercased [t]: its words up to the street, the finish and a ring in all of [t]. */
    private fun kindOfClause(clause: String, t: String): String? {
        val head = HEAD_END.find(clause)?.let { clause.substring(0, it.range.first) } ?: clause
        fun has(vararg w: String) = w.any { it in t }
        fun headHas(vararg w: String) = w.any { it in head }
        val left = headHas("лев", "left")
        val right = headHas("прав", "right")
        // «Плавный поворот налево», «Держитесь правой полосы», «Возьмите левее»
        val soft = headHas("плавн", "держитесь", "возьмите", "keep", "slight", "bear")
        return when {
            headHas("разворот", "развернитесь", "u-turn", "make a u") -> if (right && !left) "uturn_right" else "uturn_left"
            headHas("кругов", "по кругу", "кольц", "roundabout", "rotary") || RING.containsMatchIn(t) -> "round"
            has("финиш", "прибыли", "вы на месте", "приехали", "конец маршрута", "пункт назначения", "destination", "arrive") -> "finish"
            headHas("резко", "sharp") && left -> "sharp_left"
            headHas("резко", "sharp") && right -> "sharp_right"
            headHas("левее", "keep left", "slight left", "bear left") || (left && !right && soft) -> "slight_left"
            headHas("правее", "keep right", "slight right", "bear right") || (right && !left && soft) -> "slight_right"
            headHas("налево", "turn left") || (left && !right && headHas("поверн", "turn")) -> "left"
            headHas("направо", "turn right") || (right && !left && headHas("поверн", "turn")) -> "right"
            headHas("прямо", "straight", "continue") -> "straight"
            else -> null
        }
    }

    /** «Въезд на кольцо», «Съезд с кольца»: not «на Кольцевую», a street. */
    private val RING = Regex("(?:на|с) кольц[оеа](?![а-яё])")

    /**
     * Where a manoeuvre's words end and its street begins in a clause: « на », « onto », « on », « в сторону ». Not « на »
     * before a junction («Через 300 м на развилке держитесь правее»: the words come after it).
     */
    private val HEAD_END = Regex("\\s(?:на\\s(?!развилк|перекр|светофор|кругов|развязк|т-образн)|onto\\s|on\\s|в сторону\\s|toward\\s|towards\\s)")

    /**
     * 2GIS's dashboard fields read each as what it is: [total] a distance, [remaining] a duration («18 мин»,
     * «1 ч 35 мин», or «1:05», an hour and five minutes there and no clock), [arrival] the clock. Joined into one line
     * for [eta], «1:05» would be read as the arrival.
     */
    fun etaOf(total: String, remaining: String, arrival: String): Eta {
        val r = remaining.trim()
        val minutes = eta(r).leftMin ?: DURATION_CLOCK.matchEntire(r)?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }
        return Eta(eta(total).leftM, minutes, eta(arrival).arrival)
    }

    private val DURATION_CLOCK = Regex("(\\d{1,2}):([0-5]\\d)")

    /** The route's progress 0..1 from what was left when guidance began ([startM]) and what is left now. */
    fun progress(startM: Double?, leftM: Double?): Float? {
        if (startM == null || leftM == null || startM <= 0.0) return null
        return (1.0 - leftM / startM).toFloat().coerceIn(0f, 1f)
    }

    /** «1 ч 05 мин» / «12 мин» for [minutes]. */
    fun durationText(minutes: Int): String = if (minutes >= 60) "%d ч %02d мин".format(minutes / 60, minutes % 60) else "$minutes мин"

    /** A navigator's name, written out (no logo): «Яндекс Навигатор», «2ГИС», … or null for one we don't know. */
    fun appName(pkg: String?): String? = when (pkg) {
        "ru.yandex.yandexnavi" -> "Яндекс Навигатор"
        "ru.yandex.yandexmaps" -> "Яндекс Карты"
        "ru.dublgis.dgismobile" -> "2ГИС"
        "com.google.android.apps.maps" -> "Google Карты"
        "com.waze" -> "Waze"
        "net.osmand.plus", "net.osmand" -> "OsmAnd"
        "app.organicmaps" -> "Organic Maps"
        "com.mapswithme.maps.pro" -> "MAPS.ME"
        "com.sygic.aura" -> "Sygic"
        "cityguide.probki.net" -> "Прогород"
        "com.here.app.maps" -> "HERE WeGo"
        else -> null
    }
}
