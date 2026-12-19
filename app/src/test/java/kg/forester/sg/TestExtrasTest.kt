package kg.forester.sg

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** MainActivity's adb extras (demo, skipSetup, a voice command…) count only in a debuggable build. */
class TestExtrasTest {
    @Test fun releaseIgnoresThem() {
        assertFalse(debugExtrasAllowed(0))
        assertFalse(debugExtrasAllowed(ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_HAS_CODE))
    }

    @Test fun debugTakesThem() {
        assertTrue(debugExtrasAllowed(ApplicationInfo.FLAG_DEBUGGABLE))
        assertTrue(debugExtrasAllowed(ApplicationInfo.FLAG_DEBUGGABLE or ApplicationInfo.FLAG_HAS_CODE))
    }

    @Test fun theAskedOnesAreAmongThem() {
        listOf("demo", "linkdemo", "skipSetup", "voiceText").forEach { assertTrue(it, it in TEST_EXTRAS) }
    }
}
