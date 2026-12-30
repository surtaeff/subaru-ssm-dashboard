package kg.forester.sg.service

import kg.forester.sg.data.Repo
import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.EcuSnapshot
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * One raw sample of a pull: the speed as the ECU gave it, before the correction learned from GPS. [mafGs] is only
 * for the run's peak airflow ([DynoCalc.mafPeak]), never written to the samples' file.
 */
data class DynoSample(val tMs: Long, val rpm: Int, val kmh: Float, val gas: Float?, val boostKpa: Float?, val mafGs: Float? = null)

/**
 * A pull kept for comparing: what it was driven in, its samples in their own file (see [DynoStore]). [speedK] is the
 * speedometer correction then, [rpmPerKmh] tells the gear, [algoVersion] the [DynoCalc.ALGO] it was saved with.
 */
data class DynoRun(val startMs: Long, val massKg: Float, val speedK: Float, val gear: Int?, val rpmPerKmh: Float,
    val label: String?, val iatC: Int?, val baroKpa: Float?, val coolantC: Int?, val iam: Float?, val algoVersion: Int,
    /** The pull's peak MAF, g/s, when it was read during the pull (see [DynoCalc.mafPeak]); null = not read. */
    val mafPeakGs: Float? = null,
    /** «Доработки машины» at the pull ([kg.forester.sg.data.CarMods.encode]); null = from before they were kept. */
    val mods: String? = null,
    /** The mass the driver had the run counted again with; null = [massKg], what was set at the pull and is never overwritten. */
    val recountKg: Float? = null) {
    /** The mass its curve is counted with. */
    val countKg: Float get() = recountKg ?: massKg
}

/** A round step for [n] divisions of [range]: 1, 2, 2.5, 5 or 10 × 10^n. */
fun niceStep(range: Float, n: Int): Float {
    if (range <= 0f || n <= 0) return 1f
    val raw = range / n
    val mag = 10f.pow(floor(log10(raw)))
    val f = raw / mag
    return when {
        f <= 1f -> 1f
        f <= 2f -> 2f
        f <= 2.5f -> 2.5f
        f <= 5f -> 5f
        else -> 10f
    } * mag
}

/** The counting of a pull, all of it from the raw samples: a run of any age is counted again by the current code. */
object DynoCalc {
    /** Raised when the counting changes; the curves are never stored, only counted from the samples. */
    const val ALGO = 6
    /** A run needs this many cells to be a curve. */
    const val MIN_CELLS = 4
    private const val MIN_CELL_SAMPLES = 3
    private const val SPLIT_RPM_DROP = 200
    /** rpm/v further than this from the pull's own is another gear or a slipping clutch. */
    private const val RATIO_TOL = 0.08f
    /** Whole km/h under this are too coarse to tell an 8 % change of rpm/v. */
    private const val RATIO_MIN_KMH = 20f
    /** Cd × frontal area, m², of a Forester (0.36 × 2.35), and of a car nobody can name. */
    const val CDA = 0.85

    /**
     * Cd × frontal area by the 3D model that stands for the car ([kg.forester.sg.ui.CarModels3d]). The saloons and wagons
     * are lower and sleeker than a Forester: an Impreza WRX 0.33 × 2.1 m², a Legacy 0.32 × 2.2. With the Forester's
     * figure a Legacy's pull came out some 7 hp too strong at 130 km/h in the frost (746T4Z4J, 2026-12-30).
     */
    fun cda(model: String?): Double = if (model in LOW_CARS) 0.70 else CDA
    private val LOW_CARS = setOf("GRC", "BM", "BP", "BH", "VA", "GG", "GD", "GV", "GH", "22B", "GC")

    /** What a grade of 1 % the count doesn't know of adds downhill or takes uphill at [rpm], hp. */
    fun gradeHp(massKg: Float, rpm: Int, rpmPerKmh: Float): Float =
        if (rpmPerKmh > 0f) massKg * 9.81f * 0.01f * (rpm / rpmPerKmh / 3.6f) / 735.5f else 0f
    private const val PLATEAU = 0.97f
    private const val MIN_SLOPE = 3f
    private const val MAX_SLOPE = 10f

    class Raw(val rpm: Int, val hp: Float, val nm: Float)

    /** The two vertical scales: [lines] divisions of [hpStep] on the left and of [nmStep] on the right, on the same lines. */
    data class Axes(val hpStep: Float, val nmStep: Float, val lines: Int)

    /**
     * The grade to count with, from the GPS altitude over a pull: its noise is as large as the effect of a gentle road,
     * so under 3 % the road counts as flat, and past 10 % it is an error of the altitude, no road.
     */
    fun usableSlope(s: Float?): Float? = s?.takeIf { abs(it) >= MIN_SLOPE && abs(it) <= MAX_SLOPE }

    private fun omega(rpm: Int) = 2 * PI * rpm / 60.0

    /** The owners' rule of thumb for a turbo petrol engine: crank hp ≈ MAF g/s × 1.25 (rough). */
    const val HP_PER_GS = 1.25f

    /**
     * The pull's peak MAF, g/s, or null when the pull did not read it. The dyno's fast poll by plain requests leaves the
     * MAF out, as every pull up to 1.0-beta47 did (a merged frame repeats the last full read's value), so a pull needs three different values of its own besides
     * the first sample's: else its peak is the MAF from before the pull, far too low.
     */
    fun mafPeak(samples: List<DynoSample>): Float? {
        val first = samples.firstOrNull()?.mafGs
        val own = samples.mapNotNull { it.mafGs }.filter { it > 0f && it != first }.distinct()
        return if (own.size >= 3) own.max() else null
    }

    /** Crank power from the airflow, hp, by [HP_PER_GS]. */
    fun airflowHp(mafGs: Float): Float = mafGs * HP_PER_GS

    /**
     * The share of the crank's power the drivetrain takes, an estimate: about 20 % with a manual and all-wheel drive,
     * 25 % with an automatic (its converter and pump).
     */
    fun drivetrainLoss(automatic: Boolean): Float = if (automatic) 0.25f else 0.20f

    /** Crank power from the wheels' [wheelHp] with the [loss] share taken by the drivetrain. */
    fun crankHp(wheelHp: Float, loss: Float): Float = wheelHp / (1f - loss.coerceIn(0f, 0.5f))

