package kg.forester.sg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.*
import kg.forester.sg.data.AutoDisplay

/**
 * Настройки → «Датчики и экраны» → «Android Auto»: how to get CarPulse onto the car's screen, and its pages, edited as
 * a USB screen's are ([PagesBar], [PageEditor]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoDisplaySettings() {
    val id = AutoDisplay.ID
    val cfg = AutoDisplay.screens.collectAsState().value.getValue(id)
    val shown by AutoDisplay.shown.collectAsState()
    var sel by remember { mutableStateOf(0) }
    Row(Modifier.fillMaxSize()) {
        Panel(Modifier.width(360.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
            T("Android Auto", 16.sp, weight = FontWeight.SemiBold)
            val s = shown
            T(if (s == null) "Машина сейчас не показывает CarPulse" else "На экране машины: ${s.w}×${s.h}, ${"%.0f".format(s.fps)} к/с", 13.sp,
                if (s == null) C.Sub else C.Green)
            Spacer(Modifier.height(8.dp))
            T("Как включить", 14.sp, weight = FontWeight.SemiBold)
            Hint(Lucide.Settings, "В настройках телефона откройте Приложения → Android Auto → «Дополнительные настройки в приложении». Нажмите «Версия» 10 раз, затем меню ⋮ → «Настройки для разработчиков» → включите «Неизвестные источники»")
            Hint(Lucide.Car, "Подключите телефон к машине и откройте CarPulse в списке приложений на её экране")
            Hint(Lucide.TriangleAlert, "Нет в списке: Android Auto пропускает не все приложения не из Google Play. По отзывам, помогает установка этого же APK через программу King Installer. Старую копию сначала удалите, а настройки сохраните: Система → «Резервная копия». После обновления CarPulse это повторяют")
            Hint(Lucide.Usb, "Провод Android Auto занимает USB телефона, тогда адаптер ЭБУ нужен по Bluetooth или Wi-Fi. Беспроводной занимает Wi-Fi: адаптер по Bluetooth или на кабеле")
            Spacer(Modifier.height(10.dp))
            T("Страницы меняются", 13.sp, C.Sub)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "касанием", 5 to "каждые 5 с", 10 to "10 с", 30 to "30 с").forEach { (n, t) ->
                    Chip(t, cfg.switchS == n, { AutoDisplay.put(id, cfg.copy(switchS = n)) })
                }
            }
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    T("Показывать тревогу", 14.sp)
                    SettingHint("Значение вышло за норму (как красное на карточках): экран сам откроет страницу с ним")
                }
                Switch(cfg.alert, { AutoDisplay.put(id, cfg.copy(alert = it)) }, colors = switchColors())
            }
            T("Кадров в секунду", 13.sp, C.Sub)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(5, 10, 15, 20).forEach { f -> Chip("$f", cfg.fps == f, { AutoDisplay.put(id, cfg.copy(fps = f)) }) }
            }
            Spacer(Modifier.height(6.dp))
            T("Оформление на этом экране", 13.sp, C.Sub)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (listOf(ScreenLook.current()) + ScreenLook.chosen).forEach { l -> Chip(l.name, cfg.theme == l.id, { AutoDisplay.put(id, cfg.copy(theme = l.id)) }) }
            }
        }
        Spacer(Modifier.width(12.dp))
        Panel(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
            val i = sel.coerceIn(0, cfg.pages.size - 1)
            PagesBar(id, i, AutoDisplay) { sel = it }
            Spacer(Modifier.height(10.dp))
            PagePreview(id, cfg.pages[i], AutoDisplay, car = true)
            Spacer(Modifier.height(12.dp))
            PageEditor(id, cfg.pages[i], AutoDisplay, car = true) { sel = (sel - 1).coerceAtLeast(0) }
        }
    }
}
