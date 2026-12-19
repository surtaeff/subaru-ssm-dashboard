package kg.forester.sg.data

import kotlin.math.cos
import kotlin.math.sin

/**
 * The look behind the 3D car on the home screen:
 * - [CLASSIC]: the road, the grid floor and the NFS blur, as it always was;
 * - [NIGHT]: «Ночная сцена», the car from behind under a glowing horizon over a floor of dots, speed streaks, lit tail-lights;
 * - [AUTO]: «Ночная» on the dark themes, «Классика» on the light ones.
 */
enum class SceneStyle(val id: String) {
    CLASSIC("classic"), NIGHT("night"), AUTO("auto");

    companion object {
        fun of(id: String?): SceneStyle = entries.firstOrNull { it.id == id } ?: CLASSIC

        /** What [s] draws under a theme that is [dark] or not. */
        fun resolve(s: SceneStyle, dark: Boolean): SceneStyle = if (s == AUTO) (if (dark) NIGHT else CLASSIC) else s

        /**
         * The stored choice, or the start one: a new install ([newInstall]: the same rule as its «Графит»,
         * ThemeDefaults.firstTheme) gets [AUTO]; everyone else keeps the [CLASSIC] scene they know and can switch in the
         * settings. (It was «setup not done yet» before the merge with the themes: read when the 3D car first showed,
         * after the setup, a new install got the classic scene, and an update with the setup never finished the night one.)
         */
        fun initial(stored: String?, newInstall: Boolean): SceneStyle =
            stored?.let { of(it) } ?: if (newInstall) AUTO else CLASSIC
    }
}

/**
 * The arithmetic of «Ночная сцена» (ui/CarScene.kt): where the dots of the floor are, where each speed streak runs, the
 * tail-lights at the drawn size of the car. Sizes are pixels of the widget; a depth t along the floor runs from 0 at the
 * horizon to 1 at the widget's bottom edge, and the floor's y is horizon + (bottom − horizon)·t² (the road's perspective).
 * Nothing here allocates: it runs for every frame, into arrays the caller keeps.
 */
object SceneMath {
    /** The horizon, as a part of the widget's height. */
    const val HORIZON = 0.37f

    /** Rows of dots between the horizon and the bottom edge. */
    const val ROWS = 15

    /** Each row stands for this many metres of road: the dots come towards the viewer at the car's speed. */
    const val ROW_M = 4f

    /** Dot sizes (and their brightness): far, middle, near, nearest. One draw call each. */
    const val BUCKETS = 4

    /** Most dots in one row: the far rows are thinned out, they would merge into a line anyway. */
    const val MAX_PER_ROW = 44

    /** Room for every dot: x and y of each. */
    const val CAPACITY = (ROWS + 1) * MAX_PER_ROW * 2

    /** Speed streaks: none at a crawl, all of them from [FULL_KMH]. */
    const val STREAKS = 46
    const val STREAK_FROM_KMH = 3
    const val FULL_KMH = 100f

    /** A weak head unit draws the scene as one still picture: no dots moving, no streaks, no rim light. */
    fun still(tier: Tier): Boolean = tier == Tier.LOW

    /** The night scene's most frames a second, on any unit (spec F1: 30 on HIGH and MID). */
    const val MAX_HZ = 30f

    /** Frames a second the scene asks for at most: none on a still one, 30 otherwise (the road's own rate if lower). */
    fun hz(tier: Tier, roadHz: Float): Float = if (still(tier)) 0f else minOf(roadHz, MAX_HZ)

    /**
     * In the free layout other cards lie over the 3D car's (by default the tachometer and the speedometer at its sides):
     * the part of the car's card left clear for the speed, the button and the navigation face's cards, as fractions of
     * its width, [left, right]. A card counts when it covers half the car card's height or more; never narrower than
     * the middle tenth.
     */
    fun clearSpan(car: FreeRect, others: List<FreeRect>): FloatArray {
        var l = 0f
        var r = 1f
        for (o in others) {
            val y0 = maxOf(o.y, car.y)
            val y1 = minOf(o.y + o.h, car.y + car.h)
            if ((y1 - y0) / car.h < 0.5f) continue
            val x0 = (o.x - car.x) / car.w
            val x1 = (o.x + o.w - car.x) / car.w
            if (x1 <= 0f || x0 >= 1f) continue
            if ((x0 + x1) / 2f < 0.5f) l = maxOf(l, x1) else r = minOf(r, x0)
        }
        return floatArrayOf(l.coerceIn(0f, 0.45f), r.coerceIn(0.55f, 1f))
    }