    /**
     * What a pull's power is multiplied by to stand at 25 °C and 99 kPa, as a real dyno's «corrected» figure does (SAE
     * J1349, [PerfCalc.sae]). Null without the pull's intake temperature or barometer, out of the range the acceleration
     * runs are corrected in, and within 2 %, where the line would say nothing. At −16 °C a turbo EJ makes some 9 % more
     * than on a dyno's sheet, and the bare figure was taken for an error (2026-12-30).
     */
    fun weatherFactor(iatC: Int?, baroKpa: Float?): Float? {
        if (iatC == null || baroKpa == null || iatC !in -35..60 || baroKpa !in 60f..110f) return null
        return PerfCalc.sae(iatC.toDouble(), baroKpa.toDouble()).toFloat().takeIf { abs(it - 1f) >= 0.02f }
    }

    /** The gear's factor: v = k·ω, the regression through zero of the speed in m/s on the crank's rad/s over the run. */
    fun gearK(samples: List<DynoSample>, speedK: Float): Double {
        var vw = 0.0; var ww = 0.0
        for (s in samples) { val w = omega(s.rpm); vw += s.kmh * speedK / 3.6 * w; ww += w * w }
        return if (ww > 0) vw / ww else 0.0
    }

    fun rpmPerKmh(samples: List<DynoSample>, speedK: Float): Float {
        val kmh = samples.sumOf { (it.kmh * speedK).toDouble() }
        return if (kmh > 0) (samples.sumOf { it.rpm.toDouble() } / kmh).toFloat() else 0f
    }

    /**
     * The gear of a kept pull as this car's gears are known today ([learned], rpm per km/h of the ECU's own speed, 1st
     * first): the number saved with it is what was known then, and stayed «4-я» on a Legacy's old pulls in 3rd after the
     * gears were learned right. An automatic's own number, and one the ratio does not tell, stay as saved.
     */
    fun gearOf(r: DynoRun, learned: List<Float>, automatic: Boolean): Int? =
        if (automatic) r.gear else Gears.byLearned((r.rpmPerKmh * r.speedK).toDouble(), learned) ?: r.gear

    fun hz(samples: List<DynoSample>): Float {
        if (samples.size < 2) return 0f
        val ms = samples.last().tMs - samples.first().tMs
        return if (ms > 0) (samples.size - 1) * 1000f / ms else 0f
    }

    /** Half the smoothing window: ±150 ms where the samples are dense enough for it, else ±300 ms. */
    fun windowMs(samples: List<DynoSample>): Long = if (hz(samples) >= 15f) 150L else 300L

    /**
     * Power at the wheels at each sample: (m·a·δ + air + rolling + grade) · v. The ECU's speed comes in whole km/h, too
     * coarse for an acceleration; rpm has 0.25 steps, so a = k·dω/dt and v = k·ω ([gearK]). [slopePct] is the road's
     * grade, + uphill: a downhill's help comes off, a hill's load goes on (without it, it counts as flat).
     */
    fun raw(samples: List<DynoSample>, massKg: Float, speedK: Float, slopePct: Float? = null, rho: Double = RHO, cda: Double = CDA): List<Raw> {
        val k = gearK(samples, speedK)
        if (k <= 0.0) return emptyList()
        val half = windowMs(samples)
        val parts = runs(samples)
        val good = if (parts.size == 1) parts[0] else parts.flatten()
        return raw(good, k, half, massKg, slopePct, rho * cda)
    }

    /**
     * [samples] cut at the holes a full read leaves in the short stream (DynoPoll.fullDue, every few seconds). The frame of that
     * read stands alone in the hole and the first one after it comes late: their rpm is older than their time, so the
     * slope through them has a dip and a spike, and the peak was the tallest spike (746T4Z4J: 364 hp for about 265). The
     * lone frames and the first [SETTLE_MS] after a hole are left out: the stream only starts there, its first frames can
     * be 30-200 ms old, and that made a peak of 375 hp out of about 290 (the same car, 6850 rpm). What is left is on
     * time on both sides, so a window may reach across the hole (see [raw]).
     */
    internal fun runs(samples: List<DynoSample>): List<List<DynoSample>> {
        if (samples.size < 3) return listOf(samples)
        val hole = holeMs(stepMs(samples))
        val out = ArrayList<List<DynoSample>>()
        var from = 0
        for (i in 1..samples.size) {
            if (i < samples.size && samples[i].tMs - samples[i - 1].tMs <= hole) continue
            var start = from
            if (from > 0) while (start < i && samples[start].tMs - samples[from].tMs < SETTLE_MS) start++
            val part = samples.subList(start, i)
            if (part.size >= MIN_RUN) out += part
            from = i
        }
        return out
    }

    /** The usual time from one sample to the next, and what is a hole beside it. */
    private fun stepMs(samples: List<DynoSample>): Long = samples.zipWithNext { a, b -> b.tMs - a.tMs }.sorted().let { it[it.size / 2] }
    private fun holeMs(step: Long): Long = maxOf(step * 5 / 2, MIN_HOLE_MS)

    /**
     * The time the samples cover: a hole counts for one usual step. A window is measured in it, so beside a hole it takes
     * as many samples from the other side as anywhere else. By the clock it ended in the hole: the acceleration was that
     * of one side, all the cells of a second around the hole were missing, and the last three frames before it stood
     * alone as a hump (263 hp at 6500 where both gears have 245-250; a turbo Legacy, 2026-12-31).
     */
    private fun covered(samples: List<DynoSample>): LongArray {
        val at = LongArray(samples.size)
        if (samples.size < 3) { for (i in 1 until at.size) at[i] = samples[i].tMs - samples[0].tMs; return at }
        val step = stepMs(samples)
        val hole = holeMs(step)
        for (i in 1 until at.size) at[i] = at[i - 1] + (samples[i].tMs - samples[i - 1].tMs).let { if (it > hole) step else it }
        return at
    }
    private const val MIN_HOLE_MS = 150L
    private const val MIN_RUN = 4
    private const val SETTLE_MS = 300L

    /**
     * The slope of the revs over a window, rad/s², its standard error by how far the samples lie off the line, and [mid]:
     * the revs it is the slope at, rad/s. That is the middle of a window filled evenly; with a dozen samples before a hole
     * and two after it the two weigh as much by their distance, and the slope is that of the hole, not of the dozen's
     * revs. For a line that bends evenly the place is Σu³ / 2Σu² from the mean time. (By the mean revs the power of the
     * hole, falling, stood too low in them: 3 % too much at the top, made-up pulls, 2026-12-31.)
     */
    private class Slope(val a: Double, val err: Double, val mid: Double)

