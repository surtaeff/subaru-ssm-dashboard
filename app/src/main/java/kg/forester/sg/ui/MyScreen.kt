package kg.forester.sg.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import kg.forester.sg.data.MyBoard
import kg.forester.sg.data.Repo
import kg.forester.sg.data.SensorBox
import kg.forester.sg.data.TileCfg

/** Every value «Мой экран» can show (gaugeable), the extra cards, the SensorBox inputs set up in the settings. */
@Composable
internal fun myCards(): CardNames {
    val slots by SensorBox.slots.collectAsState()
    Repo.customVersion.collectAsState().value // the own CAN channels
    return Metrics.builtIn.associate { it.id to (it.title to it.icon) } +
        Metrics.derivedNow().associate { it.id to (it.title to it.icon) } +
        slots.map(Metrics::ofBox).associate { it.id to (it.title to it.icon) } +
        kg.forester.sg.data.CanChannels.list().map(Metrics::ofCan).associate { it.id to (it.title to it.icon) } + ExtraCards +
        Metrics.lpgValues.associate { it.id to (it.title to it.icon) } +
        kg.forester.sg.data.Relays.channels.collectAsState().value.associate { "outw_${it.ch}" to (it.name to outIcon(it.icon)) }
}

/** Row heights of «Мой экран» (also used to draw the ready-made layouts); the extra cards first, their style is their own settings. */
fun myRowWeight(t: TileCfg) = when {
    t.id == "navcluster" -> 2.4f
    // the map and the tall selector want height, the player its cover, title, bar and buttons
    t.id == "navmap" || t.id == "gearsel" -> 2.4f
    t.id == "player" -> 1.6f
    t.id == "defi" || t.id == kg.forester.sg.data.TableCfg.CARD || t.id in kg.forester.sg.data.GAUGE_PANELS -> 2.2f
    t.id in kg.forester.sg.data.EXTRA_CARDS || t.id == kg.forester.sg.data.LPG_CARD -> 1.1f
    t.style.isNotEmpty() -> 1.6f
    t.id.startsWith("outw_") -> 1.0f
    else -> 0.8f
}

internal val MyEdit by lazy {
    BoardEdit(MyBoard, gaugeable = MyBoard.defaults.map { it.id }.filter { it !in kg.forester.sg.data.EXTRA_CARDS && !it.startsWith("outw_") && it != kg.forester.sg.data.LPG_CARD }.toSet(), rowWeight = ::myRowWeight)
}

/**
 * «Мой экран»: the driver picks what to see and how (a number, a bar or a dial in any of the designs), the author's
 * screens stay as they are. Long press to edit, as on the home screen; «Пресеты» puts a ready-made layout on it.
 */
@Composable
fun MyScreen() {
    val ctx = rememberMetricCtx()
    val avail by Repo.rrAvailable.collectAsState()
    val layout by Repo.myTiles.collectAsState()
    val names = myCards()
    val distrust by Repo.rrDistrust.collectAsState()
    Column(Modifier.fillMaxSize()) {
        if (layout.isEmpty()) PresetHint(MyEdit, ::myRowWeight, names,
            "Это ваш экран: удерживайте карточку, чтобы настроить его. Или начните с пресета", closable = false)
        BoardScreen(MyEdit, names, ::myRowWeight, leading = { PresetsChip(MyEdit, ::myRowWeight, names) }) { t, m ->
            if (t.id.startsWith("outw_")) { OutputWidget(t.id, m); return@BoardScreen }
            val info = "home.${t.id}"
            val ind = Metrics.of(t.id, avail)
            if (ind == null) {
                if (!ExtraCard(t.id, info, m, t.style)) Panel(m) { FitText(names[t.id]?.first ?: "Датчик не настроен", LocalCar.current.secondary, color = C.Sub, maxLines = 3) }
                return@BoardScreen
            }
            // this card's own value: a reading recomposes the cards whose number changed
            val v = metricSlot(ctx, t.id to avail) { ind.read(it) }
            // «AVCS: обе стороны»: the other sides under the number, as on the home card (Ego's SG on 1.0-beta16 read the
            // left intake, and «Мой экран» showed only the right one)
            // a value of this ROM found wrong says why it is a dash
            val wrong = t.id.removePrefix("rr:") in distrust
            val sub by remember(t.id, wrong) { derivedStateOf {
                if (wrong) ROM_WRONG else if (t.id != "avcs") null else ctx.value.let { c -> Metrics.avcsSidesText(c.guard.avcsInL, c.e.avcsDeg, c.guard.avcsExL, c.guard.avcsExR, c.guard.avcsOthersMissing, c.guard.avcsOthersOld) }
            } }
            val look = LocalBoardLook.current
            val mm = m.dimOld(ind, ctx)
            val said = saidOf(ctx, ind)
            val title = ind.name + said.mark
            ValueCard(CardValue(ind.icon, title, null, ind.min, said.max, said.unit, ind.format, info, ind.warnAbove, live = v, warnRule = ind.warnRule, note = sub), t.style, mm) {
                // the screen's card style («Оформление»), when one is picked
                if (look.tile != kg.forester.sg.data.TileStyle.CLASSIC)
                    LookCard(look, t.id, ind.icon, title, v, ind.min, said.max, said.unit, ind.format, mm, info, ind.warnRule, sub)
                else MiniGauge(ind.icon, title, v.value, ind.min, said.max, said.unit, ind.format, mm, sub = sub, info = info, warnRule = ind.warnRule)
            }
        }
    }
}
