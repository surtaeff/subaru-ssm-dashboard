package kg.forester.sg.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Navigation
import com.composables.icons.lucide.Snowflake
import kg.forester.sg.data.DistanceUnits
import kg.forester.sg.data.NavFace
import kg.forester.sg.data.Repo
import kg.forester.sg.data.SceneMath
import kg.forester.sg.data.SceneSettings
import kg.forester.sg.data.SceneStyle
import kg.forester.sg.service.DgisDashboard
import kg.forester.sg.service.NavGuidance
import kotlinx.coroutines.delay

/**
 * The «3D-машина» card of the home screen: the car in its scene, with the speed, the gear and the navigation button over
 * it in «Ночная сцена»; while a navigator guides, the navigation face instead (see data/NavFace.kt for when).
 */
@Composable
internal fun CarSceneTile(live: State<kg.forester.sg.ssm.EcuSnapshot>, carScale: Float, m: Modifier) {
    val ctx = LocalContext.current
    val mode by SceneSettings.navFace.collectAsState()
    val hint by NavGuidance.hint.collectAsState()
    val dgis by DgisDashboard.info.collectAsState()
    val guiding = hint != null || dgis?.guiding == true
    val machine = remember { NavFace.Machine() }
    var nav by remember { mutableStateOf(false) }
    // 2GIS tells its route to whoever asks; no ask at all when the face is off
    if (mode != NavFace.Mode.NEVER) DisposableEffect(Unit) {
        DgisDashboard.start(ctx)
        onDispose { DgisDashboard.stop() }
    }
    LaunchedEffect(mode, guiding) {
        while (true) {
            nav = machine.update(System.currentTimeMillis(), guiding, mode)
            // only the 20 s after the last hint need a clock: then it goes back to the car by itself
            delay(1000)
        }
    }
    val toggle = { nav = machine.toggle(System.currentTimeMillis(), guiding, mode) }
    // the dials lying over the card's sides (the free layout): what is drawn over the scene keeps between them
    val saved by Repo.homeTiles.collectAsState()
    val small = LocalCar.current.small
    // and a speedometer card over it already shows the speed: then the scene shows only the gear
    val (span, dialSpeed) = remember(saved, small) {
        val tiles = kg.forester.sg.data.HomeLayout.parse(kg.forester.sg.data.HomeLayout.effective(saved, small)).filter { it.on && it.free != null && it.id in HomeTileInfo }
        val car = tiles.firstOrNull { it.id == "car3d" }?.free
        if (car == null) floatArrayOf(0f, 1f) to false
        else SceneMath.clearSpan(car, tiles.filter { it.id != "car3d" }.mapNotNull { it.free }) to
            tiles.any { it.id == "speedo" && SceneMath.clearSpan(car, listOf(it.free!!)).let { c -> c[0] > 0f || c[1] < 1f } }
    }
    Panel(m, padding = 0.dp) {
        AnimatedContent(nav, transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(200)) }, label = "face") { onMap ->
            if (onMap) SceneNavFace(onCar = toggle, span, !dialSpeed, Modifier.fillMaxSize())
            else Box(Modifier.fillMaxSize()) {
                CarViewer(live, Modifier.fillMaxSize().graphicsLayer(), carShare = 1f, carScale = carScale)
                SceneOverlay(live, if (mode != NavFace.Mode.NEVER) toggle else null, guiding, span, !dialSpeed)
                // the body still on its way after the update (a pack, «Дополнения»): which, how far, a retry
                CarPackStatus(Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

/**
 * Over the night scene: the speed big at the left, «км/ч» under it, the gear on a pill, a status icon or two; the
 * navigation button in the bottom-right corner. Sized by the card's height, as the scene is.
 */
@Composable
private fun SceneOverlay(live: State<kg.forester.sg.ssm.EcuSnapshot>, onNav: (() -> Unit)?, guiding: Boolean, span: FloatArray, speedShown: Boolean) {
    val set by SceneSettings.style.collectAsState()
    val night = SceneStyle.resolve(set, C.palette.hair == Color.White).dark
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = maxHeight
        val pad = (h * 0.07f).coerceIn(10.dp, 22.dp)
        val left = maxWidth * span[0]
        val right = maxWidth * (1f - span[1])
        // the speed at the left of the clear part; where that is too narrow to keep it off the car, the dials show it
        val room = maxWidth - left - right >= h * 1.6f
        if (night && room) Column(Modifier.align(Alignment.TopStart).padding(start = left + pad, top = pad * 0.6f)) {
            if (speedShown) SpeedDigits(live, h)
            GearPill(live, h)
            StatusIcons(live, h)
        }
        if (onNav != null) {
            val b = (h * 0.2f).coerceIn(44.dp, 56.dp)
            Box(
                Modifier.align(Alignment.BottomEnd).padding(end = right + pad * 0.8f, bottom = pad * 0.8f).size(b).clip(RoundedCornerShape(14.dp))
                    .background(Color(0x99080A12)).border(1.dp, Color.White.copy(alpha = if (guiding) 0.35f else 0.14f), RoundedCornerShape(14.dp))
                    .tapClickable(onClick = onNav),
                contentAlignment = Alignment.Center,
            ) { Icon(Lucide.Navigation, "Навигация", tint = if (guiding) C.Violet else Color.White.copy(alpha = 0.85f), modifier = Modifier.size(b * 0.42f)) }
        }
    }
}

@Composable
private fun SpeedDigits(live: State<kg.forester.sg.ssm.EcuSnapshot>, h: Dp) {
    val text by rememberDigits { kg.forester.sg.data.SpeedShown.kmh(live.value)?.let { DistanceUnits.speed(it).toString() } ?: "—" }
    val d = LocalDensity.current
    val size = with(d) { (h * 0.26f).toSp() }
    T(text, size, Color.White, FontWeight.SemiBold, maxLines = 1, tracking = with(d) { (-(h * 0.004f)).toSp() })
    T(DistanceUnits.speedUnit, with(d) { (h * 0.065f).coerceIn(12.dp, 20.dp).toSp() }, Color.White.copy(alpha = 0.6f), maxLines = 1,
        modifier = Modifier.padding(start = 2.dp))
}

/** The gear: «D4» with the TCU's lever and gear, the worked-out gear without; nothing when there is none. */
@Composable
private fun GearPill(live: State<kg.forester.sg.ssm.EcuSnapshot>, h: Dp) {
    val tcu by Repo.tcu.collectAsState()
    val estimated = rememberLensGear()
    val gear = estimated()
    val label = SceneMath.gearLabel(tcu?.range, tcu?.gear?.let { gear?.text?.toIntOrNull() }, if (tcu == null) gear?.text else null) ?: return
    // the letter alone says nothing of the gear
    val old = gear?.old == true && label.any { it.isDigit() } && (tcu?.range == "D" || tcu?.range == "M")
    val d = LocalDensity.current
    Spacer(Modifier.height((h * 0.035f).coerceAtLeast(4.dp)))
    Box(
        Modifier.clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
            .padding(horizontal = (h * 0.045f).coerceIn(8.dp, 14.dp), vertical = (h * 0.015f).coerceIn(2.dp, 6.dp)),
    ) { T(label, with(d) { (h * 0.08f).coerceIn(14.dp, 26.dp).toSp() }, Color.White.aged(old), FontWeight.Bold, maxLines = 1) }
}

/** A cold engine (blue snowflake) and the check engine light (amber): the two worth a glance on the move. */
@Composable
private fun StatusIcons(live: State<kg.forester.sg.ssm.EcuSnapshot>, h: Dp) {
    val cold by remember(live) { androidx.compose.runtime.derivedStateOf { (live.value.coolantC ?: 99) < 50 } }
    val cel = rememberCheckEngineShown()
    if (!cold && !cel) return
    val s = (h * 0.075f).coerceIn(16.dp, 24.dp)
    Spacer(Modifier.height((h * 0.04f).coerceAtLeast(4.dp)))
    Row {
        if (cold) Icon(Lucide.Snowflake, "Двигатель не прогрет", tint = Color(0xFF7DD3FC), modifier = Modifier.size(s))
        if (cold && cel) Spacer(Modifier.width(10.dp))
        if (cel) Icon(EngineOutline, "Ошибки двигателя", tint = C.Orange, modifier = Modifier.size(s))
    }
}

/**
 * Настройки → «Внешний вид», under the 3D car: the scene behind it and when the card turns into the navigation face.
 * Says plainly what the face can show: the navigator's own live map cannot be put inside the app.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun SceneSettingsBlock() {
    val s = Repo.settings
    val style by SceneSettings.style.collectAsState()
    val nav by SceneSettings.navFace.collectAsState()
    T("Сцена за машиной", 13.sp, C.Sub)
    Spacer(Modifier.height(6.dp))
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
    ) {
        listOf(SceneStyle.NIGHT to "Ночная", SceneStyle.ROAD to "Ночная трасса", SceneStyle.CLASSIC to "Классика", SceneStyle.AUTO to "Авто по теме").forEach { (k, l) ->
            Chip(l, style == k, { s.car3dScene = k.id })
        }
    }
    T(
        when (style) {
            SceneStyle.NIGHT -> "Машина сзади на своей полосе под светящимся горизонтом, по бокам пол из точек, на скорости бегут разметка и световые линии, горят фонари. Цвета из темы"
            SceneStyle.ROAD -> "Мокрая ночная трасса, горы и огни города за машиной; на скорости бегут разметка и световые линии, горят фонари"
            SceneStyle.CLASSIC -> "Дорога и сетка, как раньше; машину можно крутить пальцем на стоянке"
            SceneStyle.AUTO -> "Ночная в тёмных темах, классика в светлых"
        }, 11.sp, C.Sub,
    )
    Spacer(Modifier.height(12.dp))
    T("Навигация в виджете", 13.sp, C.Sub)
    Spacer(Modifier.height(6.dp))
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
    ) {
        listOf(NavFace.Mode.AUTO to "Сама, когда ведёт навигатор", NavFace.Mode.BUTTON to "Только кнопкой", NavFace.Mode.NEVER to "Никогда").forEach { (k, l) ->
            Chip(l, nav == k, { s.navFace = k.id })
        }
    }
    T(
        "Пока навигатор ведёт, вместо машины — карта с манёвром, расстоянием и временем прибытия. С 2ГИС это его карта " +
            "с маршрутом. Живую карту Яндекс Навигатора встроить нельзя: Android не даёт обычным приложениям показывать " +
            "чужие окна (так умеет только прошивка магнитолы). Для Яндекса — наша карта и его подсказки, а кнопка " +
            "«Открыть рядом» ставит сам навигатор рядом с приборами.", 11.sp, C.Sub,
    )
}
