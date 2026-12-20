package kg.forester.sg

import kg.forester.sg.service.AvcsProbe
import kg.forester.sg.service.EngineGuard
import kg.forester.sg.service.afterLinkLoss
import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.RomRaider
import kg.forester.sg.ssm.RrParam
import kg.forester.sg.ui.Metrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AvcsProbeTest {
    private val defs: List<RrParam> by lazy { RomRaider.parseBase(File("src/main/assets/romraider_ssm.json").readText()).first }

    private fun caps(hex: String) = hex.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    /** The AT sibling's init (UPS9HPYF, 2026-11-22): byte 14 = FE, byte 43 = FC, every cam and current listed. */
    private val siblingCaps = caps("73 FA CB 84 0A 03 FE A8 00 00 00 61 CE 54 FD B0 00 00 0F 20 00 00 00 00 80 DC 00 00 5D 1F 30 80 F0 22 00 FC 40 FB 00 E1 00 00 00 00 00 00 C1 00")

    /** The same caps with the other cams' and currents' bits off: what Vlad's MT revision may answer. */
    private val bitsOff = siblingCaps.copyOf().also { it[14 - 8] = 0x80.toByte(); it[43 - 8] = 0x00 }

    private fun listed(c: ByteArray) = defs.filter { it.kind == RrParam.Kind.STD && it.addr >= 0 && (it.capByte < 0 || EcuInit("", "", c).supports(it.capByte, it.capBit)) }
        .map { it.id }.toSet()

    @Test fun vladsAddressesAreRomRaidersOnes() {
        val byId = defs.associateBy { it.id }
        // as Vlad sent them: P48/P49 0x3C/0x3D, P83/P84 0x118/0x119 (x-50 °), P52/P53 0x40/0x41, P87/P88 0x11C/0x11D (x*32 mA)
        val want = mapOf("P48" to 0x3C, "P49" to 0x3D, "P83" to 0x118, "P84" to 0x119, "P52" to 0x40, "P53" to 0x41, "P87" to 0x11C, "P88" to 0x11D)
        for ((id, addr) in want) assertEquals(id, addr, byId.getValue(id).addr)
        assertEquals(30.0, byId.getValue("P49").expr!!.eval(80.0) { _, _ -> null }!!, 1e-9)
        assertEquals(640.0, byId.getValue("P87").expr!!.eval(20.0) { _, _ -> null }!!, 1e-9)
        assertEquals(mapOf("ocvInR" to "P52", "ocvInL" to "P53", "ocvExR" to "P87", "ocvExL" to "P88"), EngineGuard.OCV_ROLES)
        assertTrue(EngineGuard.ocvRoles(false).isEmpty())
    }

    @Test fun theFamilyIsTdDsA2wdList() {
        val o = org.json.JSONObject(File("../tools/romraider/ecuid_to_rom_TDD_Alpha.json").readText())
        val ids = o.keys().asSequence().filter { k ->
            val a = o.getJSONArray(k)
            (0 until a.length()).any { a.getJSONObject(it).optString("xmlid").startsWith("A2WD") }
        }.toSet()
        assertEquals(ids, AvcsProbe.A2WD)
        assertTrue(AvcsProbe.family("3c04784316"))
        assertFalse(AvcsProbe.family("2F04207006"))
    }

    @Test fun aListingEcuIsNotProbed() {
        val l = listed(siblingCaps)
        assertTrue(l.containsAll(listOf("P48", "P49", "P83", "P84", "P52", "P53", "P87", "P88")))
        assertTrue(AvcsProbe.candidates("3C04504316", siblingCaps, defs, l, both = true, currents = true).isEmpty())
    }

    @Test fun vladsRomWithTheBitsOffIsProbedForAll() {
        val l = listed(bitsOff)
        assertTrue("P48" in l && "P49" !in l)
        assertEquals(listOf("P49", "P83", "P84"), AvcsProbe.candidates("3C04784316", bitsOff, defs, l, both = true, currents = false).map { it.id })
        assertEquals(listOf("P52", "P53", "P87", "P88"), AvcsProbe.candidates("3C04784316", bitsOff, defs, l, both = false, currents = true).map { it.id })
        assertEquals(7, AvcsProbe.candidates("3C04784316", bitsOff, defs, l, both = true, currents = true).size)
        assertTrue(AvcsProbe.candidates("3C04784316", bitsOff, defs, l, both = false, currents = false).isEmpty())
    }

    @Test fun anotherEcuOnlyWhereItsCapsSayNothing() {
        // its caps answer stops at byte 39: byte 43 unknown, byte 14 known (the left intake's bit off means none)
        val short = bitsOff.copyOf(32)
        val l = listed(short)
        assertEquals(listOf("P83", "P84"), AvcsProbe.candidates("2F04207006", short, defs, l, both = true, currents = false).map { it.id })
        // the currents: the exhausts' (byte 43 unknown); the intakes' bits are in byte 14, which says no
        assertEquals(listOf("P83", "P84", "P87", "P88"), AvcsProbe.candidates("2F04207006", short, defs, l, both = true, currents = true).map { it.id })
        // without «обе стороны» a current needs its cam listed: the exhausts' aren't
        assertTrue(AvcsProbe.candidates("2F04207006", short, defs, l, both = false, currents = true).isEmpty())
        // no AVCS at all (no P48): nothing
        assertTrue(AvcsProbe.candidates("2F04207006", short, defs, l - "P48", both = true, currents = true).isEmpty())
        // the whole caps answer: nothing unknown, nothing probed
        assertTrue(AvcsProbe.candidates("2F04207006", bitsOff, defs, listed(bitsOff), both = true, currents = true).isEmpty())
    }

    @Test fun onlyACamOrAValveValueIsKept() {
        val l = listed(bitsOff)
        val c = AvcsProbe.candidates("3C04784316", bitsOff, defs, l, both = true, currents = true)
        assertEquals(listOf("P49", "P83", "P84", "P52", "P53", "P87", "P88"), c.map { it.id })
        // left intake at 0° (0x32), right exhaust 0x00 and left exhaust 0xFF (bytes nothing fills), currents 0, 0, 0xFF, 0
        val raw = byteArrayOf(0x32, 0x00, 0xFF.toByte(), 0x00, 0x00, 0xFF.toByte(), 0x00)
        val kept = AvcsProbe.accepted(c, raw, l)
        // P87 and P88: their cams were junk; P52's cam is the listed P48, P53's the kept P49
        assertEquals(listOf("P49", "P52", "P53"), kept.map { it.id })
        assertTrue(kept.all { it.desc.startsWith(AvcsProbe.NOTE) })
        assertEquals(kept, kept.map(AvcsProbe::marked))
        // an angle past 70° (raw 0x9C = 106°) is no camshaft
        assertTrue(AvcsProbe.accepted(c.take(1), byteArrayOf(0x9C.toByte()), l).isEmpty())
        // a real exhaust pair and a valve at 480 mA
        assertEquals(listOf("P83", "P84", "P87"), AvcsProbe.accepted(listOf(c[1], c[2], c[5]), byteArrayOf(0x3C, 0x3E, 15), l).map { it.id })
    }

    @Test fun aProbedValueGoneJunkIsLetGo() {
        val j = AvcsProbe.Junk()
        val ids = setOf("P49", "P52")
        repeat(AvcsProbe.JUNK_READS - 1) { assertTrue(j.see(ids, mapOf("P49" to -50.0, "P52" to 320.0)).isEmpty()) }
        // a sane reading in between starts the count again
        assertTrue(j.see(ids, mapOf("P49" to 10.0)).isEmpty())
        repeat(AvcsProbe.JUNK_READS - 1) { assertTrue(j.see(ids, mapOf("P49" to 205.0)).isEmpty()) }
        assertEquals(setOf("P49"), j.see(ids, mapOf("P49" to 205.0, "P52" to 0.0)))
        // 0 mA is a valve at rest, 8160 mA (0xFF) a byte nothing fills
        assertFalse(AvcsProbe.junk("P52", 0.0))
        assertTrue(AvcsProbe.junk("P88", 8160.0))
        assertTrue(AvcsProbe.junk("P88", 6400.0))
    }

    @Test fun aShortedValveIsShownNotHidden() {
        // a listed current: only the 0xFF byte is taken out, a short of 4 A or 6 A shows
        assertTrue(AvcsProbe.ocvSane(1200f, probed = false))
        assertTrue(AvcsProbe.ocvSane(4000f, probed = false))
        assertTrue(AvcsProbe.ocvSane(6400f, probed = false))
        assertFalse(AvcsProbe.ocvSane(8160f, probed = false))
        assertFalse(AvcsProbe.ocvSane(-32f, probed = false))
        // a probed one up to 5 A
        assertTrue(AvcsProbe.ocvSane(4000f, probed = true))
        assertFalse(AvcsProbe.ocvSane(6400f, probed = true))
        // and a probed valve drawing 4 A for good is never let go as junk
        val j = AvcsProbe.Junk()
        repeat(AvcsProbe.JUNK_READS * 3) { assertTrue(j.see(setOf("P52"), mapOf("P52" to 4000.0)).isEmpty()) }
        // a probed read of 4 A at the probe is kept
        val p52 = defs.first { it.id == "P52" }
        assertTrue(AvcsProbe.plausible(p52, 125))
        assertFalse(AvcsProbe.plausible(p52, 0xFF))
    }

    @Test fun singleReadsStopAfterTwoSilentOnes() {
        val byId = defs.associateBy { it.id }
        val c = listOf("P49", "P83", "P84", "P52", "P53", "P87", "P88").map { byId.getValue(it) }
        // an ECU that ignores unknown addresses: two timeouts, not seven
        var asked = 0
        val none = AvcsProbe.singles(c) { asked++; null }
        assertEquals(2, asked)
        assertEquals(2, none.silent.size)
        assertTrue(none.got.isEmpty())
        // an answer in between starts the count over
        asked = 0
        val some = AvcsProbe.singles(c) { p -> asked++; if (p.id in setOf("P83", "P52", "P87")) 0x40.toByte() else null }
        assertEquals(listOf("P83", "P52", "P87"), some.got.map { it.first.id })
        assertEquals(listOf("P49", "P84", "P53", "P88"), some.silent.map { it.id })
        assertEquals(7, asked)
    }

    @Test fun aSilentLineIsNotKeptAsRefused() {
        val byId = defs.associateBy { it.id }
        val p49 = byId.getValue("P49"); val p83 = byId.getValue("P83"); val p84 = byId.getValue("P84")
        val kept = listOf(AvcsProbe.marked(p49))
        // P49 answered and kept, P83 answered junk, P84 silent while the ECU answered a known address: refused
        val o = AvcsProbe.outcome(listOf(p49, p83), kept, listOf(p84))
        assertEquals(kept[0], o["P49"])
        assertTrue("P83" in o && o["P83"] == null)
        assertTrue("P84" in o && o["P84"] == null)
        // the line silent too: P84 not kept at all, tried again by the next probe
        assertFalse("P84" in AvcsProbe.outcome(listOf(p49), kept, emptyList()))
    }

    @Test fun theProbesTimeoutsSetNoLongGap() {
        val src = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        val probe = src.substringAfter("private suspend fun probeAvcs(").substringBefore("/** [EcuParams.decode]")
        assertTrue(probe.contains("AvcsProbe.singles(cands)"))
        assertTrue(probe.contains("kl.longGap = false"))
        assertFalse("no mute ladder from the probe", probe.contains("ecuMuteOnLine") || probe.contains("recoverMute"))
        assertTrue(probe.contains("if (alive) each.silent else emptyList()"))
    }

    @Test fun theCurrentsAreCardsAndLogColumns() {
        for (id in listOf("ocvInR", "ocvInL", "ocvExR", "ocvExL")) assertNotNull(id, Metrics.of(id, emptyList()))
        assertTrue(Metrics.ocvCurrents.all { it.unit == "мА" })
        val g = kg.forester.sg.service.GuardState(ocvInR = 400f, ocvExL = 0f)
        val lost = g.afterLinkLoss()
        assertEquals(null, lost.ocvInR)
        assertEquals(null, lost.ocvExL)
    }

    @Test fun theServiceProbesAndListsWhatItFound() {
        val src = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        assertTrue(src.contains("probeAvcs(client, init, addrs.firstOrNull())"))
        assertTrue(src.contains("AvcsProbe.candidates("))
        assertTrue(src.contains("AvcsProbe.accepted("))
        assertTrue("the probed ones join the ECU's list", src.contains("withProbed(RomRaider.available("))
        val guard = File("src/main/java/kg/forester/sg/service/EngineGuard.kt").readText()
        assertTrue("logged as the AVCS sides are", guard.contains("(AVCS_ROLES.keys + OCV_ROLES.keys)"))
    }
}
