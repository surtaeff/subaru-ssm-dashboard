package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.Eye
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Pencil
import com.composables.icons.lucide.Redo2
import com.composables.icons.lucide.RotateCcw
import com.composables.icons.lucide.Share2
import com.composables.icons.lucide.Undo2
import com.composables.icons.lucide.X
import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.BoardLooks
import kg.forester.sg.data.ContrastFix
import kg.forester.sg.data.EditHistory
import kg.forester.sg.data.LOOK_BOARDS
import kg.forester.sg.data.Repo
import kg.forester.sg.data.tr
import kg.forester.sg.data.ThemeDraft
import kg.forester.sg.data.ThemeDrafts
import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.data.ThemeStore
import kotlinx.coroutines.launch

/**
 * «Конструктор темы» (specs/design-v2.md B3): a page over the whole app. On the left the app itself, laid out as on this
 * screen and scaled down, with live data, in the draft; on the right what can be changed, in five tabs. Everything shows at
 * once; nothing is kept until «Сохранить». Undo and redo, «Сбросить» back to the base, a press on the preview shows the look
 * as it was. Editing is for a parked car: moving, the controls rest and the preview stays.
 */
object ThemeEditor {
    /**
     * What is being edited: the theme as it started, and what was on before (put back on leaving without saving). [draft]
     * and [name]: where the editing is, other than [start] when it goes on from a [ThemeDraft].
     */
    class Session(
        val start: ThemeSpec, val isNew: Boolean, val before: String, val beforeLooks: Map<String, BoardLook>,
        val draft: ThemeSpec = start, val name: String = draft.name,
    ) {
        fun draftOf(spec: ThemeSpec, typed: String, now: Long): ThemeDraft = ThemeDraft(spec, typed, isNew, start, before, beforeLooks, now)
    }

    var session by mutableStateOf<Session?>(null)
        private set

    /** The screen shown in the preview, kept between openings. */
    var previewScreen by mutableStateOf("Home")

    /** The tab on the right, kept between openings. */
    var tab by mutableStateOf(0)

    /** A theme asked to open while an unsaved one waits ([ThemeDrafts]): the driver says which ([ThemeOpenAsk]). */
    class Pending(val spec: ThemeSpec, val isNew: Boolean)

    var pending by mutableStateOf<Pending?>(null)
        private set

    /**
     * Opens the editor on [spec]; [isNew] for a theme not saved yet. The screens' looks it has none for are taken as they
     * are now. With an unsaved theme waiting nothing is let go unasked: false, and [pending] holds [spec] until the driver
     * goes on with the unsaved one ([keepDraft]), lets it go for this one ([discardDraft]) or neither ([cancelOpen]).
     */
    fun open(spec: ThemeSpec, isNew: Boolean): Boolean {
        if (ThemeDrafts.get() != null) { pending = Pending(spec, isNew); return false }
        openNow(spec, isNew)
        return true
    }

    /** The unsaved theme goes on; the one asked for is left. */
    fun keepDraft() {
        pending = null
        ThemeDrafts.get()?.let(::resume)
    }

    /** The unsaved theme let go (what it left on the screens first), the one asked for opened. */
    fun discardDraft() {
        val p = pending ?: return
        pending = null
        ThemeDrafts.discard()
        openNow(p.spec, p.isNew)
    }

    /** Neither: the unsaved theme waits as it was. */
    fun cancelOpen() { pending = null }

    private fun openNow(spec: ThemeSpec, isNew: Boolean) {
        val now = LOOK_BOARDS.associateWith { BoardLooks.get(it) }
        val start = spec.copy(looks = LOOK_BOARDS.associateWith { spec.looks[it] ?: now.getValue(it) })
        session = Session(start, isNew, Repo.settings.uiTheme, now)
    }

    /** The editor from elsewhere: on the own theme that is on, or a new theme from the look that is on. */
    fun openForCurrent() {
        val p = C.palette
        val own = ThemeStore.get(p.id)
        if (own != null) open(own, isNew = false) else open(ThemeBuild.startFrom(p, tr("Моя тема")), isNew = true)
    }

