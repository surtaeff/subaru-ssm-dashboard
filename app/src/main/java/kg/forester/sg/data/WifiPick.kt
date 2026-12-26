package kg.forester.sg.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

/**
 * Which Wi-Fi network an adapter at a given address is reached over. A phone with a wireless Android Auto dongle, or one
 * that keeps two networks at once, has more than one, and the first of the list may be the wrong one.
 */
object WifiPick {
    /** [found]: a network to try; [same]: the adapter's address is in it, so that is the one. */
    class Pick(val found: Network, val same: Boolean)

    /** The Wi-Fi network [host] belongs to, else the first one; null without Wi-Fi. */
    fun of(ctx: Context, host: String): Pick? {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        val all = cm.allNetworks.filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        val own = all.map { n -> cm.getLinkProperties(n)?.linkAddresses.orEmpty().mapNotNull { a -> a.address.hostAddress?.let { it to a.prefixLength } } }
        val i = index(host, own)
        return all.getOrNull(i.coerceAtLeast(0))?.let { Pick(it, i >= 0) }
    }

    /** The first of [own] (each network's addresses with their prefix lengths) that [host] is in, −1 = none. */
    fun index(host: String, own: List<List<Pair<String, Int>>>): Int = own.indexOfFirst { l -> l.any { (a, p) -> sameNet(host, a, p) } }

    /** Whether [host] is on the network of [own]/[prefix]. IPv4 only: the adapters have no other; a name is never resolved here. */
    fun sameNet(host: String, own: String, prefix: Int): Boolean {
        val h = v4(host) ?: return false
        val o = v4(own) ?: return false
        if (prefix !in 1..32) return false
        val mask = -1 shl (32 - prefix)
        return h and mask == o and mask
    }

    private fun v4(s: String): Int? {
        val p = s.trim().split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
        return if (p.size == 4) p.fold(0) { a, b -> (a shl 8) or b } else null
    }
}
