package kg.forester.sg

import com.hoho.android.usbserial.driver.UsbSerialPort
import kg.forester.sg.ecuflash.EcuFamily
import kg.forester.sg.ecuflash.EcuFlasher
import kg.forester.sg.ecuflash.FlashKeeper
import kg.forester.sg.ecuflash.FlashTrouble
import kg.forester.sg.ecuflash.FlashWay
import kg.forester.sg.ecuflash.Kernel
import kg.forester.sg.ecuflash.Op2CanWay
import kg.forester.sg.ecuflash.Op2KWay
import kg.forester.sg.ssm.OpenPort2
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** The ECU behind an OpenPort 2.0 made up after its text commands: what the app says to it, and a reply of its own that gets lost. */
class EcuFlashOpenPortTest {
    private class Tactrix(val f: EcuFamily) {
        val clock = SimClock()
        val rom = simRom(f)
        val ecu = SimEcu(f, rom)
        val k = SimKLine(ecu, clock, echo = false)
        val c = SimCan(ecu, clock)
        val said = ArrayList<String>()
        /** Transmissions whose reply does not come back, by their number, counted from [from]. */
        var lost: (Int) -> Boolean = { false }
        var sent = 0
        var unplugged = false
        lateinit var op2: OpenPort2
        val port = java.lang.reflect.Proxy.newProxyInstance(UsbSerialPort::class.java.classLoader, arrayOf(UsbSerialPort::class.java)) { _, m, a ->
            if (m.name != "write") throw UnsupportedOperationException(m.name)
            if (unplugged) throw IOException("gone")
            took(a[0] as ByteArray); null
        } as UsbSerialPort
        val way: FlashWay

        init { op2 = OpenPort2(port); way = if (f.can) Op2CanWay(op2) else Op2KWay(op2) }

        private fun record(proto: Int, body: ByteArray) = op2.feed(byteArrayOf('a'.code.toByte(), 'r'.code.toByte(), ('0' + proto).code.toByte(), body.size.toByte()) + body)

        private fun took(b: ByteArray) {
            val end = b.indexOf('\n'.code.toByte())
            val w = String(b, 0, end - 1).split(' ')
            val data = b.copyOfRange(end + 1, b.size)
            said += w.dropLast(1).joinToString(" ")
            val seq = w.last()
            var reply = true
            when (w[0]) {
                "ats3" -> if (w[1] == "1") k.baud(w[2].toInt())
                "ato3" -> k.baud(w[2].toInt())
                "att3" -> { assertEquals(w[1].toInt(), data.size); k.write(data); reply = !lost(sent++) }
                "att5" -> {
                    assertEquals(12, w[1].toInt()); assertArrayEquals(byteArrayOf(0, 0, 7, 0xE0.toByte()), data.copyOf(4))
                    c.send(data.copyOfRange(4, 12)); reply = !lost(sent++)
                }
            }
            if (reply) op2.feed("aro $seq\r\n".toByteArray())
            if (w[0] == "att3") {
                val got = generateSequence { k.read(3000).takeIf { it >= 0 } }.map { it.toByte() }.toList().toByteArray()
                for (i in got.indices step 60) record(3, byteArrayOf(0) + got.copyOfRange(i, minOf(i + 60, got.size)))
            }
            if (w[0] == "att5") while (true) {
                val x = c.receive(3000) ?: break
                // another unit's frame comes along: it is not for us
                record(5, byteArrayOf(0, 1, 2, 3, 4, 0, 0, 7, 0xE9.toByte()) + ByteArray(8) { 0x55 })
                record(5, byteArrayOf(0, 1, 2, 3, 4, 0, 0, 7, 0xE8.toByte()) + x)
            }
        }
    }

