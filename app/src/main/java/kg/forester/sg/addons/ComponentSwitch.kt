package kg.forester.sg.addons

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/** Which of the manifest's components an add-on state wants on. Pure, for the test. */
object ComponentPlan {
    const val PLAYER = "kg.forester.sg.service.PlayerService"
    const val FYT_MUSIC = "kg.forester.sg.service.FytMusicService"
    const val MEDIA_LISTENER = "kg.forester.sg.service.MediaListener"

    fun of(on: Set<String>): Map<String, Boolean> = mapOf(
        PLAYER to (AddonCatalog.MEDIA in on),
        FYT_MUSIC to (AddonCatalog.MEDIA in on),
        // the other players' sessions (media), the navigator's hints (maps), «что играет» (the assistant)
        MEDIA_LISTENER to (AddonCatalog.MEDIA in on || AddonCatalog.MAPS in on || AddonCatalog.VOICE_ASSISTANT in on),
    )

    /**
     * The listener is asked to bind again at the process's first look (reconcile), not only right after it is switched
     * on: a kill between the switch and that request (FYT units kill hard) left it on in the manifest and never bound
     * again, the access granted, the hints and «что играет» silent until a reboot.
     */
    fun rebind(reconcile: Boolean, changedOn: Boolean, wanted: Boolean, granted: Boolean, sdk: Int): Boolean =
        sdk >= 24 && wanted && (changedOn || (reconcile && granted))
}

/**
 * Switches the manifest components of switched-off add-ons off, so nothing from outside (the head unit's player, the
 * notification listener) wakes the process for them. The notification access the driver gave stays granted.
 */
object ComponentSwitch {
    /** [reconcile]: the process's first sync (see [ComponentPlan.rebind]). */
    fun sync(ctx: Context, on: Set<String>, log: (String) -> Unit, reconcile: Boolean = false) {
        val pm = ctx.packageManager
        ComponentPlan.of(on).forEach { (cls, want) ->
            runCatching {
                val cn = ComponentName(ctx.packageName, cls)
                val now = pm.getComponentEnabledSetting(cn)
                val isOn = now != PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                if (isOn == want) {
                    if (cls == ComponentPlan.MEDIA_LISTENER && ComponentPlan.rebind(reconcile, false, want, granted(ctx), android.os.Build.VERSION.SDK_INT)) {
                        rebindNow(cn)
                        log("addons: MediaListener rebind asked")
                    }
                    return@runCatching
                }
                pm.setComponentEnabledSetting(
                    cn,
                    if (want) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
                log("addons: ${cls.substringAfterLast('.')} ${if (want) "on" else "off"}")
                if (cls == ComponentPlan.MEDIA_LISTENER && ComponentPlan.rebind(reconcile, want, want, true, android.os.Build.VERSION.SDK_INT))
                    rebindNow(cn)
            }.onFailure { log("addons: component $cls: $it") }
        }
    }

    private fun granted(ctx: Context): Boolean =
        runCatching { androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName) }.getOrDefault(false)
}

/** requestRebind exists from Android 7 (API 24); [ComponentPlan.rebind] already asks only there, this keeps lint and API 23 safe. */
private fun rebindNow(cn: ComponentName) {
    if (android.os.Build.VERSION.SDK_INT >= 24) runCatching { android.service.notification.NotificationListenerService.requestRebind(cn) }
}
