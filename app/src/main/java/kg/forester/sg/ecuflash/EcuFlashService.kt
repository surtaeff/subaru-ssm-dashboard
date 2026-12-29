package kg.forester.sg.ecuflash

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kg.forester.sg.MainActivity
import kg.forester.sg.data.tr
import kg.forester.sg.ssm.SsmTrace

/** Keeps the process alive while [EcuFlash] works, whatever becomes of the app's other service and its window. It does nothing itself. */
class EcuFlashService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, tr("Прошивка блока"), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 38, Intent(this, MainActivity::class.java), if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this))
            .setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle(tr("CarPulse работает с блоком двигателя"))
            .setContentText(tr("Не выключайте зажигание и не трогайте кабель")).setContentIntent(open).setOngoing(true).build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(ID, n)
        }.onFailure { SsmTrace.log("ecuflash: foreground refused: $it", keep = true) }
        // the work was over before the system got to this; a start that came after it keeps the service
        if (keeper.shown()) stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() { keeper.gone(); super.onDestroy() }

    companion object {
        private const val CHANNEL = "ecuflash"
        private const val ID = 37
        private val keeper = FlashKeeper()

        fun start(ctx: Context) {
            keeper.begin()
            val i = Intent(ctx, EcuFlashService::class.java)
            runCatching { if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i) }
                .onFailure { SsmTrace.log("ecuflash: service not started: $it", keep = true) }
        }

        fun stop(ctx: Context) { if (keeper.over()) runCatching { ctx.stopService(Intent(ctx, EcuFlashService::class.java)) } }
    }
}
