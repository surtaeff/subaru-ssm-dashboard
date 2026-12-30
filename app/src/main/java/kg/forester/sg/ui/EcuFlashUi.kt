@file:OptIn(ExperimentalLayoutApi::class)

package kg.forester.sg.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.composables.icons.lucide.*
import kg.forester.sg.BuildConfig
import kg.forester.sg.data.Repo
import kg.forester.sg.data.tr
import kg.forester.sg.ecuflash.EcuFlash
import kg.forester.sg.ecuflash.EcuFlashState
import kg.forester.sg.ecuflash.FlashNote
import kg.forester.sg.ecuflash.FlashPhase
import kg.forester.sg.rom.RomFiles
import kg.forester.sg.rom.RomStore
import kg.forester.sg.rom.RomWork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/*
 * Reading and writing the ECU's ROM (experimental): the warning, the list to go through, the progress, what the trial found, the
 * yes to the real write. What may be done and in what order is not decided here but in ecuflash/FlashSession.kt.
 */

/** What the driver came here for: to read, or to write [file]. */
class FlashWish(val file: File?) {
    companion object { val now = MutableStateFlow<FlashWish?>(null) }
}

/** This section has the screen: something is going on in it, or was asked for. */
@Composable
internal fun flashOnScreen(): Boolean {
    val st by EcuFlash.state.collectAsState()
    val wish by FlashWish.now.collectAsState()
    val pending by EcuFlash.pending.collectAsState()
    return st !is EcuFlashState.Idle || wish != null || pending
}

@Composable
internal fun EcuFlashScreen() {
    val ctx = LocalContext.current
    val st by EcuFlash.state.collectAsState()
    val wish by FlashWish.now.collectAsState()
    val pending by EcuFlash.pending.collectAsState()
    var agreed by remember { mutableStateOf(Repo.settings.flashAgreed == BuildConfig.VERSION_CODE) }
    val view = LocalView.current
    val awake = st !is EcuFlashState.Idle
    DisposableEffect(awake) { view.keepScreenOn = awake; onDispose { view.keepScreenOn = false } }
    val life = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(life) {
        // in the background the section holds nothing: the poll goes on
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_START) EcuFlash.onScreen(true) else if (e == Lifecycle.Event.ON_STOP) EcuFlash.onScreen(false) }
        life.addObserver(o)
        onDispose { life.removeObserver(o); EcuFlash.onScreen(false) }
    }
    fun leave() { FlashWish.now.value = null; EcuFlash.finish() }
    // no way out by a stray «Назад» while the ECU is being worked with
    BackHandler { if (st is EcuFlashState.Idle || st is EcuFlashState.Copied || st is EcuFlashState.Written || (st as? EcuFlashState.Failed)?.begun == false) { if (!pending) leave() } }
    Panel(Modifier.fillMaxSize()) {
        when (val s = st) {
            is EcuFlashState.Working -> Progress(s)
            is EcuFlashState.Tried -> Agreement(s, onNo = ::leave)
            is EcuFlashState.Copied -> Copied(s, ::leave)
            is EcuFlashState.Written -> Written(s, ::leave)
            is EcuFlashState.Failed -> if (s.begun) Unfinished(s) else Failed(s) { EcuFlash.finish() }
            EcuFlashState.Idle -> when {
                pending -> Unfinished(null)
                !agreed -> Gate({ Repo.settings.flashAgreed = BuildConfig.VERSION_CODE; agreed = true }, ::leave)
                else -> CheckList(wish?.file, ::leave) { f -> if (f == null) EcuFlash.read(ctx) else EcuFlash.tryOut(ctx, f) }
            }
        }
    }
}

@Composable
private fun ColumnScope.Body(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.weight(1f).cueScroll(null), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)

/** Once set it stays: the finger that scrolls the list, or a screen that presses by itself with a cable in, does not take it off again. */
@Composable
private fun Tick(text: String, on: Boolean, onSet: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(10.dp)).background(C.idleFill(C.CardHi)).tapClickable(enabled = !on, onClick = onSet).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (on) Lucide.SquareCheckBig else Lucide.Square, null, tint = if (on) C.Green else C.Sub, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        T(text, 15.sp, modifier = Modifier.weight(1f))
    }
}

// ---- the first warning, asked anew by each version of the app