    /** Where the floor of a widget [h] tall is at depth [t]. */
    fun floorY(h: Float, t: Float): Float {
        val hz = h * HORIZON
        return hz + (h - hz) * t * t
    }

    /** The gap between neighbouring dots at depth [t]. */
    fun dotSpacing(h: Float, t: Float): Float = h * (0.016f + 0.18f * t * t)

    /** Half the width of the lane the car stands in, where no dot lies, at depth [t] of a widget [w] wide. */
    fun laneHalf(w: Float, h: Float, t: Float): Float = minOf(w * (0.10f + 0.05f * t), h * (0.02f + 0.40f * t * t) + w * 0.035f)

    /** The size bucket of depth [t]. */
    fun bucket(t: Float): Int = when {
        t < 0.30f -> 0
        t < 0.55f -> 1
        t < 0.80f -> 2
        else -> 3
    }

    /** A dot's radius in bucket [b] of a widget [h] tall. */
    fun dotRadius(h: Float, b: Int): Float = h * when (b) { 0 -> 0.0022f; 1 -> 0.0034f; 2 -> 0.0052f; else -> 0.0072f }

    /** How bright the dots of bucket [b] are (0..1). */
    fun dotAlpha(b: Int): Float = when (b) { 0 -> 0.30f; 1 -> 0.48f; 2 -> 0.70f; else -> 0.92f }

    /**
     * The floor's dots for a widget [w]×[h] with the rows moved on by [phase] (0..1 of a row): x, y pairs into
     * [out][bucket], their counts into [counts]. The rows are put in from the horizon towards the viewer, so within a
     * bucket the y values only grow.
     */
    fun dots(w: Float, h: Float, phase: Float, out: Array<FloatArray>, counts: IntArray) {
        for (b in 0 until BUCKETS) counts[b] = 0
        // a card with no room (squeezed to nothing) has no floor: a gap of 0 below would never end a row
        if (!(w >= 1f && h >= 1f)) return
        val cx = w / 2f
        for (k in 0..ROWS) {
            val t = (k + phase) / ROWS
            if (t <= 0.015f || t > 1f) continue
            val y = floorY(h, t)
            var gap = dotSpacing(h, t)
            // the far rows thinned to their share: as many on each side as fit, never more than the row may have
            // (counted in floats: a tiny gap made the Int count wrap round negative and skip the thinning)
            if (kotlin.math.floor((w / 2f) / gap) * 2f > MAX_PER_ROW) gap = (w / 2f) / (MAX_PER_ROW / 2)
            val lane = laneHalf(w, h, t)
            val b = bucket(t)
            val arr = out[b]
            var n = counts[b]
            var j = 0
            while (true) {
                val dx = (j + 0.5f) * gap
                if (dx > w / 2f) break
                j++
                if (dx < lane) continue
                if (n + 4 > arr.size) break
                arr[n] = cx - dx; arr[n + 1] = y
                arr[n + 2] = cx + dx; arr[n + 3] = y
                n += 4
            }
            counts[b] = n
        }
    }

    /** The floor's phase after [dt] seconds at [kmh]: one row every [ROW_M] metres, kept within 0..1. */
    fun phaseAfter(phase: Float, kmh: Float, dt: Float): Float {
        if (kmh < 0.5f || dt <= 0f) return phase
        // more than half a row in one frame reads as dots going backwards
        val step = (kmh / 3.6f * dt / ROW_M).coerceAtMost(0.45f)
        val p = (phase + step) % 1f
        return if (p < 0f) p + 1f else p
    }

    /** How strong the streaks are (0..1): none below 3 km/h, all from 100 km/h, more while pulling hard. */
    fun streakAmount(kmh: Int, accel: Float, nitro: Float): Float {
        if (kmh < STREAK_FROM_KMH) return 0f
        val bySpeed = ((kmh - STREAK_FROM_KMH) / (FULL_KMH - STREAK_FROM_KMH)).coerceIn(0f, 1f)
        return (bySpeed + accel.coerceAtLeast(0f) / 30f + nitro * 0.4f).coerceIn(0f, 1f)
    }

    /** How many streaks at [amount]: a few at a walk, all of them at full. */
    fun streakCount(amount: Float): Int = if (amount <= 0.01f) 0 else (6 + (STREAKS - 6) * amount).toInt().coerceAtMost(STREAKS)

