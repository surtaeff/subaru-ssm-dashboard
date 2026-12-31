package kg.forester.sg

import kg.forester.sg.ui.keepInView

import kg.forester.sg.ui.DriverOverlays
import kg.forester.sg.ui.dragsLikeFinger
import kg.forester.sg.ui.Icon
import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import kg.forester.sg.ui.tapClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import kg.forester.sg.ui.RoundedCornerShape
import com.composables.icons.lucide.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.findViewTreeCompositionContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kg.forester.sg.data.LinkState
import kg.forester.sg.data.Repo
import kg.forester.sg.service.EcuService
import kg.forester.sg.ssm.SsmTrace
import kg.forester.sg.ui.C
import kg.forester.sg.ui.activeGlow
import kg.forester.sg.ui.chromeLayer
import kg.forester.sg.ui.dimStale
import kg.forester.sg.ui.headerPanel
import kg.forester.sg.ui.activeHalo
import kg.forester.sg.ui.navBarFill
import kg.forester.sg.ui.fadeEnds
import kg.forester.sg.ui.themeBackdrop
import kg.forester.sg.ui.asDp
import kg.forester.sg.ui.LinkIcon
import kg.forester.sg.ui.DtcScreen
import kg.forester.sg.ui.FuelScreen
import kg.forester.sg.ui.HomeScreen
import kg.forester.sg.ui.LogScreen
import kg.forester.sg.ui.ProgressBar
import kg.forester.sg.ui.SettingsScreen
import kg.forester.sg.ui.T
import kg.forester.sg.ui.fmt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

enum class Screen(val title: String, val icon: ImageVector) {
    Home("Главная", Lucide.House),
    Mine("Мой экран", Lucide.LayoutDashboard),
    Drive("Динамика", Lucide.Gauge),
    Media("Медиа", Lucide.Music),
    Video("Видео", Lucide.Clapperboard),
    Fuel("Расход", Lucide.ChartColumn),
    Gearbox("АКПП", Lucide.Cog),
    Battery("АКБ", Lucide.BatteryCharging),
    Dtc("Ошибки", Lucide.TriangleAlert),
    Sensors("Датчики", Lucide.ListChecks),
    Perf("Замеры", Lucide.Timer),
    Health("Мониторинг", Lucide.Activity),
    Log("Лог", Lucide.FileText),
    Roms("Прошивки", Lucide.FileCog),
    Apps("Приложения", Lucide.LayoutGrid),
    Settings("Настройки", Lucide.SlidersHorizontal),
}

/** The extras [MainActivity] takes only in a debug build (see its testExtras). */
internal val TEST_EXTRAS = listOf("demo", "linkdemo", "skipSetup", "obdEcu", "uiTheme", "miniPlayer", "distanceUnit", "textScale", "vin",
    "alert", "voiceText", "orbDemo", "navHint", "splashStay", "settingsTab", "packsBase")

/** [flags]: ApplicationInfo.flags. The test extras count only in a build marked debuggable. */
internal fun debugExtrasAllowed(flags: Int): Boolean = flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0

/**
 * Debug builds only, to see the screen looks with no taps: adb … --es preset "myTiles#0" (the first ready preset
 * of the «Оформление» group, with its look); … --es look "myTiles=t=red;bg=b:redlines;dim=35;op=70"; … --es lookPicture "myTiles=test.png" (a picture pushed
 * to the app's own files folder, external or internal, taken as that screen's background).
 */
private fun android.app.Activity.lookTest(i: android.content.Intent) {
    if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return
    // "myTiles#0": the first of that screen's «Оформление» presets; or a whole id, "myTiles/Неон"
    i.getStringExtra("preset")?.let { id ->
        val looks = kg.forester.sg.data.BuiltInPresets.of(id.substringBefore('#')).filter { it.group == kg.forester.sg.data.G_LOOKS }
        val p = if ('#' in id) looks.getOrNull(id.substringAfter('#').toIntOrNull() ?: -1)
        else kg.forester.sg.data.BuiltInPresets.all.firstOrNull { it.id == id }
        if (p != null) {
            val b = kg.forester.sg.data.Boards.byKey(p.board)
            kg.forester.sg.data.PresetStore.apply(kg.forester.sg.data.RepoPresetHost, p.board, kg.forester.sg.data.PresetLayout.format(b, p.tiles, p.free), p.extras)
        }
    }
    i.getStringExtra("look")?.let { v ->
        val board = v.substringBefore('=')
        kg.forester.sg.data.BoardLooks.set(board, kg.forester.sg.data.BoardLook.parse(v.substringAfter('=')))
    }
    i.getStringExtra("lookPicture")?.let { v ->
        val name = v.substringAfter('=')
        val f = listOfNotNull(getExternalFilesDir(null), filesDir).map { java.io.File(it, name) }.firstOrNull { it.isFile }
        if (f != null) kg.forester.sg.ui.Wallpapers.onPicked(this, v.substringBefore('='), android.net.Uri.fromFile(f))
    }
    // the theme editor's shots: … --es uiTheme light; … --es themeEditor Home (opens it on the look that is on)
    i.getStringExtra("uiTheme")?.let { Repo.settings.uiTheme = it }
    if (i.hasExtra("themeTab")) kg.forester.sg.ui.ThemeEditor.tab = i.getIntExtra("themeTab", 0)
    i.getStringExtra("themeEditor")?.let { kg.forester.sg.ui.ThemeEditor.previewScreen = it; kg.forester.sg.ui.ThemeEditor.openForCurrent() }
    // … --es dayNight auto|day|night|off; … --es ownTheme '{"v":1,"id":"t-x","n":"…","b":"graphite","hd":{"cp":false,"vl":true,"hb":true}}' (saved, put on)
    i.getStringExtra("dayNight")?.let { kg.forester.sg.ui.dayNightDebug(it) }
    i.getStringExtra("ownTheme")?.let { j -> kg.forester.sg.data.ThemeSpec.parse(j)?.let { kg.forester.sg.data.ThemeStore.saveNew(it) }?.let { kg.forester.sg.data.ThemeStore.apply(it) } }
    // … --es presets myTiles: the presets page over that screen; --ez thumbsView true: its pictures drawn the old Androids' way
    kg.forester.sg.ui.presetsDebug(i)
}

/** Debug builds only, to see the check-engine icon with no car: adb … --ei pretendcodes 2 (0 takes them away); … --es openscreen Sensors. */
private fun android.app.Activity.pretendCodes(i: android.content.Intent) {
    if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) i.getStringExtra("openscreen")?.let { Repo.openScreen.value = System.nanoTime() to it }
    if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 && i.hasExtra("demohot")) kg.forester.sg.service.Demo.hotC = i.getIntExtra("demohot", 0)
    if (!i.hasExtra("pretendcodes") || applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return
    Repo.checkEngine.value = kg.forester.sg.service.CheckEngine(engine = i.getIntExtra("pretendcodes", 0))
}

/** The open screen as it is kept over a recreated activity (rememberSaveable), and back; an unknown name is dropped. */
fun screenSaved(s: Screen): String = s.name
fun screenRestored(v: String): Screen? = Screen.values().firstOrNull { it.name == v }
private val ScreenSaver = androidx.compose.runtime.saveable.Saver<Screen, String>({ screenSaved(it) }, { screenRestored(it) })

