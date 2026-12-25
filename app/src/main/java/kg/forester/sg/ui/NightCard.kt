package kg.forester.sg.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * The last two minutes of one value, a point a second. The time is the uptime clock's: a head unit sets its own late.
 * No reading is kept as one: the line has a hole there, not a stroke from the value before it to the one after.
 */
class SparkLog(private val size: Int = 120) {
    private val v = FloatArray(size)
    private val t = LongArray(size)
    private var n = 0
    private var next = 0

    fun add(value: Float?, now: Long) {
        v[next] = value ?: Float.NaN; t[next] = now
        next = (next + 1) % size
        if (n < size) n++
    }

    /** Oldest first, (seconds ago, value), of the last [windowMs] only. */
    fun points(now: Long, windowMs: Long): List<Pair<Float, Float>> = pieces(now, windowMs).flatten()

    /** The same as the line's pieces: a new one after no reading, or after the card was off the screen (nothing was kept then). */
    fun pieces(now: Long, windowMs: Long): List<List<Pair<Float, Float>>> {
        val out = ArrayList<ArrayList<Pair<Float, Float>>>()
        var before = -1L
        for (k in 0 until n) {
            val i = (next - n + k + size) % size
            if (now - t[i] !in 0..windowMs) continue
            if (v[i].isNaN()) { before = -1L; continue }
            if (before < 0L || t[i] - before > BREAK_MS) out += ArrayList<Pair<Float, Float>>()
            out.last() += (now - t[i]) / 1000f to v[i]
            before = t[i]
        }
        return out
    }

    companion object {
        const val WINDOW_MS = 120_000L

        /** Three of the line's seconds with no point: a hole. */
        const val BREAK_MS = 3_500L

        /** The scale of a line of [values]: its own lowest and highest, but at least an eighth of [min]..[max], so noise stays flat. */
        fun scale(values: List<Float>, min: Float, max: Float): Pair<Float, Float> {
            if (values.isEmpty()) return min to max
            val lo = values.min()
            val hi = values.max()
            val need = (max - min) / 8f
            if (hi - lo >= need) return lo to hi
            val mid = (lo + hi) / 2f
            return mid - need / 2f to mid + need / 2f
        }
    }
}

/** The lines by value: a card coming back on the screen goes on with its own. Main thread only. */
private val sparks = HashMap<String, SparkLog>()

/** The line's colour goes with what the value is about, as on the mockup. */
private fun sparkColor(key: String): Color = when (key) {
    "battery", "boost", "alt", "gps" -> Color(0xFF2EE07A)
    "timing", "inj", "injDuty" -> Color(0xFFFFB020)
    "maf", "knock", "fuel", "per100", "load", "flkc", "fbkc" -> Color(0xFF9A5BFF)
    else -> Color(0xFF2F9BFF)
}

private val Fine = Color(0xFF3DDC84)

/** «Ночь»: the number on the left, «Норма» and the trip's lowest and highest on the right, the last two minutes along the foot. */
@Composable
internal fun NightBody(
    key: String, value: State<Float?>, min: Float, max: Float, format: String, rule: WarnRule, spec: LookSpec, flat: Boolean,
    stats: Boolean, room: Dp, statSp: Float, warn: Boolean, warnColor: Color, modifier: Modifier,
    title: @Composable () -> Unit, sub: (@Composable () -> Unit)?, number: @Composable (Modifier) -> Unit,
) {
    val known by remember(value) { derivedStateOf { value.value != null } }
    val judged = known && (rule.above != null || rule.below != null)
    Column(modifier) {
        title()
        Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            number(Modifier.weight(1f).fillMaxHeight())
            Spacer(Modifier.width(6.dp))
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (judged) Pill(if (warn) "Внимание" else "Норма", if (warn) warnColor else Fine, statSp)
                if (stats && room >= (if (judged) 84.dp else 56.dp)) NightRange(key, value, format, statSp, spec)
            }
        }
        sub?.invoke()
        if (room >= 52.dp) Spark(key, value, min, max, if (warn) warnColor else sparkColor(key), flat, Modifier.fillMaxWidth().height(minOf(room * 0.34f, 64.dp)))
    }
}

