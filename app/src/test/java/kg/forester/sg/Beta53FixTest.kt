package kg.forester.sg

import kg.forester.sg.addons.AddonController
import kg.forester.sg.addons.AddonOps
import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.service.NoAnswerText
import kg.forester.sg.ssm.Elm327
import kg.forester.sg.ssm.ElmKLineTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** From two journals of 2026-12-31: the add-ons' switches took each other back, and an ELM327 clone that can't do SSM. */
class Beta53FixTest {
    private val reg = AddonCatalog.registry
    private val all = reg.ids.toSet()

    @Test fun switchesWorkedOutFromAnOldSetDoNotTakeEachOtherBack() {
        val c = AddonController(reg)
        val opened = c.on
        assertEquals(all, opened)
        c.apply(AddonOps.set(reg, opened, "tpms", false), "off tpms")
        c.apply(AddonOps.set(reg, opened, "lpg", false), "off lpg")
        assertEquals(all - "tpms" - "lpg", c.on)
        c.undo()
        assertEquals("back by one switch", all - "tpms", c.on)
    }

    @Test fun aSwitchIsWorkedOutFromWhatIsOnNow() {
        val c = AddonController(reg)
        c.set("tpms", false)
        assertTrue(c.change("tpms", false).empty)
        assertEquals(setOf("tpms"), c.change("tpms", true).turnedOn)
        c.set("tpms", true)
        assertEquals(all, c.on)
    }

    /** The behaviour itself needs the screen drawn; here only that the reference which caused it does not come back. */
    @Test fun noReferenceToALocalFunctionThatCatchesValues() {
        val ui = File("src/main/java/kg/forester/sg/ui")
        val addons = File(ui, "AddonsScreen.kt").readText()
        assertFalse("::switch)" in addons)
        assertFalse("(reg, on," in addons.substring(addons.indexOf("fun AddonsScreen()"), addons.indexOf("private fun snapshotWhy(")))
        val media = File(ui, "MediaScreen.kt").readText()
        assertFalse("= ::next" in media || "= ::prev" in media)
    }

    private class FakeElm(val answer: (String) -> String) {
        val sent = ArrayList<String>()
        private val out = ArrayDeque<Int>()
        private val line = StringBuilder()
        val input = object : InputStream() {
            override fun read(): Int = out.removeFirstOrNull() ?: -1
            override fun available() = out.size
        }
        val output = object : OutputStream() {
            override fun write(b: Int) {
                if (b == '\r'.code) {
                    val cmd = line.toString(); line.clear(); sent += cmd
                    answer(cmd).forEach { out.addLast(it.code) }
                } else line.append(b.toChar())
            }
        }
        val elm = Elm327(input, output, Closeable { })
    }

    private val init = byteArrayOf(0xBF.toByte())

    @Test fun aCloneThatWakesTheBusInSpiteOfAtbiIsKnown() {
        // as in the journal: the request's answer is cut off in the clone's own greeting, the next one is refused
        val f = FakeElm { if (it == "01BF") "BUS INIT: . . ." else "OK\r>" }
        val t = ElmKLineTransport(f.elm).also { it.open() }
        assertFalse(f.elm.ignoresBypass)
        assertNull(t.exchange(0x10, init))
        assertTrue(f.elm.ignoresBypass)
        assertTrue("ATBI" in f.sent)
        val g = FakeElm { if (it == "01BF") "BUS INIT: ...ERROR\r>" else "OK\r>" }
        assertNull(ElmKLineTransport(g.elm).also { it.open() }.exchange(0x10, init))
        assertTrue("told with the prompt too", g.elm.ignoresBypass)
    }

    @Test fun aSilentEcuIsNotTheAdaptersFault() {
        for (a in listOf("NO DATA", "UNABLE TO CONNECT", "80F01002FF0081")) {
            val f = FakeElm { if (it == "01BF") "$a\r>" else "OK\r>" }
            ElmKLineTransport(f.elm).also { it.open() }.exchange(0x10, init)
            assertFalse(a, f.elm.ignoresBypass)
        }
    }

    @Test fun theDriverIsToldWhichAdapterHelps() {
        val bare = NoAnswerText.of("ELM327", null, obdFailed = false, obdBare = true, noSsm = true)
        assertTrue(bare, bare.startsWith("Блок отвечает, но показаний") && "кабель KKL или OpenPort 2.0" in bare && "Отправьте журнал" !in bare)
        val silent = NoAnswerText.of("ELM327", null, obdFailed = true, noSsm = true)
        assertTrue(silent, "Зажигание включено?" in silent && silent.endsWith("нужен кабель KKL или OpenPort 2.0"))
        assertTrue("an adapter that did nothing wrong", "Отправьте журнал" in NoAnswerText.of("ELM327", null, false, obdBare = true))
    }

    @Test fun theAdviceIsTranslatedWhole() {
        kg.forester.sg.data.I18n.install(File("src/main/assets/i18n/en.tsv").readLines())
        kg.forester.sg.data.I18n.english = true
        try {
            for (t in listOf(
                NoAnswerText.of("ELM327", null, false, obdBare = true, noSsm = true), NoAnswerText.of("ELM327", null, true, noSsm = true),
                NoAnswerText.of("ELM327", null, false, noSsm = true),
            )) {
                val en = kg.forester.sg.data.tr(t)
                assertFalse(en, en.any { it in 'а'..'я' || it in 'А'..'Я' })
                assertTrue(en, "KKL cable or an OpenPort 2.0" in en)
            }
        } finally {
            kg.forester.sg.data.I18n.english = false
            kg.forester.sg.data.I18n.install(emptyList())
        }
    }
}
