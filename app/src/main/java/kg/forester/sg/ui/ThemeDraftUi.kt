package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Pencil
import com.composables.icons.lucide.X
import kg.forester.sg.data.Repo
import kg.forester.sg.data.ThemeDraft
import kg.forester.sg.data.ThemeDrafts

/** Asked once a start: «Позже» leaves the draft in «Тема и цвет». */
private object DraftOffer {
    var asked by mutableStateOf(false)
}

/**
 * The theme the app was closed under, offered back (review #20): once a start, and only parked, since it is a question
 * and the editor is for a parked car anyway. «Отбросить» lets it go; a tap beside it leaves it for the theme sheet.
 */
@Composable
fun ThemeDraftPrompt() {
    val pending by ThemeDrafts.flow().collectAsState()
    val d = pending ?: return
    if (DraftOffer.asked || ThemeEditor.session != null || ThemeEditor.pending != null) return
    val sample = Repo.live.collectAsState()
    val demo by Repo.demoOn.collectAsState()
    val moving by remember { derivedStateOf { !demo && (sample.value.speedKmh ?: 0) > ThemeEditor.MOVING_KMH } }
    if (moving) return
    val done = { DraftOffer.asked = true }
    CarAlertDialog(
        onDismissRequest = done,
        containerColor = C.CardHi,
        title = { T("Тема не сохранена", 20.sp, weight = FontWeight.SemiBold) },
        text = { T("«${d.name}» осталась в конструкторе: изменения не сохранены", 17.sp) },
        confirmButton = {
            PageButton("Продолжить редактирование", Lucide.Pencil, ButtonKind.FILLED) { done(); ThemeEditor.resume(d) }
        },
        dismissButton = {
            PageButton("Отбросить", null, ButtonKind.GHOST) { done(); ThemeDrafts.discard() }
        },
    )
}

/** The draft in «Тема и цвет»: on with it, or let it go. [onResume]: the editor was opened (the sheet closes). */
@Composable
fun ThemeDraftRow(onResume: () -> Unit) {
    val pending by ThemeDrafts.flow().collectAsState()
    val d: ThemeDraft = pending ?: return
    val shape = RoundedCornerShape(Ui.rM)
    Row(
        Modifier.fillMaxWidth().heightIn(min = Ui.rowMin).clip(shape).background(C.DialogHi).border(1.dp, Ui.hair(onSheet = true), shape)
            .tapClickable { ThemeEditor.resume(d); onResume() }.padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Lucide.Pencil, null, tint = C.Violet, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            T("Продолжить редактирование", 18.sp, weight = FontWeight.Medium, maxLines = 1)
            T("«${d.name}», не сохранена", 15.sp, C.Sub, maxLines = 1)
        }
        IconTap(Lucide.X, "Отбросить", { ThemeDrafts.discard() }, tint = C.Sub)
    }
}

/**
 * Another theme asked to open in «Конструктор темы» while an unsaved one waits: never let go unasked. Go on with the
 * unsaved one, let it go for the new one, or neither (a tap beside).
 */
@Composable
fun ThemeOpenAsk() {
    ThemeEditor.pending ?: return
    val d = ThemeDrafts.flow().collectAsState().value
    if (d == null) { androidx.compose.runtime.LaunchedEffect(Unit) { ThemeEditor.discardDraft() }; return }
    // the start's offer is this one now
    androidx.compose.runtime.SideEffect { DraftOffer.asked = true }
    CarAlertDialog(
        onDismissRequest = { ThemeEditor.cancelOpen() },
        containerColor = C.CardHi,
        title = { T("Тема не сохранена", 20.sp, weight = FontWeight.SemiBold) },
        text = { T("«${d.name}» осталась в конструкторе: изменения не сохранены. Продолжить её или отбросить и открыть новую?", 17.sp) },
        confirmButton = {
            PageButton("Продолжить редактирование", Lucide.Pencil, ButtonKind.FILLED) { ThemeEditor.keepDraft() }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PageButton("Отмена", null, ButtonKind.GHOST) { ThemeEditor.cancelOpen() }
                PageButton("Отбросить", null, ButtonKind.GHOST) { ThemeEditor.discardDraft() }
            }
        },
    )
}
