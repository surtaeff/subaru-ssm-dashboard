package kg.forester.sg.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.ImageOff
import com.composables.icons.lucide.ImagePlus
import com.composables.icons.lucide.Info
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Sparkles
import com.composables.icons.lucide.TriangleAlert
import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.BuiltInBg
import kg.forester.sg.data.ContrastFix
import kg.forester.sg.data.LOOK_BOARDS
import kg.forester.sg.data.PictureAccent
import kg.forester.sg.data.Repo
import kg.forester.sg.data.tr
import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.data.TileStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The accents offered first: each reads on the dark themes, none is an alarm's colour. */
private val ACCENTS = listOf(
    0xA898FF to "Фиолет", 0x56B6FF to "Синий", 0x46D9C8 to "Бирюза", 0x3DD68C to "Зелёный",
    0xF2C21A to "Янтарь", 0xFF7A45 to "Оранж", 0xFF4FD8 to "Маджента", 0xE8EAF0 to "Белый",
)

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(18.dp))
    T(title, 18.sp, C.Text, FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
}

private fun hex(c: Color) = "#%06X".format(ThemeBuild.rgb(c))

// ---------------------------------------------------------------- Цвета

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColoursTab(draft: ThemeSpec, palette: Palette, fixes: List<ContrastFix.Fix>, push: (ThemeSpec) -> Unit) {
    var editing by remember { mutableStateOf<String?>(null) }
    var more by remember { mutableStateOf(false) }
    T("Начать с готовой", 18.sp, C.Text, FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Palette.all.forEach { p ->
            val on = draft.base == p.id
            Column(
                Modifier.width(96.dp).clip(RoundedCornerShape(Ui.rM)).tapClickable {
                    // another base: its colours, the accent and the shapes kept
                    push(draft.copy(base = p.id, bg = null, surface = null, text = null, sub = null, border = null, railColor = null, highlight = null))
                }.padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BaseSwatch(p, on, Modifier.fillMaxWidth().aspectRatio(1.6f))
                Spacer(Modifier.height(6.dp))
                FitText(p.title, 16.sp, Modifier.fillMaxWidth(), if (on) C.Text else C.Sub, if (on) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = TextAlign.Center)
            }
        }
    }

    Section("Акцент")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // the base's own accent, or the hue chosen in «Цвет интерфейса»
        val own = Palette.byId(draft.base).accentFor(C.chosen)
        Dot(Brush.sweepGradient(listOf(own.second, own.main, own.second)), "Как в теме", draft.accent == null) { push(draft.copy(accent = null)) }
        ACCENTS.forEach { (rgb, name) -> Dot(androidx.compose.ui.graphics.SolidColor(ThemeBuild.color(rgb)), name, draft.accent == rgb) { push(draft.copy(accent = rgb)) } }
        val picked = draft.accent != null && ACCENTS.none { it.first == draft.accent }
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(if (picked) ThemeBuild.color(draft.accent!!) else C.CardHi)
                .then(if (picked) Modifier.border(3.dp, C.Text, CircleShape) else Modifier)
                .tapClickable { editing = if (editing == "accent") null else "accent" },
            contentAlignment = Alignment.Center,
        ) { Icon(Lucide.Plus, "Свой цвет", tint = if (picked) C.OnAccent else C.Text, modifier = Modifier.size(24.dp)) }
    }
    if (editing == "accent") {
        Spacer(Modifier.height(10.dp))
        ColourPicker(draft.accent ?: ThemeBuild.rgb(C.Violet)) { push(draft.copy(accent = it and 0xFFFFFF)); editing = null }
    }

    Section("Цвета")
    val fixed = fixes.associateBy { it.role }
    RoleRow("Фон", palette.bg, draft.bg != null, null, editing == "bg", { editing = if (editing == "bg") null else "bg" }) { push(draft.copy(bg = it)) }
    RoleRow("Карточки", palette.card, draft.surface != null, fixed[ContrastFix.Role.CARD], editing == "sf", { editing = if (editing == "sf") null else "sf" }) { push(draft.copy(surface = it)) }
    RoleRow("Текст", palette.text, draft.text != null, fixed[ContrastFix.Role.TEXT], editing == "tx", { editing = if (editing == "tx") null else "tx" },
        ratio = ContrastFix.ratio(ThemeBuild.rgb(palette.text), ContrastFix.over(ThemeBuild.argb(palette.card), ThemeBuild.rgb(palette.bg))), need = ContrastFix.TEXT) { push(draft.copy(text = it)) }
    RoleRow("Подписи", palette.sub, draft.sub != null, fixed[ContrastFix.Role.SUB], editing == "sb", { editing = if (editing == "sb") null else "sb" },
        ratio = ContrastFix.ratio(ThemeBuild.rgb(palette.sub), ContrastFix.over(ThemeBuild.argb(palette.card), ThemeBuild.rgb(palette.bg))), need = ContrastFix.READ) { push(draft.copy(sub = it)) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(Ui.rS)).tapClickable { more = !more }.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T("Ещё цвета: рамки, полоса меню, пики", 18.sp, C.Text, modifier = Modifier.weight(1f))
        Icon(if (more) Lucide.ChevronDown else Lucide.ChevronRight, null, tint = C.Sub, modifier = Modifier.size(22.dp))
    }
    if (more) {
        RoleRow("Рамки", palette.border, draft.border != null, null, editing == "br", { editing = if (editing == "br") null else "br" }) { push(draft.copy(border = it)) }
        RoleRow("Полоса меню", palette.navBar ?: palette.bg, draft.railColor != null, null, editing == "rc", { editing = if (editing == "rc") null else "rc" }) { push(draft.copy(railColor = it)) }
        RoleRow("Пики и таймеры", palette.highlight ?: C.Violet, draft.highlight != null, null, editing == "hl", { editing = if (editing == "hl") null else "hl" }) { push(draft.copy(highlight = it)) }
    }
    val fixedRoles = fixes.filter { it.role !in setOf(ContrastFix.Role.TEXT, ContrastFix.Role.SUB, ContrastFix.Role.CARD) }
    if (fixedRoles.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Note(Lucide.Info, "Подправлено для чтения: ${fixedRoles.joinToString(", ") { tr(it.role.title).lowercase() }}", C.Sub)
    }
    val warnings = remember(palette) {
        ContrastFix.warnings(ContrastFix.Colours(
            ThemeBuild.rgb(palette.bg), ThemeBuild.argb(palette.card), ThemeBuild.argb(palette.cardHi), ThemeBuild.rgb(palette.sheet),
            ThemeBuild.rgb(palette.text), ThemeBuild.rgb(palette.sub), ThemeBuild.rgb(palette.gray),
            ThemeBuild.rgb(palette.accentFor(C.chosen).main), ThemeBuild.rgb(palette.accentFor(C.chosen).fill), ThemeBuild.rgb(palette.onAccent),
            ThemeBuild.rgb(palette.green), ThemeBuild.rgb(palette.orange), ThemeBuild.rgb(palette.red), ThemeBuild.rgb(palette.blue),
        ))
    }
    warnings.forEach { Spacer(Modifier.height(8.dp)); Note(Lucide.TriangleAlert, it.text, C.Warn) }
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Lucide.Info, null, tint = C.Sub, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        T("Цвета тревог не меняются ни в одной теме:", 16.sp, C.Sub, modifier = Modifier.weight(1f, fill = false))
    }
    Spacer(Modifier.height(6.dp))
    Row(Modifier.padding(start = 30.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(C.Green to "норма", C.Warn to "внимание", C.Red to "опасно").forEach { (c, t) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(c)); Spacer(Modifier.width(6.dp)); T(t, 16.sp, C.Sub)
            }
        }
    }
}