class MainActivity : ComponentActivity() {
    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        kg.forester.sg.ui.SplitScreen.on.value = android.os.Build.VERSION.SDK_INT >= 24 && isInMultiWindowMode
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DebugWatch.start(this)
        Repo.init(this)
        kg.forester.sg.service.TapSound.init(applicationContext, Repo.settings.buttonSound, Repo.settings.buttonSoundLevel)
        // told apart in a sent log: a start after a dead process, a recreated activity (saved=true), a plain launch
        SsmTrace.log("start: saved=${savedInstanceState != null} sdk=${android.os.Build.VERSION.SDK_INT}", keep = true)
        lastCfg = android.content.res.Configuration(resources.configuration)
        kg.forester.sg.ui.SplitScreen.on.value = android.os.Build.VERSION.SDK_INT >= 24 && isInMultiWindowMode
        RunTrail.note("activity: create, saved=${savedInstanceState != null}")
        // adb: am start -n kg.forester.sg/.MainActivity --ez demo true [--ez skipSetup true]: debug builds only (see testExtras)
        intent?.let(::testExtras)
        intent?.let(::pretendCodes)
        intent?.let(::lookTest)
        window.dragsLikeFinger()
        kg.forester.sg.data.Shortcuts.load(this)
        @Suppress("DEPRECATION")
        kg.forester.sg.data.DeviceTier.watchFrames(window, windowManager.defaultDisplay.refreshRate)
        // once a day: is there a newer release on GitHub?
        Thread { runCatching { kg.forester.sg.data.Updater.checkDaily(applicationContext) } }.start()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // a phone on its side: the background goes under the camera cutout too (it was a black strip there); the
        // content keeps out of it by the cutout's inset (see App)
        if (android.os.Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        hideSystemBars()
        // Phones get the full head-unit layout too, sideways (either way round) and scaled to fit.
        if (isPhone(this)) {
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        // the system permissions are asked by ui.PermissionSteps after the first-run setup, one at a time and each after
        // a line of why (uxfix #14); the microphone only with the voice assistant on
        EcuService.start(this)
        // «Выход» in the service notification closes the screen too
        lifecycleScope.launch { EcuService.exitRequested.collect { finishAndRemoveTask() } }
        // «Не гасить экран», like a navigator: a phone or tablet doesn't go dark or lock while the app is on the screen.
        // The window's flag only counts while the window is visible (in split screen too), so it can stay set off the screen.
        lifecycleScope.launch { Repo.keepScreenOn.collect { applyKeepScreenOn(it) } }
        setContent {
            if (!kg.forester.sg.ui.languageReady()) return@setContent
            // one gallery launcher for gauge pictures at the root, so the result survives the closed picker dialog; a head
            // unit with no gallery gets the next picker or the app's own list (beta20: it crashed)
            val pickGauge = kg.forester.sg.ui.rememberFilePicker { kg.forester.sg.data.GaugeImages.onPicked(this, it) }
            androidx.compose.runtime.CompositionLocalProvider(
                kg.forester.sg.ui.LocalPickGaugeImage provides { target ->
                    kg.forester.sg.data.GaugeImages.setTarget(this, target)
                    pickGauge.pickImage()
                },
            ) {
                ScaledDensity {
                    kg.forester.sg.ui.SmoothRoot()
                    Box(Modifier.fillMaxSize()) {
                        // the «CarPulse» picture goes up first, so it is on the screen while the app itself is being
                        // composed, which is most of a cold start; the others come over the app as they always did
                        var appOn by remember { mutableStateOf(!kg.forester.sg.ui.splashComesFirst(this@MainActivity)) }
                        if (appOn) {
                            App()
                            var setup by remember { mutableStateOf(!Repo.settings.setupDone || kg.forester.sg.addons.Addons.state.value.profilePending) }
                            if (setup) kg.forester.sg.ui.FirstRunSetup { setup = false }
                            kg.forester.sg.ui.PermissionSteps(!setup)
                            kg.forester.sg.ui.FreezeAdvice(!setup)
                            kg.forester.sg.ui.AddonGateHost()
                        }
                        // the picture is up: now the service, then the app. Composing the app holds the main thread for seconds
                        // on a weak unit and the service needs that thread to start, so the car was asked only after it
                        // (88UNQXJP, Allwinner K2401, beta21: activity at 1.8 s, service at 6.2 s; DMHB8RKL 0.5 and 3.1 s)
                        var pictureOn by remember { mutableStateOf(false) }
                        LaunchedEffect(pictureOn) {
                            if (!pictureOn || appOn) return@LaunchedEffect
                            kg.forester.sg.ui.serviceFirst { EcuService.up }
                            appOn = true
                        }
                        kg.forester.sg.ui.StartSplash(appOn) { pictureOn = true }
                        kg.forester.sg.ui.InAppPickHost()
                    }
                }
            }
        }
        // Android 12+: its own splash hands over to the start-up picture, not to a black frame (at most 400 ms more)
        if (kg.forester.sg.ui.splashComesFirst(this)) { kg.forester.sg.ui.splashPrefetch(this); kg.forester.sg.ui.SplashHold.hold(findViewById(android.R.id.content)) }
    }

    private var lastCfg: android.content.res.Configuration? = null

    /** What changed when the system no longer recreates the activity for it (see configChanges in the manifest). */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val old = lastCfg
        val diff = if (old == null) "?" else newConfig.diff(old).let { d ->
            listOf(
                "orientation" to android.content.pm.ActivityInfo.CONFIG_ORIENTATION, "screenSize" to android.content.pm.ActivityInfo.CONFIG_SCREEN_SIZE,
                "smallestScreenSize" to android.content.pm.ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE, "screenLayout" to android.content.pm.ActivityInfo.CONFIG_SCREEN_LAYOUT,
                "uiMode" to android.content.pm.ActivityInfo.CONFIG_UI_MODE, "density" to android.content.pm.ActivityInfo.CONFIG_DENSITY,
                "fontScale" to android.content.pm.ActivityInfo.CONFIG_FONT_SCALE, "locale" to android.content.pm.ActivityInfo.CONFIG_LOCALE,
                "layoutDirection" to android.content.pm.ActivityInfo.CONFIG_LAYOUT_DIRECTION, "keyboard" to android.content.pm.ActivityInfo.CONFIG_KEYBOARD,
                "keyboardHidden" to android.content.pm.ActivityInfo.CONFIG_KEYBOARD_HIDDEN, "navigation" to android.content.pm.ActivityInfo.CONFIG_NAVIGATION,
                "touchscreen" to android.content.pm.ActivityInfo.CONFIG_TOUCHSCREEN, "mcc" to android.content.pm.ActivityInfo.CONFIG_MCC,
                "mnc" to android.content.pm.ActivityInfo.CONFIG_MNC, "colorMode" to android.content.pm.ActivityInfo.CONFIG_COLOR_MODE,
            ).filter { d and it.second != 0 }.joinToString(",") { it.first }
        }
        SsmTrace.log("cfg: changed=$diff ${newConfig.screenWidthDp}x${newConfig.screenHeightDp}dp density=${newConfig.densityDpi} " +
            "orientation=${newConfig.orientation} uiMode=${newConfig.uiMode} font=${newConfig.fontScale}", keep = true)
        lastCfg = android.content.res.Configuration(newConfig)
    }

    // adb: am start -n kg.forester.sg/.MainActivity --es alert "текст" [--es level danger|warn|info]: how a warning looks
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        testExtras(intent)
        pretendCodes(intent)
        lookTest(intent)
    }

    /**
     * The adb extras for screenshots and tests: the demo car, the made-up Link ECU, the first-run setup skipped, a VIN, a
     * theme, a warning, a voice command, a navigator hint. Debug builds only: the activity is exported (the launcher
     * starts it), so in a release any other app could start it with them, switch the demo on, skip the setup or say a
     * command in the driver's name.
     */
    private fun testExtras(i: android.content.Intent) {
        if (!debugExtrasAllowed(applicationInfo.flags)) {
            if (TEST_EXTRAS.any(i::hasExtra)) SsmTrace.log("start: test extras ignored, not a debug build")
            return
        }
        if (i.hasExtra("demo")) Repo.settings.demo = i.getBooleanExtra("demo", false)
        // adb: … --ez linkdemo true: a made-up Link G4X on a CANable (what a sports-ECU car would see)
        if (i.hasExtra("linkdemo")) Repo.linkDemo.value = i.getBooleanExtra("linkdemo", false)
        // and every add-on on, so a demo or a screenshot shows everything
        if (i.getBooleanExtra("skipSetup", false)) { Repo.settings.setupDone = true; kg.forester.sg.addons.Addons.controller.skipSetup() }
        // adb: --es settingsTab addons (a settings tab opened, for the screenshots)
        i.getStringExtra("settingsTab")?.let { kg.forester.sg.ui.AddonsNav.tab.value = it }
        // adb: --es packsBase http://127.0.0.1:8765/ (with adb reverse): the packs from a local server, not the release
        i.getStringExtra("packsBase")?.let { kg.forester.sg.packs.PackManager.testBase = it.ifBlank { null } }
        // for screenshots: … --ez splashStay true keeps the start-up picture until a tap (its own flag check as well)
        kg.forester.sg.ui.SplashHold.stay = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 && i.getBooleanExtra("splashStay", false)
        testVin(i)
        testAlert(i)
        voiceTest(i)
    }

    /**
     * adb: am start -n kg.forester.sg/.MainActivity --ez demo true --es vin JTDKB20U093123456: the car as if its ECU
     * gave this VIN (another make: the header, the logo, «другая машина»); --es vin "" forgets it.
     */
    private fun testVin(i: android.content.Intent?) {
        // adb: … --es obdEcu "ECM-EngineControl · CALID 89663-12345": what OBD mode 09 would tell (Настройки → Система)
        i?.getStringExtra("obdEcu")?.let { Repo.obdEcu.value = it }
        // adb: … --es uiTheme studio: the look (neon, light, studio, midnight, nightrace, mint, noir, lagoon, showroom), as in Настройки → Внешний вид
        i?.getStringExtra("uiTheme")?.let { Repo.settings.uiTheme = it }
        // adb: … --es miniPlayer top: bottom, top, off, as in Настройки → Внешний вид
        i?.getStringExtra("miniPlayer")?.let { Repo.settings.miniPlayer = it }
        // adb: … --es distanceUnit mi: «Единицы расстояния», as in Настройки → Внешний вид
        i?.getStringExtra("distanceUnit")?.let { Repo.settings.distanceUnit = it }
        // adb: … --ei textScale 150: «Размер текста», as in Настройки → Внешний вид
        i?.takeIf { it.hasExtra("textScale") }?.let { Repo.settings.textScale = it.getIntExtra("textScale", 100) }
        val vin = i?.getStringExtra("vin") ?: return
        Repo.vin.value = vin.trim().uppercase()
        if (vin.isBlank()) Repo.settings.lastVin = ""
    }

    /**
     * The assistant without speaking (the app open or not):
     * adb: am start -n kg.forester.sg/.MainActivity --es voiceText "найди видео на ютубе мистер бист" (a command as if said)
     * adb: am start -n kg.forester.sg/.MainActivity --es orbDemo "включи музло" (the listening orb as the words come,
     * then the command itself, as when it is said)
     */
    private fun voiceTest(i: android.content.Intent?) {
        i?.getStringExtra("voiceText")?.let { kg.forester.sg.service.Voice.runText(this, it) }
        i?.getStringExtra("orbDemo")?.let { kg.forester.sg.service.Voice.rehearse(this, it) }
        // adb: … --es navHint "300 м|Поверните направо на Киевскую": a navigator's turn hint («Приборка с картой»); "" clears it;
        // a third and a fourth part: the arrival line and the navigator's package ("…|4,2 км · 12 мин · 18:54|ru.yandex.yandexnavi").
        // Debug builds only: the activity is exported, and in a release any app could put a made-up turn on the dashboard
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) i?.getStringExtra("navHint")?.let { h ->
            val f = h.split('|')
            kg.forester.sg.service.NavGuidance.hint.value = if (h.isEmpty()) null
            else kg.forester.sg.service.NavHint(f.getOrElse(3) { "adb" }, f[0], f.getOrElse(1) { "" }, f.getOrElse(2) { "" }, null)
        }
    }

    private fun testAlert(i: android.content.Intent?) {
        val text = i?.getStringExtra("alert") ?: return
        val level = when (i.getStringExtra("level")) {
            "danger" -> kg.forester.sg.service.Alerts.Level.DANGER
            "info" -> kg.forester.sg.service.Alerts.Level.INFO
            else -> kg.forester.sg.service.Alerts.Level.WARN
        }
        kg.forester.sg.service.Alerts.raise("test" + System.currentTimeMillis(), text, level, 0L, speak = false)
    }

    override fun onStart() {
        super.onStart()
        RunTrail.note("activity: start")
        kg.forester.sg.service.AlertOutside.appShown()
        EcuService.start(this)
        uiRecomposer()?.resumeCompositionFrameClock()
        // it can wait for a model being read: not on this thread
        Thread { runCatching { kg.forester.sg.ui.showCarFrames() } }.start()
    }

    /** What composes this window; a lifecycle-aware one, but it went on composing every card behind the launcher (seen by counting). */
    private fun uiRecomposer() =
        findViewById<android.view.ViewGroup>(android.R.id.content)?.getChildAt(0)?.findViewTreeCompositionContext() as? androidx.compose.runtime.Recomposer

    /** Memory is short (2 GB head units, next to CarPlay and a navigator), or the app has left the screen. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        SsmTrace.log("memory: trim level=$level", keep = true)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) giveMemoryBack(level)
    }

    private fun giveMemoryBack(level: Int) {
        Thread {
            runCatching { kg.forester.sg.ui.trimCarFrames(level) }
            runCatching { kg.forester.sg.ui.trimBoardFrames() }
            runCatching { kg.forester.sg.ui.trimUiCaches() }
            // map tiles, background pictures, the voice model (see MemoryTrim)
            runCatching { kg.forester.sg.ui.MemoryTrim.trim(level) }
            // back on the screen before this thread got to it: the frames must not stay given up
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) kg.forester.sg.ui.showCarFrames()
        }.start()
    }

    override fun onResume() {
        super.onResume()
        kg.forester.sg.ui.SplitScreen.on.value = android.os.Build.VERSION.SDK_INT >= 24 && isInMultiWindowMode
        kg.forester.sg.service.WakeWatch.appOnScreen = true
        kg.forester.sg.data.Updater.onAppResumed(this)
        // again on each return: a phone's own power saving or a dialog's window can leave the flag off
        applyKeepScreenOn(Repo.keepScreenOn.value)
    }

    /** The window's flag and the root view's keepScreenOn both: some phones' firmware drops the window flag
     *  (a screen still went dark on a phone with the setting on, 2026-11-30); the view's is set again from the
     *  view tree on every layout. */
    private fun applyKeepScreenOn(on: Boolean) {
        if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.keepScreenOn = on
    }

    override fun onPause() {
        super.onPause()
        kg.forester.sg.service.WakeWatch.appOnScreen = false
    }

    // Home, recents or another app opened from here: «при пуске двигателя» leaves the driver's app in front
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        kg.forester.sg.service.WakeWatch.userLeft()
    }

    // with background work off, the service (polling, logging) stops once the app leaves the screen
    override fun onStop() {
        super.onStop()
        RunTrail.note("activity: stop")
        kg.forester.sg.service.AlertOutside.appHidden()
        // (the car's screen over Android Auto still shows them)
        if (!Repo.settings.backgroundWork && !isChangingConfigurations && !kg.forester.sg.data.AutoDisplay.session) {
            stopService(android.content.Intent(this, EcuService::class.java))
        }
        // off the screen nothing composes and no frame clock runs: the values are read again when it comes back
        if (!isChangingConfigurations) uiRecomposer()?.pauseCompositionFrameClock()
        // the system says UI_HIDDEN only to a process that drops in priority, and the foreground service keeps this one up
        if (!isChangingConfigurations) giveMemoryBack(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
    }

    override fun onDestroy() {
        // the system's ACC-off cleanup on some units closes the activity: then this is in the log, and a death after it is not ours
        val why = "activity: destroyed, finishing=$isFinishing, config change=$isChangingConfigurations"
        RunTrail.note(why)
        if (!isChangingConfigurations) SsmTrace.log(why, keep = true)
        super.onDestroy()
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    // The head unit brings its bars back after dialogs/app switches; hide them again.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        kg.forester.sg.service.WakeWatch.appFocused = hasFocus
        if (hasFocus) hideSystemBars()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Let the running service pick up GPS once location is granted.
        EcuService.start(this, EcuService.ACTION_START_GPS)
    }
}

