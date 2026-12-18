package kg.forester.sg.video

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kg.forester.sg.data.GpsFix
import kg.forester.sg.data.Repo
import kotlinx.coroutines.flow.combine

object VideoDriving {
    const val MOVING_KMH = 5f
    const val STOPPED_KMH = 2f
    const val GPS_FRESH_MS = 5_000L

    fun speed(ecuKmh: Int?, gps: GpsFix?, nowElapsedMs: Long): Float {
        val g = gps?.takeIf { it.speedKnown && !it.network && (it.arrivedMs == 0L || nowElapsedMs - it.arrivedMs in 0..GPS_FRESH_MS) }?.speedKmh ?: 0f
        return maxOf(ecuKmh?.toFloat() ?: 0f, g)
    }

    fun moving(wasMoving: Boolean, kmh: Float): Boolean = if (wasMoving) kmh >= STOPPED_KMH else kmh >= MOVING_KMH
}

/**
 * Whether the car moves, by the ECU's speed and a fresh GPS one. The readings come several times a second: they are
 * followed in an effect, so the caller (the torrent player among them) is composed again only when the answer changes.
 */
@Composable
fun rememberCarMoving(): Boolean {
    val moving = remember {
        mutableStateOf(VideoDriving.moving(false, VideoDriving.speed(Repo.live.value.speedKmh, Repo.gps.value, SystemClock.elapsedRealtime())))
    }
    LaunchedEffect(Unit) {
        combine(Repo.live, Repo.gps) { live, gps -> live.speedKmh to gps }.collect { (ecu, gps) ->
            val now = VideoDriving.moving(moving.value, VideoDriving.speed(ecu, gps, SystemClock.elapsedRealtime()))
            if (now != moving.value) moving.value = now
        }
    }
    return moving.value
}