    private fun slope(samples: List<DynoSample>, from: Int, to: Int): Slope? {
        val n = to - from + 1
        if (n < 3) return null
        val t0 = samples[from].tMs
        var sx = 0.0; var sy = 0.0
        for (q in from..to) { sx += (samples[q].tMs - t0) / 1000.0; sy += omega(samples[q].rpm) }
        val mx = sx / n; val my = sy / n
        var sxx = 0.0; var sxy = 0.0; var syy = 0.0; var s3 = 0.0
        for (q in from..to) {
            val x = (samples[q].tMs - t0) / 1000.0 - mx; val y = omega(samples[q].rpm) - my
            sxx += x * x; sxy += x * y; syy += y * y; s3 += x * x * x
        }
        if (sxx < 1e-9) return null
        val a = sxy / sxx
        return Slope(a, sqrt(((syy - a * sxy) / (n - 2)).coerceAtLeast(0.0) / sxx), my + a * s3 / (2 * sxx))
    }

    /**
     * The slope at each sample over ±[half], and wider up to ±[MAX_HALF_MS] while the samples are too rough for it: an
     * ECU's rpm can jump by ±50 from one frame to the next, and where the revs climb slowly (the top of a high gear, the
     * edge of a hole) that is a fifth of the slope over ±300 ms. The curve then had teeth of 10–15 % above 6000 rpm and
     * the peak was one of them: 387 hp beside a level 300, now 314 (a real pull, 2026-12-30).
     *
     * The power stands at the window's own revs ([Slope.mid]), not at the sample's: at the edge of a hole or of the pull the window
     * lies to one side, and the acceleration of 6300 rpm was put down to 6450, where the engine pulls less. That made the
     * peak, 276 hp for some 265 (the same car, the same evening).
     *
     * From one window to the next over a hole that place moves by more revs than a frame does, and the cells of 100 rpm
     * between them had too few to count: there the curve goes on evenly, a point every [FILL_RPM].
     *
     * At an end of the pull half the window is missing. Where the revs climb slowly the half left is one sway of theirs
     * (±40 rpm beside 80 of climb, 4th gear): the last cell stood 8 % over its neighbours and was the pull's peak
     * (the same car, 2026-12-31). There the window takes the missing half from the other side, up to [END_RPM] of climb.
     */
    private fun raw(samples: List<DynoSample>, k: Double, half: Long, massKg: Float, slopePct: Float?, rhoCda: Double): List<Raw> {
        val m = massKg.toDouble()
        val grade = m * 9.81 * (slopePct ?: 0f) / 100.0
        val out = ArrayList<Raw>(samples.size)
        val at = covered(samples)
        var overHole = false
        for (i in samples.indices) {
            val t = at[i]
            var from = i
            var to = i
            var h = half
            var s: Slope?
            while (true) {
                while (from > 0 && at[from - 1] >= t - h) from--
                while (to + 1 < samples.size && at[to + 1] <= t + h) to++
                s = slope(samples, from, to)
                if (from == 0 || to == samples.lastIndex) {
                    val rpmPerMs = (s?.a ?: 0.0) * 30 / PI / 1000
                    if (to == samples.lastIndex) while (from > 0 && at[from - 1] >= at[to] - 2 * h && (at[to] - at[from]) * rpmPerMs < END_RPM) from--
                    if (from == 0) while (to < samples.lastIndex && at[to + 1] <= at[0] + 2 * h && (at[to] - at[0]) * rpmPerMs < END_RPM) to++
                    s = slope(samples, from, to)
                }
                if (h >= MAX_HALF_MS || s != null && s.a > 0 && s.err <= s.a * SLOPE_ERR) break
                h = minOf(h + HALF_STEP_MS, MAX_HALF_MS)
            }
            val a = k * (s ?: continue).a
            if (a < 0.1) continue
            val w = s.mid
            val rpm = (w * 30 / PI).roundToInt()
            if (w <= 0.0) continue
            val v = k * w
            val force = m * a * PerfCalc.rotatingMass(rpm, v) + 0.5 * rhoCda * v * v + 0.015 * m * 9.81 + grade
            val watts = force * v
            val now = Raw(rpm, (watts / 735.5).toFloat(), (watts / w).toFloat())
            // the window's time by the clock against the time its samples cover
            val over = samples[to].tMs - samples[from].tMs > at[to] - at[from]
            val was = out.lastOrNull()
            if (was != null && (over || overHole)) {
                val n = (rpm - was.rpm) / FILL_RPM
                if (n in 1..MAX_FILL) for (q in 1..n) {
                    val f = q / (n + 1f)
                    out += Raw((was.rpm + (rpm - was.rpm) * f).roundToInt(), was.hp + (now.hp - was.hp) * f, was.nm + (now.nm - was.nm) * f)
                }
            }
            overHole = over
            out += now
        }
        return out
    }
    private const val MAX_HALF_MS = 900L
    private const val FILL_RPM = 25
    private const val END_RPM = 300
    /** A thousand revs: more is another gear, not a hole. */
    private const val MAX_FILL = 40
    private const val HALF_STEP_MS = 100L
    /** The error's share of the slope a window may have. 0.05 left a jump of 15 hp at 4000 rpm out of the rpm's own shiver. */
    private const val SLOPE_ERR = 0.025

    /**
     * The samples binned by rpm. Cells of 100 rpm where they get 3 samples on average, else of 250; a cell under 3
     * samples is dropped, so no lone sample makes a peak. A cell stands at its centre: runs with cells of different
     * width then compare without a false shift of half a cell. Its samples may all lie to one side of the centre (at the
     * end of a pull): the power goes there with the revs, the torque staying.
     */
    fun cells(raw: List<Raw>): List<DynoPoint> {
        if (raw.isEmpty()) return emptyList()
        val perCell = raw.size.toFloat() / raw.groupBy { it.rpm / 100 }.size
        val step = if (perCell >= MIN_CELL_SAMPLES) 100 else 250
        return raw.groupBy { it.rpm / step * step }.entries.sortedBy { it.key }.filter { it.value.size >= MIN_CELL_SAMPLES }.map { (r, l) ->
            val centre = r + step / 2
            DynoPoint(centre, (l.map { it.hp }.average() * centre / l.map { it.rpm }.average()).toFloat(), l.map { it.nm }.average().toFloat())
        }
    }

    fun curve(samples: List<DynoSample>, massKg: Float, speedK: Float, slopePct: Float? = null, rho: Double = RHO, cda: Double = CDA): List<DynoPoint> =
        cells(raw(samples, massKg, speedK, slopePct, rho, cda))

