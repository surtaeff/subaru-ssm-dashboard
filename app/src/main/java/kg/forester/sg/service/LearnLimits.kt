package kg.forester.sg.service

/**
 * Where a ROM's A/F learning stops on the rich side, %. Most go to about −15; A41009 (Legacy and Outback BP) stops at
 * −11.72: the lowest value in 422 samples of four such cars, never one below. Warm and standing these four take away
 * 9–18 % in all, on the move 7–10 %, and drive well, so a lone standstill says nothing about them.
 */
object LearnLimits {
    private val RICH_FLOOR = mapOf("2F04207406" to -11.72f, "2F04207006" to -11.72f)

    /** The learning's own floor on [rom], null where none is known. */
    fun richFloor(rom: String?): Float? = rom?.let { RICH_FLOOR[it.uppercase()] }
}
