package com.bpak.vpn.engine.proxy

import com.bpak.vpn.core.DnsMode
import com.bpak.vpn.core.DnsSettings
import com.bpak.vpn.core.IpPacket
import com.bpak.vpn.core.Redaction
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Forwards DNS messages from the TUN interface over a *protected* socket so the
 * query does not re-enter the VPN. Depending on the user's DNS setting the query
 * goes out as DNS-over-TLS, DNS-over-HTTPS or plain DNS-over-TCP/UDP.
 *
 * This is not a claim of absolute leak protection: the resolver endpoint itself
 * is reachable outside the tunnel by design (that is what `protect` does).
 */
object DnsResolver {
    fun resolve(
        query: ByteArray,
        settings: DnsSettings,
        protect: (Socket) -> Boolean,
        protectDatagram: (DatagramSocket) -> Boolean,
        timeoutMs: Int = 8_000
    ): ByteArray? = try {
        when (settings.mode) {
            DnsMode.DOH, DnsMode.TUNNEL -> dnsOverHttps(query, settings.dohUrl, protect, timeoutMs)
            DnsMode.DOT -> dnsOverTls(query, settings.dotHost, protect, timeoutMs)
            DnsMode.CUSTOM_UDP -> dnsOverUdp(query, settings.servers.firstOrNull() ?: "1.1.1.1", protectDatagram, timeoutMs)
            DnsMode.SYSTEM -> dnsOverTcp(query, settings.servers.firstOrNull() ?: "1.1.1.1", protect, timeoutMs)
        }
    } catch (e: Exception) {
        null
    }

    private fun ssl(host: String, port: Int, protect: (Socket) -> Boolean, timeoutMs: Int): SSLSocket {
        val raw = Socket()
        if (!protect(raw)) throw IllegalStateException("protect() failed for DNS socket")
        raw.connect(InetSocketAddress(host, port), timeoutMs)
        raw.soTimeout = timeoutMs
        val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, host, port, true) as SSLSocket
        ssl.startHandshake()
        return ssl
    }

    private fun dnsOverTls(query: ByteArray, host: String, protect: (Socket) -> Boolean, timeoutMs: Int): ByteArray {
        val socket = ssl(host, 853, protect, timeoutMs)
        socket.use {
            val out = DataOutputStream(it.outputStream)
            val input = DataInputStream(it.inputStream)
            out.writeShort(query.size)
            out.write(query)
            out.flush()
            val length = input.readUnsignedShort()
            if (length <= 0 || length > 65535) throw IllegalStateException("Invalid DoT response length")
            val response = ByteArray(length)
            input.readFully(response)
            return response
        }
    }

    private fun dnsOverTcp(query: ByteArray, server: String, protect: (Socket) -> Boolean, timeoutMs: Int): ByteArray {
        val socket = Socket()
        if (!protect(socket)) throw IllegalStateException("protect() failed")
        socket.connect(InetSocketAddress(server, 53), timeoutMs)
        socket.soTimeout = timeoutMs
        socket.use {
            val out = DataOutputStream(it.outputStream)
            val input = DataInputStream(it.inputStream)
            out.writeShort(query.size)
            out.write(query)
            out.flush()
            val length = input.readUnsignedShort()
            val response = ByteArray(length)
            input.readFully(response)
            return response
        }
    }

    private fun dnsOverUdp(query: ByteArray, server: String, protect: (DatagramSocket) -> Boolean, timeoutMs: Int): ByteArray {
        val socket = DatagramSocket()
        if (!protect(socket)) { socket.close(); throw IllegalStateException("protect() failed") }
        socket.soTimeout = timeoutMs
        socket.use {
            it.connect(InetSocketAddress(server, 53))
            it.send(DatagramPacket(query, query.size))
            val buffer = ByteArray(4096)
            val packet = DatagramPacket(buffer, buffer.size)
            it.receive(packet)
            return buffer.copyOfRange(0, packet.length)
        }
    }

    private fun dnsOverHttps(query: ByteArray, urlText: String, protect: (Socket) -> Boolean, timeoutMs: Int): ByteArray? {
        val url = URL(urlText)
        if (url.protocol != "https") throw IllegalStateException("DoH endpoint must use https")
        val port = if (url.port > 0) url.port else 443
        val socket = ssl(url.host, port, protect, timeoutMs)
        socket.use {
            val path = (url.path ?: "/dns-query").ifBlank { "/dns-query" }
            val headers = "POST $path HTTP/1.1\r\n" +
                "Host: ${url.host}\r\n" +
                "User-Agent: BpakVPN/0.1\r\n" +
                "Accept: application/dns-message\r\n" +
                "Content-Type: application/dns-message\r\n" +
                "Content-Length: ${query.size}\r\n" +
                "Connection: close\r\n\r\n"
            val out = it.outputStream
            out.write(headers.toByteArray(Charsets.US_ASCII))
            out.write(query)
            out.flush()
            val input = it.inputStream.buffered()
            val headerBytes = ByteArrayOutputStream()
            var state = 0
            while (state < 4) {
                val c = input.read()
                if (c < 0) throw IllegalStateException("DoH server closed early")
                headerBytes.write(c)
                state = when {
                    c == '\r'.code && state == 0 -> 1
                    c == '\n'.code && state == 1 -> 2
                    c == '\r'.code && state == 2 -> 3
                    c == '\n'.code && state == 3 -> 4
                    c == '\r'.code -> 1
                    else -> 0
                }
            }
            val head = headerBytes.toString("US-ASCII")
            if (!head.lines().firstOrNull().orEmpty().contains(" 200 ")) {
                throw IllegalStateException("DoH returned ${Redaction.redact(head.lines().firstOrNull().orEmpty())}")
            }
            val contentLength = head.lines().firstOrNull { line -> line.startsWith("Content-Length:", true) }
                ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
            val body = ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            var remaining = if (contentLength > 0) contentLength else Int.MAX_VALUE
            while (remaining > 0) {
                val n = input.read(buffer, 0, minOf(buffer.size, remaining))
                if (n < 0) break
                body.write(buffer, 0, n)
                remaining -= n
            }
            val bytes = body.toByteArray()
            return if (bytes.size >= 12) bytes else null
        }
    }
}
