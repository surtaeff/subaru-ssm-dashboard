package kg.forester.sg.data

/**
 * Trouble code bits that a certain ROM sets on cars with nothing wrong. Such a code lights no icon, raises no warning and
 * gets no line in the journal ([CodeLog]); on «Ошибки» it is shown and marked, never dropped: the unit does say it.
 *
 * A line gets here only with evidence from more than one car, and says what the evidence is.
 *
 * - 2F04207406 (A41009, Legacy/Outback BP), «current» byte 0x91 bit 0 = P0117, coolant sensor circuit low. In the logs of
 *   2026-12 it is set on 3 of the 3 cars with this ROM, in 37 of their 49 reads, while the same logs show the coolant
 *   warming up and moving as usual, 46–88 °C: a sensor shorted to ground reads far hotter than any engine gets. It is 0
 *   right after a start and comes up some minutes later. Why this ROM sets it is not known.
 */
object FalseCodes {
    private data class Bit(val rom: String, val gearbox: Boolean, val addr: Int, val bit: Int)

    private val KNOWN = setOf(Bit("2F04207406", gearbox = false, addr = 0x91, bit = 0))

    /** Whether the «current» [bit] of status byte [addr] means nothing on [rom]; [gearbox]: the transmission's unit is asked. */
    fun known(rom: String?, gearbox: Boolean, addr: Int, bit: Int): Boolean =
        rom != null && Bit(rom.uppercase(), gearbox, addr, bit) in KNOWN
}
