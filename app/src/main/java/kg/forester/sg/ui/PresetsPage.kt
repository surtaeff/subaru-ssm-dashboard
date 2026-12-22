package kg.forester.sg.ui

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.rememberUpdatedState
import com.composables.icons.lucide.ArrowLeftRight
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.ClipboardPaste
import com.composables.icons.lucide.CopyPlus
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.Ellipsis
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Pencil
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.RefreshCw
import com.composables.icons.lucide.Share2
import com.composables.icons.lucide.Sparkles
import com.composables.icons.lucide.Trash2
import com.composables.icons.lucide.TriangleAlert
import com.composables.icons.lucide.Undo2
import com.composables.icons.lucide.X
import com.composables.icons.lucide.Zap
import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.BoardLooks
import kg.forester.sg.data.BoardPreset
import kg.forester.sg.data.BuiltInPresets
import kg.forester.sg.data.G_OFFROAD
import kg.forester.sg.data.G_PANELS
import kg.forester.sg.data.HomeLayout
import kg.forester.sg.data.LOOK_BOARDS
import kg.forester.sg.data.LOOK_EXTRA
import kg.forester.sg.data.PRESET_GROUPS
import kg.forester.sg.data.PresetCodec
import kg.forester.sg.data.PresetLayout
import kg.forester.sg.data.PresetStore
import kg.forester.sg.data.Repo
import kg.forester.sg.data.RepoPresetHost
import kg.forester.sg.data.ThumbInputs
import kg.forester.sg.data.ThumbKey
import kg.forester.sg.data.TileStyle
import kg.forester.sg.data.tr
import com.composables.icons.lucide.Image as PictureIcon

/**
 * The presets page's colours, all from the theme's tokens: one place, so a theme of other surfaces (d2-theme's
 * «Графит») reaches it by itself. The names are the mockup's (s1…s4, line, muted, faint, accent).
 */
internal object PresetTone {
    val bg: Color get() = C.Bg
    val s1: Color get() = C.Card.compositeOver(C.Bg)
    val s2: Color get() = C.Sheet.compositeOver(C.Bg)
    val s3: Color get() = C.CardHi.compositeOver(C.Bg)
    val s4: Color get() = lerp(s3, C.Text, 0.07f)
    val line: Color get() = C.Text.copy(alpha = 0.07f)
    val line2: Color get() = C.Text.copy(alpha = 0.12f)
    val muted: Color get() = C.Sub
    val faint: Color get() = C.Gray
    val accent: Color get() = C.Violet
    val accentFill: Color get() = C.Purple
    val onAccent: Color get() = C.OnAccent
    /** The try-on and «Вернуть» bars: a step above the sheets. */
    val raisedBar: Color get() = lerp(s2, s3, 0.5f)
    /** A badge over a picture: dark whatever the theme, as the pictures are. */
    val badge = Color(0xD10A0C10)
}

/** The kinds of the page's buttons: tonal (s3), filled (the accent), ghost (a line round it). */
internal enum class Btn { TONAL, FILLED, GHOST }

/** A button of the page: 56 dp tall, 20 sp, its icon before the text. */
@Composable
internal fun PresetButton(text: String, icon: ImageVector? = null, modifier: Modifier = Modifier, kind: Btn = Btn.TONAL, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val fg = when (kind) { Btn.FILLED -> PresetTone.onAccent; else -> C.Text }
    Row(
        modifier.heightIn(min = 56.dp).clip(shape)
            .then(when (kind) {
                Btn.TONAL -> Modifier.background(PresetTone.s3)
                Btn.FILLED -> Modifier.background(PresetTone.accentFill)
                Btn.GHOST -> Modifier.border(1.dp, PresetTone.line2, shape)
            })
            .tapClickable(onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(22.dp))
        T(text, 20.sp, fg, FontWeight.Medium, maxLines = 1)
    }
}

private const val CAT_ALL = "*"
private const val CAT_OWN = "own"
private const val CAT_MISFIT = "misfit"

/** The left column's short names for the long groups. */
private fun groupLabel(g: String) = when (g) {
    G_OFFROAD -> "Бездорожье"
    G_PANELS -> "Панели"
    else -> g
}

/** Debug builds: «--es presets myTiles» opens the page over that screen, «--ez thumbsView true» tries the second capturer. */
fun presetsDebug(i: android.content.Intent) {
    i.getStringExtra("presets")?.let { b ->
        Repo.openScreen.value = System.nanoTime() to boardScreen(b)
        presetsAsked.value = b
    }
    if (i.hasExtra("thumbsView")) Thumbs.forceView = i.getBooleanExtra("thumbsView", false)
}

/**
 * «Пресеты», the whole screen: the board switcher on top, the groups on the left, the presets as real pictures of this
 * car's board. A tap tries a preset on («Примерка», on the real screen with the live values); «⋯» or a long press has
 * the rest (apply at once, share, keep a copy, and for an own one rename, update, delete).
 */
@Composable
fun PresetsPage(start: String, onClose: () -> Unit) {
    // a theme imported here opens «Конструктор темы» in place of the app: this window over it goes
    androidx.compose.runtime.LaunchedEffect(ThemeEditor.session) { if (ThemeEditor.session != null) onClose() }
    PageWindow(onClose) {
        // the page's own sizes (24 sp names, 18 sp lines): read parked, nothing is made larger on top of them
        androidx.compose.runtime.CompositionLocalProvider(LocalTextFloor provides null) {
            Box(Modifier.fillMaxSize().background(PresetTone.bg)) {
                // the window reaches into a display cutout (short edges): the page's own controls keep clear of it
                Box(
                    Modifier.fillMaxSize().windowInsetsPadding(
                        androidx.compose.foundation.layout.WindowInsets.displayCutout,
                    ),
                ) { PageBody(start, onClose) }
            }
        }
    }
}