/** A base look in small: its ground, two cards in its card colour and a lit bar in its accent. */
@Composable
private fun BaseSwatch(p: Palette, on: Boolean, modifier: Modifier) {
    val accent = p.accentFor(C.chosen)
    val shape = RoundedCornerShape(Ui.rS + 2.dp)
    Canvas(modifier.clip(shape).themeBackdrop(p, flat = true).border(if (on) 3.dp else 1.dp, if (on) C.Violet else Ui.hair(true), shape)) {
        val w = size.width
        val h = size.height
        val r = CornerRadius(h * 0.08f)
        for (x in listOf(0.1f, 0.53f)) {
            drawRoundRect(p.card.copy(alpha = maxOf(p.card.alpha, 0.85f)), Offset(w * x, h * 0.2f), Size(w * 0.37f, h * 0.6f), r)
            drawRoundRect(p.ink, Offset(w * (x + 0.06f), h * 0.32f), Size(w * 0.18f, h * 0.12f), CornerRadius(h * 0.03f))
            drawRoundRect(accent.main, Offset(w * (x + 0.06f), h * 0.6f), Size(w * 0.25f, h * 0.06f), CornerRadius(h * 0.03f))
        }
    }
}

/** A colour to pick: a disc; the picked one with a ring of the text colour round it, a gap between. */
@Composable
private fun Dot(brush: Brush, name: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(52.dp).clip(CircleShape).then(if (on) Modifier.border(3.dp, C.Text, CircleShape) else Modifier)
            .semantics { contentDescription = tr(name) }
            .tapClickable(onClick = onClick).padding(if (on) 7.dp else 4.dp).clip(CircleShape).background(brush),
    ) {}
}

