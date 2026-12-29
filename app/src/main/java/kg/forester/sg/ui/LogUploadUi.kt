package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.CircleCheck
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Send
import com.composables.icons.lucide.TriangleAlert
import kg.forester.sg.data.DeviceId
import kg.forester.sg.data.Repo
import kg.forester.sg.service.LogUpload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The id of this unit, where the person can read it to the owner; a tap copies it. */
@Composable
fun DeviceIdLine(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    var id by remember { mutableStateOf("…") }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { id = withContext(Dispatchers.IO) { DeviceId.get(ctx) } }
    LaunchedEffect(copied) { if (copied) { delay(1800); copied = false } }
    Row(
        modifier.fillMaxWidth().heightIn(min = LocalMinTap.current).clip(RoundedCornerShape(10.dp))
            .clickable { clip.setText(AnnotatedString(id)); copied = true }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T("ID устройства", 13.sp, C.Sub, modifier = Modifier.weight(1f), maxLines = 1)
        Spacer(Modifier.width(8.dp))
        T(if (copied) "Скопировано" else id, 15.sp, if (copied) C.Green else C.Text, FontWeight.Medium, maxLines = 1)
    }
}

/**
 * «Отправить журнал»: the text that goes is shown first, then it goes to the developer by itself. Until 1.0-beta27 the
 * button of this name opened Android's own share sheet, which on a head unit has only Quick Share, Chrome and the like:
 * people pressed what the replies told them to press and nothing arrived (АМИго, 2026-12-25).
 */
@Composable
fun LogSendButton() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var endpoint by remember { mutableStateOf(Repo.settings.logEndpoint) }
    var preview by remember { mutableStateOf<LogUpload.Prepared?>(null) }
    var preparing by remember { mutableStateOf(false) }
    // in LogUpload, not here: a press and a walk to another screen still says how it went when this one is back
    val result by LogUpload.manual.collectAsState()
    // the address of the receiver is looked up when this opens, whatever the switch says: a one-off send needs no consent to the automatic one
    var looked by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { kg.forester.sg.data.Updater.logUrl() }?.let { u ->
            val e = LogUpload.endpointOf(u).orEmpty()
            Repo.settings.logEndpoint = e; endpoint = e
        }
        looked = true
    }
    val known = LogUpload.canManual(endpoint)
    ActionButton(if (preparing) "Готовлю журнал…" else "Отправить журнал", known && !preparing) {
        preparing = true
        scope.launch {
            preview = try { withContext(Dispatchers.IO) { LogUpload.prepareNow(ctx) } } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                LogUpload.manual.value = "Не удалось подготовить журнал"
                null
            } finally { preparing = false }
        }
    }
    if (!known) SettingHint(if (looked) "Нет связи с сервером приёма. Подключите магнитолу к интернету или сохраните журнал в Загрузки." else "Ищу адрес приёма…")
    if (result.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        T(result, 13.sp, sentColor(result))
    }
    var sent by remember { mutableStateOf(false) }
    preview?.let { p -> LogPreview(p, { preview = null }) { note -> preview = null; LogUpload.sendManual(ctx, p, note); sent = true } }
    if (sent) LogSentSheet(result) { sent = false }
}

@Composable
private fun sentColor(said: String): Color = when (LogUpload.sentState(said)) { LogUpload.Sent.FAILED -> C.Orange; LogUpload.Sent.GONE -> C.Green; else -> C.Sub }

/** How the send goes, in the place of the text that was just looked at: under the button it stood too small, and below the edge of a phone. */
@Composable
internal fun LogSentSheet(said: String, onClose: () -> Unit) {
    CarSheet(onClose, width = 480.dp) {
        val state = LogUpload.sentState(said)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(when (state) { LogUpload.Sent.GONE -> Lucide.CircleCheck; LogUpload.Sent.FAILED -> Lucide.TriangleAlert; else -> Lucide.Send }, null, tint = sentColor(said), modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
            T(if (state == LogUpload.Sent.GONE) "Журнал отправлен" else if (state == LogUpload.Sent.FAILED) "Журнал не ушёл" else "Отправляю журнал", 20.sp, weight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(10.dp))
        T(when (state) {
            LogUpload.Sent.GONE -> "Он уже у разработчика. Если пишете нам в Telegram, файл прикладывать не нужно: просто расскажите, что случилось."
            LogUpload.Sent.FAILED -> said
            else -> "Это займёт несколько секунд. Окно можно закрыть, журнал всё равно уйдёт."
        }, 15.sp)
        Spacer(Modifier.height(12.dp))
        ActionButton(if (state == LogUpload.Sent.GOING) "Закрыть" else "Понятно", true, onClick = onClose)
    }
}

/** The switch of the automatic upload and the id of this unit. */
@Composable
fun LogUploadBlock() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(Repo.settings.logUploadEnabled) }
    SwitchRow(
        "Отправлять журнал разработчику", "Если связь с ЭБУ пропала при работающем двигателе, журнал уйдёт сам: не чаще раза в час и 5 раз в сутки. " +
            "Номер машины (VIN), адреса адаптера и датчиков, название машины, место, голос и названия треков из него убираются.",
        on, null,
    ) {
        on = it; Repo.settings.logUploadEnabled = it
        // off: nothing waits to be sent later
        if (!it) LogUpload.forget(ctx)
    }
    DeviceIdLine()
    SettingHint("Назовите этот ID разработчику, и он найдёт ваши журналы. Нажмите на него, чтобы скопировать.")
}

/** The exact text that goes, before it goes. */
@Composable
internal fun LogPreview(p: LogUpload.Prepared, onClose: () -> Unit, onSend: (String) -> Unit) {
    val ctx = LocalContext.current
    var note by remember { mutableStateOf("") }
    val known by produceState(emptySet<String>()) { value = withContext(Dispatchers.IO) { runCatching { LogUpload.known() + DeviceId.key(ctx) }.getOrDefault(emptySet()) } }
    CarSheet(onClose, width = 640.dp, maxHeight = 560.dp) {
        T("Вот что уйдёт", 18.sp, weight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        SettingHint("Это точный текст, другого не отправляется. ID: ${DeviceId.get(ctx)}")
        Spacer(Modifier.height(6.dp))
        FormField("Что случилось или ID блока", note, Modifier.fillMaxWidth()) { note = it.take(LogUpload.NOTE_MAX) }
        SettingHint("Блок здесь не подключается, а другая программа его видит? Напишите, какая это программа и какой ID она показала.")
        Spacer(Modifier.height(6.dp))
        val lines = remember(p) { p.text.lines() }
        val said = remember(note, known) { LogUpload.noteLine(note, known) }
        val head = remember(lines) { lines.indexOf("").coerceAtLeast(0) }
        val listed = androidx.compose.foundation.lazy.rememberLazyListState()
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().scrollCue(listed, C.CardHi).clip(RoundedCornerShape(10.dp)).background(C.CardHi).padding(8.dp), state = listed) {
            items(head) { i -> T(lines[i], 11.sp, C.Text) }
            if (said.isNotEmpty()) item { T(said, 11.sp, C.Violet) }
            items(lines.size - head) { i -> T(lines[head + i], 11.sp, C.Text) }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { ActionButton("Отмена", true, onClick = onClose) }
            Box(Modifier.weight(1f)) { ActionButton("Отправить", true) { onSend(note) } }
        }
    }
}
