package kg.forester.sg.ecuflash

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** A write that was begun and not finished yet: enough to go on with it after anything, the app's death included. */
class FlashNote(val ecu: String, val family: EcuFamily, val name: String, val rom: String, val copy: String, val at: Long) {
    fun json(): String = JSONObject().put("ecu", ecu).put("family", family.name).put("name", name).put("rom", rom).put("copy", copy).put("at", at).toString()

    companion object {
        fun of(s: String): FlashNote? = runCatching {
            val o = JSONObject(s)
            FlashNote(o.getString("ecu"), EcuFamily.valueOf(o.getString("family")), o.optString("name"), o.getString("rom"), o.getString("copy"), o.optLong("at"))
        }.getOrNull()
    }
}

/**
 * The app's own folder of what was in the ECUs, apart from the editor's files, which the driver may delete or overwrite. A ROM
 * is named by its SHA-256 and taken only while it still has it.
 */
class FlashShelf(private val dir: File) {
    init { dir.mkdirs() }

    class Copy(val ecu: String, val sha: String, val at: Long)

    private val noteFile get() = File(dir, "note.json")
    private fun file(sha: String) = File(dir, "$sha.bin")
    private fun list(ecu: String) = File(dir, "$ecu.json")

    /** On the disk itself and read back, or an exception: a copy that is not there is worse than none asked for. */
    private fun write(f: File, b: ByteArray) {
        val tmp = File(dir, f.name + ".part")
        FileOutputStream(tmp).use { it.write(b); it.fd.sync() }
        if (!tmp.renameTo(f) || !f.readBytes().contentEquals(b)) throw FlashTrouble("не удалось сохранить копию прошивки: проверьте, есть ли место")
    }

    fun put(rom: ByteArray): String = EcuFamily.sha(rom).also { sha -> if (load(sha) == null) write(file(sha), rom) }

    fun load(sha: String): ByteArray? = runCatching { file(sha).takeIf { it.isFile }?.readBytes()?.takeIf { EcuFamily.sha(it) == sha } }.getOrNull()

    /** What was found in this ECU, the oldest first. */
    fun copies(ecu: String): List<Copy> = runCatching {
        val o = JSONObject(list(ecu).readText()).getJSONArray("copies")
        (0 until o.length()).map { o.getJSONObject(it) }.map { Copy(ecu, it.getString("sha"), it.optLong("at")) }
    }.getOrDefault(emptyList())

    /** [rom] is in the ECU [ecu]: kept for good. */
    fun keep(ecu: String, rom: ByteArray, at: Long): String {
        val sha = put(rom)
        val now = copies(ecu)
        if (now.none { it.sha == sha }) {
            val all = org.json.JSONArray()
            (now + Copy(ecu, sha, at)).forEach { all.put(JSONObject().put("sha", it.sha).put("at", it.at)) }
            write(list(ecu), JSONObject().put("copies", all).toString().toByteArray())
        }
        return sha
    }

    /** The copy that is in the ECU now, by the sums of its blocks. */
    fun same(ecu: String, family: EcuFamily, sums: List<Int>): ByteArray? =
        copies(ecu).asReversed().firstNotNullOfOrNull { c -> load(c.sha)?.takeIf { it.size == family.romSize && EcuFlasher.sums(family, it) == sums } }

    /** The ECU [rom] was once found in or written to, byte for byte; null: this file was in none of them. */
    fun whose(rom: ByteArray): String? {
        val sha = EcuFamily.sha(rom)
        return dir.listFiles().orEmpty().filter { it.name.endsWith(".json") && it.name != noteFile.name }.map { it.name.removeSuffix(".json") }
            .firstOrNull { ecu -> copies(ecu).any { it.sha == sha } }
    }

    fun note(): FlashNote? = noteFile.takeIf { it.isFile }?.let { f -> runCatching { FlashNote.of(f.readText()) }.getOrNull() }
    fun begin(n: FlashNote) = write(noteFile, n.json().toByteArray())
    fun done() { noteFile.delete() }
}
