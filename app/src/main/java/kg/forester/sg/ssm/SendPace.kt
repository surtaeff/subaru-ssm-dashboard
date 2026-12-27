package kg.forester.sg.ssm

/** How the bytes of a request follow each other on the K-line (see service/StartPace). */
enum class SendPace(val key: String, val told: String) {
    /** Back to back, one stop bit: 2.08 ms a byte. */
    USUAL("u", "as usual"),
    /** Two stop bits, kept by the serial chip itself: 2.29 ms a byte. */
    TWO_STOP("s", "2 stop bits"),
    /** Byte by byte from here, [BYTE_MS] apart: about 2 ms of quiet after each. */
    SPACED("g", "a gap after each byte");

    companion object {
        /** A 100-byte start takes 0.4 s so, not 0.21. ISO 14230 lets a tester's bytes be up to 20 ms apart. */
        const val BYTE_MS = 4L
    }
}
