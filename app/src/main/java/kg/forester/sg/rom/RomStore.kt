package kg.forester.sg.rom

import android.content.Context
import kg.forester.sg.ecuflash.EcuFamily
import kg.forester.sg.ecuflash.EcuKnown
import kg.forester.sg.ssm.RomRaiderXml
import kg.forester.sg.ssm.SsmTrace
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** The ROM open in the editor: kept here, so another screen or a turn of the display loses no edit. */
class RomOpen(val file: File, val session: RomSession, val missing: List<String>) {
    /** [RomSession.bytes] as last saved: closing asks only when something is newer. */
    var saved: ByteArray = session.original
    val unsaved: Boolean get() = !session.bytes.contentEquals(saved)
}

object RomWork {
    /** Each is a megabyte or more, twice over, on a head unit with little memory. */
    const val MOST = 3
    /** The ROMs open side by side, in the order they were opened. */
    val all = MutableStateFlow<List<RomOpen>>(emptyList())
    /** The one on the screen; null: the list of files, with the open ones kept. */
    val open = MutableStateFlow<RomOpen?>(null)
    /** The name of the table shown, so the other ROM comes up at the same one. */
    var table: String? = null

    /** The one already open from [f]: opened a second time, its edits would be in one of them and not in the other. */
    fun of(f: File): RomOpen? = all.value.firstOrNull { it.file == f }

    /** Shows [o], beside those already open; false: there are [MOST] of them. */
    fun show(o: RomOpen): Boolean {
        if (o !in all.value) { if (all.value.size >= MOST) return false; all.value += o }
        open.value = o
        return true
    }

    /** The one opened last of those left comes up. */
    fun close(o: RomOpen) {
        all.value -= o
        if (open.value === o) open.value = all.value.lastOrNull()
        if (all.value.isEmpty()) table = null
    }

    /** Up by one with every edit. */
    val version = MutableStateFlow(0)
    /** What was copied last: it outlives the ROM it came from, to go into another one. */
    val piece = MutableStateFlow<RomPiece?>(null)
}

/** The app's own folder of ROMs and, in «defs», of definitions: both can be filled by a file manager too. */
class RomStore(private val dir: File, private val cache: File) {
    val defsDir: File = File(dir, "defs")
    init { defsDir.mkdirs() }

    fun list(): List<File> = dir.listFiles { f -> f.isFile && f.extension.lowercase() in EXT }.orEmpty().sortedByDescending { it.lastModified() }
    private fun defFiles(): List<File> = defsDir.listFiles { f -> f.isFile && f.extension.equals("xml", true) }.orEmpty().sortedBy { it.name }
    fun defCount(): Int = defFiles().size

