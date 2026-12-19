package kg.forester.sg

import kg.forester.sg.ssm.SsmTrace
import kg.forester.sg.ssm.TraceRing
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The logs of 2026-12: TX/RX/timeout lines were 58 % of the journal (91 % on MGHQMW3K), the drive's start was pushed
 * out within 1-2 h, and NUL bytes from a USB product string made the sent log a binary file.
 */
class TraceRingTest {
    @Before fun fresh() { SsmTrace.clear(); SsmTrace.polling = false }
    @After fun done() { SsmTrace.clear(); SsmTrace.polling = false }

    private fun mainPart(all: String) = all.substringBefore("\n--- ")
    private fun wirePart(all: String) = all.substringAfter("--- обмен с адаптером", "").substringBefore("\n--- ")

    @Test fun wireLinesGoApartWithAMarkInTheirPlace() {
        SsmTrace.log("=== USB 1A86:7523, KKL")
        SsmTrace.log("TX", byteArrayOf(0x80.toByte(), 0x10, 0xF0.toByte(), 0x01, 0xBF.toByte(), 0x40))
        SsmTrace.log("timeout, got 6 bytes: 80 10 F0 01 BF 40")
        SsmTrace.log("TX", byteArrayOf(0x80.toByte(), 0x10, 0xF0.toByte(), 0x01, 0xBF.toByte(), 0x40))
        SsmTrace.log("ECU init: SSM 0A1B2C ROM 2F04207406 caps 5D 3F")
        val all = SsmTrace.lines()
        val main = mainPart(all)
        assertTrue(main, main.contains("=== USB 1A86:7523"))
        assertTrue(main, main.contains("ECU init"))
        assertFalse(main, main.contains("80 10 F0"))
        assertTrue(main, main.contains("[обмен ×3]"))
        // in order: the event, the mark, the event
        assertTrue(main.indexOf("=== USB") < main.indexOf("[обмен ×3]") && main.indexOf("[обмен ×3]") < main.indexOf("ECU init"))
        val wire = wirePart(all)
        assertEquals(wire, 3, wire.lines().count { it.contains("TX 80 10 F0") || it.contains("timeout, got") })
    }

    @Test fun theWireRingKeepsItsLastLinesAndTheEventsStay() {
        SsmTrace.log("the drive's start")
        repeat(5000) { SsmTrace.log("RX 80 F0 10 0${it % 10}") ; SsmTrace.log("TX 80 10 F0 $it") }
        val all = SsmTrace.lines()
        assertTrue(mainPart(all).contains("the drive's start"))
        assertEquals(SsmTrace.KEEP_WIRE, wirePart(all).lines().count { it.contains(" TX ") || it.contains(" RX ") })
        assertTrue(wirePart(all).contains("TX 80 10 F0 4999"))
        assertTrue(mainPart(all).contains("[обмен ×10000]"))
    }

    @Test fun whilePollingTheyStayInThePollRingAsBefore() {
        SsmTrace.polling = true
        SsmTrace.log("TX 80 10 F0 05 A8 00")
        SsmTrace.polling = false
        val all = SsmTrace.lines()
        assertFalse(all.contains("обмен с адаптером"))
        assertTrue(all.substringAfter("последние запросы опроса").contains("TX 80 10 F0 05 A8 00"))
    }

    @Test fun repeatsFold() {
        SsmTrace.log("gps silent, re-subscribing")
        repeat(4) { SsmTrace.log("wifi: no ELM327 at 192.168.0.10:35000") }
        SsmTrace.log("gps silent, re-subscribing")
        val main = mainPart(SsmTrace.lines()).lines().filter { it.isNotBlank() }
        assertEquals(main.toString(), 3, main.size)
        // the first one's time, the count, the last one's time
        assertTrue(main[1], Regex("^\\d\\d:\\d\\d:\\d\\d\\.\\d{3} wifi: no ELM327 at 192.168.0.10:35000 ×4, last \\d\\d:\\d\\d:\\d\\d\\.\\d{3}$").matches(main[1]))
        assertFalse(main[2].contains("×"))
    }

    @Test fun theFoldSaysWhenTheLastOneCame() {
        val r = TraceRing(10)
        r.add("08:00:01.000 gps silent", "gps silent")
        r.add("08:04:01.000 gps silent", "gps silent")
        r.add("08:12:03.456 gps silent", "gps silent")
        val l = ArrayList<String>().also { out -> r.forEach { out += it } }
        assertEquals(listOf("08:00:01.000 gps silent ×3, last 08:12:03.456"), l)
        // a line with no time of its own (the polling tail copied in) folds as before
        val t = TraceRing(10)
        t.add("  x", "  x"); t.add("  x", "  x")
        assertEquals(listOf("  x ×2"), ArrayList<String>().also { out -> t.forEach { out += it } })
    }

    /** The review of wip/logs: two connections' exchanges with the polling between them made one «[обмен ×N]» line. */
    @Test fun aConnectionsExchangeIsItsOwnRunAfterThePolling() {
        SsmTrace.log("TX 80 10 F0 01 BF 40")
        SsmTrace.log("RX 80 F0 10 39 FF")
        SsmTrace.polling = true
        SsmTrace.log("TX 80 10 F0 05 A8 00")
        SsmTrace.polling = false
        SsmTrace.log("TX 80 10 F0 01 BF 40")
        val main = mainPart(SsmTrace.lines()).lines().filter { it.isNotBlank() }
        assertEquals(main.toString(), 2, main.size)
        assertTrue(main[0], main[0].endsWith("[обмен ×2]"))
        assertTrue(main[1], main[1].endsWith("[обмен ×1]"))
    }

    @Test fun whatTheDriverSentOnCanStaysInTheJournal() {
        SsmTrace.log("CAN TX SENT via CANable: 3B4 [8] 01 02")
        SsmTrace.log("CAN TX POWERTRAIN via —: 7E0 [8] 02 01 0C")
        SsmTrace.log("CAN TX 7E0 02 01 0C 00 00 00 00 00")
        val all = SsmTrace.lines()
        val main = mainPart(all)
        assertTrue(main, main.contains("CAN TX SENT via CANable"))
        assertTrue(main, main.contains("CAN TX POWERTRAIN via"))
        assertTrue(wirePart(all), wirePart(all).contains("CAN TX 7E0 02 01 0C"))
        assertFalse(TraceRing.wire("CAN TX NO_ADAPTER via —: 3B4"))
        assertTrue(TraceRing.wire("CAN TX FED 01 02"))
    }

    @Test fun controlCharactersAreDots() {
        SsmTrace.log("usb: 0D8C:0014 C-Media\u0000\u0001 USB Audio\u007F\u0085 tab\there")
        val all = SsmTrace.lines()
        assertTrue(all, all.contains("C-Media·· USB Audio·· tab\there"))
        assertFalse(all.any { it < ' ' && it != '\n' && it != '\t' })
        assertEquals("plain", TraceRing.clean("plain"))
    }

    @Test fun whatIsWire() {
        for (w in listOf("TX 80 10", "RX 80 F0", "RX, our echo lost 80", "K TX 68 6A", "CAN TX 7E0", "CAN RX 7E8 03", ">> ATZ", "<< OK", "timeout, got 0 bytes: ", "TX", "RX"))
            assertTrue(w, TraceRing.wire(w))
        for (e in listOf("TX stream stopped? no", "TCU init", "RXD low", "K-line: the ECU went mute", "ECU silent, polling stopped", "TPMS: 4 sensors"))
            assertEquals(e, e.startsWith("TX ") , TraceRing.wire(e))
    }
}
