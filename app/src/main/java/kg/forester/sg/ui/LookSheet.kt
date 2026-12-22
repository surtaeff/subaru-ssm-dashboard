package kg.forester.sg.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.ImageOff
import com.composables.icons.lucide.ImagePlus
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Palette
import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.BoardLooks
import kg.forester.sg.data.BuiltInBg
import kg.forester.sg.data.LOOK_BOARDS
import kg.forester.sg.data.TileStyle
import kg.forester.sg.data.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** «Оформление»: the way into [LookSheet] for [board], in its edit bar and its presets. */
@Composable
fun LooksChip(board: String) {
    var open by remember { mutableStateOf(false) }
    Chip("Оформление", false, { open = true }, Lucide.Palette)
    if (open) LookSheet(board) { open = false }
}

/**
 * How [board]'s cards look and what lies behind them: the card style, the background (none, one of the app's, a
 * picture from the gallery) and how it is shown. All of it takes effect at once, behind the sheet; nothing restarts.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LookSheet(board: String, onClose: () -> Unit) {
    val looks by BoardLooks.flow().collectAsState()
    val look = looks[board] ?: BoardLook()
    val busy by Wallpapers.busy.collectAsState()
    val failed by Wallpapers.failed.collectAsState()
    val pick = LocalPickGaugeImage.current
    val flat = C.flat
    fun set(l: BoardLook, persist: Boolean = true) = BoardLooks.set(board, l, persist)
    CarSheet(onClose, 780.dp, 640.dp, head = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                T("Оформление · ${tr(boardTitle(board))}", 18.sp, weight = FontWeight.SemiBold, maxLines = 1)
                T("Вид карточек с числами и фон экрана. Сохраняется в ваших пресетах", 12.sp, C.Sub, maxLines = 2)
            }
            // the whole look (colours, menu, all the screens) in the theme editor
            Chip("Конструктор темы", false, { ThemeEditor.openForCurrent(); onClose() }, Lucide.Palette)
            Chip("Готово", true, onClose)
        }
        Spacer(Modifier.height(10.dp))
    }) {
        T("Карточки", 15.sp, weight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TileStyle.entries.forEach { s ->
                Option(s.title, look.tile == s, 112.dp, { set(look.copy(tile = s)) }) {
                    LookSwatch(s, Modifier.fillMaxSize())
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        T(look.tile.about, 13.sp, C.Sub)
        if (look.tile != TileStyle.CLASSIC) {
            Spacer(Modifier.height(4.dp))
            SwitchRow("Мин, среднее и макс за поездку", "Под числом, где карточке хватает места. Считаются с пуска мотора",
                look.stats) { set(look.copy(stats = it)) }
        }

        Spacer(Modifier.height(4.dp))
        NameInsideSwitch()

        Spacer(Modifier.height(14.dp))
        T("Фон экрана", 15.sp, weight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Option("Тема", !look.hasBg && !look.pictureLeftBehind, 112.dp, { set(look.copy(bg = "")) }) {
                Box(Modifier.fillMaxSize().themeBackdrop(C.palette, flat), contentAlignment = Alignment.Center) {
                    Icon(Lucide.ImageOff, null, tint = C.Sub, modifier = Modifier.size(22.dp))
                }
            }
            BuiltInBg.entries.forEach { b ->
                Option(b.title, look.builtIn == b, 112.dp, { set(look.copy(bg = BoardLook.BUILT_IN + b.id)) }) {
                    Canvas(Modifier.fillMaxSize()) { drawBuiltInBg(b) }
                }
            }
            Option(if (busy == board) "Читаю…" else "Своя картинка", look.file != null, 112.dp, { pick("bg:$board") }) {
                val file = look.file
                if (file != null) PictureThumb(file, Modifier.fillMaxSize())
                else Box(Modifier.fillMaxSize().background(C.CardHi), contentAlignment = Alignment.Center) {
                    Icon(Lucide.ImagePlus, null, tint = C.Violet, modifier = Modifier.size(26.dp))
                }
            }
        }
        if (failed == board) { Spacer(Modifier.height(4.dp)); T("Картинка не открылась: выберите другую", 13.sp, C.Orange) }
        if (look.pictureLeftBehind) {
            Spacer(Modifier.height(4.dp))
            T("В пресете была своя картинка отправителя: кодом она не передаётся, только файлом .cpreset. Выберите свою или фон из списка",
                13.sp, C.Sub)
        }
        if (look.file != null) {
            Spacer(Modifier.height(4.dp))
            T("Своя картинка уходит другу только в файле пресета («Поделиться» → «Файлом»), в код и QR она не помещается", 13.sp, C.Sub)
        }

        if (look.hasBg) {
            Spacer(Modifier.height(12.dp))
            if (look.file != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                T("Картинка:", 14.sp, C.Sub)
                Chip("Заполнить экран", look.fill, { set(look.copy(fill = true)) })
                Chip("Целиком", !look.fill, { set(look.copy(fill = false)) })
            }
            LookSlider("Затемнение", "${look.dim} %", look.dim.toFloat(), 0f..BoardLook.DIM_MAX.toFloat(),
                { set(look.copy(dim = it.toInt()), persist = false) }) { set(BoardLooks.get(board)) }
            SettingHint("Чем темнее фон, тем легче читать числа. В светлых темах фон наоборот высветляется")
            Spacer(Modifier.height(8.dp))
            LookSlider("Карточки поверх фона", "${look.opacity} %", look.opacity.toFloat(), BoardLook.OPACITY_MIN.toFloat()..100f,
                { set(look.copy(opacity = it.toInt()), persist = false) }) { set(BoardLooks.get(board)) }
            SettingHint("100 % — карточки сплошные, меньше — фон просвечивает сквозь них")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                T("Размытие:", 14.sp, C.Sub)
                listOf(0 to "Нет", 30 to "Слабое", 60 to "Среднее", 100 to "Сильное").forEach { (v, l) ->
                    Chip(l, look.blur == v, { set(look.copy(blur = v)) })
                }
            }
            if (flat) SettingHint("На этом устройстве фон не размывается: экономим силы слабого процессора")
        }

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("На все экраны", false, {
                // the same look on Главная, Мой экран and Динамика
                LOOK_BOARDS.forEach { BoardLooks.set(it, look) }
            }, Lucide.Check)
            Chip("Как было", look.isDefault, { set(BoardLook()) })
        }
    }
}

/** A choice with a small picture over its name; picked = the accent frame. */
@Composable
private fun Option(title: String, on: Boolean, width: Dp, onClick: () -> Unit, picture: @Composable () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.width(width).clip(shape).background(if (on) C.Purple.copy(alpha = 0.22f) else C.DialogHi)
            .border(if (on) 2.dp else 1.dp, if (on) C.activeEdge(C.Purple) else C.Border, shape)
            .clickable(onClick = onClick).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(8.dp))) { picture() }
        Spacer(Modifier.height(4.dp))
        FitText(title, 13.sp, Modifier.fillMaxWidth(), if (on) C.Text else C.Sub, FontWeight.Medium, min = 10.sp, textAlign = TextAlign.Center)
    }
}