@Composable
private fun ColumnScope.Gate(onAgree: () -> Unit, onNo: () -> Unit) {
    var own by remember { mutableStateOf(false) }
    PanelTitle(Lucide.TriangleAlert, "Чтение и запись блока: эксперимент") { SmallAction("Закрыть", Lucide.X) { onNo() } }
    Spacer(Modifier.height(10.dp))
    Body {
        T("Чтение и запись проверены на одном настоящем блоке SH7055 кабелем KKL. SH7058 и OpenPort 2.0 проверены только на имитаторе. Начните с чтения, а писать попробуйте сначала в запасной блок на столе.", 16.sp, C.Red, FontWeight.SemiBold)
        T("Если запись прервётся или файл окажется неправильным, машина может не завестись. Тогда блок, возможно, придётся снимать и восстанавливать программатором на столе.", 16.sp, C.Orange)
        T("Без полной копии и пробной записи приложение писать не станет, при любом несовпадении остановится. Но за питание, кабель и то, что вы поменяли в таблицах, отвечаете вы.", 16.sp)
        T("Работает с бензиновыми Subaru на блоках Denso SH7055 (512 КБ) и SH7058 (1 МБ), если для них загружено описание ECUFlash. Другие блоки, дизели и коробки не трогает.", 16.sp)
        T("Нужен OpenPort 2.0. Для блоков с K-Line подойдёт и OpenPort 1.3 или обычный KKL. ELM327 не годится.", 16.sp)
        T("Машины с K-Line, примерно до 2008 года, пускают программу в блок только с соединёнными зелёными разъёмами тестового режима: это нужно и для чтения. Чаще всего они под панелью слева от руля, у Legacy и Outback со стороны пассажира.", 16.sp)
        T("С соединёнными разъёмами щёлкают вентиляторы и бензонасос и мигает Check Engine: так и должно быть. Ездить с ними нельзя.", 16.sp)
        Tick("Понимаю, что могу остаться без рабочего блока, и беру риск на себя", own) { own = true }
    }
    Spacer(Modifier.height(10.dp))
    ActionButton(if (own) "Продолжить" else "Дочитайте и поставьте галочку", own, onClick = onAgree)
}

// ---- what must be so before anything is connected

@Composable
private fun ColumnScope.CheckList(file: File?, onNo: () -> Unit, onGo: (File?) -> Unit) {
    val items = listOf(
        "Зажигание включено, двигатель заглушен",
        "Если машина с K-Line (примерно до 2008 года), зелёные разъёмы тестового режима соединены",
        "Аккумулятор заряжен, зарядное с него снято",
        "Фары, печка, подогревы и музыка выключены",
        "Кабель вставлен плотно, его никто не заденет",
        "Телефон заряжен, магнитола сама не выключится",
    )
    val on = remember { mutableStateListOf<Int>() }
    val ctx = LocalContext.current
    // the ECU this very file came from, and what was saved of it with edits: said before the cable and the ignition, not after them
    val twin by produceState<Pair<String, List<File>>?>(null, file) {
        value = null
        value = file?.let { f -> withContext(Dispatchers.IO) { runCatching {
            EcuFlash.shelf(ctx).whose(f.readBytes())?.let { ecu ->
                val all = RomStore.of(ctx).list()
                ecu to RomFiles.editsOf(f.name, all.map { it.name }).mapNotNull { n -> all.firstOrNull { it.name == n } }
            }
        }.getOrNull() } }
    }
    PanelTitle(Lucide.Cpu, if (file == null) "Чтение прошивки из блока" else "Запись прошивки в блок") { SmallAction("Закрыть", Lucide.X) { onNo() } }
    Spacer(Modifier.height(8.dp))
    Body {
        if (file == null) T("Приложение прочитает всю память блока и сохранит в «Прошивки». Это займёт до 5 минут. В блоке ничего не меняется.", 15.sp)
        else {
            T(file.name, 17.sp, weight = FontWeight.SemiBold)
            twin?.let { (ecu, edits) ->
                T("Этот файл не изменён: такой же уже был в блоке $ecu. Если он там и сейчас, записывать будет нечего.", 15.sp, C.Orange, FontWeight.SemiBold)
                T(if (edits.isEmpty()) "Поменяйте что-нибудь в редакторе и сохраните: правки попадут в новый файл." else "Правки редактор сохранил в другой файл. Записать его?", 15.sp)
                if (edits.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    edits.take(3).forEach { e -> Chip(RomFiles.tail(e.name), false, { FlashWish.now.value = FlashWish(e) }, Lucide.FileCog) }
                }
            }
            T("Сначала пробная запись, она ничего не стирает. Кнопка настоящей записи появится на следующем экране, когда пробная пройдёт.", 15.sp)
        }
        items.forEachIndexed { i, t -> Tick(t, i in on) { if (i !in on) on += i } }
        T("Если с кабелем экран сам что-то нажимает, не продолжайте. Так уже было от зарядного на аккумуляторе: его сняли, и всё прошло.", 14.sp, C.Orange)
        if (file != null) T("При пробной записи приложение сверяет блок с копией, а если её нет, читает его целиком. Потом делает всё как при настоящей, только без стирания.", 14.sp, C.Sub)
        T("Всё это время опроса не будет: приборы встанут.", 14.sp, C.Sub)
    }
    Spacer(Modifier.height(10.dp))
    ActionButton(if (on.size < items.size) "Отметьте всё: ${on.size} из ${items.size}" else if (file == null) "Прочитать прошивку" else "Шаг 1 из 2: пробная запись", on.size == items.size) { onGo(file) }
}

