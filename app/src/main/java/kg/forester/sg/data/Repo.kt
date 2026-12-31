package kg.forester.sg.data

import android.content.Context
import android.content.SharedPreferences
import kg.forester.sg.service.LogUpload
import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot
import kotlinx.coroutines.flow.MutableStateFlow

enum class LinkState { NO_CABLE, NO_PERMISSION, CONNECTING, CONNECTED, NO_ECU, ERROR }

data class GpsFix(
    val speedKmh: Float,
    val altitudeM: Double,
    val accuracyM: Float,
    val satellites: Int,
    val timeMs: Long,
    /** Course over ground, degrees clockwise from north; null when GPS has none (standing still). */
    val bearing: Float? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    /** Signal of the 4 strongest satellites in the fix, mean C/N0 dB-Hz (Dragy qualifies its runs on it); null unknown. */
    val cn0: Float? = null,
    /** False when the source gives no speed: [speedKmh] then says nothing. */
    val speedKnown: Boolean = true,
    /** When it got here, elapsedRealtime; 0 not known. Unlike [timeMs], free of the source's clock. */
    val arrivedMs: Long = 0L,
    /** From the network provider, not GPS: good for the map only, passed over when poor soon after a good fix. */
    val network: Boolean = false,
    /** False when the receiver gave no accuracy: [accuracyM] is then a stand-in (99). */
    val accuracyKnown: Boolean = true,
) {
    companion object {
        /** A network fix: a place and no speed ([speedKnown] false), never better than 50 m. */
        fun fromNetwork(lat: Double, lon: Double, altitudeM: Double, accuracyM: Float, hasAccuracy: Boolean, satellites: Int, timeMs: Long, arrivedMs: Long) =
            GpsFix(
                speedKmh = 0f, altitudeM = altitudeM, accuracyM = if (hasAccuracy) maxOf(accuracyM, 50f) else 99f,
                satellites = satellites, timeMs = timeMs, bearing = null, lat = lat, lon = lon,
                speedKnown = false, arrivedMs = arrivedMs, network = true,
            )
    }
}

data class BatteryState(
    val restingV: Float? = null,
    val restingTimeMs: Long = 0,
    val crankMinV: Float? = null,
    val crankTimeMs: Long = 0,
    val crankMs: Long? = null,
    val chargingV: Float? = null,
    val chargingMinV: Float? = null,
    val chargingMaxV: Float? = null,
    /** Hours the car stood before the resting reading (under ~2 h the battery still has surface charge). */
    val restingParkedH: Float? = null,
    /** After the start: seconds until the voltage came back to 13.2 V (null = not yet / not known, -1 = not within a minute). */
    val crankRecoveryS: Float? = null,
    /** Intake air temperature at the start (≈ outside air on a cold engine) and cranking speed. */
    val crankTempC: Int? = null,
    val crankRpm: Int? = null,
    /** Alternator output at idle and at 1800–3500 rpm. */
    val chargeIdleV: Float? = null,
    val chargeRevV: Float? = null,
)

/** Live trip accumulators, updated by the service on every sample. */
data class TripState(
    val trip: Trip? = null,
    val instLh: Double = 0.0,
    /** False after the link was lost, and on a car that gives nothing to count the fuel by: [instLh] says nothing then. */
    val instKnown: Boolean = true,
    val instPer100: Double? = null,
    val fuelLeftL: Double? = null,
    /** [fuelLeftL] comes from the ECU's fuel sender, not from counting since the refill. */
    val fuelFromSensor: Boolean = false,
    /** The part of the tank left, 0..1: of [fuelLeftL], or the car's own percent where the tank's size isn't known. Null: not known, no bar and no 0 %. */
    val fuelShare: Float? = null,
    /** Null without the litres left, and until there are 20 km of trips to take the average from (FuelCalc.rangePer100). */
    val rangeKm: Double? = null,
    /** The gas side, null without a gas system (see [kg.forester.sg.service.LpgNow]). */
    val lpg: kg.forester.sg.service.LpgNow? = null,
)

/** The trip's totals stay, the readings of the moment go: no instantaneous consumption without a car. */
fun TripState.afterLinkLoss() = copy(instLh = 0.0, instKnown = false, instPer100 = null, lpg = lpg?.copy(instLh = 0.0, instPer100 = null))

/** The instantaneous consumption in l/h, null when there is none (the link was lost). */
val TripState.lhNow: Double? get() = if (instKnown) instLh else null

