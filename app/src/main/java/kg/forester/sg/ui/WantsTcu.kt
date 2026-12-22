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

/** While this is on the screen the transmission is read often, at the cost of short stops of the engine's stream (TcuCalm). */
@Composable
internal fun WantsTcu() {
    // not a preset's picture of it, nor with the app in the background
    if (LocalFrozen.current != null) return
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        var counted = false
        fun set(on: Boolean) { if (on != counted) { counted = on; Repo.tcuShown.update { it + if (on) 1 else -1 } } }
        val seen = LifecycleEventObserver { _, _ -> set(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
        owner.lifecycle.addObserver(seen)
        onDispose { owner.lifecycle.removeObserver(seen); set(false) }
    }
}
