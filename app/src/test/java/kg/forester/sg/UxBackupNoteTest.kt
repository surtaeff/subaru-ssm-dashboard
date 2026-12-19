package kg.forester.sg

import kg.forester.sg.data.Backup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** wip/uxfix #22: a copy the older versions can't open says so. */
class UxBackupNoteTest {
    @Test fun theSavedLineNamesTheVersion() {
        assertEquals("Копия сохранена", Backup.savedText(newerOnly = false))
        assertTrue(Backup.savedText(newerOnly = true).contains("Эту копию не открыть в версиях до 1.0-beta20"))
    }

    @Test fun newerOnlyIsWhatTheHeaderKept() {
        val src = File("src/main/java/kg/forester/sg/data/Backup.kt").readText()
        // a copy is «newer only» exactly when the database's version 5 was not relabelled to 4 (gas refills, or unchecked)
        assertTrue(src.contains("newerOnly = !(older && n == head.size && Db.relabel(head, Db.BACKUP_FROM, Db.BACKUP_AS))"))
        assertTrue(src.contains("        return newerOnly\n"))
        val ui = File("src/main/java/kg/forester/sg/ui/LogSettingsScreens.kt").readText()
        assertTrue(ui.contains("Backup.savedText(ctx.contentResolver.openOutputStream(uri)!!.use { kg.forester.sg.data.Backup.write(ctx, it) })"))
        assertTrue(ui.contains("if (gas) SettingHint(\"Копии с заправками газом (ГБО) не открыть в версиях до 1.0-beta20\")"))
    }
}
