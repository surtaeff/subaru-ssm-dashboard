package kg.forester.sg.data

import kotlin.math.cos
import kotlin.math.sin

/**
 * The look behind the 3D car on the home screen:
 * - [CLASSIC]: the road, the grid floor and the NFS blur, as it always was;
 * - [NIGHT]: «Ночная сцена», the car from behind on a lane under a glowing horizon, a floor of dots beside it, light
 *   trails on the road while driving, lit tail-lights;
 * - [ROAD]: «Ночная трасса», the same view on a wet motorway between mountains and a town (ui/NightRoadBg.kt), its lane
 *   lines running while driving;
 * - [AUTO]: «Ночная» on the dark themes, «Классика» on the light ones.
 */
enum class SceneStyle(val id: String) {
    CLASSIC("classic"), NIGHT("night"), ROAD("road"), AUTO("auto");

    /** The car from behind, graded for the night with its lamps lit: every scene but the classic one (ask a resolved style). */
    val dark: Boolean get() = this == NIGHT || this == ROAD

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
 * The arithmetic of «Ночная сцена» (ui/CarScene.kt): the road the car stands on, its markings, the dots of the floor
 * beside it, the light trails lying on the road while driving, the tail-lights at the drawn size of the car. Sizes are
 * pixels of the widget. A depth s on the ground runs from 0 at the horizon to 1 at the widget's bottom edge, which is
 * [Z0] metres from the camera: a point [z] metres away is at s = Z0 / z, at y = horizon + (bottom − horizon)·s, and x
 * metres to the side is x·[Road.mPx]·s pixels off the centre (the road's own perspective, so a dash 3 m long is short far
 * away and long near). The dots of the floor keep their own depth t (y = horizon + (bottom − horizon)·t²).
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

    /** The row the car's tyres stand on, as a part of the widget's height: every model stands on the same line. */
    const val CONTACT = 0.87f

    /** The frame drawn this many widget heights wide at most (the car itself is about half of it). */
    const val FRAME_W = 1.5f

    /** The width the car has where it meets the road ("ground" in meta.json), in metres: it sets the road's scale. */
    const val TRACK_M = 1.8f

    /** Half the lane: its glowing edges are this far from the centre line. */
    const val EDGE_M = 1.3f

    /** The dashed markings, inside the edges, just outside the tyres. */
    const val MARK_M = 1.0f

    /** «Ночная трасса»: half the car's lane on the motorway, and its outer edges (three lanes). */
    const val LANE_M = 1.75f
    const val SHOULDER_M = 5.25f

    /** The dots keep this far from the road's edge. */
    const val VERGE_M = 0.25f

    /** Metres from the camera to the widget's bottom edge (s = 1). With [ROW_M] the dashes and the dots near the
     *  bottom pass at the same pace. */
    const val Z0 = 30f

    /** A dash and the gap after it (a dashed lane line: 2 m on, 4 m off; two or three beside the car). */
    const val DASH_M = 2f
    const val GAP_M = 4f
    const val PERIOD_M = DASH_M + GAP_M

    /** Dashes on each side at most; past [FAR_S] they are a pixel and behind the car. */
    const val DASHES = 48
    const val FAR_S = 0.1f

    /** The distance driven is kept within this loop: a multiple of [ROW_M], [PERIOD_M] and the trails' run. */
    const val LOOP_M = 1152f

    /** Light trails on the road: none below [TRAIL_FROM_KMH], all of them from [FULL_KMH]. */
    const val TRAILS = 32
    const val TRAIL_FROM_KMH = 25
    const val FULL_KMH = 100f

    /** A trail runs from [TRAIL_FAR_M] to [TRAIL_NEAR_M] (under the bottom edge), [TRAIL_PACE] times the car's speed. */
    const val TRAIL_FAR_M = 306f
    const val TRAIL_NEAR_M = 18f
    const val TRAIL_PACE = 1.5f

