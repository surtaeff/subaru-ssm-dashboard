package kg.forester.sg

import kg.forester.sg.data.Backup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupAddonsTest {
    @Test fun theAddonsChoiceIsInTheCopy() = assertTrue("addons" in Backup.PREFS)

    /** A copy from before the add-ons: the next start migrates from what it brought back (everything on). */
    @Test fun anOldCopyMigratesAgain() {
        assertTrue(Backup.remigrate(setOf("shared_prefs/settings.xml", "shared_prefs/voice.xml")))
        assertFalse(Backup.remigrate(setOf("shared_prefs/settings.xml", "shared_prefs/addons.xml")))
    }
}
