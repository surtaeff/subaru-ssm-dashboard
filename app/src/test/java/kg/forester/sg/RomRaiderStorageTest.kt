package kg.forester.sg

import kg.forester.sg.ssm.RomRaider
import kg.forester.sg.ssm.RomRaiderXml
import kg.forester.sg.ssm.RrExpr
import kg.forester.sg.ssm.RrParam
import kg.forester.sg.service.EngineGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** How a parameter's bytes become its raw number: storage type, width and sign as RomRaider's convertor takes them. */
class RomRaiderStorageTest {
    private val base by lazy { RomRaider.parseBase(File("src/main/assets/romraider_ssm.json").readText()) }

    private fun ext(id: String, rom: String) = base.second.getValue(rom).single { it.id == id }

    private fun floatBytes(v: Float) = java.lang.Float.floatToIntBits(v).let { b -> ByteArray(4) { k -> (b shr (24 - 8 * k)).toByte() } }

    private fun decode(p: RrParam, bytes: ByteArray) = RomRaider.decode(listOf(p), p.addresses, bytes, listOf(p)).getValue(p.id)

    /**
     * E36 Target Boost (4-byte): RomRaider v370 gives "float" on every conversion but the first (kPa absolute), and
     * that one was read as a 32-bit integer: 1520 mmHg came out as ~1.5e8 kPa and the target boost card and the
     * boost rules got nonsense.
     */
    @Test fun e36TargetBoostIsAFloatOnItsKpaConversionToo() {
        val p = ext("E36", "134291236F")
        assertEquals("kPa absolute", p.units)
        assertEquals("float", p.storage)
        assertEquals(1520 * 0.1333224, decode(p, floatBytes(1520f)), 1e-3)
    }

    /** E145 Gear lists its float without a length: four bytes are read, not one. */
    @Test fun e145GearFloatReadsFourBytes() {
        val p = ext("E145", "6144D87207")
        assertEquals(1, p.len)
        assertEquals(4, p.addresses.size)
        assertEquals(3.0, decode(p, floatBytes(3f)), 1e-9)
    }

    /** RomRaider takes intN signed at the width read: an int16 at one address 0xFF is −1, not 255. */
    @Test fun signedAtTheWidthRead() {
        fun p(storage: String, len: Int) = RrParam("T", RrParam.Kind.STD, 1, "T", "T", "", 0x8D, len, -1, "", "0", storage,
            RrExpr.parse("x"), emptyList(), emptyMap())
        assertEquals(-1.0, p("int16", 1).raw(byteArrayOf(0xFF.toByte())), 0.0)
        assertEquals(-2.0, p("int16", 2).raw(byteArrayOf(0xFF.toByte(), 0xFE.toByte())), 0.0)
        assertEquals(-1.0, p("int8", 1).raw(byteArrayOf(0xFF.toByte())), 0.0)
        assertEquals(255.0, p("", 1).raw(byteArrayOf(0xFF.toByte())), 0.0)
        assertEquals(65534.0, p("", 2).raw(byteArrayOf(0xFF.toByte(), 0xFE.toByte())), 0.0)
    }

    /** P148 Steering Angle Sensor lists two addresses: one int16, high byte at 0x8D, low at 0x15A, as RomRaider reads it. */
    @Test fun severalAddressesAreOneValue() {
        val p148 = base.first.single { it.id == "P148" }
        assertEquals(listOf(0x8D, 0x15A), p148.addresses.toList())
        assertEquals(-1.0, decode(p148, byteArrayOf(0xFF.toByte(), 0xFF.toByte())), 0.0)
        assertEquals(-450.0, decode(p148, byteArrayOf(0xFE.toByte(), 0x3E.toByte())), 0.0)
        assertEquals(300.0, decode(p148, byteArrayOf(0x01, 0x2C)), 0.0)
        // both bytes go into the read list
        assertEquals(listOf(0x8D, 0x15A), RomRaider.readList(listOf(p148), base.first).toList())
        // the driver's own logger.xml the same way
        val own = RomRaiderXml.parse("""
            <parameter id="P148" name="Steering Angle Sensor" ecubyteindex="52" ecubit="3" target="2">
              <address>0x00008D</address>
              <address>0x00015A</address>
              <conversions><conversion units="degrees" storagetype="int16" expr="x" format="0" /></conversions>
            </parameter>""".trimIndent()).params.single()
        assertEquals(listOf(0x15A), own.more)
        assertTrue(RomRaiderXml.same(own, p148))
        assertEquals(-450.0, decode(own, byteArrayOf(0xFE.toByte(), 0x3E.toByte())), 0.0)
    }

    private fun std(id: String) = base.first.single { it.id == id }
    private val ff = byteArrayOf(0xFF.toByte(), 0xFF.toByte())