    /**
     * A weak head unit gets the scene in its plain form: what stands is one picture, over it the lane lines, the posts and
     * the dots come on [PLAIN_HZ] times a second; no trails, no glows on the wet road, no rim light. (It was all one still
     * picture up to beta25, and looked broken beside the classic road, which does move there: TG, 2026-12-25.)
     */
    fun plain(tier: Tier): Boolean = tier == Tier.LOW
    const val PLAIN_HZ = 15f

    /** The night scene's most frames a second: 60 on a strong unit (what passes close by moves far in a 30th), 30 on the rest. */
    fun maxHz(tier: Tier): Float = if (tier == Tier.HIGH) 60f else 30f

    /** Frames a second the scene asks for at most (the road's own rate if lower). */
    fun hz(tier: Tier, roadHz: Float): Float = minOf(roadHz, if (plain(tier)) PLAIN_HZ else maxHz(tier))

    /**
     * What stands beside the road and passes by: a post every [POST_M] metres, a reflector every [REFLECTOR_M]; both
     * divide [LOOP_M]. The motorway runs [ROAD_PACE] times the distance driven: its markings are twice as long.
     */
    const val POST_M = 48f
    const val REFLECTOR_M = 24f
    const val ROAD_PACE = 2f

    /** The depth s of the [k]th of the things standing every [every] metres, the nearest first, after [m] metres. */
    fun standing(k: Int, every: Float, m: Float): Float = Z0 / (Z0 * 0.8f + k * every + every - (m % every))

