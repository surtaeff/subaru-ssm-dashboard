package kg.forester.sg

import kg.forester.sg.addons.InstallKind
import kg.forester.sg.addons.InstallSignals
import org.junit.Assert.assertEquals
import org.junit.Test

class InstallKindTest {
    private fun kind(setup: Boolean = false, keys: Int = 0, db: Boolean = false, updated: Boolean = false) =
        InstallKind.detect(InstallSignals(setup, keys, db, updated))

    @Test fun nothingAtAllIsNew() = assertEquals(InstallKind.NEW, kind())

    @Test fun anyTraceOfAnEarlierVersionIsExisting() {
        assertEquals(InstallKind.EXISTING, kind(setup = true))
        assertEquals(InstallKind.EXISTING, kind(keys = 3))
        assertEquals(InstallKind.EXISTING, kind(db = true))
        assertEquals(InstallKind.EXISTING, kind(updated = true))
    }

    /** A reinstall with Android's backup restored: the settings are back, the install time is new. */
    @Test fun restoredFromTheCloudIsExisting() = assertEquals(InstallKind.EXISTING, kind(setup = true, keys = 40, db = false, updated = false))

    @Test fun keysRoundTrip() {
        InstallKind.entries.forEach { assertEquals(it, InstallKind.of(it.key)) }
        assertEquals(null, InstallKind.of("bogus"))
    }
}
