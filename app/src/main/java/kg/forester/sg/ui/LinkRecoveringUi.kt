package kg.forester.sg.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kg.forester.sg.data.Repo

/** How long a recovery runs before the screen shows it: the quick ones (one request again) pass unseen. */
const val RECOVERING_SHOWN_AFTER_MS = 700L

/** Values that are no longer of now ([kg.forester.sg.data.SampleAge]) are dimmed to this: still readable, plainly not live. */
const val STALE_ALPHA = 0.5f

/**
 * True while a mute ECU is being brought back in place (EcuService.recoverMute) for more than
 * [RECOVERING_SHOWN_AFTER_MS]: the header says so. The values go by their age ([dimStale]), not by this: most silences
 * are something else (the cable, the transmission's turn), and up to 1.0-beta27 the values stayed bright through them.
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

/** What is said in place of the car's line about a link that is gone, being brought back or silent; null while all is well. */
@Composable
fun rememberLinkNote(): String? {
    val old by Repo.stale.collectAsState()
    return kg.forester.sg.data.noLinkText(rememberNoLink(), rememberLinkRecovering(), old)
}

/**
 * The car's values under it dimmed while they are the last ones and not of now ([Repo.stale]). Slow to dim and quick to
 * light up again, and never at the stream's own pauses of 1-2 s: no blinking.
 */
@Composable
fun Modifier.dimStale(): Modifier {
    val old by Repo.stale.collectAsState()
    val shown = animateFloatAsState(if (old) STALE_ALPHA else 1f, tween(if (old) 450 else 200), label = "stale")
    return graphicsLayer { alpha = shown.value }
}

/** A colour of a value that is the last one read and not of now, dimmed as [dimStale] does. */
internal fun Color.aged(old: Boolean): Color = if (old) copy(alpha = alpha * STALE_ALPHA) else this

/** A card of [ind] dimmed while its value is the last one read and may have changed since ([Indicator.old]: the gear). */
@Composable
internal fun Modifier.dimOld(ind: Indicator?, ctx: State<MetricCtx>): Modifier {
    val old = ind?.old ?: return this
    val now = metricSlot(ctx, ind?.id) { old(it) }
    return graphicsLayer { alpha = if (now.value) STALE_ALPHA else 1f }
}

/** A screen of the car's values, dimmed with their age (see [dimStale]). */
@Composable
fun DimStale(content: @Composable () -> Unit) = Box(Modifier.dimStale(), propagateMinConstraints = true) { content() }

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