    /**
     * Goes on with [d], the draft a closed app left: what is on now counts as «before» (the driver may have picked another
     * look since), with the screens that still show the draft's looks as they were before it.
     */
    fun resume(d: ThemeDraft) {
        val now = LOOK_BOARDS.associateWith { BoardLooks.get(it) }
        session = Session(d.start, d.isNew, Repo.settings.uiTheme, now + d.looksToRestore(now), d.spec, d.name)
    }

    /** Leaves without saving: the look and the screens' looks as they were. */
    fun cancel() {
        val s = session ?: return
        s.beforeLooks.forEach { (b, l) -> BoardLooks.set(b, l) }
        C.applyPalette(s.before)
        ThemeDrafts.clear()
        session = null
    }

    /**
     * Saves and puts [t] on, as it was saved (a new id where its own was taken); null when there is no room for another theme. A new one never goes over another: an id
     * already taken (an import of a theme saved here before) gets a fresh one.
     */
    fun save(t: ThemeSpec): ThemeSpec? {
        val named = t.copy(name = ThemeSpec.cleanName(t.name))
        val saved = if (session?.isNew != false) ThemeStore.saveNew(named) ?: return null
            else named.takeIf { ThemeStore.save(it) } ?: return null
        // with «Днём и ночью» on it becomes the theme of the phase that is on (a light one at night: the day's), or the
        // switch would put the pair's back within seconds
        if (!chooseTheme(saved.id, isDark(ThemeBuild.build(saved))) { ThemeStore.apply(saved) }) {
            // a light one saved at night went to the day: the screens and the look the night has, not the editor's draft
            // (the switch only puts a theme on when another is on, and the setting never changed)
            session?.beforeLooks?.forEach { (b, l) -> BoardLooks.set(b, l) }
            putOn(kg.forester.sg.data.DayNightPrefs.get().night)
            C.applyPalette(Repo.settings.uiTheme)
        }
        ThemeDrafts.clear()
        session = null
        return saved
    }

    /** The draft is written this long after the last change: a slider's drag is one write. */
    const val DRAFT_WRITE_MS = 400L

    /** Above this the car is moving: the controls rest. */
    const val MOVING_KMH = 5
}

/** The screens the preview can show: the three with looks, and Настройки for lists, switches and dialogs. */
private val PREVIEW_SCREENS = listOf("Home" to "Главная", "Mine" to "Мой экран", "Drive" to "Динамика", "Settings" to "Настройки")

private val TABS = listOf("Цвета", "Карточки", "Меню", "Фон", "Текст")

