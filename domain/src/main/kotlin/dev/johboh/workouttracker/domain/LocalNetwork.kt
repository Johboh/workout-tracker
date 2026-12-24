package dev.johboh.workouttracker.domain

import java.net.Inet6Address
import java.net.InetAddress

/** Which addresses are on the user's own network. Android 17 asks the user before an app may reach those. */
object LocalNetwork {
    /** True for a private address (192.168…, 10…, 172.16…, fd…) and a link-local one; not for the device itself. */
    fun isLocal(address: InetAddress): Boolean =
        address.isSiteLocalAddress || address.isLinkLocalAddress ||
            // Unique local addresses, fc00::/7: Java knows only the older site-local ones.
            (address is Inet6Address && (address.address[0].toInt() and 0xFE) == 0xFC)

    /** Names that are only ever answered on the local network, by mDNS. */
    fun isLocalName(host: String): Boolean = host.endsWith(".local", ignoreCase = true)
}
