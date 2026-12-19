package kg.forester.sg

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** wip/uxfix: the small ones, checked in the code. */
class UxSmallTest {
    private val ui = File("src/main/java/kg/forester/sg/ui")
    private fun src(f: String) = File(ui, f).readText()

    /** #7: the button to the 3D car's look shows only while the 3D car is on, as the section it leads to. */
    @Test fun lookButtonFollowsThe3dAddon() {
        val car = src("CarSetup.kt")
        val chip = car.indexOf("Chip(\"3D-модель, цвет и номер: Внешний вид\"")
        val guard = car.lastIndexOf("if (kg.forester.sg.addons.Addons.state.collectAsState().value.on.contains(kg.forester.sg.addons.AddonCatalog.CAR3D))", chip)
        assertTrue(chip > 0 && guard > 0 && chip - guard < 200)
        val look = src("LogSettingsScreens.kt")
        val section = look.indexOf("SettingsSection(\"Машина на экране\")")
        assertTrue(look.lastIndexOf("AddonCatalog.CAR3D", section) in section - 200..section)
    }

    /**
     * #8: one name each. The add-on and the switch are «Голосовой помощник» (no «ассистент» of ours in the UI; «другой
     * ассистент» in Voice.kt is another app's). The CSV of the parameters is «лог», the adapter's is «журнал обмена».
     */
    @Test fun oneNameEach() {
        val main = File("src/main/java/kg/forester/sg")
        val skip = setOf("Commands.kt", "CommandsEn.kt", "SpeechText.kt")
        val lit = Regex("\"[^\"\\n]*ассистент[^\"\\n]*\"", RegexOption.IGNORE_CASE)
        val bad = main.walkTopDown().filter { it.extension == "kt" && it.name !in skip }.flatMap { f ->
            f.readLines().filter { !it.trimStart().startsWith("//") && !it.trimStart().startsWith("*") }
                .flatMap { l -> lit.findAll(l).map { "${f.name}: ${it.value}" } }
        }.filter { "другой ассистент" !in it }.toList()
        assertTrue(bad.toString(), bad.isEmpty())
        assertTrue(src("VoiceUi.kt").contains("SettingTitle(\"Голосовой помощник\")"))
        assertTrue(kg.forester.sg.addons.AddonCatalog.list.first { it.id == kg.forester.sg.addons.AddonCatalog.VOICE_ASSISTANT }.title == "Голосовой помощник")
        assertTrue(src("InfoTexts.kt").contains("what = \"Подробный лог всех параметров"))
    }

    /** #11: the SSM1 wiring text is an info box (icon, tinted card), not a settings title with a hint. */
    @Test fun ssm1IsInfoNotASetting() {
        val car = src("CarSetup.kt")
        assertTrue(!car.contains("SettingTitle(\"Subaru до 1999 года (SSM1)\")"))
        val i = car.indexOf("\"Справка: Subaru до 1999 года (SSM1)\"")
        assertTrue(i > 0)
        val box = car.substring(car.lastIndexOf("Row(", i), i)
        assertTrue(box.contains("C.Violet.copy(alpha = 0.10f)") && box.contains("Icon(Lucide.Info"))
    }

    /** #17: the compact screen's «ATF» only with an automatic on a Subaru. */
    @Test fun compactAtfOnlyWithAnAutomaticSubaru() {
        assertTrue(kg.forester.sg.ui.compactShowsAtf("at", false))
        assertTrue(!kg.forester.sg.ui.compactShowsAtf("mt", false))
        assertTrue(!kg.forester.sg.ui.compactShowsAtf("at", true))
        assertTrue(src("CompactScreen.kt").contains("Warn.of(\"atf\").hits(tcu.value?.atfC?.toFloat()) }).takeIf { atf },"))
    }

    /** #18: «АКПП» leads to the adaptations' reset, which stays on «Ошибки» → «АКПП». */
    @Test fun gearboxScreenLeadsToTheAdaptationsReset() {
        val r = kg.forester.sg.ui.DtcRequest
        assertTrue(r.offered(obd = false, other = false, ssm1 = false, gearbox = "at"))
        assertTrue(!r.offered(obd = true, other = false, ssm1 = false, gearbox = "at"))
        assertTrue(!r.offered(obd = false, other = true, ssm1 = false, gearbox = "at"))
        assertTrue(!r.offered(obd = false, other = false, ssm1 = true, gearbox = "at"))
        assertTrue(!r.offered(obd = false, other = false, ssm1 = false, gearbox = "mt"))
        // asked once, taken once
        assertTrue(!r.take())
        val f = r.javaClass.getDeclaredField("tcu").apply { isAccessible = true }
        f.setBoolean(r, true)
        assertTrue(r.take())
        assertTrue(!r.take())
        val gearbox = src("TransmissionScreen.kt")
        assertTrue(gearbox.contains("if (resetOffered) SelectorHeader(info) else CardHeader(Lucide.Cog, \"Селектор\", C.Violet, info)"))
        assertTrue(gearbox.contains(".clickable { DtcRequest.openTcu() }"))
        assertTrue(gearbox.contains("FitText(TCU_RESET_LINK,"))
        val dtc = src("DtcScreen.kt")
        assertTrue(dtc.contains("var unitTcu by remember { mutableStateOf(DtcRequest.take()) }"))
        assertTrue("the reset stays on «Ошибки»", dtc.contains("TcuResetSection()"))
    }
}