class Settings private constructor(
    private val p: SharedPreferences,
    /** A phone leaves the car with its owner: there the service should not start on its own. */
    private val phone: Boolean,
    ctx: Context?,
) {
    constructor(ctx: Context) : this(ctx.getSharedPreferences("settings", Context.MODE_PRIVATE), kg.forester.sg.isPhone(ctx), ctx)

    companion object {
        /** The unit tests' settings: [p] a map of their own, no Android behind it (behaviour, not the source's text). */
        @androidx.annotation.VisibleForTesting
        internal fun over(p: SharedPreferences, phone: Boolean = false): Settings = Settings(p, phone, null)

        /** The Forester SG's and the Impreza's tank, litres. */
        private const val DEFAULT_TANK_L = 60f
    }

    init {
        // nothing stored yet: an install never used (read before anything below writes)
        val empty = p.all.isEmpty()
        // installs from before the currency setting priced fuel in KGS: keep that for them
        if (!p.contains("currency") && p.contains("price")) p.edit().putString("currency", "KGS").apply()
        // a refill of a part of the tank with an unknown level was counted from an empty one («В баке ≈ 20 л» with a tank
        // half full): such a level goes back to unknown, once. With a full refill behind it, it was a real one (the mark
        // [fuelLevelKnown] is younger than the refills)
        if (!p.contains("fuelKnownSettled")) {
            val e = p.edit().putBoolean("fuelKnownSettled", true)
            if (p.getFloat("fuelAtRefill", -1f) >= 0f && !p.getBoolean("fuelKnown", false)) {
                if (p.getBoolean("hadFull", false)) e.putBoolean("fuelKnown", true) else e.putFloat("fuelAtRefill", -1f)
            }
            e.apply()
        }
        // a level counted while nobody had given the tank's size was counted from 60 l, partial refills and all
        if (!p.contains("fuelGuess")) p.edit().putBoolean("fuelGuess", !p.contains("tank") && p.getFloat("fuelAtRefill", -1f) >= 0f).apply()
        // a new install starts in «Графит», with «Авто по теме» behind the 3D car (the night scene in a dark theme); an
        // updated one, or one with a driver's settings restored into it, keeps its look and the classic scene (see ThemeDefaults)
        val times = ctx?.let { c -> runCatching { c.packageManager.getPackageInfo(c.packageName, 0).let { it.firstInstallTime to it.lastUpdateTime } }.getOrNull() }
        ThemeDefaults.firstTheme(empty, times?.first ?: 0L, times?.second ?: 0L)?.let {
            p.edit().putString("uiTheme", it).putString("car3dScene", SceneStyle.initial(null, newInstall = true).id).apply()
        }
    }

    /**
     * What the tank holds, litres; 0 = not known. Until the driver says it, a Subaru has its 60 and another make none:
     * its level is then shown in percent, where the car gives one. (60 for every car made a tank of 45 l a third too
     * big, with a range to match.)
     */
    var tankL: Double
        get() = if (tankEntered || !CarKind.other.value) p.getFloat("tank", DEFAULT_TANK_L).toDouble() else 0.0
        set(v) {
            // counted from a full tank of 60 l ([levelGuessed]): from a full one of this size it is as much less
            if (levelGuessed && v > 0) fuelAtRefillL = (fuelAtRefillL + v - DEFAULT_TANK_L).coerceIn(0.0, v)
            p.edit().putFloat("tank", v.toFloat()).putBoolean("fuelGuess", false).apply()
        }

    /** The driver gave the tank's size (or saved the form with it): it is never changed or doubted. */
    val tankEntered: Boolean get() = p.contains("tank")

    /**
     * The level counts from a "full tank" of the default 60 l on a car whose tank nobody gave: no level at all. Marked
     * where it is counted: told by the figure 60, a part of a tank poured on top of it was «≈ 50 л» in a tank of 45.
     */
    val levelGuessed: Boolean get() = !tankEntered && CarKind.other.value && fuelAtRefillL >= 0 && p.getBoolean("fuelGuess", false)

    /** Filled up while the tank's size is nobody's word: a level once it is entered ([tankL]), a Subaru's 60 l till then. */
    fun fullOfDefaultTank() {
        p.edit().putFloat("fuelAtRefill", DEFAULT_TANK_L).putBoolean("fuelKnown", true).putBoolean("fuelGuess", true).apply()
    }

    /** The driver says there are [l] litres in the tank now. */
    fun levelEntered(l: Double) {
        p.edit().putFloat("fuelAtRefill", l.toFloat()).putFloat("usedSinceRefill", 0f).putBoolean("fuelKnown", true).putBoolean("fuelGuess", false)
            .putLong("fuelLevelMs", System.currentTimeMillis()).putFloat("fuelOver", 0f).apply()
    }

    /** When [levelEntered] was last: refills older than it are in its litres (see RefillBook.afterChange); 0 = not known. */
    val fuelLevelMs: Long get() = p.getLong("fuelLevelMs", 0L)

    /** See TankCounters.overL. */
    var fuelOverL: Double
        get() = p.getFloat("fuelOver", 0f).toDouble()
        set(v) = p.edit().putFloat("fuelOver", v.toFloat()).apply()

    var pricePerL: Double
        get() = p.getFloat("price", 82f).toDouble()
        set(v) = p.edit().putFloat("price", v.toFloat()).apply()

    /** Currency shown next to prices (₽, ₸, $, KGS…). */
    var currency: String
        get() = p.getString("currency", null) ?: localCurrency()
        set(v) = p.edit().putString("currency", v.trim().ifEmpty { localCurrency() }).apply()

    /** Currency of the device's country, as people write it on fuel prices. */
    private fun localCurrency(): String {
        val country = java.util.Locale.getDefault().country
        return when (country) {
            "RU" -> "₽"
            "KZ" -> "₸"
            "KG" -> "KGS"
            "BY" -> "BYN"
            "UZ" -> "сум"
            "UA" -> "₴"
            "AM" -> "֏"
            "GE" -> "₾"
            "AZ" -> "₼"
            "TJ" -> "TJS"
            else -> runCatching { java.util.Currency.getInstance(java.util.Locale.getDefault()).symbol }.getOrDefault("")
        }
    }

    /** Fuel calculation correction, learned from full-to-full refills or typed in; within [kg.forester.sg.service.FuelCal.K_RANGE]. */
    var fuelK: Double
        get() {
            val v = p.getFloat("fuelK", 1f).toDouble()
            // a value no version could have stored (a broken file): start over instead of counting with it
            if (v.isNaN() || v !in kg.forester.sg.service.FuelCal.K_RANGE) { p.edit().putFloat("fuelK", 1f).apply(); return 1.0 }
            return v
        }
        set(v) {
            p.edit().putFloat("fuelK", v.coerceIn(kg.forester.sg.service.FuelCal.K_RANGE).toFloat()).apply()
            if (v == 1.0) naInjectorCc = kg.forester.sg.service.FuelCalc.NA_CC // started over: nothing is calibrated any more
        }

    /**
     * The injectors taken for a car without a MAF and a turbo when the driver set none, cc/min. The figure was corrected
     * in 1.0-beta28 (260 to 360), and a coefficient learned from refills belongs to the figure it was learned with: a
     * car calibrated before, or with a full-to-full count under way, keeps the old one with its k, so its consumption
     * doesn't jump. (Multiplying k by 260/360 instead gives the same litres, but not every car is known for a turbo
     * before its first boost, nor for one without a MAF before its first drive, and a k changed for the wrong car
     * can't be told from a right one.) Settled at the first use.
     */
    var naInjectorCc: Int
        get() {
            if (!p.contains("naInjCc")) {
                val counting = p.getBoolean("hadFull", false) && usedSinceFullL >= 1.0
                naInjectorCc = if (fuelK != 1.0 || counting) kg.forester.sg.service.FuelCalc.NA_CC_OLD else kg.forester.sg.service.FuelCalc.NA_CC
            }
            return p.getInt("naInjCc", kg.forester.sg.service.FuelCalc.NA_CC)
        }
        set(v) = p.edit().putInt("naInjCc", v).apply()

    /**
     * The coefficient a full-to-full interval asked for when it was too far off to be taken (data fault or not), 0 =
     * none: when the next one asks for about the same, it was no fault (see FuelCal.step).
     */
    var fuelOddK: Double
        get() = p.getFloat("fuelOddK", 0f).toDouble()
        set(v) = p.edit().putFloat("fuelOddK", v.toFloat()).apply()

    // ---- the gas system (ГБО), off unless the driver turns it on; see service/Lpg.kt

    var lpgEnabled: Boolean
        get() = p.getBoolean("lpg", false)
        set(v) { p.edit().putBoolean("lpg", v).apply(); Repo.lpgOn.value = v && kg.forester.sg.addons.Addons.isOn(kg.forester.sg.addons.AddonCatalog.LPG) }

    /** Methane (CNG, counted in m³) rather than propane-butane (litres). */
    var lpgMethane: Boolean
        get() = p.getString("lpgType", "propane") == "methane"
        set(v) = p.edit().putString("lpgType", if (v) "methane" else "propane").apply()

    var lpgSwitchC: Int
        get() = p.getInt("lpgSwitchC", kg.forester.sg.service.LpgCalc.SWITCH_C)
        set(v) = p.edit().putInt("lpgSwitchC", v).apply()

    var lpgDelayS: Int
        get() = p.getInt("lpgDelayS", kg.forester.sg.service.LpgCalc.DELAY_S)
        set(v) = p.edit().putInt("lpgDelayS", v).apply()

    var lpgMinRpm: Int
        get() = p.getInt("lpgMinRpm", kg.forester.sg.service.LpgCalc.MIN_RPM)
        set(v) = p.edit().putInt("lpgMinRpm", v).apply()

    /** Revs from which the gas ECU is back on petrol; 0 = never. */
    var lpgPetrolRpm: Int
        get() = p.getInt("lpgPetrolRpm", 0)
        set(v) = p.edit().putInt("lpgPetrolRpm", v).apply()

    /** The gas tank's volume as written on it (litres of water), or the m³ of methane the cylinders hold full; 0 = unknown. */
    var lpgTankL: Double
        get() = p.getFloat("lpgTankL", 0f).toDouble()
        set(v) = p.edit().putFloat("lpgTankL", v.toFloat()).apply()

    /** How full a full gas tank is, % of [lpgTankL]: 80 for propane (the multivalve's cut-off), 100 for methane. */
    var lpgFillPct: Int
        get() = p.getInt("lpgFillPct", kg.forester.sg.service.LpgCalc.defaultFill(lpgMethane))
        set(v) = p.edit().putInt("lpgFillPct", v).apply()

    /** Gas a litre of petrol: litres of propane or m³ of methane; learned from full gas refills like [fuelK]. */
    var lpgK: Double
        get() {
            val v = p.getFloat("lpgK", 0f).toDouble()
            return if (v.isNaN() || v !in kg.forester.sg.service.LpgCalc.K_RANGE) kg.forester.sg.service.LpgCalc.defaultK(lpgMethane) else v
        }
        set(v) = p.edit().putFloat("lpgK", v.coerceIn(kg.forester.sg.service.LpgCalc.K_RANGE).toFloat()).apply()

    var lpgOddK: Double
        get() = p.getFloat("lpgOddK", 0f).toDouble()
        set(v) = p.edit().putFloat("lpgOddK", v.toFloat()).apply()

    /** Gas price a litre (a m³ of methane), the currency as for petrol; 0 = not set. */
    var lpgPrice: Double
        get() = p.getFloat("lpgPrice", 0f).toDouble()
        set(v) = p.edit().putFloat("lpgPrice", v.toFloat()).apply()

    var lpgOverride: kg.forester.sg.service.LpgOverride
        get() = kg.forester.sg.service.LpgOverride.of(p.getString("lpgMode", "auto")!!)
        set(v) { p.edit().putString("lpgMode", v.key).apply(); Repo.lpgVersion.value++ }

    /** Gas in the tank right after the last gas refill (or as typed in); -1 = not known. */
    var lpgAtRefillL: Double
        get() = p.getFloat("lpgAtRefill", -1f).toDouble()
        set(v) = p.edit().putFloat("lpgAtRefill", v.toFloat()).apply()

    /** The driver says there are [l] litres (m³) of gas now. */
    fun lpgLevelEntered(l: Double) {
        p.edit().putFloat("lpgAtRefill", l.toFloat()).putFloat("lpgUsedSinceRefill", 0f)
            .putLong("lpgLevelMs", System.currentTimeMillis()).putFloat("lpgOver", 0f).apply()
    }

    /** As [fuelLevelMs], for gas. */
    val lpgLevelMs: Long get() = p.getLong("lpgLevelMs", 0L)

    var lpgOverL: Double
        get() = p.getFloat("lpgOver", 0f).toDouble()
        set(v) = p.edit().putFloat("lpgOver", v.toFloat()).apply()

    var lpgUsedSinceRefillL: Double
        get() = p.getFloat("lpgUsedSinceRefill", 0f).toDouble()
        set(v) = p.edit().putFloat("lpgUsedSinceRefill", v.toFloat()).apply()

    var lpgUsedSinceFullL: Double
        get() = p.getFloat("lpgUsedSinceFull", 0f).toDouble()
        set(v) = p.edit().putFloat("lpgUsedSinceFull", v.toFloat()).apply()

    var lpgHadFull: Boolean
        get() = p.getBoolean("lpgHadFull", false)
        set(v) = p.edit().putBoolean("lpgHadFull", v).apply()

    /** What the switch goes by, as set now. */
    val lpgRules: kg.forester.sg.service.LpgRules
        get() = kg.forester.sg.service.LpgRules(lpgSwitchC, lpgDelayS, lpgMinRpm, lpgOverride, lpgPetrolRpm)

    /** Real speed / ECU speed, learned from GPS. */
    var speedK: Double
        get() = p.getFloat("speedK", 1f).toDouble()
        set(v) { p.edit().putFloat("speedK", v.toFloat()).apply(); SpeedShown.learnt = v.toFloat() }

    /** «Скорость на приборах» (see [SpeedShown]). */
    var speedSource: SpeedShown.Source
        get() = SpeedShown.of(p.getString("speedSource", null))
        set(v) { p.edit().putString("speedSource", v.id).apply(); SpeedShown.source = v }

    /** The driver's own correction of the shown speed, percent; null: the one learnt from GPS. */
    var speedManualPct: Int?
        get() = if (p.contains("speedManualPct")) p.getInt("speedManualPct", 0).coerceIn(-SpeedShown.MANUAL_MAX, SpeedShown.MANUAL_MAX) else null
        set(v) {
            p.edit().apply { if (v == null) remove("speedManualPct") else putInt("speedManualPct", v) }.apply()
            SpeedShown.manualPct = v
        }

    /**
     * The fuel level last shown from the sender (service.FuelLevelFilter), carried over restarts; -1: none. Not taken
     * from a restored backup (Backup.restore): an old copy's level would stand in for the sender's.
     */
    var fuelShownL: Double
        get() = p.getFloat("fuelShownL", -1f).toDouble()
        set(v) = p.edit().putFloat("fuelShownL", v.toFloat()).apply()

    /** The tank's size [fuelShownL] was of (0: not known then); -1: not kept yet. */
    var fuelShownTankL: Double
        get() = p.getFloat("fuelShownTankL", -1f).toDouble()
        set(v) = p.edit().putFloat("fuelShownTankL", v.toFloat()).apply()

    /** Litres in the tank at the moment of the last refill; -1 = not known: neither a full tank since nor a figure from the driver. */
    var fuelAtRefillL: Double
        get() = p.getFloat("fuelAtRefill", -1f).toDouble()
        set(v) = p.edit().putFloat("fuelAtRefill", v.toFloat()).apply()

    /** Computed fuel used since the last refill. */
    var usedSinceRefillL: Double
        get() = p.getFloat("usedSinceRefill", 0f).toDouble()
        set(v) = p.edit().putFloat("usedSinceRefill", v.toFloat()).apply()

    /** Computed fuel used since the last FULL refill (for calibration). */
    var usedSinceFullL: Double
        get() = p.getFloat("usedSinceFull", 0f).toDouble()
        set(v) = p.edit().putFloat("usedSinceFull", v.toFloat()).apply()

    var hadFullRefill: Boolean
        get() = p.getBoolean("hadFull", false)
        set(v) = p.edit().putBoolean("hadFull", v).apply()

    /** The litres in the tank are known (a full tank since, partial refills on top of it), not guessed from an unknown level. */
    var fuelLevelKnown: Boolean
        get() = p.getBoolean("fuelKnown", false)
        set(v) = p.edit().putBoolean("fuelKnown", v).apply()

    var logEnabled: Boolean
        get() = p.getBoolean("log", true)
        set(v) = p.edit().putBoolean("log", v).apply()

    /** How long detailed CSV logs are kept. */
    var logRetentionHours: Int
        get() = p.getInt("logHours", 24)
        set(v) = p.edit().putInt("logHours", v).apply()

    /** Navigation panel position: left, right, top, bottom. */
    var navPosition: String
        get() = p.getString("navPos", "left")!!
        set(v) { p.edit().putString("navPos", v).apply(); Repo.navPosition.value = v }

    /** The driver's menu: order and hidden screens; nothing stored is the factory's (see [NavMenu]). */
    var navMenu: NavMenu
        get() = NavMenu.parse(p.getString("navOrder", "")!!, p.getString("navHidden", "")!!)
        set(v) { p.edit().putString("navOrder", v.orderText()).putString("navHidden", v.hiddenText()).apply(); Repo.navMenu.value = v }

    /** The mini player: "bottom", "top", "off". */
    var miniPlayer: String
        get() = p.getString("miniPlayer", "bottom")!!
        set(v) { p.edit().putString("miniPlayer", v).apply(); Repo.miniPlayer.value = v }

    /** Screens a sideways swipe goes through, in order (Screen names); empty: no carousel. */
    var carousel: List<String>
        get() = p.getString("carousel", "")!!.split(',').filter { it.isNotBlank() }
        set(v) { p.edit().putString("carousel", v.joinToString(",")).apply(); Repo.carousel.value = v }

    /** Cells the free layout snaps cards to: "10x6", "8x5", "12x8" or "" (half-percent steps). */
    var freeGrid: String
        get() = p.getString("freeGrid", "10x6")!!
        set(v) { p.edit().putString("freeGrid", v).apply(); Repo.freeGrid.value = v }

    /** Value shown by the «Датчик k» card ("" = the k-th parameter ticked on «Датчики»). */
    fun slot(k: Int): String = p.getString("slot$k", "")!!
    fun setSlot(k: Int, id: String) { p.edit().putString("slot$k", id).apply(); Repo.slotVersion.value++ }

    /** The page the «Спорт-дисплей» card at [card] ("home.defi", "drive.defi") was left on. */
    fun sportPage(card: String): Int = p.getInt("sport.$card", 0)
    fun setSportPage(card: String, page: Int) = p.edit().putInt("sport.$card", page).apply()

    /** The one-time tip on the home screen (how to customise it) was closed. */
    var homeTipSeen: Boolean
        get() = p.getBoolean("homeTipSeen", false)
        set(v) = p.edit().putBoolean("homeTipSeen", v).apply()

    /** What the bottom bar shows: "id:bar,…" (see BottomBarCfg); "" = nothing. */
    var bottomBar: String
        get() = p.getString("bottomBar", null) ?: kg.forester.sg.ui.BottomBarCfg.DEFAULT
        set(v) { p.edit().putString("bottomBar", v).apply(); Repo.bottomBar.value = v }

    /** Values in the top bar next to the car's name, same catalogue as the bottom bar. */
    var topBar: String
        get() = p.getString("topBar", null) ?: kg.forester.sg.ui.BottomBarCfg.TOP_DEFAULT
        set(v) { p.edit().putString("topBar", v).apply(); Repo.topBar.value = v }

    /**
     * Diagnostic adapter: "auto" (find it), "kkl" (USB KKL cable or OpenPort 1.3), "op2" (Tactrix OpenPort 2.0 /
     * clone), "elm_usb", "elm_bt", "elm_wifi" (ELM327 by USB, Bluetooth or Wi-Fi), "canable", "mt_bt" (a Multitronics
     * trip computer on Bluetooth).
     */
    var adapter: String
        get() = p.getString("adapter", "auto")!!
        set(v) = p.edit().putString("adapter", v).apply()

    /** Paired Bluetooth adapter used when [adapter] is "elm_bt" or "mt_bt" (an ELM327 or a Multitronics). */
    var btAddress: String
        get() = p.getString("btAddress", "")!!
        set(v) = p.edit().putString("btAddress", v).apply()

    var btName: String
        get() = p.getString("btName", "")!!
        set(v) = p.edit().putString("btName", v).apply()

    /** The kind of Bluetooth socket that worked for each adapter, "address=KIND;…" (see service.BtLinkPlan). */
    var btSocketKinds: String
        get() = p.getString("btSocketKinds", "")!!
        set(v) = p.edit().putString("btSocketKinds", v).apply()

    /** The SSM logger profile: "stock", or "carberry42" (CarBerry 4.2 channels on top of the stock ones, ROM 3D04EA4605 only). */
    var loggerProfile: String
        get() = p.getString("loggerProfile", "stock")!!
        set(v) = p.edit().putString("loggerProfile", v).apply()

    /** Parameters from the RomRaider list the user ticked on the «Датчики» screen, comma-separated ids. */
    /** The driver's own ECU addresses (JSON, see CustomParams). */
    var customParams: String
        get() = p.getString("customParams", "[]")!!
        set(v) = p.edit().putString("customParams", v).apply()

    /** Capability bits turned on by hand per ROM, for sensors the ECU has but doesn't list (JSON, see EcuCaps). */
    var capsForced: String
        get() = p.getString("capsForced", "{}")!!
        set(v) = p.edit().putString("capsForced", v).apply()

    /** The ROM editor's warning was read and agreed to. */
    /** The app's version whose warning about reading and writing the ECU was agreed to: asked anew by each. */
    var flashAgreed: Int
        get() = p.getInt("flashAgreed", 0)
        set(v) = p.edit().putInt("flashAgreed", v).apply()
    var romAgreed: Boolean
        get() = p.getBoolean("romAgreed", false)
        set(v) = p.edit().putBoolean("romAgreed", v).apply()

    /** The driver's own RomRaider definition files in files/defs, in the order they apply (JSON, see EcuDefs). */
    var ecuDefs: String
        get() = p.getString("ecuDefs", "[]")!!
        set(v) = p.edit().putString("ecuDefs", v).apply()

    /** Roles given to parameters of those files: role → id (JSON, see EcuDefs). */
    var ecuDefRoles: String
        get() = p.getString("ecuDefRoles", "{}")!!
        set(v) = p.edit().putString("ecuDefRoles", v).apply()

    /** Another make's usual oil pressure by the engine speed ([OilPressNorm.format]). */
    var oilPressNorm: String
        get() = str("oilPressNorm", "")
        set(v) = putStr("oilPressNorm", v)

    /** Own CAN channels whose sensor has shown a real value once ([CanChannels.waits]), a line each. */
    var canProven: String
        get() = str("canProven", "")
        set(v) = putStr("canProven", v)

    /** Values the driver reads off a CAN stream by id and bytes (see CanChannels), JSON. */
    var canChannels: String
        get() = p.getString("canChannels", "[]")!!
        set(v) = p.edit().putString("canChannels", v).apply()

    /** Speed of the bus a CANable listens to, kbit/s: what the sports ECU's dash CAN is set to in its software. */
    var canKbit: Int
        get() = p.getInt("canKbit", 500)
        set(v) = p.edit().putInt("canKbit", v).apply()

    /** The CANable never drives the bus (no ACK, no error frames): a car's own bus. Set by the CAN wizard. */
    var canListenOnly: Boolean
        get() = p.getBoolean("canListenOnly", false)
        set(v) = p.edit().putBoolean("canListenOnly", v).apply()

    /** The CAN wizard's answers: "sensor", "car" or "ecu", and the bus picked (CanBusGuide ids). */
    var canScenario: String
        get() = p.getString("canScenario", "")!!
        set(v) = p.edit().putString("canScenario", v).apply()
    var canBusId: String
        get() = p.getString("canBusId", "")!!
        set(v) = p.edit().putString("canBusId", v).apply()

    /** The fuel gauge wire's hand-made calibration, "volts,litres;…" (see FuelLine). */
    var fuelLinePoints: String
        get() = p.getString("fuelLinePoints", "")!!
        set(v) = p.edit().putString("fuelLinePoints", v).apply()

    /** The colour screen on its own USB (JSON, see UsbScreen). */
    var usbScreen: String
        get() = p.getString("usbScreen", "{}")!!
        set(v) = p.edit().putString("usbScreen", v).apply()

    /** The car's screen over Android Auto (JSON, see AutoDisplay). */
    var autoDisplay: String
        get() = p.getString("autoDisplay", "{}")!!
        set(v) = p.edit().putString("autoDisplay", v).apply()

    /** The SensorBox displays (JSON, see Displays). */
    var displays: String
        get() = p.getString("displays", "[]")!!
        set(v) = p.edit().putString("displays", v).apply()

    /** The SensorBox outputs (relays) and their rules (JSON, see Relays). */
    var relays: String
        get() = p.getString("relays", "[]")!!
        set(v) = p.edit().putString("relays", v).apply()

    /** The USB wideband (Innovate LC-2): on or off, its adapter (JSON, see Wideband). */
    var wideband: String
        get() = p.getString("wideband", "{}")!!
        set(v) = p.edit().putString("wideband", v).apply()

    /** The SensorBox: on or off, the board, what is wired to which input (JSON, see SensorBox). */
    var sensorBox: String
        get() = p.getString("sensorBox", "{}")!!
        set(v) = p.edit().putString("sensorBox", v).apply()

    var watchIds: Set<String>
        get() = p.getString("watch", "")!!.split(',').filter { it.isNotBlank() }.toSet()
        set(v) { p.edit().putString("watch", v.joinToString(",")).apply(); Repo.watchVersion.value++ }

    /** «Датчики»: what is ticked as a board of tiles, not as a table. */
    var sensorsTiles: Boolean
        get() = p.getBoolean("sensorsTiles", false)
        set(v) = p.edit().putBoolean("sensorsTiles", v).apply()

    /** The size its tiles, or the rows of the [table], were pinched to, beside the list or over the [whole] screen; 0 = as the app lays them out. */
    fun sensorsScale(whole: Boolean, table: Boolean = false): Float = p.getFloat(sensorsScaleKey(whole, table), 0f)
    fun setSensorsScale(whole: Boolean, v: Float, table: Boolean = false) = p.edit().putFloat(sensorsScaleKey(whole, table), v).apply()
    private fun sensorsScaleKey(whole: Boolean, table: Boolean) = (if (table) "sensorsRows" else "sensorsScale") + if (whole) "Whole" else ""

    private fun str(k: String, d: String) = p.getString(k, d)!!
    private fun putStr(k: String, v: String) = p.edit().putString(k, v).apply()

    /**
     * Optional features, all on by default and switched in Настройки → «Функции»: "knock" (IAM/knock warnings),
     * "turbo" (turbo timer), "warmup", "cooling" (overheating, thermostat, coolant spike), "atf", "service"
     * (maintenance reminders), "perf" (acceleration/laps, «Замеры» screen), "motion" (G-meter, tilt),
     * "sensors" and "health" (those screens in the menu).
     */
    /** «Функции» switches; video, perf and motion are add-ons now (Настройки → «Дополнения»), their old keys stay as they were. */
    fun feature(id: String) = kg.forester.sg.addons.Addons.controller.legacy(id) ?: p.getBoolean("f_$id", true)
    fun setFeature(id: String, on: Boolean) {
        if (kg.forester.sg.addons.Addons.controller.setLegacy(id, on)) return
        p.edit().putBoolean("f_$id", on).apply(); Repo.featureVersion.value++
    }

    /**
     * K-line: the ECU sends the values by itself (SSM continuous mode, RomRaider's «fast poll»), where it can. Off until the
     * driver turns it on for a ROM of [kg.forester.sg.service.lampRom].
     */
    var fastPoll: Boolean
        get() = p.getBoolean("fastPoll", !kg.forester.sg.service.lampRom(lastRomId))
        set(v) {
            p.edit().putBoolean("fastPoll", v).apply()
            // the switch turned on again is "try once more": the per-ROM decisions that turned it off go
            if (v) { fastPollOffRoms = emptyMap(); Repo.fastPollRetry.value++ }
        }

    /**
     * Once on a ROM of [kg.forester.sg.service.lampRom]: the saved choice goes (made by hand while testing, before it was
     * known what the stream does there), so the switch is off, and the driver is told once ([lampNote]). Turned on again
     * by hand after that, it stays on. True when it was done now.
     */
    fun lampCare(rom: String): Boolean {
        if (!kg.forester.sg.service.LampCare.clearDue(rom, p.getBoolean("lampCared", false))) return false
        p.edit().remove("fastPoll").putBoolean("lampCared", true).putBoolean("lampNote", true).apply()
        Repo.lampNote.value = true
        return true
    }

    /** The note about the lamps is still to be shown. */
    var lampNote: Boolean
        get() = p.getBoolean("lampNote", false)
        set(v) { p.edit().putBoolean("lampNote", v).apply(); Repo.lampNote.value = v }

    /**
     * «Щадящий обмен»: short requests with quiet between them, no stream and nothing but the gauges' own values. For a car
     * whose other units on the K-line take the exchange badly: on MM4VK3FK (STI 2007 with DCCD) the ABS and DCCD lamps
     * light with the stream, though not every time, and lit neither with this mode nor with plain requests that keep the
     * line about as busy (its owner's tests, 2026-12-25). So it is the stream, not the traffic; this mode is the fallback.
     */
    var gentlePoll: Boolean
        get() = p.getBoolean("gentlePoll", false)
        set(v) {
            if (v == gentlePoll) return
            p.edit().putBoolean("gentlePoll", v).apply()
            // taken from the first request on: the connection is made again
            Repo.capsVersion.value++
        }

    /** The stream may be tried: «Быстрый опрос» on, and not «Щадящий обмен». */
    val streamOn: Boolean get() = fastPoll && !gentlePoll

    /**
     * ROMs whose fast-poll stream fell silent on restarts twice this drive, with when each was last connected (wall
     * clock, see StreamRestarts.DRIVE_GAP_MS): the ECU polling stays plain until the drive is over, the app is updated
     * (new [kg.forester.sg.BuildConfig.VERSION_CODE]) or the Fast Poll switch is toggled off and on again. Saved so a
     * service restart or an app relaunch inside the drive doesn't make the ECU choke on the same stream again
     * (Серёга's Legacy BP, ROM 2F04207006, 1.0-beta8 log); kept for good as in 1.0-beta12, it took the stream from an
     * ECU that went mute once in one drive and streamed fine in every other (Enderold's 572).
     */
    var fastPollOffRoms: Map<String, Long>
        get() {
            val built = p.getInt("fastPollOffBuild", 0)
            if (built != kg.forester.sg.BuildConfig.VERSION_CODE) return emptyMap()
            // "ROM@ms"; a bare ROM (1.0-beta12) has no time and is a drive long over
            return p.getString("fastPollOffRoms", "")!!.split(',').mapNotNull { e ->
                val at = e.substringAfter('@', "").toLongOrNull() ?: return@mapNotNull null
                e.substringBefore('@').takeIf { it.isNotBlank() }?.let { it to at }
            }.toMap()
        }
        set(v) {
            p.edit()
                .putString("fastPollOffRoms", v.entries.joinToString(",") { "${it.key}@${it.value}" })
                .putInt("fastPollOffBuild", kg.forester.sg.BuildConfig.VERSION_CODE)
                .apply()
        }

    /** The transmission unit is read every N-th engine poll (3 = as before; more = faster engine data). */
    var tcuEvery: Int
        get() = p.getInt("tcuEvery", 3)
        set(v) = p.edit().putInt("tcuEvery", v).apply()

    /** An aftermarket wideband's 0–5 V wired to the rear O2 input ([RearWb]): whether it is read, and its AFR at 0 V and at 5 V. */
    var rearWb: Boolean
        get() = p.getBoolean("rearWb", false)
        set(v) { p.edit().putBoolean("rearWb", v).apply(); Repo.featureVersion.value++ }
    /** Horsepower for one g/s of air ([AirPower]). */
    var airFactor: Float
        get() = p.getFloat("airFactor", AirPower.FACTOR)
        set(v) = p.edit().putFloat("airFactor", AirPower.sane(v)).apply()
    var rearWb0: Float
        get() = p.getFloat("rearWb0", RearWb.AT0)
        set(v) = p.edit().putFloat("rearWb0", v).apply()
    var rearWb5: Float
        get() = p.getFloat("rearWb5", RearWb.AT5)
        set(v) = p.edit().putFloat("rearWb5", v).apply()

    /** The driver's own norms of the idle table ([IdleOwn]). */
    var idleOwn: Map<String, Pair<Float, Float>>
        get() = IdleOwn.parse(p.getString("idleOwn", "")!!)
        set(v) { p.edit().putString("idleOwn", IdleOwn.format(v)).apply(); IdleOwn.chosen.value = v }

    /** The floating widgets over the other apps ([FloatList]), and whether they are shown. */
    var floats: List<FloatCfg>
        get() = FloatList.parse(p.getString("floats", "")!!)
        set(v) { p.edit().putString("floats", FloatList.format(v)).apply(); Repo.floats.value = v }
    var floatsOn: Boolean
        get() = p.getBoolean("floatsOn", true)
        set(v) { p.edit().putBoolean("floatsOn", v).apply(); Repo.floatsOn.value = v }

    /** «Как часто читать» of the cards ([PollRates]). */
    var pollRates: Map<String, PollRate>
        get() = PollRates.parse(p.getString("pollRates", "")!!)
        set(v) { p.edit().putString("pollRates", PollRates.format(v)).apply(); PollRates.chosen.value = v }

    /** Read only the ATF temperature (and gear selector) from the transmission unit. */
    var tcuAtfOnly: Boolean
        get() = p.getBoolean("tcuAtfOnly", false)
        set(v) { p.edit().putBoolean("tcuAtfOnly", v).apply(); Repo.watchVersion.value++ }

    /**
     * «Беречь быстрый опрос»: on an ECU whose stream falls silent when a request stops it (service.StreamCare), the
     * transmission is read once a minute and the trouble codes only while the stream is down anyway.
     */
    var streamCare: Boolean
        get() = p.getBoolean("streamCare", true)
        set(v) = p.edit().putBoolean("streamCare", v).apply()

    /**
     * The pause before a stream restart, learnt per ROM (service.RestartPause): "ROM=ms,…". What beta27 and older saved is
     * dropped once: a key-off taught it as well as a silent ECU did, and put 2 s before every gearbox read of healthy cars.
     */
    var streamPauses: String
        get() {
            if (!p.getBoolean("streamPausesClean", false)) p.edit().remove("streamPauses").putBoolean("streamPausesClean", true).apply()
            return p.getString("streamPauses", "")!!
        }
        set(v) = p.edit().putString("streamPauses", v).apply()

    /** How much of the watched list each ECU streams (see [kg.forester.sg.service.StreamMoreMemory]). */
    var streamMore: String
        get() = p.getString("streamMore", "")!!
        set(v) = p.edit().putString("streamMore", v).apply()

    /** How the starts of the stream fared by the way their bytes were sent, per ROM (see service/StartPace). */
    var startPace: String
        get() = p.getString("startPace", "")!!
        set(v) = p.edit().putString("startPace", v).apply()

    /** Another tester was heard on the K-line once: a new connection listens a full second before its first request. */
    var testerHeard: Boolean
        get() = p.getBoolean("testerHeard", false)
        set(v) { if (v != testerHeard) p.edit().putBoolean("testerHeard", v).apply() }

    /** The ECU of [rom] has answered [list] (the regular addresses with the optional ones) in one request before. */
    fun wholePoll(rom: String, list: IntArray): Boolean = p.getString("wholePoll", "") == "$rom ${list.contentHashCode()}"
    fun setWholePoll(rom: String, list: IntArray) {
        if (!wholePoll(rom, list)) p.edit().putString("wholePoll", "$rom ${list.contentHashCode()}").apply()
    }

    /** Samples a second per ROM with the stream and with plain requests (service.ModeScore): "ROM:stream:plain;…". */
    var streamModeScores: String
        get() = p.getString("streamModeScores", "")!!
        set(v) = p.edit().putString("streamModeScores", v).apply()

    /** CSV log columns switched off (keys of LogColumns); everything else is written. */
    /** «Яркие цвета» of the log's table; null = not picked: by the theme (see [kg.forester.sg.ui.HeatColours]). */
    var logTableBright: Boolean?
        get() = if (p.contains("logTableBright")) p.getBoolean("logTableBright", false) else null
        set(v) { p.edit().apply { if (v == null) remove("logTableBright") else putBoolean("logTableBright", v) }.apply() }

    var logOff: Set<String>
        get() = p.getString("logOff", "")!!.split(',').filter { it.isNotBlank() }.toSet()
        set(v) = p.edit().putString("logOff", v.joinToString(",")).apply()

    /**
     * «Запись лога кнопкой обогрева заднего стекла»: the CSV log only from a press of the defogger to its release
     * (service.DefogLog); the switch byte is read only while this is on, hence the new pick of the guard's roles.
     */
    var logByDefogger: Boolean
        get() = p.getBoolean("logByDefogger", false)
        set(v) { p.edit().putBoolean("logByDefogger", v).apply(); Repo.featureVersion.value++ }

    /** «Полные названия столбцов»: the CSV header in words with units (LogColumns.fullName); off, the short keys tools expect. */
    var logFullNames: Boolean
        get() = p.getBoolean("logFullNames", false)
        set(v) = p.edit().putBoolean("logFullNames", v).apply()

    /** Built-in voice for the spoken warnings: "irina-hq" (female, full-precision Piper, default), "irina", "dmitri", "denis", "ruslan" (+"-hq"), "st-f1"… (Supertonic), "system". */
    var ttsVoice: String
        get() = p.getString("ttsVoice", "irina-hq")!!
        set(v) = p.edit().putString("ttsVoice", v).apply()

    /** Loudness of the spoken warnings: 0 normal, 1 louder (compressed), 2 loudest (the music pauses for it). */
    var voiceLoud: Int
        get() = p.getInt("voiceLoud", 1)
        set(v) = p.edit().putInt("voiceLoud", v).apply()

    /** Player app the Media screen's «Приложения» shows and controls: a package, "fyt" for the unit's stock player. */
    var musicApp: String
        get() = p.getString("musicApp", "")!!
        set(v) = p.edit().putString("musicApp", v).apply()

    /** The Media screen's source: "files" (own player), "bt", "radio", "yandex" (Yandex Music in the own player),
     *  "zaycev" (zaycev.net in the own player), "apps". */
    var mediaSource: String
        get() = p.getString("mediaSource", "files")!!
        set(v) = p.edit().putString("mediaSource", v).apply()

    /** Media's source starts on its own when the unit or the app comes on (Ruen16, Михаил: Медиа, play, back each time). */
    var musicOnStart: Boolean
        get() = p.getBoolean("musicOnStart", false)
        set(v) = p.edit().putBoolean("musicOnStart", v).apply()

    /** The screen the dashboard was on: it opens there again after the unit's sleep or a restart. */
    var lastScreen: String
        get() = p.getString("lastScreen", "")!!
        set(v) = p.edit().putString("lastScreen", v).apply()

    /** The last «Обучение» reading (LearnedValues.Result as JSON), shown until the next one. */
    var learnedLast: String
        get() = p.getString("learnedLast", "")!!
        set(v) = p.edit().putString("learnedLast", v).apply()

    /** Sending the log to the owner by itself: off until the person turns it on. */
    var logUploadEnabled: Boolean
        get() = p.getBoolean("logUpload", LogUpload.DEFAULT_ENABLED)
        set(v) = p.edit().putBoolean("logUpload", v).apply()

    /** Where the log goes: from latest.json ("logUrl"), empty until the owner has a receiver up. */
    var logEndpoint: String
        get() = p.getString("logEndpoint", "")!!
        set(v) = p.edit().putString("logEndpoint", v).apply()

    /** When the log went by itself in the last day (ms, comma separated): the hour and day limits. */
    var logUploadHistory: String
        get() = p.getString("logUploadHistory", "")!!
        set(v) = p.edit().putString("logUploadHistory", v).apply()

    /** Last automatic look for a newer release. */
    var lastUpdateCheckMs: Long
        get() = p.getLong("updCheck", 0L)
        set(v) = p.edit().putLong("updCheck", v).apply()

    // -------- Torrent (TorrServer + jacred).

    /**
     * Master switch for the «Торрент» section in Видео. On by default since 2026-11-18 (the owner: jacred on by default,
     * so the screen outside Kyrgyzstan is not empty with Rutube off); a driver who turned it off keeps it off.
     */
    /**
     * «Останавливать видео на ходу» (uxfix #15). Never set: on for a new install, off for an updated one, where the
     * video went on playing on the move until now ([kg.forester.sg.ui.VideoMoving.defaultOn]).
     */
    var videoStopMoving: Boolean
        get() = if (p.contains("videoStopMoving")) p.getBoolean("videoStopMoving", false)
            else kg.forester.sg.ui.VideoMoving.defaultOn(kg.forester.sg.addons.Addons.state.value.kind)
        set(v) = p.edit().putBoolean("videoStopMoving", v).apply()

    var torrentEnabled: Boolean
        get() = p.getBoolean("torrentEnabled", true)
        set(v) = p.edit().putBoolean("torrentEnabled", v).apply()

    /** On-disk cache size for TorrServer, in MiB. Rungs: 64, 128, 192, 256, 384. */
    var torrentCacheMb: Int
        get() = p.getInt("torrentCacheMb", 128)
        set(v) = p.edit().putInt("torrentCacheMb", v).apply()

    /** jacred hosts, comma-separated; empty = the compiled-in defaults. */
    var torrentJacredHosts: String
        get() = p.getString("torrentJacredHosts", "")!!
        set(v) = p.edit().putString("torrentJacredHosts", v.trim()).apply()

    fun torrentSettings(): kg.forester.sg.torrent.TorrEngine.Settings {
        val mb = torrentCacheMb.coerceIn(64, 512)
        return kg.forester.sg.torrent.TorrEngine.Settings.DEFAULT.copy(cacheBytes = mb.toLong() * 1024 * 1024)
    }

    fun jacredHosts(): List<String> {
        val raw = torrentJacredHosts
        if (raw.isBlank()) return kg.forester.sg.torrent.JacredClient.DEFAULT_HOSTS
        return raw.split(',', ';', ' ', '\n').map { it.trim() }.filter { it.startsWith("http") }
            .ifEmpty { kg.forester.sg.torrent.JacredClient.DEFAULT_HOSTS }
    }

    /** Spoken warnings (IAM, overheating, maintenance…); without a Russian voice on the unit it is a beep. */
    /** «Мотор» in «Мониторинг»: the 3D engine with callouts, or the classic three panels. */
    var engine3d: Boolean
        get() = p.getBoolean("engine3d", true)
        set(v) = p.edit().putBoolean("engine3d", v).apply()

    /** Read the ROM's Knock Sum 1–4 (16 bytes more per poll, so off until asked for in «Откаты и наддув»). */
    var knockSums: Boolean
        get() = p.getBoolean("knockSums", false)
        set(v) { p.edit().putBoolean("knockSums", v).apply(); Repo.featureVersion.value++ }

    /**
     * «AVCS: обе стороны»: read the left intake cam too (the standard AVCS value is the right one) and the exhausts where the
     * ECU has them, 1 to 3 bytes more per poll; off by default, the K-line is slow and the two sides normally turn together.
     */
    var avcsBoth: Boolean
        get() = p.getBoolean("avcsBoth", false)
        set(v) { p.edit().putBoolean("avcsBoth", v).apply(); Repo.featureVersion.value++ }

    /**
     * «Ток клапанов AVCS»: the current through each AVCS oil control valve (RomRaider P52, P53, P87, P88, mA) where the
     * ECU has it, 1 to 4 bytes more per poll; off by default. Tells a broken or shorted valve circuit from a stuck valve.
     */
    var avcsCurrent: Boolean
        get() = p.getBoolean("avcsCurrent", false)
        set(v) { p.edit().putBoolean("avcsCurrent", v).apply(); Repo.featureVersion.value++ }

    /** Beep on a timing pull from this many degrees (0 = off), and only from [knockBeepRpm]: −1° low down beeps all the time. */
    var knockBeepDeg: Float
        get() = p.getFloat("knockBeepDeg", 0f)
        set(v) = p.edit().putFloat("knockBeepDeg", v).apply()
    var knockBeepRpm: Int
        get() = p.getInt("knockBeepRpm", 3000)
        set(v) = p.edit().putInt("knockBeepRpm", v).apply()
    var voiceAlerts: Boolean
        get() = p.getBoolean("voiceAlerts", true)
        set(v) = p.edit().putBoolean("voiceAlerts", v).apply()

    /** The journal of trouble codes as JSON: see [CodeLog], kept by kg.forester.sg.service.CodeJournal. */
    var codesLog: String
        get() = str("codesLog", "")
        set(v) = p.edit().putString("codesLog", v).apply()

    /** Which warnings come as a card while another app is in front: see kg.forester.sg.service.AlertOutside. */
    var alertsOutside: String
        get() = str("alertsOutside", kg.forester.sg.service.AlertOutside.DANGER)
        set(v) = p.edit().putString("alertsOutside", v).apply()

    /** Warning kinds switched off or silenced one by one in «Предупреждения» (see [AlertMute]); also read as [Repo.alertMute]. */
    var alertMute: AlertMute
        get() = AlertMute(AlertMute.parse(str("alertsHidden", "")), AlertMute.parse(str("alertsSilent", "")))
        set(v) {
            p.edit().putString("alertsHidden", AlertMute.format(v.hidden)).putString("alertsSilent", AlertMute.format(v.silent)).apply()
            Repo.alertMute.value = v
        }

    /** The name of a round instrument on its face, not in a row over it; also read as [Repo.nameInside]. */
    var nameInside: Boolean
        get() = p.getBoolean("nameInside", false)
        set(v) { p.edit().putBoolean("nameInside", v).apply(); Repo.nameInside.value = v }

    /** The driver's own warnings (see [CustomAlarm]); also read as [Repo.customAlarms]. */
    var customAlarms: List<CustomAlarm>
        get() = CustomAlarms.parse(str(CustomAlarms.KEY, ""))
        set(v) {
            p.edit().putString(CustomAlarms.KEY, CustomAlarms.format(v)).apply()
            Repo.customAlarms.value = v
        }

    /** Shift light: at [shiftRpm] the screen edges flash, or the lights have run together at the top (see [shiftStyle]). */
    var shiftLight: Boolean
        get() = p.getBoolean("shiftLight", false)
        set(v) = p.edit().putBoolean("shiftLight", v).apply()
    var shiftRpm: Int
        // until the driver sets it: a little under this engine's redline when it is known
        get() = p.getInt("shiftRpm", Repo.engineProfile.value.redlineRpm?.let { it - 200 } ?: 6300)
        set(v) = p.edit().putInt("shiftRpm", v).apply()
    var shiftStyle: ShiftStyle
        get() = ShiftStyle.of(str("shiftStyle", ShiftStyle.EDGES.id))
        set(v) = p.edit().putString("shiftStyle", v.id).apply()

    /** Car with driver and fuel, kg: for the "dyno" power estimate. */
    var massKg: Int
        get() = p.getInt("massKg", 1550)
        set(v) = p.edit().putInt("massKg", v).apply()

    /** Odometer the user typed in, and the app's own trip total at that moment (km). */
    var odoBaseKm: Double
        get() = p.getFloat("odoBase", -1f).toDouble()
        set(v) = p.edit().putFloat("odoBase", v.toFloat()).apply()
    var odoBaseTripsKm: Double
        get() = p.getFloat("odoBaseTrips", 0f).toDouble()
        set(v) = p.edit().putFloat("odoBaseTrips", v.toFloat()).apply()

    /** Engine running hours the app has counted (plus what the user set), for oil changes by hours. */
    /** When the engine was last switched off (for how long the car stood before a resting reading). */
    var lastEngineOffMs: Long
        get() = p.getLong("lastEngineOffMs", 0L)
        set(v) = p.edit().putLong("lastEngineOffMs", v).apply()

    var engineHours: Double
        get() = p.getFloat("engineHours", 0f).toDouble()
        set(v) = p.edit().putFloat("engineHours", v.toFloat()).apply()

    /** Maintenance items as JSON (see Maintenance). */
    var maintenance: String
        get() = str("maintenance", "")
        set(v) = putStr("maintenance", v)

    /** IAM readings worth keeping (start of each drive), JSON list. */
    var iamLog: String
        get() = str("iamLog", "[]")
        set(v) = putStr("iamLog", v)

    /** Per ROM id: the IAM constants read from it, or that the reads were refused (EcuService.readRomIam), JSON object. */
    var romIamCache: String
        get() = str("romIamCache", "{}")
        set(v) = putStr("romIamCache", v)

    /** Per ROM id the definitions don't know: the extended addresses RomProbe found on that ECU, or why none (JSON object). */
    var romProbe: String
        get() = str("romProbe", "{}")
        set(v) = putStr("romProbe", v)

    /** Acceleration runs, JSON list (newest first). */
    var perfRuns: String
        get() = str("perfRuns", "[]")
        set(v) = putStr("perfRuns", v)

    /** Laps of the lap timer, JSON list (oldest first). */
    var perfLaps: String
        get() = str("perfLaps", "[]")
        set(v) = putStr("perfLaps", v)

    /** Intervals the acceleration runs are timed on, "0-100,100-150,…" (km/h; 0 = from a standstill). */
    var perfIntervals: String
        get() = str("perfIntervals", "0-60,0-100,0-150,0-200,60-100,80-120,100-150,100-200")
        set(v) = putStr("perfIntervals", v)

    /** What new runs are marked with for the series: the fuel or the mod ("98", "присадка"), and a free note (passengers). */
    var perfLabel: String
        get() = str("perfLabel", "")
        set(v) = putStr("perfLabel", v)
    var perfNote: String
        get() = str("perfNote", "")
        set(v) = putStr("perfNote", v)

    /** Spool tests, JSON list (newest first). */
    var perfSpool: String
        get() = str("perfSpool", "[]")
        set(v) = putStr("perfSpool", v)

    /** What the kept dyno pulls were driven in, JSON list (newest first); their samples are files (see DynoStore). */
    var perfDyno: String
        get() = str("perfDyno", "[]")
        set(v) = putStr("perfDyno", v)

    /** Lap timer start/finish line "lat,lon", "" = not set. */
    var lapLine: String
        get() = str("lapLine", "")
        set(v) = putStr("lapLine", v)

    /** Bluetooth tyre pressure sensors. */
    var tpms: Boolean
        get() = p.getBoolean("tpms", false)
        set(v) = p.edit().putBoolean("tpms", v).apply()
    var tpmsMinBar: Float
        get() = p.getFloat("tpmsMin", 1.8f)
        set(v) = p.edit().putFloat("tpmsMin", v).apply()
    /** Sensor address → wheel (FL, FR, RL, RR) where the user moved one, JSON object. */
    var tpmsWheels: String
        get() = str("tpmsWheels", "{}")
        set(v) = putStr("tpmsWheels", v)

    /** The wheels' own sensors as learned on the road (service.TyreWheels): wheel → sensor address, JSON object. */
    var tpmsOwn: String
        get() = str("tpmsOwn", "{}")
        set(v) = putStr("tpmsOwn", v)

    /** Head unit tilt sensor zero: gravity at rest "x,y,z", "" = not calibrated. */
    var tiltZero: String
        get() = str("tiltZero", "")
        set(v) = putStr("tiltZero", v)

    /** What a USB adapter turned out to be in "Auto": ELM327 speed, 0 = KKL, null = not asked yet. */
    fun usbKind(id: String): Int? = if (p.contains("usb:$id")) p.getInt("usb:$id", 0) else null
    fun setUsbKind(id: String, baud: Int) = p.edit().putInt("usb:$id", baud).apply()

    /** The K-line address the engine unit answered at last, see [kg.forester.sg.ssm.EngineAddr]. */
    var engineAddr: Int
        get() = p.getInt("engineAddr", kg.forester.sg.ssm.SsmClient.ECU)
        set(v) = p.edit().putInt("engineAddr", v).apply()

    /** The DTR/RTS combination a KKL cable ("VID:PID") got the ECU's answer on (KklTransport's list), null = none yet. */
    fun kklLines(id: String): Int? = if (p.contains("kklLines:$id")) p.getInt("kklLines:$id", 0) else null
    fun setKklLines(id: String, mode: Int) = p.edit().putInt("kklLines:$id", mode).apply()

    /**
     * The DTR/RTS levels of a plain KKL cable picked by hand: an index of KklTransport's list (0 both on, 1 both off, 2
     * DTR only, 3 RTS only), -1 found by the app. For the cars whose ABS and DCCD go into the service mode as the cable
     * is opened (MM4VK3FK, EDM Impreza STi 2007: nothing but the engine is asked, only the two levels come up).
     */
    var kklLevels: Int
        get() = p.getInt("kklLevels", -1).takeIf { it in 0..3 } ?: -1
        set(v) = p.edit().putInt("kklLevels", v).apply()

    /**
     * «Бережное подключение»: on a car that has answered SSM2 (lastRomId) no other protocol is checked (no SSM1 probes,
     * no DTR/RTS cycling, no ELM327 question on a cable known as a KKL): see service.GentleConnect.
     */
    var gentleConnect: Boolean
        get() = p.getBoolean("gentleConnect", true)
        set(v) = p.edit().putBoolean("gentleConnect", v).apply()

    /** USB devices that once answered as the SensorBox, "VID:PID" or "VID:PID/serial", comma separated. */
    var boxUsbIds: String
        get() = str("boxUsbIds", "")
        set(v) = putStr("boxUsbIds", v)

    /** Wi-Fi ELM327 address, "host:port"; almost all of them are 192.168.0.10:35000. */
    var wifiHost: String
        get() = p.getString("wifiHost", "192.168.0.10:35000")!!
        set(v) = p.edit().putString("wifiHost", v).apply()

    /** Bus the ECU is on: "kline", "can" or "auto" (K-line first, then CAN). CAN needs the OpenPort. */
    var bus: String
        get() = p.getString("bus", "auto")!!
        set(v) = p.edit().putString("bus", v).apply()

    /** OpenPort 2.0: also listen to what the units send on CAN by themselves (ssm/CanBroadcast). */
    var canListen: Boolean
        get() = p.getBoolean("canListen", false)
        set(v) = p.edit().putBoolean("canListen", v).apply()

    /**
     * Another device polls the ECU on the same K-line all the time (a Blitz gauge on an OBD splitter): the app sends
     * nothing on it (no init, no line hold, no ELM probe) and shows what that device asks for (KLineTransport.listenOnly).
     */
    var lineShared: Boolean
        get() = p.getBoolean("lineShared", false)
        set(v) = p.edit().putBoolean("lineShared", v).apply()

    /** OBD-II on CAN: the make's own parameters from a downloaded OBDb set (ssm/Obdb), shown on «Датчики». */
    var obdbOn: Boolean
        get() = p.getBoolean("obdbOn", false)
        set(v) = p.edit().putBoolean("obdbOn", v).apply()

    /** The OBDb set picked for this car ("Toyota-RAV4"); "" = the only one downloaded for the VIN's make. */
    var obdbRepo: String
        get() = p.getString("obdbRepo", "")!!
        set(v) = p.edit().putString("obdbRepo", v).apply()

    /** The header text when the ECU has not said which car it is (or the driver's own name). */
    var carTitle: String
        get() = p.getString("carTitle", "FORESTER SG5")!!
        set(v) { p.edit().putString("carTitle", v).apply(); Repo.carVersion.value++ }

    /** The driver typed the header's name himself: it stays even when the ECU says which car it is. */
    var carTitleCustom: Boolean
        // before the flag: a name that isn't one of the model presets was typed by the driver
        get() = p.getBoolean("carTitleCustom", carTitle !in setOf("FORESTER SG5", "FORESTER SH", "IMPREZA", "LEGACY", "SUBARU", ""))
        set(v) { p.edit().putBoolean("carTitleCustom", v).apply(); Repo.carVersion.value++ }
    var carSub: String
        get() = p.getString("carSub", "2003   EJ20 turbo")!!
        set(v) { p.edit().putString("carSub", v).apply(); Repo.carVersion.value++ }

    /** "at" (automatic, TCU at 0x18) or "mt" (manual: no transmission unit, no АКПП screen). */
    var gearbox: String
        get() = p.getString("gearbox", "at")!!
        set(v) { p.edit().putString("gearbox", v).apply(); Repo.carVersion.value++ }

    /** Automatic AWD layout for the split estimate: "mpt" (front-biased clutch) or "vtd" (45:55 centre diff). */
    var awd: String
        get() = p.getString("awd", "mpt")!!
        set(v) { p.edit().putString("awd", v).apply(); Repo.carVersion.value++ }

    /** 3D car on the home screen: "SG" or "SH" (see CarModels3d). */
    var car3d: String
        get() = kg.forester.sg.ui.car3dStoredId(p.getString("car3d", "SG")!!)
        set(v) { p.edit().putString("car3d", v).apply(); Repo.car3d.value = v }
    /** The driver picked the 3D car himself: the ECU's car doesn't replace it. */
    var car3dCustom: Boolean
        get() = p.getBoolean("car3dCustom", false)
        set(v) { p.edit().putBoolean("car3dCustom", v).apply(); Repo.car3dCustom.value = v }

    /** «Тип машины»: "auto" (by the ECU and the VIN), "subaru", "other" (any car on plain OBD-II, see CarKind). */
    var carKind: String
        get() = p.getString("carKind", "auto")!!
        set(v) { p.edit().putString("carKind", v).apply(); Repo.carVersion.value++ }
    /** What "auto" decided at the last connection ("subaru" / "other"), for the start before the car answers. */
    var carKindLast: String
        get() = p.getString("carKindLast", "subaru")!!
        set(v) = p.edit().putString("carKindLast", v).apply()
    /** The VIN of the last car that gave one: its make for the header, the logo and the start-up screen. */
    var lastVin: String
        get() = p.getString("lastVin", "")!!
        set(v) = p.edit().putString("lastVin", v).apply()
    /** «Логотип в шапке»: "auto" (by the car), "subaru", "custom" (own picture, [logoImage]), "none". */
    var logoMode: String
        get() = p.getString("logoMode", "auto")!!
        set(v) { p.edit().putString("logoMode", v).apply(); Repo.carVersion.value++ }
    var logoImage: String
        get() = p.getString("logoImage", "")!!
        set(v) { p.edit().putString("logoImage", v).apply(); Repo.carVersion.value++ }
    /**
     * «Экран загрузки»: "random" (a picture of [splashPool] each start, the default for whoever never picked one: it
     * was "carpulse" until 1.0-beta20), "carpulse" (the app's own picture, stays for whoever picked it), "route" (the
     * neon road picture), "subaru" (the Subaru picture of earlier versions), "car" (the car's logo), "custom" (own
     * picture, [splashImage]), "name".
     */
    var splashMode: String
        get() = p.getString("splashMode", "random")!!
        set(v) { p.edit().putString("splashMode", v).apply(); Repo.carVersion.value++ }
    var splashImage: String
        get() = p.getString("splashImage", "")!!
        set(v) { p.edit().putString("splashImage", v).apply(); Repo.carVersion.value++ }
    /** The pictures «Случайная» picks from, a comma list of ui/SplashArt ids; "" = all of them. */
    var splashPool: String
        get() = p.getString("splashPool", "")!!
        set(v) { p.edit().putString("splashPool", v).apply(); Repo.carVersion.value++ }
    /** The picture the last start showed: the next one is another. */
    var splashLast: String
        get() = p.getString("splashLast", "")!!
        set(v) { p.edit().putString("splashLast", v).apply() }
    /**
     * «Сцена» behind the 3D car: "classic", "night", "auto" (see data/SceneMath.kt SceneStyle). A new install has "auto"
     * from its first start (init, beside «Графит»); unset is every other install's classic scene.
     */
    var car3dScene: String
        get() = p.getString("car3dScene", null) ?: SceneStyle.initial(null, newInstall = false).id
        set(v) { p.edit().putString("car3dScene", v).apply(); SceneSettings.style.value = SceneStyle.of(v) }
    /** «Навигация в виджете»: "auto", "button", "never" (see data/NavFace.kt). */
    var navFace: String
        get() = p.getString("navFace", "auto")!!
        set(v) { p.edit().putString("navFace", v).apply(); SceneSettings.navFace.value = NavFace.Mode.of(v) }

    /** The ROM ID of the last ECU: another one = another car (its own boost, MAF and load scales). */
    var lastRomId: String
        get() = p.getString("lastRomId", "")!!
        set(v) = p.edit().putString("lastRomId", v).apply()

    /** «Цвет предупреждений» as ARGB; 0 = the theme's orange (ui.WarnColor). */
    var warnColor: Long
        get() = p.getLong("warnColor", 0L)
        set(v) = p.edit().putLong("warnColor", v).apply()

    /** The ROM id of a pre-1999 unit that answered SSM1 on a USB cable: the next connection reads it straight away. */
    var ssm1Rom: String
        get() = p.getString("ssm1Rom", "")!!
        set(v) = p.edit().putString("ssm1Rom", v).apply()

    /** The home cards a pre-1999 unit fills (SsmP1Defs.homeCards), as of its last connection; empty: another ECU. */
    var oldUnitCards: List<String>
        get() = p.getString("oldUnitCards", "")!!.split(',').filter { it.isNotEmpty() }
        set(v) { if (v != oldUnitCards) p.edit().putString("oldUnitCards", v.joinToString(",")).apply(); Repo.oldUnitCards.value = v }

    /** The car on the sports ECU (CanEcu) is a turbo: boost was seen once; a Link says nothing about its engine. */
    var linkTurbo: Boolean
        get() = p.getBoolean("linkTurbo", false)
        set(v) = p.edit().putBoolean("linkTurbo", v).apply()

    /** Injector flow, cc/min, for the fuel count without a MAF (a Link car's injectors are rarely stock); 0 = by the engine. */
    var injectorCc: Int
        get() = p.getInt("injectorCc", 0)
        set(v) = p.edit().putInt("injectorCc", v).apply()

    /** «Доработки машины» (see [CarMods]); read by the rules on every sample, so kept parsed. */
    @Volatile private var carModsCache: CarMods? = null
    var carMods: CarMods
        get() = carModsCache ?: CarMods.parse(p.getString("carMods", "")!!).also { carModsCache = it }
        set(v) { carModsCache = v; p.edit().putString("carMods", v.encode()).apply() }

    /** Injector opening time (dead time) at 14 V, ms, for the same count; 0 = the usual 0.6 (see FuelCalc.deadTimeMs). */
    var injectorDeadMs: Float
        get() = p.getFloat("injectorDeadMs", 0f)
        set(v) = p.edit().putFloat("injectorDeadMs", v).apply()

    /** Engine displacement, litres: for the fuel count by the manifold pressure (no MAF, no injection time) and for an EJ whose ECU tells no size; 0 = by the ECU or 2.0. */
    var engineLitres: Float
        get() = p.getFloat("engineLitres", 0f)
        set(v) { p.edit().putFloat("engineLitres", v).apply(); Repo.carVersion.value++ }

    /** Body colour of the 3D car (see CarPaints). */
    var carPaint: String
        get() = p.getString("carPaint", "chameleon")!!
        set(v) { p.edit().putString("carPaint", v).apply(); Repo.carPaint.value = v }

    /** What this app last wrote as another make's home layout (see OtherLayoutMark); "" = nothing. */
    var otherLayoutMark: String
        get() = p.getString("otherLayoutMark", "")!!
        set(v) { p.edit().putString("otherLayoutMark", v).apply() }

    /** Home screen cards (see HomeLayout), "" = factory layout. */
    var homeTiles: String
        get() = p.getString("homeTiles", "")!!
        set(v) { p.edit().putString("homeTiles", v).apply(); Repo.homeTiles.value = v }

    /** Keep polling, fuel counting and logging when the app is not on screen (the service outlives the UI). */
    var backgroundWork: Boolean
        get() = p.getBoolean("backgroundWork", true)
        set(v) { p.edit().putBoolean("backgroundWork", v).apply() }

    /** «Не гасить экран»: while the app is on the screen it doesn't go dark or lock, like a navigator (MainActivity). */
    var keepScreenOn: Boolean
        get() = p.getBoolean("keepScreenOn", true)
        set(v) { p.edit().putBoolean("keepScreenOn", v).apply(); Repo.keepScreenOn.value = v }

    /**
     * The header's own icons: the mobile network (MobileSignal) and up to three app slots (TopIcons). Before, only a
     * count of the side panel's first launch buttons («topShortcuts»): read as those positions until a slot is set.
     * The count is still written, for an older version put back over this one.
     */
    var topIcons: TopIcons
        get() = TopIcons(
            p.getBoolean("topMobile", false),
            if (p.contains("topApps")) TopIcons.parse(p.getString("topApps", "").orEmpty()) else TopIcons.legacy(p.getInt("topShortcuts", 0),
                // the launch buttons once loaded (MainActivity): before that the settings' rows cap them (TopIcons.capped)
                kg.forester.sg.data.Shortcuts.list.value.size.takeIf { it > 0 } ?: TopIcons.MAX_APPS),
            p.getBoolean("topCharge", false),
        )
        set(v) {
            p.edit().putBoolean("topMobile", v.mobile).putBoolean("topCharge", v.charge).putString("topApps", TopIcons.format(v.slots)).putInt("topShortcuts", v.slots.size).apply()
            Repo.topIcons.value = v
        }

    /** Start the service when the head unit / phone starts or wakes up (ACC on). */
    var autostartService: Boolean
        get() = p.getBoolean("autostartService", !phone)
        set(v) { p.edit().putBoolean("autostartService", v).apply() }

    /** How fast each downloaded voice makes its sound on this device (service.SpeechRtf): "voice=rtf;…". */
    var speechRtf: String
        get() = p.getString("speechRtf", "")!!
        set(v) = p.edit().putString("speechRtf", v).apply()

    /** An ACC on/off broadcast has come on this device: a car head unit (service.HeadUnitSign). */
    var accSeen: Boolean
        get() = p.getBoolean("accSeen", false)
        set(v) { p.edit().putBoolean("accSeen", v).apply() }

    /** Also bring the app on screen then (needs "display over other apps" on Android 10+). */
    var autostartApp: Boolean
        get() = p.getBoolean("autostartApp", false)
        set(v) { p.edit().putBoolean("autostartApp", v).apply() }

    /** Bring the app to the front once the engine runs after a wake (service.EngineStartFront): for a remote start's dark cranking. */
    var openOnEngineStart: Boolean
        get() = p.getBoolean("openOnEngineStart", false)
        set(v) { p.edit().putBoolean("openOnEngineStart", v).apply() }

    /** App the mini-map opens on a tap: a package, or "" for the "Навигатор" shortcut. */
    var mapApp: String
        get() = p.getString("mapApp", "")!!
        set(v) { p.edit().putString("mapApp", v).apply() }

    /** The «Карта с маршрутом» card's zoom (13…19) and turning (north up), the same on every screen that shows it. */
    var mapCardZoom: Float
        get() = p.getFloat("mapCardZoom", 16f).coerceIn(13f, 19f)
        set(v) { p.edit().putFloat("mapCardZoom", v.coerceIn(13f, 19f)).apply() }
    var mapCardNorth: Boolean
        get() = p.getBoolean("mapCardNorth", false)
        set(v) { p.edit().putBoolean("mapCardNorth", v).apply() }

    /** Daily backup into Download/CarPulse (see Backup). */
    var autoBackup: Boolean
        get() = p.getBoolean("autoBackup", true)
        set(v) { p.edit().putBoolean("autoBackup", v).apply() }

    var lastAutoBackupMs: Long
        get() = p.getLong("lastAutoBackupMs", 0L)
        set(v) { p.edit().putLong("lastAutoBackupMs", v).apply() }

    /** Layout of any editable screen (see Board), by its settings key. */
    fun board(key: String) = p.getString(key, "")!!
    fun setBoard(key: String, v: String) { p.edit().putString(key, v).apply(); Repo.boardFlow(key).value = v }

    /** A plain text setting by its key: the own presets and each board's layout before a preset (see PresetStore). */
    fun text(key: String): String = p.getString(key, "")!!
    fun setText(key: String, v: String) = p.edit().putString(key, v).apply()

    /** The cluster route's destination (Place.format, "" = none), kept so the route comes back after a restart. */
    var navDest: String
        get() = p.getString("navDest", "")!!
        set(v) { p.edit().putString("navDest", v).apply() }

    /** The last places driven to, newest first, one Place.format per line. */
    var navRecent: String
        get() = p.getString("navRecent", "")!!
        set(v) { p.edit().putString("navRecent", v).apply() }

    /** Also send the destination to the navigator, so it guides along the same way. */
    var navHandoff: Boolean
        get() = p.getBoolean("navHandoff", true)
        set(v) { p.edit().putBoolean("navHandoff", v).apply() }

    /** 3D car + dials block: 0 hidden, 1 normal, 2 large, 3 huge. */
    var clusterSize: Int
        get() = p.getInt("clusterSize", 1)
        set(v) { p.edit().putInt("clusterSize", v).apply(); Repo.clusterSize.value = v }

    /** The click of the menu's buttons (service/TapSound). */
    var buttonSound: Boolean
        get() = p.getBoolean("buttonSound", true)
        set(v) { p.edit().putBoolean("buttonSound", v).apply(); kg.forester.sg.service.TapSound.setEnabled(v) }

    /** How loud that click is, while it is on. */
    var buttonSoundLevel: kg.forester.sg.service.TapLevel
        get() = kg.forester.sg.service.TapLevel.of(p.getString("buttonSoundLevel", null))
        set(v) { p.edit().putString("buttonSoundLevel", v.id).apply(); kg.forester.sg.service.TapSound.setLevel(v) }

    /** Interface colour theme: an ui.AccentTheme id or "custom:RRGGBB". */
    /** The look of the interface (ui/Palette); the hue is [accentTheme], kept when the look changes. */
    var uiTheme: String
        get() = p.getString("uiTheme", kg.forester.sg.ui.Palette.NEON.id)!!
        set(v) { p.edit().putString("uiTheme", v).apply(); kg.forester.sg.ui.C.applyPalette(v) }

    var accentTheme: String
        get() = p.getString("accentTheme", "violet")!!
        set(v) { p.edit().putString("accentTheme", v).apply(); kg.forester.sg.ui.C.applyTheme(v) }

    /** Gauge designs (see DialStyles), separately for the tachometer and the speedometer. */
    var tachStyle: String
        get() = p.getString("tachStyle", "neon")!!
        set(v) { p.edit().putString("tachStyle", v).apply(); Repo.dialStyles.value = v to speedoStyle }

    var speedoStyle: String
        get() = p.getString("speedoStyle", "neon")!!
        set(v) { p.edit().putString("speedoStyle", v).apply(); Repo.dialStyles.value = tachStyle to v }

    /** Generated data instead of the car, to look at the screens. */
    /**
     * Demo data instead of the car: only until the app is restarted, never saved. Kept in the preferences it came
     * back on its own (a restart, Android restoring a backup after a reinstall) and people took the made-up drive
     * for their car.
     */
    var demo: Boolean
        get() = Repo.demoOn.value
        set(v) { Repo.demoOn.value = v }

    /** The first-start question (model and adapter) was answered. */
    var setupDone: Boolean
        get() = p.getBoolean("setupDone", false)
        set(v) = p.edit().putBoolean("setupDone", v).apply()

    /** Raw adapter exchange log for testers (logs/ssm_trace.txt). */
    var traceEnabled: Boolean
        get() = p.getBoolean("trace", false)
        set(v) { p.edit().putBoolean("trace", v).apply(); kg.forester.sg.ssm.SsmTrace.enabled = v }

    /** Interface scale in percent, 0 = automatic (fit a 1280×720-like layout). */
    /** «Мощность магнитолы»: auto, low, mid, high. */
    /** The language of the screens, [I18n.RU] or [I18n.EN]. */
    var language: String
        get() = p.getString("language", I18n.RU) ?: I18n.RU
        set(v) { p.edit().putString("language", v).apply() }

    var tierChoice: String
        get() = p.getString("tierChoice", "auto") ?: "auto"
        set(v) { p.edit().putString("tierChoice", v).apply(); DeviceTier.choiceChanged() }

    /** The GPU's name, asked once per firmware ([gpuBuild]). */
    var gpuName: String?
        get() = p.getString("gpuName", null)
        set(v) { p.edit().putString("gpuName", v).apply() }
    var gpuBuild: String
        get() = p.getString("gpuBuild", "") ?: ""
        set(v) { p.edit().putString("gpuBuild", v).apply() }

    /** «Размер текста», percent of the design's: text only, the rest of the interface stays. */
    /** «Единицы расстояния»: what the driver sees; everything stays stored in metric (see [DistanceUnits]). */
    var distanceUnit: String
        get() = p.getString("distanceUnit", DistanceUnits.KM) ?: DistanceUnits.KM
        set(v) { p.edit().putString("distanceUnit", v).apply(); DistanceUnits.miles = v == DistanceUnits.MI }

    /** «Давление» in bar; kept and logged in kPa all the same. The own alarms on a pressure get their line in the new unit. */
    var pressureBar: Boolean
        get() = p.getBoolean("pressureBar", false)
        set(v) {
            if (v == pressureBar) return
            p.edit().putBoolean("pressureBar", v).apply()
            DistanceUnits.bar = v
            val kpa = Repo.rrAvailable.value.filter { DistanceUnits.kindOf(it.unitsRu) == DistanceUnits.Kind.PRESSURE }.map { "rr:" + it.id }.toSet()
            customAlarms = CustomAlarms.inPressureUnit(customAlarms, v) { DistanceUnits.kindOfMetric(it) == DistanceUnits.Kind.PRESSURE || it in kpa }
        }

    /** «Смесь»: lambda instead of AFR where the mixture is shown; kept and logged in AFR all the same (see [Mixture]). */
    var mixtureLambda: Boolean
        get() = p.getBoolean("mixtureLambda", false)
        set(v) { p.edit().putBoolean("mixtureLambda", v).apply(); Mixture.lambda = v }

    /** «IAM»: the scale it is shown on; kept and logged from 0 to 1 all the same (see [IamScale]). */
    var iamScale: String
        get() = p.getString("iamScale", IamScale.ECU) ?: IamScale.ECU
        set(v) { p.edit().putString("iamScale", v).apply(); IamScale.mode = v; iamAlarms() }

    /** The last connected ECU keeps its IAM as a whole number to 16. */
    var iamEcu16: Boolean
        get() = p.getBoolean("iamEcu16", false)
        set(v) { if (v != iamEcu16) p.edit().putBoolean("iamEcu16", v).apply(); IamScale.ecu16 = v; iamAlarms() }

    /** The own alarms on the IAM get their line on the scale it is shown on now. */
    private fun iamAlarms() {
        val old = customAlarms
        val now = CustomAlarms.inIamScale(old, IamScale.sixteen)
        if (now != old) customAlarms = now
    }

    var textScale: Int
        get() = p.getInt("textScale", 100)
        set(v) { p.edit().putInt("textScale", v.coerceIn(80, 150)).apply(); Repo.textScale.value = v.coerceIn(80, 150) }
    /** [kg.forester.sg.ssm.RomRaider.CARBERRY_VE] was ticked by itself: unticking it stays. */
    var carberryVeTicked: Boolean
        get() = p.getBoolean("carberryVeTicked", false)
        set(v) = p.edit().putBoolean("carberryVeTicked", v).apply()
    /** «Показывать результаты замеров»: a banner and voice for each run caught by itself; off, they only go to Замеры. */
    var perfResults: Boolean
        get() = p.getBoolean("perfResults", false)
        set(v) = p.edit().putBoolean("perfResults", v).apply()
    /** «Поправка оценки масла», °C: added to the estimated oil temperature only. */
    var oilCorrection: Int
        get() = p.getInt("oilCorrection", 0)
        set(v) { p.edit().putInt("oilCorrection", v.coerceIn(-15, 15)).apply() }
    var uiScale: Int
        get() = p.getInt("uiScale", 0)
        set(v) { p.edit().putInt("uiScale", v).apply(); Repo.uiScale.value = v }

    /** The one-time reset of a percent from before the sizes went by the panel is done (see migrateScale). */
    var scaleMigrated: Boolean
        get() = p.getBoolean("scaleMigrated", false)
        set(v) { p.edit().putBoolean("scaleMigrated", v).apply() }
    /** That reset took place and the driver hasn't been told yet. */
    var scaleResetNotice: Boolean
        get() = p.getBoolean("scaleResetNotice", false)
        set(v) { p.edit().putBoolean("scaleResetNotice", v).apply() }
    /** The prompt for the diagonal was shown and closed, or the first setup asked. */
    var inchesAsked: Boolean
        get() = p.getBoolean("inchesAsked", false)
        set(v) { p.edit().putBoolean("inchesAsked", v).apply() }

    /**
     * Whether the car has a turbo, for the factory «Динамика» on a small screen: written once per connection when it
     * begins (see HomeLayout.carHasTurbo), kept for the next start, so the screen doesn't change in a drive.
     */
    /** The ROM ID real boost was last seen on: a ROM nobody knows is a turbo from the next connection on, too. */
    var boostRom: String
        get() = p.getString("boostRom", "") ?: ""
        set(v) = p.edit().putString("boostRom", v).apply()

    /** OBD-II PID 0B's scale per car as the engine-off evidence settled it (ObdScaleMemo's text). */
    var obdMapScales: String
        get() = p.getString("obdMapScales", "") ?: ""
        set(v) = p.edit().putString("obdMapScales", v).apply()

    /** What each ELM327 and the car on it are known for (ssm.ObdLinkMemo): the protocol, what was refused. */
    var obdLinks: String
        get() = p.getString("obdLinks", "") ?: ""
        set(v) = p.edit().putString("obdLinks", v).apply()

    var carTurbo: Boolean
        get() = p.getBoolean("carTurbo", true)
        set(v) { p.edit().putBoolean("carTurbo", v).apply(); Repo.carTurbo.value = v }

    /** What is known of another make's turbo (see [OtherTurbo]). */
    val otherTurbo: OtherTurbo
        get() = OtherTurbo.parse(p.getString("otherTurbo", "") ?: "")

    private val turboLock = Any()

    /**
     * The one way to change [otherTurbo]: read, change and write under one lock, since the car-kind watcher, the engine
     * guard and a new connection all write it. Returns the new value.
     */
    fun updateOtherTurbo(f: (OtherTurbo) -> OtherTurbo): OtherTurbo = synchronized(turboLock) {
        val old = otherTurbo
        val new = f(old)
        if (new != old) p.edit().putString("otherTurbo", new.format()).apply()
        new
    }

    /** The screen's diagonal in inches as the driver told it; 0 = not told. */
    var screenInches: Float
        get() = p.getFloat("screenInches", 0f)
        set(v) { p.edit().putFloat("screenInches", v).apply(); Repo.screenInches.value = v }

    /** The row of the trip going on now; 0 when none is, or it isn't saved yet. After a restart: the trip the app was stopped in. */
    var currentTripId: Long
        get() = p.getLong("tripId", 0)
        set(v) = p.edit().putLong("tripId", v).apply()

    /** The car of that trip (TripTracker.carKey): it goes on after a restart only in the same one. */
    var tripCar: String
        get() = p.getString("tripCar", "")!!
        set(v) = p.edit().putString("tripCar", v).apply()

    /** The counters А and Б ([TripMeter]) as JSON; empty: not begun yet. */
    var tripMeterA: String
        get() = str("tripMeterA", "")
        set(v) = p.edit().putString("tripMeterA", v).apply()
    var tripMeterB: String
        get() = str("tripMeterB", "")
        set(v) = p.edit().putString("tripMeterB", v).apply()
    /** What «Информация о поездке» shows: "trip", "a" or "b". */
    var tripMeterShown: String
        get() = str("tripMeterShown", "trip")
        set(v) = p.edit().putString("tripMeterShown", v).apply()
}

