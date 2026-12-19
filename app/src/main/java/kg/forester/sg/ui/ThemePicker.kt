package kg.forester.sg.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import com.composables.icons.lucide.Copy
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.Ellipsis
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Palette
import com.composables.icons.lucide.Pencil
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Share2
import com.composables.icons.lucide.Trash2
import com.composables.icons.lucide.X
import kg.forester.sg.data.Repo
import kg.forester.sg.data.tr
import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.data.ThemeStore

/** Palette icon for the top bar: opens the [ThemeDialog]. */
@Composable
fun ThemeButton(size: Dp, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    IconTap(Lucide.Palette, "Тема и цвет", { open = true }, modifier, tint = C.Sub, iconSize = size)
    if (open) ThemeDialog { open = false }
}

@Composable
fun ThemeDialog(onClose: () -> Unit) {
    var importing by remember { mutableStateOf(false) }
    // a preset's code given to the theme's import went on to the presets window: the sheet goes
    val presetsOpen by presetsAsked.collectAsState()
    LaunchedEffect(presetsOpen) { if (presetsOpen != null) onClose() }
    CarSheet(onClose, 620.dp, 600.dp, head = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("Тема и цвет", Ui.title(LocalCar.current), weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            PageButton("Импорт", Lucide.Download, ButtonKind.GHOST) { importing = true }
            IconTap(Lucide.X, "Закрыть", onClose, tint = C.Text)
        }
        Spacer(Modifier.height(10.dp))
    }) {
        // the editor takes the whole screen: the sheet goes
        UiThemeChooser(onEditor = onClose)
        Spacer(Modifier.height(14.dp))
        AccentSection()
        Spacer(Modifier.height(14.dp))
        DayNightSection()
        Spacer(Modifier.height(14.dp))
        ScreenLooksSection()
    }
    if (importing) ThemeImportDialog { importing = false; if (ThemeEditor.session != null) onClose() }
}

/**
 * The looks, each a small picture of itself, in rows as wide as they fit; then the driver's own themes and «Создать тему».
 * Applied at once, nothing restarts. [onEditor]: the editor was opened (a sheet showing this closes).
 */
@Composable
fun UiThemeChooser(onEditor: () -> Unit = {}) {
    val current = C.palette
    val own by ThemeStore.flow().collectAsState()
    var menuFor by remember { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf<ThemeSpec?>(null) }
    var full by remember { mutableStateOf(false) }
    // a light theme picked at night with «Днём и ночью» on: it became the day's, the night stays dark
    var dayOnly by remember { mutableStateOf(false) }
    val pair by kg.forester.sg.data.DayNightPrefs.flow().collectAsState()
    androidx.compose.foundation.layout.BoxWithConstraints {
        // a name on one line under a picture large enough to tell the themes apart
        val perRow = (maxWidth / (LocalCar.current.secondary.asDp() * 6f + 16.dp)).toInt().coerceIn(2, Palette.all.size)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // a theme the app was closed under, first: what the driver was last doing here
            ThemeDraftRow(onEditor)
            Palette.all.chunked(perRow).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { p ->
                        ThemeCard(p.title, p.id == current.id, Modifier.weight(1f), { dayOnly = !chooseTheme(p.id, isDark(p)) { Repo.settings.uiTheme = p.id } }) {
                            ThemeThumbnail(p, Modifier.fillMaxSize())
                        }
                    }
                    // a short last row keeps the size of the others
                    repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (dayOnly) SettingHint("Светлая тема стала дневной: ночью остаётся тёмная")
            else if (pair.on) SettingHint(if (DayNightLive.phase == kg.forester.sg.data.DayNight.Phase.NIGHT) "Включено «Днём и ночью»: выбранная тема станет ночной"
                else "Включено «Днём и ночью»: выбранная тема станет дневной")
            Spacer(Modifier.height(8.dp))
            T("Мои темы", 15.sp, C.Sub)
            val cards: List<ThemeSpec?> = own + listOf(null)
            cards.chunked(perRow).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { t ->
                        if (t == null) ThemeCard("Создать тему", false, Modifier.weight(1f), {
                            if (own.size >= ThemeStore.MAX_OWN) full = true
                            else {
                                val p = C.palette
                                ThemeEditor.open(ThemeBuild.startFrom(p, if (ThemeSpec.isOwnId(p.id)) p.title else tr("Моя тема")), isNew = true)
                                onEditor()
                            }
                        }) {
                            Box(Modifier.fillMaxSize().background(C.CardHi), contentAlignment = Alignment.Center) {
                                Icon(Lucide.Plus, null, tint = C.Text, modifier = Modifier.size(28.dp))
                            }
                        } else {
                            val p = remember(t) { ThemeBuild.build(t) }
                            ThemeCard(t.name, t.id == current.id, Modifier.weight(1f), { dayOnly = !chooseTheme(t.id, isDark(p)) { ThemeStore.apply(t) } },
                                onMore = { menuFor = if (menuFor == t.id) null else t.id }) {
                                ThemeThumbnail(p, Modifier.fillMaxSize())
                            }
                        }
                    }
                    repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (own.isEmpty()) SettingHint("Свои цвета, карточки, меню и фон: соберите тему под себя и поделитесь ей кодом")
            own.firstOrNull { it.id == menuFor }?.let { t ->
                OwnThemeActions(t, onEdit = { ThemeEditor.open(t, isNew = false); menuFor = null; onEditor() },
                    onShare = { sharing = t }, onFull = { full = true }, onDone = { menuFor = null })
            }
            if (full) SettingHint("Мест для тем нет: сохранено ${ThemeStore.MAX_OWN}. Удалите ненужную")
        }
    }
    sharing?.let { t -> ThemeShareDialog(t) { sharing = null } }
}

