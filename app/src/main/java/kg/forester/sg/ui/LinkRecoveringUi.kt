package kg.forester.sg.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kg.forester.sg.data.Repo

/** How long a recovery runs before the screen shows it: the quick ones (one request again) pass unseen. */
const val RECOVERING_SHOWN_AFTER_MS = 700L

/** The dashboards' values while a mute ECU is being brought back in place: the last ones, dimmed to this. */
const val RECOVERING_ALPHA = 0.5f

/**
 * True while a mute ECU is being brought back in place (EcuService.recoverMute) for more than
 * [RECOVERING_SHOWN_AFTER_MS]: the values on screen are the last ones, not live. Up to 1.0-beta19 they stayed bright
 * and still for up to 10 s, or were wiped («нет связи») and came back a moment later.
 */
@Composable
fun rememberLinkRecovering(): Boolean {
    val on by Repo.linkRecovering.collectAsState()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(on) {
        if (!on) { shown = false; return@LaunchedEffect }
        kotlinx.coroutines.delay(RECOVERING_SHOWN_AFTER_MS)
        shown = true
    }
    return shown
}

/** A dashboard's content, dimmed while the link is being recovered (see [rememberLinkRecovering]). */
@Composable
fun DimWhileRecovering(content: @Composable () -> Unit) {
    val recovering = rememberLinkRecovering()
    val alpha by animateFloatAsState(if (recovering) RECOVERING_ALPHA else 1f, tween(if (recovering) 450 else 200), label = "recovering")
    Box(Modifier.graphicsLayer { this.alpha = alpha }) { content() }
}

/**
 * «Беречь быстрый опрос» (Настройки → опрос, under the transmission's rate): see service.StreamCare. On by default;
 * it changes anything only on an ECU whose stream falls silent when a request stops it.
 */
@Composable
fun StreamCareSwitch() {
    var on by remember { mutableStateOf(Repo.settings.streamCare) }
    androidx.compose.foundation.layout.Spacer(Modifier.height(6.dp))
    SwitchRow("Беречь быстрый опрос", "Если ЭБУ замолкает, когда быстрый опрос прерывают (бывает на Legacy/Outback BP), АКПП читается " +
        "раз в минуту, а коды ошибок — только в паузах опроса. Данные двигателя тогда идут без перерывов", on) {
        on = it; Repo.settings.streamCare = it
    }
}
