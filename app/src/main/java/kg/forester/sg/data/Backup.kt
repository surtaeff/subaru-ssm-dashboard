package kg.forester.sg.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Backup of everything the user built up: the database (trips, refills, charts, battery), all settings
 * (calibration, layouts, own gauge designs…) and the user's pictures. A zip with the app's own folder layout:
 * databases/, shared_prefs/, files/. Daily copies go to Download/CarPulse, which outlives the app,
 * so data survives a reinstall (e.g. a release signed with another key).
 */
object Backup {
    private const val DB = "forester.db"
    // until the rename to CarPulse (0.9-beta21) the copies went to Download/SubaruDashboard as subaru-dashboard-*.zip:
    // those stay where they are and still restore (the check is the database inside, not the name)
    private const val FOLDER = "CarPulse"
    private const val KEEP = 7
    /** Prefs files worth keeping; "gauge_images" only holds a pending gallery request. */
    internal val PREFS = listOf("settings", "shortcuts", "custom_gauges", "plate", "voice", kg.forester.sg.addons.AddonStore.FILE)

    /** The settings a restore leaves out (see [withoutPrefs]): the fuel level last shown, which the sender gives fresh. */
    internal val RESTORE_DROP = setOf("fuelShownL", "fuelShownTankL")

    /** A SharedPreferences file's XML [xml] without the entries named [keys] (one self-closed element a line, as Android writes them). */
    internal fun withoutPrefs(xml: String, keys: Set<String>): String =
        xml.lines().filterNot { line -> keys.any { line.trimStart().startsWith("<") && line.contains("name=\"${it}\"") } }.joinToString("\n")

    /** A copy made before the add-ons has no addons file: the current one goes, and the next start migrates from the copy. */
    internal fun remigrate(restored: Set<String>): Boolean = "shared_prefs/${kg.forester.sg.addons.AddonStore.FILE}.xml" !in restored
    /**
     * Files under files/ (pictures); logs and caches are left out. «backgrounds»: the screens' and own themes' pictures;
     * «theme-thumbs»: the own themes' pictures in the theme sheet (ThemeThumbs.DIR).
     */
    private val FILES = listOf("gauges", "plate.png", "defs", PICTURES, "theme-thumbs")
    private const val PICTURES = "backgrounds"
    /** The screens' pictures are the bulk of a copy: one bigger than this is left out (with a line in the log)… */
    const val PICTURE_MAX = 8L shl 20
    /** …and all of them together stop here, the newest first. */
    const val PICTURES_MAX = 48L shl 20

    private fun dataDir(ctx: Context) = File(ctx.applicationInfo.dataDir)

    /**
     * The line after a copy is saved: with [newerOnly] (the database kept version 5, it has gas refills, see [write]) it
     * says which versions can't open it (uxfix #22).
     */
    fun savedText(newerOnly: Boolean): String =
        if (newerOnly) "Копия сохранена. Эту копию не открыть в версиях до 1.0-beta20: в ней есть заправки газом (ГБО)" else "Копия сохранена"

    /** Writes the copy; true when the older versions can't open it (the database kept version 5: gas refills, or unchecked). */
    fun write(ctx: Context, out: OutputStream): Boolean {
        var newerOnly = false
        // fold the write-ahead log into the database file before copying it
        runCatching { Repo.db.writableDatabase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() } }
        ZipOutputStream(out.buffered()).use { zip ->
            fun put(f: File, name: String) {
                if (!f.isFile) return
                zip.putNextEntry(ZipEntry(name))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            // without gas refills the database is written as the version 1.0-beta19 and older open (see Db.BACKUP_AS);
            // when that can't be checked it stays as it is
            val older = runCatching { Repo.db.refills(gas = true).isEmpty() }.getOrDefault(false)
            val dbFile = ctx.getDatabasePath(DB)
            if (dbFile.isFile) {
                zip.putNextEntry(ZipEntry("databases/$DB"))
                dbFile.inputStream().use { input ->
                    val head = ByteArray(100)
                    var n = 0
                    while (n < head.size) { val r = input.read(head, n, head.size - n); if (r < 0) break; n += r }
                    newerOnly = !(older && n == head.size && Db.relabel(head, Db.BACKUP_FROM, Db.BACKUP_AS))
                    zip.write(head, 0, n)
                    input.copyTo(zip)
                }
                zip.closeEntry()
            }
            PREFS.forEach { put(File(dataDir(ctx), "shared_prefs/$it.xml"), "shared_prefs/$it.xml") }
            FILES.forEach { name ->
                val f = File(ctx.filesDir, name)
                if (f.isDirectory) {
                    val left = ArrayList<File>()
                    inCopy(name, f.listFiles()?.toList().orEmpty(), left).forEach { put(it, "files/$name/${it.name}") }
                    left.forEach { android.util.Log.w("Backup", "left out of the copy (too big): files/$name/${it.name}, ${it.length()} B") }
                } else put(f, "files/$name")
            }
        }
        return newerOnly
    }

