package kg.forester.sg

import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.SsmClient
import kg.forester.sg.ssm.TcuReset
import kg.forester.sg.ui.DtcDef
import kg.forester.sg.ui.DtcHit
import kg.forester.sg.ui.DtcRepo
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A unit that runs the engine and the 4EAT keeps the gearbox's codes among the engine's: the gearbox's side has to show them. */
class Beta49SharedCodesTest {
    private val table = JSONArray(File("src/main/assets/ssm_dtc.json").readText()).let { a ->
        (0 until a.length()).map { i ->
            a.getJSONObject(i).let { DtcDef(it.getString("code"), it.getString("desc"), it.getString("tmp").drop(2).toInt(16), it.getString("mem").drop(2).toInt(16), it.getInt("bit")) }
        }
    }
    private fun hits(vararg codes: String) = codes.map { c -> DtcHit(table.first { it.code == c }, current = true, memorized = true) }

    @Test fun theGearboxSideShowsItsCodesOnly() {
        val all = hits("P0122", "P0118", "P0743", "P0748", "P1703", "P0778", "P0113")
        assertEquals(listOf("P0743", "P0748", "P1703", "P0778"), DtcRepo.gearboxSide(all).map { it.def.code })
        assertEquals("only the engine's", emptyList<DtcHit>(), DtcRepo.gearboxSide(hits("P0122", "P0420", "P1595")))
        // a set bit nobody knows may be anybody's: it is not kept quiet
        val odd = DtcHit(DtcDef("???", "", 0xA3, 0xC3, 1), current = true, memorized = false)
        assertEquals(listOf(odd), DtcRepo.gearboxSide(listOf(odd)))
    }

    @Test fun everyCodeOfTheTableIsPutOnTheRightSide() {
        val box = table.map { it.code }.filter(DtcRepo::ofGearbox).toSet()
        for (c in listOf("P0700", "P0705", "P0710", "P0720", "P0731", "P0741", "P0758", "P0817", "P0883", "P0957", "P1711", "P1799", "P1840")) assertTrue(c, c in box)
        for (c in listOf("P0101", "P0301", "P0500", "P0600", "P1101", "P1518", "P1601", "P2098", "U0101", "11", "")) assertFalse(c, DtcRepo.ofGearbox(c))
    }

    @Test fun theSharedUnitIsAskedAtTheEnginesAddress() {
        assertEquals(SsmClient.TCU, DtcRepo.unitAt(gearboxSide = true, shared = false))
        assertEquals(SsmClient.ECU, DtcRepo.unitAt(gearboxSide = true, shared = true))
        assertEquals(SsmClient.ECU, DtcRepo.unitAt(gearboxSide = false, shared = true))
        assertEquals(SsmClient.ECU, DtcRepo.unitAt(gearboxSide = false, shared = false))
    }

    /** Nobody answers at 0x18 there: the button says why, and not that a unit was silent. */
    @Test fun theAdaptationsAreNotResetWhereThereIsNoUnitOfItsOwn() {
        assertEquals(TcuReset.Block.IN_ENGINE, TcuReset.block(TcuReset.Line(inEngine = true)))
        assertEquals(TcuReset.Block.NO_TCU, TcuReset.block(TcuReset.Line()))
        assertEquals("no link comes first", TcuReset.Block.NO_LINK, TcuReset.block(TcuReset.Line(connected = false, inEngine = true)))
        assertEquals(TcuReset.Block.NO_CM2, TcuReset.block(TcuReset.Line(tcu = EcuInit("A11111", "1122334455", ByteArray(48)))))
    }

    /** What was read on the gearbox's side is all the unit's codes: the journal and the report get them as the engine's, once. */
    @Test fun theJournalGetsThemOnceAsTheEngines() {
        val s = File("src/main/java/kg/forester/sg/ui/DtcScreen.kt").readText()
        assertTrue("CodeJournal.readByHand(tcu, r)" in s && "DtcRepo.note(tcu, r, demo = false" in s)
        assertTrue("val tcu = dest == SsmClient.TCU" in s)
        assertTrue("if (unitTcu == side) hits = shown" in s)
    }
}