    /** Directions of the streaks, x and y in turn; flattened, so they fan out along the floor more than up the sky. */
    val rays = FloatArray(STREAKS * 2).also { a ->
        for (i in 0 until STREAKS) {
            val rad = Math.toRadians(((i * 137.508f + 9f) % 360f).toDouble())
            a[i * 2] = cos(rad).toFloat()
            a[i * 2 + 1] = sin(rad).toFloat() * 0.5f
        }
    }

    /** Streak [i]'s own place in its run at road phase [road]: 0 at the vanishing point, 1 at the edge; wraps. */
    fun streakPhase(road: Float, i: Int): Float {
        val p = (road * 2f + i * 0.37f) % 1f
        return if (p < 0f) p + 1f else p
    }

    /**
     * Streak [i] at road phase [road] for a widget [w] wide with the vanishing point at [vx], [vy]: start and end into
     * [out] (x0, y0, x1, y1). [pull] lengthens it while accelerating (1 = plain).
     */
    fun streak(i: Int, road: Float, amount: Float, pull: Float, w: Float, vx: Float, vy: Float, out: FloatArray) {
        val ph = streakPhase(road, i)
        val dx = rays[i * 2]
        val dy = rays[i * 2 + 1]
        // in perspective: slow out of the vanishing point, rushing past at the edges (as lamp posts do)
        val r0 = w * 0.045f / (1f - 0.92f * ph)
        val r1 = r0 * (1f + (0.25f + 0.75f * amount) * 0.9f * pull)
        out[0] = vx + dx * r0; out[1] = vy + dy * r0
        out[2] = vx + dx * r1; out[3] = vy + dy * r1
    }

    /** What colour streak [i] gets: 0 the accent, 1 the theme's second hue, 2 the neighbouring hue, 3 white (one in seven). */
    fun streakHue(i: Int): Int = if (i % 7 == 3) 3 else i % 3

    /**
     * The tail-lights' sideways move, as a part of the frame's width, when the chase view turns [off] frames away from
     * the straight rear view (5° a frame): measured on the SG and the SK renders (tools/car_tails.py on frames 40–46),
     * some 4.3 % a frame, the same way for every model. Past [LAMP_FRAMES] the lamps go out rather than float.
     */
    fun tailShift(off: Int): Float = -0.043f * off

    const val LAMP_FRAMES = 3

    /** [frame] as a signed step from [drive] on a turntable of [count] frames: −count/2 … count/2. */
    fun frameOff(frame: Int, drive: Int, count: Int): Int {
        if (count <= 0) return 0
        var d = ((frame - drive) % count + count) % count
        if (d > count / 2) d -= count
        return d
    }

    /**
     * A lamp's rectangle from meta.json ([norm]: x0, y0, x1, y1 as parts of the frame) on the frame drawn at [ox], [oy],
     * [dw]×[dh]: into [out] as left, top, right, bottom in pixels.
     */
    fun tailRect(norm: FloatArray, ox: Float, oy: Float, dw: Float, dh: Float, out: FloatArray) {
        out[0] = ox + norm[0] * dw
        out[1] = oy + norm[1] * dh
        out[2] = ox + norm[2] * dw
        out[3] = oy + norm[3] * dh
    }

    /** How bright the tail-lights are: 0.6 standing, 0.8 driving, 1 braking (slowing by more than 3 km/h a second). */
    fun tailIntensity(kmh: Int, accel: Float): Float = when {
        accel < -3f && kmh >= 3 -> 1f
        kmh >= 3 -> 0.8f
        else -> 0.6f
    }

    /**
     * What the gear pill says: the lever's range from the TCU with the gear in D or M («D4», «M2»), the range alone
     * otherwise («R», «P/N», «3»), the gear worked out from revs and speed without a TCU («4»), null when there is none.
     * Never a P or N made up.
     */
    fun gearLabel(range: String?, gear: Int?, estimated: String?): String? = when {
        range == "D" || range == "M" -> range + (gear?.takeIf { it > 0 }?.toString() ?: "")
        range != null -> range
        else -> estimated
    }
}

/** The scene's two settings as states, so the widget follows a change at once; written through Repo.settings. */
object SceneSettings {
    val style by lazy { kotlinx.coroutines.flow.MutableStateFlow(SceneStyle.of(Repo.settings.car3dScene)) }
    val navFace by lazy { kotlinx.coroutines.flow.MutableStateFlow(NavFace.Mode.of(Repo.settings.navFace)) }
}