/**
 * A dialog over the whole display, the bars hidden. Compose's dialog sets its window back to its own size whenever it
 * updates (the page came out 1280×640, the app's header and bottom bar showing round it): the window is made whole again
 * on each layout of it, and on Android 11+ it no longer keeps clear of the (hidden) bars.
 */
@Composable
private fun PageWindow(onClose: () -> Unit, content: @Composable () -> Unit) {
    val activity = LocalContext.current
    val bg = PresetTone.bg
    CarDialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = androidx.compose.ui.platform.LocalView.current
        DisposableEffect(view) {
            val w = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
            fun whole() {
                val win = w ?: return
                val lp = win.attributes
                var changed = false
                if (lp.width != android.view.ViewGroup.LayoutParams.MATCH_PARENT || lp.height != android.view.ViewGroup.LayoutParams.MATCH_PARENT) {
                    lp.width = android.view.ViewGroup.LayoutParams.MATCH_PARENT
                    lp.height = android.view.ViewGroup.LayoutParams.MATCH_PARENT
                    changed = true
                }
                if (android.os.Build.VERSION.SDK_INT >= 30 && lp.fitInsetsTypes != 0) { lp.fitInsetsTypes = 0; changed = true }
                if (changed) win.attributes = lp
            }
            w?.let { win ->
                win.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bg.toArgb()))
                win.decorView.setPadding(0, 0, 0, 0)
                win.setDimAmount(0f)
                @Suppress("DEPRECATION")
                win.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN or
                    android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
                if (android.os.Build.VERSION.SDK_INT >= 28) win.attributes = win.attributes.apply {
                    layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                androidx.core.view.WindowCompat.setDecorFitsSystemWindows(win, false)
                androidx.core.view.WindowCompat.getInsetsController(win, view).apply {
                    hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                    systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
            whole()
            val again = android.view.ViewTreeObserver.OnGlobalLayoutListener { whole() }
            view.viewTreeObserver.addOnGlobalLayoutListener(again)
            onDispose {
                view.viewTreeObserver.removeOnGlobalLayoutListener(again)
                // the app's own window hides its bars again
                (activity as? android.app.Activity)?.window?.let { aw ->
                    androidx.core.view.WindowCompat.getInsetsController(aw, aw.decorView).apply {
                        hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                        systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    }
                }
            }
        }
        content()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PageBody(start: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val car = LocalCar.current
    val small = car.small
    val boards = remember { presetBoards().let { if (start in it) it else it + start } }
    var board by remember { mutableStateOf(start) }
    var cat by remember { mutableStateOf(CAT_ALL) }
    var mirror by remember { mutableStateOf(Repo.settings.text("presetMirror") == "1") }
    var ownVersion by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf<BoardPreset?>(null) }
    // a preset's code handed on by the theme's import (openPresetImport): «Импорт» open with it
    var importing by remember { mutableStateOf(presetImportAsked.value != null) }
    var sharing by remember { mutableStateOf<BoardPreset?>(null) }
    var acting by remember { mutableStateOf<Entry?>(null) }
    // whether the engine is the diesel: found off the main thread (the first time reads the ECUs' list), the last answer
    // meanwhile
    val diesel by androidx.compose.runtime.produceState(DieselNow.known) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { kg.forester.sg.ssm.EngineId.detect(ctx).diesel }.getOrNull() == true
        }.also { DieselNow.known = it }
    }
    val facts = remember(small, diesel) { carFactsNow(small, diesel == true) }
    val kit = boardKit(board)
    val saved by Repo.boardFlow(board).collectAsState()
    val builtIn = remember(board, facts, mirror) { BuiltInPresets.of(board).map { entryOf(it, kit.edit, facts, kit.rowWeight, mirror, adapt = true) } }
    val own = remember(board, facts, ownVersion) {
        PresetStore.own(RepoPresetHost).filter { it.board == board }.map { entryOf(it, kit.edit, facts, kit.rowWeight, false, adapt = false) }
    }
    val presetShapes = remember(builtIn) { builtIn.map { it.rawShape }.toSet() }
    val shownNow = remember(board, saved, small) { PresetLayout.shape(kit.edit.board, kit.edit.shown(saved, small)) }
    val looks by BoardLooks.flow().collectAsState()
    val lookNow = (looks[board] ?: BoardLook()).format()
    fun isOn(e: Entry) = e.shownShape == shownNow &&
        e.p.extras[LOOK_EXTRA]?.let { PresetStore.lookFor(it, lookNow) == lookNow } != false
    val canUndo = remember(board, saved, ownVersion) { PresetStore.prev(RepoPresetHost, board) != null }
    val fit = remember(builtIn) { builtIn.filter { !it.misfit }.sortedBy { e -> PRESET_GROUPS.indexOf(e.p.group).let { if (it < 0) 99 else it } } }
    val misfits = remember(builtIn) { builtIn.filter { it.misfit } }
    val groups = remember(fit) { PRESET_GROUPS.mapNotNull { g -> fit.count { it.p.group == g }.takeIf { it > 0 }?.let { g to it } } }
    if (cat != CAT_ALL && cat != CAT_OWN && cat != CAT_MISFIT && groups.none { it.first == cat }) cat = CAT_ALL
    if (cat == CAT_MISFIT && misfits.isEmpty()) cat = CAT_ALL
    val shown = when (cat) {
        CAT_ALL -> fit
        CAT_OWN -> own
        CAT_MISFIT -> misfits
        else -> fit.filter { it.p.group == cat }
    }
    // the clipboard holds a preset (copied from a messenger): offered right away
    val clip = LocalClipboardManager.current
    val clipName = remember {
        runCatching { clip.getText()?.text }.getOrNull()?.takeIf { PresetCodec.PREFIX in it }
            ?.let { (PresetCodec.decode(it) as? PresetCodec.Decoded.Ok)?.raw?.name }
    }
    fun currentPreset(name: String, about: String, id: String) =
        PresetStore.current(RepoPresetHost, board, kit.edit.shown(saved, small), name, about, id)

    fun tryOn(e: Entry) {
        val list = if (e in shown) shown else listOf(e)
        TryOnUi.start(TrySession(board, list, list.indexOf(e).coerceAtLeast(0), presetShapes))
        Repo.openScreen.value = System.nanoTime() to boardScreen(board)
        onClose()
    }

    // the cards of add-ons that are off: «Нужно: …» on the card, and the question before it goes on (AddonPresetGate)
    fun applyNow(e: Entry) = applyWithAddons(addonCards(e)) {
        applyEntry(e, presetShapes)
        Repo.openScreen.value = System.nanoTime() to boardScreen(board)
        onClose()
    }

    // the pictures: of this board's presets, in the order the cards are seen
    val env = thumbEnv(board)
    DisposableEffect(Unit) {
        val app = ctx.applicationContext
        onDispose {
            // the pictures leave memory with the window (a head unit runs the dashboard for hours after it)
            Thumbs.release()
            Thread({ Thumbs.prune(app) }, "thumbs-prune").start()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < 1180.dp
        val cols = if (maxWidth >= 1100.dp) 3 else 2
        val side = if (compact) 220.dp else 248.dp
        val fullW = maxWidth
        Column(Modifier.fillMaxSize()) {
            TopBar(boards, board, compact, { board = it; cat = CAT_ALL }, onClose, onImport = { importing = true }) {
                val day = java.text.SimpleDateFormat("dd.MM", java.util.Locale.US).format(java.util.Date())
                saving = currentPreset("${tr(boardTitle(board))} $day", "", "")
            }
            Row(Modifier.fillMaxSize()) {
                SideColumn(side, cat, fit.size, groups, own.size, misfits.size, canUndo, mirror, onCat = { cat = it },
                    onUndo = { PresetStore.undo(RepoPresetHost, board); ownVersion++ },
                    onMirror = { mirror = it; Repo.settings.setText("presetMirror", if (it) "1" else "") })
                Box(Modifier.width(1.dp).fillMaxHeight().background(PresetTone.line))
                val gridW = fullW - side - 1.dp
                val pad = 20.dp
                val gap = 16.dp
                val cardW = (gridW - pad * 2 - gap * (cols - 1)) / cols
                val outW = with(LocalDensity.current) { (cardW.toPx() * 2f).toInt() }.coerceIn(320, 1100)
                val all = remember(builtIn, own) { builtIn + own }
                val jobs = remember(all, env, outW) { all.associateWith { thumbJobOf(it, env, outW) } }
                val grid = rememberLazyGridState()
                LaunchedEffect(cat, board) { grid.scrollToItem(0) }
                val visible by remember(shown, jobs) {
                    derivedStateOf {
                        val ids = grid.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.toSet()
                        shown.filter { "p:" + it.p.id in ids }.mapNotNull { jobs[it]?.key }
                    }
                }
                val order = remember(visible, shown, jobs) {
                    Triple(visible, shown.mapNotNull { jobs[it]?.key }, all.mapNotNull { jobs[it]?.key })
                }
                ThumbWorks(remember(jobs) { jobs.values.associateBy { it.key } }, order, paused = grid.isScrollInProgress)
                LazyVerticalGrid(
                    GridCells.Fixed(cols), Modifier.weight(1f).fillMaxHeight(), state = grid,
                    contentPadding = PaddingValues(start = pad, end = pad, top = pad, bottom = 40.dp),
                    horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    if (clipName != null) item(key = "clip", span = { GridItemSpan(maxLineSpan) }) {
                        ClipHint(clipName) { importing = true }
                    }
                    if (cat == CAT_MISFIT) item(key = "misfitNote", span = { GridItemSpan(maxLineSpan) }) {
                        T("Эти пресеты рассчитаны на другую машину: на вашей часть карточек заменится или пропадёт", 18.sp, PresetTone.muted, maxLines = 2)
                    }
                    if (cat == CAT_OWN && own.isEmpty()) item(key = "ghost", span = { GridItemSpan(maxLineSpan) }) {
                        GhostCard {
                            val day = java.text.SimpleDateFormat("dd.MM", java.util.Locale.US).format(java.util.Date())
                            saving = currentPreset("${tr(boardTitle(board))} $day", "", "")
                        }
                    }
                    var lastGroup: String? = null
                    shown.forEach { e ->
                        if (cat == CAT_ALL && e.p.group != lastGroup && groups.size > 1) {
                            lastGroup = e.p.group
                            val g = e.p.group
                            if (g.isNotEmpty()) item(key = "g:$g", span = { GridItemSpan(maxLineSpan) }) {
                                T(groupLabel(g), 20.sp, PresetTone.muted, FontWeight.SemiBold, maxLines = 1,
                                    modifier = Modifier.padding(top = if (g == groups.first().first) 0.dp else 10.dp))
                            }
                        }
                        item(key = "p:" + e.p.id) {
                            val job = jobs[e]
                            AddonNeedsBadge(addonCards(e)) {
                                PresetCard(e, job, kit, env.area, isOn(e), onTap = { tryOn(e) }, onMore = { acting = e }, scrolling = { grid.isScrollInProgress })
                            }
                        }
                    }
                }
            }
        }
    }

    acting?.let { e ->
        ActionsSheet(e, kit, env.area, thumb = remember(e, env) { thumbJobOf(e, env, 560) }, onClose = { acting = null },
            onApply = { acting = null; applyNow(e) },
            onTry = { acting = null; tryOn(e) },
            onShare = { acting = null; sharing = e.p },
            onDuplicate = {
                acting = null
                saving = BoardPreset(board, e.p.name, e.p.about, e.free, e.tiles, e.p.extras)
            },
            onRename = { acting = null; saving = e.p },
            onUpdate = { acting = null; PresetStore.replace(RepoPresetHost, currentPreset(e.p.name, e.p.about, e.p.id)); ownVersion++ },
            onDelete = { acting = null; PresetStore.delete(RepoPresetHost, e.p.id); ownVersion++ },
        )
    }
    saving?.let { p ->
        SaveDialog(p, onSave = { name, about ->
            val ok = if (p.id.isEmpty()) PresetStore.add(RepoPresetHost, p.copy(name = name, about = about, id = "u${System.currentTimeMillis()}"))
            else { PresetStore.replace(RepoPresetHost, p.copy(name = name, about = about)); true }
            if (ok) { saving = null; ownVersion++; cat = CAT_OWN }
            ok
        }, onClose = { saving = null })
    }
    sharing?.let { p -> ShareDialog(p) { sharing = null } }
    if (importing) ImportDialog(board, facts, onApply = { e -> importing = false; applyNow(e) },
        onSaved = { importing = false; ownVersion++; cat = CAT_OWN }, onClose = { importing = false })
}

