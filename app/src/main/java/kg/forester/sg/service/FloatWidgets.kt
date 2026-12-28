package kg.forester.sg.service

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import kg.forester.sg.MainActivity
import kg.forester.sg.data.FloatCfg
import kg.forester.sg.data.FloatList
import kg.forester.sg.data.Repo
import kg.forester.sg.ssm.SsmTrace
import kg.forester.sg.ui.FloatView
import kg.forester.sg.ui.ScreenRenderer
import kg.forester.sg.ui.wantsGear
import kg.forester.sg.ui.wantsTcu
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The floating widgets: a value of ours in a small window over a navigator or any other app, dragged where the driver
 * wants it (Alexander, 2026-12-28, as Torque has them). The windows are the service's, so they live while it does («Работать
 * в фоне»), and need Android's «Поверх других приложений». Plain views, not Compose: one line of text each, redrawn only
 * when it changes, and a head unit with a map in front has little to spare.
 */
class FloatWidgets(private val ctx: Context) {
    private class Shown(val view: FloatView, val lp: WindowManager.LayoutParams)

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val shown = LinkedHashMap<String, Shown>()

    fun start(scope: CoroutineScope) = scope.launch(Dispatchers.Main) {
        try {
            combine(Repo.floats, Repo.floatsOn, AlertOutside.visible) { l, on, app -> Triple(l, on, app) }.collectLatest { (l, on, app) ->
                val list = FloatList.shown(on, allowed(ctx), app, l)
                runCatching { sync(list) }.onFailure { SsmTrace.log("floating widgets: $it") }
                while (shown.isNotEmpty()) {
                    runCatching { tick() }.onFailure { SsmTrace.log("floating widgets: $it") }
                    delay(TICK_MS)
                }
            }
        } finally {
            // the service goes: no window may stay on the screen without its values
            for (id in shown.keys.toList()) remove(id)
        }
    }

    private fun sync(list: List<FloatCfg>) {
        for (id in shown.keys.toList()) if (list.none { it.id == id }) remove(id)
        for (c in list) {
            val s = shown[c.id]
            if (s == null) add(c) else { s.view.size(c.size); settle(s, c) }
        }
    }

    private fun add(c: FloatCfg) {
        @Suppress("DEPRECATION")
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        val lp = WindowManager.LayoutParams(1, 1, type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.START
        val view = FloatView(ctx, c.id, c.size)
        val s = Shown(view, lp)
        view.onDrag = { dx, dy -> drag(s, dx, dy) }
        view.onDrop = { save(s) }
        view.onSize = { d -> Repo.settings.floats = FloatList.resize(Repo.floats.value, c.id, d) }
        view.onClose = { Repo.settings.floats = FloatList.remove(Repo.floats.value, c.id) }
        view.onOpen = { open() }
        view.onRoom = { runCatching { settle(s) } }
        view.show(ScreenRenderer.ctxNow())
        fit(s, attached = false)
        put(s, c, attached = false)
        wm.addView(view, lp)
        shown[c.id] = s
        if (wantsTcu(c.id, "")) Repo.tcuShown.update { it + 1 } else if (wantsGear(c.id, "")) Repo.gearShown.update { it + 1 }
    }

    private fun remove(id: String) {
        val s = shown.remove(id) ?: return
        runCatching { wm.removeViewImmediate(s.view) }
        if (wantsTcu(id, "")) Repo.tcuShown.update { it - 1 } else if (wantsGear(id, "")) Repo.gearShown.update { it - 1 }
    }

    private fun tick() {
        val now = ScreenRenderer.ctxNow()
        for (s in shown.values) if (s.view.show(now)) settle(s)
    }

    /** The screen's room for the window: its shares of it are what is kept. */
    private fun room(s: Shown): Point = Point().also { p ->
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getSize(p)
        p.x = (p.x - s.lp.width).coerceAtLeast(1); p.y = (p.y - s.lp.height).coerceAtLeast(1)
    }

    /** The window as large as the view wants, and still whole on the screen. */
    private fun fit(s: Shown, attached: Boolean = true) {
        if (s.lp.width == s.view.wantW && s.lp.height == s.view.wantH) return
        s.lp.width = s.view.wantW; s.lp.height = s.view.wantH
        val r = room(s)
        s.lp.x = s.lp.x.coerceIn(0, r.x); s.lp.y = s.lp.y.coerceIn(0, r.y)
        if (attached) wm.updateViewLayout(s.view, s.lp)
    }

    /** Resized, it goes back to its own place: one at the right edge stays there when a digit or its buttons widen it. */
    private fun settle(s: Shown, c: FloatCfg? = Repo.floats.value.firstOrNull { it.id == s.view.id0 }) {
        fit(s)
        if (c != null && !s.view.held) put(s, c)
    }

    private fun put(s: Shown, c: FloatCfg, attached: Boolean = true) {
        val r = room(s)
        val x = (c.x * r.x).toInt()
        val y = (c.y * r.y).toInt()
        // where it is already, give or take the rounding: not moved under the finger that has just let it go
        if (attached && kotlin.math.abs(x - s.lp.x) <= 1 && kotlin.math.abs(y - s.lp.y) <= 1) return
        s.lp.x = x; s.lp.y = y
        if (attached) wm.updateViewLayout(s.view, s.lp)
    }

    private fun drag(s: Shown, dx: Int, dy: Int) {
        val r = room(s)
        s.lp.x = (s.lp.x + dx).coerceIn(0, r.x); s.lp.y = (s.lp.y + dy).coerceIn(0, r.y)
        runCatching { wm.updateViewLayout(s.view, s.lp) }
    }

    private fun save(s: Shown) {
        val r = room(s)
        Repo.settings.floats = FloatList.place(Repo.floats.value, s.view.id0, s.lp.x / r.x.toFloat(), s.lp.y / r.y.toFloat())
    }

    private fun open() {
        runCatching { ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
            .onFailure { SsmTrace.log("floating widgets: open failed $it") }
    }

    companion object {
        /** Four times a second: the needles are on our own screens, here it is a number at the edge of a map. */
        private const val TICK_MS = 250L

        fun allowed(c: Context): Boolean = android.provider.Settings.canDrawOverlays(c)

        /** Android's page for «Поверх других приложений»; false: this unit has none (a cut-down firmware), nor the app's own page. */
        fun askPermission(c: Context): Boolean {
            val uri = android.net.Uri.fromParts("package", c.packageName, null)
            return listOf(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .any { a -> runCatching { c.startActivity(Intent(a, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }
        }
    }
}