    /** MGHQMW3K (2A12007305) lists the MAF and both front O2 sensors and answers FFFF for them: 655.35 g/s, 327.7 V. */
    @Test fun aTwoByteValueOfAllOnesIsNoReading() {
        for (id in listOf("P12", "P14", "P16")) {
            val p = std(id)
            assertTrue(id, RomRaider.decode(listOf(p), p.addresses, ff, base.first).isEmpty())
            assertEquals(id, 1, RomRaider.decode(listOf(p), p.addresses, byteArrayOf(0xFF.toByte(), 0xFE.toByte()), base.first).size)
        }
        // one byte at the top is a real wide open throttle (746T4Z4J), and a signed −1 is a number
        assertEquals(100.0, decode(std("P13"), byteArrayOf(0xFF.toByte())), 1e-9)
        assertEquals(-1.0, decode(std("P148"), ff), 0.0)
    }

    /** The engine stopped with the key on: the last load per revolution stayed on the card and in the log. */
    @Test fun aValueWithNoneNowIsTakenOut() {
        val rpm = std("P8"); val maf = std("P12"); val load = std("P200")
        val params = listOf(rpm, maf, load)
        val read = RomRaider.readList(params, base.first)
        val stopped = mapOf(0x0E to 0, 0x0F to 0, 0x13 to 0, 0x14 to 20)
        val got = RomRaider.decode(params, read, ByteArray(read.size) { (stopped[read[it]] ?: 0).toByte() }, base.first)
        assertEquals(0.0, got.getValue("P8"), 0.0)
        assertEquals(setOf("P200"), RomRaider.noValue(params, got.keys, read, base.first))
        // not in this read (the slow round's, another list): its last value stays
        assertEquals(emptySet<String>(), RomRaider.noValue(params, setOf("P8"), rpm.addresses, base.first))
        assertEquals(emptySet<String>(), RomRaider.noValue(params, params.map { it.id }.toSet(), read, base.first))
    }

    @Test fun whatTheCardsCallNoReadingIsNotInTheLogEither() {
        val iam = std("P90"); val flkc = std("P91"); val coolant = std("P2")
        val v = mapOf("P90" to 15.94, "P91" to 31.75, "P2" to 88.0)
        assertEquals(mapOf("P2" to 88.0), kg.forester.sg.data.Unread.strip(v, listOf(iam, flkc, coolant)))
        val good = mapOf("P90" to 1.0, "P91" to -1.4, "P2" to 88.0)
        assertEquals(good, kg.forester.sg.data.Unread.strip(good, listOf(iam, flkc, coolant)))
    }

    /** A float at an address that doesn't divide by 4 is a slip of the definition: E39 of 3C42164006 at FFC66D. */
    @Test fun aFloatAtAnUnevenAddressIsLeftOut() {
        val (good, bad) = RomRaider.wellPlaced(base.second)
        assertEquals(mapOf(
            "3C42164006" to listOf("E39"), "3C421A4006" to listOf("E39"), "2F0A366106" to listOf("E45", "E63", "E64", "E65"),
            "52125A5007" to listOf("E48"), "52125A5107" to listOf("E48"), "5212785007" to listOf("E48"), "5212785107" to listOf("E48"),
            "6204504007" to listOf("E57")), bad.mapValues { (_, l) -> l.map { it.id }.sorted() })
        assertEquals(base.second.keys, good.keys)
        assertEquals(base.second.values.sumOf { it.size } - 11, good.values.sumOf { it.size })
        // values that are no floats stay wherever they are: one byte sits anywhere
        assertTrue(good.getValue("3C42164006").any { it.id == "E59" && it.addr == 0xFFB511 })
        // these two ROMs have no other feedback knock value: the live pull is the standard byte again, the FLKC not added twice
        for (rom in listOf("3C42164006", "3C421A4006")) {
            assertTrue(rom, good.getValue(rom).none { it.id in EngineGuard.FBKC_IDS })
            assertTrue(rom, good.getValue(rom).any { it.id == "E41" })
        }
        assertEquals(-2.8f, EngineGuard.livePull(-2.8f, null, true, -1.4f)!!, 0f)
        // 2F0A366106 keeps its FBKC, its base has a sound one
        assertTrue(good.getValue("2F0A366106").any { it.id == "E39" })
    }

    /** The driver's own logger.xml goes through the same choice. */
    @Test fun ownXmlTakesTheStorageOfTheOtherConversions() {
        val d = RomRaiderXml.parse("""
            <ecuparam id="E36" name="Target Boost (4-byte)*" target="1">
              <ecu id="134291236F"><address length="4">0xFF4BA8</address></ecu>
              <conversions>
                <conversion units="kPa absolute" expr="x*0.1333224" format="0.00" />
                <conversion units="bar absolute" storagetype="float" expr="x*0.001333224" format="0.000" />
              </conversions>
            </ecuparam>
        """.trimIndent())
        val p = d.ext.single().param
        assertEquals("float", p.storage)
        assertTrue(p.units.startsWith("kPa"))
    }
}
