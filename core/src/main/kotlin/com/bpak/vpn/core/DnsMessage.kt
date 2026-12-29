package com.bpak.vpn.core

data class DnsQuery(
    val id: Int,
    val name: String,
    val qtype: Int,
    val question: ByteArray,
    val raw: ByteArray
)

/** Minimal DNS message codec (queries in, A/AAAA answers out) for the TUN DNS forwarder. */
object DnsMessage {
    const val TYPE_A = 1
    const val TYPE_AAAA = 28

    fun parseQuery(data: ByteArray, length: Int = data.size): DnsQuery? {
        if (length < 12) return null
        val id = IpPacket.u16(data, 0)
        val qdCount = IpPacket.u16(data, 4)
        if (qdCount != 1) return null
        var pos = 12
        val labels = ArrayList<String>()
        while (pos < length) {
            val len = data[pos].toInt() and 0xff
            if (len == 0) { pos++; break }
            if ((len and 0xc0) != 0 || pos + len >= length) return null
            labels += String(data, pos + 1, len, Charsets.US_ASCII)
            pos += 1 + len
        }
        if (pos + 4 > length) return null
        val qtype = IpPacket.u16(data, pos)
        val qclass = IpPacket.u16(data, pos + 2)
        if (qclass != 1) return null
        val end = pos + 4
        return DnsQuery(id, labels.joinToString("."), qtype, data.copyOfRange(12, end), data.copyOfRange(0, length))
    }

    fun buildResponse(query: DnsQuery, addresses: List<String>, ttl: Int = 60): ByteArray {
        val wanted = when (query.qtype) {
            TYPE_A -> addresses.mapNotNull { IpPacket.parseIpv4Address(it) }
            TYPE_AAAA -> addresses.mapNotNull { IpPacket.parseIpv6Address(it) }
            else -> emptyList()
        }
        val qtype = query.qtype
        val rdataSize = if (qtype == TYPE_AAAA) 16 else 4
        val out = ByteArray(12 + query.question.size + wanted.size * (12 + rdataSize))
        IpPacket.put16(out, 0, query.id)
        IpPacket.put16(out, 2, if (wanted.isEmpty()) 0x8183 else 0x8180) // QR|RD|RA, NXDOMAIN when no data
        IpPacket.put16(out, 4, 1)
        IpPacket.put16(out, 6, wanted.size)
        IpPacket.put16(out, 8, 0)
        IpPacket.put16(out, 10, 0)
        System.arraycopy(query.question, 0, out, 12, query.question.size)
        var pos = 12 + query.question.size
        for (address in wanted) {
            IpPacket.put16(out, pos, 0xc00c) // pointer to question name
            IpPacket.put16(out, pos + 2, qtype)
            IpPacket.put16(out, pos + 4, 1)
            IpPacket.put32(out, pos + 6, ttl.toLong())
            IpPacket.put16(out, pos + 10, rdataSize)
            System.arraycopy(address, 0, out, pos + 12, rdataSize)
            pos += 12 + rdataSize
        }
        return out
    }

    fun buildServFail(query: DnsQuery): ByteArray {
        val out = ByteArray(12 + query.question.size)
        IpPacket.put16(out, 0, query.id)
        IpPacket.put16(out, 2, 0x8182)
        IpPacket.put16(out, 4, 1)
        System.arraycopy(query.question, 0, out, 12, query.question.size)
        return out
    }

    fun isResponse(data: ByteArray): Boolean = data.size >= 4 && (IpPacket.u16(data, 2) and 0x8000) != 0
}
