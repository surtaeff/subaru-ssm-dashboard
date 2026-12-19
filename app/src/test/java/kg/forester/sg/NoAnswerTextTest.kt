package kg.forester.sg

import kg.forester.sg.service.NoAnswerText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 3LGVHJL9, JZZMNWPT, SNRKMNGA never connected, and each was told the same «Зажигание включено?». */
class NoAnswerTextTest {
    @Test fun noEchoIsTheCable() {
        val t = NoAnswerText.of("FTDI KKL", echo = false, obdFailed = false)
        assertTrue(t, t.startsWith("Кабель не слышит сам себя (FTDI KKL)"))
        assertTrue(t.contains("контакт 16"))
        // not the ignition: the OBD-II try changes nothing about a cable that hears nothing
        assertEquals(t, NoAnswerText.of("FTDI KKL", echo = false, obdFailed = true))
    }

    @Test fun theEchoAndSilenceIsTheEcu() {
        val t = NoAnswerText.of("CH340", echo = true, obdFailed = false)
        assertTrue(t, t.startsWith("K-линия в порядке, но ЭБУ молчит (CH340)"))
        assertTrue(t.contains("Зажигание включено?"))
        assertTrue("a CAN-only Subaru is pointed to its adapter", t.contains("CAN или ELM327"))
        val obd = NoAnswerText.of("CH340", echo = true, obdFailed = true)
        assertTrue(obd, obd.contains("ни по SSM (Subaru), ни по стандартному OBD-II (CH340)"))
    }

    @Test fun noEchoToGoByKeepsTheOldTexts() {
        assertEquals("ЭБУ не отвечает (ELM327). Зажигание включено?", NoAnswerText.of("ELM327", null, false))
        assertEquals("ЭБУ не отвечает ни по SSM (Subaru), ни по стандартному OBD-II (ELM327). Зажигание включено?",
            NoAnswerText.of("ELM327", null, true))
    }

    @Test fun threeDifferentAnswers() {
        val texts = listOf(NoAnswerText.of("x", false, false), NoAnswerText.of("x", true, false), NoAnswerText.of("x", null, false))
        assertEquals(3, texts.toSet().size)
        assertNotEquals(texts[0], texts[1])
    }
}