    /** From the first question to a block written, all through the adapter's own commands. */
    @Test fun theTactrixCarriesItAll() {
        for (f in EcuFamily.entries) {
            val t = Tactrix(f)
            val link = t.way.open()
            assertEquals(f.name, "3F12594006", link.identify().id)
            assertEquals(f.kernelName, link.start(f, kernelOf(f)))
            val fl = EcuFlasher(f, Kernel(link)); fl.prepare()
            assertEquals(EcuFlasher.sums(f, t.rom), fl.sums())
            val to = t.rom.copyOf().also { it[0x8010] = 7 }
            fl.write(to, f.blocks.filter { it.start == 0x8000 }.ifEmpty { listOf(f.blocks[8]) }) {}
            assertArrayEquals(f.name, to, t.rom)
            assertTrue(t.said.toString(), if (f.can) "ato5 0 500000 0" in t.said else "ats3 1 62500" in t.said && "ats3 1 15625" in t.said && "ats3 1 4800" in t.said)
        }
    }

    /** The adapter's reply to a transmission is lost, not the transmission: the write goes on. */
    @Test fun aLostReplyOfTheAdapterEndsNothing() {
        for (f in listOf(EcuFamily.STI04, EcuFamily.CAN)) {
            val t = Tactrix(f)
            val link = t.way.open()
            link.start(f, kernelOf(f))
            val fl = EcuFlasher(f, Kernel(link)); fl.prepare()
            val to = t.rom.copyOf().also { it[0x8010] = 7 }
            val from = t.sent
            t.lost = { it - from in setOf(12, 40) }
            fl.write(to, f.blocks.filter { it.start == 0x8000 }) {}
            assertArrayEquals(f.name, to, t.rom)
            assertTrue(t.sent - from > 40)
        }
    }

    /** A cable pulled out is no lost reply: that is told at once. */
    @Test fun aPulledCableIsNotASilentEcu() {
        for (f in listOf(EcuFamily.STI04, EcuFamily.CAN)) {
            val t = Tactrix(f)
            val link = t.way.open()
            t.unplugged = true
            val e = runCatching { link.identify() }.exceptionOrNull()
            assertTrue("$e", e is IOException && e !is FlashTrouble)
        }
    }

    @Test fun nobodyThereIsNotATrouble() {
        val t = Tactrix(EcuFamily.CAN); t.ecu.dead = true
        assertNull(t.way.open().kernel())
    }

    /** Android ends the app when a service is stopped before it has shown itself: a job over at once must not do that. */
    @Test fun theServiceIsNotStoppedBeforeItIsUp() {
        val k = FlashKeeper()
        k.begin(); assertFalse("not up yet", k.over()); assertTrue("so it ends itself", k.shown()); k.gone()
        k.begin(); assertFalse(k.shown()); assertTrue(k.over()); k.gone()
        // the next job begins before the last one's service is up
        k.begin(); assertFalse(k.over()); k.begin(); assertFalse(k.shown()); assertTrue(k.over())
    }

    /** Whoever else talks to the ECU, opens USB devices or flashes a board steps aside while its ROM is worked with. */
    @Test fun everybodyElseStepsAside() {
        fun src(p: String) = File("src/main/java/kg/forester/sg/$p").readText()
        val s = src("service/EcuService.kt")
        assertTrue(s.contains("private fun letGo(): Boolean = callPause() || kg.forester.sg.ecuflash.EcuFlash.busy"))
        for (loop in Regex("while \\(scope\\.isActive[^\n]*ecuLease\\?\\.permitted != false[^\n]*").findAll(s)) {
            val next = s.substring(loop.range.last, minOf(s.length, loop.range.last + 260))
            assertTrue(loop.value, "EcuFlash.busy" in loop.value || "letGo()" in loop.value || "if (letGo()) return" in next)
        }
        assertTrue(src("service/SensorBoxLink.kt").contains("if (paused || kg.forester.sg.ecuflash.EcuFlash.busy)"))
        for (f in listOf("flash/FirmwareFlasher.kt", "flash/EspFlasher.kt")) {
            val start = src(f).substringAfter("fun start(").substringBefore("scope.launch")
            assertTrue(f, start.indexOf("EcuFlash.busy") in 0 until start.indexOf("FlashState.Working(0f"))
        }
        // and the ECU's own stream is stopped before the cable is taken
        val take = src("ecuflash/EcuFlash.kt").substringAfter("private fun takeOver(").substringBefore("private fun free(")
        assertTrue(take.indexOf("holdStream(true)") in 0 until take.indexOf("stopStream()") && take.indexOf("stopStream()") < take.indexOf("claim("))
        assertTrue(take.contains("EcuLink.client == null"))
    }
}