/**
 * One colour of the theme: its swatch, its value, and how it reads. [own]: set by the driver (else «авто», from the base).
 * [fix]: what the fixer did to it; the row then says how it read and offers to take the fixed shade for good.
 */
@Composable
private fun RoleRow(
    title: String, shown: Color, own: Boolean, fix: ContrastFix.Fix?, open: Boolean, onToggle: () -> Unit,
    ratio: Float? = null, need: Float = 0f, onPick: (Int?) -> Unit,
) {
    val warn = fix != null
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(Ui.rS))
            .background(if (warn) C.Warn.copy(alpha = 0.10f) else Color.Transparent)
            .tapClickable(onClick = onToggle).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(Ui.rS)).background(if (warn) ThemeBuild.color(fix!!.from) else shown).border(1.dp, Ui.hair(true), RoundedCornerShape(Ui.rS)))
        Spacer(Modifier.width(14.dp))
        T(title, 18.sp, C.Text, modifier = Modifier.width(132.dp), maxLines = 1)
        T(if (warn) "#%06X".format(fix!!.from and 0xFFFFFF) else hex(shown), 16.sp, C.Sub, modifier = Modifier.weight(1f), maxLines = 1)
        when {
            warn -> {
                Icon(Lucide.TriangleAlert, null, tint = C.Warn, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                T("%.1f : 1".format(fix!!.before), 16.sp, C.Warn, maxLines = 1)
                Spacer(Modifier.width(10.dp))
                PageButton("Исправить", null, ButtonKind.TONAL) { onPick(fix.to and 0xFFFFFF) }
            }
            // the tick only where it reads: [need] is the rule for this colour on a card
            ratio != null -> if (ratio >= need - 0.005f) T("✓ %.1f : 1".format(ratio), 16.sp, C.Green, maxLines = 1)
                else T("⚠ %.1f : 1".format(ratio), 16.sp, C.Warn, maxLines = 1)
            !own -> T("✓ авто", 16.sp, C.Sub, maxLines = 1)
            else -> SmallAction("Как в теме", null) { onPick(null) }
        }
    }
    if (open) {
        ColourPicker(if (warn) fix!!.from else ThemeBuild.rgb(shown)) { onPick(it and 0xFFFFFF); onToggle() }
        if (own) { Spacer(Modifier.height(6.dp)); SmallAction("Вернуть цвет темы", null) { onPick(null); onToggle() } }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Note(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, tint: Color) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Ui.rS)).background(tint.copy(alpha = 0.10f)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        T(text, 16.sp, C.Text)
    }
}

// ---------------------------------------------------------------- Карточки

/** Which screens a look change goes to: all three, or the one picked. */
private val SCOPES = listOf(LOOK_BOARDS to "Все экраны") + LOOK_BOARDS.map { listOf(it) to boardTitle(it) }

@Composable
private fun ScopeRow(scope: Int, onScope: (Int) -> Unit) {
    ChipRow(SCOPES.indices.map { it to SCOPES[it].second }, scope, onScope)
}

