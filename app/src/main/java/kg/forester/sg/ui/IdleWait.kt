package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.*
import kg.forester.sg.service.IdleCheck
import kg.forester.sg.service.RulesHost

/** One condition of the idle measurement: met or not, and what to do or how long to wait. */
internal data class IdleStep(val ok: Boolean, val text: String)

/** The conditions of [c] in words, in the order the driver meets them. */
internal fun idleSteps(c: IdleCheck): List<IdleStep> = buildList {
    add(IdleStep(c.running, if (c.running) "Мотор работает" else "Запустите мотор"))
    val t = c.coolantC
    add(IdleStep(t != null && t >= c.needC, when {
        t == null -> "Нет температуры ОЖ от ЭБУ"
        t >= c.needC -> "Прогрет: $t°"
        else -> "Прогрев: $t° из ${c.needC}°"
    }))
    if (c.running && c.runLeftS > 0) add(IdleStep(false, "После запуска ещё ${idleTime(c.runLeftS)}"))
    add(IdleStep(c.standing, if (c.standing) "Машина стоит" else "Остановитесь"))
    if (c.inDrive) add(IdleStep(false, "Переведите селектор в N или P"))
    add(IdleStep(c.released, if (c.released) "Газ отпущен" else "Отпустите газ, обороты должны упасть до холостых"))
}

internal fun idleTime(s: Int): String = "%d:%02d".format(s / 60, s % 60)

/** What the measurement does now, and how far it is, 0…1. */
internal fun idleProgress(c: IdleCheck): Pair<String, Float> = when {
    !c.ready -> "Замер начнётся сам, когда всё готово" to 0f
    c.averagedS == 0 && c.steadyLeftS > 0 -> "Холостые установятся: ещё ${c.steadyLeftS} с" to
        (1f - c.steadyLeftS * 1000f / IdleCheck.IDLE_STEADY_MS) * 0.4f
    else -> "Идёт замер: ${c.averagedS} из ${IdleCheck.IDLE_AVERAGE_S} с" to 0.4f + 0.6f * c.averagedS / IdleCheck.IDLE_AVERAGE_S
}

/**
 * What the measurement of «Проверка» waits for, live: which of its conditions are met, and the seconds once it runs.
 * Nothing without a connection, and nothing while another sample than the last one is looked at.
 */
@Composable
internal fun IdleWait() {
    DisposableEffect(Unit) {
        RulesHost.watchIdle(true)
        onDispose { RulesHost.watchIdle(false) }
    }
    val c = RulesHost.idleCheck.collectAsState().value ?: return
    val (now, share) = idleProgress(c)
    Spacer(Modifier.height(8.dp))
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.Card)
            .border(1.dp, if (c.ready) C.Green.copy(alpha = 0.6f) else C.Border, RoundedCornerShape(10.dp)).padding(10.dp),
    ) {
        // two columns: five short lines one under another pushed the table off a small screen
        idleSteps(c).chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                pair.forEach { s ->
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (s.ok) Lucide.CircleCheck else Lucide.Circle, null, tint = if (s.ok) C.Green else C.Orange, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        T(s.text, 13.sp, if (s.ok) C.Sub else C.Text, maxLines = 2)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(6.dp))
        T(now, 14.sp, if (c.ready) C.Green else C.Sub, FontWeight.SemiBold)
        if (c.ready) {
            Spacer(Modifier.height(4.dp))
            androidx.compose.material3.LinearProgressIndicator(progress = { share }, modifier = Modifier.fillMaxWidth().height(6.dp), color = C.Green, trackColor = C.CardHi)
        }
        if (c.acOn) {
            Spacer(Modifier.height(4.dp))
            T("Кондиционер включён: с ним расход воздуха, впрыск и давление выше заводских. Выключите его на время замера", 12.sp, C.Orange)
        }
    }
}
