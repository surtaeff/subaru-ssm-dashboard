package kg.forester.sg.data

import java.io.File

/**
 * Choosing a file to open or a place to save one, on a head unit that may have no gallery and no «Файлы» app at all
 * (Allwinner K2401, 1.0-beta20: nothing answered GET_CONTENT for a picture, the app crashed). The system pickers are tried in
 * [imageSteps] / [documentSteps] / [saveSteps] order, each one that has no activity skipped ([launchFirst]); with none
 * left the app's own list takes over (ui/SafePick.kt). Here: the order and the file list, no Android in it.
 */
object FilePick {
    /** One way of asking the system for a file. */
    sealed class Step {
        /** ACTION_GET_CONTENT, OPENABLE: [mimes] one type, or several as EXTRA_MIME_TYPES. */
        data class GetContent(val mimes: List<String>) : Step()
        /** ACTION_OPEN_DOCUMENT (DocumentsUI). */
        data class OpenDocument(val mimes: List<String>) : Step()
        /** ACTION_PICK on MediaStore's pictures: the old gallery way, which some head units' galleries answer only. */
        object PickImage : Step() { override fun toString() = "PickImage" }
        /** MediaStore.ACTION_PICK_IMAGES, the system photo picker (Android 13+). */
        object PhotoPicker : Step() { override fun toString() = "PhotoPicker" }
        /** ACTION_CREATE_DOCUMENT: a place and a name for a new file. */
        data class CreateDocument(val mime: String, val name: String) : Step()
    }

    const val ANY = "*/*"
    private const val IMAGE = "image/*"

    fun imageSteps(sdk: Int): List<Step> = buildList {
        add(Step.GetContent(listOf(IMAGE)))
        add(Step.OpenDocument(listOf(IMAGE)))
        add(Step.PickImage)
        if (sdk >= 33) add(Step.PhotoPicker)
        add(Step.GetContent(listOf(ANY)))
    }

    fun documentSteps(mimes: List<String>): List<Step> {
        val m = mimes.filter { it.isNotBlank() }.ifEmpty { listOf(ANY) }
        return listOf(Step.OpenDocument(m), Step.GetContent(m), Step.GetContent(listOf(ANY))).distinct()
    }

    fun saveSteps(mime: String, name: String): List<Step> = listOf(Step.CreateDocument(mime, name))

    /**
     * Launches the first of [steps] that starts: one with no activity (ActivityNotFoundException), one the system won't
     * let us start (SecurityException) or any other failure to launch is told to [skipped] and the next is tried.
     * The step that started, or null when none did and the app's own picker must take over.
     */
    fun <S> launchFirst(steps: List<S>, launch: (S) -> Unit, skipped: (S, Throwable) -> Unit = { _, _ -> }): S? {
        for (s in steps) {
            try {
                launch(s)
                return s
            } catch (e: Exception) {
                skipped(s, e)
            }
        }
        return null
    }

    // ---- the app's own list ----

    val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")

    fun ext(name: String): String = name.substringAfterLast('.', "").lowercase()

    /** [name] is one of [exts] (lower case, without the dot); an empty set takes any file. */
    fun matches(name: String, exts: Set<String>): Boolean = exts.isEmpty() || ext(name) in exts

    data class Entry(val file: File, val dir: Boolean, val name: String, val size: Long, val modified: Long)

    /**
     * What [dir] shows: folders first by name, then the files of [exts], newest first. Hidden ones (a dot first) are
     * left out; an unreadable folder is an empty list, not an error.
     */
    fun list(dir: File, exts: Set<String>): List<Entry> {
        val all = runCatching { dir.listFiles() }.getOrNull() ?: return emptyList()
        val dirs = ArrayList<Entry>()
        val files = ArrayList<Entry>()
        for (f in all) {
            val name = f.name
            if (name.startsWith(".")) continue
            if (f.isDirectory) dirs += Entry(f, true, name, 0, f.lastModified())
            else if (f.isFile && matches(name, exts)) files += Entry(f, false, name, f.length(), f.lastModified())
        }
        dirs.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        files.sortWith(compareByDescending<Entry> { it.modified }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        return dirs + files
    }

    /** The root of a storage volume from an app folder on it: «/storage/1A2B-3C4D/Android/data/kg…/files» → «/storage/1A2B-3C4D». */
    fun volumeRoot(appDir: String): String? {
        val i = appDir.indexOf("/Android/data/")
        return if (i > 0) appDir.substring(0, i) else null
    }

    /** A place to start from in the app's own list. */
    data class Root(val title: String, val dir: File)

    /**
     * The places, in this order, each once (by its real path) and only if it is a folder that can be read: [main] is the
     * phone's own memory with its usual folders, [volumes] the USB sticks and memory cards.
     */
    fun roots(main: File?, volumes: List<File>, canRead: (File) -> Boolean = { it.isDirectory && it.canRead() }): List<Root> {
        val out = ArrayList<Root>()
        val seen = HashSet<String>()
        fun add(title: String, dir: File) {
            val key = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (key in seen || !canRead(dir)) return
            seen += key
            out += Root(title, dir)
        }
        if (main != null) {
            add("Загрузки", File(main, "Download"))
            add("Документы", File(main, "Documents"))
            add("Фото (DCIM)", File(main, "DCIM"))
            add("Картинки", File(main, "Pictures"))
            add("Память", main)
        }
        for (v in volumes) add("USB / карта: ${v.name}", v)
        return out
    }

    /** A file name a folder takes: no slashes or other marks a file system refuses, never empty. */
    fun safeName(name: String): String =
        name.map { if (it == '/' || it == '\\' || it == ':' || it == '*' || it == '?' || it == '"' || it == '<' || it == '>' || it == '|' || it.code < 32) '_' else it }
            .joinToString("").trim().trimStart('.').ifEmpty { "file" }

    /** [name] in [dir] or, when taken, «name (2).ext», «name (3).ext»… */
    fun freeName(dir: File, name: String): File {
        val f = File(dir, name)
        if (!f.exists()) return f
        val base = name.substringBeforeLast('.', name)
        val dot = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var k = 2
        while (true) {
            val c = File(dir, "$base ($k)$dot")
            if (!c.exists()) return c
            k++
        }
    }
}
