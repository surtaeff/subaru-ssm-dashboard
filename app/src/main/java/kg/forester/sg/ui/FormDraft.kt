package kg.forester.sg.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp

/**
 * The typed-in values of a form that is written by its «Сохранить» button (fuel, LPG, the assistant's name), kept
 * until it is saved (uxfix #9). Leaving the tab or the screen used to drop them without a word; now coming back finds
 * them as they were, marked «Не сохранено», and leaving with them says so once.
 *
 * Only what the person changed is kept, by field: the rest is read from the settings anew, so a value the app changed
 * meanwhile (a refill calibrating the coefficient, the injector size set in the CAN block) shows its new figure. A
 * field typed back to its saved value is no change. Kept in memory for the process: a restart starts clean.
 */
object FormDrafts {
    private val forms = HashMap<String, Map<String, String>>()

    @Synchronized fun of(form: String): Map<String, String> = forms[form].orEmpty()

    @Synchronized fun edit(form: String, key: String, value: String, saved: String) {
        val m = forms[form].orEmpty().toMutableMap()
        if (value == saved) m.remove(key) else m[key] = value
        if (m.isEmpty()) forms.remove(form) else forms[form] = m
    }

    @Synchronized fun clear(form: String) { forms.remove(form) }

    @Synchronized fun dirty(form: String): Boolean = forms[form]?.isNotEmpty() == true
}

/** One form's draft as the screen sees it: a field's value is its edit, or else the saved one. */
class Draft internal constructor(private val form: String, private val edits: SnapshotStateMap<String, String>) {
    fun value(key: String, saved: String): String = edits[key] ?: saved

    fun set(key: String, value: String, saved: String) {
        if (value == saved) edits.remove(key) else edits[key] = value
        FormDrafts.edit(form, key, value, saved)
    }

    val dirty: Boolean get() = edits.isNotEmpty()

    /** After «Сохранить» went through: the fields read the settings again. */
    fun saved() {
        edits.clear()
        FormDrafts.clear(form)
    }
}

/** [form]'s draft; [leftUnsaved] is said once when the form goes off the screen with changes not saved. */
@Composable
fun rememberDraft(form: String, leftUnsaved: String): Draft {
    val ctx = LocalContext.current
    val d = remember(form) { Draft(form, mutableStateMapOf<String, String>().apply { putAll(FormDrafts.of(form)) }) }
    DisposableEffect(form) {
        onDispose {
            if (FormDrafts.dirty(form)) android.widget.Toast.makeText(ctx, kg.forester.sg.data.tr(leftUnsaved), android.widget.Toast.LENGTH_LONG).show()
        }
    }
    return d
}

/** The mark beside «Сохранить» while there is something to save. */
@Composable
fun UnsavedNote(d: Draft) {
    if (d.dirty) T("Не сохранено: нажмите «Сохранить»", 13.sp, C.Orange)
}
