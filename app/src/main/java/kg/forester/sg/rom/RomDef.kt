package kg.forester.sg.rom

import kg.forester.sg.ssm.RrExpr
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The ROM editor (add-on «Редактор прошивок», experimental; asked for by a user and the owner, 2026-12-28): a ROM file and
 * the tables an ECUFlash definition gives for it. Files only: what talks to the ECU is in ecuflash/. The definitions are the driver's own files, none come with the app (SubaruDefs state no licence).
 *
 * What a cell is kept as; [lo]..[hi] is what fits.
 */
enum class RomStorage(val bytes: Int, val lo: Double, val hi: Double) {
    UINT8(1, 0.0, 255.0), INT8(1, -128.0, 127.0), UINT16(2, 0.0, 65535.0), INT16(2, -32768.0, 32767.0),
    UINT32(4, 0.0, 4294967295.0), INT32(4, -2147483648.0, 2147483647.0), FLOAT(4, -3.4e38, 3.4e38);

    private fun at(b: ByteArray, at: Int, little: Boolean): ByteBuffer =
        ByteBuffer.wrap(b, at, bytes).order(if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)

    fun read(b: ByteArray, at: Int, little: Boolean): Double = at(b, at, little).let { w ->
        when (this) {
            UINT8 -> (w.get().toInt() and 0xFF).toDouble()
            INT8 -> w.get().toDouble()
            UINT16 -> (w.short.toInt() and 0xFFFF).toDouble()
            INT16 -> w.short.toDouble()
            UINT32 -> (w.int.toLong() and 0xFFFFFFFFL).toDouble()
            INT32 -> w.int.toDouble()
            FLOAT -> w.float.toDouble()
        }
    }

    /** Writes [raw], rounded and kept inside what fits; what was written. */
    fun write(b: ByteArray, at: Int, raw: Double, little: Boolean): Double {
        val v = raw.coerceIn(lo, hi).let { if (this == FLOAT) it else Math.rint(it) }
        val w = at(b, at, little)
        when (this) {
            UINT8, INT8 -> w.put(v.toInt().toByte())
            UINT16, INT16 -> w.putShort(v.toInt().toShort())
            UINT32, INT32 -> w.putInt(v.toLong().toInt())
            FLOAT -> w.putFloat(v.toFloat())
        }
        return if (this == FLOAT) v.toFloat().toDouble() else v
    }

    companion object {
        fun of(s: String): RomStorage? = when (s.trim().lowercase()) {
            "uint8" -> UINT8; "int8" -> INT8; "uint16" -> UINT16; "int16" -> INT16
            "uint32" -> UINT32; "int32" -> INT32; "float" -> FLOAT
            else -> null
        }
    }
}

/** How a cell's bytes become the number shown, and back. [states]: a switch instead, its names with their bytes. */
class RomScaling(
    val name: String, val units: String, private val to: RrExpr?, private val from: RrExpr?, val decimals: Int,
    val min: Double?, val max: Double?, val inc: Double?, val storage: RomStorage?, val little: Boolean,
    val states: List<Pair<String, ByteArray>> = emptyList(),
) {
    fun value(raw: Double): Double = to?.eval(raw) { _, _ -> null } ?: Double.NaN
    fun raw(value: Double): Double = from?.eval(value) { _, _ -> null } ?: Double.NaN
}

/** An axis: its cells in the ROM at [addr], or [labels] (a static one); with neither only its count is known. */
class RomAxis(val name: String, val addr: Int?, val elements: Int, val scaling: RomScaling?, val labels: List<String>)

class RomTable(
    val name: String, val category: String, val description: String, val level: Int, val addr: Int,
    val scaling: RomScaling, val x: RomAxis?, val y: RomAxis?, private val swap: Boolean,
) {
    val cols: Int = x?.elements ?: 1
    val rows: Int = y?.elements ?: 1
    val count: Int = cols * rows
    val switch: Boolean get() = scaling.states.isNotEmpty()
    private val size = scaling.states.maxOfOrNull { it.second.size } ?: ((scaling.storage?.bytes ?: 0) * count)

    /** The number of the cell in column [c], row [r]: how selections name it. */
    fun cell(c: Int, r: Int): Int = r * cols + c

    /** Where a cell lies: the columns run fastest, or the rows in a swapped table. */
    fun at(cell: Int): Int {
        val r = cell / cols
        val c = cell % cols
        return addr + (if (swap) c * rows + r else cell) * scaling.storage!!.bytes
    }

    val span: IntRange get() = addr until addr + size

    fun inside(romSize: Int): Boolean = size > 0 && addr >= 0 && addr + size <= romSize &&
        listOfNotNull(x, y).all { a -> a.addr == null || (a.scaling?.storage != null && a.addr >= 0 && a.addr + a.elements * a.scaling.storage.bytes <= romSize) }
}

