package kg.forester.sg.rom

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** A table seen as a surface: where each cell comes on the screen, what is drawn first, which cell a finger is on. */
class RomSurface(val cols: Int, val rows: Int, values: DoubleArray) {
    /** The cell's height, 0 for the table's lowest value and 1 for its highest; .5 all over when they are all the same. */
    val heat: FloatArray

    init {
        val known = values.filter { it.isFinite() }
        val lo = known.minOrNull() ?: 0.0
        val hi = known.maxOrNull() ?: 0.0
        heat = FloatArray(cols * rows) { i -> values[i].let { if (hi <= lo) .5f else if (it.isFinite()) ((it - lo) / (hi - lo)).toFloat() else 0f } }
    }

    /** From where it is looked at: [turn] round the upright axis, [tilt] from the side (0) to straight above (90), degrees. */
    data class Look(val turn: Float = -35f, val tilt: Float = 35f) {
        /** After a finger has gone [dx], [dy] dp over it: the near side goes with the finger. */
        fun drawn(dx: Float, dy: Float): Look = Look(((turn + dx * SPEED + 180f) % 360f + 360f) % 360f - 180f, (tilt + dy * SPEED).coerceIn(LEAST, MOST))

        companion object {
            const val LEAST = 10f
            const val MOST = 85f
            private const val SPEED = .4f
        }
    }

    /** Points on the screen: x and y in pixels, depth larger for what is nearer. */
    class Spots(val x: FloatArray, val y: FloatArray, val depth: FloatArray)

    /** [n] points, each given by its place on the ground from -1 to 1 and its height from 0 to 1, on a screen of [w] by [h] with room left for the axes' names. */
    private fun project(look: Look, w: Float, h: Float, n: Int, across: (Int) -> Float, along: (Int) -> Float, up: (Int) -> Float): Spots {
        val a = Math.toRadians(look.turn.toDouble()); val b = Math.toRadians(look.tilt.toDouble())
        val sa = sin(a).toFloat(); val ca = cos(a).toFloat(); val sb = sin(b).toFloat(); val cb = cos(b).toFloat()
        // as large as fits whichever way it is turned, so it doesn't breathe under the finger; a little wider on a wide screen
        val tall = ROOM * (h / 2) / (DIAGONAL * sb + HIGH / 2 * cb)
        val side = ROOM * (w / 2) / DIAGONAL
        val sy = min(tall, side); val sx = min(side, sy * WIDER)
        val s = Spots(FloatArray(n), FloatArray(n), FloatArray(n))
        for (i in 0 until n) {
            val x = across(i); val z = along(i); val y = (up(i) - .5f) * HIGH
            val near = z * ca - x * sa
            s.x[i] = w / 2 + (x * ca + z * sa) * sx
            s.y[i] = h / 2 + (near * sb - y * cb) * sy
            s.depth[i] = near * cb + y * sb
        }
        return s
    }

    private fun across(c: Float): Float = if (cols > 1) 2 * c / (cols - 1) - 1 else 0f
    private fun along(r: Float): Float = if (rows > 1) 2 * r / (rows - 1) - 1 else 0f

    fun spots(look: Look, w: Float, h: Float): Spots = project(look, w, h, heat.size, { across((it % cols).toFloat()) }, { along((it / cols).toFloat()) }, { heat[it] })

    /** The floor's four corners in the same view, for the frame: the table's first cell, the end of its first line, the last cell, the start of its last line. */
    fun floor(look: Look, w: Float, h: Float): Spots = project(look, w, h, 4, { if (it == 1 || it == 2) 1f else -1f }, { if (it >= 2) 1f else -1f }, { 0f })

    /** How near a quad's middle is on the ground, whatever its height: over a hill the height would mix the order up. */
    internal fun floorDepth(look: Look, quad: Int): Float {
        val a = Math.toRadians(look.turn.toDouble())
        return (along(quad / cols + .5f) * cos(a) - across(quad % cols + .5f) * sin(a)).toFloat()
    }

    /** The quads by their first cell, the farthest first. */
    fun order(look: Look): List<Int> = (0 until rows - 1).flatMap { r -> (0 until cols - 1).map { r * cols + it } }.sortedBy { floorDepth(look, it) }

    /** The cell nearest to [x], [y], within [reach] of it; of two in one place, the one in front. */
    fun at(s: Spots, x: Float, y: Float, reach: Float): Int? = s.x.indices
        .filter { hypot(s.x[it] - x, s.y[it] - y) <= reach }
        .minWithOrNull(compareBy<Int> { hypot(s.x[it] - x, s.y[it] - y).toInt() }.thenByDescending { s.depth[it] })

    companion object {
        private const val HIGH = .9f
        private const val DIAGONAL = 1.4143f
        private const val ROOM = .86f
        private const val WIDER = 1.35f

        /** One line of figures is no surface. */
        fun fits(t: RomTable): Boolean = !t.switch && t.cols > 1 && t.rows > 1
    }
}