// ---- at work

private fun words(p: FlashPhase): String = when (p) {
    FlashPhase.CONNECT -> "Подключаюсь к блоку"
    FlashPhase.LOAD -> "Загружаю программу в память блока"
    FlashPhase.COMPARE -> "Сверяю блок с копией"
    FlashPhase.READ -> "Читаю прошивку"
    FlashPhase.TRY -> "Пробная запись"
    FlashPhase.WRITE -> "Записываю прошивку"
    FlashPhase.VERIFY -> "Проверяю записанное"
}

@Composable
private fun ColumnScope.Progress(s: EcuFlashState.Working) {
    PanelTitle(Lucide.Cpu, words(s.phase))
    Spacer(Modifier.height(16.dp))
    Body {
        T("${(s.done * 100).toInt().coerceIn(0, 100)} %", 44.sp, weight = FontWeight.Bold)
        ProgressBar(s.done.coerceIn(0f, 1f), SolidColor(if (s.stoppable) C.Violet else C.Red), Modifier.fillMaxWidth(), 14.dp)
        if (s.stoppable) T("Не выключайте зажигание и не трогайте кабель. В блоке пока ничего не меняется.", 16.sp)
        else {
            T("Не выключайте зажигание и не трогайте кабель: блок сейчас без полной прошивки", 20.sp, C.Red, FontWeight.Bold)
            T("Не закрывайте приложение и не отключайте питание. Остановить запись нельзя, дождитесь конца.", 16.sp)
        }
    }
    if (s.stoppable) { Spacer(Modifier.height(10.dp)); HoldButton("Остановить: держите 2 секунды", true, 2000, C.Violet) { EcuFlash.stop() } }
}

/** A reason as a sentence of its own: translated first, the dictionary knows it as it was written. */
private fun said(why: String): String = tr(why).replaceFirstChar { it.uppercase() }

/** The K-line's own condition undone. */
private const val UNPLUG = "Если соединяли зелёные разъёмы, рассоедините их, пока зажигание выключено: ездить с ними нельзя."

/** What to do with the ignition once our program has done its work in the ECU. */
private const val IGNITION = "Выключите зажигание на 10 секунд и включите снова: до этого в блоке работает программа приложения, а не его прошивка."

@Composable
private fun ColumnScope.Copied(s: EcuFlashState.Copied, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var said by remember { mutableStateOf<String?>(null) }
    PanelTitle(Lucide.CircleCheck, "Прошивка прочитана")
    Spacer(Modifier.height(10.dp))
    Body {
        T(s.file.name, 18.sp, weight = FontWeight.SemiBold)
        T("Блок ${s.ecu}, ${s.file.length() / 1024} КБ, сверена с блоком по контрольным суммам.", 15.sp)
        T("Выгрузите этот файл на флешку или в облако и храните: по нему можно вернуть блок как было.", 15.sp, C.Orange)
        T(IGNITION, 16.sp, weight = FontWeight.SemiBold)
        T(UNPLUG, 15.sp)
        said?.let { T(it, 14.sp, C.Orange) }
    }
    Spacer(Modifier.height(10.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Открыть в редакторе", false, {
            scope.launch {
                val (o, why) = withContext(Dispatchers.IO) { RomWork.of(s.file)?.let { it to null } ?: RomStore.of(ctx).open(s.file) }
                if (o != null && RomWork.show(o)) onDone() else said = why ?: "Открыто уже прошивок: ${RomWork.MOST}. Закройте какую-нибудь"
            }
        }, Lucide.FileCog)
        Chip("Готово", true, onDone, Lucide.Check)
    }
}

