package kg.forester.sg.data

import androidx.compose.runtime.mutableStateOf
import kg.forester.sg.ssm.EcuSnapshot
import kotlin.math.roundToInt

/**
 * «Скорость на приборах»: which speed the driver sees. The ECU's own is what the speedometer's sensor gives, off by the
 * tyres and the final drive (746T4Z4J, 2026-12-24: «некорректно скорость показывает»). Only what is shown changes: the
 * trip already counts its distance by [Settings.speedK], and the rules, the runs and the log take the ECU's number.
 */
object SpeedShown {
    enum class Source(val id: String) {
        /** As the ECU gives it. */
        ECU("ecu"),
        /** The ECU's by a factor: the one learnt from GPS, or the driver's own. */
        CORRECTED("ecuK"),
        /** The satellites'; without a fresh fix the corrected one. */
        GPS("gps"),
    }

    /** The driver's own correction, percent. */
    const val MANUAL_MAX = 25
    /** A fix older than this is no speed of now. */
    const val GPS_FRESH_MS = 2500L
    private const val GPS_ACCURACY_M = 25f

    private val sourceState = mutableStateOf(Source.ECU)
    private val manualState = mutableStateOf<Int?>(null)
    private val learntState = mutableStateOf(1f)

    var source: Source
        get() = sourceState.value
        set(v) { sourceState.value = v }

    /** The driver's own correction, percent on top of the ECU's speed; null: the one learnt from GPS. */
    var manualPct: Int?
        get() = manualState.value
        set(v) { manualState.value = v }

    /** GPS over the ECU's speed, learnt on steady driving (TripTracker.learnSpeed). */
    var learnt: Float
        get() = learntState.value
        set(v) { learntState.value = v }

    fun of(id: String?): Source = Source.entries.firstOrNull { it.id == id } ?: Source.ECU

    /** What the ECU's speed is multiplied by for the driver. */
    val factor: Float get() = if (source == Source.ECU) 1f else manualPct?.let { 1f + it / 100f } ?: learnt

    /** The speed to show for the ECU's [ecu]; [gpsKmh] the satellites' of this moment, null without a fresh fix. */
    fun pick(ecu: Int?, gpsKmh: Float?): Int? =
        if (source == Source.GPS && gpsKmh != null) gpsKmh.roundToInt() else ecu?.let { if (source == Source.ECU) it else (it * factor).roundToInt() }

    /** The fix's speed when it is one of now: [nowMs] and the fix's arrival in elapsedRealtime. */
    fun fresh(g: GpsFix?, nowMs: Long): Float? =
        g?.takeIf { it.speedKnown && !it.network && it.accuracyM <= GPS_ACCURACY_M && it.arrivedMs > 0 && nowMs - it.arrivedMs in 0..GPS_FRESH_MS }?.speedKmh

    /** The speed to show for a sample. The clock and the fix are asked only when GPS is chosen. */
    fun kmh(e: EcuSnapshot): Int? =
        pick(e.speedKmh, if (source == Source.GPS) fresh(Repo.gps.value, android.os.SystemClock.elapsedRealtime()) else null)
}

/** The speed the driver sees for this sample (see [SpeedShown]); [EcuSnapshot.speedKmh] is the ECU's own, for the rules. */
val EcuSnapshot.shownKmh: Int? get() = SpeedShown.kmh(this)
