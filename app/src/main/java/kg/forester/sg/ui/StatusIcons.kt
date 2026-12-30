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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.*
import kg.forester.sg.data.DeviceBattery
import kg.forester.sg.data.MobileSignal
import kg.forester.sg.data.Shortcuts
import kg.forester.sg.data.TopIcons

/** The width the header gives the network icon with its «4G» ([MobileIcon]) and its gap: the plan counts it before drawing. */
fun mobileIconDp(size: Float) = size + size * 0.7f * 0.62f * 3 + 12f

/** The same for the device's charge: the icon with «100%» ([ChargeIcon]) and its gap. */
fun chargeIconDp(size: Float) = size + size * 0.7f * 0.62f * 4.6f + 12f

/** One app shortcut in the header: a tap target and the gap after it. */
fun topShortcutDp(tap: Float) = tap + 4f

/**
 * The mobile network in the header: bars by the signal level, the generation beside them; a USB modem that tells
 * Android no level shows the network without bars while its link is up, and only with nothing known at all the bars
 * are crossed out (MobileSignal.glyphOf). A tap opens the SIM's settings (MobileSignal.openSettings). Listening runs
 * only while the icon is on the screen.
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
    val glyph = MobileSignal.glyphOf(st)
    val icon = when (glyph) {
        MobileSignal.Glyph.BARS -> when (st.level) {
            1 -> Lucide.SignalLow
            2 -> Lucide.SignalMedium
            3 -> Lucide.SignalHigh
            else -> Lucide.Signal
        }
        MobileSignal.Glyph.NETWORK -> Lucide.RadioTower
        MobileSignal.Glyph.NO_SERVICE -> Lucide.SignalZero
        MobileSignal.Glyph.NONE -> Lucide.Signal
    }
    val tint = when (glyph) {
        MobileSignal.Glyph.NONE -> C.Sub
        // no service where the level says so; a level not given at all is no alarm
        MobileSignal.Glyph.NO_SERVICE -> if (st.level == 0) C.Orange else C.Sub
        else -> C.Text
    }
    Row(
        Modifier.width(size + (size.value * 0.7f * 0.62f * 3).dp).heightIn(min = LocalCar.current.tap).clip(RoundedCornerShape(10.dp))
            .clickable { MobileSignal.openSettings(ctx) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        val crossed = glyph == MobileSignal.Glyph.NONE
        Icon(
            icon, if (crossed) "Мобильная сеть: нет данных" else "Мобильная сеть", tint = tint,
            modifier = Modifier.size(size).then(if (crossed) Modifier.drawWithContent {
                drawContent()
                drawLine(tint, androidx.compose.ui.geometry.Offset(size.toPx() * 0.1f, size.toPx() * 0.1f),
                    androidx.compose.ui.geometry.Offset(size.toPx() * 0.9f, size.toPx() * 0.9f), strokeWidth = size.toPx() / 12f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
            } else Modifier),
        )
        val label = if (glyph == MobileSignal.Glyph.NONE || glyph == MobileSignal.Glyph.NO_SERVICE) null else st.gen
        if (label != null) T(" $label", (size.value * 0.7f).sp, tint, maxLines = 1)
    }
}

/** The phone's own charge in the header, in per cent (data.DeviceBattery); listened to only while the icon is on the screen. */
@Composable
fun ChargeIcon(size: Dp) {
    val ctx = LocalContext.current
    DisposableEffect(Unit) {
        val stop = DeviceBattery.listen(ctx)
        onDispose { stop() }
    }
    val st by DeviceBattery.state.collectAsState()
    val b = st
    val tint = when {
        b == null -> C.Sub
        b.critical -> C.Red
        b.low -> C.Orange
        else -> C.Text
    }
    val icon = when {
        b == null -> Lucide.Battery
        b.charging -> Lucide.BatteryCharging
        b.low -> Lucide.BatteryLow
        b.percent < 70 -> Lucide.BatteryMedium
        else -> Lucide.BatteryFull
    }
    Row(
        Modifier.width(size + (size.value * 0.7f * 0.62f * 4.6f).dp).heightIn(min = LocalCar.current.tap),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, "Заряд этого устройства", tint = tint, modifier = Modifier.size(size))
        T(" " + (b?.let { "${it.percent}%" } ?: "—"), (size.value * 0.7f).sp, tint, maxLines = 1)
    }
}

/** The apps chosen for the header (data.TopIcons): a launch button as it is set there, any other app by itself. */
@Composable
fun TopShortcuts(slots: List<TopIcons.Slot>) {
    val ctx = LocalContext.current
    slots.forEach { s ->
        when (s) {
            is TopIcons.Slot.Launch -> IconTap(Shortcuts.icon(s.sc.icon), s.sc.label, { Shortcuts.launch(ctx, s.sc) }, tint = C.Text)
            is TopIcons.Slot.App -> TopAppTap(s)
        }
        androidx.compose.foundation.layout.Spacer(Modifier.width(4.dp))
    }
}

/** An installed app in the header: its own icon (drawn off the main thread), a tap opens it. */
@Composable
private fun TopAppTap(s: TopIcons.Slot.App) {
    val ctx = LocalContext.current
    val label = appLabelOf(s.pkg, s.activity) ?: s.pkg
    val bmp = appIconOf(s.key, 72) { Shortcuts.iconOrNull(ctx, s.pkg, s.activity) }
    androidx.compose.foundation.layout.Box(
        Modifier.size(maxOf(LocalCar.current.tap, LocalMinTap.current)).clip(RoundedCornerShape(10.dp)).tapClickable {
            val i = Shortcuts.launchIntent(ctx, s.pkg, s.activity)
            if (i != null) runCatching { ctx.startActivity(i) }
        },
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) androidx.compose.foundation.Image(bmp, label, Modifier.size(30.dp))
        else Icon(Lucide.AppWindow, label, tint = C.Text, modifier = Modifier.size(22.dp))
    }
}
