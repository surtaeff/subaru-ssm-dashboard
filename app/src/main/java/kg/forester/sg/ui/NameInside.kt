package kg.forester.sg.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kg.forester.sg.data.Repo

/**
 * «Название внутри прибора» (asked for by the owner, 2026-12-22): the name goes from the row over a round instrument onto
 * its face, and the row's height to the instrument.
 */
@Composable
internal fun nameInside(): Boolean = Repo.nameInside.collectAsState().value

/** The switch, on the design chooser of a card and in the screen's look. */
@Composable
internal fun NameInsideSwitch() {
    val on by Repo.nameInside.collectAsState()
    SwitchRow("Название внутри прибора", "На всех круглых приборах: строка с названием уходит, прибор становится крупнее", on) { Repo.settings.nameInside = it }
}

/** [name] on the face of an ordinary dial: in the opening at the foot of the scale, over the hub where a read-out is there. */
@Composable
internal fun NameOnFace(name: String, st: DialStyle) = BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    val d = min(maxWidth, maxHeight)
    val up = st.readout != null
    Box(Modifier.offset(y = d * (if (up) -0.17f else 0.34f)).fillMaxWidth(if (up) 0.36f else 0.44f), contentAlignment = Alignment.Center) {
        FitText(name, (d.value * 0.075f).coerceIn(9f, 22f).sp, Modifier.fillMaxWidth(), st.unit, FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}