/** A slider with its name and value; [onDone] when the finger lets go (the settings are written then, not while dragging). */
@Composable
private fun LookSlider(
    title: String, shown: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit, onDone: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        T(title, 14.sp, modifier = Modifier.weight(1f))
        T(shown, 14.sp, C.Violet, FontWeight.SemiBold)
    }
    androidx.compose.material3.Slider(
        value, onChange, valueRange = range, onValueChangeFinished = onDone,
        colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = C.Violet, activeTrackColor = C.Purple, inactiveTrackColor = C.Border),
    )
}

/** The kept picture, small: read off the main thread at about the size it is shown at. */
@Composable
internal fun PictureThumb(file: String, modifier: Modifier) {
    val ctx = LocalContext.current
    val img by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val f = java.io.File(Wallpapers.dir(ctx), file)
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(f.absolutePath, bounds)
                var s = 1
                while (bounds.outWidth / (s * 2) >= 240) s *= 2
                android.graphics.BitmapFactory.decodeFile(f.absolutePath, android.graphics.BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
            }.getOrNull()
        }
    }
    val i = img
    if (i != null) Image(i, null, modifier, contentScale = ContentScale.Crop)
    else Box(modifier.background(C.CardHi))
}

/** «Оформление экранов» in the theme window: the three widget screens, each to its own sheet. */
@Composable
fun ScreenLooksSection() {
    var open by remember { mutableStateOf<String?>(null) }
    T("Оформление экранов", 15.sp)
    SettingHint("Стиль карточек (Неон, Лёд, Красный неон, Синий LED, Кокпит) и фон — своя картинка или нарисованный")
    Spacer(Modifier.height(6.dp))
    BoxWithConstraints {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LOOK_BOARDS.forEach { b -> Chip(boardTitle(b), false, { open = b }, Lucide.Palette) }
        }
    }
    open?.let { b -> LookSheet(b) { open = null } }
}

/** For a preset's card: what its look is, in a few words; null for none. */
fun lookNote(extra: String?): String? {
    if (extra == null) return null
    val l = BoardLook.parse(extra)
    if (l.isDefault) return tr("Оформление: обычное")
    val bg = when {
        l.builtIn != null -> tr("фон «${tr(l.builtIn!!.title)}»")
        l.file != null || l.pictureLeftBehind -> tr("своя картинка")
        else -> null
    }
    return tr("Оформление: ${tr(l.tile.title)}") + (bg?.let { ", $it" } ?: "")
}