    /** Air density at sea level and 15–20 °C, kg/m³: what a pull without its pressure or air temperature counts with. */
    const val RHO = 1.2

    /**
     * The air's density for the drag, kg/m³, from the pull's atmospheric pressure and intake air temperature (the EJ's
     * sensor sits in the MAF housing, before the turbo: outside air on a pull): p / (R·T), R = 287.05 J/(kg·K).
     * [RHO] when either is missing or out of what a road has.
     */
    fun airDensity(baroKpa: Float?, iatC: Int?): Double {
        val p = baroKpa?.takeIf { it in 50f..110f } ?: return RHO
        val t = iatC?.takeIf { it in -40..60 } ?: return RHO
        return p * 1000.0 / (287.05 * (t + 273.15))
    }

    /** A pull cut at each shift: the revs falling by more than 200, or rpm/v leaving its value by more than 8 %. */
    fun split(samples: List<DynoSample>): List<List<DynoSample>> {
        val parts = ArrayList<List<DynoSample>>()
        var cur = ArrayList<DynoSample>()
        var peak = 0
        var rpms = 0.0; var kmhs = 0.0
        for (s in samples) {
            if (cur.isNotEmpty()) {
                val ratio = if (s.kmh >= RATIO_MIN_KMH && kmhs > 0) (s.rpm / s.kmh) / (rpms / kmhs).toFloat() else 1f
                if (s.rpm < peak - SPLIT_RPM_DROP || abs(ratio - 1f) > RATIO_TOL) {
                    parts += cur
                    cur = ArrayList()
                    peak = 0; rpms = 0.0; kmhs = 0.0
                }
            }
            cur += s
            peak = maxOf(peak, s.rpm)
            if (s.kmh >= RATIO_MIN_KMH) { rpms += s.rpm; kmhs += s.kmh }
        }
        if (cur.isNotEmpty()) parts += cur
        return parts
    }

    /**
     * The torque's plateau: the longest stretch of rpm at 97 % of its peak or more. It has to be contiguous: a hole of
     * more than 2 cells in the curve (a full read in the pull, cells dropped for too few samples) ends the stretch, as
     * nothing is known of the torque there.
     */
    fun plateau(curve: List<DynoPoint>): IntRange? {
        val top = (curve.maxOfOrNull { it.nm } ?: return null) * PLATEAU
        val cell = curve.zipWithNext { a, b -> b.rpm - a.rpm }.minOrNull() ?: 0
        var best: IntRange? = null
        var start: Int? = null
        var prev: Int? = null
        for (c in curve) {
            if (prev != null && c.rpm - prev > cell * 3) start = null
            prev = c.rpm
            if (c.nm >= top) {
                if (start == null) start = c.rpm
                if (best == null || c.rpm - start > best.last - best.first) best = start..c.rpm
            } else start = null
        }
        return best
    }

    /** Where the power starts to fall: the first rpm above its peak under 97 % of it; null when the pull ended first. */
    fun dropAfter(curve: List<DynoPoint>): Int? {
        val peak = curve.withIndex().maxByOrNull { it.value.hp } ?: return null
        return curve.drop(peak.index + 1).firstOrNull { it.hp < peak.value.hp * PLATEAU }?.rpm
    }

    /** The rpm as the words give them: the cells stand at their centres, and ..375 says no more than ..400. */
    private fun round50(x: Int) = (x + 25) / 50 * 50

    /** A stretch of rpm as the words give it, one number when it is a single cell. */
    private fun span(r: IntRange) = round50(r.first).toString() + if (round50(r.first) == round50(r.last)) "" else "–${round50(r.last)}"

    private fun shift(d: Int) = round50(abs(d)).let { if (d > 0) "+$it" else if (d < 0) "-$it" else "0" }

    /** What moved against [ref], in words: the plateau of the torque, then where the power falls. */
    fun compareLines(cur: List<DynoPoint>, ref: List<DynoPoint>?): List<String> {
        val out = ArrayList<String>(2)
        val p = plateau(cur)
        val rp = ref?.let { plateau(it) }
        if (p != null) {
            val at = span(p)
            // one cell alone is a peak: «Плато момента 2950–2950» said nothing
            val text = if (round50(p.first) == round50(p.last)) "Пик момента на $at" else "Плато момента $at"
            out += if (rp == null) text
                else "$text, было ${span(rp)} (${shift((p.first + p.last) / 2 - (rp.first + rp.last) / 2)})"
        }
        val d = dropAfter(cur)
        val rd = ref?.let { dropAfter(it) }
        // the last cell of a pull is low where the throttle was closed: a longer pull's fall is not «later» than that
        val cut = rd != null && rd == ref.last().rpm
        out += when {
            d != null && rd != null && cut && d > rd -> "Мощность падает после ${round50(d)}, прошлый заезд закончился на ${round50(rd)}"
            d == null && rd != null && cut && cur.last().rpm > rd -> "Мощность не упала до конца заезда, прошлый закончился на ${round50(rd)}"
            d != null && rd != null -> "Мощность падает после ${round50(d)}, было ${round50(rd)} (${shift(d - rd)})"
            d != null && ref != null -> "Мощность падает после ${round50(d)}, в прошлом заезде спада не видно"
            d != null -> "Мощность падает после ${round50(d)}"
            rd != null -> "Мощность не упала до конца заезда, было ${round50(rd)}"
            else -> "Мощность не упала до конца заезда"
        }
        return out
    }

    /** Two runs that aren't in one gear: rpm/v differs by more than 8 %. */
    fun otherGear(a: DynoRun, b: DynoRun): Boolean =
        b.rpmPerKmh <= 0f || abs(a.rpmPerKmh / b.rpmPerKmh - 1f) > RATIO_TOL

    /** The run before [cur] in the same gear, from [runs] newest first. */
    fun previousSameGear(runs: List<DynoRun>, cur: DynoRun): DynoRun? =
        runs.firstOrNull { it.startMs < cur.startMs && !otherGear(cur, it) }

    /** The power of [cur] against [ref] in %, cell by cell over the rpm both have, [ref] taken between its cells. */
    fun diffPct(cur: List<DynoPoint>, ref: List<DynoPoint>): List<Pair<Int, Float>> {
        if (ref.isEmpty()) return emptyList()
        return cur.mapNotNull { c ->
            if (c.rpm < ref.first().rpm || c.rpm > ref.last().rpm) return@mapNotNull null
            val i = ref.indexOfFirst { it.rpm >= c.rpm }
            val b = ref[i]
            val hp = if (b.rpm == c.rpm || i == 0) b.hp else {
                val a = ref[i - 1]
                a.hp + (b.hp - a.hp) * (c.rpm - a.rpm) / (b.rpm - a.rpm)
            }
            if (hp <= 0f) null else c.rpm to (c.hp / hp - 1f) * 100f
        }
    }