private fun ThemeSpec.withLooks(boards: List<String>, change: (BoardLook) -> BoardLook): ThemeSpec =
    copy(looks = looks + boards.associateWith { change(looks[it] ?: BoardLook()) })

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CardsTab(draft: ThemeSpec, push: (ThemeSpec) -> Unit) {
    var scope by remember { mutableStateOf(0) }
    ScopeRow(scope) { scope = it }
    val boards = SCOPES[scope].first
    val look = draft.looks[boards.first()] ?: BoardLook()
    Section("Стиль карточек")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TileStyle.entries.forEach { s ->
            Choice(s.title, boards.all { draft.looks[it]?.tile == s }, 128.dp, { push(draft.withLooks(boards) { it.copy(tile = s) }) }) {
                LookSwatch(s, Modifier.fillMaxSize())
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    T(look.tile.about, 16.sp, C.Sub)
    if (look.tile != TileStyle.CLASSIC) {
        Spacer(Modifier.height(6.dp))
        SwitchRow("Мин, среднее и макс за поездку", "Под числом, где карточке хватает места", look.stats) { on -> push(draft.withLooks(boards) { it.copy(stats = on) }) }
    }

    Section("Форма")
    T("Скругление углов", 17.sp, C.Sub)
    Spacer(Modifier.height(8.dp))
    ChipRow(listOf(-1 to "Как в теме", 0 to "Острые", 8 to "8", 14 to "14", 20 to "20", 28 to "28"), draft.corner) { push(draft.copy(corner = it)) }
    Spacer(Modifier.height(12.dp))
    T("Рамки карточек", 17.sp, C.Sub)
    Spacer(Modifier.height(8.dp))
    ChipRow(ThemeSpec.Borders.entries.map { it to when (it) {
        ThemeSpec.Borders.BASE -> "Как в теме"; ThemeSpec.Borders.NONE -> "Без рамок"
        ThemeSpec.Borders.HAIRLINE -> "Тонкие"; ThemeSpec.Borders.ACCENT -> "Цветные"
    } }, draft.borders) { push(draft.copy(borders = it)) }
    Spacer(Modifier.height(6.dp))
    val base = Palette.byId(draft.base)
    SwitchRow("Гоночный стиль", "Скошенные углы и наклонный шрифт, как в «Ночной гонке»", draft.chamfer ?: base.race) { push(draft.copy(chamfer = it)) }
    if (C.flat) SettingHint("Свечение на этой магнитоле выключено: бережём слабый процессор")
    else SwitchRow("Свечение выбранного", "Мягкий свет за выбранным пунктом и кнопкой", when (draft.glow) { 1 -> true; 0 -> false; else -> base.activeGlow != null }) {
        push(draft.copy(glow = if (it) 1 else 0))
    }
}

// ---------------------------------------------------------------- Меню

@Composable
internal fun MenuTab(draft: ThemeSpec, push: (ThemeSpec) -> Unit) {
    val pos by Repo.navPosition.collectAsState()
    T("Где меню", 18.sp, C.Text, FontWeight.SemiBold)
    SettingHint("Настройка этой магнитолы: с темой другу не уходит")
    Spacer(Modifier.height(8.dp))
    ChipRow(listOf("left" to "Слева", "right" to "Справа (правый руль)", "top" to "Сверху", "bottom" to "Снизу"), pos) { Repo.settings.navPosition = it }
    Section("Пункты меню")
    SwitchRow("Подписи под иконками", "Без подписей меню узкое, экранам достаётся больше места", draft.rail.labels) { push(draft.copy(rail = draft.rail.copy(labels = it))) }
    Spacer(Modifier.height(8.dp))
    T("Выбранный пункт", 17.sp, C.Sub)
    Spacer(Modifier.height(8.dp))
    ChipRow(ThemeSpec.RailStyle.entries.map { it to when (it) {
        ThemeSpec.RailStyle.BASE -> "Как в теме"; ThemeSpec.RailStyle.PILL -> "Плашка за иконкой"
        ThemeSpec.RailStyle.PLATES -> "Плашки у всех"; ThemeSpec.RailStyle.FRAME -> "Рамка"
    } }, draft.rail.style) { push(draft.copy(rail = draft.rail.copy(style = it))) }
    Spacer(Modifier.height(12.dp))
    T("Ширина меню", 17.sp, C.Sub)
    Spacer(Modifier.height(8.dp))
    ChipRow(ThemeSpec.RailWidth.entries.map { it to when (it) {
        ThemeSpec.RailWidth.COMPACT -> "Компактная"; ThemeSpec.RailWidth.BASE -> "Обычная"; ThemeSpec.RailWidth.WIDE -> "Широкая"
    } }.sortedBy { it.first.scale }, draft.rail.width) { push(draft.copy(rail = draft.rail.copy(width = it))) }
    Section("Шапка")
    SwitchRow("Скрыть на экранах с приборами", "Главная, Мой экран и Динамика получают её высоту; часы и связь переходят в верх меню",
        draft.header.hidden) { push(draft.copy(header = draft.header.copy(hidden = it))) }
    if (draft.header.hidden && pos != "left" && pos != "right") SettingHint("С меню сверху или снизу шапка остаётся: часам негде встать")
    SwitchRow("Вторая строка под названием", "Двигатель и коробка под именем машины", !draft.header.compact) { push(draft.copy(header = draft.header.copy(compact = !it))) }
    SwitchRow("Показания в шапке", "Напряжение, температура и выбранные значения; нижняя панель показывает их тоже", draft.header.values) {
        push(draft.copy(header = draft.header.copy(values = it)))
    }
}

// ---------------------------------------------------------------- Фон

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BackgroundTab(draft: ThemeSpec, push: (ThemeSpec) -> Unit, replace: (ThemeSpec) -> Unit, pictureFor: (List<String>) -> Unit) {
    var scope by remember { mutableStateOf(0) }
    ScopeRow(scope) { scope = it }
    val boards = SCOPES[scope].first
    val look = draft.looks[boards.first()] ?: BoardLook()
    val pick = LocalPickGaugeImage.current
    val busy by Wallpapers.busy.collectAsState()
    val ctx = LocalContext.current
    val scopeCo = rememberCoroutineScope()
    Section("Фон экранов с приборами")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Choice("Тема", boards.all { draft.looks[it]?.hasBg != true }, 128.dp, { push(draft.withLooks(boards) { it.copy(bg = "") }) }) {
            Box(Modifier.fillMaxSize().themeBackdrop(C.palette, true), contentAlignment = Alignment.Center) {
                Icon(Lucide.ImageOff, null, tint = C.Sub, modifier = Modifier.size(22.dp))
            }
        }
        BuiltInBg.entries.forEach { b ->
            Choice(b.title, boards.all { draft.looks[it]?.builtIn == b }, 128.dp, { push(draft.withLooks(boards) { it.copy(bg = BoardLook.BUILT_IN + b.id) }) }) {
                Canvas(Modifier.fillMaxSize()) { drawBuiltInBg(b) }
            }
        }
        Choice(if (busy != null) "Читаю…" else "Своя картинка", look.file != null, 128.dp, {
            pictureFor(boards)
            pick("bg:" + boards.first())
        }) {
            val f = look.file
            if (f != null) PictureThumb(f, Modifier.fillMaxSize())
            else Box(Modifier.fillMaxSize().background(C.CardHi), contentAlignment = Alignment.Center) {
                Icon(Lucide.ImagePlus, null, tint = C.Violet, modifier = Modifier.size(26.dp))
            }
        }
    }
    if (look.hasBg) {
        Section("Как показывать")
        if (look.file != null) {
            ChipRow(listOf(true to "Заполнить экран", false to "Целиком"), look.fill) { v -> push(draft.withLooks(boards) { it.copy(fill = v) }) }
            Spacer(Modifier.height(10.dp))
        }
        EditorSlider("Затемнение", look.dim, 0..BoardLook.DIM_MAX) { v, first ->
            draft.withLooks(boards) { it.copy(dim = v) }.let { if (first) push(it) else replace(it) }
        }
        EditorSlider("Плотность карточек", look.opacity, BoardLook.OPACITY_MIN..100) { v, first ->
            draft.withLooks(boards) { it.copy(opacity = v) }.let { if (first) push(it) else replace(it) }
        }
        if (C.flat) SettingHint("Размытие на этой магнитоле выключено: бережём слабый процессор")
        else {
            T("Размытие", 17.sp, C.Sub)
            Spacer(Modifier.height(8.dp))
            ChipRow(listOf(0 to "Нет", 30 to "Слабое", 60 to "Среднее", 100 to "Сильное"), look.blur) { v -> push(draft.withLooks(boards) { it.copy(blur = v) }) }
        }
        val file = look.file
        if (file != null) {
            Spacer(Modifier.height(14.dp))
            PageButton("Подобрать акцент по картинке", Lucide.Sparkles, ButtonKind.TONAL) {
                scopeCo.launch {
                    val rgb = withContext(Dispatchers.IO) { pictureAccent(ctx, file) }
                    if (rgb != null) push(draft.copy(accent = rgb))
                }
            }
        }
        val warn = ContrastFix.warnings(ContrastFix.Colours(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), pictureBehind = true, dim = look.dim, cardOpacity = look.opacity)
            .filter { it == ContrastFix.Warn.PICTURE_UNDER_TEXT }
        warn.forEach { Spacer(Modifier.height(10.dp)); Note(Lucide.TriangleAlert, it.text, C.Warn) }
    }
}

/** The picture's suggested accent, from a small copy of it. */
private fun pictureAccent(ctx: android.content.Context, file: String): Int? {
    return runCatching {
        val f = java.io.File(Wallpapers.dir(ctx), file)
        val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 16 }
        val b = android.graphics.BitmapFactory.decodeFile(f.absolutePath, o) ?: return null
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        b.recycle()
        PictureAccent.of(px)
    }.getOrNull()
}

