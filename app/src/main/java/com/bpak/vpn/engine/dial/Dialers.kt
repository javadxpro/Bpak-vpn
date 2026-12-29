package com.bpak.vpn.engine.dial

import android.os.Build
import android.util.Base64
import com.bpak.vpn.core.*
import com.bpak.vpn.util.LogBus
import java.io.*
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class Target(val host: String, val port: Int)
data class DialContext(
    val profile: VpnProfile,
    val protect: (Socket) -> Boolean,
    val timeoutMs: Int = 15_000,
    val onLog: (String) -> Unit = {}
)
data class DialResult(val socket: Socket, val input: InputStream, val output: OutputStream) {
    fun close() { runCatching { socket.close() } }
}
class DialException(message: String, cause: Throwable? = null) : IOException(message, cause)

interface Dialer {
    fun connect(target: Target, context: DialContext): DialResult
}

object DialerFactory {
    fun forProfile(profile: VpnProfile, context: DialContext): Dialer = when (profile.protocol) {
        Protocol.SOCKS4 -> Socks4Dialer
        Protocol.SOCKS5 -> Socks5Dialer
        Protocol.HTTP, Protocol.HTTPS -> HttpConnectDialer
        Protocol.SHADOWSOCKS -> ShadowsocksDialer
        Protocol.TROJAN -> TrojanDialer
        Protocol.VLESS -> VlessDialer
        Protocol.DIRECT -> DirectDialer
        else -> throw DialException("No bundled dialer for ${profile.protocol.display}")
    }
}

object Net {
    val random = SecureRandom()

    fun connectSocket(context: DialContext): Socket {
        val p = context.profile
        val raw = Socket()
        if (!context.protect(raw)) throw DialException("VpnService.protect() failed for outbound socket")
        raw.connect(InetSocketAddress(p.server, p.serverPort), context.timeoutMs)
        raw.tcpNoDelay = true
        raw.keepAlive = true
        if (!p.tls.enabled || p.transport.kind == TransportKind.WEBSOCKET) {
            return if (p.tls.enabled) tlsWrap(raw, context) else raw
        }
        return tlsWrap(raw, context)
    }

