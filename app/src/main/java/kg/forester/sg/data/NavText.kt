package kg.forester.sg.data

/**
 * A navigator's notification read into the parts a turn hint shows: the distance to the manoeuvre, what to do, the
 * street, and the arrival line. NavGuidance used to take the title for the distance and the text for the words, which
 * is Google Maps' and Yandex's layout (title «300 м», text «Поверните направо на ул. Ленина», sub-text «12 мин · 4,2 км
 * · 18:54»). A navigator that puts the whole hint in one line («Через 300 м поверните направо на ул. Ленина»), the
 * words in the title and the distance in the text, or the hint only in its big text or its lines, showed «2ГИС» where
 * the distance goes, or nothing.
 *
 * 2GIS: no sample of its guidance notification was found (none published; the forums, the HUD and watch projects on
 * GitHub, PebbleNTN's catalogue list it as «capture only»). In the logs of 2026-12 (V88XSF67, Android 10) its ongoing
 * notification had no digit in its title or text and no layout of its own: no manoeuvre in it at all. Its turns come
 * from its dashboard service (DgisDashboard) while a navigation screen is open. These rules read whichever of the
 * shapes above a navigator uses, and NavGuidance logs the shape of one that gives nothing (which fields, with digits or
 * not, never the words).
 */
object NavText {
    /** The notification's texts, as its extras give them. */
    class Fields(
        val title: String = "",
        val text: String = "",
        val big: String = "",
        val sub: String = "",
        val info: String = "",
        val summary: String = "",
        val lines: List<String> = emptyList(),
    ) {
        /**
         * Any digit in the fields a manoeuvre is printed in (with [all], else the title and the text only), the
         * navigator's own name («2ГИС») and its lines about itself left out.
         */
        fun digits(app: String?, all: Boolean = true): Boolean =
            (listOf(title, text) + if (all) listOf(big) + lines else emptyList()).any { field ->
                segments(field).any { seg -> !noise(seg, app) && seg.any { it.isDigit() } }
            }
    }

    /** [distance] «300 м» as the navigator wrote it (empty: none), [instruction] what to do, [street], [eta] the arrival line. */
    data class Parts(val distance: String, val instruction: String, val street: String, val eta: String)

    /**
     * The hint in [f], or null when there is no manoeuvre in it: neither a distance to the next one nor words that
     * name one («Навигатор работает в фоне», «2ГИС», an address alone). [app]: the navigator's name, never taken for
     * the words.
     */
    fun parts(f: Fields, app: String? = null): Parts? {
        var distance = ""
        val words = ArrayList<String>()
        val eta = ArrayList<String>()
        // where a manoeuvre is printed, in the order the shade shows it
        for (field in listOf(f.title, f.text, f.big) + f.lines) {
            val segs = segments(field).filter { !noise(it, app) }
            // a distance alone beside a time in the same line is the route's: «12 мин · 4,2 км»
            val timed = segs.any(::etaLike)
            // a distance alone in a line with times is the trip's, unless it comes before them and the line has a
            // manoeuvre: «300 м · Поверните направо · 12 мин · 18:54» (the review of wip/logs2)
            val firstEta = segs.indexOfFirst(::etaLike)
            val turned = segs.any { !etaLike(it) && NavFace.kindOf(it) != null }
            for ((i, seg) in segs.withIndex()) {
                val trip = timed && distanceOnly(seg) && !(turned && i < firstEta)
                if (etaLike(seg) || trip) { eta += seg; continue }
                val d = distanceIn(seg)
                if (d == null) { words += seg; continue }
                if (distance.isEmpty()) distance = d.first
                d.second.takeIf { it.isNotEmpty() }?.let { words += it }
            }
        }
        // the arrival line: the sub-text, the info and summary texts (a distance there is the route's, not the turn's)
        for (field in listOf(f.sub, f.info, f.summary)) for (seg in segments(field)) {
            if (!noise(seg, app) && (etaLike(seg) || distanceOnly(seg))) eta += seg
        }
        val kinded = words.firstOrNull { NavFace.kindOf(it) != null }
        if (distance.isEmpty() && kinded == null) return null
        val instruction = (kinded ?: words.firstOrNull()).orEmpty()
        return Parts(distance, instruction, streetOf(instruction), eta.distinct().joinToString(" · "))
    }

    /** One field cut at its separators: lines, « · », «•», « | », a dash between spaces. Never at a comma. */
    internal fun segments(s: String): List<String> =
        s.split(SEPARATORS).map { it.trim().trim(',', ';', ':').trim() }.filter { it.isNotEmpty() }

    private val SEPARATORS = Regex("\\n|\\s*[·•|]\\s*|\\s+[—–-]\\s+")