/** Process-wide state shared between the service and the UI. */
object Repo {
    lateinit var db: Db
    lateinit var settings: Settings

    val link = MutableStateFlow(LinkState.NO_CABLE)
    /** Until when (Mono.ms()) a lost link keeps the last values: a mute ECU being brought back (see LINK_RECOVERY_MS). */
    val linkHoldUntil = MutableStateFlow(0L)

    /** A mute ECU is being brought back in place (EcuService.recoverMute): what the header says while the values are [stale]. */
    val linkRecovering = MutableStateFlow(false)

    /** When the last sample came and how often they come on this link; fed by EcuService.onSnapshot. */
    val sampleAge = SampleAge()

    /**
     * The values on the screens are the last ones and no longer of now ([SampleAge]), with the link still up: the cards are
     * dimmed, the voice says so. False with the next sample, and once the values are wiped (dashes are not old).
     */
    val stale = MutableStateFlow(false)
    /**
     * The fuel sender the ECU reports, marked by hand in the settings: the litres in the tank now (a point at its
     * present reading, see FuelSensorCal.mark), or a negative value to forget the points; taken by the trip tracker.
     */
    val fuelSenderMark = MutableStateFlow<Double?>(null)
    /** The ECU sender's points marked by hand (reading, litres), as the trip tracker last saw them. */
    val fuelSenderMarks = MutableStateFlow<List<Pair<Double, Double>>>(emptyList())
    val linkMessage = MutableStateFlow("")
    val ecuInit = MutableStateFlow<EcuInit?>(null)
    /** What is normal for this engine (RulesHost.profile), for the rev scales and the shift light. */
    val engineProfile = MutableStateFlow(kg.forester.sg.ssm.EngineProfiles.GENERIC)
    /** The init as the ECU sent it, before the bits turned on by hand (EcuCaps). */
    val ecuInitRaw = MutableStateFlow<EcuInit?>(null)
    /** Bumped when those bits change: the connection starts over with them. */
    val capsVersion = MutableStateFlow(0)
    val live = MutableStateFlow(EcuSnapshot())
    val gps = MutableStateFlow<GpsFix?>(null)
    /** Why there is no GPS position ("" = there is one), for the GPS card and the mini-map. */
    val gpsStatus = MutableStateFlow("")
    /** Satellites used in the fix and seen, from GnssStatus (the header's satellite icon); 0 to 0 before the first report. */
    val gnssSats = MutableStateFlow(0 to 0)
    val trip = MutableStateFlow(TripState())
    /** The gas system (ГБО) is turned on (see [Settings.lpgEnabled]). */
    val lpgOn = MutableStateFlow(false)
    /** Bumped when the driver picks another fuel by hand («Авто / Всегда бензин / Всегда газ»). */
    val lpgVersion = MutableStateFlow(0)
    val dataVersion = MutableStateFlow(0L) // bump to make screens re-query the DB
    val logFile = MutableStateFlow<String?>(null)
    /** The defogger button's own file while it is written (service.DefogLog, uxfix #19). */
    val defogLogFile = MutableStateFlow<String?>(null)

