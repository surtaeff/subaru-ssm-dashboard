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
    /**
     * [level] 0…4, -1 not known; [gen] «4G» and the like, null not known; [sim] a SIM ready; [data] the internet goes
     * through it; [cell] a cellular network is up (the active one or not), or a USB modem's link carries the internet.
     */
    data class State(val level: Int = -1, val gen: String? = null, val sim: Boolean = false, val data: Boolean = false, val cell: Boolean = false)

    /** What the header draws: bars by the level, the network without bars, a SIM without service, nothing at all. */
    enum class Glyph { BARS, NETWORK, NO_SERVICE, NONE }

    /**
     * A USB modem may give no level and no SIM state to Android, only its network: then the network glyph without bars
     * rather than «no SIM». Crossed only when nothing at all is known.
     */
    fun glyphOf(st: State): Glyph = when {
        st.level > 0 && (st.sim || st.cell) -> Glyph.BARS
        st.cell || st.data -> Glyph.NETWORK
        st.sim -> Glyph.NO_SERVICE
        else -> Glyph.NONE
    }

    val state = MutableStateFlow(State())
    private var users = 0
    private var listener: PhoneStateListener? = null
    private var last: SignalStrength? = null

    /**
     * What says this unit has a modem, or null when nothing does. Not FEATURE_TELEPHONY alone: Maxim's Allwinner K2401
     * (2026-12-20) has the SIM in a USB LTE modem (Fibocom MG661) and its firmware does not declare telephony at all.
     * Asked again each time (the settings opening, a USB device coming): a modem plugged in later counts.
     */
    fun detect(ctx: Context): String? {
        val tm = runCatching { ctx.getSystemService(TelephonyManager::class.java) }.getOrNull()
        val usb = runCatching {
            (ctx.getSystemService(Context.USB_SERVICE) as? android.hardware.usb.UsbManager)?.deviceList?.values
                ?.map { it.vendorId to it.productId }
        }.getOrNull().orEmpty()
        return detectOf(
            feature = runCatching { ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) }.getOrDefault(false),
            phoneType = runCatching { tm?.phoneType ?: TelephonyManager.PHONE_TYPE_NONE }.getOrDefault(TelephonyManager.PHONE_TYPE_NONE),
            simState = runCatching { tm?.simState ?: TelephonyManager.SIM_STATE_UNKNOWN }.getOrDefault(TelephonyManager.SIM_STATE_UNKNOWN),
            cellular = cellularUp(ctx),
            usb = usb,
        )
    }

    fun present(ctx: Context): Boolean = detect(ctx) != null

    /**
     * The decision of [detect] on what was read: the telephony feature, a phone type, a SIM in any state but absent or
     * unknown, a cellular network up, a known USB modem attached. The text names it for the settings' hint.
     */
    fun detectOf(feature: Boolean, phoneType: Int, simState: Int, cellular: Boolean, usb: Collection<Pair<Int, Int>>): String? {
        UsbModems.find(usb)?.let { return "USB-модем $it" }
        return when {
            feature -> "модем устройства"
            phoneType != TelephonyManager.PHONE_TYPE_NONE -> "модем устройства"
            simState != TelephonyManager.SIM_STATE_ABSENT && simState != TelephonyManager.SIM_STATE_UNKNOWN -> "SIM-карта"
            cellular -> "мобильная сеть"
            else -> null
        }
    }

    /** Any cellular network up, not only the active one (Wi-Fi may carry the internet while the SIM is there too). */
    private fun cellularUp(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true }
    }.getOrDefault(false)

    /** The generation by the radio of the serving cell (its CellSignalStrength class); null when not one of these. */
    fun genOf(radio: String?): String? = when (radio) {
        "CellSignalStrengthNr" -> "5G"
        "CellSignalStrengthLte" -> "4G"
        "CellSignalStrengthWcdma", "CellSignalStrengthTdscdma" -> "3G"
        "CellSignalStrengthGsm" -> "2G"
        else -> null
    }

    /** Starts listening while something shows the icon (main thread: the listener takes its looper). */
    /** Counts USB devices coming and going: the settings and the header ask [detect] again on it. */
    val changes = MutableStateFlow(0)

    /** A known USB modem attached (see [UsbModems]); looked at on start and when a USB device comes or goes. */
    @Volatile private var usbModem = false

    fun usbChanged(ctx: Context) {
        usbModem = runCatching {
            val usb = ctx.getSystemService(Context.USB_SERVICE) as? android.hardware.usb.UsbManager
            UsbModems.find(usb?.deviceList?.values?.map { it.vendorId to it.productId }.orEmpty()) != null
        }.getOrDefault(false)
        changes.value++
    }

    fun start(ctx: Context) {
        if (users++ > 0) { refresh(ctx); return }
        usbChanged(ctx)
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
        val active = runCatching { cm?.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
        val data = active?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        // a USB modem in RNDIS/ECM mode is an Ethernet link to Android: with one plugged in, that is the mobile network
        val usbData = active?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true && usbModem
        val cell = data || usbData || cellularUp(ctx)
        val s = last
        val level = s?.let { runCatching { it.level }.getOrNull() } ?: -1
        val gen = if (s != null && Build.VERSION.SDK_INT >= 29) runCatching { genOf(s.cellSignalStrengths.firstOrNull()?.javaClass?.simpleName) }.getOrNull() else null
        val known = sim || cell
        val st = State(if (known) level else -1, if (known) gen else null, sim, data || usbData, cell)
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
            "android.settings.DATA_USAGE_SETTINGS",
            android.provider.Settings.ACTION_WIRELESS_SETTINGS,
            android.provider.Settings.ACTION_SETTINGS,
        )
        for (a in tries) if (runCatching { ctx.startActivity(Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
}

/**
 * The header's own icons, «Внешний вид» → «Меню и панели»: [mobile] the network, [slots] up to [MAX_APPS] apps, each
 * chosen by itself (Maxim, 2026-12-20: «иконки не могу менять, заменять»; before, the first N launch buttons).
 * A slot is "sc:<id>" a launch button (opened as it is set there, split screen too), "app:<pkg>" or
 * "app:<pkg>/<activity>" any installed app, or "#<n>" the n-th launch button: what the old count setting meant, kept
 * for those who had it until they change a slot ([pinned]).
 */
data class TopIcons(val mobile: Boolean = false, val slots: List<String> = emptyList(), /** This device's own charge ([DeviceBattery]). */ val charge: Boolean = false) {
    /** What a slot opens: a launch button or an app by its package (and launcher activity, when it has several). */
    sealed class Slot {
        abstract val key: String
        data class Launch(val sc: Shortcut) : Slot() { override val key get() = "sc:${sc.id}" }
        data class App(val pkg: String, val activity: String? = null) : Slot() {
            override val key get() = "app:" + if (activity == null) pkg else "$pkg/$activity"
        }
    }

    /** The slots that still open something: a launch button removed since leaves its slot empty in the header. */
    fun resolved(shortcuts: List<Shortcut>): List<Slot> = slots.mapNotNull { resolve(it, shortcuts) }

    /**
     * The old positions made the buttons they point at now, so moving a launch button no longer moves the header. One
     * pointing past the last button stays as it is: the slots keep their places, the settings' rows their numbers.
     */
    fun pinned(shortcuts: List<Shortcut>): TopIcons = copy(slots = capped(shortcuts).slots.map { ref ->
        if (ref.startsWith("#")) resolve(ref, shortcuts)?.key ?: ref else ref
    })

    /**
     * Without the old count's positions past the last launch button: «3» with one button meant one icon, not two
     * slots «Кнопка запуска удалена» in the settings. A slot the driver chose stays, its button removed or not.
     */
    fun capped(shortcuts: List<Shortcut>): TopIcons = copy(slots = slots.filterNot { ref ->
        ref.startsWith("#") && (ref.drop(1).toIntOrNull() ?: Int.MAX_VALUE) >= shortcuts.size
    })

    /** Slot [i] set to [ref] (pinned first); past the end it is added, up to [MAX_APPS]. */
    fun withSlot(i: Int, ref: String, shortcuts: List<Shortcut>): TopIcons {
        val l = pinned(shortcuts).slots.toMutableList()
        if (i in l.indices) l[i] = ref else if (l.size < MAX_APPS) l += ref
        return copy(slots = l)
    }

    fun withoutSlot(i: Int, shortcuts: List<Shortcut>): TopIcons {
        val l = pinned(shortcuts).slots.toMutableList()
        if (i in l.indices) l.removeAt(i)
        return copy(slots = l)
    }

    companion object {
        const val MAX_APPS = 3

        /** The old setting «the first [count] launch buttons», as slots: no more than there are [shortcuts]. */
        fun legacy(count: Int, shortcuts: Int = MAX_APPS): List<String> = List(count.coerceIn(0, minOf(MAX_APPS, shortcuts.coerceAtLeast(0)))) { "#$it" }

        fun parse(raw: String): List<String> = raw.split('|').map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_APPS)

        fun format(slots: List<String>): String = slots.take(MAX_APPS).joinToString("|")

        fun ofApp(a: InstalledApp): String = Slot.App(a.pkg, a.activity).key

        fun resolve(ref: String, shortcuts: List<Shortcut>): Slot? = when {
            ref.startsWith("#") -> ref.drop(1).toIntOrNull()?.let { shortcuts.getOrNull(it) }?.let { Slot.Launch(it) }
            ref.startsWith("sc:") -> ref.drop(3).toLongOrNull()?.let { id -> shortcuts.firstOrNull { it.id == id } }?.let { Slot.Launch(it) }
            ref.startsWith("app:") -> ref.drop(4).takeIf { it.isNotBlank() }?.let {
                val pkg = it.substringBefore('/')
                Slot.App(pkg, it.substringAfter('/', "").ifEmpty { null })
            }
            else -> null
        }
    }
}
