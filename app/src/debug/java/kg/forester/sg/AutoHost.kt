package kg.forester.sg

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.ImageReader
import android.os.IBinder
import android.util.Log
import androidx.car.app.HandshakeInfo
import androidx.car.app.IAppHost
import androidx.car.app.IAppManager
import androidx.car.app.ICarApp
import androidx.car.app.ICarHost
import androidx.car.app.IOnDoneCallback
import androidx.car.app.ISurfaceCallback
import androidx.car.app.SessionInfo
import androidx.car.app.SessionInfoIntentEncoder
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.TemplateWrapper
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.serialization.Bundleable
import kg.forester.sg.data.AutoDisplay
import kg.forester.sg.service.AutoCarService
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Debug builds, by adb: `am broadcast -n kg.forester.sg/.AutoHostReceiver --ei w 800 --ei h 480`. A stand-in for the car:
 * it binds [AutoCarService] and goes through the same calls as Android Auto (the handshake, the session, the template,
 * the surface with its free area, a tap, the surface taken away), and keeps what was drawn in autohost/. Not Android
 * Auto: nothing here says a car will let the app in, and the car's own buttons are not in the pictures.
 */
@SuppressLint("RestrictedApi")
class AutoHostReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val pending = goAsync()
        val app = c.applicationContext
        Thread {
            runCatching { run(app, i.getIntExtra("w", 800), i.getIntExtra("h", 480), i.getIntExtra("dpi", 160)) }
                .onFailure { Log.e(TAG, "failed", it) }
            Log.i(TAG, "done")
            pending.finish()
        }.start()
    }

    private fun run(app: Context, w: Int, h: Int, dpi: Int) {
        val dir = File(app.getExternalFilesDir(null), "autohost").apply { mkdirs() }
        val bound = CountDownLatch(1)
        var binder: IBinder? = null
        val conn = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName?, b: IBinder?) { binder = b; bound.countDown() }
            override fun onServiceDisconnected(n: ComponentName?) = Unit
        }
        val bind = Intent("androidx.car.app.CarAppService").setClass(app, AutoCarService::class.java)
        SessionInfoIntentEncoder.encode(SessionInfo(SessionInfo.DISPLAY_TYPE_MAIN, "test"), bind)
        check(app.bindService(bind, conn, Context.BIND_AUTO_CREATE)) { "not bound" }
        check(bound.await(10, TimeUnit.SECONDS)) { "no binder" }
        val car = ICarApp.Stub.asInterface(binder)
        var surface: ISurfaceCallback? = null
        val gotSurface = CountDownLatch(1)
        val appHost = object : IAppHost.Stub() {
            override fun invalidate() = Unit
            override fun showToast(t: CharSequence?, d: Int) = Unit
            override fun setSurfaceCallback(cb: ISurfaceCallback?) { surface = cb; if (cb != null) gotSurface.countDown() }
            override fun sendLocation(l: android.location.Location?) = Unit
            override fun showAlert(a: Bundleable?) = Unit
            override fun dismissAlert(id: Int) = Unit
            override fun openMicrophone(r: Bundleable?): Bundleable? = null
        }
        val host = object : ICarHost.Stub() {
            override fun startCarApp(i: Intent?) = Unit
            override fun getHost(type: String?): IBinder? = if (type == "app") appHost else null
            override fun finish() = Unit
        }
        call("handshake") { car.onHandshakeCompleted(Bundleable.create(HandshakeInfo(app.packageName, 5)), it) }
        call("create") { car.onAppCreate(host, Intent().setClass(app, AutoCarService::class.java), app.resources.configuration, it) }
        call("start") { car.onAppStart(it) }
        call("resume") { car.onAppResume(it) }
        val man = IAppManager.Stub.asInterface(appManager(car))
        val t = (call("template") { man.getTemplate(it) } as TemplateWrapper).template as NavigationTemplate
        Log.i(TAG, "template ${t.javaClass.simpleName}, buttons ${t.actionStrip?.actions?.size}")
        check(gotSurface.await(5, TimeUnit.SECONDS)) { "no surface callback" }
        val cb = surface!!
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        val box = Bundleable.create(SurfaceContainer(reader.surface, w, h, dpi))
        call("area") { cb.onStableAreaChanged(Rect(0, h / 6, w, h), it) }
        call("surface") { cb.onSurfaceAvailable(box, it) }
        for (p in AutoDisplay.cfgOf(AutoDisplay.ID).pages.indices) {
            Thread.sleep(1500)
            save(reader, File(dir, "${w}x$h-page${p + 1}.png"))
            cb.onClick(w / 2f, h / 2f)
        }
        Thread.sleep(2500)
        Log.i(TAG, "shown ${AutoDisplay.shown.value}, page after a round ${AutoDisplay.pageOf(AutoDisplay.ID)}")
        call("surface gone") { cb.onSurfaceDestroyed(box, it) }
        reader.close()
        Thread.sleep(500)
        call("pause") { car.onAppPause(it) }
        call("stop") { car.onAppStop(it) }
        app.unbindService(conn)
        Thread.sleep(1500)
        Log.i(TAG, "session open after unbinding: ${AutoDisplay.session}, shown ${AutoDisplay.shown.value}")
    }

    private fun appManager(car: ICarApp): IBinder {
        var b: IBinder? = null
        val l = CountDownLatch(1)
        car.getManager("app", object : IOnDoneCallback.Stub() {
            override fun onSuccess(r: Bundleable?) { b = r?.get() as? IBinder ?: (r?.get() as? android.os.IInterface)?.asBinder(); l.countDown() }
            override fun onFailure(r: Bundleable?) { Log.e(TAG, "manager: ${r?.get()}"); l.countDown() }
        })
        l.await(5, TimeUnit.SECONDS)
        return b ?: error("no app manager")
    }

    private fun call(what: String, f: (IOnDoneCallback) -> Unit): Any? {
        val l = CountDownLatch(1)
        var out: Any? = null
        var bad: Any? = null
        f(object : IOnDoneCallback.Stub() {
            override fun onSuccess(r: Bundleable?) { out = r?.get(); l.countDown() }
            override fun onFailure(r: Bundleable?) { bad = r?.get() ?: "failure"; l.countDown() }
        })
        check(l.await(8, TimeUnit.SECONDS)) { "$what: no answer" }
        check(bad == null) { "$what: $bad" }
        Log.i(TAG, "$what ok")
        return out
    }

    private fun save(r: ImageReader, f: File) {
        val img = r.acquireLatestImage() ?: run { Log.e(TAG, "no frame for ${f.name}"); return }
        val p = img.planes[0]
        val full = Bitmap.createBitmap(p.rowStride / p.pixelStride, img.height, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(p.buffer)
        val b = Bitmap.createBitmap(full, 0, 0, img.width, img.height)
        img.close()
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Log.i(TAG, "saved ${f.name}")
    }

    companion object { private const val TAG = "AutoHost" }
}