/**
 * Every head unit draws on the same canvas of about 1180×660 dp, from its panel's pixels: what it reports about its dpi
 * says nothing (a 2000×1200 at 160 dpi came out smaller than a 7"), a window beside the navigator doesn't change it, it
 * only gets the compact layout. A scale in the settings goes on top, never so far as to lose the wide layout.
 *
 * A phone is that shrink by nature (the whole layout on a 6" screen), so there the scale goes up from it: 100 % =
 * everything on the screen, more = bigger at the cost of room, never so big that the wide layout gives way to the
 * compact one. The text follows the system font size there too (within reason: the cards have fixed room).
 *
 * The sizes of text and targets ([kg.forester.sg.ui.CarTokens]) go with the diagonal the driver told; a phone is held
 * nearer and keeps the tokens of the unknown screen.
 */
@Composable
private fun ScaledDensity(content: @Composable () -> Unit) {
    val scale by Repo.uiScale.collectAsState()
    val inches by Repo.screenInches.collectAsState()
    val textPct by Repo.textScale.collectAsState()
    val base = androidx.compose.ui.platform.LocalDensity.current
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val phone = isPhone(ctx)
    val panel = remember(cfg.screenWidthDp, cfg.screenHeightDp, cfg.densityDpi) { panelPx(ctx) }
    val density = remember(scale, textPct, base, panel, phone, cfg.screenWidthDp, cfg.screenHeightDp, cfg.smallestScreenWidthDp) {
        if (phone) {
            val fit = minOf(cfg.screenWidthDp * base.density / 1180f, cfg.screenHeightDp * base.density / 660f)
            // only in landscape: an upright phone gets the compact panel instead
            val landscape = cfg.screenWidthDp > cfg.screenHeightDp
            val auto = if (landscape && fit < base.density && fit >= base.density * 0.5f) fit else base.density
            val d = auto * scale.coerceAtLeast(100) / 100f
            val widest = if (landscape) cfg.screenWidthDp * base.density / 920f else d
            androidx.compose.ui.unit.Density(minOf(d, widest).coerceAtLeast(auto), base.fontScale.coerceIn(0.85f, 1.3f) * textPct / 100f)
        } else androidx.compose.ui.unit.Density(kg.forester.sg.ui.carDensity(panel.first, panel.second, scale), textPct / 100f)
    }
    val tokens = remember(inches, panel, phone) {
        kg.forester.sg.ui.CarTokens(if (phone) kg.forester.sg.ui.MM_PER_DP_UNKNOWN else kg.forester.sg.ui.carMmPerDp(inches, panel.first, panel.second))
    }
    androidx.compose.runtime.SideEffect { kg.forester.sg.ui.CarScreen.small = tokens.small }
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides density,
        kg.forester.sg.ui.LocalCar provides tokens,
        androidx.compose.material3.LocalTextStyle provides C.palette.fieldStyle(androidx.compose.material3.LocalTextStyle.current),
    ) {
        kg.forester.sg.ui.CarMaterial(content)
    }
}

/** The whole panel in pixels, also with this window beside another one. */
private fun panelPx(ctx: android.content.Context): Pair<Int, Int> {
    val wm = ctx.getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager
    if (android.os.Build.VERSION.SDK_INT >= 30) return wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
    val p = android.graphics.Point()
    @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(p)
    return p.x to p.y
}

private val phoneKnown = kg.forester.sg.ui.OnceKnown<Boolean>()

/**
 * See [kg.forester.sg.ui.isPhoneBy]; once per process, called on the main thread at start. The cheap signs go first:
 * only what looks like a phone by all of them is asked about the head-unit families' packages, directly, not through
 * [kg.forester.sg.service.audio.AudioPlatforms], whose lock the detection thread holds for its probes.
 */
fun isPhone(ctx: android.content.Context): Boolean = phoneKnown.get {
    val app = ctx.applicationContext
    val cfg = app.resources.configuration
    val display = app.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY)
    val size = android.graphics.Point()
    @Suppress("DEPRECATION") display.getRealSize(size)
    val turned = display.rotation.let { it == android.view.Surface.ROTATION_90 || it == android.view.Surface.ROTATION_270 }
    val small = cfg.smallestScreenWidthDp < 600
    val telephony = app.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEPHONY)
    val naturalLandscape = (size.x > size.y) != turned
    val family = if (small && telephony && !naturalLandscape) kg.forester.sg.service.audio.quickFamily(app) else kg.forester.sg.service.audio.GENERIC
    kg.forester.sg.ui.isPhoneBy(family, telephony, cfg.smallestScreenWidthDp, naturalLandscape)
}

/** Phone menu: all screens in a pop-up list (the compact panel has no side rail). */
@Composable
private fun PhoneMenu(onClose: () -> Unit, onSelect: (Screen) -> Unit) {
    var exit by remember { mutableStateOf(false) }
    if (exit) kg.forester.sg.ui.ExitDialog { exit = false; onClose() }
    val car = kg.forester.sg.ui.LocalCar.current
    Box(
        Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(onClick = onClose),
    ) {
        Column(
            Modifier.align(Alignment.TopStart).padding(top = 56.dp, start = 10.dp)
                .width(car.label.value.dp * 8f + 60.dp).clip(RoundedCornerShape(16.dp)).background(C.Sheet)
                .border(1.dp, C.Border, RoundedCornerShape(16.dp)).padding(vertical = 6.dp)
                .verticalScroll(androidx.compose.foundation.rememberScrollState()),
        ) {
            visibleScreens().forEach { s ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = car.tap).tapClickable { onSelect(s) }.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(s.icon, null, tint = C.Sub, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(14.dp))
                    T(s.title, car.label, maxLines = 1)
                }
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).height(1.dp).background(C.Border))
            Row(
                Modifier.fillMaxWidth().heightIn(min = car.tap).tapClickable { exit = true }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Lucide.Power, null, tint = C.Sub, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(14.dp))
                T(kg.forester.sg.data.I18n.pick("Выход", "Exit"), car.label, maxLines = 1)
            }
        }
    }
}

