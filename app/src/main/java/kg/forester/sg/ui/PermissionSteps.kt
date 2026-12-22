package kg.forester.sg.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Bell
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.MapPin
import com.composables.icons.lucide.Mic

/**
 * The system permissions, one at a time and each after one line of why (uxfix #14). They used to be asked all at once
 * in MainActivity.onCreate, over «Добро пожаловать», with no word of what for, and the microphone even when «Минимум»
 * was then picked. Now they come after the first-run setup, the microphone only with the voice assistant on.
 */
object PermissionPlan {
    /** One system prompt: its permissions and the line said before it. */
    data class Step(val id: String, val perms: List<String>, val line: String)

    val LOCATION = Step("location", listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        "Местоположение: скорость и пробег по GPS, карта и смена дня и ночи по солнцу")
    val MICROPHONE = Step("mic", listOf(Manifest.permission.RECORD_AUDIO), "Микрофон: голосовой помощник слышит своё имя и команды")
    /** The same permission asked from the media player's spectrum (wip/uxfix review): one id, one «asked». */
    val SPECTRUM = Step("mic", listOf(Manifest.permission.RECORD_AUDIO),
        "Микрофон: без этого разрешения Android не даёт показать спектр музыки. Сам микрофон для спектра не слушается")
    // Android 13+ only (POST_NOTIFICATIONS is API 33)
    val NOTIFICATIONS = Step("notify", listOf("android.permission.POST_NOTIFICATIONS"),
        "Уведомления: значок работающей службы и предупреждения о машине")

    /**
     * The steps to go through now, in order. A step is offered while one of its permissions is missing and the system
     * would still show its prompt: never asked from here yet, or Android says a rationale is due (denied once). Denied
     * for good, it is not asked again at each start; the feature's own screen asks then.
     */
    fun steps(
        voiceOn: Boolean, sdk: Int, granted: (String) -> Boolean, asked: Set<String>, rationale: (String) -> Boolean,
        answered: Set<String> = emptySet(), postponed: (String) -> Boolean = { false },
    ): List<Step> =
        listOfNotNull(LOCATION, MICROPHONE.takeIf { voiceOn }, NOTIFICATIONS.takeIf { sdk >= 33 }).filter { st ->
            st.id !in answered && !postponed(st.id) && st.perms.any { !granted(it) } && (st.id !in asked || st.perms.any { !granted(it) && rationale(it) })
        }

    /** Answered in this run of the app (allowed, denied or «Не сейчас»): not offered again until the next start. */
    val answered: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    private const val PREFS = "permission_steps"

    /**
     * Android shows no prompt any more: asked from here before, still not allowed, and no rationale due (denied twice,
     * or «Don't ask again»). Then «Разрешить» opens the app's page in Android's settings instead.
     */
    fun deniedForGood(asked: Boolean, granted: Boolean, rationale: Boolean): Boolean = asked && !granted && !rationale

    /** «Не сейчас» or a denial keeps the step from the starts for this long; the second one, for good. */
    const val LATER_MS = 30L * 24 * 3600_000L

    /**
     * Whether a step said no to [times] times, last at [atMs], stays out of this start. It came at every start of the
     * head unit, several a day (TG, 1.0-beta21); what needs the permission has its own «Разрешить». A clock that went
     * back (a unit without a battery for it) asks nothing.
     */
    fun postponed(times: Int, atMs: Long, now: Long): Boolean = times >= 2 || (times == 1 && now - atMs < LATER_MS)

    fun postponed(ctx: Context, id: String): Boolean {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return postponed(p.getInt("no.$id", 0), p.getLong("noAt.$id", 0L), System.currentTimeMillis())
    }

    /** The driver said no to step [id] (our line or Android's prompt). */
    fun markNo(ctx: Context, id: String) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        p.edit().putInt("no.$id", p.getInt("no.$id", 0) + 1).putLong("noAt.$id", System.currentTimeMillis()).apply()
    }

    /** Whether an answer is kept as asked: only «Продолжить», which shows Android's prompt. */
    fun persistAsked(request: Boolean): Boolean = request

    fun asked(ctx: Context): Set<String> = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet("asked", null).orEmpty()

    fun markAsked(ctx: Context, id: String) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        p.edit().putStringSet("asked", p.getStringSet("asked", null).orEmpty() + id).apply()
    }
}