    /** Each curve to its own peak: 100 % at the top of the power and of the torque. */
    fun percentOfPeak(curve: List<DynoPoint>): List<DynoPoint> {
        val hp = curve.maxOfOrNull { it.hp }?.takeIf { it > 0f } ?: return curve
        val nm = curve.maxOfOrNull { it.nm }?.takeIf { it > 0f } ?: return curve
        return curve.map { DynoPoint(it.rpm, it.hp / hp * 100f, it.nm / nm * 100f) }
    }

    private fun nextStep(step: Float): Float {
        val mag = 10f.pow(floor(log10(step)))
        val f = step / mag
        return when {
            f <= 1.001f -> 2f
            f <= 2.001f -> 2.5f
            f <= 2.501f -> 5f
            f <= 5.001f -> 10f
            else -> 20f
        } * mag
    }

    /** The scales of both: the lines by the power, the torque's step fitting its peak on as many lines. */
    fun axes(hpPeak: Float, nmPeak: Float): Axes {
        val hp = hpPeak.coerceAtLeast(1f)
        val nm = nmPeak.coerceAtLeast(1f)
        val hpStep = niceStep(hp, 5)
        val lines = ceil(hp * 1.05f / hpStep).toInt().coerceAtLeast(1)
        var nmStep = niceStep(nm, lines)
        while (lines * nmStep < nm * 1.05f) nmStep = nextStep(nmStep)
        return Axes(hpStep, nmStep, lines)
    }

    /** The vertical lines every 500 rpm, around [from]..[to], at least one division. */
    fun rpmTicks(from: Int, to: Int): List<Int> {
        val a = from / 500 * 500
        val b = maxOf(a + 500, (to + 499) / 500 * 500)
        return (a..b step 500).toList()
    }
}

/**
 * Follows the pedal: each pull gets its samples and, when it ends, is cut at the shifts and counted. A new pull clears
 * [curve] from its first sample, so one too short to count leaves nothing of the last curve behind ([rejected]). A pull
 * belongs to the demo or to the car from its start: the other one's samples never finish it, it is thrown away. A gap
 * in the samples of over 2 s (the link lost) ends it: nothing is measured across that.
 */
class DynoTracker {
    /** A part of a pull between shifts that makes a curve. */
    class Done(val samples: List<DynoSample>, val curve: List<DynoPoint>, val demo: Boolean)

    private val pull = ArrayList<DynoSample>()
    private var pullDemo = false
    var curve: List<DynoPoint> = emptyList(); private set
    var pulling = false; private set
    var rejected = false; private set
    /** Counts the pulls started: one ending and the next starting can come with the same sample. */
    var started = 0; private set

    /** The next sample of a pull, or null when the pedal is not down; what a pull gave when it ends. */
    fun feed(s: DynoSample?, massKg: Float, speedK: Float, demo: Boolean = false): List<Done> {
        if (pulling && demo != pullDemo) { pull.clear(); pulling = false; rejected = false }
        if (s == null) return if (pulling) finish(massKg, speedK) else emptyList()
        val ended = if (pulling && s.tMs - pull.last().tMs > MAX_GAP_MS) finish(massKg, speedK) else emptyList()
        if (!pulling) { pulling = true; pullDemo = demo; rejected = false; curve = emptyList(); pull.clear(); started++ }
        // the clock set back (by GPS time) would make a window go wrong
        if (pull.isEmpty() || s.tMs > pull.last().tMs) pull += s
        return if (pull.size >= MAX_SAMPLES) ended + finish(massKg, speedK) else ended
    }

    private fun finish(massKg: Float, speedK: Float): List<Done> {
        val list = pull.toList()
        pull.clear()
        pulling = false
        // two seconds or more, by the time: the rate depends on the cable and the list
        val done = if (list.size >= 5 && list.last().tMs - list.first().tMs >= MIN_MS) {
            DynoCalc.split(list).map { Done(it, DynoCalc.curve(it, massKg, speedK), pullDemo) }.filter { it.curve.size >= DynoCalc.MIN_CELLS }
        } else emptyList()
        curve = done.maxByOrNull { it.samples.size }?.curve ?: emptyList()
        rejected = done.isEmpty()
        return done
    }

    private companion object {
        const val MIN_MS = 2000L
        const val MAX_GAP_MS = 2000L
        /** A pedal held for minutes (a stuck sensor) must not grow without end. */
        const val MAX_SAMPLES = 6000
    }
}

/**
 * The fast poll of the dyno. With the dyno on the screen and the pedal floored the ECU is asked only for the rpm, speed,
 * gas and manifold pressure (and the ROM's own FBKC and direct pressure, where the watched list has them proven to
 * answer), in a stream also for what a pull is looked through for: the mixture, timing, airflow and injectors ([WIDE]).
 * The transmission is left out. Everything else stays what the last full read gave ([merge]), so nothing on the screen
 * disappears; but a merged frame's old values with a new time must not count as seen again, so those frames don't go to
 * the rules ([route]) but for the two a pull is dangerous without, lean and knock ([Analyzer.pullFrame]). In the log a
 * merged frame has what it read, the slow values, and empty cells ([LogColumns.pullCells]). No full read in the first
 * [FIRST_FULL_MS] of a pull, as each one leaves a hole of near a second in the measured rpm; then one every
 * [FULL_EVERY_MS]. After [MAX_SHORT_MS] the full list comes back until the pedal is lifted. Any other time nothing changes.
 */
class DynoPoll {
    /** The last full snapshot. */
    var full: EcuSnapshot? = null; private set
    private var fullMs = 0L
    private var on = false
    private var sinceMs = 0L
    private var spent = false

    fun wanted(tab: Boolean, live: EcuSnapshot, now: Long): Boolean {
        val gas = live.pedalPct ?: live.throttlePct
        if (!tab || gas == null || live.speedKmh == null || gas < GAS_OFF) { on = false; spent = false; return false }
        if (!on && !spent && gas > GAS_ON && live.speedKmh > MIN_KMH) { on = true; sinceMs = now }
        if (on && now - sinceMs >= MAX_SHORT_MS) { on = false; spent = true }
        return on
    }