@Composable
fun App() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var screen by androidx.compose.runtime.saveable.rememberSaveable(stateSaver = ScreenSaver) {
        // where the driver left it; the first time the Home screen (it used to be Расход unless the app was the launcher)
        mutableStateOf(screenRestored(Repo.settings.lastScreen)?.takeIf { it != Screen.Settings } ?: Screen.Home)
    }
    LaunchedEffect(screen) { Repo.settings.lastScreen = screen.name; kg.forester.sg.service.AudioWatch.screen = screen.name }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { kg.forester.sg.service.AudioWatch.screen = "-" } }
    // Back goes to the Home screen first; as the home app we never close ourselves.
    val menuShown = visibleScreens()
    // home, or the first in the menu with Главная hidden
    val backTo = Screen.valueOf(kg.forester.sg.data.NavMenu.backTarget(Screen.Home.name, menuShown.map { it.name }))
    androidx.activity.compose.BackHandler(enabled = screen != backTo || kg.forester.sg.ui.isDefaultHome(ctx)) {
        screen = backTo
    }
    // Back on «Настройки», from any of its tabs: to the screen the driver came from (uxfix #12). Registered after the
    // one above, so it is asked first
    var beforeSettings by remember { mutableStateOf<Screen?>(null) }
    LaunchedEffect(screen) { if (screen != Screen.Settings) beforeSettings = screen }
    androidx.activity.compose.BackHandler(enabled = screen == Screen.Settings) {
        screen = Screen.valueOf(kg.forester.sg.data.SettingsBack.target(beforeSettings?.name, menuShown.map { it.name }, backTo.name))
    }
    // hidden in the editor while it was showing, or at the start: to the first visible. Voice and links still go to a hidden one
    val navMenu by Repo.navMenu.collectAsState()
    LaunchedEffect(navMenu) {
        kg.forester.sg.data.NavMenu.afterHiding(screen.name, menuShown.map { it.name })?.let { screen = Screen.valueOf(it) }
    }
    val voiceNav by kg.forester.sg.service.Voice.navigate.collectAsState()
    LaunchedEffect(voiceNav) {
        voiceNav?.second?.let {
            screen = when (it) {
                kg.forester.sg.service.VoiceTarget.HOME -> Screen.Home
                kg.forester.sg.service.VoiceTarget.DRIVE -> Screen.Drive
                kg.forester.sg.service.VoiceTarget.FUEL -> Screen.Fuel
                kg.forester.sg.service.VoiceTarget.GEARBOX ->
                    if (Repo.settings.gearbox == "mt" || kg.forester.sg.data.CarKind.other.value) screen else Screen.Gearbox
                kg.forester.sg.service.VoiceTarget.BATTERY -> Screen.Battery
                kg.forester.sg.service.VoiceTarget.DTC -> Screen.Dtc
                kg.forester.sg.service.VoiceTarget.MEDIA -> Screen.Media
            }
        }
    }
    // a write into the ECU was cut off: the app opens on it, whatever it was left at
    val unfinished by kg.forester.sg.ecuflash.EcuFlash.pending.collectAsState()
    LaunchedEffect(unfinished) { if (unfinished) screen = Screen.Roms }
    val opened by Repo.openScreen.collectAsState()
    LaunchedEffect(opened) { opened?.let { (_, name) -> screenRestored(name)?.let { screen = it } } }
    kg.forester.sg.ui.ThemeSizes()
    // one for the app's life on the screen: only its "known" is read out here, the strip reads the rest
    val mini = remember { kg.forester.sg.ui.MiniPlayerState.shared }
    // a look at the other players' sessions every 2 s is for the strip on the screen: none of it behind the launcher
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    // and only with «Медиа» on in «Дополнениях» (L5)
    val mediaOn = kg.forester.sg.addons.Addons.state.collectAsState().value.on.contains(kg.forester.sg.addons.AddonCatalog.MEDIA)
    LaunchedEffect(mini, owner, mediaOn) {
        if (mediaOn) owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { mini.run(ctx) }
    }
    val miniWhere by Repo.miniPlayer.collectAsState()
    // a theme the app was closed under in «Конструктор темы»: offered back once, parked
    kg.forester.sg.ui.ThemeDraftPrompt()
    // another theme asked for while the unsaved one waits: continue it, let it go, or neither
    kg.forester.sg.ui.ThemeOpenAsk()
    // «Днём и ночью»: the pair switched by the unit's night mode or the sun
    kg.forester.sg.ui.DayNightRunner()
    // the theme sheet's pictures: the folder known, those of themes gone removed
    val thumbsCtx = androidx.compose.ui.platform.LocalContext.current
    remember { kg.forester.sg.ui.ThemeThumbs.init(thumbsCtx) }
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier.fillMaxSize().themeBackdrop(C.palette, C.flat).windowInsetsPadding(WindowInsets.displayCutout) // the background under the cutout, the content beside it
    ) {
        // «Конструктор темы» in place of the app: the app is drawn in its preview, once
        if (kg.forester.sg.ui.ThemeEditor.session != null) {
            kg.forester.sg.ui.ThemeEditorPage(wide = maxWidth >= 900.dp) { name -> AppPreview(screenRestored(name) ?: Screen.Home) }
            return@BoxWithConstraints
        }
        // Split screen next to the navigator: switch to the compact driver layout instead of squeezing.
        // Narrow: split screen next to the navigator on the head unit, or a phone held upright.
        if (maxWidth < 900.dp) {
            var menu by remember { mutableStateOf(false) }
            val phone = isPhone(ctx)
            // the driver's panel first, whatever was open in the wide layout; a screen only when asked for from the menu
            var picked by androidx.compose.runtime.saveable.rememberSaveable(stateSaver = ScreenSaver) { mutableStateOf(Screen.Home) }
            // Back from a screen picked in a narrow window goes to the driver's panel; the App's own handler would only set
            // `screen`, which nothing here shows, and leave this one on the screen
            androidx.activity.compose.BackHandler(enabled = picked != Screen.Home) { picked = Screen.Home; screen = Screen.Home }
            LaunchedEffect(opened) { opened?.let { (_, name) -> screenRestored(name)?.let { picked = it } } }
            // a screen with the «Плеер» card on keeps the strip away; the driver's panel has no such card
            val narrowCard = kg.forester.sg.ui.playerCardOnScreen(if (!phone && picked != Screen.Home) picked.name else "")
            val narrowSlot = kg.forester.sg.service.miniSlot(miniWhere, onMedia = !phone && picked == Screen.Media, editingFree = false, shown = mini.known,
                playerCard = narrowCard)
            Column(Modifier.fillMaxSize()) {
                if (narrowSlot == kg.forester.sg.service.MiniSlot.TOP) kg.forester.sg.ui.MiniPlayerStrip(mini) { picked = Screen.Media; screen = Screen.Media }
                Box(Modifier.weight(1f)) {
                    if (!phone && picked != Screen.Home) NarrowScreen(picked) { menu = true }
                    else kg.forester.sg.ui.CompactScreen(kg.forester.sg.ui.compactChrome(phone)) { menu = true }
                }
                if (narrowSlot == kg.forester.sg.service.MiniSlot.BOTTOM) kg.forester.sg.ui.MiniPlayerStrip(mini) { picked = Screen.Media; screen = Screen.Media }
            }
            if (menu) PhoneMenu(onClose = { menu = false }) { s ->
                menu = false
                screen = s
                // a phone turns on its side for a full screen, which is laid out for landscape; a head unit's window stays
                if (phone && s != Screen.Home) (ctx as? android.app.Activity)?.requestedOrientation =
                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else picked = s
            }
            kg.forester.sg.ui.VoiceToast(Modifier.align(Alignment.TopCenter).padding(top = 40.dp))
            DriverOverlays()
            return@BoxWithConstraints
        }
        // the screen's own background from its look (Главная, Мой экран, Динамика), under everything else
        kg.forester.sg.ui.ScreenWallpaper(lookBoard(screen), Modifier.fillMaxSize())
        val navPos by Repo.navPosition.collectAsState()
        // the tap shows at once: this frame has the button lit, the next one composes the new screen, whatever it weighs
        var shownScreen by remember { mutableStateOf(screen) }
        LaunchedEffect(screen) {
            if (shownScreen != screen) {
                androidx.compose.runtime.withFrameNanos { }
                shownScreen = screen
            }
        }
        val content: @Composable (Modifier) -> Unit = { m ->
            Box(m.carouselSwipe(screen) { screen = it }) {
                ScreenBody(shownScreen)
            }
        }
        // editing a free layout: the bottom bar's room goes to the area, so the grid keeps its scale under the edit bar
        val freeEditing by Repo.freeEditing.collectAsState()
        // the «Плеер» card on the board shown (Главная, Динамика, Мой экран) is the player already: no strip under it
        val playerCard = kg.forester.sg.ui.playerCardOnScreen(screen.name)
        // one panel over the whole screen (a list or a board of «Датчики»): no menu and no strip either
        val whole by Repo.panelWhole.collectAsState()
        val slot = kg.forester.sg.service.miniSlot(miniWhere, screen == Screen.Media, freeEditing || whole, mini.known, playerCard = playerCard)
        val openMedia = { screen = Screen.Media }
        val logOpen by Repo.logOpen.collectAsState()
        val logBare = rememberLogBare()
        when (navPos) {
            "top", "bottom" -> Column(Modifier.fillMaxSize().topPanel(!logBare).padding(10.dp)) {
                if (!logBare) { TopBar(screen, logo = true); Spacer(Modifier.height(8.dp)) }
                if (navPos == "top" && !whole) { NavBar(screen) { screen = it }; Spacer(Modifier.height(8.dp)) }
                if (slot == kg.forester.sg.service.MiniSlot.TOP) kg.forester.sg.ui.MiniPlayerSlot(mini, 8.dp, above = false, openMedia)
                content(Modifier.weight(1f))
                if (slot == kg.forester.sg.service.MiniSlot.BOTTOM) kg.forester.sg.ui.MiniPlayerSlot(mini, 8.dp, above = true, openMedia)
                if (logOpen) LogAlert(8.dp) else if (!freeEditing) { Spacer(Modifier.height(8.dp)); BottomBar() }
                if (navPos == "bottom" && !whole) { Spacer(Modifier.height(8.dp)); NavBar(screen) { screen = it } }
            }
            // a slanted rail's straight edge lies against the screen's side, so on that side there's no margin
            else -> Row(Modifier.fillMaxSize().topPanel(!rememberHeaderHidden(screen, navPos), logoRight = navPos == "right").padding(start = if (C.palette.navSlant && navPos != "right" && !whole) 0.dp else 10.dp, top = 10.dp, end = if (C.palette.navSlant && navPos == "right" && !whole) 0.dp else 10.dp, bottom = 10.dp)) {
                if (navPos != "right" && !whole) { NavRail(screen) { screen = it }; Spacer(Modifier.width(10.dp)) }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    // a theme's header «скрыта на экранах с приборами»: the boards get its height, the clock is in the rail
                    if (!rememberHeaderHidden(screen, navPos)) { TopBar(screen, logo = false); Spacer(Modifier.height(10.dp)) }
                    if (slot == kg.forester.sg.service.MiniSlot.TOP) kg.forester.sg.ui.MiniPlayerSlot(mini, 10.dp, above = false, openMedia)
                    content(Modifier.weight(1f))
                    if (slot == kg.forester.sg.service.MiniSlot.BOTTOM) kg.forester.sg.ui.MiniPlayerSlot(mini, 10.dp, above = true, openMedia)
                    if (logOpen) LogAlert(10.dp) else if (!freeEditing) { Spacer(Modifier.height(10.dp)); BottomBar() }
                }
                if (navPos == "right" && !whole) { Spacer(Modifier.width(10.dp)); NavRail(screen) { screen = it } }
            }
        }
        kg.forester.sg.ui.VoiceToast(Modifier.align(Alignment.TopCenter).padding(top = 14.dp))
        kg.forester.sg.ui.VoiceOrb()
        DriverOverlays(floating = false)
    }
}

