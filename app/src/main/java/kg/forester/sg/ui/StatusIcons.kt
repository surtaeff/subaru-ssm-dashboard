package kg.forester.sg.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.*
import kg.forester.sg.data.MobileSignal
import kg.forester.sg.data.Shortcuts

/** The width the header gives the network icon with its «4G» ([MobileIcon]) and its gap: the plan counts it before drawing. */
fun mobileIconDp(size: Float) = size + size * 0.7f * 0.62f * 3 + 12f

/** One app shortcut in the header: a tap target and the gap after it. */
fun topShortcutDp(tap: Float) = tap + 4f

/**
 * The mobile network in the header: bars by the signal level, the generation beside them, dim without a SIM. A tap
 * opens the SIM's settings (MobileSignal.openSettings). Listening runs only while the icon is on the screen.
 */
@Composable
fun MobileIcon(size: Dp) {
    val ctx = LocalContext.current
    DisposableEffect(Unit) {
        MobileSignal.start(ctx)
        onDispose { MobileSignal.stop(ctx) }
    }
    // Wi-Fi coming or going and the SIM taken out send no signal event
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(10_000); MobileSignal.refresh(ctx) } }
    val st by MobileSignal.state.collectAsState()
    val icon = when {
        !st.sim -> Lucide.SignalZero
        st.level <= 0 -> Lucide.SignalZero
        st.level == 1 -> Lucide.SignalLow
        st.level == 2 -> Lucide.SignalMedium
        st.level == 3 -> Lucide.SignalHigh
        else -> Lucide.Signal
    }
    val tint = when {
        !st.sim -> C.Sub
        st.level == 0 -> C.Orange
        else -> C.Text
    }
    Row(
        Modifier.width(size + (size.value * 0.7f * 0.62f * 3).dp).heightIn(min = LocalCar.current.tap).clip(RoundedCornerShape(10.dp))
            .clickable { MobileSignal.openSettings(ctx) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, "Мобильная сеть", tint = tint, modifier = Modifier.size(size))
        val label = if (!st.sim) "SIM" else st.gen
        if (label != null) T(" $label", (size.value * 0.7f).sp, tint, maxLines = 1)
    }
}

/** The first [count] app shortcuts of the side panel (Настройки → Кнопки запуска), as icons in the header. */
@Composable
fun TopShortcuts(count: Int) {
    val ctx = LocalContext.current
    val list by Shortcuts.list.collectAsState()
    list.take(count).forEach { sc ->
        IconTap(Shortcuts.icon(sc.icon), sc.label, { Shortcuts.launch(ctx, sc) }, tint = C.Text)
        androidx.compose.foundation.layout.Spacer(Modifier.width(4.dp))
    }
}
