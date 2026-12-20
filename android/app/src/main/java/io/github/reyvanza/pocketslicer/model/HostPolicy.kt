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
            is Inet4Address -> publicV4(bytes)
            is Inet6Address -> {
                if ((bytes[0].toInt() and 0xFE) == 0xFC) return false // unique local fc00::/7
                // Addresses that carry an IPv4 address take its rules: IPv4-compatible ::a.b.c.d,
                // NAT64 64:ff9b::/96, and 6to4 2002:a.b.c.d::/16.
                val zeros = (0 until 12).all { bytes[it].toInt() == 0 }
                val nat64 = bytes[0].toInt() == 0x00 && bytes[1].toInt() == 0x64 && bytes[2].toInt() == 0xFF.toByte().toInt() &&
                    bytes[3].toInt() == 0x9B.toByte().toInt() && (4 until 12).all { bytes[it].toInt() == 0 }
                when {
                    zeros || nat64 -> isPublic(InetAddress.getByAddress(bytes.copyOfRange(12, 16)))
                    bytes[0].toInt() == 0x20 && bytes[1].toInt() == 0x02 -> isPublic(InetAddress.getByAddress(bytes.copyOfRange(2, 6)))
                    // Teredo 2001::/32 and the documentation range 2001:db8::/32 are not real hosts.
                    bytes[0].toInt() == 0x20 && bytes[1].toInt() == 0x01 && bytes[2].toInt() == 0 && bytes[3].toInt() == 0 -> false
                    else -> true
                }
            }
            else -> false
        }
    }

    // 0.0.0.0/8, CGNAT 100.64/10, IETF 192.0.0/24, documentation 192.0.2/24 198.51.100/24 203.0.113/24,
    // benchmarking 198.18/15, and reserved 240/4 and up.
    private fun publicV4(bytes: ByteArray): Boolean {
        val a = bytes[0].toInt() and 0xFF
        val b = bytes[1].toInt() and 0xFF
        val c = bytes[2].toInt() and 0xFF
        return !(a == 0 || (a == 100 && b in 64..127) || (a == 192 && b == 0 && c <= 2) || (a == 198 && (b == 18 || b == 19)) ||
            (a == 198 && b == 51 && c == 100) || (a == 203 && b == 0 && c == 113) || a >= 240)
    }
}
