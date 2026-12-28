package kg.forester.sg.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.composables.icons.lucide.Layers
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.X
import kg.forester.sg.data.FloatList
import kg.forester.sg.data.Repo
import kg.forester.sg.data.tr
import kg.forester.sg.service.FloatWidgets

/** Puts [id] over the other apps, asking for Android's permission when it is not there yet. */
private fun addFloat(ctx: Context, id: String) {
    val was = Repo.floats.value
    val now = FloatList.add(was, id)
    fun say(s: String) = Toast.makeText(ctx, tr(s), Toast.LENGTH_LONG).show()
    if (now.size == was.size) { if (was.none { it.id == id }) say("Плавающих виджетов уже восемь, уберите лишний"); return }
    Repo.settings.floats = now
    if (!Repo.floatsOn.value) Repo.settings.floatsOn = true
    if (FloatWidgets.allowed(ctx)) say("Виджет появится поверх других приложений, когда вы свернёте CarPulse")
    else say(if (FloatWidgets.askPermission(ctx)) "Разрешите CarPulse показываться поверх других приложений" else "На этой магнитоле нет настройки «Поверх других приложений»")
}

/** «Плавающий виджет» in a card's menu. */
@Composable
internal fun FloatAction(id: String, done: () -> Unit) {
    val ctx = LocalContext.current
    val on = Repo.floats.collectAsState().value.any { it.id == id }
    MenuAction(Lucide.Layers, if (on) "Убрать плавающий виджет" else "Плавающий виджет", C.Violet) {
        if (on) Repo.settings.floats = FloatList.remove(Repo.floats.value, id) else addFloat(ctx, id)
        done()
    }
}

/** Settings → «Интерфейс»: which values float over the other apps, how large, and what Android still has to allow. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FloatSettings() {
    val ctx = LocalContext.current
    val list by Repo.floats.collectAsState()
    val on by Repo.floatsOn.collectAsState()
    var picking by remember { mutableStateOf(false) }
    // the permission is given on Android's own page: looked at again on the way back
    var back by remember { mutableStateOf(0) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) back++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    val allowed = remember(back) { FloatWidgets.allowed(ctx) }
    SettingTitle("Плавающие виджеты")
    SettingHint("Значения поверх навигатора и других приложений, пока CarPulse свёрнут. Перетащите виджет пальцем, куда удобно. " +
        "Нажатие на него показывает кнопки: меньше, больше, открыть CarPulse, убрать. Добавить можно здесь или в меню «⋯» карточки, если удерживать на ней палец")
    Spacer(Modifier.height(6.dp))
    if (list.isNotEmpty()) SwitchRow("Показывать", "Выключите, чтобы спрятать все, не удаляя", on) { Repo.settings.floatsOn = it }
    list.forEach { f ->
        val name = Metrics.of(f.id, Repo.rrAvailable.collectAsState().value)?.title ?: f.id.removePrefix("rr:")
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            T(name, 14.sp, modifier = Modifier.weight(1f), maxLines = 1)
            listOf("мелкий", "обычный", "крупный").forEachIndexed { i, s ->
                Chip(s, f.size == i, { Repo.settings.floats = FloatList.resize(Repo.floats.value, f.id, i - f.size) })
            }
            IconTap(Lucide.X, "Убрать: $name", { Repo.settings.floats = FloatList.remove(Repo.floats.value, f.id) }, iconSize = 18.dp)
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (list.size < FloatList.MAX) Chip("Добавить значение", false, { picking = true }, Lucide.Plus)
        if (list.isNotEmpty() && !allowed) Chip("Разрешить поверх других приложений", false, { FloatWidgets.askPermission(ctx) }, Lucide.Layers)
    }
    if (list.isNotEmpty() && !allowed) T("Android ещё не разрешил CarPulse показываться поверх других приложений.", 12.sp, C.Orange)
    if (list.isNotEmpty() && !Repo.settings.backgroundWork)
        T("Включите «Работать в фоне» в разделе «Система»: без этого опрос останавливается, когда приложение свёрнуто.", 12.sp, C.Orange)
    if (picking) FloatPicker { picking = false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FloatPicker(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val avail by Repo.rrAvailable.collectAsState()
    val list by Repo.floats.collectAsState()
    CarDialog(onClose, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.width(760.dp).heightIn(max = minOf(560f, canvasScreen().screenHeightDp * 0.94f).dp).clip(RoundedCornerShape(16.dp)).background(C.Sheet)
                .border(1.dp, C.Border, RoundedCornerShape(16.dp)).padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T("Плавающие виджеты: что показывать", 18.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Chip("Готово", true, onClose)
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.cueScroll()) {
                Metrics.all(avail, Repo.settings.watchIds).groupBy { it.group }.forEach { (group, inds) ->
                    T(group, 12.sp, C.Sub, modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        inds.forEach { ind ->
                            val there = list.any { it.id == ind.id }
                            Chip(ind.title, there, { if (there) Repo.settings.floats = FloatList.remove(Repo.floats.value, ind.id) else addFloat(ctx, ind.id) }, ind.icon)
                        }
                    }
                }
            }
        }
    }
}
