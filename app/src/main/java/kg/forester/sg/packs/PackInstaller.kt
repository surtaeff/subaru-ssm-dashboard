package kg.forester.sg.packs

import kg.forester.sg.data.Updater
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Fetches, checks and unpacks one pack (spec 8.5): the room first, the download with its resume, the sha256 against
 * the catalog, the unpacking with its guards, the mark, then the swap that never leaves a half pack where the old one
 * was. Plain JVM: the tests run it on a temporary folder and a local server.
 */
class PackInstaller(
    /** The app's files folder: the packs' [PackInfo.dir]s are relative to it. */
    private val root: File,
    /** versionCode, for the mark. */
    private val app: Int,
    private val log: (String) -> Unit = {},
    private val free: (File) -> Long = { it.usableSpace },
    private val fetch: (url: String, part: File, size: Long, cancelled: () -> Boolean, progress: (Long, Long) -> Unit) -> Updater.Fetched =
        { url, part, size, cancelled, progress -> Updater.fetchResumable(url, part, size, cancelled, progress) },
    private val now: () -> Long = System::currentTimeMillis,
    /** Between the unpacking and the swap: the test of an interrupted install throws here. */
    private val beforeSwap: () -> Unit = {},
) {
    /** What the driver reads; [cause], when there is one, says what kind of failure it was (Failure.kind walks it). */
    open class Failed(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** The archive itself is refused (a path outside, too many files, too big): fetching it again gives the same. */
    class Refused(message: String) : Failed(message)

    enum class State { MISSING, INSTALLED, OUTDATED, LEGACY }

    private val packs = File(root, "packs")
    private val dl = File(packs, ".dl")

    fun target(p: PackInfo) = File(root, p.dir)
    fun part(p: PackInfo) = File(dl, p.file + ".part")

    /** What is on the unit for [p]. An older pack (another sha) still works: it is OUTDATED, not missing. */
    fun state(p: PackInfo): State {
        val t = target(p)
        val mark = markOf(p, t)
        if (mark.isFile && t.exists()) {
            val sha = runCatching { JSONObject(mark.readText()).optString("sha256") }.getOrDefault("")
            return if (sha.equals(p.sha256, ignoreCase = true)) State.INSTALLED else State.OUTDATED
        }
        if (t.isDirectory && legacy(t)) return State.LEGACY
        return State.MISSING
    }

    /** Bytes the pack takes now (0 when it isn't there). */
    fun bytes(p: PackInfo): Long = target(p).let { t -> if (t.isFile) t.length() else t.walkTopDown().filter { it.isFile }.sumOf { it.length() } }

    /** Downloads [p] from [urls] (in order) and puts it in place. Throws [Failed] with the driver's text. */
    fun install(p: PackInfo, urls: List<String>, cancelled: () -> Boolean = { false }, progress: (Long, Long) -> Unit = { _, _ -> }) {
        dl.mkdirs()
        val part = part(p)
        val need = (p.size - part.length()).coerceAtLeast(0) + maxOf(p.unpacked, if (p.isZip) p.size else 0) + RESERVE
        if (free(root) < need) throw Failed("Мало места: нужно ${(need + MB - 1) / MB} МБ")
        var ok = false
        var last: Throwable? = null
        loop@ for (url in urls) {
            // a file that came wrong is fetched once more from the start, then the next address
            for (attempt in 0..1) {
                val got = try {
                    // never more on the disk than the catalog's size (and one read): a server that sends a bigger file
                    // (whatever it says its length is) would otherwise fill the flash before the sha could refuse it
                    fetch(url, part, p.size, cancelled) { done, total ->
                        if (done > p.size) throw Failed("Пакет больше, чем должен быть")
                        progress(done, total)
                    }
                } catch (e: Throwable) {
                    if (cancelled()) throw Failed("Загрузка остановлена")
                    // too big is wrong, not cut: nothing in it to go on from
                    if (part.length() > p.size) part.delete()
                    last = e
                    log("pack ${p.id}: $url: $e")
                    continue@loop
                }
                if (got.sha.equals(p.sha256, ignoreCase = true)) { ok = true; break@loop }
                log("pack ${p.id}: sha mismatch, ${if (attempt == 0) "retry" else "next"}")
                part.delete()
            }
        }
        if (!ok) throw Failed(last?.let { kg.forester.sg.data.Failure.text(it, "Не удалось скачать") } ?: "Файл пришёл повреждённым", last)
        val tmp = File(packs, ".tmp-${p.id}")
        tmp.deleteRecursively()
        try {
            if (p.isZip) unzip(p, part, tmp) else {
                tmp.parentFile?.mkdirs()
                part.copyTo(tmp, overwrite = true)
            }
            beforeSwap()
            swap(p, tmp)
        } catch (e: Throwable) {
            tmp.deleteRecursively()
            // the archive passed its sha256: what failed after that (no room left while unpacking, an I/O error, a cut
            // before the swap) is not the file's, so it stays and a retry unpacks it without fetching it again (the
            // fetch finds the part whole and only hashes it). One whose content is refused goes: it would be the same
            if (e is Refused) part.delete() else log("pack ${p.id}: the verified archive is kept for the next try")
            if (e is Failed) throw e
            log("pack ${p.id}: install failed: $e")
            throw Failed(kg.forester.sg.data.Failure.text(e, "Не удалось установить пакет"), e)
        }
        part.delete()
        log("pack ${p.id}: ${p.size} B, sha ok, installed")
    }

    /** Only by the driver, with a confirmation: the app never deletes a pack by itself. */
    fun remove(p: PackInfo) {
        val t = target(p)
        if (t.isFile) t.delete() else t.deleteRecursively()
        markOf(p, t).delete()
        part(p).delete()
        log("pack ${p.id}: removed by the user")
    }

    /** At the start: an install cut between its two renames gets its old copy back. */
    fun recover() {
        packs.listFiles { f -> f.name.startsWith(".old-") }?.forEach { old ->
            val id = old.name.removePrefix(".old-")
            val dest = File(packs, ".dest-$id").takeIf { it.isFile }?.readText()?.let { File(root, it) }
            if (dest != null && !dest.exists()) old.renameTo(dest) else old.deleteRecursively()
            File(packs, ".dest-$id").delete()
        }
    }

    /** Housekeeping: parts older than a week and what interrupted installs left. Never a pack itself. */
    fun cleanup() {
        recover()
        val week = now() - 7 * 24 * 3600_000L
        dl.listFiles { f -> f.name.endsWith(".part") && f.lastModified() < week }?.forEach { it.delete() }
        packs.listFiles { f -> f.name.startsWith(".tmp-") }?.forEach { it.deleteRecursively() }
    }

    private fun unzip(p: PackInfo, zip: File, into: File) {
        into.mkdirs()
        val base = into.canonicalPath + File.separator
        val cap = if (p.unpacked > 0) (p.unpacked * 1.01).toLong() else Long.MAX_VALUE
        var total = 0L
        var count = 0
        val buf = ByteArray(64 * 1024)
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val name = e.name.replace('\\', '/')
                val parts = name.split('/').filter { it.isNotEmpty() }
                if (name.startsWith("/") || parts.any { it == ".." } || (parts.firstOrNull()?.contains(':') == true)) throw Refused("В пакете чужой путь: $name")
                val rel = parts.drop(p.strip)
                if (rel.isEmpty()) continue
                val target = File(into, rel.joinToString("/")).canonicalFile
                if (!target.path.startsWith(base)) throw Refused("В пакете чужой путь: $name")
                if (e.isDirectory) { target.mkdirs(); continue }
                if (p.files > 0 && ++count > p.files) throw Refused("В пакете больше файлов, чем должно быть")
                target.parentFile?.mkdirs()
                target.outputStream().use { o ->
                    while (true) {
                        val n = z.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > cap) throw Refused("Пакет больше, чем должен быть")
                        o.write(buf, 0, n)
                    }
                }
            }
        }
    }

    /** The old copy aside, the new one in, the old one gone; [recover] undoes a cut between the renames. */
    private fun swap(p: PackInfo, tmp: File) {
        val dest = target(p)
        dest.parentFile?.mkdirs()
        val old = File(packs, ".old-${p.id}")
        old.deleteRecursively()
        File(packs, ".dest-${p.id}").writeText(p.dir)
        if (dest.exists() && !dest.renameTo(old)) throw Failed("Не удалось заменить старую версию")
        markOf(p, dest).delete()
        if (!tmp.renameTo(dest)) {
            old.renameTo(dest)
            throw Failed("Не удалось установить пакет")
        }
        markOf(p, dest).writeText(
            JSONObject().put("id", p.id).put("sha256", p.sha256).put("installedAt", now()).put("app", app).toString(),
        )
        old.deleteRecursively()
        File(packs, ".dest-${p.id}").delete()
    }

    companion object {
        const val MB = 1024L * 1024
        /** Room left over after an install, for the logs and the rest of the app. */
        const val RESERVE = 20 * MB
        const val MARK = ".pack.json"

        /** A zip pack's mark is inside its folder, a file pack's beside it. */
        fun markOf(p: PackInfo, target: File): File = if (p.isZip) File(target, MARK) else File(target.path + MARK)

        /** The assistant's model fetched before packs (vosk-ru, vosk-en): kept and counted as installed. */
        fun legacy(dir: File) = File(dir, "am").isDirectory || File(dir, "conf").isDirectory

        /** Something usable is there: a marked pack (any version) or a legacy model. */
        fun present(p: PackInfo, target: File): Boolean = markOf(p, target).isFile && target.exists() || (p.isZip && target.isDirectory && legacy(target))
    }
}