    /**
     * Last ~60 s of samples for the live charts: the stream's 7-15 a second, all of them. About half a kilobyte each,
     * 0.6 MB in all, which a 1 GB unit has.
     */
    val history = SampleLog<EcuSnapshot>(1200)
    val tcuInit = MutableStateFlow<EcuInit?>(null)
    /** The engine unit runs the transmission too ([kg.forester.sg.ssm.TcuParams.inEngine]) and keeps its codes among its own. */
    val tcuShared = MutableStateFlow(false)
    val tcu = MutableStateFlow<TcuSnapshot?>(null)
    val tcuHistory = SampleLog<TcuSnapshot>(600)
    val tcuStatus = MutableStateFlow("АКПП: ожидание")
    val battery = MutableStateFlow(BatteryState())
    val knock = MutableStateFlow(KnockStats())
    val navPosition = MutableStateFlow("left")
    val miniPlayer = MutableStateFlow("bottom")
    val navMenu = MutableStateFlow(NavMenu.FACTORY)
    val carousel = MutableStateFlow<List<String>>(emptyList())
    val freeGrid = MutableStateFlow("10x6")
    val bottomBar = MutableStateFlow("")
    val topBar = MutableStateFlow("")
    val slotVersion = MutableStateFlow(0)
    val customVersion = MutableStateFlow(0)
    /** Bumped when the driver's own RomRaider files or their roles change: the polled parameters are chosen again. */
    val defsVersion = MutableStateFlow(0)
    /** VIN read from the ECU at connect ("" = not available). */
    val vin = MutableStateFlow("")
    /** Another car's engine unit by OBD mode 09: its name and calibration id ("ECM-EngineControl · CALID …"), "" = unknown. */
    val obdEcu = MutableStateFlow("")
    val uiScale = MutableStateFlow(0)
    val textScale = MutableStateFlow(100)
    val screenInches = MutableStateFlow(0f)
    val carTurbo = MutableStateFlow(true)
    val car3d = MutableStateFlow("SG")
    val car3dCustom = MutableStateFlow(false)
    val carPaint = MutableStateFlow("chameleon")
    val homeTiles = MutableStateFlow("")
    val driveTiles = MutableStateFlow("")
    val myTiles = MutableStateFlow("")
    val tcuTiles = MutableStateFlow("")
    val fuelTiles = MutableStateFlow("")
    fun boardFlow(key: String) = when (key) {
        "driveTiles" -> driveTiles
        "myTiles" -> myTiles
        "tcuTiles" -> tcuTiles
        "fuelTiles" -> fuelTiles
        else -> homeTiles
    }
    /** tachometer style id to speedometer style id */
    val dialStyles = MutableStateFlow("neon" to "neon")
    val clusterSize = MutableStateFlow(1)
    val keepScreenOn = MutableStateFlow(true)
    val topIcons = MutableStateFlow(TopIcons())
    /** Counts the times the Fast Poll switch was turned on: «try once more» for what the running service has learnt against the stream. */
    val fastPollRetry = MutableStateFlow(0)
    /** The one-time note that «Быстрый опрос» is off on this car because of the ABS and DCCD lamps ([Settings.lampCare]). */
    val lampNote = MutableStateFlow(false)
    val carVersion = MutableStateFlow(0)
    /** How many parameters the ECU is polled for (fewer than all = some are not supported). */
    val pollAddresses = MutableStateFlow(0)
    /** When the engine unit, and the transmission's, last answered: how often the values really come (see RateMeter). */
    val ecuRate = kg.forester.sg.service.RateMeter()
    val tcuRate = kg.forester.sg.service.RateMeter(256, 600_000L)
    /** What the connected engine and transmission units can give from the RomRaider list. */
    val rrAvailable = MutableStateFlow<List<kg.forester.sg.ssm.RrParam>>(emptyList())
    /** Latest values of the ticked parameters, by id. */
    val rrValues = MutableStateFlow<Map<String, Double>>(emptyMap())
    /** Extended parameters of this ROM found not to be what the base says (service.RomTrust): no values, the screens say why. */
    val rrDistrust = MutableStateFlow<Set<String>>(emptySet())
    /** Ticked parameters that are being read now (the rest are not supported or answered nothing). */
    val rrPolled = MutableStateFlow<List<kg.forester.sg.ssm.RrParam>>(emptyList())
    val watchVersion = MutableStateFlow(0)
    /** RomRaider parameters the app itself needs (IAM, knock corrections, target boost, VDC G sensor…). */
    val internalWatch = MutableStateFlow<Set<String>>(emptySet())
    val guard = MutableStateFlow(kg.forester.sg.service.GuardState())
    val peaks = MutableStateFlow(kg.forester.sg.service.Peaks())
    /** What the units last said about trouble codes (see [kg.forester.sg.service.CodeWatch]); null: not known. */
    val checkEngine = MutableStateFlow<kg.forester.sg.service.CheckEngine?>(null)
    /** A screen asked for from inside a card or the header: its name in MainActivity's Screen, with a stamp so the same one can be asked twice. */
    val openScreen = MutableStateFlow<Pair<Long, String>?>(null)
    val motion = MutableStateFlow(kg.forester.sg.service.MotionState())
    val perf = MutableStateFlow(kg.forester.sg.service.PerfState())
    /** The dyno is on the screen: a pull is polled fast (see kg.forester.sg.service.DynoPoll). */
    val dynoTab = MutableStateFlow(false)
    /** «Динамика» is on the screen: a fragile ECU's stream is interrupted less (StreamCare.TCU_GAP_GRAPHS_MS). */
    val graphsShown = MutableStateFlow(false)
    /** How many things on the screen show the transmission's fast values (lock-up, slip, the clutch of the all-wheel drive): it is read often for them. */
    val tcuShown = MutableStateFlow(0)
    /** The same for the gear and the selector: a shift is read sooner for them (TcuCalm). */
    val gearShown = MutableStateFlow(0)
    val tyres = MutableStateFlow<Map<String, kg.forester.sg.service.TyreReading>>(emptyMap())
    val shift = MutableStateFlow(ShiftNow())
    /** The floating widgets ([Settings.floats]) and whether they are shown. */
    val floats = MutableStateFlow<List<FloatCfg>>(emptyList())
    val floatsOn = MutableStateFlow(true)
    /** Lowest and highest value of each home card since the trip started, by card id. */
    val tripRange = MutableStateFlow<Map<String, Pair<Float, Float>>>(emptyMap())
    /** The same for the «Таблица» card's values that no other card keeps, as shown and by [kg.forester.sg.service.EngineGuard.tableKey]. */
    val tableRange = MutableStateFlow<Map<String, Pair<Float, Float>>>(emptyMap())
    /** The trip's average of the same values, by card id, renewed once a second (see EngineGuard.updateRange). */
    val tripAvg = MutableStateFlow<Map<String, Float>>(emptyMap())
    val maintenanceVersion = MutableStateFlow(0)
    val featureVersion = MutableStateFlow(0)
    /** The warnings switched off one by one ([Settings.alertMute]): read by every raise, so kept here rather than parsed each time. */
    val alertMute = MutableStateFlow(AlertMute())
    val nameInside = MutableStateFlow(false)
    /** The driver's own warnings ([Settings.customAlarms]), read on every sample. */
    val customAlarms = MutableStateFlow<List<CustomAlarm>>(emptyList())
    /** The ECU answers only standard OBD-II (no SSM): basic parameters, no transmission data. */
    val obdMode = MutableStateFlow(false)
    /** A pre-1999 engine unit read over SSM1 (the old Select Monitor protocol), or null. */
    val ssm1 = MutableStateFlow<kg.forester.sg.ssm.SsmP1Defs.Match?>(null)
    /** See Settings.oldUnitCards. */
    val oldUnitCards = MutableStateFlow<List<String>>(emptyList())
    /** What the automatic adapter search found, e.g. "USB 1A86:7523 → KKL". */
    val adapterFound = MutableStateFlow("")