/**
 * The wide layout with [screen] in it, as the theme editor's preview: the menu where it is, the header, the screen with its
 * background, the bottom bar. Nothing in it leads anywhere: the editor lets no tap through.
 */
@Composable
internal fun AppPreview(screen: Screen) {
    val navPos by Repo.navPosition.collectAsState()
    Box(Modifier.fillMaxSize().themeBackdrop(C.palette, C.flat)) {
        kg.forester.sg.ui.ScreenWallpaper(lookBoard(screen), Modifier.fillMaxSize())
        when (navPos) {
            "top", "bottom" -> Column(Modifier.fillMaxSize().topPanel(true).padding(10.dp)) {
                TopBar(screen, logo = true)
                Spacer(Modifier.height(8.dp))
                if (navPos == "top") { NavBar(screen) {}; Spacer(Modifier.height(8.dp)) }
                Box(Modifier.weight(1f)) { ScreenBody(screen) }
                Spacer(Modifier.height(8.dp)); BottomBar()
                if (navPos == "bottom") { Spacer(Modifier.height(8.dp)); NavBar(screen) {} }
            }
            else -> Row(Modifier.fillMaxSize().topPanel(!rememberHeaderHidden(screen, navPos), logoRight = navPos == "right").padding(start = if (C.palette.navSlant && navPos != "right") 0.dp else 10.dp, top = 10.dp, end = if (C.palette.navSlant && navPos == "right") 0.dp else 10.dp, bottom = 10.dp)) {
                if (navPos != "right") { NavRail(screen) {}; Spacer(Modifier.width(10.dp)) }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    if (!rememberHeaderHidden(screen, navPos)) { TopBar(screen, logo = false); Spacer(Modifier.height(10.dp)) }
                    Box(Modifier.weight(1f)) { ScreenBody(screen) }
                    Spacer(Modifier.height(10.dp)); BottomBar()
                }
                if (navPos == "right") { Spacer(Modifier.width(10.dp)); NavRail(screen) {} }
            }
        }
    }
}

/**
 * No header on [screen]: a theme's «скрыта на экранах с приборами» on Главная, Мой экран and Динамика, beside a side menu
 * (its top takes the clock); with the menu above or below there is no place for the clock, and the header stays.
 */
internal fun headerHidden(screen: Screen, navPos: String) =
    C.palette.headerHidden && lookBoard(screen) != null && navPos != "top" && navPos != "bottom"

/** [headerHidden], and «Check Engine» off: while the units report codes the header is back, with its amber engine. */
@Composable
private fun rememberHeaderHidden(screen: Screen, navPos: String): Boolean =
    rememberLogBare() || headerHidden(screen, navPos) && !kg.forester.sg.ui.rememberCheckEngineShown()

/** No header over an open log, whatever the menu's place; the turbo cooling down brings it back, its countdown is there. */
@Composable
private fun rememberLogBare(): Boolean {
    val open by Repo.logOpen.collectAsState()
    if (!open) return false
    val guard = Repo.guard.collectAsState()
    val cooling by remember { androidx.compose.runtime.derivedStateOf { guard.value.cooldownSec > 0 } }
    return !cooling
}

/** Under an open log there is no bottom bar, but a warning still takes its place while it lasts. */
@Composable
private fun LogAlert(gap: androidx.compose.ui.unit.Dp) {
    val alert by kg.forester.sg.service.Alerts.current.collectAsState()
    alert?.let { Spacer(Modifier.height(gap)); kg.forester.sg.ui.AlertInBottomBar(it) }
}

/** The board whose look ([kg.forester.sg.data.BoardLook]) [s] is drawn in; null for the screens of their own. */
private fun lookBoard(s: Screen): String? = when (s) {
    Screen.Home -> "homeTiles"
    Screen.Mine -> "myTiles"
    Screen.Drive -> "driveTiles"
    else -> null
}

/** [screen]'s content; [wallpaper] false where its background isn't drawn under it (the narrow window). */
@Composable
private fun ScreenBody(screen: Screen, wallpaper: Boolean = true) {
    when (screen) {
        // the screens of the car's values dimmed while those are the last ones and not of now (DimStale). Not «Ошибки»,
        // «Лог» (its values dim on their own) and «Замеры»: what they show was measured and kept
        Screen.Home -> Box {
            kg.forester.sg.ui.ProvideLook("homeTiles", wallpaper) { kg.forester.sg.ui.DimStale { HomeScreen() } }
            kg.forester.sg.ui.DiagonalPrompt()
            kg.forester.sg.ui.LampNote()
        }
        Screen.Mine -> kg.forester.sg.ui.ProvideLook("myTiles", wallpaper) { kg.forester.sg.ui.DimStale { kg.forester.sg.ui.MyScreen() } }
        Screen.Drive -> kg.forester.sg.ui.ProvideLook("driveTiles", wallpaper) { kg.forester.sg.ui.DimStale { kg.forester.sg.ui.DriveScreen() } }
        // the text's floor, and the player's own controls, which keep their sizes and places at a glance
        Screen.Media -> kg.forester.sg.ui.Parked(tap = 48.dp) { kg.forester.sg.ui.MediaScreen() }
        // the catalog read parked; the players are full-screen dialogs of their own
        Screen.Video -> kg.forester.sg.ui.Parked { kg.forester.sg.ui.VideoScreen() }
        Screen.Fuel -> kg.forester.sg.ui.Parked { kg.forester.sg.ui.DimStale { FuelScreen() } }
        Screen.Gearbox -> kg.forester.sg.ui.Parked { kg.forester.sg.ui.DimStale { kg.forester.sg.ui.TransmissionScreen() } }
        Screen.Battery -> kg.forester.sg.ui.Parked { kg.forester.sg.ui.DimStale { kg.forester.sg.ui.BatteryScreen() } }
        Screen.Dtc -> kg.forester.sg.ui.Parked { DtcScreen() }
        Screen.Sensors -> kg.forester.sg.ui.Parked { kg.forester.sg.ui.DimStale { kg.forester.sg.ui.SensorsScreen() } }
        Screen.Perf -> kg.forester.sg.ui.PerfScreen()
        Screen.Health -> kg.forester.sg.ui.Parked { kg.forester.sg.ui.DimStale { kg.forester.sg.ui.HealthScreen() } }
        Screen.Log -> kg.forester.sg.ui.Parked { LogScreen() }
        Screen.Roms -> kg.forester.sg.ui.Parked { kg.forester.sg.ui.RomScreen() }
        Screen.Apps -> kg.forester.sg.ui.Parked { kg.forester.sg.ui.AppsScreen() }
        Screen.Settings -> kg.forester.sg.ui.Parked { SettingsScreen() }
    }
}

/** A screen picked from the menu in a window too narrow for the wide layout (next to the navigator, or held upright). */
@Composable
private fun NarrowScreen(screen: Screen, onMenu: () -> Unit) {
    val car = kg.forester.sg.ui.LocalCar.current
    Column(Modifier.fillMaxSize().padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(car.tap).clip(RoundedCornerShape(10.dp)).background(C.CardHi).tapClickable(onClick = onMenu),
                contentAlignment = Alignment.Center,
            ) { Icon(Lucide.Menu, "Меню", tint = C.Text, modifier = Modifier.size(24.dp)) }
            Spacer(Modifier.width(12.dp))
            T(screen.title, car.label, weight = FontWeight.Bold, maxLines = 1)
        }
        Spacer(Modifier.height(8.dp))
        // the screens are laid out for the wide canvas: smaller here, but whole, until the window is wide again
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            val base = androidx.compose.ui.platform.LocalDensity.current
            val narrow = androidx.compose.ui.unit.Density(base.density * maxWidth.value / 980f, base.fontScale)
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides narrow) {
                // no screen background in the narrow window (App draws it only in the wide one): the cards stay solid
                ScreenBody(screen, wallpaper = false)
            }
        }
    }
}

