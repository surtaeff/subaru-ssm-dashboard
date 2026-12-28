package kg.forester.sg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kg.forester.sg.data.AirPower
import kg.forester.sg.data.Repo

/** The factor of the cards «Мощность» and «Момент» ([AirPower]), with what they show now. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AirPowerSetting() {
    var k by remember { mutableFloatStateOf(AirPower.factor) }
    T("Мощность и момент по расходу воздуха", 15.sp)
    SettingHint("Карточки «Мощность» и «Момент» считают примерно: расход воздуха (MAF) × коэффициент. Для турбомоторов обычно берут 1,20–1,25. " +
        "Это оценка, не замер: если в прошивке поменять калибровку MAF, цифра изменится и без прибавки мощности")
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (c in AirPower.CHOICES) Chip("%.2f".format(c), kotlin.math.abs(k - c) < 0.001f, { k = c; Repo.settings.airFactor = c })
    }
    val e by Repo.live.collectAsState()
    val hp = AirPower.hp(e, k) ?: return
    Spacer(Modifier.height(4.dp))
    T("Сейчас ≈ %.0f л.с.".format(hp) + (AirPower.nm(e, k)?.let { ", %.0f Н·м".format(it) } ?: ""), 13.sp, C.Text)
}