    /** Demo mode on (see [Settings.demo]). */
    val demoOn = MutableStateFlow(false)

    /** A free layout is being edited: the bottom bar steps aside for it (see FreeFrame). */
    val freeEditing = MutableStateFlow(false)
    /** A log is open on a screen of its own: the header and the bottom bar leave their room to its charts (see LogViewer). */
    val logOpen = MutableStateFlow(false)
    /** One panel of «Датчики» has the whole screen: with [logOpen] on, the menu and the player's strip step aside too. */
    val panelWhole = MutableStateFlow(false)

    /**
     * The adapter was let go for another app (BTSSM and the like): no polling, the cable or socket closed, until
     * «Подключиться» or the next start of the app.
     */
    val adapterReleased = MutableStateFlow(false)
    /** "Auto"'s Bluetooth tries; starts over whenever the driver or the car gives a reason to try now. */
    val autoBtPause = autoBtRetryPause()

    /** «Демо Link» (adb only, till the app restarts): a made-up Link G4X on a CANable, see LinkDemo. */
    val linkDemo = MutableStateFlow(false)

    /** Logs of the acceleration runs and laps; the demo's own go to the cache and are gone with the next start. */
    lateinit var perfFiles: java.io.File
    lateinit var perfDemoFiles: java.io.File

