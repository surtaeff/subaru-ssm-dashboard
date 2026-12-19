package kg.forester.sg

import kg.forester.sg.ui.Badge
import kg.forester.sg.ui.badgesOf
import org.junit.Assert.assertEquals
import org.junit.Test

/** The marks in the line under a preset's picture: one of what it is, and «Подогнан» where cards were changed for the car. */
class PresetBadgeTest {
    private fun of(on: Boolean = false, parked: Boolean = false, picture: Boolean = false, new: Boolean = false, adapted: Boolean = false, misfit: Boolean = false) =
        badgesOf(on, parked, picture, new, adapted, misfit)

    @Test fun oneOfWhatItIsTheFirstThatHolds() {
        assertEquals(listOf(Badge.ON), of(on = true, parked = true, picture = true, new = true))
        assertEquals(listOf(Badge.PARKED), of(parked = true, picture = true, new = true))
        assertEquals(listOf(Badge.PICTURE), of(picture = true, new = true))
        assertEquals(listOf(Badge.NEW), of(new = true))
        assertEquals(emptyList<Badge>(), of())
    }

    @Test fun fittedToTheCarBesideIt() {
        assertEquals(listOf(Badge.NEW, Badge.ADAPTED), of(new = true, adapted = true))
        assertEquals(listOf(Badge.ADAPTED), of(adapted = true))
        // a preset not for this car says why in its line instead
        assertEquals(listOf(Badge.NEW), of(new = true, adapted = true, misfit = true))
    }
}
