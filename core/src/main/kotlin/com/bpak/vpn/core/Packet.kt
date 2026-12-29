package com.bpak.vpn.core

/**
 * Minimal, dependency-free IPv4/IPv6 + TCP/UDP packet codec used by the TUN engine.
 * Everything here is pure JVM so it is covered by unit tests on the build host.
 */
data class Ipv4Header(
    val protocol: Int,
    val source: ByteArray,
    val destination: ByteArray,
    val totalLength: Int,
    val headerLength: Int,
    val identification: Int
) {
    val payloadOffset: Int get() = headerLength
    val payloadLength: Int get() = (totalLength - headerLength).coerceAtLeast(0)
}

data class TcpHeader(
    val sourcePort: Int,
    val destinationPort: Int,
    val seq: Long,
    val ack: Long,
    val flags: Int,
    val window: Int,
    val headerLength: Int,
    val payloadOffset: Int,
    val payloadLength: Int
)

data class UdpHeader(
    val sourcePort: Int,
    val destinationPort: Int,
    val length: Int,
    val payloadOffset: Int,
    val payloadLength: Int
)

object IpPacket {
    const val TCP = 6
    const val UDP = 17
    const val FIN = 1
    const val SYN = 2
    const val RST = 4
    const val PSH = 8
    const val ACK = 16

    fun u16(b: ByteArray, o: Int): Int = ((b[o].toInt() and 0xff) shl 8) or (b[o + 1].toInt() and 0xff)
    fun u32(b: ByteArray, o: Int): Long = ((b[o].toLong() and 0xff) shl 24) or
        ((b[o + 1].toLong() and 0xff) shl 16) or ((b[o + 2].toLong() and 0xff) shl 8) or (b[o + 3].toLong() and 0xff)

    fun put16(b: ByteArray, o: Int, v: Int) {
        b[o] = ((v ushr 8) and 0xff).toByte(); b[o + 1] = (v and 0xff).toByte()
    }

    fun put32(b: ByteArray, o: Int, v: Long) {
        b[o] = ((v ushr 24) and 0xff).toByte(); b[o + 1] = ((v ushr 16) and 0xff).toByte()
        b[o + 2] = ((v ushr 8) and 0xff).toByte(); b[o + 3] = (v and 0xff).toByte()
    }

