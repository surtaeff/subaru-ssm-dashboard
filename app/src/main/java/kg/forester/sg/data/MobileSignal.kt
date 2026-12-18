package kg.forester.sg.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.SignalStrength
import android.telephony.TelephonyManager
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The mobile network for the header's icon («Мобильная сеть в верхней строке»): bars, the generation, a SIM or none,
 * whether the internet goes through it. Only what Android gives without asking the driver for a permission: the
 * signal strength (its level, and since Android 10 the radio of the serving cell, which says 2G…5G), the SIM state
 * and the active network's transport. The network type proper (getDataNetworkType) needs READ_PHONE_STATE: not asked.
 */
object MobileSignal {
    /** [level] 0…4, -1 not known; [gen] «4G» and the like, null not known; [sim] a SIM ready; [data] the internet goes through it. */
    data class State(val level: Int = -1, val gen: String? = null, val sim: Boolean = false, val data: Boolean = false)

    val state = MutableStateFlow(State())
    private var users = 0
    private var listener: PhoneStateListener? = null
    private var last: SignalStrength? = null

    /** A head unit without a modem has nothing to show. */
    fun present(ctx: Context): Boolean = runCatching { ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) }.getOrDefault(false)

    /** The generation by the radio of the serving cell (its CellSignalStrength class); null when not one of these. */
    fun genOf(radio: String?): String? = when (radio) {
        "CellSignalStrengthNr" -> "5G"
        "CellSignalStrengthLte" -> "4G"
        "CellSignalStrengthWcdma", "CellSignalStrengthTdscdma" -> "3G"
        "CellSignalStrengthGsm" -> "2G"
        else -> null
    }

    /** Starts listening while something shows the icon (main thread: the listener takes its looper). */
    fun start(ctx: Context) {
        if (users++ > 0) { refresh(ctx); return }
        val tm = ctx.getSystemService(TelephonyManager::class.java) ?: return
        @Suppress("DEPRECATION")
        val l = object : PhoneStateListener() {
            @Deprecated("Deprecated in Java")
            override fun onSignalStrengthsChanged(s: SignalStrength?) { last = s; refresh(ctx) }
        }
        listener = l
        // no permission is needed for the signal strength; a firmware that refuses anyway leaves the bars unknown
        @Suppress("DEPRECATION")
        runCatching { tm.listen(l, PhoneStateListener.LISTEN_SIGNAL_STRENGTHS) }
        refresh(ctx)
    }

    fun stop(ctx: Context) {
        if (users == 0 || --users > 0) return
        val tm = ctx.getSystemService(TelephonyManager::class.java)
        @Suppress("DEPRECATION")
        listener?.let { l -> runCatching { tm?.listen(l, PhoneStateListener.LISTEN_NONE) } }
        listener = null
    }

    /** The SIM and the active network again (they change without a signal event: Wi-Fi on, the SIM out). */
    fun refresh(ctx: Context) {
        val tm = ctx.getSystemService(TelephonyManager::class.java)
        val sim = runCatching { tm?.simState == TelephonyManager.SIM_STATE_READY }.getOrDefault(false)
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val data = runCatching {
            cm?.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        }.getOrDefault(false)
        val s = last
        val level = s?.let { runCatching { it.level }.getOrNull() } ?: -1
        val gen = if (s != null && Build.VERSION.SDK_INT >= 29) runCatching { genOf(s.cellSignalStrengths.firstOrNull()?.javaClass?.simpleName) }.getOrNull() else null
        val st = State(if (sim) level else -1, if (sim) gen else null, sim, data)
        if (st != state.value) state.value = st
    }

    /**
     * The SIM's settings on a tap: «Мобильная сеть» where the firmware has it, else the network settings, else the
     * settings at all; firmwares leave out one or another.
     */
    fun openSettings(ctx: Context) {
        val tries = listOf(
            android.provider.Settings.ACTION_DATA_ROAMING_SETTINGS,
            android.provider.Settings.ACTION_NETWORK_OPERATOR_SETTINGS,
            android.provider.Settings.ACTION_WIRELESS_SETTINGS,
            android.provider.Settings.ACTION_SETTINGS,
        )
        for (a in tries) if (runCatching { ctx.startActivity(Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
}

/** The header's own icons, «Внешний вид» → «Меню и панели»: [mobile] the network, [apps] the first app shortcuts. */
data class TopIcons(val mobile: Boolean = false, val apps: Int = 0) {
    companion object { const val MAX_APPS = 3 }
}