/** The editor in place of the app's screens; [preview] draws the app as it is laid out, with a screen's name. */
@Composable
fun ThemeEditorPage(wide: Boolean, preview: @Composable (String) -> Unit) {
    val session = ThemeEditor.session ?: return
    val history = remember(session) { EditHistory(session.draft) }
    var draft by remember(session) { mutableStateOf(session.draft) }
    // the name is typed, not tried: it stays out of undo
    var name by remember(session) { mutableStateOf(session.name) }
    fun push(t: ThemeSpec) { history.push(t); draft = history.current }
    fun replace(t: ThemeSpec) { history.replace(t); draft = t }
    fun named() = draft.copy(name = ThemeSpec.cleanName(name))

    val fixes = remember(draft) { ArrayList<ContrastFix.Fix>() }
    val palette = remember(draft) { fixes.clear(); ThemeBuild.build(draft, fixes) }
    var comparing by remember { mutableStateOf(false) }
    val before = remember(session) { ThemeBuild.palette(session.before) }
    // the draft is the look of everything while the editor is open, the editor's own panels included
    LaunchedEffect(palette, comparing) { C.applyPalette(if (comparing) before else palette) }
    // the screens' looks apart: a card style or a background changes no colour, so the palette alone would miss it
    LaunchedEffect(draft.looks, comparing) {
        val looks = if (comparing) session.beforeLooks else draft.looks
        looks.forEach { (b, l) -> if (BoardLooks.get(b) != l) BoardLooks.set(b, l, persist = false) }
    }
    // a picture picked in «Фон» lands on its screen by the usual way: taken into the draft from there
    val live by BoardLooks.flow().collectAsState()
    var pictureFor by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(live) {
        if (comparing) return@LaunchedEffect
        val got = LOOK_BOARDS.firstOrNull { b -> live[b]?.file != null && live[b]?.file != draft.looks[b]?.file } ?: return@LaunchedEffect
        val look = live.getValue(got)
        // picked for all the screens at once: the others take the same picture
        val boards = (pictureFor.ifEmpty { listOf(got) } + got).distinct()
        push(draft.copy(looks = draft.looks + boards.associateWith { b -> (draft.looks[b] ?: BoardLook()).copy(bg = look.bg, fill = look.fill) }))
    }

    // the samples are read apart from the page: one recomposes nothing here unless the car starts or stops
    val sample = Repo.live.collectAsState()
    // the demo's drive is made up: the car stands
    val demo by Repo.demoOn.collectAsState()
    val moving by remember { derivedStateOf { !demo && (sample.value.speedKmh ?: 0) > ThemeEditor.MOVING_KMH } }
    var confirmLeave by remember { mutableStateOf(false) }
    var share by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val dirty = draft != session.start || name != session.start.name || session.isNew
    // kept while it has changes, for a start after the app was closed under it; the session gone (saved, left), nothing
    LaunchedEffect(draft, name) {
        kotlinx.coroutines.delay(ThemeEditor.DRAFT_WRITE_MS)
        if (ThemeEditor.session !== session) return@LaunchedEffect
        if (draft != session.start || name != session.start.name) ThemeDrafts.write(session.draftOf(draft, name, System.currentTimeMillis()))
        else ThemeDrafts.clear()
    }
    androidx.activity.compose.BackHandler { if (dirty) confirmLeave = true else ThemeEditor.cancel() }

    Parked {
        Column(Modifier.fillMaxSize().background(C.Bg)) {
            EditorBar(
                moving,
                name, { name = it.take(ThemeSpec.NAME_MAX) },
                history.canUndo, { history.undo(); draft = history.current },
                history.canRedo, { history.redo(); draft = history.current },
                onReset = { push(ThemeSpec(draft.id, draft.name, draft.base, looks = session.start.looks)) },
                onShare = { share = true },
                onSave = {
                    // the preview read first, as the theme's picture in the sheet (ThemeThumbs): the page goes with the save
                    if (!saving) {
                        saving = true
                        scope.launch {
                            val shot = PreviewGrab.shot()
                            val saved = ThemeEditor.save(named())
                            if (saved == null) { full = true; saving = false }
                            else if (shot != null) kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { ThemeThumbs.store(saved.id, shot) }
                        }
                    }
                },
                onClose = { if (dirty) confirmLeave = true else ThemeEditor.cancel() },
            )
            Row(Modifier.weight(1f).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // the preview as wide as its half, as tall as the screen's proportion; it, the switcher and the hint together, centred
                if (wide) Column(Modifier.weight(0.55f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                    PreviewFrame(ThemeEditor.previewScreen, Modifier.weight(1f, fill = false).fillMaxWidth().aspectRatio(screenRatio()), { comparing = it },
                        snapshot = Triple(palette, draft.looks, comparing), preview = preview)
                    Spacer(Modifier.height(12.dp))
                    Segmented(PREVIEW_SCREENS.map { it.second }, PREVIEW_SCREENS.indexOfFirst { it.first == ThemeEditor.previewScreen }) {
                        ThemeEditor.previewScreen = PREVIEW_SCREENS[it].first
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(C.Green))
                        Spacer(Modifier.width(8.dp))
                        T(if (C.flat) "Снимок, обновляется после изменения" else if (Repo.demoOn.collectAsState().value) "Демо-данные" else "Живые данные", 15.sp, maxLines = 1)
                        Spacer(Modifier.width(12.dp))
                        Icon(Lucide.Eye, null, tint = C.Sub, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        T("Удерживайте превью — покажу, как было", 15.sp, C.Sub, maxLines = 1)
                    }
                }
                Box(Modifier.weight(if (wide) 0.45f else 1f).fillMaxHeight().clip(RoundedCornerShape(Ui.rL)).background(C.Sheet)
                    .border(1.dp, Ui.hair(onSheet = true), RoundedCornerShape(Ui.rL))) {
                    EditorPanel(draft, palette, fixes, ::push, ::replace, { pictureFor = it })
                    if (moving) Box(Modifier.matchParentSize().background(C.Veil).pointerInput(Unit) {
                        awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() }
                    }, contentAlignment = Alignment.Center) {
                        T("Редактор доступен на стоянке", 20.sp, C.Text, FontWeight.SemiBold)
                    }
                }
            }
        }
    }
    if (confirmLeave) ConfirmDialog(
        "Выйти без сохранения?", "Изменения темы пропадут, вернётся прежний вид", "Выйти",
        onConfirm = { ThemeEditor.cancel() }, onDismiss = { confirmLeave = false },
    )
    if (full) ConfirmDialog(
        "Мест для тем нет", "Сохранено уже ${ThemeStore.MAX_OWN} тем. Удалите ненужную в окне «Тема и цвет»", "Понятно",
        onConfirm = {}, onDismiss = { full = false }, danger = false,
    )
    if (share) ThemeShareDialog(named()) { share = false }
}