    private fun readAll(s: InputStream, max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = s.read(buf)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > max) return null
            out.write(buf, 0, n)
        }
    }

    private fun safe(name: String): String = name.substringAfterLast('/').replace(Regex("""[^\p{L}\p{N} _.()\[\]+-]"""), "_").trim('.', ' ').ifEmpty { "rom.bin" }

    /**
     * Copies a picked ROM into the folder; the file, or why not. An older one of the same name with other bytes stays.
     * From a .zip, as ROMs are sent in chats, every ROM in it is taken; the first is the answer.
     */
    fun importRom(input: InputStream, name: String): Pair<File?, String?> = try {
        input.buffered().use { s ->
            s.mark(4)
            val zip = s.read() == 'P'.code && s.read() == 'K'.code
            s.reset()
            if (zip) unzipRoms(s) else {
                val b = readAll(s, RomFiles.MAX)
                if (b == null) null to "файл не читается или слишком большой" else RomFiles.problem(name, b)?.let { null to it } ?: (keep(b, name) to null)
            }
        }
    } catch (e: Exception) { SsmTrace.log("rom import: $e"); null to "файл не читается" }

    private fun unzipRoms(s: InputStream): Pair<File?, String?> {
        val taken = ArrayList<File>()
        ZipInputStream(s).use { z ->
            while (taken.size < 20) {
                val e = z.nextEntry ?: break
                val n = safe(e.name)
                if (e.isDirectory || n.substringAfterLast('.', "").lowercase() !in EXT) continue
                val b = readAll(z, RomFiles.MAX) ?: continue
                if (RomFiles.problem(n, b) == null) taken += keep(b, n)
            }
        }
        return taken.firstOrNull() to (if (taken.isEmpty()) "в архиве нет файла прошивки (.bin)" else null)
    }

    private fun keep(b: ByteArray, name: String): File {
        var n = safe(name).let { if (it.substringAfterLast('.', "").lowercase() in EXT) it else "$it.bin" }
        val stem = n.substringBeforeLast('.'); val ext = n.substringAfterLast('.')
        var i = 2
        while (File(dir, n).let { it.exists() && !it.readBytes().contentEquals(b) }) n = "$stem ($i).$ext".also { i++ }
        return File(dir, n).also { write(it, b) }
    }

    /** An .xml or a .zip of them (a repository as GitHub packs it): how many were taken, or why none. */
    fun importDefs(input: InputStream, name: String): Pair<Int, String?> = try {
        input.buffered().use { s ->
            s.mark(4)
            val zip = s.read() == 'P'.code && s.read() == 'K'.code
            s.reset()
            if (zip) unzip(s) else {
                val b = readAll(s, DEF_MAX)
                if (b == null || !isDef(b)) 0 to "это не описание прошивки ECUFlash (.xml с <rom> и <romid>)"
                else { write(File(defsDir, safe(name).removeSuffix(".xml") + ".xml"), b); 1 to null }
            }
        }
    } catch (e: Exception) { SsmTrace.log("rom definitions: $e"); 0 to "файл не читается" }

    private fun isDef(b: ByteArray): Boolean = RomRaiderXml.text(b.copyOf(minOf(b.size, HEAD))).let { t -> Regex("""<rom[\s>]""").containsMatchIn(t) && "<romid>" in t && "<roms" !in t }

    /** Only the names' last parts are used, so nothing in an archive can be written outside the folder. */
    private fun unzip(s: InputStream): Pair<Int, String?> {
        val tmp = File(cache, "romdefs").apply { deleteRecursively(); mkdirs() }
        try {
            // SubaruDefs holds every ROM twice, in metric and in US units: the metric ones where there are both
            val metric = File(tmp, "metric").apply { mkdirs() }
            val other = File(tmp, "other").apply { mkdirs() }
            var room = 300L * 1024 * 1024
            ZipInputStream(s).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.isDirectory || !e.name.endsWith(".xml", true)) continue
                    val b = readAll(z, DEF_MAX) ?: continue
                    room -= b.size
                    if (room < 0) return 0 to "архив слишком большой"
                    if (isDef(b)) File(if ("metric" in e.name.lowercase()) metric else other, safe(e.name)).writeBytes(b)
                }
            }
            val taken = LinkedHashMap<String, File>()
            for (d in listOf(other, metric)) d.listFiles().orEmpty().forEach { taken[it.name.lowercase()] = it }
            taken.values.forEach { it.copyTo(File(defsDir, it.name), overwrite = true) }
            return if (taken.isEmpty()) 0 to "в архиве нет описаний ECUFlash" else taken.size to null
        } finally { tmp.deleteRecursively() }
    }

    private fun head(f: File): RomDefParser.Head? = runCatching {
        val b = f.inputStream().use { s -> ByteArray(minOf(HEAD.toLong(), f.length()).toInt()).also { b -> var n = 0; while (n < b.size) { val k = s.read(b, n, b.size - n); if (k < 0) break; n += k } } }
        RomDefParser.head(RomRaiderXml.text(b))
    }.getOrNull()

    /** What the driver's definitions say of the ECU with this ID: its family and the versions known for it; null: nothing, or two different things. */
    fun known(ecuId: String): EcuKnown? = known(defFiles().mapNotNull { head(it) }, ecuId)

    /** Opens [f] with the definition made for it among the driver's; the open ROM, or why not. */
    fun open(f: File): Pair<RomOpen?, String?> {
        val b = runCatching { f.readBytes() }.getOrNull() ?: return null to "файл не читается"
        RomFiles.problem(f.name, b)?.let { return null to it }
        val heads = defFiles().mapNotNull { d -> head(d)?.let { it to d } }
        val own = heads.firstOrNull { (h, _) -> RomDefs.fits(b, h.internalId, h.internalIdAt) }
            ?: return null to (if (heads.isEmpty()) "сначала загрузите описания таблиц" else "нет описания для прошивки" + (RomDefs.idIn(b)?.let { " $it" } ?: ""))
        // the ROM's own file and what it includes, one after another
        val byId = heads.associate { (h, d) -> h.xmlId.uppercase() to d }
        val read = LinkedHashMap<String, RomDefFile>()
        val todo = ArrayDeque(listOf(own.second))
        while (todo.isNotEmpty()) {
            val d = RomDefParser.parse(RomRaiderXml.text(todo.removeFirst().readBytes())) ?: continue
            if (read.put(d.xmlId.uppercase(), d) != null) continue
            d.includes.mapNotNull { byId[it.uppercase()] }.forEach { todo.addLast(it) }
        }
        val mine = read[own.first.xmlId.uppercase()] ?: return null to "описание ${own.second.name} не читается"
        val r = RomDefs.resolve(mine, read.values.toList())
        val s = RomSession(f.name, b, r.def)
        if (s.tables.isEmpty()) return null to (if (r.missing.isEmpty()) "в описании нет таблиц для этой прошивки" else "не хватает файла описаний ${r.missing.joinToString(", ")}")
        return RomOpen(f, s, r.missing) to null
    }

    /** The edits as a new file with the list of changes beside it; the file, or why not. Read back before it counts as saved. */
    fun save(o: RomOpen): Pair<File?, String?> = try {
        val b = o.session.build()
        if (b == null) null to "контрольная сумма не сошлась, файл не записан" else {
            val f = File(dir, RomFiles.nextName(o.file.name, dir.list().orEmpty().toSet()))
            write(f, b)
            if (!f.readBytes().contentEquals(b)) { f.delete(); null to "файл записался с ошибкой и удалён" }
            else {
                runCatching { File(dir, f.nameWithoutExtension + ".txt").writeText(o.session.changesText()) }
                o.saved = o.session.bytes.copyOf()
                f to null
            }
        }
    } catch (e: Exception) { SsmTrace.log("rom save: $e"); null to "не удалось записать файл" }

    /** Whole or not at all: a unit that loses power in the middle leaves no half of a ROM under a ROM's name. */
    private fun write(f: File, b: ByteArray) {
        val tmp = File(f.parentFile, f.name + ".part")
        java.io.FileOutputStream(tmp).use { it.write(b); it.fd.sync() }
        if (!tmp.renameTo(f)) { tmp.delete(); error("rename ${f.name}") }
    }

    fun delete(f: File) { f.delete(); File(f.parentFile, f.nameWithoutExtension + ".txt").delete() }

    companion object {
        internal fun known(heads: List<RomDefParser.Head>, ecuId: String): EcuKnown? {
            val own = heads.filter { ecuId.isNotEmpty() && it.ecuId == ecuId.uppercase() }
            val family = own.map { EcuFamily.of(it.method, it.memmodel) }.distinct().singleOrNull() ?: return null
            val ids = own.mapNotNull { h -> h.internalIdAt?.takeIf { h.internalId.isNotEmpty() }?.let { h.internalId to it } }.distinct()
            return if (ids.isEmpty()) null else EcuKnown(family, ids)
        }

        private const val DEF_MAX = 6 * 1024 * 1024
        private const val HEAD = 64 * 1024
        private val EXT = setOf("bin", "hex", "rom")

        /** Slow the first time (makes the folders): off the main thread. */
        fun of(ctx: Context): RomStore = RomStore(File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "roms"), ctx.cacheDir)
    }
}
