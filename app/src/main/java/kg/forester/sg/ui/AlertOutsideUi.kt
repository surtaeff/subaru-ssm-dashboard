package kg.forester.sg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Bell
import com.composables.icons.lucide.Lucide
import kg.forester.sg.data.Repo
import kg.forester.sg.service.AlertOutside

/** «Когда CarPulse не на экране»: which warnings come as a card over another app (see [AlertOutside]), and a try. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlertOutsideSetting() {
    val ctx = LocalContext.current
    val s = Repo.settings
    var mode by remember { mutableStateOf(s.alertsOutside) }
    var allowed by remember { mutableStateOf(AlertOutside.allowed(ctx)) }
    var testing by remember { mutableStateOf(false) }
    // back from Android's settings
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        allowed = AlertOutside.allowed(ctx)
        onPauseOrDispose { }
    }
    val ask = rememberPermissionAsk(PermissionPlan.NOTIFICATIONS) { allowed = AlertOutside.allowed(ctx) }
    PanelTitle(Lucide.Bell, "Когда CarPulse не на экране")
    Spacer(Modifier.height(6.dp))
    SettingHint("Карточка на несколько секунд появится поверх навигатора, опасная останется в шторке. На некоторых магнитолах " +
        "прошивка такие карточки не показывает: проверьте кнопкой")
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((key, name) in listOf(AlertOutside.OFF to "Не показывать", AlertOutside.DANGER to "Только опасные", AlertOutside.ALL to "Опасные и жёлтые"))
            Chip(name, mode == key, { mode = key; s.alertsOutside = key; testing = false })
    }
    if (mode == AlertOutside.OFF) return
    Spacer(Modifier.height(8.dp))
    when (allowed) {
        AlertOutside.Allowed.NONE -> {
            T("Android не разрешает CarPulse уведомления", 13.sp, C.Orange)
            Spacer(Modifier.height(6.dp))
            // before Android 13 there is no prompt for it, only the switch in the settings
            SmallAction("Разрешить", Lucide.Bell) { if (android.os.Build.VERSION.SDK_INT >= 33) ask() else AlertOutside.openSettings(ctx, cards = false) }
        }
        AlertOutside.Allowed.NO_CARDS -> {
            T("Всплывающие карточки CarPulse выключены в настройках Android", 13.sp, C.Orange)
            Spacer(Modifier.height(6.dp))
            SmallAction("Открыть настройки", Lucide.Bell) { AlertOutside.openSettings(ctx, cards = true) }
        }
        AlertOutside.Allowed.YES -> {
            SmallAction("Проверить", Lucide.Bell) { testing = true; AlertOutside.test() }
            if (testing) {
                Spacer(Modifier.height(4.dp))
                T("Сверните CarPulse: пробная карточка придёт через 5 секунд", 13.sp, C.Sub)
            }
        }
    }
    if (!s.backgroundWork) {
        Spacer(Modifier.height(6.dp))
        T("Работа в фоне выключена: пока CarPulse не на экране, он не следит за машиной", 13.sp, C.Orange)
    }
}