/** The page's top bar: close, the name, undo and redo, reset, share, save; [moving], only the close works. */
@Composable
private fun EditorBar(
    moving: Boolean,
    name: String, onName: (String) -> Unit,
    canUndo: Boolean, onUndo: () -> Unit, canRedo: Boolean, onRedo: () -> Unit,
    onReset: () -> Unit, onShare: () -> Unit, onSave: () -> Unit, onClose: () -> Unit,
) {
    val car = LocalCar.current
    Row(Modifier.fillMaxWidth().height(Ui.pageBar).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTap(Lucide.X, "Закрыть", onClose, tint = C.Text, iconSize = 26.dp)
        Spacer(Modifier.width(4.dp))
        T("Тема", Ui.title(car), weight = FontWeight.SemiBold, maxLines = 1)
        Spacer(Modifier.width(16.dp))
        Row(
            Modifier.widthIn(min = 200.dp, max = 320.dp).heightIn(min = 52.dp).clip(RoundedCornerShape(Ui.rS)).background(C.CardHi)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                name, onName, singleLine = true, enabled = !moving,
                textStyle = TextStyle(color = C.Text, fontSize = Ui.body(car)),
                cursorBrush = SolidColor(C.Violet),
                modifier = Modifier.weight(1f, fill = false).widthIn(min = 120.dp),
            )
            Spacer(Modifier.width(8.dp))
            Icon(Lucide.Pencil, null, tint = C.Sub, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.weight(1f))
        IconTap(Lucide.Undo2, "Отменить", onUndo, tint = C.Text, enabled = canUndo && !moving)
        IconTap(Lucide.Redo2, "Вернуть", onRedo, tint = C.Text, enabled = canRedo && !moving)
        Spacer(Modifier.width(4.dp))
        PageButton("Сбросить", Lucide.RotateCcw, ButtonKind.GHOST, enabled = !moving, onClick = onReset)
        Spacer(Modifier.width(8.dp))
        PageButton("Поделиться", Lucide.Share2, ButtonKind.TONAL, enabled = !moving, onClick = onShare)
        Spacer(Modifier.width(8.dp))
        PageButton("Сохранить", Lucide.Check, ButtonKind.FILLED, enabled = !moving, onClick = onSave)
    }
}

enum class ButtonKind { FILLED, TONAL, GHOST }

