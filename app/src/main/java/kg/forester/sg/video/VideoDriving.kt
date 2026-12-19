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
    /** GPS alone says «moving» only above [MOVING_KMH] this long (wip/uxfix review: a parked car's fix drifts). */
    const val GPS_HOLD_MS = 3_000L
    /** ...and with a fix this good, when the receiver tells its accuracy. */
    const val GPS_ACCURACY_M = 20f

    fun speed(ecuKmh: Int?, gps: GpsFix?, nowElapsedMs: Long): Float {
        val g = gps?.takeIf { it.speedKnown && !it.network && (it.arrivedMs == 0L || nowElapsedMs - it.arrivedMs in 0..GPS_FRESH_MS) }?.speedKmh ?: 0f
        return maxOf(ecuKmh?.toFloat() ?: 0f, g)
    }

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
 * Whether the car moves, reading by reading (wip/uxfix review). The ECU's speed above [VideoDriving.MOVING_KMH] counts
 * at once; GPS alone (the ECU at 0, or none) only when it stays above that for [VideoDriving.GPS_HOLD_MS] with an
 * accuracy of [VideoDriving.GPS_ACCURACY_M] or better (a fix drifting in a yard or a garage passes 5 km/h for a moment),
 * so a broken speed sensor is still caught by a sustained GPS speed. Once moving, below
 * [VideoDriving.STOPPED_KMH] by both is stopped. The demo (its made-up drive is in both the ECU's values and the GPS)
 * never moves.
 */
class MoveJudge {
    var moving = false
        private set
    private var gpsFrom = -1L

    /** Takes a reading at [now] (elapsedRealtime); returns when to look again with no new reading, null: not needed. */
    fun update(ecuKmh: Int?, gps: GpsFix?, demo: Boolean, now: Long): Long? {
        if (demo) { moving = false; gpsFrom = -1L; return null }
        val ecu = ecuKmh?.toFloat() ?: 0f
        val g = VideoDriving.speed(null, gps?.takeIf { !it.accuracyKnown || it.accuracyM <= VideoDriving.GPS_ACCURACY_M }, now)
        if (moving) {
            moving = maxOf(ecu, g) >= VideoDriving.STOPPED_KMH
            gpsFrom = -1L
        } else if (ecu >= VideoDriving.MOVING_KMH) {
            moving = true
            gpsFrom = -1L
        } else if (g >= VideoDriving.MOVING_KMH) {
            if (gpsFrom < 0) gpsFrom = now
            if (now - gpsFrom >= VideoDriving.GPS_HOLD_MS) { moving = true; gpsFrom = -1L }
        } else gpsFrom = -1L
        val holdLeft = if (gpsFrom >= 0) (VideoDriving.GPS_HOLD_MS - (now - gpsFrom)).coerceAtLeast(1L) else null
        return listOfNotNull(holdLeft, VideoDriving.freshForMs(gps, now)).minOrNull()
    }
}

/**
 * Whether the car moves, by the ECU's speed and a fresh GPS one. The readings come several times a second: they are
 * followed in an effect, so the caller (the torrent player among them) is composed again only when the answer changes.
 */
@Composable
fun rememberCarMoving(): Boolean {
    val judge = remember { MoveJudge() }
    val moving = remember {
        judge.update(Repo.live.value.speedKmh, Repo.gps.value, Repo.demoOn.value || Repo.linkDemo.value, SystemClock.elapsedRealtime())
        mutableStateOf(judge.moving)
    }
    LaunchedEffect(Unit) {
        combine(Repo.live, Repo.gps, Repo.demoOn, Repo.linkDemo) { live, gps, demo, linkDemo ->
            Triple(live.speedKmh, gps, demo || linkDemo)
        }.distinctUntilChanged().collectLatest { (ecu, gps, demo) ->
            while (true) {
                val again = judge.update(ecu, gps, demo, SystemClock.elapsedRealtime())
                if (judge.moving != moving.value) moving.value = judge.moving
                // the GPS hold come to its end, or the fix too old, without waiting for a reading that may not come
                delay(again ?: break)
            }
        }
    }
    return moving.value
}