    fun init(ctx: Context) {
        if (!::db.isInitialized) {
            // first: what tells an update from a new install, before anything below writes the settings or opens the base
            val addonSignals = kg.forester.sg.addons.Addons.signals(ctx)
            perfFiles = java.io.File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "perf")
            perfDemoFiles = java.io.File(ctx.cacheDir, "perf-demo").also { it.deleteRecursively() }
            db = Db(ctx.applicationContext)
            settings = Settings(ctx.applicationContext)
            kg.forester.sg.addons.Addons.init(ctx, addonSignals) { kg.forester.sg.ssm.SsmTrace.log(it, keep = true) }
            kg.forester.sg.addons.Addons.listen {
                featureVersion.value++
                // the gas count is the «ГБО» add-on's: off with it, back with it, the setting itself untouched
                lpgOn.value = settings.lpgEnabled && kg.forester.sg.addons.Addons.isOn(kg.forester.sg.addons.AddonCatalog.LPG)
            }
            I18n.init(ctx, settings.language)
            DeviceTier.init(ctx.applicationContext)
            // made at the first launch, whether the log upload is on or not
            Thread { DeviceId.get(ctx.applicationContext) }.start()
            // the rev scales and the shift light of the last connected engine until this drive's first sample; CarKind
            // isn't started yet, so its decision with no car answering: the driver's setting, else the last car's kind
            engineProfile.value = kg.forester.sg.ssm.EngineProfiles.seed(kg.forester.sg.ssm.EngineId.saved(ctx),
                CarKind.decide(settings.carKind, null, obd = false, ssm = false, link = false, lastOther = settings.carKindLast == "other"))
            // older versions saved it: a leftover "on" must not start the demo by itself
            ctx.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().remove("demo").apply()
            // a big JSON from the assets, not needed for the first picture: the built-in list stands in until it is read
            Thread({ BoxPresets.load(ctx.applicationContext) }, "box presets").start()
            SensorBox.load()
            Wideband.load()
            CanConfig.init(ctx.applicationContext)
            Relays.load()
            Displays.load()
            UsbScreen.load()
            AutoDisplay.load(settings.autoDisplay, settings.carTurbo)
            FuelLine.load()
            navPosition.value = settings.navPosition
            miniPlayer.value = settings.miniPlayer
            navMenu.value = settings.navMenu
            carousel.value = settings.carousel
            freeGrid.value = settings.freeGrid
            bottomBar.value = settings.bottomBar
            topBar.value = settings.topBar
            kg.forester.sg.ui.migrateScale(settings.uiScale, kg.forester.sg.isPhone(ctx), settings.scaleMigrated).let { m ->
                if (m.scale != settings.uiScale) settings.uiScale = m.scale
                settings.scaleMigrated = m.done
                if (m.notice) settings.scaleResetNotice = true
            }
            uiScale.value = settings.uiScale
            if (settings.lampCare(settings.lastRomId)) kg.forester.sg.ssm.SsmTrace.log("fast poll: off on ROM ${settings.lastRomId}, the ABS and DCCD lamps lit with it there", keep = true)
            lampNote.value = settings.lampNote
            textScale.value = settings.textScale
            DistanceUnits.miles = settings.distanceUnit == DistanceUnits.MI
            DistanceUnits.bar = settings.pressureBar
            SpeedShown.source = settings.speedSource
            SpeedShown.manualPct = settings.speedManualPct
            SpeedShown.learnt = settings.speedK.toFloat()
            Mixture.lambda = settings.mixtureLambda
            IamScale.mode = settings.iamScale
            IamScale.ecu16 = settings.iamEcu16
            screenInches.value = settings.screenInches
            carTurbo.value = settings.carTurbo
            PollRates.chosen.value = settings.pollRates
            IdleOwn.chosen.value = settings.idleOwn
            floats.value = settings.floats
            floatsOn.value = settings.floatsOn
            car3d.value = settings.car3d
            car3dCustom.value = settings.car3dCustom
            carPaint.value = settings.carPaint
            homeTiles.value = settings.homeTiles
            oldUnitCards.value = settings.oldUnitCards
            driveTiles.value = settings.board("driveTiles")
            myTiles.value = settings.board("myTiles")
            tcuTiles.value = settings.board("tcuTiles")
            fuelTiles.value = settings.board("fuelTiles")
            dialStyles.value = settings.tachStyle to settings.speedoStyle
            clusterSize.value = settings.clusterSize
            keepScreenOn.value = settings.keepScreenOn
            lpgOn.value = settings.lpgEnabled && kg.forester.sg.addons.Addons.isOn(kg.forester.sg.addons.AddonCatalog.LPG)
            topIcons.value = settings.topIcons
            alertMute.value = settings.alertMute
            // «кПа абс.» and «кПа отн.» follow «Давление: бар» since beta28: an alarm set on one before gets its line in bar
            // too, or it would wait paused for a new limit
            val own = settings.customAlarms
            val inUnit = if (DistanceUnits.bar) CustomAlarms.inPressureUnit(own, true) { it.startsWith("rr:") } else own
            if (inUnit != own) settings.customAlarms = inUnit else customAlarms.value = own
            nameInside.value = settings.nameInside
            kg.forester.sg.ui.C.applyPalette(settings.uiTheme)
            kg.forester.sg.ui.C.applyTheme(settings.accentTheme)
            kg.forester.sg.ssm.SsmTrace.enabled = settings.traceEnabled
            CustomGauges.init(ctx)
            Scales.init(ctx)
            CarKind.start(ctx)
        }
    }

    fun touch() {
        dataVersion.value = System.currentTimeMillis()
    }
}