    /** The app's own name, or a line about the app rather than the road («Нажмите, чтобы вернуться», «работает в фоне»). */
    private fun noise(seg: String, app: String?): Boolean {
        val l = seg.lowercase()
        if (app != null && l == app.lowercase()) return true
        if (l in APP_NAMES) return true
        return NOISE.any { it in l }
    }

    private val APP_NAMES = setOf(
        "2гис", "2gis", "навигатор", "navigator", "навигация", "navigation", "яндекс навигатор", "yandex navigator",
        "яндекс карты", "yandex maps", "google maps", "google карты", "карты", "maps", "waze", "osmand", "organic maps",
    )
    private val NOISE = listOf("нажмите", "коснитесь", "tap to", "в фоне", "фоновом", "background", "работает", "is running")

    /** A time left, a clock or the word for arrival: the arrival line's part, not the turn's. */
    private fun etaLike(seg: String): Boolean {
        if (ETA_WORDS.containsMatchIn(seg)) return true
        if (NavFace.CLOCK.containsMatchIn(seg)) return true
        // «12 мин», «1 ч 5 мин»: a duration with no manoeuvre words beside it
        return (NavFace.MINUTES.containsMatchIn(seg) || NavFace.HOURS.containsMatchIn(seg)) && NavFace.kindOf(seg) == null
    }

    /**
     * Whole words: «eta» inside a street's name (Metairie Rd, Beta St) made the manoeuvre an arrival line. «Arrive at» is
     * no arrival word: «Arrive at Main St» is the finish, «Arrive at 18:54» has its clock ([NavFace.CLOCK]).
     */
    private val ETA_WORDS = Regex("(?<![\\p{L}])(?:" + listOf("прибытие", "прибудете", "в пути", "осталось", "arrival", "eta").joinToString("|") +
        ")(?![\\p{L}])", RegexOption.IGNORE_CASE)

    private fun distanceOnly(seg: String): Boolean = DISTANCE_ONLY.matches(seg.trim())

    private val DISTANCE_ONLY = Regex("(?:(?:через|in|after)\\s+)?${NavFace.NUM}${NavFace.SP}*${NavFace.UNIT}", RegexOption.IGNORE_CASE)

    /**
     * The distance in [seg] and what is left of it: «300 м» → («300 м», ""), «Через 300 м поверните направо» →
     * («300 м», «поверните направо»), «Поверните направо через 1,2 км» and «300 м, поверните направо» likewise. Null
     * when [seg] has no distance, or only one inside a name («ул. 8 Марта» has no unit).
     */
    internal fun distanceIn(seg: String): Pair<String, String>? {
        val m = NavFace.DIST.find(seg) ?: return null
        val before = seg.substring(0, m.range.first)
        val after = seg.substring(m.range.last + 1)
        // the distance is the hint's when it leads, follows «через / in», or ends the line
        val lead = before.isBlank()
        val via = VIA_END.containsMatchIn(before)
        val tail = after.isBlank()
        if (!lead && !via && !tail) return null
        val head = if (via) VIA_END.replace(before, "") else before
        val rest = (head + " " + after).replace(Regex("\\s+"), " ").trim().trim(',', ';', ':', '.').trim()
        val shown = m.groupValues[1].trim() + " " + m.groupValues[2]
        // the words began after the distance («Через 300 м поверните…»): their first letter as a sentence's
        return shown to if (head.isBlank()) capital(rest) else rest
    }

    private val VIA_END = Regex("(?:^|\\s)(?:через|in|after)\\s*$", RegexOption.IGNORE_CASE)

    /**
     * The street in [instruction]: what follows « на », « onto », « в сторону » («Поверните направо на ул. Ленина» →
     * «ул. Ленина»), or after the comma («Держитесь левее, проспект Чуй»). Not a roundabout's exit («на круговом
     * движении 2-й съезд»), not a number. The instruction itself when it names no manoeuvre (a street alone).
     */
    internal fun streetOf(instruction: String): String {
        if (instruction.isEmpty()) return ""
        if (NavFace.kindOf(instruction) == null) return instruction
        val m = STREET.find(instruction) ?: return ""
        val s = m.groupValues[1].trim().trim('.', ',').trim()
        val l = s.lowercase()
        if (s.isEmpty() || s.first().isDigit() || NOT_STREET.any { l.startsWith(it) }) return ""
        return s
    }

    private val STREET = Regex("(?:\\s(?:на|onto|on|в сторону|toward|towards)\\s|,\\s*)(.+)$", RegexOption.IGNORE_CASE)
    private val NOT_STREET = listOf("кругов", "кольц", "развязк", "съезд", "выезд", "перекр", "светофор", "the roundabout", "the exit", "exit")

    private fun capital(s: String) = s.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
}