@Composable
private fun TopBar(
    boards: List<String>, board: String, compact: Boolean, onBoard: (String) -> Unit, onClose: () -> Unit,
    onImport: () -> Unit, onSave: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(84.dp).drawBehind {
            drawLine(PresetTone.line, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1f)
        }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTap(Lucide.X, "Закрыть", onClose, tint = C.Text, iconSize = 28.dp, side = 60.dp)
        if (!compact) {
            Spacer(Modifier.width(8.dp))
            T("Пресеты", 30.sp, weight = FontWeight.SemiBold, maxLines = 1)
        }
        Spacer(Modifier.width(if (compact) 8.dp else 24.dp))
        Row(
            Modifier.clip(RoundedCornerShape(12.dp)).background(PresetTone.s1).border(1.dp, PresetTone.line, RoundedCornerShape(12.dp)).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            boards.forEach { b ->
                val on = b == board
                Box(
                    Modifier.height(52.dp).clip(RoundedCornerShape(9.dp)).then(if (on) Modifier.background(PresetTone.s4) else Modifier)
                        .tapClickable { onBoard(b) }.padding(horizontal = if (compact) 12.dp else 16.dp),
                    contentAlignment = Alignment.Center,
                ) { T(boardTitle(b), if (compact) 19.sp else 20.sp, if (on) C.Text else PresetTone.muted, if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1) }
            }
        }
        Spacer(Modifier.weight(1f))
        PresetButton("Импорт", Lucide.Download, onClick = onImport)
        Spacer(Modifier.width(10.dp))
        PresetButton("Сохранить", Lucide.Plus, onClick = onSave)
    }
}