    fun noteFull(s: EcuSnapshot, now: Long) { full = s; fullMs = now }

    /** A full read now, in a pull: there being nothing to merge into, or past its first seconds and the last read. */
    fun fullDue(now: Long) = full == null || (now - sinceMs >= FIRST_FULL_MS && now - fullMs >= FULL_EVERY_MS)

    /** Who gets a frame, besides the live values, the trip and the timer, which get them all. */
    class Route(val rules: Boolean, val scales: Boolean, val knock: Boolean)

    companion object {
        /** With the read itself still under the 5 s after which a held condition of the rules starts over. */
        const val FULL_EVERY_MS = 3500L
        const val FIRST_FULL_MS = 6000L
        const val MAX_SHORT_MS = 30_000L
        /** As the pull itself counts it (see [Perf]); lower on the way down, so a wobble doesn't restart the stream. */
        private const val GAS_ON = 85f
        private const val GAS_OFF = 75f
        private const val MIN_KMH = 10

        /**
         * What a stream's short list has besides, the first wanted most: 2 ms a byte there, some 10 in all. A plain request
         * pays 8 ms for each, so it goes without. Up to 1.0-beta47 a pull on the dyno left only its full reads in the log,
         * one in three seconds, and no lean mixture was told of in its first six.
         */
        private val WIDE = listOf(intArrayOf(EcuParams.AF_SENSOR), intArrayOf(EcuParams.TIMING), intArrayOf(EcuParams.MAF_H, EcuParams.MAF_L),
            intArrayOf(EcuParams.INJ_PW), intArrayOf(EcuParams.KNOCK))

        /**
         * A merged frame reaches neither the rules (a sustained rule would count an old value as held, a pull's peak and
         * spool point would be made of them) nor the learned scales. The knock events take it only with the pull read in
         * that very frame ([knockFresh]). The trip's marks and the driver's own alarms take from it what it read itself
         * ([freshIds]): up to 1.0-beta27 a pull's top rpm and boost were not in them for up to 6 s, nor an alarm on them said.
         */
        fun route(merged: Boolean, knockFresh: Boolean) = Route(!merged, !merged, !merged || knockFresh)

        /**
         * The short list out of what this ECU answers, with [extras] (the ROM's own FBKC and pressure) if one request can
         * carry them, and in a stream ([wide]) as much of [WIDE] as there is room for: null where it can't work without
         * rpm, speed and gas, or where a cable asks one address at a time (ELM327, too slow for this at any list).
         */
        fun shortList(addrs: IntArray, skip: Set<Int>, maxReadAddrs: Int, extras: IntArray = IntArray(0), wide: Boolean = false): IntArray? {
            if (maxReadAddrs < 5) return null
            val has = { a: Int -> a in addrs && a !in skip }
            if (!has(EcuParams.RPM_H) || !has(EcuParams.RPM_L) || !has(EcuParams.SPEED)) return null
            if (!has(EcuParams.THROTTLE) && !has(EcuParams.PEDAL)) return null
            val base = intArrayOf(EcuParams.RPM_H, EcuParams.RPM_L, EcuParams.SPEED, EcuParams.THROTTLE, EcuParams.PEDAL, EcuParams.MAP).filter(has)
            val more = extras.filter { it !in base }.distinct()
            var out = if (base.size + more.size <= maxReadAddrs) base + more else base
            if (wide) for (a in WIDE) if (a.all(has) && a.none { it in out } && out.size + a.size <= maxReadAddrs) out = out + a.toList()
            return out.toIntArray()
        }

        /**
         * The card ids of what a short frame read itself ([short] as decoded, before [merge]): the rest of the merged
         * snapshot is of the last full read. [knock], [direct]: the RomRaider ids of the ROM's own FBKC and pressure if
         * they came in this frame; [ownMap]: this ROM has such a pressure, and it is shown in place of the MAP byte;
         * [ownKnock]: it has an FBKC of some kind, and without that read the byte 0x22 is not the live pull. [own]: the
         * guard's roles the driver gave an address of their own: that number is shown, and it was not read here.
         */
        fun freshIds(short: EcuSnapshot, knock: String?, direct: String?, ownMap: Boolean, ownKnock: Boolean = true, own: Set<String> = emptySet()): Set<String> = buildSet {
            if (short.rpm != null) add("rpm")
            if (short.speedKmh != null) add("speed")
            if (short.throttlePct != null && "throttle" !in own) add("throttle")
            if (short.pedalPct != null) add("pedal")
            if (direct != null || (!ownMap && short.mapKpa != null)) { add("map"); add("boost"); add("gaugeKpa") }
            if (knock != null) { add("knock"); add("fbkc"); add("rr:$knock") }
            else if (!ownKnock && short.knockDeg != null) add("knock")
            if (direct != null) add("rr:$direct")
            if (short.mafGs != null && "maf" !in own) { add("maf"); if (short.rpm != null) add("load") }
            if (short.injPwMs != null && "injPw" !in own) { add("inj"); if (short.rpm != null) add("injDuty") }
            if (short.timingDeg != null && "timing" !in own) add("timing")
            if (short.lambda != null && "afr" !in own) add("afr")
        }

        /** Is card [id] of now in a merged frame that read [fresh]: one of these, or not the ECU's at all (GPS, SensorBox, CAN). */
        fun isFresh(id: String, fresh: Set<String>) =
            id in fresh || id == "gps" || id.startsWith("box_") || id.startsWith("box:") || id.startsWith("can_")

        /** The short frame [short] over the last full snapshot [full]. */
        fun merge(full: EcuSnapshot, short: EcuSnapshot): EcuSnapshot = full.copy(
            timeMs = short.timeMs,
            rpm = short.rpm ?: full.rpm,
            speedKmh = short.speedKmh ?: full.speedKmh,
            throttlePct = short.throttlePct ?: full.throttlePct,
            pedalPct = short.pedalPct ?: full.pedalPct,
            mapKpa = short.mapKpa ?: full.mapKpa,
            mafGs = short.mafGs ?: full.mafGs,
            timingDeg = short.timingDeg ?: full.timingDeg,
            injPwMs = short.injPwMs ?: full.injPwMs,
            lambda = short.lambda ?: full.lambda,
            knockDeg = short.knockDeg ?: full.knockDeg,
            kcaDeg = short.kcaDeg ?: full.kcaDeg,
        )
    }
}

