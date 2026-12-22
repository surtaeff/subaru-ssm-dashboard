package kg.forester.sg.service

import kg.forester.sg.ssm.ElmTimeout
import java.io.IOException
import java.io.InterruptedIOException

/** How the serial port profile socket to a paired adapter is made. */
enum class BtSocketKind(val title: String) {
    /** createRfcommSocketToServiceRecord: the SPP UUID looked up over SDP, an encrypted link. */
    SECURE("secure"),
    /** createInsecureRfcommSocketToServiceRecord: the same lookup, no encryption (many clones want it). */
    INSECURE("insecure"),
    /** The hidden createRfcommSocket(1): RFCOMM channel 1 with no SDP lookup, for clones and head unit stacks whose lookup fails. */
    CHANNEL1("channel 1");

    companion object {
        fun of(name: String?): BtSocketKind? = entries.firstOrNull { it.name == name }
    }
}

/** Why an ELM327's open() failed on a link that had just connected. */
enum class ElmOpenFailure {
    /** The link itself went (broken pipe, socket closed, end of stream): another kind of socket may hold. */
    LINK_DROP,
    /** The link is up but no ELM327 answered on it (no prompt, garbage): perhaps a Multitronics box. */
    NOT_ELM,
}

/**
 * The order in which the kinds of Bluetooth socket are tried for an adapter, and the kind that worked for each one,
 * by address (it goes first next time). Kept for the service's life and, through [encode], in the settings.
 */
class BtLinkPlan {
    private val worked = HashMap<String, BtSocketKind>()

    @Synchronized fun preferred(addr: String): BtSocketKind? = worked[key(addr)]

    /** [kind] carried an answer from the adapter at [addr]; true if that is news (worth saving). */
    @Synchronized fun worked(addr: String, kind: BtSocketKind): Boolean = worked.put(key(addr), kind) != kind

    fun order(addr: String): List<BtSocketKind> = order(preferred(addr))

    @Synchronized fun encode(): String = worked.entries.sortedBy { it.key }.joinToString(";") { "${it.key}=${it.value.name}" }

    @Synchronized fun load(saved: String) {
        worked.clear()
        for (part in saved.split(';')) {
            val addr = part.substringBefore('=', "").trim()
            val kind = BtSocketKind.of(part.substringAfter('=', "").trim()) ?: continue
            if (addr.isNotEmpty()) worked[key(addr)] = kind
        }
    }

    companion object {
        val DEFAULT = listOf(BtSocketKind.SECURE, BtSocketKind.INSECURE, BtSocketKind.CHANNEL1)

        /** Before another kind is tried on a link that dropped: the stack lets go of the old one. */
        const val RETRY_PAUSE_MS = 500L

        /** From the link coming up to the first byte: some clones lose what is sent at once. */
        const val SETTLE_MS = 400L

        /** [preferred] first, then the others in the [DEFAULT] order. */
        fun order(preferred: BtSocketKind?): List<BtSocketKind> =
            if (preferred == null) DEFAULT else listOf(preferred) + DEFAULT.filter { it != preferred }

        /** What is left of [order] to try once [dropped] connected and the link went (the kinds before it did not connect). */
        fun after(order: List<BtSocketKind>, dropped: BtSocketKind): List<BtSocketKind> {
            val i = order.indexOf(dropped)
            return if (i < 0) order else order.drop(i + 1)
        }

        /**
         * An ELM327 open() failure: no answer in time ([ElmTimeout], or any other timeout) is a live link that does not
         * speak ELM; any other I/O error (Broken pipe, socket closed, read returned -1 «связь потеряна») is the link going.
         * Anything that is not I/O at all keeps the old reading, not an ELM327.
         */
        fun classify(e: Throwable): ElmOpenFailure {
            var c: Throwable? = e
            var depth = 0
            while (c != null && depth++ < 8) {
                when (c) {
                    is ElmTimeout, is InterruptedIOException -> return ElmOpenFailure.NOT_ELM
                    is IOException -> return ElmOpenFailure.LINK_DROP
                }
                c = c.cause.takeIf { it !== c }
            }
            return ElmOpenFailure.NOT_ELM
        }

        private fun key(addr: String) = addr.trim().uppercase()
    }
}
