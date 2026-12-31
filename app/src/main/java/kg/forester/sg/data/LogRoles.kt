package kg.forester.sg.data

import java.util.Locale

/**
 * What a column of a log is, whoever wrote it: ours by its key, another program's (RomRaider, JDMScan, AccessPort…) by its
 * name and unit. By it the pulls are found in any log, and the same thing in two logs is known for the same.
 */
enum class LogRole {
    RPM, SPEED, PEDAL, THROTTLE, BOOST, FBKC, WIDEBAND, AFR, GEAR,
    COOLANT, INTAKE, BATTERY, LOAD, MAF, AF_CORR, AF_LEARN, TIMING, KCA, WGDC;

    companion object {
        /** By our own column. */
        fun ofKey(key: String): LogRole? = when (key) {
            "rpm" -> RPM
            "speed_kmh" -> SPEED
            "pedal_pct" -> PEDAL
            "throttle_pct" -> THROTTLE
            "boost_kpa" -> BOOST
            "fbkc_deg" -> FBKC
            "wideband_afr", "afr_ext" -> WIDEBAND
            "afr" -> AFR
            "gear" -> GEAR
            "coolant_c" -> COOLANT
            "intake_c" -> INTAKE
            "battery_v" -> BATTERY
            "load_grev" -> LOAD
            "maf_gs" -> MAF
            "af_corr_pct" -> AF_CORR
            "af_learn_pct" -> AF_LEARN
            "timing_deg" -> TIMING
            "kca_deg" -> KCA
            "wgdc_pct" -> WGDC
            else -> null
        }

        // a wish, a limit, a correction or a voltage is not the thing itself
        private val NOT = Regex("target|desired|request|command|error|limit|\\bmax|\\bmin\\b|correction #|learning|voltage|resistance|current|base|цел|ошибк|задан|коррек|обуч")

        /** Names told whole, asked first. JDMScan's «Knocking Correction» is the byte 0x22, RomRaider's P23: not the feedback. */
        private val WHOLE = listOf(
            COOLANT to Regex("^(engine )?coolant temp(erature|\\.)?$"),
            INTAKE to Regex("^intake air temp(erature|\\.)?$"),
            BATTERY to Regex("^battery voltage$"),
            LOAD to Regex("^engine load( \\(calculated\\))?$"),
            MAF to Regex("^mass air ?flow$|^maf$"),
            AF_CORR to Regex("^(a/?f|air/fuel) correction #?1$"),
            AF_LEARN to Regex("^(a/?f|air/fuel) learning #?1$"),
            TIMING to Regex("^ignition (total )?timing$"),
            KCA to Regex("^knocking correction$|^knock correction advance$"),
            WGDC to Regex("^(primary )?wastegate duty( cycle)?$"),
        )

        private val NAMES = listOf(
            RPM to Regex("^engine (speed|rpm)|^rpm$|^revs$|^обороты"),
            SPEED to Regex("^vehicle speed|^speed$|^скорость"),
            PEDAL to Regex("accel(erator|\\.)? ?(pedal|pos|opening)|^app$|^pedal|педал"),
            THROTTLE to Regex("^throttle( opening| pos| plate| angle|$)|^tps$|^дроссел"),
            BOOST to Regex("^manifold (relative|gauge) pressure|^boost( pressure)?( \\(relative\\))?$|^relative pressure|^наддув"),
            FBKC to Regex("^feedback knock|^fbkc"),
            // a gauge of its own beside the ECU's sensor, which stops at 11,1 on many cars (RomRaider: «Innovate Wideband AFR»)
            WIDEBAND to Regex("wideband|шдк"),
            AFR to Regex("^a/?f (sensor|ratio)|^a/?f sens.* ratio$|^(actual )?afr$|^afr sensor|^air.?fuel ratio"),
            GEAR to Regex("^gear( |$)|^calculated gear|^передача"),
        )

        /** By the header of another program: its [name] and [unit] as written there. Null: nothing the viewer has a use for. */
        fun of(name: String, unit: String): LogRole? {
            // the Tactrix cable's own logger writes RomRaider's names with underscores: «Engine_Speed_(rpm)»
            val n = name.replace('_', ' ').trim().lowercase(Locale.ROOT)
            WHOLE.firstOrNull { it.second.containsMatchIn(n) }?.let { return it.first.takeIf { r -> r != LOAD || plain(unit) != "%" } }
            if (NOT.containsMatchIn(n)) return null
            val role = NAMES.firstOrNull { it.second.containsMatchIn(n) }?.first ?: return null
            val u = plain(unit)
            val fits = when (role) {
                RPM -> u in setOf("", "rpm", "обмин", "1min")
                // a pedal in volts or degrees is on another scale than «full gas»
                PEDAL, THROTTLE -> u == "" || u == "%"
                BOOST -> kpa(unit) != null
                AFR, WIDEBAND -> u == "" || u.startsWith("afr") || isLambda(unit)
                else -> true
            }
            return role.takeIf { fits }
        }

        private val AIR = Regex("^(atmospher|barometric)")

        /**
         * The unit of a pressure written without one (JDMScan may name no units at all). A boost by its lowest value: an
         * idling engine holds about -0.6 bar, -9 psi, -60 kPa; the air outside by what it can be. Null: the numbers don't
         * say it, or the name is neither.
         */
        fun pressureUnit(name: String, unit: String, v: FloatArray): String? {
            if (unit.isNotBlank()) return null
            if (AIR.containsMatchIn(name.trim().lowercase(Locale.ROOT))) return when (v.firstOrNull { !it.isNaN() } ?: return null) {
                in 0.55f..1.1f -> "бар"
                in 8f..16f -> "psi"
                in 55f..110f -> "кПа"
                else -> null
            }
            if (of(name, "bar") != BOOST) return null
            var lo = 0f
            var hi = 0f
            for (x in v) if (!x.isNaN()) { lo = minOf(lo, x); hi = maxOf(hi, x) }
            return when {
                lo in -1.05f..-0.3f && hi < 4f -> "бар"
                lo in -15.5f..-4.5f && hi < 60f -> "psi"
                lo in -105f..-30f && hi < 400f -> "кПа"
                else -> null
            }
        }

        /** The same scale whatever is written beside the number: [of] has seen to the unit. */
        fun oneScale(role: LogRole): Boolean = role in setOf(RPM, PEDAL, THROTTLE, FBKC, GEAR)

        /** [unit] of pressure in kPa; null: it is none. */
        fun kpa(unit: String): Float? = when (plain(unit)) {
            "bar", "бар" -> 100f
            "kpa", "кпа" -> 1f
            "psi" -> 6.894757f
            "kgcm", "kgcm2", "kgfcm2", "kgcm²", "kgfcm²", "кгссм2", "кгссм²" -> 98.0665f
            else -> null
        }

        /**
         * A column of another program in the units our own logs are in (°C, km/h, g/s, g/rev, V, %, degrees); null where its
         * unit is none of that: a temperature read as °F would be told as an engine on fire.
         */
        fun metric(role: LogRole, v: FloatArray, unit: String): FloatArray? {
            val u = plain(unit)
            fun by(k: Float?) = if (k == null) null else if (k == 1f) v else FloatArray(v.size) { v[it] * k }
            return when (role) {
                SPEED -> by(kmh(unit))
                BOOST -> by(kpa(unit))
                COOLANT, INTAKE -> when (u) {
                    "c" -> v
                    "f", "degf" -> FloatArray(v.size) { (v[it] - 32) / 1.8f }
                    else -> null
                }
                MAF -> v.takeIf { u == "гс" || u == "gs" }
                LOAD -> v.takeIf { u == "гоб" || u == "grev" }
                BATTERY -> v.takeIf { u == "" || u == "в" || u == "v" }
                AF_CORR, AF_LEARN, PEDAL, THROTTLE, WGDC -> v.takeIf { u == "" || u == "%" }
                AFR, WIDEBAND -> by(if (isLambda(unit)) STOICH else 1f)
                RPM, FBKC, GEAR, TIMING, KCA -> v
            }
        }

        /** [unit] of speed in km/h; null: it is none. */
        private fun kmh(unit: String): Float? = when (plain(unit)) {
            "kmh", "kph", "кмч" -> 1f
            "mph", "мильч" -> DistanceUnits.KM_IN_MILE.toFloat()
            else -> null
        }

        /** What a number in the unit [from] is multiplied by to be in [to]; null: they don't measure the same, or by more than a factor. */
        fun factor(from: String, to: String): Float? {
            if (plain(from) == plain(to)) return 1f
            for (k in listOf(::kpa, ::kmh)) {
                val a = k(from)
                val b = k(to)
                if (a != null && b != null) return a / b
            }
            return null
        }

        fun isLambda(unit: String) = plain(unit).let { it == "lambda" || it == "λ" }
        /** Air to petrol at λ 1, as everywhere in the app. */
        const val STOICH = 14.7f

        /** Letters and digits of a unit or a name: «g/s» of one program is «gs» of another, «A/F» is «AF». */
        fun plain(s: String): String = s.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() || it == '%' || it == '²' }
    }
}
