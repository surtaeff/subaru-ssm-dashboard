package kg.forester.sg.data

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * «Днём / ночью» (design-v2 A2): a day theme and a night theme, switched by themselves. The head unit's own night signal
 * where it has one (many switch the system's night mode with the headlights, by the illumination wire), else the sun at
 * the car's place and time, worked out here, no network. A switch waits out a flicker: the sun has a band between day and
 * night where the theme stays as it is, the unit's signal must hold for a while, and one switch keeps for minutes.
 */
object DayNight {
    enum class Phase { DAY, NIGHT }

    /** What the driver set: by itself, or the day or the night theme whatever the time. */
    enum class Mode(val id: String) { AUTO("auto"), DAY("day"), NIGHT("night") }

    /** What [Phase] was taken by: the unit's night mode, the sun at a known place, the sun at the time zone's middle. */
    enum class Source { SYSTEM, SUN, ZONE, MANUAL }

    /** The sun lower than this (degrees above the horizon): night. Higher than [TO_DAY_DEG]: day. In between: as it was. */
    const val TO_NIGHT_DEG = -2.0
    const val TO_DAY_DEG = 0.5

    /** The unit's signal is taken once it held this long (the lights flicked on and off at a tunnel's mouth). */
    const val SIGNAL_HOLD_MS = 15_000L

    /** One switch by itself keeps at least this long. */
    const val MIN_DWELL_MS = 5 * 60_000L

    /** Where the place isn't known: the time zone's middle at this latitude. */
    const val ZONE_LAT = 45.0

    /**
     * The sun's height above the horizon in degrees at [lat], [lon] at [utcMs] (the low-precision formulas of the
     * Astronomical Almanac: a few tenths of a degree, a minute or two at sunset).
     */
    fun sunElevation(lat: Double, lon: Double, utcMs: Long): Double {
        val n = utcMs / 86_400_000.0 + 2440587.5 - 2451545.0
        val l = norm360(280.460 + 0.9856474 * n)
        val g = rad(norm360(357.528 + 0.9856003 * n))
        val lambda = rad(l + 1.915 * sin(g) + 0.020 * sin(2 * g))
        val eps = rad(23.439 - 0.0000004 * n)
        val ra = atan2(cos(eps) * sin(lambda), cos(lambda))
        val dec = asin(sin(eps) * sin(lambda))
        val gmst = norm360(280.46061837 + 360.98564736629 * n)
        val ha = rad(gmst + lon) - ra
        val phi = rad(lat)
        return deg(asin(sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(ha)))
    }

    /** By the sun's height [elevation]; [prev] is kept in the band between the two thresholds. */
    fun bySun(prev: Phase?, elevation: Double): Phase = when {
        elevation <= TO_NIGHT_DEG -> Phase.NIGHT
        elevation >= TO_DAY_DEG -> Phase.DAY
        else -> prev ?: if (elevation < (TO_NIGHT_DEG + TO_DAY_DEG) / 2) Phase.NIGHT else Phase.DAY
    }

    /**
     * The next time after [fromMs] the sun takes the theme to the other phase than [phase] (at its threshold), in 5-minute
     * steps over a day; null where it doesn't within one (a polar day or night).
     */
    fun nextChange(lat: Double, lon: Double, fromMs: Long, phase: Phase): Long? {
        var t = fromMs
        val end = fromMs + 26 * 3_600_000L
        while (t < end) {
            t += 5 * 60_000L
            val e = sunElevation(lat, lon, t)
            if (phase == Phase.DAY && e <= TO_NIGHT_DEG) return t
            if (phase == Phase.NIGHT && e >= TO_DAY_DEG) return t
        }
        return null
    }

    /** The middle of a time zone [offsetMs] east of UTC: what the place is taken as with no position known. */
    fun zoneLongitude(offsetMs: Int): Double = (offsetMs / 3_600_000.0 * 15.0).coerceIn(-180.0, 180.0)

    /**
     * The offset whose middle [zoneLongitude] stands for the place: the zone's standard one. Summer time left out — it
     * moves the clocks, not the sun: with it the place would be 15° east and the theme an hour early all summer.
     */
    fun sunZoneOffset(tz: java.util.TimeZone): Int = tz.rawOffset

    /**
     * The unit's night mode is gone by while it was seen to change by itself within this long: one seen to change once and
     * stuck since (a test of the switch, a phone's dark theme turned on for good) goes back to the sun.
     */
    const val TRUST_MS = 7L * 24 * 3600 * 1000

    /** [seenAt] (the wall clock, 0 never) recent enough at [now]; a clock set back since (a unit without its time yet) counts as recent. */
    fun trusted(seenAt: Long, now: Long): Boolean = seenAt > 1L && now - seenAt <= TRUST_MS

    private fun norm360(x: Double) = x - 360.0 * floor(x / 360.0)
    private fun rad(d: Double) = d * PI / 180.0
    private fun deg(r: Double) = r * 180.0 / PI

    /** What the driver set: the pair, on or off, and by itself or held at day or night. */
    /** The pair's halves before the driver picks: Светлая by day, Графит at night. */
    const val DEFAULT_DAY = "light"
    const val DEFAULT_NIGHT = "graphite"

    /**
     * [unit]: «Авто» goes by the unit's night mode (once seen to change) rather than the sun — the driver's own choice, off
     * by default: many units take it from the headlights' wire, and where dipped beams are on by day (the law in Russia and
     * around) they see night all day.
     */
    data class Config(
        val on: Boolean = false, val day: String = DEFAULT_DAY, val night: String = DEFAULT_NIGHT, val mode: Mode = Mode.AUTO,
        val unit: Boolean = false,
    ) {
        fun format(): String = org.json.JSONObject().apply {
            put("on", on); put("d", day); put("n", night); put("m", mode.id); if (unit) put("u", true)
        }.toString()

        /** The theme for [phase]. */
        fun themeFor(phase: Phase): String = if (phase == Phase.NIGHT) night else day

        /**
         * [id] picked in the sheet or saved in the editor while it is [phase]: the pair after it, and whether it goes on now.
         * On, it becomes the phase's theme; a light one at night becomes the day's and doesn't go on. A light theme is never
         * the night's: one that was (an own theme edited into a light one) gives the night to Графит.
         */
        fun chosen(id: String, dark: Boolean, phase: Phase): Pair<Config, Boolean> {
            val c = if (!dark && night == id) copy(night = DEFAULT_NIGHT) else this
            if (!on) return c to true
            if (phase == Phase.NIGHT && !dark) return c.copy(day = id) to false
            return (if (phase == Phase.NIGHT) c.copy(night = id) else c.copy(day = id)) to true
        }

        companion object {
            fun parse(s: String?): Config {
                if (s.isNullOrBlank()) return Config()
                val o = runCatching { org.json.JSONObject(s) }.getOrNull() ?: return Config()
                val d = Config()
                return Config(
                    o.optBoolean("on", false),
                    o.optString("d", "").ifBlank { d.day }, o.optString("n", "").ifBlank { d.night },
                    Mode.entries.firstOrNull { it.id == o.optString("m") } ?: Mode.AUTO,
                    o.optBoolean("u", false),
                )
            }
        }
    }

    /** «lat,lon» → the place; null for none or what isn't one. */
    fun parsePlace(s: String?): Pair<Double, Double>? {
        val parts = s?.split(',') ?: return null
        if (parts.size != 2) return null
        val lat = parts[0].toDoubleOrNull() ?: return null
        val lon = parts[1].toDoubleOrNull() ?: return null
        return if (lat in -90.0..90.0 && lon in -180.0..180.0) lat to lon else null
    }

    /** A place worth keeping instead of [old]: the first, or 0.5° away (some 50 km: the sunset moves by about two minutes). */
    fun placeMoved(old: Pair<Double, Double>?, lat: Double, lon: Double): Boolean =
        old == null || kotlin.math.abs(old.first - lat) >= 0.5 || kotlin.math.abs(old.second - lon) >= 0.5

    /**
     * The switch, step by step: [step] gets what is known now and says the phase. [SYSTEM]'s night counts once the unit
     * has been seen to change it lately ([DayNight.trusted]): one that never does is stuck at one value and says nothing.
     */
    class Engine {
        var phase: Phase? = null
            private set
        var source: Source = Source.ZONE
            private set
        private var switchedAt = Long.MIN_VALUE / 2
        private var signal: Boolean? = null
        private var signalSince = 0L
        private var lastMode: Mode? = null

        /**
         * [nowMs] a monotonic clock for the waits; [utcMs] the wall clock for the sun. [lat]/[lon] null: not known, the time
         * zone's middle ([zoneOffsetMs]) instead.
         */
        fun step(
            mode: Mode, nowMs: Long, utcMs: Long, zoneOffsetMs: Int,
            systemNight: Boolean?, systemTrusted: Boolean, lat: Double?, lon: Double?,
        ): Phase {
            // the driver's own pick counts at once, and so does the way back to «Авто»
            val picked = mode != lastMode
            lastMode = mode
            if (mode != Mode.AUTO) {
                source = Source.MANUAL
                return (if (mode == Mode.NIGHT) Phase.NIGHT else Phase.DAY).also { take(it, nowMs) }
            }
            if (picked) switchedAt = Long.MIN_VALUE / 2
            val wanted: Phase
            if (systemTrusted && systemNight != null) {
                if (signal != systemNight) { signal = systemNight; signalSince = nowMs }
                val held = phase == null || picked || nowMs - signalSince >= SIGNAL_HOLD_MS
                source = Source.SYSTEM
                wanted = if (held) (if (systemNight) Phase.NIGHT else Phase.DAY) else phase!!
            } else {
                val known = lat != null && lon != null
                source = if (known) Source.SUN else Source.ZONE
                val e = sunElevation(lat ?: ZONE_LAT, lon ?: zoneLongitude(zoneOffsetMs), utcMs)
                wanted = bySun(phase, e)
            }
            val now = phase
            if (now == null || (wanted != now && nowMs - switchedAt >= MIN_DWELL_MS)) take(wanted, nowMs)
            return phase!!
        }

        /**
         * The step for the pair [cfg]: its mode; the unit's night mode only where the driver chose it ([Config.unit]) and the
         * unit was seen to change it lately ([trusted], [systemSeenAt] on the wall clock), else the sun.
         */
        fun step(
            cfg: Config, nowMs: Long, utcMs: Long, zoneOffsetMs: Int,
            systemNight: Boolean?, systemSeenAt: Long, lat: Double?, lon: Double?,
        ): Phase = step(cfg.mode, nowMs, utcMs, zoneOffsetMs, systemNight, cfg.unit && trusted(systemSeenAt, utcMs), lat, lon)

        private fun take(p: Phase, nowMs: Long) {
            if (phase != p) { phase = p; switchedAt = nowMs }
        }
    }
}

/** The pair in the settings (one JSON under [KEY]), whether the unit's night mode was seen to change, the last place. */
object DayNightPrefs {
    const val KEY = "theme.daynight"
    const val TRUST_KEY = "theme.sysNight"
    const val PLACE_KEY = "theme.place"

    private val state = kotlinx.coroutines.flow.MutableStateFlow(DayNight.Config())
    @Volatile private var loaded = false

    fun flow(): kotlinx.coroutines.flow.StateFlow<DayNight.Config> {
        if (!loaded) synchronized(this) {
            if (!loaded) { state.value = runCatching { DayNight.Config.parse(Repo.settings.text(KEY)) }.getOrDefault(DayNight.Config()); loaded = true }
        }
        return state
    }

    fun get(): DayNight.Config = flow().value

    fun set(c: DayNight.Config) {
        flow()
        state.value = c
        Repo.settings.setText(KEY, c.format())
    }

    /**
     * When the unit was last seen to change its night mode by itself (the wall clock; 0 never). The «1» of the first builds
     * reads as long ago: such a unit is looked at again.
     */
    var systemSeenAt: Long
        get() = Repo.settings.text(TRUST_KEY).toLongOrNull() ?: 0L
        set(v) = Repo.settings.setText(TRUST_KEY, if (v > 0L) v.toString() else "")

    var place: Pair<Double, Double>?
        get() = DayNight.parsePlace(Repo.settings.text(PLACE_KEY))
        set(v) = Repo.settings.setText(PLACE_KEY, v?.let { "%.3f,%.3f".format(java.util.Locale.US, it.first, it.second) } ?: "")
}
