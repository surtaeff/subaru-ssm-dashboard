package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Play
import kg.forester.sg.addons.InstallKind
import kg.forester.sg.data.Repo
import kg.forester.sg.video.rememberCarMoving

/**
 * «Останавливать видео на ходу» (uxfix #15): with it on, every player of «Видео» (ts.kg and oc.kg, Rutube and YouTube,
 * torrents) pauses above 5 km/h ([kg.forester.sg.video.VideoDriving]: 5 km/h to start, 2 km/h to stop, the ECU's
 * speed or a fresh GPS fix), and a press of «Смотреть» on the move is paused again. Stopped, the film waits for
 * «Продолжить»: it does not start by itself at every red light. Off, the video plays on the move as before (only a new
 * torrent can't be picked then).
 */
object VideoMoving {
    /** New installs stop the video on the move; an updated one keeps what it did. */
    fun defaultOn(kind: InstallKind): Boolean = kind == InstallKind.NEW

    /** Pause now: the switch is on, the car is moving, and the player means to play. */
    fun hold(on: Boolean, moving: Boolean, playWhenReady: Boolean): Boolean = on && moving && playWhenReady

    /**
     * The «Пауза на ходу» box goes once the film plays again with the car standing: by «Продолжить» or by the
     * player's own ▶ (wip/uxfix review: that left the box over the picture for the rest of the film).
     */
    fun release(moving: Boolean, playWhenReady: Boolean): Boolean = !moving && playWhenReady
}

/** Over a player's picture: pauses [player] on the move and shows why, then «Продолжить» once stopped. */
@Composable
fun BoxScope.StopVideoOnTheMove(player: Player) {
    val on = remember { Repo.settings.videoStopMoving }
    if (!on) return
    val moving = rememberCarMoving()
    val movingNow by rememberUpdatedState(moving)
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(moving) {
        if (VideoMoving.hold(on, moving, player.playWhenReady)) { player.pause(); held = true }
    }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // a new episode starting by itself, or «Смотреть» pressed: not while moving
                if (VideoMoving.hold(on, movingNow, playWhenReady)) { player.pause(); held = true }
                else if (VideoMoving.release(movingNow, playWhenReady)) held = false
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    if (!held) return
    Column(
        Modifier.align(Alignment.Center).widthIn(max = 520.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xDD000000)).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        T(if (moving) "Пауза на ходу" else "Машина стоит", 20.sp, Color.White, FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        T(
            if (moving) "Видео остановлено, пока машина едет. После остановки его можно продолжить"
            else "Можно смотреть дальше с того же места",
            15.sp, Color(0xFFCCCCCC), textAlign = TextAlign.Center,
        )
        if (!moving) {
            Spacer(Modifier.height(16.dp))
            Chip("Продолжить", true, { held = false; player.play() }, Lucide.Play)
        }
    }
}
