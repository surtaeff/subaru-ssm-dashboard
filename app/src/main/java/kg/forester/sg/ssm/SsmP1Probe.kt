package kg.forester.sg.ssm

/**
 * A one-shot SSM1 check on a USB serial cable whose car stays silent to SSM2: switch to 1953 baud 8E1, ask the ROM id
 * the way the old Select Monitor does, hand the cable back. An SSM1 unit talks on the vendor pins 12 and 13 of the OBD
 * socket (5 V UART, separate lines: no echo of our own bytes), so a cable wired for it is silent to SSM2 and hears
 * no echo either.
 *
 * The SSM2 transport stays open: its reader is lent for the probe (a second reader on the port fails, see
 * [SsmP1Client]) and the transport sets its own speed and line levels again afterwards. Up to about 3.5 s when nothing
 * answers, and every step's bytes go to the log.
 */
object SsmP1Probe {

    /** When a silent SSM2 round on a plain cable ends with a probe (see [run]). */
    object Policy {
        /** The rounds between probes on a line that echoes our requests (a live K-line: an SSM1 unit is not on it). */
        const val ECHO_EVERY = 5

        /** Probes that may come one a round on a line without echo; after them only every [ECHO_EVERY]th round. */
        const val FIRST_PROBES = 3

        /**
         * [silentRounds] SSM2 rounds without an answer so far, [roundEcho] whether this one heard our requests back,
         * [ecuSpoke] an SSM2 unit has answered on this cable this session (then it is no SSM1 car), [listenOnly] the
         * line is another device's (nothing is sent at all), [probes] the probes of this session so far (none answered).
         *
         * No echo is what the SSM1 cable gives (TX and RX on pins 12 and 13), so then a round each for the first
         * [FIRST_PROBES]: the probe takes the 3 s pause of the round. It holds the ECU link for up to 3.5 s, and an
         * ordinary car with the ignition off gives no echo either, so after those every [ECHO_EVERY]th round only.
         * With an echo now and then only.
         */
        fun due(silentRounds: Int, roundEcho: Boolean, ecuSpoke: Boolean, listenOnly: Boolean, probes: Int): Boolean = when {
            listenOnly || ecuSpoke || silentRounds < 1 -> false
            !roundEcho -> probes < FIRST_PROBES || silentRounds % ECHO_EVERY == 0
            else -> silentRounds == 2 || silentRounds % ECHO_EVERY == 0
        }
    }

    /**
     * The ROM id in hex ("A30113"), or "" when nothing answered SSM1 either. Never throws. [n]: the probe's number in
     * this session, which also picks the DTR/RTS levels (a cable with a chip inside may need others, as on SSM2).
     */
    fun run(kkl: KklTransport, n: Int): String {
        val (dtr, rts) = kkl.lines(n - 1)
        SsmTrace.log("SSM1 probe $n: 1953 baud 8E1, DTR ${if (dtr) 1 else 0} RTS ${if (rts) 1 else 0}")
        return run(SsmP1Client(kkl.port, kkl), dtr, rts)
    }

    internal fun run(client: SsmP1Client, dtr: Boolean = true, rts: Boolean = true): String = runCatching {
        try {
            client.open(dtr, rts)
            val id = client.getId(verbose = true)?.toHex().orEmpty()
            SsmTrace.log(if (id.isEmpty()) "SSM1 probe: no answer" else "SSM1 probe: ROM $id")
            id
        } finally {
            runCatching { client.stop() }
            runCatching { client.close() }.onFailure { SsmTrace.log("SSM1 probe, the cable back to SSM2: $it") }
        }
    }.onFailure { SsmTrace.log("SSM1 probe: $it") }.getOrDefault("")
}