/** The ROM a definition is for, with all its tables. [checksum]: its «checksummodule», the kind of the checksum. */
class RomDef(
    val xmlId: String, val internalId: String, val internalIdAt: Int?, val ecuId: String, val car: String, val checksum: String,
    val tables: List<RomTable>,
)

/** One definition file as it stands, before its base fills in the rest. */
class RomDefFile internal constructor(
    val xmlId: String, val internalId: String, val internalIdAt: Int?, val ecuId: String, val car: String, val checksum: String,
    val includes: List<String>, internal val scalings: Map<String, RomScaling>, internal val tables: List<RawTable>,
)

internal class RawTable(val attrs: Map<String, String>, val description: String, val axes: List<RawAxis>) {
    val name: String get() = attrs["name"].orEmpty()
}

internal class RawAxis(val attrs: Map<String, String>, val labels: List<String>) {
    val name: String get() = attrs["name"].orEmpty()
    /** 'X' or 'Y': by the type in a base, by the bare name «X» or «Y» in a ROM's own file. */
    val kind: Char? get() = attrs["type"].orEmpty().let { t -> if (t.contains("X Axis", true)) 'X' else if (t.contains("Y Axis", true)) 'Y' else null }
        ?: name.uppercase().singleOrNull()?.takeIf { it == 'X' || it == 'Y' }
}

/** Reads ECUFlash definitions (<rom> with <romid>, <include>, <scaling>, <table>). */
object RomDefParser {
    fun parse(file: String): RomDefFile? = runCatching { read(file) }.getOrNull()

    /** What a file is for, from its beginning alone: a folder of hundreds is searched by this, and only the right ones are read whole. */
    class Head(val xmlId: String, val internalId: String, val internalIdAt: Int?, val ecuId: String = "", val method: String = "", val memmodel: String = "")

    fun head(file: String): Head? {
        val id = Regex("""<romid>(.*?)</romid>""", RegexOption.DOT_MATCHES_ALL).find(file)?.groupValues?.get(1) ?: return null
        fun of(tag: String) = Regex("""<$tag>\s*(.*?)\s*</$tag>""").find(id)?.groupValues?.get(1).orEmpty()
        val xml = of("xmlid").ifEmpty { of("internalidstring") }
        return if (xml.isEmpty()) null else Head(xml, of("internalidstring"), hex(of("internalidaddress")), of("ecuid").uppercase(), of("flashmethod"), of("memmodel"))
    }

    private fun attrs(xp: XmlPullParser): Map<String, String> = (0 until xp.attributeCount).associate { xp.getAttributeName(it).lowercase() to xp.getAttributeValue(it) }