/**
 * The buttons of the calm pages: one filled per surface (the accent's fill, with its text on it), tonal for the second
 * choice, ghost for the third. 56 dp tall at least, the tap token where it is larger.
 */
@Composable
fun PageButton(text: String, icon: ImageVector?, kind: ButtonKind, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Ui.rS)
    val fg = when {
        !enabled -> C.Gray
        kind == ButtonKind.FILLED -> onFill()
        else -> C.Text
    }
    Row(
        modifier.heightIn(min = maxOf(56.dp, LocalMinTap.current)).clip(shape)
            .then(when (kind) {
                ButtonKind.FILLED -> if (enabled) Modifier.background(C.AccentFill) else Modifier.background(C.CardHi)
                ButtonKind.TONAL -> Modifier.background(C.CardHi)
                ButtonKind.GHOST -> Modifier
            })
            .tapClickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
        }
        T(text, 18.sp, fg, FontWeight.Medium, maxLines = 1)
    }
}

/** The words on [C.AccentFill]: the theme's own colour for them where it reads (4.5:1), else white or near-black. */
private fun onFill(): Color {
    val fill = ThemeBuild.rgb(C.palette.accentFill?.last() ?: C.theme.fill)
    val own = ThemeBuild.rgb(C.OnAccent)
    if (ContrastFix.ratio(own, fill) >= ContrastFix.READ) return C.OnAccent
    return if (ContrastFix.ratio(0xFFFFFF, fill) >= ContrastFix.ratio(0x111111, fill)) Color.White else Color(0xFF111111)
}

/**
 * A row of choices as one control, the chosen one raised in the surface's tone: for a few that exclude each other and
 * are all seen at once (screens, tabs).
 */
@Composable
fun Segmented(items: List<String>, selected: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    val shape = RoundedCornerShape(Ui.rM)
    Row(modifier.clip(shape).background(C.Card).border(1.dp, Ui.hair(), shape).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEachIndexed { i, t ->
            val on = i == selected
            Box(
                Modifier.weight(1f).heightIn(min = maxOf(52.dp, LocalMinTap.current - 8.dp)).clip(RoundedCornerShape(Ui.rS + 2.dp))
                    .background(if (on) C.CardHi else Color.Transparent)
                    .tapClickable { onPick(i) }.padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                FitText(t, 17.sp, color = if (on) C.Text else C.Sub, weight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

/**
 * The app as on this screen, scaled into the frame: the same layout in a smaller density, so every size keeps its
 * proportion. No tap reaches it; a press shows the look as it was ([onCompare]) until the finger lets go.
 */
@Composable
private fun PreviewFrame(screen: String, modifier: Modifier, onCompare: (Boolean) -> Unit, snapshot: Any, preview: @Composable (String) -> Unit) {
    val density = LocalDensity.current
    val root = LocalView.current.rootView
    val wDp = (root.width / density.density).coerceAtLeast(900f)
    val hDp = (root.height / density.density).coerceAtLeast(500f)
    // the preview is read from this at a save, as the theme's picture (PreviewGrab)
    val layer = androidx.compose.ui.graphics.rememberGraphicsLayer()
    androidx.compose.runtime.DisposableEffect(layer) {
        PreviewGrab.layer = layer
        onDispose { if (PreviewGrab.layer === layer) PreviewGrab.layer = null }
    }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val s = minOf(maxWidth.value / wDp, maxHeight.value / hDp)
        val shape = RoundedCornerShape(Ui.rM)
        Box(Modifier.size((wDp * s).dp, (hDp * s).dp).clip(shape).border(1.dp, Ui.hair(onSheet = true), shape)) {
            androidx.compose.runtime.CompositionLocalProvider(LocalDensity provides Density(density.density * s, density.fontScale)) {
                // a weak unit (design-v2 B5): a still of the preview, not a second live screen
                if (C.flat) SnapshotBox(snapshot to screen, layer) { preview(screen) }
                else Box(Modifier.fillMaxSize().drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }) { preview(screen) }
            }
            Box(Modifier.matchParentSize().pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    onCompare(true)
                    do {
                        val e = awaitPointerEvent()
                        e.changes.forEach { it.consume() }
                    } while (e.changes.any { it.pressed })
                    onCompare(false)
                }
            })
        }
    }
}

/**
 * The preview as a still (design-v2 B5): composed live while the draft changes, read into a picture [SNAPSHOT_MS] after
 * the last change ([key]) and the live one let go, so a weak unit lays out nothing more for every sample of the car. Where
 * a layer reads back empty (some old Androids, see Thumbs) it stays live, as on the other units.
 */
@Composable
private fun SnapshotBox(key: Any, layer: androidx.compose.ui.graphics.layer.GraphicsLayer, content: @Composable () -> Unit) {
    var shot by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var live by remember { mutableStateOf(true) }
    LaunchedEffect(key) {
        live = true
        kotlinx.coroutines.delay(SNAPSHOT_MS)
        // the cards and charts settle in the first frames, as for the presets' pictures
        repeat(4) { androidx.compose.runtime.withFrameNanos { } }
        val img = runCatching { layer.toImageBitmap() }.getOrNull() ?: return@LaunchedEffect
        val kind = runCatching { Thumbs.blank(img.asAndroidBitmap()) }.getOrDefault(kg.forester.sg.data.ThumbBlank.Kind.PICTURE)
        if (kind != kg.forester.sg.data.ThumbBlank.Kind.CLEAR) { shot = img; live = false }
    }
    val still = shot
    if (live || still == null) Box(Modifier.fillMaxSize().drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }) { content() }
    else androidx.compose.foundation.Image(still, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.FillBounds)
}