@Composable
private fun SideColumn(
    width: Dp, cat: String, all: Int, groups: List<Pair<String, Int>>, own: Int, misfits: Int, canUndo: Boolean, mirror: Boolean,
    onCat: (String) -> Unit, onUndo: () -> Unit, onMirror: (Boolean) -> Unit,
) {
    Column(Modifier.width(width).fillMaxHeight().padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 12.dp)) {
        Column(Modifier.weight(1f).cueScroll(PresetTone.bg), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            CatRow("Все", all, cat == CAT_ALL) { onCat(CAT_ALL) }
            groups.forEach { (g, n) -> CatRow(groupLabel(g), n, cat == g) { onCat(g) } }
            Box(Modifier.padding(vertical = 10.dp, horizontal = 8.dp).fillMaxWidth().height(1.dp).background(PresetTone.line))
            CatRow("Мои", own, cat == CAT_OWN, Lucide.Pencil) { onCat(CAT_OWN) }
            if (misfits > 0) CatRow("Не для этой машины", misfits, cat == CAT_MISFIT, faint = true) { onCat(CAT_MISFIT) }
        }
        if (canUndo) {
            PresetButton("Вернуть", Lucide.Undo2, Modifier.fillMaxWidth().padding(bottom = 6.dp), Btn.GHOST, onUndo)
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(10.dp))
                .tapClickable(role = androidx.compose.ui.semantics.Role.Switch) { onMirror(!mirror) }.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            T("Правый руль", 20.sp, PresetTone.muted, maxLines = 1, modifier = Modifier.weight(1f))
            androidx.compose.material3.Switch(mirror, null, colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = PresetTone.accentFill))
        }
    }
}

