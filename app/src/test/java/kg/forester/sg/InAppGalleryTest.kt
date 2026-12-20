package kg.forester.sg

import kg.forester.sg.ui.mayRead
import kg.forester.sg.ui.readPictures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** «Галерея» of the in-app picker: what it may read, a failed read tried again, the list read again after a grant. */
class InAppGalleryTest {
    private val images = "android.permission.READ_MEDIA_IMAGES"
    private val selected = "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"

    @Test fun androidFourteensChosenPhotosAreEnough() {
        assertTrue(mayRead(34, images) { it == images })
        assertTrue("«Выбрать фото»: only those, but some", mayRead(34, images) { it == selected })
        assertFalse(mayRead(33, images) { it == selected })
        assertFalse(mayRead(34, images) { false })
        assertTrue("nothing to ask", mayRead(34, null) { false })
    }

    @Test fun aFailedQueryIsTriedAgain() = runBlocking {
        // a MediaProvider just started: «Volume external_primary not found» once, then the pictures
        var n = 0
        assertEquals(listOf("test-bg.png"), readPictures(3, gapMs = 1) { if (n++ == 0) null else listOf("test-bg.png") })
        assertEquals(2, n)
        n = 0
        assertEquals(emptyList<String>(), readPictures<String>(3, gapMs = 1) { n++; null })
        assertEquals(3, n)
        // an empty answer is an answer: no second read
        n = 0
        assertEquals(emptyList<String>(), readPictures<String>(3, gapMs = 1) { n++; emptyList() })
        assertEquals(1, n)
    }

    @Test fun theListIsReadAgainAfterTheGrantAndOnChanges() {
        val src = File("src/main/java/kg/forester/sg/ui/InAppPicker.kt").readText()
        assertTrue(src.contains("granted = it || check(); reload++"))
        assertTrue(src.contains("produceState<List<Picture>?>(null, granted, reload, changes)"))
        assertTrue(src.contains("registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI"))
    }
}