/**
 * The pulls kept, 100 at most, apart from the acceleration runs («Очистить список» there leaves them). The samples:
 * `Perf.dir(demo)/dyno/<startMs>.txt`, a header `dyno 1 <startMs> <massKg> <speedK>`, a line
 * `s <tMs> <rpm> <kmh> <gas> <boostKpa>` per sample and a last `g <slope %>` when a grade was counted with. The rest
 * of [DynoRun] is in `Repo.settings.perfDyno`. A file that can't be read, or from a format not known here, is left out
 * of the list. The demo's are shown but never saved: their list is in memory, their files in the cache.
 */
object DynoStore {
    private const val KEEP = 100

    /** A file's content. */
    class Decoded(val startMs: Long, val massKg: Float, val speedK: Float, val slopePct: Float?, val samples: List<DynoSample>)

    /** A run counted from its file, for the screen. */
    class View(val curve: List<DynoPoint>, val slopePct: Float?, val hz: Float)

    private var carRuns: List<DynoRun>? = null
    private var demoRuns: List<DynoRun> = emptyList()
    private val views = HashMap<Long, View>()
    private var viewsCda = 0.0

    /** The drag of the car these pulls are of: by its 3D model, a Forester's for another make. */
    fun cdaNow(): Double = DynoCalc.cda(if (kg.forester.sg.data.CarKind.other.value) null else Repo.car3d.value)

    private fun dir(demo: Boolean) = File(Perf.dir(demo), "dyno")
    private fun file(dir: File, startMs: Long) = File(dir, "$startMs.txt")
    private fun isDemo(r: DynoRun) = demoRuns.any { it.startMs == r.startMs }

    /** Keeps [run] first with its [samples]; [slopePct], the road's grade if one was counted with, goes with them. */
    @Synchronized
    fun save(run: DynoRun, samples: List<DynoSample>, slopePct: Float? = null, demo: Boolean) {
        val d = dir(demo)
        write(d, run, samples, slopePct)
        store(demo, prune(d, listOf(run) + list(demo).filter { it.startMs != run.startMs }))
    }

    /** Newest first. Reads the files the first time: not on the main thread. */
    @Synchronized
    fun list(demo: Boolean): List<DynoRun> =
        if (demo) demoRuns else carRuns ?: scan(dir(false), Repo.settings.perfDyno).also { carRuns = it }

    /** The samples of [r], empty when its file is gone. */
    @Synchronized
    fun samples(r: DynoRun): List<DynoSample> = read(r)?.samples ?: emptyList()

    /** The curve of [r] with its grade, counted from the samples once. Reads a file: not on the main thread. */
    @Synchronized
    fun view(r: DynoRun): View {
        val cda = cdaNow()
        if (cda != viewsCda) { views.clear(); viewsCda = cda }
        return views.getOrPut(r.startMs) {
            val f = read(r)
            if (f == null) View(emptyList(), null, 0f)
            else View(DynoCalc.curve(f.samples, r.countKg, r.speedK, f.slopePct, DynoCalc.airDensity(r.baroKpa, r.iatC), cda), f.slopePct, DynoCalc.hz(f.samples))
        }
    }

    @Synchronized
    fun delete(r: DynoRun) {
        val demo = isDemo(r)
        file(dir(demo), r.startMs).delete()
        views.remove(r.startMs)
        store(demo, list(demo).filter { it.startMs != r.startMs })
    }

    @Synchronized
    fun setLabel(r: DynoRun, label: String?) {
        val demo = isDemo(r)
        store(demo, list(demo).map { if (it.startMs == r.startMs) it.copy(label = label) else it })
    }

    /**
     * Counts the runs started at [starts] with a mass of [kg], or with the one each was driven with for null. Only the
     * figure to count with changes: the samples and the recorded mass stay, so it can be taken back at any time.
     */
    @Synchronized
    fun recount(demo: Boolean, starts: Set<Long>, kg: Float?) {
        starts.forEach { views.remove(it) }
        store(demo, recounted(list(demo), starts, kg))
    }

    /** [recount] on a list, free of the files. The mass of the pull itself is no recount. */
    fun recounted(runs: List<DynoRun>, starts: Set<Long>, kg: Float?): List<DynoRun> =
        runs.map { r -> if (r.startMs in starts) r.copy(recountKg = kg?.takeIf { it > 0f && it != r.massKg }) else r }

    /** Three made-up pulls, so the demo shows the comparison before its own first one. */
    @Synchronized
    fun seedDemo(now: Long) {
        if (demoRuns.isNotEmpty()) return
        listOf(Triple(now - 86_400_000L, 0, 24.5), Triple(now - 7_200_000L, 0, 35.0), Triple(now - 3_600_000L, 250, 35.0)).forEachIndexed { i, (t, shift, ratio) ->
            val s = Demo.dynoPull(t, shift, ratio)
            save(DynoRun(t, 1550f, 1f, if (ratio > 30) 3 else 4, DynoCalc.rpmPerKmh(s, 1f), listOf(null, "95", "98")[i], 25, 99f, 90, 1f, DynoCalc.ALGO, DynoCalc.mafPeak(s)), s, demo = true)
        }
    }

    private fun store(demo: Boolean, runs: List<DynoRun>) {
        if (demo) demoRuns = runs
        else { carRuns = runs; Repo.settings.perfDyno = metaJson(runs) }
    }

    private fun read(r: DynoRun): Decoded? =
        runCatching { decode(file(dir(isDemo(r)), r.startMs).readText()) }.getOrNull()

    /** The last pulls' samples for the report ([kg.forester.sg.service.LogUpload]). Reads their files: not on the main thread. */
    fun reportNow(): String = report(list(false).take(REPORT_RUNS).map { it to samples(it) }) + gearsLine(RulesHost.diag.value.gears)

    /** The gears this car taught: a pull called by the wrong gear is seen from it (2026-12-30: a Legacy's 3rd was «4-я»). */
    internal fun gearsLine(gears: List<Float>): String =
        if (gears.isEmpty()) "" else "\ngears learned, rpm per km/h: " + gears.joinToString(" ") { String.format(Locale.US, "%.1f", it) } + "\n"

    // --- the files, free of the app's state

