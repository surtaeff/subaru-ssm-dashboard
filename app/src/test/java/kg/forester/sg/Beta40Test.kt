package kg.forester.sg

import kg.forester.sg.ecuflash.EcuFamily
import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.RomFacts
import kg.forester.sg.ssm.RomProbe
import kg.forester.sg.ssm.RomRaider
import kg.forester.sg.ssm.SsmClient
import kg.forester.sg.ssm.TcuParams
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Beta40Test {
    /** Capability bytes with [bits] (byte index of the init, bit) set: made up, no unit's own. */
    private fun unit(vararg bits: Pair<Int, Int>): EcuInit {
        val c = ByteArray(32)
        for ((byte, bit) in bits) c[byte - 8] = (c[byte - 8].toInt() or (1 shl bit)).toByte()
        return EcuInit("A11111", "1122334455", c)
    }
    private val box = arrayOf(16 to 6, 16 to 5, 16 to 3, 16 to 0)

    /** One unit for the engine and the 4EAT: silent at 0x18, its init at 0x01 lists the transmission's values. */
    @Test fun aUnitThatRunsTheGearboxTooIsKnownByItsOwnList() {
        assertTrue(TcuParams.inEngine(0x01, unit(*box)))
        assertTrue(TcuParams.inEngine(0x02, unit(*box)))
        assertFalse("an ordinary engine unit has its transmission at 0x18", TcuParams.inEngine(SsmClient.ECU, unit(*box)))
        assertFalse("the same unit of a manual car", TcuParams.inEngine(0x01, unit(8 to 7, 8 to 6)))
        assertFalse("one flag alone is no gearbox", TcuParams.inEngine(0x01, unit(16 to 6)))
        assertFalse(TcuParams.inEngine(0x01, null))
        assertFalse("an init cut short", TcuParams.inEngine(0x01, EcuInit("A11111", "1122334455", ByteArray(4))))
        val read = TcuParams.supported(unit(*box))
        assertEquals(setOf(TcuParams.ATF_OLD, TcuParams.GEAR, TcuParams.LOCK_UP, TcuParams.TURBINE, TcuParams.RANGE), read.toSet())
    }

    /** Its values are asked of the engine unit, and its trouble codes stay the engine's: read twice, they would count double. */
    @Test fun theSharedUnitIsReadAtTheEnginesAddress() {
        val s = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        val poll = s.substring(s.indexOf("private suspend fun pollTcu("), s.indexOf("private fun tcuWanted()"))
        assertTrue("client.read(addrs, if (inEngine != null) SsmClient.ECU else SsmClient.TCU)" in poll)
        assertTrue("if (inEngine == null) tcuWatch.pollAlongside" in poll)
        assertEquals("only a unit of its own becomes the transmission's", 1, Regex("Repo\\.tcuInit\\.value = ").findAll(poll).count())
        assertTrue("a new connection may be another car", "tcuInEngine = null" in s.substring(0, s.indexOf("private suspend fun pollTcu(")).substringAfter("tcuAddrs = null; tcuMisses = 0"))
    }

    /** The first SH7055 units are flashed in another way: their method is not one of ours, whatever the chip is called. */
    @Test fun theEarlySh7055IsRefused() {
        assertNull(EcuFamily.of("fxt02", "SH7055"))
        assertNull(EcuFamily.of("wrx04", "SH7055"))
    }

    // ---------------------------------------------------------------- the SF5's 1904400505

    private val sf5 = "1904400505"
    private val base by lazy { RomRaider.parseBase(File("src/main/assets/romraider_ssm.json").readText()) }

    @After fun back() { EcuParams.mafCounts = RomFacts.MAF_COUNTS }

    /** Its airflow is 250 g/s over the whole word: 833 at 741 rpm is an idle of 3.2 g/s, not 8.3; everybody else's stays. */
    @Test fun theAirflowIsCountedAsThisRomDoes() {
        val at = intArrayOf(EcuParams.RPM_H, EcuParams.RPM_L, EcuParams.MAF_H, EcuParams.MAF_L)
        val raw = byteArrayOf(0x0B, 0x95.toByte(), 0x03, 0x41)
        assertEquals(8.33f, EcuParams.decode(at, raw, 0L).mafGs!!, 1e-4f)
        EcuParams.mafCounts = RomFacts.mafCounts(sf5)
        val s = EcuParams.decode(at, raw, 0L)
        assertEquals(833 * 250f / 65535f, s.mafGs!!, 1e-3f)
        assertEquals(0.257f, s.loadGRev!!, 5e-3f)
        assertEquals(250f, EcuParams.decode(at, byteArrayOf(0x0B, 0x95.toByte(), -1, -1), 0L).mafGs!!, 1e-3f)
        assertEquals(RomFacts.MAF_COUNTS, RomFacts.mafCounts("1B04400405"), 0f)
        assertEquals(RomFacts.MAF_COUNTS, RomFacts.mafCounts(""), 0f)
    }

    /** RomRaider's own airflow and what it works out of it (the load per revolution) go by the same scale. */
    @Test fun theLoggersAirflowFollows() {
        val defs = base.first
        val at = intArrayOf(EcuParams.RPM_H, EcuParams.RPM_L, EcuParams.MAF_H, EcuParams.MAF_L)
        val raw = byteArrayOf(0x0B, 0x95.toByte(), 0x03, 0x41)
        fun read(all: List<kg.forester.sg.ssm.RrParam>) = RomRaider.decode(all.filter { it.id == "P12" || it.id == "P200" }, at, raw, all)
        assertEquals(8.33, read(defs).getValue("P12"), 1e-6)
        val mine = read(RomFacts.fixed(defs, sf5))
        assertEquals(3.178, mine.getValue("P12"), 1e-3)
        assertEquals(0.257, mine.getValue("P200"), 1e-3)
        // the driver's own definition file has it right already: not scaled twice
        val own = defs.map { if (it.id == "P12") it.copy(expr = kg.forester.sg.ssm.RrExpr.parse("x/65535*250")) else it }
        assertEquals(3.178, read(RomFacts.fixed(own, sf5)).getValue("P12"), 1e-3)
        assertTrue("the others' list is left as it is", RomFacts.fixed(defs, "1B04400405") === defs)
        val service = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        assertTrue("set before anybody sees the new ECU", service.indexOf("EcuParams.mafCounts = ") in 1 until service.indexOf("Repo.ecuInit.value = init\n"))
        assertFalse("every list goes through it", Regex("\\ball = defs\\(\\)").containsMatchIn(service))
    }

    /** An address the owner of the same unit gave: read on the car first, kept only if an IAM is there. */
    @Test fun theOwnersIamAddressIsReadFirst() {
        val e1 = base.second.getValue("1B04400405").first { it.id == "E1" }.copy(addr = RomProbe.STD_IAM, len = 1)
        val own = RomFacts.iam(sf5).single()
        assertTrue(RomFacts.iam("1B04400405").isEmpty())
        fun run(refused: Boolean = false, vararg bytes: Pair<Int, Int>) = runBlocking {
            val m = mapOf(EcuParams.RPM_H to 0x0B, EcuParams.RPM_L to 0x95, EcuParams.MAF_H to 3, EcuParams.MAF_L to 0x41, EcuParams.INJ_PW to 10,
                EcuParams.MAP to 35, EcuParams.AF_CORR to 132, EcuParams.AF_LEARN to 123) + bytes
            RomProbe.probe(RomProbe.donors(sf5, base.second, RomProbe.Anchor.entries.toSet(), RomProbe.DONORS),
                { reqs -> reqs.map { r -> if (refused && own in r) null else ByteArray(r.size) { (m[r[it]] ?: 0).toByte() } } }, e1, RomFacts.iam(sf5)) {}
        }!!
        val hit = run(false, own to 16)
        assertEquals(listOf(RomProbe.Pick("E1", own, 1, -1)), hit.found!!.picks)
        assertEquals("80224A=10 10 10 10", hit.extra)
        assertFalse("found is not mute", hit.mute)
        val p = RomProbe.params(RomProbe.Entry(hit.found, "", 0L)) { e1 }.single()
        assertEquals(own, p.addr); assertTrue(p.desc, p.desc.startsWith(RomProbe.NOTE) && "80224A" in p.desc)
        // nothing there, or something that is no IAM: the last resort as before, and the log has what was read
        val none = run(false, own to 0x80)
        assertNull(none.found); assertTrue(none.extra, none.extra.startsWith("80224A=80 80 80 80 0000F9=00"))
        assertEquals(listOf(RomProbe.Pick("E1", RomProbe.STD_IAM, 1, -1)), run(false, RomProbe.STD_IAM to 16).found!!.picks)
        assertEquals("a refusal costs the others nothing", RomProbe.STD_IAM, run(true, RomProbe.STD_IAM to 16).found!!.picks.single().addr)
    }

    /** A search that gave up before the address was known is made once more, and only once. */
    @Test fun anOldSearchIsMadeOnceMoreForANewAddress() {
        val own = RomFacts.iam(sf5)
        val old = RomProbe.Entry(null, "нет", 0L, tries = RomProbe.RETRIES, seen = "LOAD:E2@131310=0/5 0000F9=00 00 00 00")
        assertFalse(RomProbe.due(old, 1L)); assertTrue(RomProbe.untried(old, own))
        assertFalse(RomProbe.untried(old.copy(seen = "80224A= 0000F9=00"), own))
        assertFalse("another ROM", RomProbe.untried(old, RomFacts.iam("1B04400405")))
        assertFalse("found already", RomProbe.untried(RomProbe.Entry(RomProbe.Found(listOf("0000F9"), emptyList(), emptyList()), "", 0L), own))
    }
}