/** A look to tap: its small picture over its name; the one on outlined. [onMore]: an own theme's «⋯». */
@Composable
internal fun ThemeCard(title: String, on: Boolean, modifier: Modifier, onClick: () -> Unit, onMore: (() -> Unit)? = null, picture: @Composable () -> Unit) {
    val shape = RoundedCornerShape(Ui.rM)
    Column(
        modifier.clip(shape).background(if (on) C.Purple.copy(alpha = 0.22f) else C.DialogHi)
            .border(if (on) 2.dp else 1.dp, if (on) C.activeEdge(C.Purple) else C.Border, shape)
            .clickable(onClick = onClick).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(Ui.rS))) {
            picture()
            if (onMore != null) Box(
                Modifier.align(Alignment.TopEnd).size(40.dp).clip(RoundedCornerShape(Ui.rS)).background(C.Overlay).clickable(onClick = onMore),
                contentAlignment = Alignment.Center,
            ) { Icon(Lucide.Ellipsis, "Ещё", tint = C.Text, modifier = Modifier.size(20.dp)) }
        }
        Spacer(Modifier.height(6.dp))
        FitText(title, 14.sp, Modifier.fillMaxWidth(), if (on) C.Text else C.Sub, FontWeight.Medium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** What can be done with an own theme; deleting asks once, on the spot. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OwnThemeActions(t: ThemeSpec, onEdit: () -> Unit, onShare: () -> Unit, onFull: () -> Unit, onDone: () -> Unit) {
    var asking by remember(t.id) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Ui.rM)).background(C.DialogHi).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        T("«${t.name}»", 16.sp, weight = FontWeight.SemiBold, maxLines = 1)
        if (asking) {
            T("Удалить тему? Вернуть её можно будет только из кода", 15.sp, C.Sub)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallAction("Удалить", Lucide.Trash2, C.Red) { ThemeStore.delete(t.id); onDone() }
                SmallAction("Отмена", null) { asking = false }
            }
        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallAction("Изменить", Lucide.Pencil, onClick = onEdit)
            SmallAction("Дублировать", Lucide.Copy) { if (ThemeStore.duplicate(t.id) == null) onFull() }
            SmallAction("Поделиться", Lucide.Share2, onClick = onShare)
            SmallAction("Удалить", Lucide.Trash2, C.Red) { asking = true }
        }
    }
}

