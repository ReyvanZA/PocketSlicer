package io.github.reyvanza.pocketslicer.model

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

object HostPolicy {
    fun refusal(host: String, resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }): String? {
        val addresses = resolve(host)
        if (addresses.isEmpty()) throw IOException(Texts.of(R.string.download_host_not_found, host))
        return if (addresses.any { !isPublic(it) }) {
            Texts.of(R.string.download_host_private, host)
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
                if ((bytes[0].toInt() and 0xFE) == 0xFC) return false
                val zeros = (0 until 12).all { bytes[it].toInt() == 0 }
                val nat64 = bytes[0].toInt() == 0x00 && bytes[1].toInt() == 0x64 && bytes[2].toInt() == 0xFF.toByte().toInt() &&
                    bytes[3].toInt() == 0x9B.toByte().toInt() && (4 until 12).all { bytes[it].toInt() == 0 }
                when {
                    zeros || nat64 -> isPublic(InetAddress.getByAddress(bytes.copyOfRange(12, 16)))
                    bytes[0].toInt() == 0x20 && bytes[1].toInt() == 0x02 -> isPublic(InetAddress.getByAddress(bytes.copyOfRange(2, 6)))
                    bytes[0].toInt() == 0x20 && bytes[1].toInt() == 0x01 && bytes[2].toInt() == 0 && bytes[3].toInt() == 0 -> false
                    else -> true
                }
            }
            else -> false
        }
    }

    private fun publicV4(bytes: ByteArray): Boolean {
        val a = bytes[0].toInt() and 0xFF
        val b = bytes[1].toInt() and 0xFF
        val c = bytes[2].toInt() and 0xFF
        return !(a == 0 || (a == 100 && b in 64..127) || (a == 192 && b == 0 && c <= 2) || (a == 198 && (b == 18 || b == 19)) ||
            (a == 198 && b == 51 && c == 100) || (a == 203 && b == 0 && c == 113) || a >= 240)
    }
}
