package kg.forester.sg.video

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kg.forester.sg.data.GpsFix
import kg.forester.sg.data.Repo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

object VideoDriving {
    const val MOVING_KMH = 5f
    const val STOPPED_KMH = 2f
    const val GPS_FRESH_MS = 5_000L

    fun speed(ecuKmh: Int?, gps: GpsFix?, nowElapsedMs: Long): Float {
        val g = gps?.takeIf { it.speedKnown && !it.network && (it.arrivedMs == 0L || nowElapsedMs - it.arrivedMs in 0..GPS_FRESH_MS) }?.speedKmh ?: 0f
        return maxOf(ecuKmh?.toFloat() ?: 0f, g)
    }

    /**
     * The ECU's speed that counts: none in the demo (wip/uxfix review), whose made-up drive would pause a film or lock
     * the torrents of a car standing in a yard; a fresh GPS fix still counts then.
     */
    fun ecuSpeed(ecuKmh: Int?, demo: Boolean): Int? = if (demo) null else ecuKmh

    fun moving(wasMoving: Boolean, kmh: Float): Boolean = if (wasMoving) kmh >= STOPPED_KMH else kmh >= MOVING_KMH

    /**
     * How much longer [gps] counts in [speed] after [nowElapsedMs]; null if it doesn't count now or never gets old.
     * The answer is looked at again then: a lost GPS (a garage, a tunnel) sends nothing more, and its last fix must not
     * keep the car "moving".
     */
    fun freshForMs(gps: GpsFix?, nowElapsedMs: Long): Long? {
        val g = gps?.takeIf { it.speedKnown && !it.network && it.arrivedMs != 0L } ?: return null
        val age = nowElapsedMs - g.arrivedMs
        return if (age in 0..GPS_FRESH_MS) GPS_FRESH_MS - age + 1 else null
    }
}

/**
 * Whether the car moves, by the ECU's speed and a fresh GPS one. The readings come several times a second: they are
 * followed in an effect, so the caller (the torrent player among them) is composed again only when the answer changes.
 */
@Composable
fun rememberCarMoving(): Boolean {
    val moving = remember {
        val ecu = VideoDriving.ecuSpeed(Repo.live.value.speedKmh, Repo.demoOn.value || Repo.linkDemo.value)
        mutableStateOf(VideoDriving.moving(false, VideoDriving.speed(ecu, Repo.gps.value, SystemClock.elapsedRealtime())))
    }
    LaunchedEffect(Unit) {
        combine(Repo.live, Repo.gps, Repo.demoOn, Repo.linkDemo) { live, gps, demo, linkDemo ->
            VideoDriving.ecuSpeed(live.speedKmh, demo || linkDemo) to gps
        }.distinctUntilChanged().collectLatest { (ecu, gps) ->
            while (true) {
                val t = SystemClock.elapsedRealtime()
                val now = VideoDriving.moving(moving.value, VideoDriving.speed(ecu, gps, t))
                if (now != moving.value) moving.value = now
                // once the fix is too old, without waiting for a reading that may not come
                delay(VideoDriving.freshForMs(gps, t) ?: break)
            }
        }
    }
    return moving.value
}