    /**
     * Replaces the current data with the backup in [input] and restarts the app (the open database and the
     * settings cached in memory would otherwise keep the old data). Returns an error text if the file is not
     * a backup of this app; then nothing is changed.
     */
    fun restore(ctx: Context, input: InputStream): String? {
        val tmp = File(ctx.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val target = File(tmp, e.name).canonicalFile
                if (!target.path.startsWith(tmp.canonicalPath + File.separator)) continue // no "../" escapes
                if (e.isDirectory) continue
                target.parentFile?.mkdirs()
                target.outputStream().use { zip.copyTo(it) }
            }
        }
        if (!File(tmp, "databases/$DB").isFile) {
            tmp.deleteRecursively()
            return "Это не резервная копия CarPulse"
        }
        // stop everything that writes, then swap the files and start over
        ctx.stopService(Intent(ctx, kg.forester.sg.service.EcuService::class.java))
        runCatching { Repo.db.close() }
        val db = ctx.getDatabasePath(DB)
        listOf(db, File(db.path + "-wal"), File(db.path + "-shm"), File(db.path + "-journal")).forEach { it.delete() }
        File(tmp, "databases/$DB").copyTo(db, overwrite = true)
        // the settings without the last fuel level shown: the backup's may be days old, the sender gives it fresh
        File(tmp, "shared_prefs/settings.xml").takeIf { it.isFile }?.let { f -> runCatching { f.writeText(withoutPrefs(f.readText(), RESTORE_DROP)) } }
        File(tmp, "shared_prefs").listFiles()?.forEach { it.copyTo(File(dataDir(ctx), "shared_prefs/${it.name}"), overwrite = true) }
        if (remigrate(File(tmp, "shared_prefs").listFiles().orEmpty().map { "shared_prefs/${it.name}" }.toSet()))
            File(dataDir(ctx), "shared_prefs/${kg.forester.sg.addons.AddonStore.FILE}.xml").delete()
        restoreFiles(File(tmp, "files"), ctx.filesDir)
        tmp.deleteRecursively()
        val restart = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        ctx.startActivity(restart)
        Runtime.getRuntime().exit(0)
        return null
    }

    /** What of the files of the folder files/[folder] goes into a copy; what is left out is added to [left]. */
    internal fun inCopy(folder: String, files: List<File>, left: MutableList<File>? = null): List<File> {
        if (folder != PICTURES) return files
        var total = 0L
        return files.filter { it.isFile }.sortedByDescending { it.lastModified() }.filter { f ->
            val n = f.length()
            val ok = n <= PICTURE_MAX && total + n <= PICTURES_MAX
            if (ok) total += n else left?.add(f)
            ok
        }
    }

    /**
     * The backup's files/ over the app's [filesDir]: what it holds is written, nothing else is touched — a copy made before
     * the pictures were in backups (no files/backgrounds) leaves the pictures on the unit as they are.
     */
    internal fun restoreFiles(from: File, filesDir: File) {
        from.listFiles()?.forEach { it.copyRecursively(File(filesDir, it.name), overwrite = true) }
    }

    fun suggestedName() = "carpulse-" + SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date()) + ".zip"

    /** Daily copy into Download/CarPulse (kept: the last [KEEP]); called from the hourly housekeeping. */
    fun autoBackupIfDue(ctx: Context) {
        val s = Repo.settings
        if (!s.autoBackup) return
        val now = System.currentTimeMillis()
        if (now - s.lastAutoBackupMs < 23 * 3600_000L) return
        if (Repo.db.refills().isEmpty() && Repo.db.trips(1).isEmpty()) return // nothing worth keeping yet
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= 29) writeToDownloads(ctx) else writeToLegacyDownloads(ctx)
        }.getOrDefault(false)
        if (ok) s.lastAutoBackupMs = now
    }

    @androidx.annotation.RequiresApi(29)
    private fun writeToDownloads(ctx: Context): Boolean {
        val cr = ctx.contentResolver
        val coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = cr.insert(coll, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, suggestedName())
            put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
        }) ?: return false
        cr.openOutputStream(uri)?.use { write(ctx, it) } ?: return false
        // older copies made by this install; the user's other files in the folder are not visible to the app anyway
        cr.query(
            coll, arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME),
            "${MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE 'carpulse-%'",
            arrayOf("%$FOLDER%"), "${MediaStore.Downloads.DATE_ADDED} DESC",
        )?.use { c ->
            var n = 0
            while (c.moveToNext()) if (++n > KEEP) cr.delete(Uri.withAppendedPath(coll, c.getLong(0).toString()), null, null)
        }
        return true
    }

    @Suppress("DEPRECATION")
    private fun writeToLegacyDownloads(ctx: Context): Boolean {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER)
        if (!dir.isDirectory && !dir.mkdirs()) return false
        File(dir, suggestedName()).outputStream().use { write(ctx, it) }
        dir.listFiles { f -> f.name.startsWith("carpulse-") }?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
        return true
    }

    fun lastAutoText(): String {
        val t = Repo.settings.lastAutoBackupMs
        return if (t == 0L) "ещё не было" else SimpleDateFormat("dd.MM.yy HH:mm", Locale.getDefault()).format(Date(t))
    }
}
