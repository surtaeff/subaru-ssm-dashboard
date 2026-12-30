package kg.forester.sg.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The charge of the phone the app runs on, for its icon in the header: with the system's bars hidden there is nowhere else
 * to see it. A head unit has no battery of its own, or makes one up, so the icon is the driver's to switch on.
 */
object DeviceBattery {
    data class State(val percent: Int, val charging: Boolean) {
        /** Running low with nothing feeding it. */
        val low get() = !charging && percent <= LOW
        val critical get() = !charging && percent <= CRITICAL
    }

    const val LOW = 20
    const val CRITICAL = 10

    private val now = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = now

    /** What a battery broadcast says; null with no battery in the device or no level given. */
    fun of(level: Int, scale: Int, status: Int, present: Boolean): State? {
        if (!present || level < 0 || scale <= 0) return null
        return State((level * 100 / scale).coerceIn(0, 100),
            status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
    }

    private fun of(i: Intent) = of(i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), i.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
        i.getIntExtra(BatteryManager.EXTRA_STATUS, -1), i.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true))

    /** Listens until the returned function is called. The system hands over the last state at once. */
    fun listen(ctx: Context): () -> Unit {
        val app = ctx.applicationContext
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { now.value = of(i) }
        }
        val on = runCatching { app.registerReceiver(r, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { now.value = of(it) } }.isSuccess
        return { if (on) runCatching { app.unregisterReceiver(r) } }
    }
}
