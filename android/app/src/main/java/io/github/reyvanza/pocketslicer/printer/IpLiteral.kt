package io.github.reyvanza.pocketslicer.printer

internal object IpLiteral {
    private const val V4_BYTES = 4
    private const val V6_BYTES = 16
    private const val MAX_OCTET = 255

    fun parse(text: String): ByteArray? = if (':' in text) v6(text) else v4(text)

    private fun v4(text: String): ByteArray? {
        val parts = text.split('.')
        if (parts.size != V4_BYTES) return null
        val out = ByteArray(V4_BYTES)
        for ((i, part) in parts.withIndex()) {
            if (part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' }) return null
            if (part.length > 1 && part[0] == '0') return null
            val n = part.toInt()
            if (n > MAX_OCTET) return null
            out[i] = n.toByte()
        }
        return out
    }

    private fun v6(text: String): ByteArray? {
        val zone = text.indexOf('%')
        if (zone == text.length - 1) return null
        val body = if (zone < 0) text else text.substring(0, zone)
        val halves = body.split("::")
        if (halves.size > 2) return null
        val compressed = halves.size == 2
        val head = groups(halves[0], v4Last = !compressed) ?: return null
        val tail = if (compressed) groups(halves[1], v4Last = true) ?: return null else ByteArray(0)
        val given = head.size + tail.size
        if (compressed && given > V6_BYTES - 2) return null
        if (!compressed && given != V6_BYTES) return null
        val out = ByteArray(V6_BYTES)
        head.copyInto(out)
        tail.copyInto(out, V6_BYTES - tail.size)
        return out
    }

    private fun groups(text: String, v4Last: Boolean): ByteArray? {
        if (text.isEmpty()) return ByteArray(0)
        val parts = text.split(':')
        val out = ArrayList<Byte>(V6_BYTES)
        for ((i, part) in parts.withIndex()) {
            if ('.' in part) {
                if (!v4Last || i != parts.lastIndex) return null
                val quad = v4(part) ?: return null
                quad.forEach { out += it }
            } else {
                if (part.isEmpty() || part.length > 4) return null
                if (part.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
                val n = part.toInt(16)
                out += (n shr 8).toByte()
                out += n.toByte()
            }
            if (out.size > V6_BYTES) return null
        }
        return out.toByteArray()
    }
}
