package kg.forester.sg.service

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kg.forester.sg.data.AutoDisplay
import kg.forester.sg.data.DeviceTier
import kg.forester.sg.data.Repo
import kg.forester.sg.data.tr
import kg.forester.sg.ssm.SsmTrace
import kg.forester.sg.ui.ScreenLook
import kg.forester.sg.ui.ScreenRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * CarPulse on the car's screen over Android Auto. Google has no kind of app for gauges; only a navigator gets a surface
 * to draw on, so the app calls itself one and draws its own pages where the map would be (the owner's decision,
 * 2026-12-25). For the same reason it is not on Google Play, and a phone may have to be told to let it in: see the
 * steps in Настройки → «Датчики и экраны» → «Android Auto».
 */
class AutoCarService : CarAppService() {
    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        else HostValidator.Builder(applicationContext).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()

    override fun onCreateSession(): Session = AutoSession()
}

/** From the car opening CarPulse to the phone unplugged. */
class AutoSession : Session(), DefaultLifecycleObserver {
    init { lifecycle.addObserver(this) }

    override fun onCreateScreen(intent: Intent): Screen {
        val host = runCatching { carContext.hostInfo?.packageName }.getOrNull()
        SsmTrace.log("android auto: opened, host $host, car api ${runCatching { carContext.carAppApiLevel }.getOrDefault(0)}", keep = true)
        return AutoScreen(carContext)
    }

    override fun onCreate(owner: LifecycleOwner) {
        AutoDisplay.session = true
        // refused on Android 12+ when the phone counts the app as in the background: the page then says to open it
        runCatching { EcuService.start(carContext.applicationContext) }
            .onFailure { SsmTrace.log("android auto: the service did not start: $it", keep = true) }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        AutoDisplay.session = false
        AutoDisplay.shown.value = null
        SsmTrace.log("android auto: closed", keep = true)
        // background work is off and the app is not open on the phone: as when it leaves the phone's screen
        if (!Repo.settings.backgroundWork && !WakeWatch.appOnScreen) {
            val app = carContext.applicationContext
            app.stopService(Intent(app, EcuService::class.java))
        }
    }
}

/** The pages on the car's surface; a tap on it or the two buttons turn them. */
class AutoScreen(ctx: CarContext) : Screen(ctx), SurfaceCallback, DefaultLifecycleObserver {
    private val app: Context = ctx.applicationContext
    private val lock = Any()
    private var surface: Surface? = null
    private var w = 0
    private var h = 0
    private var stable: IntArray? = null
    private var visible: IntArray? = null
    private var page: Bitmap? = null
    private var turnedAt = System.currentTimeMillis()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint()

    init { lifecycle.addObserver(this) }

    override fun onCreate(owner: LifecycleOwner) {
        runCatching { carContext.getCarService(AppManager::class.java).setSurfaceCallback(this) }
            .onFailure { SsmTrace.log("android auto: no surface: $it", keep = true) }
    }

    override fun onDestroy(owner: LifecycleOwner) { scope.cancel() }