// ---- the trial is passed: the last warning and the yes

@Composable
private fun ColumnScope.Agreement(s: EcuFlashState.Tried, onNo: () -> Unit) {
    val ctx = LocalContext.current
    val p = s.plan
    val code = p.ecu.takeLast(4)
    var typed by remember { mutableStateOf("") }
    var asked by remember { mutableStateOf(false) }
    PanelTitle(Lucide.TriangleAlert, "Шаг 2 из 2: настоящая запись")
    Spacer(Modifier.height(8.dp))
    Body {
        T("Пробная запись прошла, блок не изменился", 16.sp, C.Green, FontWeight.SemiBold)
        T("Дальше настоящая запись. С первой секунды и до конца в блоке не будет целой прошивки: если пропадёт питание или кабель, машина не заведётся.", 17.sp, C.Red, FontWeight.SemiBold)
        T("${p.name} в блок ${p.ecu}", 16.sp, weight = FontWeight.SemiBold)
        T("Будет стёрто и записано заново: ${p.blocks.sumOf { it.size } / 1024} КБ из ${p.family.romSize / 1024}, частей ${p.blocks.size}. Загрузчик блока не трогается.", 15.sp)
        if (s.changes.isEmpty()) T("Ни одна известная таблица не меняется.", 15.sp, C.Orange)
        else T("Меняются таблицы: ${s.changes.size}", 15.sp, weight = FontWeight.SemiBold)
        s.changes.take(40).forEach { c ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.idleFill(C.CardHi)).padding(12.dp)) {
                T(c.table, 15.sp, weight = FontWeight.SemiBold)
                T("ячеек ${c.cells}: было ${c.was}, станет ${c.now}", 14.sp, C.Sub)
            }
        }
        if (s.changes.size > 40) T("И ещё таблиц: ${s.changes.size - 40}", 14.sp, C.Sub)
        if (s.elsewhere > 0) T("Вне известных таблиц отличается байт: ${s.elsewhere}. Если вы их не меняли, не записывайте этот файл.", 15.sp, C.Orange)
        T("SHA-256 нового файла: ${p.romSha}", 12.sp, C.Sub)
        T("SHA-256 копии: ${p.copySha}", 12.sp, C.Sub)
    }
    Spacer(Modifier.height(10.dp))
    // out of the scroll: at the end of it nobody found the field, and the button below only said that something was not typed
    T("Чтобы записать, введите последние четыре знака номера блока: $code", 15.sp)
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val focus = LocalFocusManager.current
        OutlinedTextField(
            value = typed, onValueChange = { v -> typed = v.uppercase().filter { it.isLetterOrDigit() }.take(4); if (typed == code) focus.clearFocus() },
            singleLine = true, modifier = Modifier.width(110.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = C.Text, unfocusedTextColor = C.Text, focusedBorderColor = C.Purple, unfocusedBorderColor = C.Border),
        )
        Box(Modifier.weight(1f)) { HoldButton(if (typed == code) "Записать: держите 3 секунды" else "Сначала введите $code", typed == code) { EcuFlash.write(ctx) } }
    }
    Spacer(Modifier.height(8.dp))
    ActionButton("Не записывать", true) { asked = true }
    if (asked) ConfirmDialog("Не записывать?", "Блок останется как есть. $IGNITION", "Не записывать", onNo, { asked = false }, danger = false)
}

/**
 * Fires after [ms] under the finger: a tap, or a knee against the screen, does nothing. «Остановить» is one too: it comes up
 * where the button that began the work has just been, and a second tap there broke the work off. The time is counted by the
 * frames' clock, not by an animation: with animations switched off in the phone those end at once, and a tap would do.
 */
@Composable
private fun HoldButton(text: String, enabled: Boolean, ms: Int = 3000, tint: Color = C.Red, onHeld: () -> Unit) {
    var fill by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val held by rememberUpdatedState(onHeld)
    val color = if (enabled) tint else C.idleFill(C.Border)
    Box(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(10.dp)).background(if (enabled) tint.copy(alpha = .35f) else color)
            .border(1.dp, color, RoundedCornerShape(10.dp))
            .drawBehind { if (enabled) drawRect(color, size = Size(size.width * fill, size.height)) }
            .pointerInput(enabled) {
                if (enabled) detectTapGestures(onPress = {
                    fill = 0f
                    val run = scope.launch {
                        val from = withFrameNanos { it }
                        while (fill < 1f) fill = ((withFrameNanos { it } - from) / 1e6f / ms).coerceIn(0f, 1f)
                        held()
                    }
                    tryAwaitRelease()
                    if (fill < 1f) { run.cancel(); fill = 0f }
                })
            }.padding(horizontal = 12.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) { T(text, 17.sp, if (enabled) Color.White else C.Sub, FontWeight.Bold) }
}

