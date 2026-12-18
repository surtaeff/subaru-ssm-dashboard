package kg.forester.sg

import kg.forester.sg.data.LabelCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LabelCacheTest {
    @Test fun nothingKnownBeforeTheFirstRead() {
        assertNull(LabelCache().cached("ru.yandex.yandexnavi"))
    }

    @Test fun aReadLabelIsKeptAndNotReadAgain() {
        val c = LabelCache()
        var reads = 0
        assertEquals("Навигатор", c.get("ru.yandex.yandexnavi") { reads++; "Навигатор" })
        assertEquals("Навигатор", c.get("ru.yandex.yandexnavi") { reads++; "другое" })
        assertEquals("Навигатор", c.cached("ru.yandex.yandexnavi"))
        assertEquals(1, reads)
    }

    @Test fun aFailedReadShowsThePackageAndIsTriedAgain() {
        val c = LabelCache()
        var reads = 0
        // not installed yet (or its resources would not load): the package name for now, nothing remembered
        assertEquals("com.example.player", c.get("com.example.player") { reads++; null })
        assertNull(c.cached("com.example.player"))
        assertEquals("Плеер", c.get("com.example.player") { reads++; "Плеер" })
        assertEquals(2, reads)
    }

    @Test fun eachPackageHasItsOwnLabel() {
        val c = LabelCache()
        c.get("a") { "A" }
        c.get("b") { "B" }
        assertEquals("A", c.cached("a"))
        assertEquals("B", c.cached("b"))
    }
}
