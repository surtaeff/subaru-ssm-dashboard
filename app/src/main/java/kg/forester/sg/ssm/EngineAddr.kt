package kg.forester.sg.ssm

/**
 * Where on the K-line the engine unit is asked for. Nearly every Subaru's is at 0x10; FreeSSM (SSMprotocol2::setupCUdata)
 * asks 01 and then 02 when 10 stays silent, and a Hitachi unit on a bench, silent to the SSM init at 10, answered
 * KWP2000 from address 01.
 */
object EngineAddr {
    val ALL = listOf(SsmClient.ECU, 0x01, 0x02)

    /**
     * The addresses to try after the init at [at] went unanswered in silent round [round] (from 0): in the first and every
     * third, each costs 0.6 s. None on a line that carries nothing ([echo] false: the ignition off, no car), and none for
     * [otherMake]. The last ECU [known] to answer at 0x10: its silence is mostly the ignition, so its own address has the
     * first round alone. But it may be another car on the same phone: with a unit from the bench remembered, beta38
     * never asked the next one there anywhere else (166 inits at 10, a log of 2026-12-30).
     */
    fun others(at: Int, known: Boolean, echo: Boolean, round: Int, otherMake: Boolean = false): List<Int> = when {
        !echo || (otherMake && at == SsmClient.ECU) -> emptyList()
        known && at == SsmClient.ECU -> if (round % 4 == 1) ALL - at else emptyList()
        else -> if (round % 3 == 0) ALL - at else emptyList()
    }
}