    fun tlsWrap(raw: Socket, context: DialContext): SSLSocket {
        val p = context.profile
        // Use the configured SNI for both certificate hostname verification and
        // the TLS SNI extension; CDN-fronted profiles often connect by IP.
        val peerHost = p.tls.sni.ifBlank { p.server }
        val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(
            raw, peerHost, p.serverPort, true
        ) as SSLSocket
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && p.tls.sni.isNotBlank()) {
            val params: SSLParameters = ssl.sslParameters
            params.serverNames = listOf(javax.net.ssl.SNIHostName(p.tls.sni))
            ssl.sslParameters = params
        }
        ssl.startHandshake()
        return ssl
    }

    fun encodeAddress(host: String): ByteArray {
        IpPacket.parseIpv4Address(host)?.let { return byteArrayOf(1) + it }
        IpPacket.parseIpv6Address(host)?.let { return byteArrayOf(4) + it }
        val bytes = host.toByteArray(Charsets.US_ASCII)
        if (bytes.size > 255) throw DialException("Hostname too long")
        return byteArrayOf(3, bytes.size.toByte()) + bytes
    }

    fun portBytes(port: Int): ByteArray = byteArrayOf(((port ushr 8) and 0xff).toByte(), (port and 0xff).toByte())

    fun readFully(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val n = input.read(buffer, offset, buffer.size - offset)
            if (n < 0) throw EOFException("Unexpected end of stream")
            offset += n
        }
    }

    fun sha224Hex(text: String): String = Encoding.hex(MessageDigest.getInstance("SHA-224").digest(text.toByteArray(Charsets.US_ASCII)))

    fun uuidBytes(uuid: String): ByteArray {
        val clean = uuid.replace("-", "")
        if (clean.length != 32) throw DialException("Invalid UUID for VLESS")
        return ByteArray(16) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    fun evpBytesToKey(password: String, keyLength: Int): ByteArray {
        val md = MessageDigest.getInstance("MD5")
        val passwordBytes = password.toByteArray(Charsets.UTF_8)
        var previous = ByteArray(0)
        val out = ArrayList<Byte>()
        while (out.size < keyLength) {
            md.update(previous)
            md.update(passwordBytes)
            previous = md.digest()
            out.addAll(previous.asList())
        }
        return out.toByteArray().copyOf(keyLength)
    }

    fun hkdfSha1(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        fun hmac(key: ByteArray, data: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA1")
            mac.init(SecretKeySpec(key, "HmacSHA1"))
            return mac.doFinal(data)
        }
        val prk = hmac(salt, ikm)
        var t = ByteArray(0)
        val out = ArrayList<Byte>()
        var counter = 1
        while (out.size < length) {
            t = hmac(prk, t + info + byteArrayOf(counter.toByte()))
            out.addAll(t.asList())
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    fun basicAuth(user: String, password: String): String =
        Base64.encodeToString("$user:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
}

object DirectDialer : Dialer {
    override fun connect(target: Target, context: DialContext): DialResult {
        val socket = Socket()
        if (!context.protect(socket)) throw DialException("protect() failed")
        socket.connect(InetSocketAddress(target.host, target.port), context.timeoutMs)
        socket.tcpNoDelay = true
        return DialResult(socket, socket.getInputStream(), socket.getOutputStream())
    }
}

object Socks5Dialer : Dialer {
    override fun connect(target: Target, context: DialContext): DialResult {
        val p = context.profile
        val socket = Net.connectSocket(context)
        val input = socket.getInputStream().buffered()
        val output = socket.getOutputStream()
        val user = p.credentials.username
        val pass = p.credentials.password
        val hasAuth = user.isNotBlank()
        output.write(if (hasAuth) byteArrayOf(5, 2, 0, 2) else byteArrayOf(5, 1, 0))
        output.flush()
        val method = ByteArray(2)
        Net.readFully(input, method)
        if (method[0].toInt() != 5) throw DialException("SOCKS5 greeting rejected")
        when (method[1].toInt() and 0xff) {
            0 -> Unit
            2 -> {
                val u = user.toByteArray(Charsets.UTF_8)
                val pw = pass.toByteArray(Charsets.UTF_8)
                output.write(byteArrayOf(1, u.size.toByte()) + u + byteArrayOf(pw.size.toByte()) + pw)
                output.flush()
                val authReply = ByteArray(2)
                Net.readFully(input, authReply)
                if (authReply[1].toInt() != 0) throw DialException("SOCKS5 authentication failed")
            }
            0xff -> throw DialException("SOCKS5 proxy refused all authentication methods")
            else -> throw DialException("Unsupported SOCKS5 authentication method")
        }
        val addr = Net.encodeAddress(target.host)
        output.write(byteArrayOf(5, 1, 0) + addr + Net.portBytes(target.port))
        output.flush()
        val head = ByteArray(4)
        Net.readFully(input, head)
        if (head[1].toInt() != 0) throw DialException("SOCKS5 CONNECT failed with code ${head[1].toInt()}")
        when (head[3].toInt() and 0xff) {
            1 -> Net.readFully(input, ByteArray(4))
            3 -> { val len = ByteArray(1); Net.readFully(input, len); Net.readFully(input, ByteArray(len[0].toInt() and 0xff)) }
            4 -> Net.readFully(input, ByteArray(16))
            else -> throw DialException("SOCKS5 reply has an invalid address type")
        }
        Net.readFully(input, ByteArray(2))
        return DialResult(socket, input, output)
    }
}

object Socks4Dialer : Dialer {
    override fun connect(target: Target, context: DialContext): DialResult {
        val socket = Net.connectSocket(context)
        val input = socket.getInputStream().buffered()
        val output = socket.getOutputStream()
        val v4 = IpPacket.parseIpv4Address(target.host)
        val ip = v4 ?: byteArrayOf(0, 0, 0, 1)
        val user = context.profile.credentials.username.toByteArray(Charsets.UTF_8)
        output.write(byteArrayOf(4, 1) + Net.portBytes(target.port) + ip + user + byteArrayOf(0))
        if (v4 == null) output.write(target.host.toByteArray(Charsets.US_ASCII) + byteArrayOf(0))
        output.flush()
        val reply = ByteArray(8)
        Net.readFully(input, reply)
        if (reply[1].toInt() != 0x5a) throw DialException("SOCKS4 CONNECT rejected")
        return DialResult(socket, input, output)
    }
}

object HttpConnectDialer : Dialer {
    override fun connect(target: Target, context: DialContext): DialResult {
        val p = context.profile
        val socket = Net.connectSocket(context)
        val input = PushbackInputStream(socket.getInputStream().buffered(), 8192)
        val output = socket.getOutputStream()
        val sb = StringBuilder("CONNECT ${target.host}:${target.port} HTTP/1.1\r\n")
        sb.append("Host: ${target.host}:${target.port}\r\n")
        if (p.credentials.username.isNotBlank()) {
            sb.append("Proxy-Authorization: Basic ${Net.basicAuth(p.credentials.username, p.credentials.password)}\r\n")
        }
        sb.append("Proxy-Connection: Keep-Alive\r\n\r\n")
        output.write(sb.toString().toByteArray(Charsets.US_ASCII))
        output.flush()
        val header = ByteArrayOutputStream()
        var matched = 0
        while (matched < 4) {
            val c = input.read()
            if (c < 0) throw EOFException("HTTP proxy closed during CONNECT")
            header.write(c)
            matched = when {
                c == '\r'.code && matched == 0 -> 1
                c == '\n'.code && matched == 1 -> 2
                c == '\r'.code && matched == 2 -> 3
                c == '\n'.code && matched == 3 -> 4
                c == '\r'.code -> 1
                else -> 0
            }
        }
        val firstLine = header.toString("US-ASCII").lines().firstOrNull() ?: ""
        if (!firstLine.contains(" 200 ")) throw DialException("HTTP CONNECT rejected: ${Redaction.redact(firstLine)}")
        return DialResult(socket, input, output)
    }
}

object TrojanDialer : Dialer {
    override fun connect(target: Target, context: DialContext): DialResult {
        val p = context.profile
        if (p.transport.kind != TransportKind.TCP && p.transport.kind != TransportKind.WEBSOCKET) {
            throw DialException("Trojan transport ${p.transport.kind} requires libbox")
        }
        val socket = if (p.transport.kind == TransportKind.WEBSOCKET) Net.connectSocket(context) else Net.connectSocket(context)
        var input: InputStream = socket.getInputStream().buffered()
        var output: OutputStream = socket.getOutputStream()
        if (p.transport.kind == TransportKind.WEBSOCKET) {
            val ws = WebSocket.wrap(socket, input, output, p.server, p.transport.path.ifBlank { "/" }, p.transport.host)
            input = ws.first; output = ws.second
        }
        val header = (Net.sha224Hex(p.credentials.password) + "\r\n").toByteArray(Charsets.US_ASCII) +
            byteArrayOf(1) + Net.encodeAddress(target.host) + Net.portBytes(target.port) + "\r\n".toByteArray()
        output.write(header)
        output.flush()
        return DialResult(socket, input, output)
    }
}

object VlessDialer : Dialer {
    override fun connect(target: Target, context: DialContext): DialResult {
        val p = context.profile
        if (p.fields["flow"]?.contains("vision") == true || p.fields["flow"]?.contains("xtls") == true) {
            throw DialException("XTLS Vision requires Xray-core; not supported by the bundled engine")
        }
        if (p.tls.realityPublicKey.isNotBlank()) throw DialException("REALITY requires libbox/Xray; not supported by the bundled engine")
        if (p.transport.kind != TransportKind.TCP && p.transport.kind != TransportKind.WEBSOCKET) {
            throw DialException("VLESS transport ${p.transport.kind} requires libbox")
        }
        val socket = Net.connectSocket(context)
        var input: InputStream = socket.getInputStream().buffered()
        var output: OutputStream = socket.getOutputStream()
        if (p.transport.kind == TransportKind.WEBSOCKET) {
            val ws = WebSocket.wrap(socket, input, output, p.tls.sni.ifBlank { p.server }, p.transport.path.ifBlank { "/" }, p.transport.host)
            input = ws.first; output = ws.second
        }
        val header = byteArrayOf(0) + Net.uuidBytes(p.credentials.uuid) + byteArrayOf(0, 1) +
            Net.portBytes(target.port) + Net.encodeAddress(target.host)
        output.write(header)
        output.flush()
        return DialResult(socket, input, output)
    }
}

object ShadowsocksDialer : Dialer {
    override fun connect(target: Target, context: DialContext): DialResult {
        val p = context.profile
        val method = p.fields["method"] ?: throw DialException("Missing Shadowsocks method")
        if (method.contains("2022")) throw DialException("Shadowsocks 2022 requires libbox (identity PSK handling)")
        val keyLength = when (method) {
            "aes-128-gcm" -> 16
            "aes-192-gcm" -> 24
            "aes-256-gcm" -> 32
            "chacha20-ietf-poly1305" -> 32
            "xchacha20-ietf-poly1305" -> throw DialException("XChaCha20-Poly1305 requires libbox; the JCE does not provide it")
            else -> throw DialException("Bundled engine supports AEAD GCM/ChaCha20 methods only (got $method)")
        }
        if (method == "chacha20-ietf-poly1305" && Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            throw DialException("ChaCha20-Poly1305 requires Android 9 (API 28) or libbox")
        }
        val master = Net.evpBytesToKey(p.credentials.password, keyLength)
        val salt = ByteArray(keyLength).also { Net.random.nextBytes(it) }
        val socket = Net.connectSocket(context)
        val rawInput = socket.getInputStream().buffered()
        val rawOutput = socket.getOutputStream()
        val input = ShadowsocksInputStream(rawInput, master, salt.size, method)
        val output = ShadowsocksOutputStream(rawOutput, master, salt, method)
        output.write(Net.encodeAddress(target.host) + Net.portBytes(target.port))
        output.flush()
        return DialResult(socket, input, output)
    }
}

/** AEAD helper for Shadowsocks AEAD chunks. */
internal class AeadCipher(private val method: String, key: ByteArray) {
    private val spec = SecretKeySpec(key, if (method.startsWith("chacha")) "ChaCha20" else "AES")
    private val algorithm = if (method.startsWith("chacha")) "ChaCha20/Poly1305/NoPadding" else "AES/GCM/NoPadding"

    private fun cipher(mode: Int, nonce: ByteArray): Cipher = Cipher.getInstance(algorithm).apply {
        if (algorithm.startsWith("ChaCha20")) init(mode, spec, IvParameterSpec(nonce))
        else init(mode, spec, GCMParameterSpec(128, nonce))
    }

    fun seal(nonce: ByteArray, plaintext: ByteArray): ByteArray = cipher(Cipher.ENCRYPT_MODE, nonce).doFinal(plaintext)
    fun open(nonce: ByteArray, ciphertext: ByteArray): ByteArray = cipher(Cipher.DECRYPT_MODE, nonce).doFinal(ciphertext)
}

internal fun nextNonce(counter: Long): ByteArray {
    val nonce = ByteArray(12)
    var value = counter
    for (i in 0 until 8) { nonce[i] = (value and 0xff).toByte(); value = value ushr 8 }
    return nonce
}

internal class ShadowsocksOutputStream(
    private val out: OutputStream,
    masterKey: ByteArray,
    private val salt: ByteArray,
    private val method: String
) : OutputStream() {
    private val cipher = AeadCipher(method, Net.hkdfSha1(masterKey, salt, "ss-subkey".toByteArray(), masterKey.size))
    private var counter = 0L
    private var started = false

    private fun ensureHeader() {
        if (started) return
        out.write(salt)
        started = true
    }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()))

    override fun write(data: ByteArray, offset: Int, length: Int) {
        ensureHeader()
        var position = offset
        val end = offset + length
        while (position < end) {
            val size = minOf(0x3fff, end - position)
            val chunk = data.copyOfRange(position, position + size)
            val lengthTag = ByteArray(2)
            IpPacket.put16(lengthTag, 0, size)
            val encryptedLength = cipher.seal(nextNonce(counter++), lengthTag)
            val encryptedPayload = cipher.seal(nextNonce(counter++), chunk)
            out.write(encryptedLength)
            out.write(encryptedPayload)
            position += size
        }
        out.flush()
    }
}

internal class ShadowsocksInputStream(
    private val input: InputStream,
    masterKey: ByteArray,
    private val saltSize: Int,
    private val method: String
) : InputStream() {
    private var cipher: AeadCipher? = null
    private var counter = 0L
    private var buffer = ByteArray(0)
    private var position = 0
    private val master = masterKey

    private fun ensureCipher() {
        if (cipher != null) return
        val salt = ByteArray(saltSize)
        Net.readFully(input, salt)
        cipher = AeadCipher(method, Net.hkdfSha1(master, salt, "ss-subkey".toByteArray(), master.size))
    }

    private fun fill() {
        if (position < buffer.size) return
        ensureCipher()
        val aead = cipher ?: return
        val tag = 16
        val encLength = ByteArray(2 + tag)
        Net.readFully(input, encLength)
        val lengthBytes = aead.open(nextNonce(counter++), encLength)
        val size = IpPacket.u16(lengthBytes, 0)
        if (size <= 0 || size > 0x3fff + tag) throw IOException("Invalid Shadowsocks chunk size: $size")
        val encPayload = ByteArray(size + tag)
        Net.readFully(input, encPayload)
        buffer = aead.open(nextNonce(counter++), encPayload)
        position = 0
    }

    override fun read(): Int {
        fill()
        if (position >= buffer.size) return -1
        return buffer[position++].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        fill()
        if (position >= buffer.size) return -1
        val n = minOf(len, buffer.size - position)
        System.arraycopy(buffer, position, b, off, n)
        position += n
        return n
    }
}

/** Minimal RFC 6455 client used by Trojan/VLESS WebSocket transports. */
object WebSocket {
    fun wrap(
        socket: Socket,
        input: InputStream,
        output: OutputStream,
        host: String,
        path: String,
        hostHeader: String
    ): Pair<InputStream, OutputStream> {
        val keyBytes = ByteArray(16).also { Net.random.nextBytes(it) }
        val key = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
        val effectiveHost = hostHeader.ifBlank { host }
        val request = "GET ${if (path.startsWith("/")) path else "/$path"} HTTP/1.1\r\n" +
            "Host: $effectiveHost\r\n" +
            "Upgrade: websocket\r\nConnection: Upgrade\r\n" +
            "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n"
        output.write(request.toByteArray(Charsets.US_ASCII))
        output.flush()
        val pushback = if (input is PushbackInputStream) input else PushbackInputStream(input, 8192)
        val header = ByteArrayOutputStream()
        var state = 0
        while (state < 4) {
            val c = pushback.read()
            if (c < 0) throw EOFException("WebSocket server closed during handshake")
            header.write(c)
            state = when {
                c == '\r'.code && state == 0 -> 1
                c == '\n'.code && state == 1 -> 2
                c == '\r'.code && state == 2 -> 3
                c == '\n'.code && state == 3 -> 4
                c == '\r'.code -> 1
                else -> 0
            }
        }
        val first = header.toString("US-ASCII").lines().firstOrNull() ?: ""
        if (!first.contains(" 101 ")) throw DialException("WebSocket upgrade rejected: ${Redaction.redact(first)}")
        return WsInputStream(pushback) to WsOutputStream(output)
    }
}

internal class WsInputStream(private val input: InputStream) : InputStream() {
    private var payload = ByteArray(0)
    private var position = 0

    private fun fill() {
        if (position < payload.size) return
        val head = ByteArray(2)
        Net.readFully(input, head)
        val opcode = head[0].toInt() and 0x0f
        val masked = (head[1].toInt() and 0x80) != 0
        var length = (head[1].toInt() and 0x7f).toLong()
        if (length == 126L) { val ext = ByteArray(2); Net.readFully(input, ext); length = IpPacket.u16(ext, 0).toLong() }
        else if (length == 127L) {
            val ext = ByteArray(8); Net.readFully(input, ext)
            length = (0..7).fold(0L) { acc, i -> (acc shl 8) or (ext[i].toLong() and 0xff) }
        }
        if (length > 16 * 1024 * 1024) throw IOException("WebSocket frame too large")
        val mask = if (masked) ByteArray(4).also { Net.readFully(input, it) } else null
        val data = ByteArray(length.toInt())
        Net.readFully(input, data)
        if (mask != null) for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
        when (opcode) {
            0x1, 0x2, 0x0 -> { payload = data; position = 0 }
            0x8 -> throw EOFException("WebSocket closed by peer")
            0x9, 0xA -> fill() // ping/pong: skip control frames
            else -> fill()
        }
    }

    override fun read(): Int { fill(); return if (position >= payload.size) -1 else payload[position++].toInt() and 0xff }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        fill()
        if (position >= payload.size) return -1
        val n = minOf(len, payload.size - position)
        System.arraycopy(payload, position, b, off, n)
        position += n
        return n
    }
}

internal class WsOutputStream(private val out: OutputStream) : OutputStream() {
    override fun write(b: Int) = write(byteArrayOf(b.toByte()))
    override fun write(data: ByteArray, offset: Int, length: Int) {
        val payload = data.copyOfRange(offset, offset + length)
        val header = when {
            payload.size < 126 -> byteArrayOf(0x82.toByte(), (0x80 or payload.size).toByte())
            payload.size < 65536 -> byteArrayOf(0x82.toByte(), 0xfe.toByte(), (payload.size ushr 8).toByte(), payload.size.toByte())
            else -> byteArrayOf(0x82.toByte(), 0xff.toByte()) + ByteArray(8).also { v ->
                var n = payload.size.toLong()
                for (i in 7 downTo 0) { v[i] = (n and 0xff).toByte(); n = n ushr 8 }
            }
        }
        val mask = ByteArray(4).also { Net.random.nextBytes(it) }
        val masked = ByteArray(payload.size) { i -> (payload[i].toInt() xor mask[i % 4].toInt()).toByte() }
        out.write(header)
        out.write(mask)
        out.write(masked)
        out.flush()
    }
}
