package kg.forester.sg.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronUp
import com.composables.icons.lucide.Lucide
import kg.forester.sg.addons.ModelCredits
import kg.forester.sg.data.I18n
import kg.forester.sg.data.tr

/** «Авторы 3D-моделей»: under the 3D car's details in «Дополнения», every body and engine with its source and licence. */
@Composable
fun ModelCreditsList() {
    var open by rememberSaveable { mutableStateOf(false) }
    Spacer(Modifier.height(14.dp))
    Chip("Авторы 3D-моделей", open, { open = !open }, if (open) Lucide.ChevronUp else Lucide.ChevronDown)
    if (!open) return
    val en = I18n.english
    Column(Modifier.padding(top = 8.dp)) {
        T("Модели взяты под свободными лицензиями. Названия и логотипы машин принадлежат их владельцам", 12.sp, C.Sub)
        ModelCredits.bodies.forEach { c -> Entry(tr(CarModels3d.firstOrNull { it.first == c.id }?.second ?: c.id), ModelCredits.lines(c, en)) }
        ModelCredits.engines.forEach { c -> Entry(tr(ModelCredits.engineTitles[c.id] ?: c.id), ModelCredits.lines(c, en)) }
    }
}

@Composable
private fun Entry(title: String, lines: List<String>) {
    Spacer(Modifier.height(10.dp))
    T(title, 14.sp, weight = FontWeight.SemiBold)
    lines.forEach { T(I18n.raw(it), 12.sp, C.Sub) }
}