    override fun onGetTemplate(): Template {
        fun button(icon: Int, step: Int) = Action.Builder()
            .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, icon)).build())
            .setOnClickListener { turn(step) }.build()
        return NavigationTemplate.Builder()
            .setActionStrip(ActionStrip.Builder().addAction(button(kg.forester.sg.R.drawable.ic_auto_prev, -1))
                .addAction(button(kg.forester.sg.R.drawable.ic_auto_next, 1)).build())
            .build()
    }

    private fun turn(step: Int) {
        AutoDisplay.next(AutoDisplay.ID, step)
        turnedAt = System.currentTimeMillis()
    }

    override fun onClick(x: Float, y: Float) = turn(1)

    override fun onSurfaceAvailable(c: SurfaceContainer) {
        synchronized(lock) { surface = c.surface; w = c.width; h = c.height }
        SsmTrace.log("android auto: surface ${c.width}x${c.height} dpi ${c.dpi}", keep = true)
        loop?.cancel()
        loop = scope.launch { draw() }
    }

    override fun onSurfaceDestroyed(c: SurfaceContainer) {
        loop?.cancel()
        // a frame being put on it is over before the surface goes
        synchronized(lock) { surface = null }
        AutoDisplay.shown.value = null
    }

    override fun onVisibleAreaChanged(r: Rect) { visible = intArrayOf(r.left, r.top, r.right, r.bottom) }

    override fun onStableAreaChanged(r: Rect) { stable = intArrayOf(r.left, r.top, r.right, r.bottom) }

    private suspend fun CoroutineScope.draw() {
        var frames = 0
        var countedAt = System.currentTimeMillis()
        var failed = false
        while (isActive) {
            val t0 = System.currentTimeMillis()
            try { if (frame(t0)) frames++ } catch (e: Exception) {
                if (!failed) SsmTrace.log("android auto: frame: $e", keep = true)
                failed = true
            }
            val now = System.currentTimeMillis()
            if (now - countedAt >= 2000) {
                AutoDisplay.shown.value = AutoDisplay.Shown(w, h, frames * 1000f / (now - countedAt))
                frames = 0; countedAt = now
            }
            val fps = ScreenFrames.fpsFor(AutoDisplay.cfgOf(AutoDisplay.ID).fps.coerceIn(2, 30), DeviceTier.current.value, true)
            delay((1000L / fps - (now - t0)).coerceAtLeast(5))
        }
    }

    private fun frame(now: Long): Boolean {
        val cfg = AutoDisplay.cfgOf(AutoDisplay.ID)
        if (cfg.switchS > 0 && now - turnedAt > cfg.switchS * 1000L) turn(1)
        val m = ScreenRenderer.ctxNow()
        val p = cfg.pages[ScreenRenderer.pageToShow(cfg, AutoDisplay.pageOf(AutoDisplay.ID), m)]
        val look = ScreenLook.of(cfg.theme, true)
        val a = AutoDisplay.area(w, h, stable, visible)
        // a little off the edges: a car's screen may have round corners or a frame over them
        val edge = w / 100
        val aw = a[2] - a[0] - edge * 2
        val alert = Alerts.current.value
        val note = if (alert != null) tr(alert.text)
            else tr(AutoDisplay.note(EcuService.up, Repo.demoOn.value || Repo.linkDemo.value, Repo.link.value, m.stale))
        // the line under the page takes its room, so it covers no value
        val bar = if (note.isEmpty()) 0 else (h * 0.085f).toInt()
        val ah = a[3] - a[1] - (if (bar > 0) bar else edge)
        if (aw < 32 || ah < 32) return false
        val bmp = page?.takeIf { it.width == aw && it.height == ah } ?: Bitmap.createBitmap(aw, ah, Bitmap.Config.ARGB_8888).also { page = it }
        ScreenRenderer.render(app, p, aw, ah, false, m, look, bmp)
        synchronized(lock) {
            val s = surface?.takeIf { it.isValid } ?: return false
            val c = s.lockCanvas(null) ?: return false
            try {
                c.drawColor(look.bg.toArgb())
                c.drawBitmap(bmp, (a[0] + edge).toFloat(), a[1].toFloat(), null)
                if (bar > 0) {
                    val top = (a[3] - bar).toFloat()
                    val hot = alert != null && alert.level != Alerts.Level.INFO
                    if (hot) { fill.color = look.danger.toArgb(); c.drawRect(a[0].toFloat(), top, a[2].toFloat(), a[3].toFloat(), fill) }
                    text.color = if (hot) android.graphics.Color.WHITE else look.sub.toArgb()
                    text.textSize = bar * 0.52f
                    val pad = bar * 0.4f
                    val line = android.text.TextUtils.ellipsize(note, android.text.TextPaint(text), a[2] - a[0] - pad * 2, android.text.TextUtils.TruncateAt.END)
                    c.drawText(line.toString(), a[0] + pad, top + bar * 0.68f, text)
                }
            } finally { s.unlockCanvasAndPost(c) }
        }
        return true
    }
}
