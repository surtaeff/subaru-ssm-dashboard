package kg.forester.sg.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kg.forester.sg.data.Repo
import kg.forester.sg.data.tr

/**
 * One floating widget (service/FloatWidgets): the name, the number, the unit on a dark plate that is read over a light map
 * and a dark one. A finger moves it; a tap shows its buttons for a few seconds: smaller, larger, open CarPulse, away.
 */
@SuppressLint("ViewConstructor")
class FloatView(ctx: Context, val id0: String, private var size: Int) : View(ctx) {
    var onDrag: (Int, Int) -> Unit = { _, _ -> }
    var onDrop: () -> Unit = {}
    var onSize: (Int) -> Unit = {}
    var onClose: () -> Unit = {}
    var onOpen: () -> Unit = {}
    /** [wantW] or [wantH] has changed. */
    var onRoom: () -> Unit = {}

    /** A finger is on it: its place is the finger's now. */
    var held = false
        private set
    var wantW = 1
        private set
    var wantH = 1
        private set

    private val d = ctx.resources.displayMetrics.density
    private var name = ""
    private var value = "—"
    private var unit = ""
    private var warn = false
    private var dim = false
    private var buttons = false

    private val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE60B0F18.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFA9B4C6.toInt() }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 2.5f * d; color = 0xFFE8EDF6.toInt() }
    private val box = RectF()

    private val hide = Runnable { showButtons(false) }

    init { contentDescription = id0; measureAll() }

    fun size(s: Int) { if (s != size) { size = s; measureAll(); invalidate() } }

    /** The reading of now; true when the window has to change its size. */
    fun show(m: MetricCtx): Boolean {
        val ind = Metrics.of(id0, Repo.rrAvailable.value)
        val v = ind?.read?.invoke(m)
        val n = tr(ind?.short ?: id0.removePrefix("rr:"))
        val t = ind?.text(v) ?: "—"
        val u = tr(ind?.unit ?: "")
        val w = ind?.warn(v) == true
        val old = m.stale || (ind != null && ind.old?.invoke(m) == true)
        if (n == name && t == value && u == unit && w == warn && old == dim) return false
        name = n; value = t; unit = u; warn = w; dim = old
        contentDescription = "$n $t $u"
        val ww = wantW
        val hh = wantH
        measureAll()
        invalidate()
        return ww != wantW || hh != wantH
    }

    private fun measureAll() {
        val k = floatArrayOf(0.8f, 1f, 1.35f)[size.coerceIn(0, 2)] * d
        small.textSize = 14f * k
        big.textSize = 30f * k
        val text = maxOf(small.measureText(name), big.measureText(value) + if (unit.isEmpty()) 0f else 5f * k + small.measureText(unit))
        // only ever wider for the same size: a window that breathes with every digit is worse than a little room
        val w = (text + 24f * k).toInt()
        val row = if (buttons) BUTTON * d else 0f
        wantW = maxOf(w, (72f * k).toInt(), if (buttons) (4 * BUTTON * d).toInt() else 0, if (sizeOf == size && !buttons) widest else 0)
        if (!buttons) { sizeOf = size; widest = wantW }
        wantH = (8f * k + small.textSize * 1.2f + big.textSize * 1.12f + 7f * k + row).toInt()
    }

    private var sizeOf = -1
    private var widest = 0

    override fun onDraw(c: Canvas) {
        val k = floatArrayOf(0.8f, 1f, 1.35f)[size.coerceIn(0, 2)] * d
        val e = edge.strokeWidth / 2
        box.set(e, e, width - e, height - e)
        c.drawRoundRect(box, 12f * d, 12f * d, plate)
        edge.color = if (warn) 0xFFFF5A4F.toInt() else 0x66A9B4C6
        c.drawRoundRect(box, 12f * d, 12f * d, edge)
        val x = 12f * k
        var y = 8f * k + small.textSize
        c.drawText(name, x, y, small)
        y += big.textSize * 1.05f
        big.color = if (warn) 0xFFFF7A6E.toInt() else 0xFFFFFFFF.toInt()
        big.alpha = if (dim) 110 else 255
        c.drawText(value, x, y, big)
        if (unit.isNotEmpty()) c.drawText(unit, x + big.measureText(value) + 5f * k, y, small)
        if (buttons) {
            val b = width / 4f
            val cy = height - BUTTON * d / 2
            val r = 8f * d
            c.drawLine(8f * d, height - BUTTON * d, width - 8f * d, height - BUTTON * d, edge)
            fun at(i: Int) = b * (i + 0.5f)
            c.drawLine(at(0) - r, cy, at(0) + r, cy, line)
            c.drawLine(at(1) - r, cy, at(1) + r, cy, line); c.drawLine(at(1), cy - r, at(1), cy + r, line)
            // an arrow out of the corner: CarPulse itself
            c.drawLine(at(2) - r, cy + r, at(2) + r, cy - r, line); c.drawLine(at(2) - r * 0.2f, cy - r, at(2) + r, cy - r, line)
            c.drawLine(at(2) + r, cy - r, at(2) + r, cy + r * 0.2f, line)
            c.drawLine(at(3) - r, cy - r, at(3) + r, cy + r, line); c.drawLine(at(3) - r, cy + r, at(3) + r, cy - r, line)
        }
    }

    private fun showButtons(on: Boolean) {
        removeCallbacks(hide)
        if (on) postDelayed(hide, BUTTONS_MS)
        if (on == buttons) return
        buttons = on
        measureAll()
        onRoom()
        invalidate()
    }

    private var lastX = 0f
    private var lastY = 0f
    private var moved = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = e.rawX; lastY = e.rawY; moved = false; held = true }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - lastX
                val dy = e.rawY - lastY
                if (!moved && dx * dx + dy * dy < SLOP * SLOP * d * d) return true
                moved = true
                onDrag(dx.toInt(), dy.toInt())
                lastX += dx.toInt(); lastY += dy.toInt()
            }
            MotionEvent.ACTION_UP -> { held = false; if (moved) onDrop() else tap(e.x, e.y) }
            MotionEvent.ACTION_CANCEL -> { held = false; if (moved) onDrop() }
        }
        return true
    }

    private fun tap(x: Float, y: Float) {
        if (!buttons || y < height - BUTTON * d) { showButtons(!buttons); return }
        showButtons(true)
        when ((x / (width / 4f)).toInt()) {
            0 -> onSize(-1)
            1 -> onSize(1)
            2 -> { showButtons(false); onOpen() }
            else -> onClose()
        }
    }

    override fun onDetachedFromWindow() { removeCallbacks(hide); super.onDetachedFromWindow() }

    private companion object {
        /** A button's side, dp: a finger in a moving car. */
        const val BUTTON = 48f
        const val SLOP = 8f
        const val BUTTONS_MS = 5000L
    }
}
