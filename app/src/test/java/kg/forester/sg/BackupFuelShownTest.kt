package kg.forester.sg

import kg.forester.sg.data.Backup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupFuelShownTest {
    private val xml = """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <float name="fuelAtRefill" value="40.0" />
    <float name="fuelShownL" value="12.5" />
    <float name="xfuelShownL" value="1.0" />
    <string name="note">fuelShownL</string>
</map>"""

    /** A restore takes the fuel level fresh from the sender: the copy's last shown level is left out, nothing else. */
    @Test fun theLastShownLevelIsNotRestored() {
        val out = Backup.withoutPrefs(xml, Backup.RESTORE_DROP)
        assertFalse(out.contains("name=\"fuelShownL\""))
        assertTrue(out.contains("name=\"fuelAtRefill\""))
        assertTrue(out.contains("name=\"xfuelShownL\""))
        assertTrue(out.contains("<string name=\"note\">fuelShownL</string>"))
        assertEquals(xml.lines().size - 1, out.lines().size)
    }

    @Test fun aCopyWithoutItIsUnchanged() {
        val old = xml.lines().filterNot { "name=\"fuelShownL\"" in it }.joinToString("\n")
        assertEquals(old, Backup.withoutPrefs(old, Backup.RESTORE_DROP))
    }
}