    /**
     * The samples of the newest [REPORT_RUNS] of [runs] as the report carries them, `ms:rpm/km/h/boost kPa` each: a curve
     * alone does not tell a spike of the counting from the engine's own.
     */
    fun report(runs: List<Pair<DynoRun, List<DynoSample>>>): String {
        val some = runs.filter { it.second.isNotEmpty() }.take(REPORT_RUNS)
        if (some.isEmpty()) return ""
        return buildString {
            append("\n--- dyno: the last pulls, ms:rpm/kmh/boost kPa ---\n")
            for ((r, s) in some) {
                append(java.text.SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(java.util.Date(r.startMs)))
                append(String.format(Locale.US, ", mass %.0f kg, %.1f rpm per km/h, gear %s, speed × %.3f, %d samples\n", r.countKg, r.rpmPerKmh, r.gear ?: "-", r.speedK, s.size))
                s.take(REPORT_SAMPLES).chunked(12).forEach { row ->
                    append(row.joinToString(" ") { "${it.tMs - s[0].tMs}:${it.rpm}/${it.kmh.toInt()}/${it.boostKpa?.toInt() ?: "-"}" }).append('\n')
                }
            }
        }
    }
    private const val REPORT_RUNS = 2
    private const val REPORT_SAMPLES = 600

    fun encode(run: DynoRun, samples: List<DynoSample>, slopePct: Float?): String = buildString {
        fun f(v: Float?) = v?.let { String.format(Locale.US, "%.1f", it) } ?: "-"
        append(String.format(Locale.US, "dyno 1 %d %.1f %.4f\n", run.startMs, run.massKg, run.speedK))
        for (s in samples) append("s ${s.tMs} ${s.rpm} ${f(s.kmh)} ${f(s.gas)} ${f(s.boostKpa)}\n")
        if (slopePct != null) append(String.format(Locale.US, "g %.2f\n", slopePct))
    }

    fun write(dir: File, run: DynoRun, samples: List<DynoSample>, slopePct: Float?) {
        dir.mkdirs()
        // a whole file in one step, as far as the flash storage keeps its promise on a power cut: one cut off at the end
        // of a line would read as a shorter pull
        val tmp = File(dir, "${run.startMs}.tmp")
        java.io.FileOutputStream(tmp).use { o ->
            o.write(encode(run, samples, slopePct).toByteArray())
            o.fd.sync()
        }
        if (!tmp.renameTo(file(dir, run.startMs))) {
            tmp.delete()
            throw java.io.IOException("dyno: can't rename ${tmp.name}")
        }
    }

    /**
     * Null for what isn't this format: another header, a bad line, no samples. A file cut off at the end of a line can't
     * be told from a shorter pull; [write] goes through a temp file and a rename to make that unlikely.
     */
    fun decode(text: String): Decoded? {
        fun num(s: String) = s.toFloatOrNull()?.takeIf { it.isFinite() }
        val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
        val h = lines.firstOrNull()?.split(' ') ?: return null
        if (h.size != 5 || h[0] != "dyno" || h[1] != "1") return null
        val start = h[2].toLongOrNull() ?: return null
        val mass = num(h[3])?.takeIf { it > 0f } ?: return null
        val k = num(h[4])?.takeIf { it > 0f } ?: return null
        var slope: Float? = null
        val out = ArrayList<DynoSample>(lines.size)
        for (l in lines.drop(1)) {
            val p = l.split(' ')
            when {
                p[0] == "s" && p.size == 6 -> {
                    val t = p[1].toLongOrNull() ?: return null
                    if (out.isNotEmpty() && t <= out.last().tMs) return null
                    val rpm = p[2].toIntOrNull() ?: return null
                    val kmh = num(p[3]) ?: return null
                    val gas = if (p[4] == "-") null else num(p[4]) ?: return null
                    val boost = if (p[5] == "-") null else num(p[5]) ?: return null
                    out += DynoSample(t, rpm, kmh, gas, boost)
                }
                p[0] == "g" && p.size == 2 -> slope = num(p[1]) ?: return null
                else -> return null
            }
        }
        return if (out.isEmpty()) null else Decoded(start, mass, k, slope, out)
    }

    fun metaJson(runs: List<DynoRun>): String {
        val arr = JSONArray()
        runs.forEach { r ->
            arr.put(JSONObject().put("t", r.startMs).put("m", r.massKg.toDouble()).put("k", r.speedK.toDouble()).put("g", r.gear)
                .put("rk", r.rpmPerKmh.toDouble()).put("lb", r.label).put("iat", r.iatC).put("baro", r.baroKpa?.toDouble())
                .put("ect", r.coolantC).put("iam", r.iam?.toDouble()).put("av", r.algoVersion).put("maf", r.mafPeakGs?.toDouble())
                .put("mods", r.mods).put("mc", r.recountKg?.toDouble()))
        }
        return arr.toString()
    }

    private fun parseMeta(meta: String): Map<Long, DynoRun> = runCatching {
        val arr = JSONArray(meta)
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            fun int(k: String) = if (o.has(k) && !o.isNull(k)) o.getInt(k) else null
            fun fl(k: String) = if (o.has(k) && !o.isNull(k)) o.getDouble(k).toFloat() else null
            DynoRun(o.getLong("t"), fl("m") ?: 0f, fl("k") ?: 1f, int("g"), fl("rk") ?: 0f, if (o.isNull("lb")) null else o.getString("lb"),
                int("iat"), fl("baro"), int("ect"), fl("iam"), o.optInt("av", 1), fl("maf"), if (o.isNull("mods")) null else o.optString("mods"), fl("mc")?.takeIf { it > 0f })
        }.associateBy { it.startMs }
    }.getOrDefault(emptyMap())

    /** The runs whose files read well, newest first; the metadata of each if it is there, else what its file says. */
    fun scan(dir: File, meta: String): List<DynoRun> {
        val known = parseMeta(meta)
        // what a crash left in the middle of a write
        dir.listFiles { f -> f.name.endsWith(".tmp") }?.forEach { it.delete() }
        val files = dir.listFiles { f -> f.name.endsWith(".txt") } ?: return emptyList()
        return files.mapNotNull { f ->
            val d = runCatching { decode(f.readText()) }.getOrNull() ?: return@mapNotNull null
            if (f.name != "${d.startMs}.txt") return@mapNotNull null
            known[d.startMs] ?: DynoRun(d.startMs, d.massKg, d.speedK, null, DynoCalc.rpmPerKmh(d.samples, d.speedK), null, null, null, null, null, DynoCalc.ALGO)
        }.sortedByDescending { it.startMs }
    }

    /** The newest [KEEP] of [runs]; the others' files go. */
    fun prune(dir: File, runs: List<DynoRun>): List<DynoRun> {
        val sorted = runs.sortedByDescending { it.startMs }
        sorted.drop(KEEP).forEach { file(dir, it.startMs).delete(); views.remove(it.startMs) }
        return sorted.take(KEEP)
    }
}