/**
 * «Карусель»: a sideways swipe on the screen goes to the next (left) or previous (right) of the screens picked in the
 * settings, round and round; dots at the bottom show where in the round the driver is. The gesture is watched in the
 * Final pass and decided by [kg.forester.sg.ui.CarouselGesture]: a move a child consumed first (sliders, 3D models, a
 * scrolled row) leaves it to the child; past the claim distance sideways the carousel consumes the rest, which cancels
 * the tap of the card or gauge under the finger (the parent is first in the Final pass). Not while a free layout is
 * edited: a sideways drag there moves or resizes a card.
 */
@Composable
private fun Modifier.carouselSwipe(screen: Screen, go: (Screen) -> Unit): Modifier {
    val names by Repo.carousel.collectAsState()
    val editing by Repo.freeEditing.collectAsState()
    // the screens there are: no АКПП on a manual or on another make, no switched-off ones. Hiding from the menu leaves it in the round picked
    val visible = availableScreens()
    val round = names.mapNotNull { n -> Screen.entries.firstOrNull { it.name == n } }.filter { it in visible }
    if (round.size < 2 || screen !in round || editing) return this
    val density = androidx.compose.ui.platform.LocalDensity.current
    val threshold = with(density) { 110.dp.toPx() }
    val claim = with(density) { 28.dp.toPx() }
    val i = round.indexOf(screen)
    return this
        .pointerInput(round, screen) {
            val final = androidx.compose.ui.input.pointer.PointerEventPass.Final
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = final)
                val g = kg.forester.sg.ui.CarouselGesture(claim, threshold)
                while (true) {
                    val ev = awaitPointerEvent(final)
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!c.pressed) {
                        if (g.claimed) ev.changes.forEach { it.consume() }
                        val dir = g.up(c.position.x - c.previousPosition.x, c.position.y - c.previousPosition.y)
                        if (dir != 0) go(round[(i + dir + round.size) % round.size])
                        break
                    }
                    val fingers = ev.changes.count { it.pressed }
                    val ours = g.move(c.position.x - c.previousPosition.x, c.position.y - c.previousPosition.y, c.isConsumed, fingers)
                    if (ours) ev.changes.forEach { it.consume() }
                }
            }
        }
        .drawWithContent {
            drawContent()
            // where in the round we are: small dots at the bottom middle
            val r = 3.5.dp.toPx()
            val gap = 14.dp.toPx()
            val x0 = size.width / 2 - gap * (round.size - 1) / 2
            round.indices.forEach { k ->
                drawCircle(if (k == i) C.Hair.copy(alpha = 0.85f) else C.Hair.copy(alpha = 0.25f), r,
                    androidx.compose.ui.geometry.Offset(x0 + k * gap, size.height - r - 2.dp.toPx()))
            }
        }
}

/** The menu: what there is, in the driver's order, without what he hid. */
@Composable
private fun visibleScreens(): List<Screen> {
    val there = availableScreens()
    val menu by Repo.navMenu.collectAsState()
    return kg.forester.sg.data.NavMenu.visible(menu, Screen.entries.map { it.name }).mapNotNull { n -> there.firstOrNull { it.name == n } }
}

/** A manual gearbox has no transmission unit, so no АКПП screen. */
@Composable
internal fun availableScreens(): List<Screen> {
    Repo.carVersion.collectAsState().value
    Repo.featureVersion.collectAsState().value
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var list = Screen.entries.toList()
    if (Repo.settings.gearbox == "mt") list = list - Screen.Gearbox
    // another make: the АКПП screen reads Subaru's transmission unit (SSM), which it doesn't have
    if (kg.forester.sg.data.CarKind.other.collectAsState().value) list = list - Screen.Gearbox
    // Media drives any player (Yandex Music, VK…) through its media session, radio only on FYT head units
    if (isPhone(ctx)) list = list - Screen.Apps // the app launcher is for head units
    val s = Repo.settings
    if (!s.feature("sensors")) list = list - Screen.Sensors
    if (!s.feature("perf")) list = list - Screen.Perf
    if (!s.feature("health")) list = list - Screen.Health
    if (!s.feature("mine")) list = list - Screen.Mine
    if (!s.feature("video")) list = list - Screen.Video
    // the screens of the add-ons switched off (Настройки → «Дополнения»): the menu keeps their place for when they are back
    kg.forester.sg.addons.Addons.state.collectAsState().value
    list = list.filter { kg.forester.sg.addons.Addons.screenAllowed(it.name) }
    return list
}

@Composable
private fun NavRail(current: Screen, onSelect: (Screen) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val shortcuts by kg.forester.sg.data.Shortcuts.list.collectAsState()
    val scroll = androidx.compose.foundation.rememberScrollState()
    // The logo in the corner, the scrolling area below it; fades hint that more buttons are above/below.
    val car = kg.forester.sg.ui.LocalCar.current
    var editor by remember { mutableStateOf(false) }
    if (editor) kg.forester.sg.ui.MenuEditorDialog { editor = false }
    val openEditor = { editor = true }
    val navPos by Repo.navPosition.collectAsState()
    val side = if (navPos == "right") kg.forester.sg.ui.SlantSide.RIGHT else kg.forester.sg.ui.SlantSide.LEFT
    val looks by kg.forester.sg.data.BoardLooks.flow().collectAsState()
    val wall = lookBoard(current)?.let { looks[it]?.hasBg } == true
    // over a screen's picture the rail gets a veil of the theme's ground, or its names would sit on whatever the picture has
    // (under the header's strip, which has its own ground)
    val veilFrom = if (rememberHeaderHidden(current, navPos)) 0.dp else headerHeight(car) + PANEL_FOOT
    val veil = if (wall) Modifier.drawBehind {
        val y = veilFrom.toPx()
        drawRect(C.palette.bg.copy(alpha = 0.8f), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Size(size.width, size.height - y))
    } else Modifier
    Box(Modifier.width(railWidth(car)).fillMaxHeight().then(veil).chromeLayer()) {
        val screens = visibleScreens()
        // «Настройки» stays at the foot of the rail whatever the scroll: the way out of the layout is never lost
        val pinned = Screen.Settings.takeIf { it in screens }
        val scrolled = screens.filter { it != pinned }
        // the tap token stays whatever the height: 13 buttons fit no real screen, so the list scrolls under the pinned one
        val itemH = car.tap
        Column(Modifier.fillMaxSize()) {
            // the header hidden: the clock and the link here, as tall as they need
            val noHeader = rememberHeaderHidden(current, navPos)
            Box(Modifier.fillMaxWidth().then(if (noHeader) Modifier.heightIn(min = headerHeight(car)) else Modifier.height(headerHeight(car))),
                contentAlignment = Alignment.Center) {
                if (noHeader) RailTop(railWidth(car))
                else if (C.palette.railLabels) kg.forester.sg.ui.BrandLogo(Modifier.size(width = 86.dp, height = 46.dp))
                else kg.forester.sg.ui.BrandLogo(Modifier.size(width = 64.dp, height = 34.dp))
            }
            Spacer(Modifier.height(10.dp))
            // the ends fade out by mask: the header's blue light spills over the top of the list, and a band of the rail's own
            // colour stood there as a dark square. A weak unit over a screen's background: no fade at all, as before
            val masked = !(wall && C.flat)
            val above by remember(scroll) { androidx.compose.runtime.derivedStateOf { scroll.value > 0 } }
            val below by remember(scroll) { androidx.compose.runtime.derivedStateOf { scroll.value < scroll.maxValue } }
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).navBarFill().then(
                if (masked && (above || below)) with(density) { Modifier.fadeEnds(above, below, 28.dp.toPx(), 36.dp.toPx()) } else Modifier,
            )) {
                // the calm items (CalmRailItem: pill, gap, a line of name) sized so a list that scrolls ends across an icon
                val calm = C.palette.calm && C.palette.activeFill == null && !C.palette.navSlant
                val listH = if (!calm) itemH else kg.forester.sg.ui.Ui.railPeekHeight(
                    maxHeight, scrolled.size + shortcuts.size, maxOf(itemH, 12.dp + CALM_PILL_H + if (C.palette.railLabels) 4.dp + car.secondary.asDp() * 1.2f else 0.dp),
                    RAIL_GAP.dp, extra = 6.dp + RAIL_GAP.dp + if (shortcuts.isNotEmpty()) 9.dp + RAIL_GAP.dp else 0.dp,
                )
                Column(
                    Modifier.fillMaxSize().verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(RAIL_GAP.dp),
                ) {
                    scrolled.forEach { s ->
                        RailItem(s.icon, s.title, s == current, minHeight = listH, onLong = openEditor, inScroll = true, side = side) { onSelect(s) }
                    }
                    if (shortcuts.isNotEmpty()) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp).height(1.dp).background(C.Border))
                        shortcuts.forEach { sc ->
                            RailItem(kg.forester.sg.data.Shortcuts.icon(sc.icon), sc.label, false, accent = true, minHeight = listH, side = side) {
                                kg.forester.sg.data.Shortcuts.launch(ctx, sc)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            // the header hidden: the theme and the way out at the foot, above «Настройки»
            if (noHeader) RailFoot(railWidth(car))
            if (pinned != null) Column(Modifier.navBarFill()) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp).height(1.dp).background(C.Border))
                RailItem(pinned.icon, pinned.title, pinned == current, minHeight = itemH, onLong = openEditor, side = side) { onSelect(pinned) }
            }
        }
    }
}

private fun railShape(side: kg.forester.sg.ui.SlantSide) = if (C.palette.navSlant) kg.forester.sg.ui.slantShape(RAIL_LEAN, side) else RoundedCornerShape(14.dp)

/** How far a slanted item leans: its text stays inside. */
private val RAIL_LEAN = 6.dp

/** The air a slanted item leaves between its label and its edges. */
private val SLANT_AIR = 3.dp

/** The gap between the rail's buttons. */
private const val RAIL_GAP = 3