// ---------------------------------------------------------------- Текст

@Composable
internal fun TextTab(draft: ThemeSpec, push: (ThemeSpec) -> Unit) {
    T("Толщина", 18.sp, C.Text, FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
    ChipRow(listOf(-1 to "Тоньше", 0 to "Как в теме", 1 to "Жирнее"), draft.weight) { push(draft.copy(weight = it)) }
    Section("Заголовки панелей")
    ChipRow(listOf(null to "Как в теме", false to "Обычные", true to "ПРОПИСНЫЕ"), draft.caps) { push(draft.copy(caps = it)) }
    Section("Шрифт")
    val fonts = listOf("" to ("Как в теме" to Palette.byId(draft.base).font), "sys" to ("Системный" to null),
        "condensed" to ("Узкий" to ThemeFonts.condensed), "exo" to ("Exo 2" to ThemeFonts.exo), "jura" to ("Jura" to ThemeFonts.jura))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        fonts.forEach { (id, v) ->
            val (name, family) = v
            val on = draft.font == id
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(Ui.rS))
                    .background(if (on) C.activeFill(C.Purple.copy(alpha = 0.28f)) else C.Card)
                    .border(if (on) 2.dp else 1.dp, if (on) C.activeEdge(C.Purple) else Ui.hair(), RoundedCornerShape(Ui.rS))
                    .tapClickable { push(draft.copy(font = id)) }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.Text(
                    tr(name), modifier = Modifier.weight(1f), maxLines = 1,
                    style = androidx.compose.ui.text.TextStyle(fontFamily = family, fontSize = 20.sp, color = if (on) C.Text else C.Sub),
                )
                androidx.compose.material3.Text(
                    "88,8  14:05", maxLines = 1,
                    style = androidx.compose.ui.text.TextStyle(fontFamily = family, fontSize = 22.sp, color = C.Text, fontFeatureSettings = "tnum"),
                )
            }
        }
    }
    Section("Размер текста")
    SettingHint("Настройка этой магнитолы: кнопки и приборы остаются как есть")
    Spacer(Modifier.height(8.dp))
    val pct by Repo.textScale.collectAsState()
    ChipRow(listOf(80, 90, 100, 110, 125, 150).map { it to "$it%" }, pct) { Repo.settings.textScale = it }
}

