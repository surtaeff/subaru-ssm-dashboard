package kg.forester.sg.packs

import org.json.JSONObject

/**
 * One content pack: a 3D body, an engine, the boards' 3D views, a screen's firmware, the assistant's model. The
 * catalog in the APK lists them with their sha256 (the APK's signature vouches for it); the files live in the
 * «packs» pre-release on GitHub, named by the start of their sha256, so a file an older APK points to is never
 * replaced.
 */
data class PackInfo(
    val id: String,
    /** body, engine, boards3d, usbscreen_fw, voice_model. */
    val group: String,
    /** The add-on it belongs to: it is fetched and shown only while that one is on. */
    val addon: String,
    val title: String,
    val file: String,
    /** "zip": unpacked into [dir]; "file": stored as [dir] itself. */
    val format: String,
    /** Leading path components a zip's entries lose (a model zipped with its own folder). */
    val strip: Int,
    val size: Long,
    /** The unpacked bytes: the room it needs and the cap against a bomb; 0 = not checked. */
    val unpacked: Long,
    /** The most entries the zip may hold; 0 = not checked. */
    val files: Int,
    val sha256: String,
    /** Relative to the app's files folder. */
    val dir: String,
    /** Where to fetch it, tried in order; empty = the catalog's base + [file]. */
    val urls: List<String> = emptyList(),
    /** The same content's place in the APK's assets (a -PbundlePacks build has it there). */
    val asset: String = "",
    /** A file inside the pack (zip) that shows it is there in the assets; "" for a file pack. */
    val probe: String = "",
    /** The sha256 of the source tree it was built from (tools/packs/build_packs.py): the test of a stale catalog. */
    val tree: String = "",
) {
    val isZip: Boolean get() = format == "zip"
}

class PackCatalog(val base: String, val packs: List<PackInfo>) {
    private val byId = packs.associateBy { it.id }
    operator fun get(id: String): PackInfo? = byId[id]

    fun urls(p: PackInfo): List<String> = p.urls.ifEmpty { listOf(base + p.file) }

    fun ofAddon(addon: String): List<PackInfo> = packs.filter { it.addon == addon }

    companion object {
        const val ASSET = "packs/catalog.json"
        val EMPTY = PackCatalog("", emptyList())

        fun parse(json: String): PackCatalog {
            val o = JSONObject(json)
            val a = o.getJSONArray("packs")
            return PackCatalog(o.optString("base"), (0 until a.length()).map { i ->
                val p = a.getJSONObject(i)
                val urls = p.optJSONArray("urls")?.let { u -> (0 until u.length()).map { u.getString(it) } }.orEmpty()
                PackInfo(
                    p.getString("id"), p.getString("group"), p.getString("addon"), p.optString("title", p.getString("id")),
                    p.getString("file"), p.optString("format", "zip"), p.optInt("strip", 0), p.getLong("size"),
                    p.optLong("unpacked", 0), p.optInt("files", 0), p.getString("sha256"), p.getString("dir"), urls,
                    p.optString("asset"), p.optString("probe"), p.optString("tree"),
                )
            })
        }
    }
}