@Composable
private fun CatRow(text: String, count: Int, on: Boolean, icon: ImageVector? = null, faint: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(10.dp)).then(if (on) Modifier.background(PresetTone.s4) else Modifier)
            .tapClickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (on) C.Text else PresetTone.muted, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
        }
        T(text, if (faint) 18.sp else 20.sp, when { on -> C.Text; faint -> PresetTone.faint; else -> PresetTone.muted },
            if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 2, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        T("$count", 18.sp, if (on) PresetTone.muted else PresetTone.faint, maxLines = 1)
    }
}

/** «В буфере есть пресет «…»»: a quiet row, the way into the import. */
@Composable
private fun ClipHint(name: String, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PresetTone.s3).padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Lucide.ClipboardPaste, null, tint = PresetTone.muted, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(14.dp))
        T("В буфере есть пресет «$name»", 20.sp, maxLines = 1, modifier = Modifier.weight(1f))
        PresetButton("Посмотреть", null, kind = Btn.GHOST, onClick = onOpen)
    }
}

/** An empty «Мои»: what it is for, and the button that fills it. */
@Composable
private fun GhostCard(onSave: () -> Unit) {
    val line = PresetTone.line2
    Row(
        Modifier.fillMaxWidth().heightIn(min = 150.dp).drawBehind {
            drawRoundRect(line, cornerRadius = CornerRadius(14.dp.toPx()),
                style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 8.dp.toPx()))))
        }.padding(28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(PresetTone.s3), contentAlignment = Alignment.Center) {
            Icon(Lucide.Plus, null, tint = PresetTone.accent, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.width(22.dp))
        T("Сохраните текущий экран, чтобы вернуться к нему одним касанием или отправить другу", 20.sp, PresetTone.muted,
            maxLines = 3, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(22.dp))
        PresetButton("Сохранить", Lucide.Plus, kind = Btn.FILLED, onClick = onSave)
    }
}

/** What a card says on its picture: one badge, the most important. */
internal enum class Badge { ON, PARKED, PICTURE, NEW, ADAPTED }

/**
 * The marks in the line under a preset's picture (never over it: they hid its cards' titles and values): one of what it
 * is (on the screen › for parking › with your background › new), and «Подогнан» when cards of it were changed for this
 * car (a misfit says why instead).
 */
internal fun badgesOf(on: Boolean, parkedOnly: Boolean, ownPicture: Boolean, isNew: Boolean, adapted: Boolean, misfit: Boolean): List<Badge> =
    listOfNotNull(
        when {
            on -> Badge.ON
            parkedOnly -> Badge.PARKED
            ownPicture -> Badge.PICTURE
            isNew -> Badge.NEW
            else -> null
        },
        Badge.ADAPTED.takeIf { adapted && !misfit },
    )

private fun badgesOf(e: Entry, on: Boolean): List<Badge> = badgesOf(
    on, e.p.parkedOnly,
    e.p.extras[LOOK_EXTRA]?.let { BoardLook.parse(it).let { l -> l.file != null || l.pictureLeftBehind } } == true,
    PresetNews.isNew(e.p), e.a.changes > 0, e.misfit,
)

/** The dot before a preset's name: its cards' colour when it has a look, the accent for the theme's own. */
private fun dotOf(e: Entry): Color {
    val l = e.p.extras[LOOK_EXTRA]?.let { BoardLook.parse(it) } ?: return PresetTone.accent
    return if (l.tile != TileStyle.CLASSIC) specOf(l.tile).frame else PresetTone.accent
}

/** The line under the name: what it is for. An own preset has its description, or says it is the driver's. */
private fun captionOf(e: Entry): String = when {
    e.why != null -> e.why
    e.p.short.isNotEmpty() -> e.p.short
    e.own -> e.p.about.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() } ?: "Ваш пресет"
    else -> e.p.about
}

/** The last answer of [kg.forester.sg.ssm.EngineId.detect] on the diesel, for the page's first frame. */
private object DieselNow {
    @Volatile var known: Boolean? = null
}

/** The last touch on a card, by its events' own times: a busy main thread hands a whole touch over late, all at once. */
private class TouchLog {
    var downAt = 0L
    var upAt = 0L
    var moved = 0f
    var start = Offset.Zero
    var scrollAtDown = false
    /** A released touch not yet answered. */
    var fresh = false
}

/** What a released touch on a card was: a tap tries the preset on, a long press opens its actions, anything else nothing. */
internal object TapCheck {
    enum class Kind { TAP, LONG, NONE }

    /**
     * [downMs]/[upMs]: the events' own times; [movedPx]: the farthest the finger went from where it came down; [scrolling]:
     * the list was moving when it came down or when it was let go (a touch that stops a fling isn't a tap).
     */
    fun of(downMs: Long, upMs: Long, movedPx: Float, slopPx: Float, longMs: Long, scrolling: Boolean): Kind = when {
        downMs <= 0L || upMs < downMs || scrolling || movedPx > slopPx -> Kind.NONE
        upMs - downMs >= longMs -> Kind.LONG
        else -> Kind.TAP
    }
}