/**
 * [p]'s picture in the sheet: the app as it looks in it ([ThemeThumbs]: a built-in theme's taken on the emulator, an own
 * one's when it was saved), else the sketch.
 */
@Composable
internal fun ThemeThumbnail(p: Palette, modifier: Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val version = ThemeThumbs.version
    // a built-in theme that follows the driver's hue: its violet picture in that hue (C.theme read for the change)
    val tint = remember(p, C.theme) { ThemeThumbs.tint(p, C.chosen) }
    // the cache looked up here (no file touched), the picture read off the main thread
    val shot by androidx.compose.runtime.produceState(ThemeThumbs.cached(p.id, tint, version), p.id, version, tint) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ThemeThumbs.load(ctx, p.id, tint, version) }
    }
    val img = shot
    if (img != null) androidx.compose.foundation.Image(img, p.title, modifier, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
        filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium)
    else ThemeSketch(p, modifier)
}

/** A tiny screen in [p]'s colours: its background, a rail, two cards with a number and a bar; where there is no picture. */
@Composable
internal fun ThemeSketch(p: Palette, modifier: Modifier) {
    // read for the update when the hue changes; the picture shows the hue as this theme would show it
    val accent = C.theme.let { p.accentFor(C.chosen) }
    Canvas(modifier.themeBackdrop(p, flat = false)) {
        val w = size.width
        val h = size.height
        val r = androidx.compose.ui.geometry.CornerRadius(minOf(w, h) * (p.corner.value / 110f))
        fun card(x: Float, y: Float, cw: Float, ch: Float) {
            val g = p.cardGradient
            if (p.race) {
                val cut = ch * 0.16f
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(x, y); lineTo(x + cw - cut, y); lineTo(x + cw, y + cut); lineTo(x + cw, y + ch); lineTo(x + cut, y + ch); lineTo(x, y + ch - cut); close()
                }
                drawPath(path, p.card)
            } else if (g != null) drawRoundRect(Brush.linearGradient(g, Offset(x, y), Offset(x + cw, y + ch)), Offset(x, y), Size(cw, ch), r)
            else drawRoundRect(p.card, Offset(x, y), Size(cw, ch), r)
            if (p.panelMark == Palette.PanelMark.STRIPE) drawRect(Color(0xFFC8141E), Offset(x, y), Size(w * 0.012f, ch))
            if (p.panelMark == Palette.PanelMark.CORNERS) {
                val a = ch * 0.1f
                for (cx in listOf(x + 2f, x + cw - 2f)) for (cy in listOf(y + 2f, y + ch - 2f)) {
                    drawLine(Color.White, Offset(cx, cy), Offset(cx + if (cx > x + 2f) -a else a, cy), 1f)
                    drawLine(Color.White, Offset(cx, cy), Offset(cx, cy + if (cy > y + 2f) -a else a), 1f)
                }
            }
            if (!p.race) drawRoundRect(p.border, Offset(x, y), Size(cw, ch), r, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
            // the number
            drawRoundRect(p.ink, Offset(x + cw * 0.14f, y + ch * 0.22f), Size(cw * 0.5f, ch * 0.22f), androidx.compose.ui.geometry.CornerRadius(ch * 0.04f))
            // the label
            drawRoundRect(p.sub, Offset(x + cw * 0.14f, y + ch * 0.55f), Size(cw * 0.34f, ch * 0.07f), androidx.compose.ui.geometry.CornerRadius(ch * 0.03f))
            // the bar
            drawRoundRect(accent.main, Offset(x + cw * 0.14f, y + ch * 0.75f), Size(cw * 0.6f, ch * 0.07f), androidx.compose.ui.geometry.CornerRadius(ch * 0.03f))
        }
        // the rail as the theme has it: narrower without names, as wide as its «Ширина меню»
        val rail = w * 0.17f * (if (p.railLabels) 1f else 0.78f) * p.railScale
        val mid = rail * 0.53f
        p.navBar?.let { drawRect(it, Offset.Zero, Size(rail, h)) }
        // the active item of the rail; on plates, the idle ones too
        val item = Size(rail * 0.76f, h * 0.2f)
        val corner = androidx.compose.ui.geometry.CornerRadius(h * 0.04f)
        if (p.railPlates) for (i in 1..3) drawRoundRect(p.card, Offset(mid - item.width / 2, h * (0.08f + 0.24f * i)), item, corner)
        drawRoundRect(p.activeFill.takeIf { p.solidSmall } ?: accent.deep.copy(alpha = 0.5f), Offset(mid - item.width / 2, h * 0.08f), item, corner)
        for (i in 1..3) drawCircle((p.navText ?: p.sub).copy(alpha = 0.7f), h * 0.03f, Offset(mid, h * (0.18f + 0.24f * i)))
        // the header, a line of the name and the clock over the cards; hidden on the gauge screens, the cards go up
        val x0 = rail + w * 0.02f
        val top = if (p.headerHidden) h * 0.08f else h * 0.22f
        if (!p.headerHidden) {
            drawRoundRect(p.ink.copy(alpha = 0.85f), Offset(x0, h * 0.08f), Size(w * 0.2f, h * 0.06f), androidx.compose.ui.geometry.CornerRadius(h * 0.03f))
            drawRoundRect(p.sub.copy(alpha = 0.8f), Offset(w * 0.86f, h * 0.08f), Size(w * 0.11f, h * 0.06f), androidx.compose.ui.geometry.CornerRadius(h * 0.03f))
        }
        val cw = (w * 0.97f - x0 - w * 0.04f) / 2
        card(x0, top, cw, h * 0.92f - top)
        card(x0 + cw + w * 0.04f, top, cw, h * 0.92f - top)
    }
}

