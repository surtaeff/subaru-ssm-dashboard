package kg.forester.sg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Eye
import com.composables.icons.lucide.EyeOff
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.RotateCcw
import com.composables.icons.lucide.Volume2
import com.composables.icons.lucide.VolumeX
import com.composables.icons.lucide.X
import kg.forester.sg.data.AlertKind
import kg.forester.sg.data.AlertKinds
import kg.forester.sg.data.AlertMute
import kg.forester.sg.data.Repo

/** What the list says on top: what off means, and that a red one is never fully silent. */
const val ALERT_MUTE_HINT = "Выключенное не показывается, не звучит и не попадает в журнал. Опасное (красное) всё равно покажется " +
    "и прозвучит раз за поездку и всегда остаётся в журнале. Целые группы проверок выключаются в Настройки → «Функции». " +
    "Жёлтые можно выключить и прямо на баннере («Не показывать такие»), красные — только здесь"

/** «Включить все», for the title of the panel or sheet that holds [AlertMuteList]; nothing while nothing is off. */
@Composable
fun AlertMuteReset() {
    val mute by Repo.alertMute.collectAsState()
    if (mute.any) SmallAction("Включить все", Lucide.RotateCcw) { Repo.settings.alertMute = AlertMute() }
}

/**
 * Every kind of warning with two switches, shown and spoken (see [AlertKinds], [AlertMute]): in «Мониторинг» →
 * «Предупреждения» and in a sheet from Настройки → «Функции». Icons as switches, so the title keeps the row's width
 * in a half panel at 7"; the two columns are named once on top.
 */
@Composable
fun AlertMuteList() {
    val mute by Repo.alertMute.collectAsState()
    SettingHint(ALERT_MUTE_HINT)
    if (!Repo.settings.voiceAlerts) T("Голосовые предупреждения выключены: Настройки → «Звук и голос»", 12.sp, C.Orange)
    val side = maxOf(LocalCar.current.tap, LocalMinTap.current)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.weight(1f))
        Box(Modifier.width(side), contentAlignment = Alignment.Center) { T("Экран", 12.sp, C.Sub, maxLines = 1, textAlign = TextAlign.Center) }
        Box(Modifier.width(side), contentAlignment = Alignment.Center) { T("Голос", 12.sp, C.Sub, maxLines = 1, textAlign = TextAlign.Center) }
    }
    val phone = kg.forester.sg.isPhone(androidx.compose.ui.platform.LocalContext.current)
    AlertKinds.groupsFor(phone).forEach { (group, kinds) ->
        SettingsSection(group)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { kinds.forEach { KindRow(it, mute) } }
    }
    // a kind switched off from a banner that this list has no line for (an id from a newer build, an adb test)
    val unknown = (mute.hidden + mute.silent).filter { AlertKinds.kind(it) == null }.sorted()
    if (unknown.isNotEmpty()) {
        SettingsSection("Другие")
        unknown.forEach { key -> KindRow(AlertKind(key, "", key, "Выключено на баннере"), mute) }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun KindRow(k: AlertKind, mute: AlertMute) {
    val shown = mute.shown(k.key)
    val voiced = mute.voiced(k.key)
    fun set(m: AlertMute) { Repo.settings.alertMute = m }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T(k.title, 15.sp, if (shown) C.Text else C.Sub)
            T(k.sub, LocalCar.current.secondary.value.coerceAtLeast(11f).sp, C.Sub, maxLines = 2)
            if (k.canBeDanger && (!shown || !voiced)) {
                T(dangerNote(shown), LocalCar.current.secondary.value.coerceAtLeast(11f).sp, C.Orange, maxLines = 2)
            }
        }
        IconTap(if (shown) Lucide.Eye else Lucide.EyeOff, "Показывать", { set(mute.show(k.key, !shown)) }, tint = if (shown) C.Violet else C.Sub)
        // a kind that is off is silent too: its voice switch waits until it is shown again
        IconTap(if (voiced) Lucide.Volume2 else Lucide.VolumeX, "Голосом", { set(mute.voice(k.key, !voiced)) },
            tint = if (voiced) C.Violet else C.Sub, enabled = shown)
    }
}

/** The same list in a sheet, from Настройки → «Функции». */
@Composable
fun AlertMuteSheet(onClose: () -> Unit) {
    CarSheet(onClose, 640.dp, 680.dp, head = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            T("Каждое предупреждение отдельно", 18.sp, weight = androidx.compose.ui.text.font.FontWeight.SemiBold, modifier = Modifier.weight(1f))
            AlertMuteReset()
            IconTap(Lucide.X, "Закрыть", onClose)
        }
    }) { AlertMuteList() }
}

/**
 * Under a kind that can come red, once it is hidden or silent: what the switch does not take away. Red warnings are
 * switched off only on this screen (the banner offers no «Не показывать такие» for them), so the line says it here.
 */
internal fun dangerNote(shown: Boolean): String =
    if (shown) "Красное (опасное) всё равно прозвучит раз за поездку"
    else "Красное (опасное) всё равно покажется раз за поездку и останется в журнале"