@Composable
private fun Pill(text: String, col: Color, sp: Float) = Box(
    Modifier.clip(RoundedCornerShape(50)).background(col.copy(alpha = 0.14f)).border(1.dp, col.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
) { T(text, sp.sp, col, FontWeight.SemiBold, maxLines = 1) }

@Composable
private fun NightRange(key: String, value: State<Float?>, format: String, sp: Float, spec: LookSpec) {
    val range = tripRangeState(key, value)
    val hi by remember(range, format) { derivedStateOf { range.value?.let { "↑ " + shown(format, it.second) } } }
    val lo by remember(range, format) { derivedStateOf { range.value?.let { "↓ " + shown(format, it.first) } } }
    hi?.let { T(it, sp.sp, LookMax, FontWeight.SemiBold, maxLines = 1) }
    lo?.let { T(it, sp.sp, LookMin, FontWeight.SemiBold, maxLines = 1) }
}

@Composable
private fun Spark(key: String, value: State<Float?>, min: Float, max: Float, col: Color, flat: Boolean, modifier: Modifier) {
    // a preset's picture holds still: a made-up line, and nothing written into the real one
    val frozen = LocalFrozen.current != null
    val log = remember(key, frozen) { if (frozen) SparkLog() else sparks.getOrPut(key) { SparkLog() } }
    val tick = remember { mutableIntStateOf(0) }
    if (!frozen) LaunchedEffect(log, value) {
        while (true) {
            // an old value is no reading of this second: it would draw a level stretch nobody measured
            log.add(value.value.takeUnless { kg.forester.sg.data.Repo.stale.value }, SystemClock.elapsedRealtime())
            tick.intValue++
            delay(1000)
        }
    }
    Box(modifier.graphicsLayer().drawWithCache {
        val line = Stroke(2.dp.toPx(), join = StrokeJoin.Round)
        val halo = Stroke(5.dp.toPx(), join = StrokeJoin.Round)
        val fill = Brush.verticalGradient(listOf(col.copy(alpha = 0.32f), Color.Transparent))
        val pad = 3.dp.toPx()
        val path = Path()
        val area = Path()
        val span = SparkLog.WINDOW_MS / 1000f
        onDrawBehind {
            tick.intValue
            val pieces = if (frozen) listOf((value.value ?: min).let { v -> List(25) { i -> (24 - i) * span / 24f to v + (max - min) * 0.05f * kotlin.math.sin(i * 0.9f) * (i % 5) / 4f } })
                else log.pieces(SystemClock.elapsedRealtime(), SparkLog.WINDOW_MS)
            fun x(ago: Float) = size.width * (1f - ago / span)
            // along the foot where there is no reading: before the first one, in the holes, after the last one
            var from = 0f
            val foot = size.height - pad
            val quiet = col.copy(alpha = 0.35f)
            for (p in pieces) {
                if (x(p.first().first) - from > line.width) drawLine(quiet, Offset(from, foot), Offset(x(p.first().first), foot), line.width)
                from = x(p.last().first)
            }
            if (pieces.isEmpty() || pieces.last().last().first * 1000f > SparkLog.BREAK_MS) drawLine(quiet, Offset(from, foot), Offset(size.width, foot), line.width)
            if (pieces.isEmpty()) return@onDrawBehind
            val (lo, hi) = SparkLog.scale(pieces.flatten().map { it.second }, min, max)
            path.reset(); area.reset()
            fun y(v: Float) = size.height - pad - (size.height - 2 * pad) * ((v - lo) / (hi - lo))
            for (p in pieces) {
                path.moveTo(x(p[0].first), y(p[0].second))
                area.moveTo(x(p[0].first), size.height)
                for ((ago, v) in p) { path.lineTo(x(ago), y(v)); area.lineTo(x(ago), y(v)) }
                area.lineTo(x(p.last().first), size.height); area.close()
            }
            drawPath(area, fill)
            if (!flat) drawPath(path, col.copy(alpha = 0.22f), style = halo)
            drawPath(path, col, style = line)
        }
    })
}
