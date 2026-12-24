package kg.forester.sg.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kg.forester.sg.data.Repo
import kg.forester.sg.data.TableCfg
import kg.forester.sg.service.TcuCalm
import kotlinx.coroutines.flow.update

/** A card that shows the transmission's fast values, a table with one of them among its lines included. */
internal fun wantsTcu(cardId: String, style: String): Boolean =
    cardId in TcuCalm.FAST || (cardId == TableCfg.CARD && TableCfg.parse(style).ids.any { it in TcuCalm.FAST })

/** A card that shows the gear or the selector: the shifts are read sooner for it (TcuCalm.EVENT_GAP_SHOWN_MS). */
internal fun wantsGear(cardId: String, style: String): Boolean =
    cardId in TcuCalm.GEAR || (cardId == TableCfg.CARD && TableCfg.parse(style).ids.any { it in TcuCalm.GEAR })

/** What a home card wants of the transmission while it is on the screen. */
@Composable
internal fun WantsTcu(cardId: String, style: String) {
    if (wantsTcu(cardId, style)) WantsTcu() else if (wantsGear(cardId, style)) WantsTcu(Repo.gearShown)
}

/** While this is on the screen the transmission is read often, at the cost of short stops of the engine's stream (TcuCalm). */
@Composable
internal fun WantsTcu(count: kotlinx.coroutines.flow.MutableStateFlow<Int> = Repo.tcuShown) {
    // not a preset's picture of it, nor with the app in the background
    if (LocalFrozen.current != null) return
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner, count) {
        var counted = false
        fun set(on: Boolean) { if (on != counted) { counted = on; count.update { it + if (on) 1 else -1 } } }
        val seen = LifecycleEventObserver { _, _ -> set(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
        owner.lifecycle.addObserver(seen)
        onDispose { owner.lifecycle.removeObserver(seen); set(false) }
    }
}