    /** How much of a post's light is on the car (0..1): all as it stands beside the car. */
    fun lampPass(m: Float): Float {
        val beside = Z0 / ((CONTACT - HORIZON) / (1f - HORIZON))
        val z = (Z0 * 0.8f + POST_M - (m % POST_M) - beside) / POST_M
        val off = kotlin.math.abs(z - kotlin.math.floor(z + 0.5f)) * 2f
        return (1f - off) * (1f - off)
    }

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
     * The floor's dots for a widget [w]×[h] with the rows moved on by [phase] (0..1 of a row), none on [road] (its far end
     * swung to [vx]) or near its edges: x, y pairs into [out][bucket], their counts into [counts]. The rows are put in
     * from the horizon towards the viewer, so within a bucket the y values only grow.
     */
    fun dots(w: Float, h: Float, phase: Float, road: Road, vx: Float, out: Array<FloatArray>, counts: IntArray) {
        for (b in 0 until BUCKETS) counts[b] = 0
        // a card with no room (squeezed to nothing) has no floor: a gap of 0 below would never end a row
        if (!(w >= 1f && h >= 1f)) return
        val cx = w / 2f
        for (k in 0..ROWS) {
            val t = (k + phase) / ROWS
            if (t <= 0.015f || t > 1f) continue
            val y = floorY(h, t)
            val s = t * t
            var gap = dotSpacing(h, t)
            // the far rows thinned to their share: as many on each side as fit, never more than the row may have
            // (counted in floats: a tiny gap made the Int count wrap round negative and skip the thinning)
            if (kotlin.math.floor((w / 2f) / gap) * 2f > MAX_PER_ROW) gap = (w / 2f) / (MAX_PER_ROW / 2)
            val mid = road.centre(s, vx)
            val hole = road.half(s, EDGE_M + VERGE_M) + 2f
            val b = bucket(t)
            val arr = out[b]
            var n = counts[b]
            var j = 0
            while (true) {
                val dx = (j + 0.5f) * gap
                if (dx > w / 2f) break
                j++
                if (n + 4 > arr.size) break
                val l = cx - dx
                val r = cx + dx
                if (kotlin.math.abs(l - mid) >= hole) { arr[n] = l; arr[n + 1] = y; n += 2 }
                if (kotlin.math.abs(r - mid) >= hole) { arr[n] = r; arr[n + 1] = y; n += 2 }
            }
            counts[b] = n
        }
    }

    /**
     * The distance driven after [dt] seconds at [kmh], from [m] metres, within [LOOP_M]. One frame moves at most 45 % of
     * a row of dots: more reads as the floor going backwards.
     */
    fun metresAfter(m: Float, kmh: Float, dt: Float): Float {
        if (kmh < 0.5f || dt <= 0f) return m
        val step = (kmh / 3.6f * dt).coerceAtMost(0.45f * ROW_M)
        val r = (m + step) % LOOP_M
        return if (r < 0f) r + LOOP_M else r
    }

    /** The floor's rows moved on (0..1 of a row) after [m] metres. */
    fun rowPhase(m: Float): Float = (m % ROW_M) / ROW_M

    /**
     * Dash [k] of a lane line after [m] metres driven: its near and far depth into [out] (s, 1 at the bottom edge, near
     * first). False once it is past [FAR_S]: the dashes after it are farther still. A dash comes towards the viewer as
     * the car drives on, and comes back one period further when it has passed under the bottom edge.
     */
    fun dash(k: Int, m: Float, out: FloatArray): Boolean {
        val near = Z0 * 0.8f + k * PERIOD_M - (m % PERIOD_M)
        val far = near + DASH_M
        val sFar = Z0 / far
        if (sFar < FAR_S) return false
        out[0] = Z0 / near
        out[1] = sFar
        return true
    }

    /** How strong the trails are (0..1): none below 25 km/h, all from 100 km/h, more while pulling hard. */
    fun trailAmount(kmh: Int, accel: Float, nitro: Float): Float {
        if (kmh < TRAIL_FROM_KMH) return 0f
        val bySpeed = ((kmh - TRAIL_FROM_KMH + 1) / (FULL_KMH - TRAIL_FROM_KMH + 1)).coerceIn(0f, 1f)
        return (bySpeed + accel.coerceAtLeast(0f) / 30f + nitro * 0.4f).coerceIn(0f, 1f)
    }

    /** How many trails at [amount]: a few at 25 km/h, all of them at full. */
    fun trailCount(amount: Float): Int = if (amount <= 0.01f) 0 else (6 + (TRAILS - 6) * amount).toInt().coerceAtMost(TRAILS)

    /**
     * Where each trail runs: metres to the side of the centre line. Four on the lane, under the car (seen in front of
     * it); the rest beside the road, more of them near it, a few far out on the floor.
     */
    val trailX = FloatArray(TRAILS) { i ->
        val side = if (i % 2 == 0) 1f else -1f
        if (i < 4) side * (if (i < 2) 0.3f else 0.75f)
        else side * (1.7f + 7.8f * Math.pow(((i * 0.618034f + 0.1f) % 1f).toDouble(), 1.3).toFloat())
    }

    /**
     * Each trail's own start along its run (0..1): scattered, and not in step with [trailX] (a sequence tied to it
     * made the far-out trails come and go together, the floor empty for seconds); a left one half a run behind its
     * right neighbour, so neither side of the road is ever bare.
     */
    private val trailOff = FloatArray(TRAILS) { i ->
        val v = kotlin.math.sin((i / 2 * 7 + 3) * 12.9898 + 0.74) * 43758.5453
        ((v - kotlin.math.floor(v) + 0.5 * (i % 2)) % 1.0).toFloat()
    }

    /**
     * Trail [i] after [m] metres at [amount]: the depth of its head (near, bright) and its tail into [out] (s, head
     * first), then how far it has come in (0 just born far away … 1), to fade it in. It lies on the road at [trailX] and
     * runs towards the viewer at [TRAIL_PACE] times the car's speed, longer the faster the car goes.
     */
    fun trail(i: Int, m: Float, amount: Float, out: FloatArray) {
        val run = TRAIL_FAR_M - TRAIL_NEAR_M
        val u = ((m * TRAIL_PACE) / run + trailOff[i]) % 1f
        val head = TRAIL_FAR_M - u * run
        val tail = head + 20f + 110f * amount
        out[0] = Z0 / head
        out[1] = Z0 / tail
        out[2] = (u / 0.15f).coerceAtMost(1f)
    }

    /** What colour trail [i] gets: 0 the accent, 1 the theme's second hue, 2 the neighbouring hue, 3 white (one in seven). */
    fun trailHue(i: Int): Int = if (i % 7 == 3) 3 else i % 3

    /**
     * The width of the frame drawn in the night scene, at the camera's rest: [FRAME_W] heights, less where the car
     * ([carW] of its frame) must fit [carShare] of the width; [carScale] is the size picked in the settings.
     */
    fun frameWidth(w: Float, h: Float, carShare: Float, carW: Float, carScale: Float): Float =
        minOf(w * carShare / carW.coerceAtLeast(0.35f), h * FRAME_W) * carScale

    /** The top of a frame [dh] tall whose car stands ([groundY] of the frame) on the road's [CONTACT] row. */
    fun frameTop(h: Float, dh: Float, groundY: Float): Float = h * CONTACT - groundY * dh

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

    /** The lamps as side lights: well under the brake lights, or the car seems to brake all the time. */
    const val SIDE_LIGHTS = 0.3f

    /** How bright the tail-lights are: [SIDE_LIGHTS], 1 braking (slowing by more than 3 km/h a second). */
    fun tailIntensity(kmh: Int, accel: Float): Float = when {
        accel < -3f && kmh >= 3 -> 1f
        else -> SIDE_LIGHTS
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

/**
 * The road under the car in a widget of one size: where the lane is at each depth s (see [SceneMath]). Set from the car
 * as it is drawn, so every model's tyres stand on it with room to spare. Kept by the drawing and set again only when
 * the size or the car changes; nothing here allocates.
 */
class Road {
    var w = 0f; private set
    var h = 0f; private set
    /** The horizon's row. */
    var hz = 0f; private set
    /** The car's centre line. */
    var cx = 0f; private set
    /** The row the tyres stand on, and its depth. */
    var contactY = 0f; private set
    var contactS = 1f; private set
    /** Pixels a metre to the side at the bottom edge (s = 1); 0: no road (no room, or no car to stand on it). */
    var mPx = 0f; private set

    val ok: Boolean get() = mPx > 0f

    /** For a widget [w]×[h] with the car [carPx] wide where it meets the road. */
    fun set(w: Float, h: Float, carPx: Float) {
        this.w = w; this.h = h
        hz = h * SceneMath.HORIZON
        cx = w / 2f
        contactY = h * SceneMath.CONTACT
        contactS = (SceneMath.CONTACT - SceneMath.HORIZON) / (1f - SceneMath.HORIZON)
        mPx = if (w >= 1f && h >= 1f && carPx > 0f) carPx / (SceneMath.TRACK_M * contactS) else 0f
    }

    /** The row of depth [s]. */
    fun y(s: Float): Float = hz + (h - hz) * s

    /** The depth of row [y] (below the horizon). */
    fun s(y: Float): Float = if (h > hz) (y - hz) / (h - hz) else 0f

    /** The centre line at depth [s]: at the car it is the car's, far away it swings to [vx] (a turn ahead). */
    fun centre(s: Float, vx: Float): Float {
        val k = (1f - s).coerceIn(0f, 1f)
        return cx + (vx - cx) * k * k
    }

    /** Half of a width [m] metres either side of the centre, at depth [s], in pixels. */
    fun half(s: Float, m: Float): Float = m * mPx * s

    /** x of a line [m] metres right of the centre line (left: negative) at depth [s]. */
    fun x(s: Float, m: Float, vx: Float): Float = centre(s, vx) + m * mPx * s
}

/** The scene's two settings as states, so the widget follows a change at once; written through Repo.settings. */
object SceneSettings {
    val style by lazy { kotlinx.coroutines.flow.MutableStateFlow(SceneStyle.of(Repo.settings.car3dScene)) }
    val navFace by lazy { kotlinx.coroutines.flow.MutableStateFlow(NavFace.Mode.of(Repo.settings.navFace)) }
}