@OptIn(ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun PresetCard(
    e: Entry, job: ThumbJob?, kit: BoardKit, area: DpSize, on: Boolean, onTap: () -> Unit, onMore: () -> Unit,
    scrolling: () -> Boolean = { false },
) {
    // pressed, the card gives a little: no ripple box over a picture with rounded corners and an outline outside it
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val k by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.97f else 1f, tween(120), label = "press")
    val touch = remember { TouchLog() }
    val vc = androidx.compose.ui.platform.LocalViewConfiguration.current
    val scrollingNow by rememberUpdatedState(scrolling)
    Column(
        Modifier.fillMaxWidth().graphicsLayer { scaleX = k; scaleY = k }
            // watched, not taken: when the touch came down and went up by the events' own times, and how far it went
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        val c = ev.changes.firstOrNull() ?: continue
                        if (c.pressed && !c.previousPressed) {
                            touch.downAt = c.uptimeMillis; touch.upAt = 0L; touch.start = c.position; touch.moved = 0f
                            touch.scrollAtDown = scrollingNow(); touch.fresh = false
                        } else {
                            for (h in c.historical) touch.moved = maxOf(touch.moved, (h.position - touch.start).getDistance())
                            touch.moved = maxOf(touch.moved, (c.position - touch.start).getDistance())
                            if (!c.pressed && c.previousPressed) { touch.upAt = c.uptimeMillis; touch.fresh = true }
                        }
                    }
                }
            }
            .combinedClickable(press, null, onClick = {
                // a click with no touch of its own (accessibility) is a tap
                val kind = if (!touch.fresh) TapCheck.Kind.TAP
                else TapCheck.of(touch.downAt, touch.upAt, touch.moved, vc.touchSlop, vc.longPressTimeoutMillis, touch.scrollAtDown || scrollingNow())
                touch.fresh = false
                when (kind) {
                    TapCheck.Kind.TAP -> { kg.forester.sg.service.TapSound.tap(); onTap() }
                    TapCheck.Kind.LONG -> onMore()
                    TapCheck.Kind.NONE -> {}
                }
            }, onLongClick = { touch.fresh = false; onMore() }),
    ) {
        ThumbFrame(e, job, kit, on, area)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(dotOf(e)))
            Spacer(Modifier.width(10.dp))
            T(e.p.name, 24.sp, weight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f))
            IconTap(Lucide.Ellipsis, "Действия", onMore, tint = PresetTone.muted, iconSize = 24.dp, side = 48.dp)
        }
        // the marks first, then what it is for (cut short if they leave it little room)
        Row(verticalAlignment = Alignment.CenterVertically) {
            badgesOf(e, on).forEach { b -> BadgeChip(b, Modifier.padding(end = 8.dp)) }
            T(captionOf(e), 18.sp, if (e.misfit) C.Orange else PresetTone.muted, maxLines = 1, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun BadgeChip(b: Badge, modifier: Modifier) {
    val (icon, text) = when (b) {
        Badge.ON -> Lucide.Check to "На экране"
        Badge.PARKED -> Lucide.TriangleAlert to "На стоянке"
        Badge.PICTURE -> Lucide.PictureIcon to "Ваш фон"
        Badge.NEW -> Lucide.Sparkles to "Новый"
        // some cards of it were changed for this car (the try-on bar says which)
        Badge.ADAPTED -> Lucide.ArrowLeftRight to "Подогнан"
    }
    val fill = if (b == Badge.ON) PresetTone.accentFill else PresetTone.s3
    val fg = if (b == Badge.ON) PresetTone.onAccent else C.Text
    val tint = when (b) {
        Badge.ON -> fg
        Badge.PARKED -> C.Orange
        else -> PresetTone.accent
    }
    Row(
        modifier.height(30.dp).clip(RoundedCornerShape(15.dp)).background(fill).padding(start = 8.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, if (b == Badge.ADAPTED) "Подогнан под вашу машину" else null, tint = tint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        T(text, 16.sp, fg, FontWeight.Medium, maxLines = 1)
    }
}

/**
 * A preset's picture, as wide as it is given and as tall as the board's shape: the real one once drawn (a 150 ms
 * fade), the schematic one until then. [selected]: the accent's outline round it, 2 dp off.
 */
@Composable
internal fun ThumbFrame(e: Entry, job: ThumbJob?, kit: BoardKit, selected: Boolean, area: DpSize = job?.area ?: DpSize(1100.dp, 560.dp)) {
    val img = job?.let { Thumbs.loaded[it.key] }
    val shape = RoundedCornerShape(12.dp)
    val accent = PresetTone.accent
    val fade = remember(job?.key) { Animatable(if (img != null) 1f else 0f) }
    // a picture memory let go (or not drawn yet) leaves the sketch, never an empty frame; the next one fades in again
    LaunchedEffect(img) { if (img != null) fade.animateTo(1f, tween(150)) else fade.snapTo(0f) }
    Box(
        Modifier.fillMaxWidth().aspectRatio((area.width / area.height).coerceIn(1.2f, 3.2f))
            .drawBehind {
                if (selected) {
                    val off = 3.5.dp.toPx()
                    drawRoundRect(accent, Offset(-off, -off), Size(size.width + off * 2, size.height + off * 2),
                        CornerRadius(12.dp.toPx() + off), style = Stroke(3.dp.toPx()))
                }
            }
            .clip(shape).background(PresetTone.s1),
    ) {
        if (img == null || fade.value < 1f) Sketch(e, kit, job?.show?.look)
        if (img != null) androidx.compose.foundation.Image(
            img, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, alpha = fade.value,
        )
        Box(Modifier.fillMaxSize().border(1.dp, PresetTone.line, shape))
    }
}

/** The schematic picture: where each card goes, drawn by its kind, on the look's own background. */
@Composable
private fun Sketch(e: Entry, kit: BoardKit, look: BoardLook?) {
    val small = LocalCar.current.small
    val cluster = e.p.extras["clusterSize"]?.toIntOrNull() ?: Repo.clusterSize.value
    val frame = look?.tile?.takeIf { it != TileStyle.CLASSIC }?.let { specOf(it).frame }
    Canvas(Modifier.fillMaxSize()) {
        look?.builtIn?.let { drawBuiltInBg(it) }
        drawLayout(e.board, e.tiles, e.free, kit.rowWeight, kit.names, if (e.board.key == HomeLayout.board.key) cluster else null, small, frame)
    }
}

/** What the pictures of one board go by besides the preset: its area, the theme, the car, the language. */
internal data class ThumbEnv(
    val board: String, val area: DpSize, val small: Boolean, val palette: String, val accent: String, val flat: Boolean,
    val look: BoardLook, val pictureMtime: Long, val cluster: Int, val dials: Pair<String, String>,
    val model: String, val paint: String, val turbo: Boolean, val extras: Map<String, String>,
)

/** The board's area as the screen had it; else that of another board, else the window less the rail and the header. */
@Composable
internal fun boardArea(board: String): DpSize {
    Thumbs.areas[board]?.let { return it }
    Thumbs.areas.values.firstOrNull()?.let { return it }
    val s = canvasScreen()
    return DpSize((s.screenWidthDp - 120f).coerceAtLeast(400f).dp, (s.screenHeightDp - 110f).coerceAtLeast(240f).dp)
}

@Composable
internal fun thumbEnv(board: String): ThumbEnv {
    val ctx = LocalContext.current
    val area = boardArea(board)
    val looks by BoardLooks.flow().collectAsState()
    val look = if (board in LOOK_BOARDS) looks[board] ?: BoardLook() else BoardLook()
    val cluster by Repo.clusterSize.collectAsState()
    val dials by Repo.dialStyles.collectAsState()
    val model = car3dNow()
    val paint by Repo.carPaint.collectAsState()
    val turbo by Repo.carTurbo.collectAsState()
    val obd by Repo.obdMode.collectAsState()
    val other by kg.forester.sg.data.CarKind.other.collectAsState()
    val small = LocalCar.current.small
    val palette = C.palette.id
    val accent = C.themeId
    val flat = C.flat
    // an own theme edited in place keeps its id: its colours, shapes and type are what count
    val paletteNow = C.palette
    val accentNow = C.theme
    val themeSig = remember(paletteNow, accentNow) { paletteSig(paletteNow, accentNow) }
    // what else draws the cards differently: the text size, the screen's inches (the cards' type), miles, λ, the engine's scales
    val text by Repo.textScale.collectAsState()
    val inches by Repo.screenInches.collectAsState()
    val engine by Repo.engineProfile.collectAsState()
    val miles = kg.forester.sg.data.DistanceUnits.miles
    val lambda = kg.forester.sg.data.Mixture.lambda
    // the gearbox (and the rest of the car's set-up) bumps the car's version; the language recreates the window
    val carVersion by Repo.carVersion.collectAsState()
    val english = kg.forester.sg.data.I18n.english
    val gearbox = remember(carVersion) { Repo.settings.gearbox }
    // a body still on its way (a pack, «Дополнения») is drawn as the SG5 stand-in: once it is here, its pictures are new ones
    val packs by kg.forester.sg.packs.PackFs.version.collectAsState()
    val bodyHere = remember(model, packs) { car3dDir(ctx, model) != null }
    return remember(board, area, look, cluster, dials, model, paint, turbo, obd, other, small, palette, accent, flat, text, inches, engine, miles, lambda, themeSig, english, gearbox, bodyHere) {
        ThumbEnv(
            board, area, small, palette, accent, flat, look, pictureMtime(ctx, look), cluster, dials, model, paint, turbo,
            thumbExtras(turbo, obd, other, english, flat, gearbox, text, inches, miles, lambda, engine.key, themeSig) + ("body" to if (bodyHere) "1" else "0"),
        )
    }
}

/** Whatever else a board's picture is drawn by, for its key: a change of any is a new picture, never a stale one off the disk. */
internal fun thumbExtras(
    turbo: Boolean, obd: Boolean, other: Boolean, english: Boolean, flat: Boolean, gearbox: String,
    textScale: Int, inches: Float, miles: Boolean, lambda: Boolean, engine: String, theme: String = "",
): Map<String, String> = mapOf(
    "turbo" to if (turbo) "1" else "0", "obd" to if (obd) "1" else "0", "other" to if (other) "1" else "0",
    "lang" to if (english) "en" else "ru", "flat" to if (flat) "1" else "0", "gearbox" to gearbox,
    "text" to "$textScale", "inch" to "$inches", "mi" to if (miles) "1" else "0", "lambda" to if (lambda) "1" else "0", "engine" to engine,
) + (if (theme.isNotEmpty()) mapOf("theme" to theme) else emptyMap())

/**
 * The interface's look as it is drawn, for the pictures' key: every colour, shape and flag of [p] and the accent [accent]
 * as shown, and its type by what it is made of (a FontFamily's own text can change from run to run). Stable from run to
 * run: the pictures on disk are found by it.
 */
internal fun paletteSig(p: Palette, accent: UiTheme): String {
    val font = p.font?.let { f ->
        when (f) {
            is androidx.compose.ui.text.font.FontListFontFamily -> f.fonts.joinToString(",") { font ->
                (if (font is androidx.compose.ui.text.font.ResourceFont) "r${font.resId}" else font.javaClass.simpleName) + "/${font.weight.weight}/${font.style}"
            }
            is androidx.compose.ui.text.font.GenericFontFamily -> f.name
            else -> f.javaClass.simpleName
        }
    } ?: "-"
    val text = "${p.copy(font = null)}|$accent|$font"
    val d = java.security.MessageDigest.getInstance("SHA-1").digest(text.toByteArray())
    return d.take(6).joinToString("") { "%02x".format(it) }
}

private fun pictureMtime(ctx: Context, l: BoardLook): Long = l.file?.let { runCatching { java.io.File(Wallpapers.dir(ctx), it).lastModified() }.getOrNull() } ?: 0L

/** The picture [e] gets on this car, at [outW] pixels wide. */
internal fun thumbJobOf(e: Entry, env: ThumbEnv, outW: Int): ThumbJob {
    val key = e.board.key
    val home = key == HomeLayout.board.key
    val look = if (key in LOOK_BOARDS) e.p.extras[LOOK_EXTRA]?.let { BoardLook.parse(PresetStore.lookFor(it, env.look.format())) } ?: env.look else BoardLook()
    val cluster = if (home) e.p.extras["clusterSize"]?.toIntOrNull()?.coerceIn(0, 3) ?: env.cluster else 0
    val dials = if (home) (e.p.extras["tachStyle"]?.takeIf { it.isNotEmpty() } ?: env.dials.first) to
        (e.p.extras["speedoStyle"]?.takeIf { it.isNotEmpty() } ?: env.dials.second) else null
    val scene = if (home) e.p.extras["car3dScene"]?.takeIf { it.isNotEmpty() } ?: Repo.settings.car3dScene else null
    val mtime = if (look.file != null && look.file == env.look.file) env.pictureMtime else 0L
    val inputs = ThumbInputs(
        board = key, presetId = e.p.id, layout = e.layout, lookFormat = look.format(), paletteId = env.palette, accentId = env.accent,
        mirror = false, small = env.small, wDp = env.area.width.value.toInt(), hDp = env.area.height.value.toInt(),
        versionCode = kg.forester.sg.BuildConfig.VERSION_CODE, car3d = if (home) "${env.model}|${env.paint}" else "",
        clusterSize = cluster, pictureMtime = mtime,
        extras = env.extras + ("out" to "$outW") + (dials?.let { mapOf("dials" to "${it.first}/${it.second}") } ?: emptyMap()) + (scene?.let { mapOf("scene" to it) } ?: emptyMap()),
    )
    return ThumbJob(
        ThumbKey.of(inputs), key, BoardShow(key, e.layout, if (home) cluster else null, dials, look, scene), env.area, outW, env.turbo,
        model = if (home) env.model else "", paint = if (home) env.paint else "",
    )
}

/** For the import's preview: the one picture, of [e] on the board it is for. */
@Composable
internal fun rememberThumbJob(e: Entry, mirror: Boolean): ThumbJob {
    val env = thumbEnv(e.board.key)
    return remember(e, env, mirror) { thumbJobOf(e, env, 840) }
}

/** «⋯» or a long press on a card: its picture, then what can be done with it. */
@Composable
private fun ActionsSheet(
    e: Entry, kit: BoardKit, area: DpSize, thumb: ThumbJob, onClose: () -> Unit,
    onApply: () -> Unit, onTry: () -> Unit, onShare: () -> Unit, onDuplicate: () -> Unit,
    onRename: () -> Unit, onUpdate: () -> Unit, onDelete: () -> Unit,
) {
    var sure by remember { mutableStateOf(false) }
    CarDialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val screen = canvasScreen()
        ThumbWorks(mapOf(thumb.key to thumb), remember(thumb.key) { Triple(listOf(thumb.key), emptyList(), emptyList()) }, paused = false)
        Row(
            Modifier.widthIn(max = minOf(980f, screen.screenWidthDp * 0.94f).dp).heightIn(max = (screen.screenHeightDp * 0.92f).dp)
                .clip(RoundedCornerShape(22.dp)).background(PresetTone.s2).border(1.dp, PresetTone.line2, RoundedCornerShape(22.dp)).padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(Modifier.width(minOf(440f, screen.screenWidthDp * 0.4f).dp)) {
                ThumbFrame(e, thumb, kit, false, area)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(dotOf(e)))
                    Spacer(Modifier.width(10.dp))
                    T(e.p.name, 26.sp, weight = FontWeight.SemiBold, maxLines = 1)
                }
                if (e.p.about.isNotEmpty()) T(e.p.about, 18.sp, PresetTone.muted, maxLines = 4)
                adaptNote(e.a, kit.names)?.let { T(it, 18.sp, C.Orange, maxLines = 3) }
            }
            Column(Modifier.widthIn(min = 300.dp, max = 420.dp).cueScroll(PresetTone.s2), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ActionRow(Lucide.Zap, "Применить сразу", onClick = onApply)
                ActionRow(Lucide.Sparkles, "Примерить", onClick = onTry)
                ActionRow(Lucide.Share2, "Поделиться", onClick = onShare)
                if (!e.own) ActionRow(Lucide.CopyPlus, "Дублировать в Мои и изменить", onClick = onDuplicate)
                else {
                    ActionRow(Lucide.Pencil, "Переименовать", onClick = onRename)
                    ActionRow(Lucide.RefreshCw, "Обновить из текущего", onClick = onUpdate)
                    // a second tap: a saved layout is gone for good
                    ActionRow(Lucide.Trash2, if (sure) "Точно удалить?" else "Удалить", C.Red) { if (sure) onDelete() else sure = true }
                }
            }
        }
    }
}

@Composable
private fun ActionRow(icon: ImageVector, text: String, tint: Color = C.Text, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(12.dp)).tapClickable(onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        T(text, 20.sp, tint, maxLines = 2)
    }
}