@Composable
private fun ColumnScope.Written(s: EcuFlashState.Written, onDone: () -> Unit) {
    PanelTitle(Lucide.CircleCheck, if (s.back) "Блок возвращён как было" else "Прошивка записана и сверена")
    Spacer(Modifier.height(10.dp))
    Body {
        T(if (s.back) "В блоке снова копия, снятая перед записью." else s.name, 17.sp, weight = FontWeight.SemiBold)
        T("Контрольные суммы всех частей блока сошлись с файлом.", 15.sp)
        T(IGNITION, 17.sp, weight = FontWeight.SemiBold)
        T(UNPLUG, 15.sp)
        T("После записи блок может забыть обучение холостого хода и топлива. Первый запуск бывает неровным: дайте двигателю прогреться на месте и посмотрите ошибки.", 15.sp)
        T("Первые поездки без полной нагрузки: следите за детонацией, смесью и наддувом.", 15.sp, C.Orange)
    }
    Spacer(Modifier.height(10.dp))
    ActionButton("Готово", true, onClick = onDone)
}

@Composable
private fun ColumnScope.Failed(s: EcuFlashState.Failed, onDone: () -> Unit) {
    PanelTitle(Lucide.TriangleAlert, "Остановлено, блок не изменился")
    Spacer(Modifier.height(10.dp))
    Body {
        T(said(s.text), 17.sp, C.Orange, FontWeight.SemiBold)
        T("Стирания не было, в блоке прежняя прошивка.", 15.sp)
        if (s.entered) { T(IGNITION, 15.sp); T(UNPLUG, 15.sp) }
        T("Если причина непонятна, отправьте журнал: в нём видно, на каком шаге остановилось.", 14.sp, C.Sub)
    }
    Spacer(Modifier.height(10.dp))
    ActionButton("Понятно", true, onClick = onDone)
}

/** A write was begun and is not finished: now ([s]), or in an earlier run of the app (null). */
@Composable
private fun ColumnScope.Unfinished(s: EcuFlashState.Failed?) {
    val ctx = LocalContext.current
    val note by produceState<FlashNote?>(null, s) { value = withContext(Dispatchers.IO) { EcuFlash.shelf(ctx).note() } }
    var drop by remember { mutableStateOf(false) }
    PanelTitle(Lucide.TriangleAlert, "Запись не закончена")
    Spacer(Modifier.height(10.dp))
    Body {
        T(if (s?.asleep == true) "Связи с блоком нет" else "Не выключайте зажигание!", 26.sp, C.Red, FontWeight.Bold)
        s?.let { T(said(it.text), 16.sp, C.Orange) }
        T("В блоке сейчас нет целой прошивки, двигатель не заведётся.", 16.sp)
        if (s?.asleep != true) T("Пока зажигание включено, запись можно повторить столько раз, сколько нужно.", 16.sp)
        note?.let { T("Файл ${it.name}, блок ${it.ecu}", 15.sp, C.Sub) }
        T("Проверьте кабель и питание и нажмите «Записать ещё раз». Приложение найдёт, на чём остановилось, и допишет только недостающее. «Вернуть как было» запишет копию, снятую перед записью.", 16.sp)
        if (s?.asleep != true) T("Если зажигание уже выключали, всё равно попробуйте: загрузчик блока не стирается и может принять запись снова. На машине с K-Line для этого нужны соединённые зелёные разъёмы.", 15.sp, C.Sub)
    }
    Spacer(Modifier.height(10.dp))
    ActionButton("Записать ещё раз", true) { EcuFlash.resume(ctx, back = false) }
    Spacer(Modifier.height(8.dp))
    ActionButton("Вернуть как было", true) { EcuFlash.resume(ctx, back = true) }
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { SmallAction("Блок уже восстановлен", Lucide.X, C.Sub) { drop = true } }
    if (drop) ConfirmDialog("Забыть незаконченную запись?", "Делайте это, только если блок уже прошит другой программой и машина заводится. Копии прошивки останутся в приложении.", "Забыть", { EcuFlash.forget(ctx) }, { drop = false })
}
