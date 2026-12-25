package kg.forester.sg.ui

import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Between the numbers of an axis and the plot. */
val AxisGap = 6.dp

/** Where a label [label] px tall goes in a column [room] tall whose plot starts and ends half a [line] in: its middle on the mark. */
internal fun axisLabelTop(at: Float, room: Int, line: Int, label: Int): Int =
    (line / 2f + at * (room - line).coerceAtLeast(0) - label / 2f).roundToInt()

/**
 * A chart with the numbers of its axis on the left, for every chart of the app: each number's middle is on its line, the
 * first and the last ones too, for the plot is half a line of text shorter at either end. (Set out by SpaceBetween beside
 * a plot of the full height, they were up to half a line off.) [marks]: how far down (0 the top, 1 the bottom) and what.
 */
@Composable
fun AxisPlot(marks: List<Pair<Float, String>>, size: TextUnit, width: Dp, modifier: Modifier = Modifier, chart: @Composable BoxScope.() -> Unit) {
    val line = size.lineDp()
    Row(modifier) {
        Layout(
            { marks.forEach { (_, text) -> FitText(text, size, color = C.Sub, textAlign = TextAlign.End) } },
            Modifier.width(width).fillMaxHeight(),
        ) { labels, c ->
            val placed = labels.map { it.measure(Constraints(minWidth = c.maxWidth, maxWidth = c.maxWidth, maxHeight = c.maxHeight)) }
            layout(c.maxWidth, c.maxHeight) {
                placed.forEachIndexed { i, p -> p.place(0, axisLabelTop(marks[i].first, c.maxHeight, line.roundToPx(), p.height)) }
            }
        }
        Spacer(Modifier.width(AxisGap))
        Box(Modifier.weight(1f).fillMaxHeight().padding(vertical = line / 2), content = chart)
    }
}

/** The evenly spaced marks of [texts], from the top down. */
fun evenMarks(texts: List<String>): List<Pair<Float, String>> =
    texts.mapIndexed { i, t -> (if (texts.size < 2) 0.5f else i / (texts.size - 1f)) to t }

/** The numbers drawn on a chart's own canvas: one paint and its measures for a drawing, the middle of the text on a point. */
class AxisInk(val sizePx: Float) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = sizePx }
    private val down = -(paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2f

    /** The height of a line of it. */
    val line = sizePx * 1.2f

    fun width(text: String): Float = paint.measureText(kg.forester.sg.data.tr(text))

    /** [text] with its middle at [y]; [align] says what of it is at [x]. */
    fun draw(scope: DrawScope, text: String, x: Float, y: Float, color: Color, align: Paint.Align = Paint.Align.LEFT) {
        paint.color = color.toArgb()
        paint.textAlign = align
        scope.drawContext.canvas.nativeCanvas.drawText(kg.forester.sg.data.tr(text), x, y + down, paint)
    }
}

/** The left ends of labels [widths] wide centred on [centres], kept in 0..[room]; null = left out, it would touch the one before. */
internal fun spacedLabels(centres: List<Float>, widths: List<Float>, room: Float, gap: Float): List<Float?> {
    var end = Float.NEGATIVE_INFINITY
    return centres.indices.map { i ->
        val left = (centres[i] - widths[i] / 2f).coerceIn(0f, (room - widths[i]).coerceAtLeast(0f))
        if (left < end + gap) null else left.also { end = it + widths[i] }
    }
}

/** A round step of 1, 2 or 5 for an axis [span] long with at most [most] marks past its start. */
internal fun roundStep(span: Double, most: Int): Double {
    val raw = span / most.coerceAtLeast(1)
    val mag = Math.pow(10.0, kotlin.math.floor(kotlin.math.log10(raw.coerceAtLeast(1e-9))))
    return listOf(1.0, 2.0, 5.0, 10.0).map { it * mag }.first { it >= raw - 1e-9 }
}