    private fun read(file: String): RomDefFile? {
        val xp = XmlPullParserFactory.newInstance().newPullParser()
        runCatching { xp.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
        xp.setInput(StringReader(file.removePrefix("\uFEFF").replace(Regex("""<\?xml\s[^>]*\?>"""), "").trim()))
        val id = HashMap<String, String>()
        val includes = ArrayList<String>()
        val scalings = LinkedHashMap<String, RomScaling>()
        val tables = ArrayList<RawTable>()
        var rom = false
        while (true) {
            val ev = xp.next()
            if (ev == XmlPullParser.END_DOCUMENT) break
            if (ev != XmlPullParser.START_TAG) continue
            when (xp.name.lowercase()) {
                "rom" -> if (rom) break else rom = true
                "romid" -> children(xp) { id[xp.name.lowercase()] = text(xp) }
                "include" -> text(xp).takeIf { it.isNotEmpty() }?.let { includes += it }
                "scaling" -> scaling(xp)?.let { s ->
                    // the same switch may stand there twice with other bytes for a state: all of them are its
                    val was = scalings[s.name]
                    scalings[s.name] = if (was == null || s.states.isEmpty() || was.states.isEmpty()) s
                        else copy(s, (was.states + s.states).distinctBy { (n, b) -> n to b.toList() })
                }
                "table" -> tables += table(xp)
                else -> if (!rom) return null
            }
        }
        if (!rom || (id["xmlid"].isNullOrEmpty() && id["internalidstring"].isNullOrEmpty())) return null
        val car = listOf("year", "market", "make", "model", "submodel", "transmission").mapNotNull { id[it]?.takeIf(String::isNotEmpty) }.joinToString(" ")
        return RomDefFile(id["xmlid"].orEmpty().ifEmpty { id.getValue("internalidstring") }, id["internalidstring"].orEmpty(), hex(id["internalidaddress"]),
            id["ecuid"].orEmpty().uppercase(), car, id["checksummodule"].orEmpty(), includes, scalings, tables)
    }

    private fun text(xp: XmlPullParser): String {
        val sb = StringBuilder()
        var depth = 1
        while (depth > 0) when (xp.next()) {
            XmlPullParser.START_TAG -> depth++
            XmlPullParser.END_TAG -> depth--
            XmlPullParser.TEXT -> if (depth == 1) sb.append(xp.text)
            XmlPullParser.END_DOCUMENT -> return sb.toString().trim()
        }
        return sb.toString().trim()
    }

    /** [each] is called on every child's start tag and must read it to its end. */
    private inline fun children(xp: XmlPullParser, each: () -> Unit) {
        while (true) when (xp.next()) {
            XmlPullParser.START_TAG -> each()
            XmlPullParser.END_TAG, XmlPullParser.END_DOCUMENT -> return
        }
    }

    private fun scaling(xp: XmlPullParser): RomScaling? {
        val a = attrs(xp)
        val states = ArrayList<Pair<String, ByteArray>>()
        children(xp) {
            val d = attrs(xp)
            bytes(d["value"].orEmpty())?.let { states += d["name"].orEmpty() to it }
            text(xp)
        }
        val name = a["name"] ?: return null
        return RomScaling(name, a["units"].orEmpty(), a["toexpr"]?.let(RrExpr::parse), a["frexpr"]?.let(RrExpr::parse),
            Regex("""%\d*\.(\d+)f""").find(a["format"].orEmpty())?.groupValues?.get(1)?.toInt()?.coerceIn(0, 6) ?: if (a["format"].orEmpty().contains('d')) 0 else 2,
            a["min"]?.toDoubleOrNull(), a["max"]?.toDoubleOrNull(), a["inc"]?.toDoubleOrNull(), RomStorage.of(a["storagetype"].orEmpty()),
            a["endian"].equals("little", true), states)
    }

    private fun copy(s: RomScaling, states: List<Pair<String, ByteArray>>) =
        RomScaling(s.name, s.units, null, null, s.decimals, s.min, s.max, s.inc, s.storage, s.little, states)

    private fun table(xp: XmlPullParser): RawTable {
        val a = attrs(xp)
        var description = a["description"].orEmpty()
        val axes = ArrayList<RawAxis>()
        children(xp) {
            when (xp.name.lowercase()) {
                "table" -> {
                    val b = attrs(xp)
                    val labels = ArrayList<String>()
                    children(xp) { if (xp.name.equals("data", true)) labels += text(xp) else text(xp) }
                    axes += RawAxis(b, labels)
                }
                "description" -> description = text(xp)
                else -> text(xp)
            }
        }
        return RawTable(a, description, axes)
    }

    private fun bytes(s: String): ByteArray? = s.filterNot { it.isWhitespace() }.takeIf { it.isNotEmpty() && it.length % 2 == 0 }
        ?.let { t -> runCatching { ByteArray(t.length / 2) { i -> t.substring(i * 2, i * 2 + 2).toInt(16).toByte() } }.getOrNull() }

    /** Addresses stand there bare ("c0c34") and with «0x». */
    internal fun hex(s: String?): Int? = s?.trim()?.lowercase()?.removePrefix("0x")?.toLongOrNull(16)?.takeIf { it in 0..Int.MAX_VALUE }?.toInt()
}

object RomDefs {
    /** [missing]: the bases it wants that are not among the files. */
    class Resolved(val def: RomDef, val missing: List<String>)