    /** Standard internet checksum (RFC 1071). `initial` carries the pseudo-header sum. */
    fun checksum(data: ByteArray, offset: Int = 0, length: Int = data.size - offset, initial: Long = 0L): Int {
        var sum = initial
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            sum += ((data[i].toInt() and 0xff) shl 8) or (data[i + 1].toInt() and 0xff)
            i += 2
        }
        if (i < end) sum += (data[i].toInt() and 0xff) shl 8
        while ((sum ushr 16) != 0L) sum = (sum and 0xffff) + (sum ushr 16)
        return (sum.inv() and 0xffff).toInt()
    }

    fun pseudoHeaderV4(src: ByteArray, dst: ByteArray, protocol: Int, length: Int): Long {
        var sum = 0L
        var i = 0
        while (i < 4) { sum += ((src[i].toInt() and 0xff) shl 8) or (src[i + 1].toInt() and 0xff); i += 2 }
        i = 0
        while (i < 4) { sum += ((dst[i].toInt() and 0xff) shl 8) or (dst[i + 1].toInt() and 0xff); i += 2 }
        sum += protocol
        sum += length
        return sum
    }

    fun pseudoHeaderV6(src: ByteArray, dst: ByteArray, protocol: Int, length: Int): Long {
        var sum = 0L
        var i = 0
        while (i < 16) {
            sum += ((src[i].toInt() and 0xff) shl 8) or (src[i + 1].toInt() and 0xff)
            sum += ((dst[i].toInt() and 0xff) shl 8) or (dst[i + 1].toInt() and 0xff)
            i += 2
        }
        sum += (length ushr 16) and 0xffff
        sum += length and 0xffff
        sum += protocol
        return sum
    }

    fun parseIpv4(raw: ByteArray, length: Int = raw.size): Ipv4Header? {
        if (length < 20) return null
        val version = (raw[0].toInt() ushr 4) and 0xf
        if (version != 4) return null
        val ihl = (raw[0].toInt() and 0xf) * 4
        if (ihl < 20 || length < ihl) return null
        val total = u16(raw, 2)
        if (total > length || total < ihl) return null
        return Ipv4Header(
            protocol = raw[9].toInt() and 0xff,
            source = raw.copyOfRange(12, 16),
            destination = raw.copyOfRange(16, 20),
            totalLength = total,
            headerLength = ihl,
            identification = u16(raw, 4)
        )
    }

    fun parseTcp(raw: ByteArray, offset: Int, length: Int): TcpHeader? {
        if (length < 20) return null
        val dataOffset = ((raw[offset + 12].toInt() ushr 4) and 0xf) * 4
        if (dataOffset < 20 || dataOffset > length) return null
        return TcpHeader(
            sourcePort = u16(raw, offset), destinationPort = u16(raw, offset + 2),
            seq = u32(raw, offset + 4), ack = u32(raw, offset + 8),
            flags = raw[offset + 13].toInt() and 0xff, window = u16(raw, offset + 14),
            headerLength = dataOffset, payloadOffset = offset + dataOffset,
            payloadLength = length - dataOffset
        )
    }

    fun parseUdp(raw: ByteArray, offset: Int, length: Int): UdpHeader? {
        if (length < 8) return null
        val len = u16(raw, offset + 4)
        if (len < 8 || len > length) return null
        return UdpHeader(u16(raw, offset), u16(raw, offset + 2), len, offset + 8, len - 8)
    }

    fun buildIpv4(src: ByteArray, dst: ByteArray, protocol: Int, payload: ByteArray, identification: Int = 0): ByteArray {
        require(src.size == 4 && dst.size == 4)
        val total = 20 + payload.size
        val out = ByteArray(total)
        out[0] = 0x45
        out[1] = 0 // DSCP/ECN
        put16(out, 2, total)
        put16(out, 4, identification and 0xffff)
        put16(out, 6, 0) // no fragmentation
        out[8] = 64
        out[9] = protocol.toByte()
        System.arraycopy(src, 0, out, 12, 4)
        System.arraycopy(dst, 0, out, 16, 4)
        System.arraycopy(payload, 0, out, 20, payload.size)
        put16(out, 10, 0)
        put16(out, 10, checksum(out, 0, 20))
        return out
    }

    fun buildIpv6(src: ByteArray, dst: ByteArray, protocol: Int, payload: ByteArray): ByteArray {
        require(src.size == 16 && dst.size == 16)
        val out = ByteArray(40 + payload.size)
        out[0] = 0x60
        put16(out, 4, payload.size)
        out[6] = protocol.toByte()
        out[7] = 64
        System.arraycopy(src, 0, out, 8, 16)
        System.arraycopy(dst, 0, out, 24, 16)
        System.arraycopy(payload, 0, out, 40, payload.size)
        return out
    }

    fun buildTcp(src: ByteArray, dst: ByteArray, srcPort: Int, dstPort: Int, seq: Long, ack: Long,
                 flags: Int, payload: ByteArray, window: Int = 65535, ipv6: Boolean = false): ByteArray {
        val headerLength = 20
        val segment = ByteArray(headerLength + payload.size)
        put16(segment, 0, srcPort); put16(segment, 2, dstPort)
        put32(segment, 4, seq and 0xffffffffL); put32(segment, 8, ack and 0xffffffffL)
        segment[12] = 0x50.toByte()
        segment[13] = flags.toByte()
        put16(segment, 14, window)
        put16(segment, 16, 0); put16(segment, 18, 0)
        System.arraycopy(payload, 0, segment, headerLength, payload.size)
        val pseudo = if (ipv6) pseudoHeaderV6(src, dst, TCP, segment.size) else pseudoHeaderV4(src, dst, TCP, segment.size)
        put16(segment, 16, checksum(segment, 0, segment.size, pseudo))
        return segment
    }

    fun buildUdp(src: ByteArray, dst: ByteArray, srcPort: Int, dstPort: Int, payload: ByteArray,
                 ipv6: Boolean = false): ByteArray {
        val datagram = ByteArray(8 + payload.size)
        put16(datagram, 0, srcPort); put16(datagram, 2, dstPort)
        put16(datagram, 4, datagram.size); put16(datagram, 6, 0)
        System.arraycopy(payload, 0, datagram, 8, payload.size)
        val pseudo = if (ipv6) pseudoHeaderV6(src, dst, UDP, datagram.size) else pseudoHeaderV4(src, dst, UDP, datagram.size)
        val sum = checksum(datagram, 0, datagram.size, pseudo)
        put16(datagram, 6, if (sum == 0) 0xffff else sum)
        return datagram
    }

    fun buildIpv4Tcp(src: ByteArray, dst: ByteArray, srcPort: Int, dstPort: Int, seq: Long, ack: Long,
                     flags: Int, payload: ByteArray = ByteArray(0), window: Int = 65535, id: Int = 0): ByteArray =
        buildIpv4(src, dst, TCP, buildTcp(src, dst, srcPort, dstPort, seq, ack, flags, payload, window), id)

    fun buildIpv4Udp(src: ByteArray, dst: ByteArray, srcPort: Int, dstPort: Int, payload: ByteArray, id: Int = 0): ByteArray =
        buildIpv4(src, dst, UDP, buildUdp(src, dst, srcPort, dstPort, payload), id)

    fun buildIpv6Tcp(src: ByteArray, dst: ByteArray, srcPort: Int, dstPort: Int, seq: Long, ack: Long,
                     flags: Int, payload: ByteArray = ByteArray(0)): ByteArray =
        buildIpv6(src, dst, TCP, buildTcp(src, dst, srcPort, dstPort, seq, ack, flags, payload, ipv6 = true))

    fun buildIpv6Udp(src: ByteArray, dst: ByteArray, srcPort: Int, dstPort: Int, payload: ByteArray): ByteArray =
        buildIpv6(src, dst, UDP, buildUdp(src, dst, srcPort, dstPort, payload, ipv6 = true))

    fun parseIpv4Address(text: String): ByteArray? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        parts.forEachIndexed { i, s ->
            val v = s.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            out[i] = v.toByte()
        }
        return out
    }

    fun parseIpv6Address(text: String): ByteArray? {
        val t = text.trim().substringBefore('%')
        if (!t.contains(':')) return null
        val halves = t.split("::", limit = 2)
        if (halves.size > 2) return null
        fun parsePart(part: String): List<Int>? {
            if (part.isEmpty()) return emptyList()
            val out = ArrayList<Int>()
            for (s in part.split(':')) {
                if (s.contains('.')) {
                    val v4 = parseIpv4Address(s) ?: return null
                    out += ((v4[0].toInt() and 0xff) shl 8) or (v4[1].toInt() and 0xff)
                    out += ((v4[2].toInt() and 0xff) shl 8) or (v4[3].toInt() and 0xff)
                } else out += s.toIntOrNull(16)?.takeIf { it in 0..0xffff } ?: return null
            }
            return out
        }
        val head = parsePart(halves[0]) ?: return null
        val tail = if (halves.size == 2) parsePart(halves[1]) ?: return null else emptyList()
        if (halves.size == 1 && head.size != 8) return null
        val missing = 8 - head.size - tail.size
        if (missing < 0) return null
        val words = head + List(missing) { 0 } + tail
        if (words.size != 8) return null
        val out = ByteArray(16)
        words.forEachIndexed { i, w -> put16(out, i * 2, w) }
        return out
    }

    fun ipv4Text(bytes: ByteArray): String = bytes.joinToString(".") { (it.toInt() and 0xff).toString() }
    fun ipv6Text(bytes: ByteArray): String = (0 until 8).joinToString(":") { "%x".format(u16(bytes, it * 2)) }
}