/** How far the rail's fade reaches at its ends: the selected item stays clear of it. */
private val RAIL_FADE = 36.dp

/** Horizontal navigation for the top/bottom positions; scrolls when there are many buttons. */
@Composable
private fun NavBar(current: Screen, onSelect: (Screen) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val shortcuts by kg.forester.sg.data.Shortcuts.list.collectAsState()
    val scroll = androidx.compose.foundation.rememberScrollState()
    val car = kg.forester.sg.ui.LocalCar.current
    var editor by remember { mutableStateOf(false) }
    if (editor) kg.forester.sg.ui.MenuEditorDialog { editor = false }
    Box(
        Modifier.fillMaxWidth().height(maxOf(62.dp, car.tap)).clip(kg.forester.sg.ui.Rounded).background(C.palette.navBar ?: C.Card)
            .border(1.dp, C.Border, kg.forester.sg.ui.Rounded)
    ) {
        Row(
            Modifier.fillMaxSize().horizontalScroll(scroll).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            visibleScreens().forEach { s ->
                Box(Modifier.width(railWidth(car))) { RailItem(s.icon, s.title, s == current, minHeight = maxOf(56.dp, car.tap - 6.dp), onLong = { editor = true }) { onSelect(s) } }
            }
            if (shortcuts.isNotEmpty()) {
                Box(Modifier.padding(horizontal = 6.dp).width(1.dp).height(34.dp).background(C.Border))
                shortcuts.forEach { sc ->
                    Box(Modifier.width(railWidth(car))) {
                        RailItem(kg.forester.sg.data.Shortcuts.icon(sc.icon), sc.label, false, accent = true, minHeight = maxOf(56.dp, car.tap - 6.dp)) {
                            kg.forester.sg.data.Shortcuts.launch(ctx, sc)
                        }
                    }
                }
            }
        }
        if (scroll.value > 0) {
            Box(Modifier.fillMaxHeight().width(28.dp).align(Alignment.CenterStart)
                .background(Brush.horizontalGradient(listOf(C.palette.navBar ?: C.Card, Color.Transparent))))
        }
        if (scroll.value < scroll.maxValue) {
            Box(Modifier.fillMaxHeight().width(36.dp).align(Alignment.CenterEnd)
                .background(Brush.horizontalGradient(listOf(Color.Transparent, C.palette.navBar ?: C.Card))))
        }
    }
}

/**
 * The side rail: as wide as the longest screen's name needs ([railNatural]), times an own theme's «Ширина меню»; never
 * narrower than a finger's tap.
 */
private fun railWidth(car: kg.forester.sg.ui.CarTokens) =
    C.palette.railScale.let { k -> if (k == 1f) railNatural(car) else maxOf(railNatural(car) * k, car.tap + 4.dp) }

/** The side rail: as wide as the longest screen's name («Приложения») in the secondary size. */
private fun railNatural(car: kg.forester.sg.ui.CarTokens) =
    // a theme's narrow rail of icons alone: the tap's width, the boards get the rest
    if (!C.palette.railLabels) maxOf(80.dp, car.tap + 12.dp)
    // a slanted item's face is wider and its shape takes more of the room: the longest name must not reach the least size and go to «…»
    else if (C.palette.navSlant) maxOf(96.dp, car.secondary.value.dp * 6.1f * Repo.textScale.value / 100f) + 22.dp
    else maxOf(96.dp, car.secondary.value.dp * 5.6f * Repo.textScale.value / 100f) + if (C.palette.race) 12.dp else 0.dp

/** The header's strip (ui/HeaderPanel.kt): from the screen's top edge past the outer margin to a little under the header. */
@Composable
private fun Modifier.topPanel(shown: Boolean, logoRight: Boolean = false): Modifier =
    headerPanel(10.dp + headerHeight(kg.forester.sg.ui.LocalCar.current) + PANEL_FOOT, shown, logoRight)
private val PANEL_FOOT = 4.dp

/** The top bar: the car's name in the label size over its line in the secondary one; 60 dp was enough on 10". */
private fun headerHeight(car: kg.forester.sg.ui.CarTokens) = maxOf(60.dp, car.tap, (car.label.value + car.secondary.value).dp * 1.2f + 4.dp)

/**
 * A screen's button: icon over its name, [minHeight] tall (the tap token in the side rail, about the size of a
 * fingertip pressed on a moving car; a list taller than the screen scrolls).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RailItem(
    icon: ImageVector, title: String, selected: Boolean, accent: Boolean = false,
    minHeight: androidx.compose.ui.unit.Dp = kg.forester.sg.ui.LocalCar.current.tap, onLong: (() -> Unit)? = null, inScroll: Boolean = false,
    side: kg.forester.sg.ui.SlantSide = kg.forester.sg.ui.SlantSide.BAR, onClick: () -> Unit,
) {
    val car = kg.forester.sg.ui.LocalCar.current
    // the «Приборная панель» menu: a tonal pill behind the icon, no frame and no glow (the solid themes keep theirs)
    if (C.palette.calm && C.palette.activeFill == null && !C.palette.navSlant) {
        CalmRailItem(icon, title, selected, accent, minHeight, onLong, inScroll, onClick)
        return
    }
    val shape = railShape(side)
    val slant = C.palette.navSlant
    val lean = RAIL_LEAN.value * 2f
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    Column(
        (if (inScroll) Modifier.keepInView(selected, RAIL_FADE) else Modifier).fillMaxWidth().heightIn(min = minHeight)
            .then(if (selected) Modifier.activeHalo(12.dp) else Modifier)
            .clip(shape)
            .then(if (selected) Modifier.activeGlow() else Modifier)
            .background(if (selected) C.activeFill(C.Purple.copy(alpha = 0.3f)) else C.palette.navItem ?: Color.Transparent)
            .then(if (selected) Modifier.border(1.dp, C.activeEdge(C.Purple), shape) else Modifier)
            .then(
                if (onLong == null) Modifier.tapClickable(onClick = onClick)
                else Modifier.combinedClickable(
                    onClick = { kg.forester.sg.service.TapSound.tap(); onClick() },
                    // the menu's editor; a screen's button also says so with the finger
                    onLongClick = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); onLong() },
                ),
            )
            .padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = if (selected) C.activeText(C.Violet) else C.navText(if (accent) C.Blue else C.Sub),
            modifier = (if (slant) Modifier.offset(x = kg.forester.sg.ui.slantIconShift(side, lean).dp) else Modifier).size(24.dp))
        Spacer(Modifier.height(2.dp))
        kg.forester.sg.ui.FitText(
            title, car.secondary,
            // the label sits low in the item, where the slant has moved it sideways: its room is what the shape leaves there
            if (slant) kg.forester.sg.ui.slantLabelInsets(side, lean).let { (start, end) -> Modifier.fillMaxWidth().padding(start = start.dp + SLANT_AIR, end = end.dp + SLANT_AIR) }
            else Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            if (selected) C.activeText(C.Text) else C.navText(C.Sub),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

/**
 * A menu item of the calm themes (specs/design-v2.md A3): the selected one a tonal pill behind its icon, the icon in the
 * accent and its name in the text colour, a little heavier; the idle ones quiet, on a plate of their own where the theme
 * puts them on plates. Without names (the theme's narrow rail) the icon alone, its name for TalkBack.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun CalmRailItem(
    icon: ImageVector, title: String, selected: Boolean, accent: Boolean, minHeight: androidx.compose.ui.unit.Dp,
    onLong: (() -> Unit)?, inScroll: Boolean, onClick: () -> Unit,
) {
    val car = kg.forester.sg.ui.LocalCar.current
    val p = C.palette
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val pill by androidx.compose.animation.animateColorAsState(
        when {
            selected -> C.activeFill(C.Purple.copy(alpha = 0.3f))
            p.railPlates -> C.Card
            else -> Color.Transparent
        },
        kg.forester.sg.ui.Ui.state(), label = "rail pill",
    )
    Column(
        (if (inScroll) Modifier.keepInView(selected, RAIL_FADE) else Modifier).fillMaxWidth().heightIn(min = minHeight)
            .clip(RoundedCornerShape(kg.forester.sg.ui.Ui.rM))
            .then(
                if (onLong == null) Modifier.tapClickable(onClick = onClick)
                else Modifier.combinedClickable(
                    onClick = { kg.forester.sg.service.TapSound.tap(); onClick() },
                    onLongClick = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); onLong() },
                ),
            )
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(width = CALM_PILL_W, height = CALM_PILL_H).clip(RoundedCornerShape(CALM_PILL_H / 2)).background(pill), contentAlignment = Alignment.Center) {
            Icon(icon, if (p.railLabels) null else title, tint = if (selected) C.Violet else if (accent) C.Blue else C.Sub, modifier = Modifier.size(24.dp))
        }
        if (p.railLabels) {
            Spacer(Modifier.height(4.dp))
            kg.forester.sg.ui.FitText(
                title, car.secondary, Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                if (selected) C.Text else C.Sub, if (selected) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

/**
 * The top of the menu where a theme hides the header on the screens with gauges: the clock; the link to the car and GPS
 * (their colours say how they are, a tap tells more, as in the header); the demo plate with its cross. Two to a row where
 * the rail is wide enough ([railPairs]), one under the other in a narrow one.
 */
@Composable
private fun RailTop(width: androidx.compose.ui.unit.Dp) {
    var now by remember { mutableStateOf(SimpleDateFormat("HH:mm", Locale.US).format(Date())) }
    LaunchedEffect(Unit) { while (true) { now = SimpleDateFormat("HH:mm", Locale.US).format(Date()); delay(5000) } }
    val car = kg.forester.sg.ui.LocalCar.current
    val demoOn by Repo.demoOn.collectAsState()
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(6.dp))
        T(now, car.label, weight = FontWeight.SemiBold, maxLines = 1)
        RailPair(width,
            { m -> LinkIcon(22.dp, m) },
            { m -> kg.forester.sg.ui.GpsIcon(22.dp, m, compact = true) },
        )
        if (demoOn) kg.forester.sg.ui.DemoPill(short = true, Modifier.fillMaxWidth().height(RAIL_TOOL_H), tiny = true)
    }
}

