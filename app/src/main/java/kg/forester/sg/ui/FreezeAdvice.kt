package kg.forester.sg.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kg.forester.sg.data.Repo
import kg.forester.sg.service.FreezeNote
import kotlinx.coroutines.delay

private const val STEP = "background"

/**
 * After the phone froze the app in the middle of reading the ECU ([FreezeNote]): says so once, standing still, with the way to
 * Android's own question. «Не сейчас» keeps it away for a month, the second one for good, as with the permissions.
 */
@Composable
fun FreezeAdvice(enabled: Boolean) {
    if (!enabled) return
    val ctx = LocalContext.current
    var resumed by remember { mutableStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumed++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    var ms by remember { mutableStateOf(0L) }
    LaunchedEffect(resumed) {
        val p = FreezeNote.pending(ctx)
        if (p <= 0) return@LaunchedEffect
        if (PermissionPlan.postponed(ctx, STEP)) { FreezeNote.seen(ctx); return@LaunchedEffect }
        // no question over the gauges of a moving car
        while ((Repo.live.value.speedKmh ?: 0) > 0) delay(5000)
        ms = p
    }
    if (ms <= 0) return
    val free = remember(ms) { FreezeNote.unrestricted(ctx) }
    fun close() { FreezeNote.seen(ctx); ms = 0 }
    CarAlertDialog(
        onDismissRequest = { PermissionPlan.markNo(ctx, STEP); close() },
        title = { T("В логе пропуск ${FreezeNote.words(ms)}", 20.sp, weight = FontWeight.SemiBold) },
        text = {
            T(
                if (!free) "Пока CarPulse был в фоне или экран погашен, телефон остановил приложение, и чтение ЭБУ прервалось. Разрешите ему работать в фоне, тогда запись не остановится."
                else "Пока CarPulse был в фоне или экран погашен, телефон остановил приложение, и чтение ЭБУ прервалось. Android его уже не ограничивает, значит, это экономия заряда самого телефона. " +
                    "Найдите в его настройках батареи запуск приложений или контроль активности и разрешите CarPulse работать в фоне.",
                16.sp,
            )
        },
        confirmButton = { TextButton({ open(ctx, free); close() }) { T(if (free) "Настройки приложения" else "Разрешить", 16.sp, C.Violet) } },
        dismissButton = { TextButton({ PermissionPlan.markNo(ctx, STEP); close() }) { T("Не сейчас", 16.sp, C.Sub) } },
    )
}

@android.annotation.SuppressLint("BatteryLife")
private fun open(ctx: Context, free: Boolean) {
    val page = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (!free && runCatching { ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))) }.isSuccess) return
    runCatching { ctx.startActivity(page) }
}
