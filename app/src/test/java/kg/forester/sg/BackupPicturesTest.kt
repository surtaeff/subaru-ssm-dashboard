package kg.forester.sg

import kg.forester.sg.data.Backup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

/**
 * The d2-theme review: the screens' and own themes' pictures (files/backgrounds) go into a backup, within a total, and
 * come back; a backup made before them changes no picture on the unit.
 */
class BackupPicturesTest {
    private fun dir() = kotlin.io.path.createTempDirectory("cp-backup").toFile().apply { deleteOnExit() }

    /** A file of [bytes] (sparse: nothing is written), [age] seconds old. */
    private fun file(d: File, name: String, bytes: Long, age: Long): File = File(d, name).apply {
        RandomAccessFile(this, "rw").use { it.setLength(bytes) }
        setLastModified(System.currentTimeMillis() - age * 1000)
    }

    @Test fun thePicturesAreInTheCopy() {
        val src = File("src/main/java/kg/forester/sg/data/Backup.kt").readText()
        assertTrue(src.contains("private val FILES = listOf(\"gauges\", \"plate.png\", \"defs\", PICTURES, \"theme-thumbs\")"))
        assertTrue(src.contains("private const val PICTURES = \"backgrounds\""))
        // the same folder the pictures are kept in
        assertTrue(File("src/main/java/kg/forester/sg/ui/Wallpapers.kt").readText().contains("File(ctx.filesDir, \"backgrounds\")"))
    }

    @Test fun aPictureTooBigIsLeftOutAndTheRestStopsAtTheTotal() {
        val d = dir()
        val huge = file(d, "huge.webp", Backup.PICTURE_MAX + 1, 1)
        val pics = (1..8).map { file(d, "w$it.webp", 7L shl 20, 10L + it) } // 56 MB, newest first: w1, w2, …
        val left = ArrayList<File>()
        val kept = Backup.inCopy("backgrounds", d.listFiles()!!.toList(), left)
        assertEquals(pics.take(6).map { it.name }, kept.map { it.name })
        assertTrue(kept.sumOf { it.length() } <= Backup.PICTURES_MAX)
        assertEquals(setOf(huge.name, "w7.webp", "w8.webp"), left.map { it.name }.toSet())
        // the other folders go whole, as before
        assertEquals(9, Backup.inCopy("gauges", d.listFiles()!!.toList()).size)
        d.deleteRecursively()
    }

    @Test fun anOldBackupLeavesThePicturesOnTheUnit() {
        val unit = dir()
        File(unit, "backgrounds").mkdirs()
        File(unit, "backgrounds/w1.webp").writeText("on the unit")
        val old = dir()
        File(old, "gauges").mkdirs()
        File(old, "gauges/g.png").writeText("gauge")
        Backup.restoreFiles(old, unit)
        assertEquals("on the unit", File(unit, "backgrounds/w1.webp").readText())
        assertEquals("gauge", File(unit, "gauges/g.png").readText())
        unit.deleteRecursively(); old.deleteRecursively()
    }

    @Test fun aNewBackupBringsItsPicturesBack() {
        val unit = dir()
        File(unit, "backgrounds").mkdirs()
        File(unit, "backgrounds/w1.webp").writeText("on the unit")
        val copy = dir()
        File(copy, "backgrounds").mkdirs()
        File(copy, "backgrounds/w2.webp").writeText("from the copy")
        Backup.restoreFiles(copy, unit)
        assertEquals("from the copy", File(unit, "backgrounds/w2.webp").readText())
        assertEquals("on the unit", File(unit, "backgrounds/w1.webp").readText())
        unit.deleteRecursively(); copy.deleteRecursively()
    }
}