/** The foot of the menu where a theme hides the header: «Тема и цвет» and, unless the app is the unit's home, the exit. */
@Composable
private fun RailFoot(width: androidx.compose.ui.unit.Dp) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val homeApp = remember { kg.forester.sg.ui.isDefaultHome(ctx) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        if (homeApp) kg.forester.sg.ui.ThemeButton(22.dp, Modifier.fillMaxWidth().height(RAIL_TOOL_H))
        else RailPair(width,
            { m -> kg.forester.sg.ui.ThemeButton(22.dp, m) },
            { m -> kg.forester.sg.ui.ExitButton(22.dp, m) },
        )
    }
}

/** Two of the menu's small buttons: side by side where the rail has the room for both, else one under the other. */
@Composable
private fun RailPair(
    width: androidx.compose.ui.unit.Dp,
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
) {
    if (railPairs(width)) Row(Modifier.fillMaxWidth()) {
        first(Modifier.weight(1f).height(RAIL_TOOL_H))
        second(Modifier.weight(1f).height(RAIL_TOOL_H))
    } else Column(Modifier.fillMaxWidth()) {
        first(Modifier.fillMaxWidth().height(RAIL_TOOL_H))
        second(Modifier.fillMaxWidth().height(RAIL_TOOL_H))
    }
}

/** The height of the rail's small buttons (header hidden): 52 dp, 10 mm on a 10" unit; as wide as the rail or its half. */
internal val RAIL_TOOL_H = 52.dp

/** Two small buttons side by side need 52 dp each and the rail's edges. */
internal fun railPairs(width: androidx.compose.ui.unit.Dp) = width >= RAIL_TOOL_H * 2 + 8.dp

/** The calm menu's pill: Material's navigation indicator, 56 by 32. */
private val CALM_PILL_W = 56.dp
private val CALM_PILL_H = 32.dp

@Composable
private fun TopBar(screen: Screen, logo: Boolean) {
    // the text, not the moment: the clock costs a frame once a minute, not every look at it
    var now by remember { mutableStateOf(SimpleDateFormat("HH:mm", Locale.US).format(Date())) }
    LaunchedEffect(Unit) { while (true) { now = SimpleDateFormat("HH:mm", Locale.US).format(Date()); delay(5000) } }

    val car = kg.forester.sg.ui.LocalCar.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val homeApp = remember { kg.forester.sg.ui.isDefaultHome(ctx) }
    val demoOn by Repo.demoOn.collectAsState()
    val pill = kg.forester.sg.ui.rememberStatusPill()
    val topCfg by Repo.topBar.collectAsState()
    // a theme may take the readings out of the header (the bottom bar has them too)
    val headerValues = C.palette.headerValues
    val wanted = remember(topCfg, headerValues) { if (!headerValues) 0 else kg.forester.sg.ui.BottomBarCfg.parse(topCfg).take(kg.forester.sg.ui.BottomBarCfg.TOP_MAX).size }
    val showLogo = logo && kg.forester.sg.ui.logoShown()
    // the driver's own icons: the mobile network when switched on (a modem found or not: a USB one may hide from
    // Android, the icon then says what it can), the apps chosen for the header's slots
    val icons by Repo.topIcons.collectAsState()
    val shortcuts by kg.forester.sg.data.Shortcuts.list.collectAsState()
    val mobile = icons.mobile
    val topApps = remember(icons, shortcuts) { icons.resolved(shortcuts) }
    val apps = topApps.size
    // in a wider face the same name takes more of the row
    // a theme's own wider type needs the room for the caption under the name too, at its smaller size
    val carHeader = kg.forester.sg.ui.rememberCarHeader()
    val titleChars = kotlin.math.ceil(maxOf(carHeader.first.length.toFloat(), if (C.palette.font != null) carHeader.second.length * 0.72f else 0f) * maxOf(C.palette.charEm, 0.62f) / 0.62f).toInt()
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().height(headerHeight(car)).chromeLayer()) {
        // the room is given out by priority (see headerPlan): the buttons, the clock and the exit keep theirs, «нет связи»
        // is read whole, and what gives way when it runs out is the top values first, then the car's title
        val plan = kg.forester.sg.ui.headerPlan(
            maxWidth.value, car.tap.value, car.label.asDp().value, car.secondary.asDp().value,
            showLogo, demoOn, pill != null, wanted, titleChars, kg.forester.sg.ui.rememberCheckEngineShown(),
            gas = kg.forester.sg.ui.rememberLpgBadge(),
            extraDp = (if (mobile) kg.forester.sg.ui.mobileIconDp(22f) else 0f) +
                (if (icons.charge) kg.forester.sg.ui.chargeIconDp(22f) else 0f) + apps * kg.forester.sg.ui.topShortcutDp(car.tap.value),
        )
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
          // the left part is the one that gives way: a Row measures what has no weight first, so the buttons, the clock and
          // the exit on the right always have their room, and what doesn't fit is cut here
          Row(Modifier.weight(1f).fillMaxHeight().clipToBounds(), verticalAlignment = Alignment.CenterVertically) {
            // with a side rail, on either side, the logo sits in the corner above it (see NavRail): a second one here took the
            // room of the top values, and the oil was gone with the menu on the right
            if (showLogo) {
                kg.forester.sg.ui.BrandLogo(Modifier.size(width = 96.dp, height = 50.dp))
                Spacer(Modifier.width(16.dp))
            } else Spacer(Modifier.width(4.dp))
            // a long model from the ECU ("IMPREZA STI SPEC C") must not push the values aside: a smaller font, then «…»
            Column(Modifier.width(plan.nameDp.dp)) {
                val (title, sub) = kg.forester.sg.ui.rememberCarHeader()
                kg.forester.sg.ui.FitText(title, car.label, Modifier.fillMaxWidth(), weight = FontWeight.Bold)
                // two seconds without the ECU: the values are wiped (see LinkLoss), and the screen says why (noLinkText);
                // a mute being brought back, or a link that is up and silent: the values stay, dimmed, and the line says
                // so. A theme's compact header has no line under the name, but these it keeps
                val linkNote = kg.forester.sg.ui.rememberLinkNote()
                if (linkNote != null || !C.palette.headerCompact) {
                    kg.forester.sg.ui.FitText(linkNote ?: sub, car.secondary, Modifier.fillMaxWidth(), if (linkNote != null) C.Orange else C.Sub,
                        weight = if (linkNote != null) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
            Spacer(Modifier.width(14.dp))
            kg.forester.sg.ui.TopValues(if (plan.values > 0) Modifier.width(plan.valuesDp.dp) else Modifier.weight(1f), limit = plan.values)
            if (plan.demoDp > 0f) kg.forester.sg.ui.DemoPill(short = true, Modifier.width(plan.demoDp.dp)) // the caption under the name says «демо-данные» already
            if (pill != null && plan.statusDp > 0f) kg.forester.sg.ui.StatusPill(pill, Modifier.width(plan.statusDp.dp))
          }
            if (plan.checkDp > 0f) kg.forester.sg.ui.CheckEngineIcon()
            if (plan.gasDp > 0f) kg.forester.sg.ui.LpgBadge(Modifier.width(plan.gasDp.dp))
            if (apps > 0) kg.forester.sg.ui.TopShortcuts(topApps)
            kg.forester.sg.ui.ThemeButton(22.dp)
            kg.forester.sg.ui.HeaderLine(16.dp)
            if (plan.readings && headerValues) {
                TopReadings()
                kg.forester.sg.ui.HeaderLine(18.dp)
            }
            if (mobile) {
                kg.forester.sg.ui.MobileIcon(22.dp)
                Spacer(Modifier.width(12.dp))
            }
            if (icons.charge) {
                kg.forester.sg.ui.ChargeIcon(22.dp)
                Spacer(Modifier.width(12.dp))
            }
            kg.forester.sg.ui.GpsIcon(22.dp)
            kg.forester.sg.ui.HeaderLine(12.dp)
            LinkIcon(24.dp)
            // the clock's frame takes its padding from the gaps round it: the row is as wide as headerPlan counts
            Spacer(Modifier.width(22.dp - kg.forester.sg.ui.CLOCK_PAD))
            kg.forester.sg.ui.HeaderClock(now)
            // at the far right, away from the status icons; as the head unit's home screen the app is never closed
            if (!homeApp) {
                kg.forester.sg.ui.HeaderLine(14.dp - kg.forester.sg.ui.CLOCK_PAD)
                kg.forester.sg.ui.ExitButton(22.dp)
            }
        }
    }
}

/**
 * Battery voltage and coolant in the header, each read on its own: a reading recomposes these two numbers,
 * not the whole header with the car's name, the logo and the icons.
 */
@Composable
private fun TopReadings() {
    val live = Repo.live.collectAsState()
    val volts by kg.forester.sg.ui.rememberDigits { fmt(live.value.batteryV?.toDouble()) }
    val coolant by kg.forester.sg.ui.rememberDigits { live.value.coolantC?.toString() ?: "—" }
    val size = kg.forester.sg.ui.LocalCar.current.label
    val dim = Modifier.dimStale()
    // slots as wide as the longest reading («14.1 В», «105°C»): a digit more doesn't move the buttons beside them
    Icon(Lucide.BatteryCharging, null, tint = C.Text, modifier = Modifier.size(22.dp))
    Box(Modifier.width(size.asDp() * kg.forester.sg.ui.READING_SLOT_EM).then(dim)) {
        T(" $volts В", size, maxLines = 1, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
    Spacer(Modifier.width(22.dp))
    Icon(Lucide.Thermometer, null, tint = C.Text, modifier = Modifier.size(22.dp))
    Box(Modifier.width(size.asDp() * kg.forester.sg.ui.READING_SLOT_EM).then(dim)) {
        T(" $coolant°C", size, maxLines = 1, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
private fun BottomBar() = kg.forester.sg.ui.BottomStatusBar()