/**
 * The editor's preview as a picture, for the theme sheet ([ThemeThumbs]): the home screen, as the built-in themes' were
 * taken; another screen shown is switched to it first and given the still's time to settle.
 */
internal object PreviewGrab {
    var layer: androidx.compose.ui.graphics.layer.GraphicsLayer? = null

    suspend fun shot(): android.graphics.Bitmap? {
        if (ThemeEditor.previewScreen != "Home") {
            ThemeEditor.previewScreen = "Home"
            kotlinx.coroutines.delay(SNAPSHOT_MS + 150)
        }
        repeat(4) { androidx.compose.runtime.withFrameNanos { } }
        val img = runCatching { layer?.toImageBitmap() }.getOrNull() ?: return null
        val bmp = img.asAndroidBitmap()
        val kind = runCatching { Thumbs.blank(bmp) }.getOrDefault(kg.forester.sg.data.ThumbBlank.Kind.PICTURE)
        return bmp.takeIf { kind != kg.forester.sg.data.ThumbBlank.Kind.CLEAR }
    }
}

/** After the last change, the still preview is taken this much later (design-v2 B5). */
private const val SNAPSHOT_MS = 250L

/** The app's width over its height, as it is laid out on this screen. */
@Composable
private fun screenRatio(): Float {
    val root = LocalView.current.rootView
    return if (root.width <= 0 || root.height <= 0) 16f / 9f else (root.width.toFloat() / root.height).coerceIn(1.2f, 3.6f)
}

/** The right half: the tabs and the one shown. */
@Composable
private fun EditorPanel(
    draft: ThemeSpec, palette: Palette, fixes: List<ContrastFix.Fix>,
    push: (ThemeSpec) -> Unit, replace: (ThemeSpec) -> Unit, pictureFor: (List<String>) -> Unit,
) {
    val tab = ThemeEditor.tab
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Segmented(TABS, tab, Modifier.fillMaxWidth()) { ThemeEditor.tab = it }
        Spacer(Modifier.height(14.dp))
        Column(Modifier.weight(1f).fillMaxWidth().cueScroll()) {
            when (tab) {
                0 -> ColoursTab(draft, palette, fixes, push)
                1 -> CardsTab(draft, push)
                2 -> MenuTab(draft, push)
                3 -> BackgroundTab(draft, push, replace, pictureFor)
                else -> TextTab(draft, push)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