/** The hue, where this theme has one. */
@Composable
fun AccentSection() {
    if (C.palette.hueFollows) {
        T("Цвет интерфейса", 15.sp)
        SettingHint("Под подсветку приборов вашей машины, или любой свой")
        Spacer(Modifier.height(6.dp))
        ThemeChooser()
    } else SettingHint("В этой теме свой цвет. Выбранный оттенок вернётся в темах Неон и Светлая")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThemeChooser() {
    val s = Repo.settings
    val id = C.themeId
    var picker by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { C.applyTheme(s.accentTheme) } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AccentTheme.entries.forEach { t ->
            // «Фиолетовый» as the look shows it (Графит's lavender); every other swatch as it always was
            val v = if (t == AccentTheme.VIOLET) C.palette.violet else null
            Swatch(Brush.horizontalGradient(listOf(v?.second ?: t.second, v?.main ?: t.main)), t.title, id == t.id && !picker) {
                picker = false
                s.accentTheme = t.id
            }
        }
        Swatch(
            Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)),
            "Свой", picker || id.startsWith("custom:"),
        ) {
            if (picker) C.applyTheme(s.accentTheme) // closing the picker drops the preview
            picker = !picker
        }
    }
    if (picker) {
        Spacer(Modifier.height(8.dp))
        val start = id.takeIf { it.startsWith("custom:") }?.removePrefix("custom:")?.toIntOrNull(16)
            ?: (C.theme.main.toArgb() and 0xFFFFFF)
        ColourPicker(start, onChange = { C.theme = UiTheme.of(it) }) { rgb ->
            s.accentTheme = "custom:%06X".format(rgb and 0xFFFFFF)
            picker = false
        }
    }
}

@Composable
private fun Swatch(brush: Brush, title: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.clip(shape).background(if (selected) C.selectFill(C.Purple.copy(alpha = 0.28f)) else C.idleFill(C.CardHi))
            .border(1.dp, if (selected) C.activeEdge(C.Purple) else C.Border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(16.dp).clip(CircleShape).background(brush))
        Spacer(Modifier.width(8.dp))
        T(title, 14.sp, if (selected) C.selectText(C.Text) else C.Text)
    }
}
