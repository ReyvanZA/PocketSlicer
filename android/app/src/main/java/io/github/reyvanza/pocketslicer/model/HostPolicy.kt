package io.github.reyvanza.pocketslicer.model

import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Which hosts a model download may talk to. A shared link or a redirect must not
 * send the app to the phone itself or to a device on the user's own network.
 */
object HostPolicy {
    /** Why [host] may not be used, or null when every address it resolves to is public. */
    fun refusal(host: String, resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }): String? {
        val addresses = resolve(host)
        if (addresses.isEmpty()) throw IOException("Could not find $host")
        return if (addresses.any { !isPublic(it) }) {
            "$host points to this phone or a private network, so the link was not opened"
        } else {
            null
        }
    }

    fun isPublic(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) {
            return false
        }
        val bytes = address.address
        return when (address) {
            is Inet4Address -> {
                val a = bytes[0].toInt() and 0xFF
                val b = bytes[1].toInt() and 0xFF
                // 0.0.0.0/8, carrier-grade NAT 100.64.0.0/10, reserved 240.0.0.0/4 and up.
                !(a == 0 || (a == 100 && b in 64..127) || a >= 240)
            }
            is Inet6Address -> (bytes[0].toInt() and 0xFE) != 0xFC // unique local fc00::/7
            else -> false
        }
    }
}
