package kg.forester.sg

import kg.forester.sg.service.FuelInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fuel forms: commas, ranges, and nothing saved quietly wrong («не могу коэффициент расхода поправить»). */
class FuelInputTest {
    private fun fuel(tank: String = "60", price: String = "82", k: String = "1,000", kShown: String = "1,000", cc: String = "", dead: String = "", left: String = "") =
        FuelInput.fuelForm(tank, price, k, kShown, cc, dead, left)

    @Test fun numbersWithACommaOrAPoint() {
        assertEquals(1.6, FuelInput.number("1,6")!!, 0.0)
        assertEquals(1.6, FuelInput.number(" 1.6 ")!!, 0.0)
        assertNull(FuelInput.number(""))
        assertNull(FuelInput.number("1,6,1"))
        assertNull(FuelInput.number("NaN"))
    }

    @Test fun aCoefficientOutsideTheOldRangeIsSaved() {
        val f = fuel(k = "1,6")
        assertTrue(f.errors.toString(), f.errors.isEmpty())
        assertEquals(1.6, f.k!!, 0.0)
        assertEquals(0.55, fuel(k = "0.55").k!!, 1e-9)
    }

    @Test fun aCoefficientOutsideTheRangeIsAnErrorNotASilentDrop() {
        val f = fuel(k = "4")
        assertEquals(1, f.errors.size)
        assertTrue(f.errors[0], f.errors[0].startsWith("Коэффициент расхода: от 0,3 до 3,0"))
        assertNull(f.k)
        assertTrue(fuel(k = "abc").errors[0].contains("не число"))
        assertTrue(fuel(k = "").errors[0].contains("впишите число"))
    }

    @Test fun anUntouchedCoefficientIsNotWrittenBack() {
        // a full refill may have calibrated it while the form was open
        assertNull(fuel(k = "1,000", kShown = "1,000").k)
        assertNull(fuel(k = " 1,000", kShown = "1,000").k)
    }

    @Test fun theOtherFieldsSayWhatIsWrong() {
        assertTrue(fuel(cc = "50").errors.single().startsWith("Форсунки"))
        assertEquals(0, fuel(cc = "").injectorCc)
        assertEquals(550, fuel(cc = "550").injectorCc)
        assertTrue(fuel(dead = "5").errors.single().startsWith("Время открытия"))
        assertEquals(0.9f, fuel(dead = "0,9").deadMs, 1e-6f)
        assertTrue(fuel(tank = "сто").errors.single().startsWith("Объём бака"))
        assertNull(fuel(tank = "").tankL)
        // more in the tank than the tank holds
        assertTrue(fuel(left = "70").errors.single().startsWith("Сейчас в баке"))
        assertEquals(35.5, fuel(left = "35,5").leftL!!, 0.0)
        assertTrue(fuel(price = "-5").errors.single().startsWith("Цена топлива"))
    }

    @Test fun theGasForm() {
        fun lpg(c: String = "35", d: String = "60", r: String = "1600", tank: String = "60", fill: String = "80", k: String = "1,200", kShown: String = "1,200", price: String = "", left: String = "") =
            FuelInput.lpgForm(c, d, r, tank, fill, k, kShown, price, left, methane = false)
        val ok = lpg(price = "35,5", left = "40")
        assertTrue(ok.errors.toString(), ok.errors.isEmpty())
        assertEquals(35, ok.switchC)
        assertEquals(1600, ok.minRpm)
        assertNull(ok.k)
        assertEquals(35.5, ok.price!!, 0.0)
        assertEquals(40.0, ok.left!!, 0.0)
        // 60 l at 80 %: 48 l at most
        assertTrue(lpg(left = "50").errors.single().startsWith("Сейчас в баллоне"))
        assertTrue(lpg(k = "3").errors.single().startsWith("Коэффициент газа"))
        assertEquals(1.15, lpg(k = "1,15").k!!, 1e-9)
        assertTrue(lpg(c = "").errors.single().startsWith("Температура переключения"))
        assertTrue(lpg(fill = "30").errors.single().startsWith("Заправка до"))
        assertEquals(0, lpg(r = "0").minRpm)
    }
}