    /** [f] with what its bases (among [all]) fill in: what the ROM's own file says goes first. */
    fun resolve(f: RomDefFile, all: List<RomDefFile>): Resolved {
        val byId = all.associateBy { it.xmlId.uppercase() }
        val chain = ArrayList<RomDefFile>()
        val missing = LinkedHashSet<String>()
        fun walk(d: RomDefFile) {
            if (chain.any { it === d }) return
            chain += d
            for (i in d.includes) byId[i.uppercase()]?.let(::walk) ?: missing.add(i)
        }
        walk(f)
        val scalings = HashMap<String, RomScaling>()
        // the farthest base first, each nearer file over it
        for (d in chain.asReversed()) scalings.putAll(d.scalings)
        val names = LinkedHashSet<String>()
        for (d in chain.asReversed()) d.tables.forEach { names += it.name }
        val layers = chain.map { d -> d.tables.associateBy { it.name } }
        val tables = names.mapNotNull { n -> build(layers.mapNotNull { it[n] }, scalings) }
        fun first(get: (RomDefFile) -> String) = chain.firstNotNullOfOrNull { get(it).takeIf(String::isNotEmpty) }.orEmpty()
        return Resolved(RomDef(f.xmlId, f.internalId.ifEmpty { f.xmlId }, chain.firstNotNullOfOrNull { it.internalIdAt }, first { it.ecuId }, f.car.ifEmpty { first { it.car } },
            first { it.checksum }, tables), missing.toList())
    }

    /** [layers]: the same table from the ROM's own file to the farthest base. Null without an address or with half of it unknown. */
    private fun build(layers: List<RawTable>, scalings: Map<String, RomScaling>): RomTable? {
        fun attr(k: String) = layers.firstNotNullOfOrNull { it.attrs[k]?.takeIf(String::isNotBlank) }
        val addr = RomDefParser.hex(attr("address")) ?: return null
        val scaling = scalings[attr("scaling") ?: return null] ?: return null
        val kinds = layers.flatMap { t -> t.axes.mapNotNull { it.kind } }.distinct()
        val axes = kinds.associateWith { k -> axis(layers.flatMap { t -> t.axes.filter { a -> same(a, k, layers) } }, scalings) }
        // an axis of no known length: the cells cannot be counted
        if (axes.values.any { it == null }) return null
        val y = axes['Y']
        val x = axes['X']
        // a line of cells runs across the screen whichever axis it has
        return RomTable(layers[0].name, attr("category").orEmpty(), layers.firstNotNullOfOrNull { it.description.takeIf(String::isNotEmpty) }.orEmpty(),
            attr("level")?.toIntOrNull() ?: 0, addr, scaling, x ?: y, if (x == null) null else y, attr("swapxy").equals("true", true) && x != null && y != null)
            .takeIf { it.switch || scaling.storage != null }
    }

    /** An axis named in full in a ROM's own file has no type there: it is the base's of that name. */
    private fun same(a: RawAxis, kind: Char, layers: List<RawTable>): Boolean =
        (a.kind ?: layers.firstNotNullOfOrNull { t -> t.axes.firstOrNull { it.name == a.name && it.kind != null }?.kind }) == kind

    private fun axis(layers: List<RawAxis>, scalings: Map<String, RomScaling>): RomAxis? {
        fun attr(k: String) = layers.firstNotNullOfOrNull { it.attrs[k]?.takeIf(String::isNotBlank) }
        val labels = layers.firstNotNullOfOrNull { it.labels.takeIf(List<String>::isNotEmpty) }.orEmpty()
        val n = attr("elements")?.toIntOrNull() ?: labels.size
        if (n !in 1..1024) return null
        val name = layers.map { it.name }.firstOrNull { it.length > 1 } ?: layers.firstOrNull()?.name.orEmpty()
        val s = attr("scaling")?.let { scalings[it] }?.takeIf { it.storage != null }
        return RomAxis(name, RomDefParser.hex(attr("address")).takeIf { s != null }, n, s, labels)
    }

    /** The file among [files] made for this ROM: the one whose id stands in the ROM where the file says. */
    fun find(rom: ByteArray, files: List<RomDefFile>): RomDefFile? = files.firstOrNull { fits(rom, it.internalId, it.internalIdAt) }

    fun fits(rom: ByteArray, id: String, at: Int?): Boolean = id.isNotEmpty() && at != null && at + id.length <= rom.size &&
        id.indices.all { rom[at + it] == id[it].code.toByte() }

    /** The calibration's name in a Subaru ROM, where their definitions look for it: eight letters and digits. */
    fun idIn(rom: ByteArray): String? = listOf(0x2000, 0x200, 0x2004, 0x2030, 0x4000).firstNotNullOfOrNull { at ->
        if (at + 8 > rom.size) null
        else String(rom, at, 8, Charsets.ISO_8859_1).takeIf { s -> s.all { it in 'A'..'Z' || it in '0'..'9' } && s.any(Char::isLetter) && s.any(Char::isDigit) }
    }
}
