package kg.forester.sg.ui

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.*
import kg.forester.sg.addons.AddonOps
import kg.forester.sg.addons.AddonProfile
import kg.forester.sg.addons.Addons

/** The first run's profiles: what each switches on, in one line. */
object FirstRunProfiles {
    val TEXT = mapOf(
        AddonProfile.MINIMUM to "Только приборы, расход и диагностика. Без 3D-машины, медиа и карт. Для магнитол с 1–2 ГБ памяти.",
        AddonProfile.STANDARD to "3D-машина, медиа, карты, голоса предупреждений, замеры и G-метр. Подходит большинству.",
        AddonProfile.ALL to "Все дополнения, включая SensorBox, ШДК, TPMS, ГБО, видео и голосового помощника. Лишнее можно выключить потом.",
    )

    /** The profile chosen in advance: «Минимум» on a weak unit (2 GB or less, or the tier found LOW), else «Стандарт». */
    fun preselect(low: Boolean, ramMb: Long): AddonProfile = if (low || (ramMb in 1..2200)) AddonProfile.MINIMUM else AddonProfile.STANDARD
}

private fun ramMb(ctx: Context): Long = runCatching {
    val mi = ActivityManager.MemoryInfo()
    (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
    mi.totalMem / (1024 * 1024)
}.getOrDefault(0L)

/**
 * The first run's second step (new installs only): «Что включить». One transaction, its snapshot «после первой
 * настройки»; a process that dies before «Готово» shows the step again.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddonProfileStep(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val ram = remember { ramMb(ctx) }
    val low = kg.forester.sg.data.DeviceTier.current.value == kg.forester.sg.data.Tier.LOW
    val suggested = remember { FirstRunProfiles.preselect(low, ram) }
    var picked by remember { mutableStateOf(suggested) }
    var custom by remember { mutableStateOf<Set<String>?>(null) }
    val reg = Addons.reg
    Box(
        Modifier.fillMaxSize().background(C.Veil).clickable(remember { MutableInteractionSource() }, null) {},
        contentAlignment = Alignment.Center,
    ) {
        Parked {
            Panel(Modifier.widthIn(max = 860.dp).padding(16.dp).verticalScroll(rememberScrollState()), padding = 22.dp) {
                T("Что включить", 24.sp, weight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                SettingHint("Выключенное не работает в фоне и не занимает память. Всё можно поменять в Настройки → Дополнения.")
                Spacer(Modifier.height(16.dp))
                // the three cards as tall as the tallest, their counts on one line
                Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(AddonProfile.MINIMUM, AddonProfile.STANDARD, AddonProfile.ALL).forEach { p ->
                        ProfileCard(
                            p, picked == p && custom == null,
                            if (p == suggested && p == AddonProfile.MINIMUM && ram > 0) "Рекомендуем для этой магнитолы (${(ram + 512) / 1024} ГБ)" else null,
                            Modifier.weight(1f).fillMaxHeight(),
                        ) { picked = p; custom = null }
                    }
                }
                Spacer(Modifier.height(12.dp))
                val list = custom
                if (list == null) {
                    Chip("Выбрать по пунктам", false, { custom = reg.profile(picked) }, Lucide.ListChecks)
                } else {
                    T("По пунктам", 15.sp, weight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        reg.all.forEach { a ->
                            val on = a.id in list
                            Chip(a.title, on, {
                                custom = AddonOps.set(reg, list, a.id, !on).on
                            }, addonIcon(a.id))
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                ActionButton("Готово", true) {
                    val chosen = custom ?: reg.profile(picked)
                    Addons.controller.finishFirstRun(chosen)
                    // the natural voice waited for this choice (AddonController.naturalVoices): fetched now if kept
                    if (kg.forester.sg.addons.AddonCatalog.VOICE_ALERTS in chosen && kg.forester.sg.data.Repo.settings.voiceAlerts)
                        kg.forester.sg.service.Speech.prepare(ctx)
                    onDone()
                }
            }
        }
    }
}

@Composable
private fun ProfileCard(p: AddonProfile, selected: Boolean, note: String?, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val icon = when (p) {
        AddonProfile.MINIMUM -> Lucide.Feather
        AddonProfile.STANDARD -> Lucide.Gauge
        else -> Lucide.Layers
    }
    Column(
        modifier.clip(shape).background(if (selected) C.CardHi else C.Card)
            .border(if (selected) 2.dp else 1.dp, if (selected) C.Violet else C.Border, shape)
            .tapClickable(onClick = onClick).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (selected) C.Violet else C.Sub, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(10.dp))
            T(p.title, 18.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (selected) Icon(Lucide.CircleCheck, null, tint = C.Violet, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(8.dp))
        T(FirstRunProfiles.TEXT[p] ?: "", 13.sp, C.Sub)
        if (note != null) {
            Spacer(Modifier.height(8.dp))
            T(note, 12.sp, C.Green, FontWeight.SemiBold)
        }
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(6.dp))
        val n = Addons.reg.profile(p).size
        T("Дополнений: $n", 12.sp, C.Sub)
    }
}
