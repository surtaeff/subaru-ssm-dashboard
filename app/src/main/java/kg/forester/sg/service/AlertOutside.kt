package kg.forester.sg.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import kg.forester.sg.MainActivity
import kg.forester.sg.data.Repo
import kg.forester.sg.data.tr
import kg.forester.sg.ssm.SsmTrace

/**
 * A warning while another app is in front (a navigator, music): the banner is on CarPulse's own screens only, so the
 * driver on the map heard of an overheating by voice, or not at all with the voice off. Here the same warning comes as an
 * Android notification that pops up as a card. Not a window of our own over the map: nothing to allow besides the
 * notifications, and nothing left hanging there if we die.
 *
 * One card at a time ([ID]). The words are the banner's; what is switched off in «Какие показывать» does not come here
 * either. The sound stays with the voice («Голосовые предупреждения»), the card itself is silent.
 */
object AlertOutside {
    /** [kg.forester.sg.data.Settings.alertsOutside]. */
    const val OFF = "off"
    const val DANGER = "danger"
    const val ALL = "all"

    private const val CHANNEL = "danger"
    /** The service's own notification is 1. */
    private const val ID = 2
    /** The condition's end is told by few kinds ([Alerts.clear]): a red card this old no longer speaks of now. */
    private const val DANGER_MS = 30 * 60_000L
    private const val TEST_IN_MS = 5000L

    /**
     * Whether a warning goes outside. [banner]: it gets the banner (its kind is not switched off); [visible]: CarPulse is
     * on the screen, whole or as a half of a split one, and shows the banner itself.
     */
    fun show(mode: String, level: Alerts.Level, banner: Boolean, visible: Boolean, demo: Boolean): Boolean = when {
        !banner || visible || demo -> false
        level == Alerts.Level.DANGER -> mode != OFF
        level == Alerts.Level.WARN -> mode == ALL
        else -> false
    }

    /** What the one card holds: a newer warning takes it, but a yellow one never takes it from a red one still there. */
    internal class Card {
        private var id: String? = null
        private var level = Alerts.Level.INFO

        /** Whether [newId] gets the card. [there]: the last one has not been swiped away or timed out. */
        fun take(newId: String, newLevel: Alerts.Level, there: Boolean): Boolean {
            if (there && id != null && level == Alerts.Level.DANGER && newLevel != Alerts.Level.DANGER) return false
            id = newId
            level = newLevel
            return true
        }

        /** Whether the end of [ofId]'s condition takes the card away. */
        fun over(ofId: String): Boolean = (id == ofId).also { if (it) id = null }

        fun gone() { id = null }
    }

    private val card = Card()
    private var ctx: Context? = null
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /** Between the activity's start and stop: also under a dialog of the system and as the resting half of a split screen. */
    val visible = kotlinx.coroutines.flow.MutableStateFlow(false)
    val appVisible: Boolean get() = visible.value

    fun init(app: Context) { ctx = app.applicationContext }

    /** From [Alerts.raise]; [banner]: it is on the banner as well. */
    @Synchronized
    fun raised(a: Alerts.Alert, banner: Boolean) {
        val c = ctx ?: return
        if (!show(Repo.settings.alertsOutside, a.level, banner, appVisible, Repo.settings.demo || Repo.linkDemo.value)) return
        runCatching {
            if (!card.take(a.id, a.level, there(c))) return
            val red = a.level == Alerts.Level.DANGER
            post(c, if (red) "Опасно" else "Предупреждение", a.text, red, if (red) DANGER_MS else kg.forester.sg.ui.ALERT_SHOW_MS)
        }.onFailure { SsmTrace.log("alert outside: $it") }
    }

    /** From [Alerts.clear]: the condition is over. */
    @Synchronized
    fun cleared(id: String) {
        if (card.over(id)) cancel()
    }

    /** The activity is on the screen: the banner is there with the same words. */
    @Synchronized
    fun appShown() {
        visible.value = true
        card.gone()
        cancel()
    }

    fun appHidden() { visible.value = false }

    /** «Проверить»: a harmless card in five seconds, on whatever is in front by then. */
    fun test() {
        val c = ctx ?: return
        main.postDelayed({
            runCatching { post(c, "Проверка", "Так выглядит предупреждение CarPulse", false, kg.forester.sg.ui.ALERT_SHOW_MS) }
                .onFailure { SsmTrace.log("alert outside: test: $it") }
        }, TEST_IN_MS)
    }

    private fun manager(c: Context) = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun there(c: Context) = runCatching { manager(c).activeNotifications.any { it.id == ID } }.getOrDefault(true)

    private val takeAway = Runnable { cancel() }

    private fun cancel() {
        val c = ctx ?: return
        main.removeCallbacks(takeAway)
        runCatching { manager(c).cancel(ID) }
    }

    private fun post(c: Context, title: String, text: String, red: Boolean, lastsMs: Long) {
        val nm = manager(c)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(channel())
        val open = PendingIntent.getActivity(c, 3, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val words = tr(text)
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, CHANNEL).setTimeoutAfter(lastsMs)
            // before channels a card pops up by its priority together with a sound or a vibration: one of no length
            else Notification.Builder(c).setPriority(Notification.PRIORITY_HIGH).setVibrate(longArrayOf(0L))
        nm.notify(ID, b.setContentTitle(tr(title)).setContentText(words)
            .setStyle(Notification.BigTextStyle().bigText(words))
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setColor(if (red) 0xFFE5484D.toInt() else 0xFFF5A524.toInt())
            .setContentIntent(open).setAutoCancel(true).setShowWhen(true)
            .build())
        if (Build.VERSION.SDK_INT < 26) {
            main.removeCallbacks(takeAway)
            main.postDelayed(takeAway, lastsMs)
        }
    }

    @androidx.annotation.RequiresApi(26)
    private fun channel() = NotificationChannel(CHANNEL, tr("Опасные предупреждения"), NotificationManager.IMPORTANCE_HIGH).apply {
        setSound(null, null)
        enableVibration(false)
    }

    /** What Android lets us do: nothing, notifications that don't pop up, or all of it. */
    enum class Allowed { NONE, NO_CARDS, YES }

    fun allowed(c: Context): Allowed = runCatching {
        val nm = manager(c)
        val ch = if (Build.VERSION.SDK_INT >= 26) nm.getNotificationChannel(CHANNEL)?.importance else null
        when {
            Build.VERSION.SDK_INT >= 24 && !nm.areNotificationsEnabled() -> Allowed.NONE
            ch != null && ch < NotificationManager.IMPORTANCE_HIGH -> Allowed.NO_CARDS
            else -> Allowed.YES
        }
    }.getOrDefault(Allowed.YES)

    /** Android's page where the notifications, or ([cards]) our pop-up ones, are switched on. */
    fun openSettings(c: Context, cards: Boolean) {
        val own = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", c.packageName, null))
        val page = when {
            Build.VERSION.SDK_INT < 26 -> own
            cards -> Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, c.packageName).putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, CHANNEL)
            else -> Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, c.packageName)
        }
        // a head unit's cut-down settings may lack the page: the app's own one is there everywhere
        for (i in listOf(page, own)) if (runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
}