/** Goes through [PermissionPlan.steps] while [enabled] (the first-run setup is over). */
@Composable
fun PermissionSteps(enabled: Boolean) {
    if (!enabled) return
    val ctx = LocalContext.current
    val activity = ctx as? android.app.Activity
    val voiceOn = kg.forester.sg.addons.Addons.state.collectAsState().value.on.contains(kg.forester.sg.addons.AddonCatalog.VOICE_ASSISTANT)
    // made again when the assistant is switched on in «Дополнения»: its microphone step comes then, not at the next start
    var round by remember { mutableStateOf(0) }
    val steps = remember(voiceOn, round) {
        PermissionPlan.steps(
            voiceOn, android.os.Build.VERSION.SDK_INT,
            granted = { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED },
            asked = PermissionPlan.asked(ctx),
            rationale = { activity?.shouldShowRequestPermissionRationale(it) == true },
            answered = PermissionPlan.answered.toSet(),
            postponed = { PermissionPlan.postponed(ctx, it) },
        )
    }
    val step = steps.firstOrNull() ?: return
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // the running service picks the GPS (and the assistant) up once they are allowed
        kg.forester.sg.service.EcuService.start(ctx, kg.forester.sg.service.EcuService.ACTION_START_GPS)
        if (it.isNotEmpty() && it.values.any { ok -> !ok }) PermissionPlan.markNo(ctx, step.id)
        round++
    }
    fun next(request: Boolean) {
        // only the system's own prompt counts as asked; «Не сейчас» (or a tap beside the box) puts the line off for a month
        if (PermissionPlan.persistAsked(request)) PermissionPlan.markAsked(ctx, step.id)
        PermissionPlan.answered += step.id
        if (request) ask.launch(step.perms.toTypedArray()) else { PermissionPlan.markNo(ctx, step.id); round++ }
    }
    PermissionLine(step) { next(it) }
}

@Composable
private fun PermissionLine(step: PermissionPlan.Step, onAnswer: (Boolean) -> Unit) {
    val icon: ImageVector = when (step.id) {
        "mic" -> Lucide.Mic
        "notify" -> Lucide.Bell
        else -> Lucide.MapPin
    }
    CarAlertDialog(
        onDismissRequest = { onAnswer(false) },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = C.Violet, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(10.dp))
                T("Сейчас Android спросит разрешение", 20.sp, weight = FontWeight.SemiBold)
            }
        },
        text = { T(step.line, 16.sp) },
        confirmButton = { TextButton({ onAnswer(true) }) { T("Продолжить", 16.sp, C.Violet) } },
        dismissButton = { TextButton({ onAnswer(false) }) { T("Не сейчас", 16.sp, C.Sub) } },
    )
}

/**
 * «Разрешить» beside a feature that needs [step] (wip/uxfix review): the same line of why as at the first run, then
 * Android's prompt; denied for good, the app's page in Android's settings. [onResult]: whether all is allowed now.
 */
@Composable
fun rememberPermissionAsk(step: PermissionPlan.Step, onResult: (Boolean) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val activity = ctx as? android.app.Activity
    var line by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        onResult(step.perms.all { r[it] == true || ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED })
    }
    if (line) PermissionLine(step) { go ->
        line = false
        if (go) {
            PermissionPlan.markAsked(ctx, step.id)
            PermissionPlan.answered += step.id
            launcher.launch(step.perms.toTypedArray())
        }
    }
    return {
        val granted = step.perms.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        val rationale = step.perms.any { activity?.shouldShowRequestPermissionRationale(it) == true }
        when {
            granted -> onResult(true)
            PermissionPlan.deniedForGood(step.id in PermissionPlan.asked(ctx), granted, rationale) -> runCatching {
                ctx.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", ctx.packageName, null))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            else -> line = true
        }
    }
}
