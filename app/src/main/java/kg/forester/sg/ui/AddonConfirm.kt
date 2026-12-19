package kg.forester.sg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.addons.AddonChange
import kg.forester.sg.addons.Addons
import kg.forester.sg.data.tr
import kg.forester.sg.addons.BoardCards
import kg.forester.sg.addons.DisableImpact
import kg.forester.sg.data.Boards
import kg.forester.sg.data.HomeLayout
import kg.forester.sg.data.Repo

/** What switching add-ons off hides on this unit: the saved layouts and the menu as they are now. */
object AddonImpact {
    val BOARDS = listOf("homeTiles", "myTiles", "driveTiles", "tcuTiles", "fuelTiles")

    /** The cards each board shows (switched-on entries only count), with the home 3D block of the grid. */
    fun boards(small: Boolean): List<BoardCards> = BOARDS.map { key ->
        val board = Boards.byKey(key)
        val saved = Repo.boardFlow(key).value
        val text = if (key == HomeLayout.board.key) HomeLayout.effective(saved, small) else saved
        val cards = board.parse(text).map { it.id to it.on }
        // the grid's 3D block is a band of its own, not a card: it goes with the add-on all the same
        val extra = if (key == HomeLayout.board.key && !board.isFree(text)) listOf(AddonCatalog.CAR3D to true) else emptyList()
        BoardCards(boardTitle(key), cards + extra)
    }

    fun cardTitle(id: String): String =
        HomeTileInfo[id]?.first ?: DriveCards[id]?.first ?: TcuCards[id]?.first ?: FuelCards[id]?.first
            ?: GaugePanelCards[id]?.first ?: ExtraCards[id]?.first ?: Metrics.of(id, emptyList())?.title ?: id

    /** Screens in the menu now (the hidden ones are not «lost from the menu»). */
    fun menu(): Set<String> {
        val m = Repo.navMenu.value
        return kg.forester.sg.Screen.entries.map { it.name }.filter { it !in m.hiddenIds }.toSet()
    }

    fun screenTitle(name: String): String = kg.forester.sg.Screen.entries.firstOrNull { it.name == name }?.title ?: name

    fun of(off: Set<String>, small: Boolean): DisableImpact =
        DisableImpact.of(Addons.reg, off, boards(small), menu(), ::screenTitle, ::cardTitle)
}

/** «Включится: …» / «Выключится: …» of a change, for the undo and the profiles. */
fun changeLines(ch: AddonChange): List<String> = buildList {
    val reg = Addons.reg
    fun names(ids: Set<String>) = reg.all.filter { it.id in ids }.joinToString(", ") { tr(it.title) }
    if (ch.turnedOn.isNotEmpty()) add("Включится: " + names(ch.turnedOn) + ".")
    if (ch.turnedOff.isNotEmpty()) add("Выключится: " + names(ch.turnedOff) + ".")
}

/**
 * The confirmation before add-ons go off (spec 7.2): what disappears from the menu, the boards and the settings, what
 * stops in the background, then that nothing is deleted. [lead] comes first (the undo's «Включится / Выключится»).
 */
@Composable
fun AddonChangeDialog(
    title: String, change: AddonChange, confirm: String, lead: List<String> = emptyList(), onConfirm: () -> Unit, onDismiss: () -> Unit,
) {
    val small = LocalCar.current.small
    val impact = remember(change) { AddonImpact.of(change.turnedOff, small) }
    CarAlertDialog(
        onDismissRequest = onDismiss,
        containerColor = C.CardHi,
        title = { T(title, 18.sp, weight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                lead.forEach { T(it, 15.sp) }
                impact.lines().forEach { T(it, 15.sp) }
                if (change.turnedOff.isNotEmpty()) T(DisableImpact.NOTHING_DELETED, 14.sp, C.Sub)
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton({ onDismiss(); onConfirm() }) {
                T(confirm, 16.sp, if (change.turnedOff.isNotEmpty()) C.Red else C.Violet)
            }
        },
        dismissButton = { androidx.compose.material3.TextButton(onDismiss) { T("Отмена", 16.sp, C.Text) } },
    )
}

/** «Выключить «Медиа»?» or, for several, «Выключить 3 дополнения?». */
fun offTitle(ch: AddonChange): String {
    val off = Addons.reg.all.filter { it.id in ch.turnedOff }
    return if (off.size == 1) "Выключить «${off[0].title}»?" else "Выключить дополнения: ${off.size}?"
}