// ---------------------------------------------------------------- the pieces

/** A row of chips, one of them picked. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <V> ChipRow(items: List<Pair<V, String>>, selected: V, onPick: (V) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (v, t) -> Chip(t, v == selected, { onPick(v) }) }
    }
}

/** A choice with a small picture over its name; picked = the accent outline. */
@Composable
private fun Choice(title: String, on: Boolean, width: Dp, onClick: () -> Unit, picture: @Composable () -> Unit) {
    val shape = RoundedCornerShape(Ui.rM)
    Column(
        Modifier.width(width).clip(shape).background(if (on) C.activeFill(C.Purple.copy(alpha = 0.22f)) else C.Card)
            .border(if (on) 2.dp else 1.dp, if (on) C.activeEdge(C.Purple) else Ui.hair(), shape)
            .tapClickable(onClick = onClick).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(Ui.rS))) { picture() }
        Spacer(Modifier.height(6.dp))
        FitText(title, 16.sp, Modifier.fillMaxWidth(), if (on) C.Text else C.Sub, FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

/** A slider in whole steps; [onChange] says whether a value is the first of a drag: one drag, one step of undo. */
@Composable
private fun EditorSlider(title: String, value: Int, range: IntRange, onChange: (Int, Boolean) -> Unit) {
    var dragging by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        T(title, 17.sp, C.Text, modifier = Modifier.weight(1f))
        T("$value %", 17.sp, C.Violet, FontWeight.SemiBold)
    }
    androidx.compose.material3.Slider(
        value.toFloat(), { val n = it.toInt(); if (n != value) { onChange(n, !dragging); dragging = true } },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        onValueChangeFinished = { dragging = false },
        colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = C.Violet, activeTrackColor = C.Purple, inactiveTrackColor = C.Border),
    )
}
