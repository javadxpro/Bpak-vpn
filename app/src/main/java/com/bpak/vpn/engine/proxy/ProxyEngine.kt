package com.bpak.vpn.engine.proxy

import android.content.Context
import android.os.ParcelFileDescriptor
import com.bpak.vpn.core.*
import com.bpak.vpn.engine.*
import com.bpak.vpn.engine.dial.*
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Bundled, fully in-process TUN engine.
 *
 * Implements a small tun2socks TCP relay: IPv4/IPv6 packets are read from the
 * single VpnService TUN fd, TCP flows are terminated locally and forwarded to
 * the selected upstream proxy through protected sockets, and DNS queries sent
 * to the virtual DNS address are answered by [DnsResolver].
 *
 * Known, documented limits: no general UDP relay (non-DNS UDP is dropped), no
 * QUIC/HTTP3, no REALITY/XTLS, and only the AEAD Shadowsocks methods listed in
 * the dialer. Those protocols are routed to libbox when it is installed.
 */
class ProxyEngine(private val context: Context) : VpnEngine {
    override val id: EngineId = EngineId.KOTLIN_PROXY
    override val displayName: String = "Bundled Kotlin TUN engine"

    private val running = AtomicBoolean(false)
    private val writerLock = Any()
    private val flows = ConcurrentHashMap<String, TcpFlow>()
    private var executor = Executors.newCachedThreadPool()
    private var tun: ParcelFileDescriptor? = null
    private var request: EngineRequest? = null
    private var callback: EngineCallback? = null
    private var dialer: Dialer = DirectDialer
    private var output: FileOutputStream? = null
    private val down = AtomicLong(0)
    private val up = AtomicLong(0)
    private val dropped = AtomicLong(0)
    private var dnsIp: ByteArray = IpPacket.parseIpv4Address("10.126.126.2")!!
    private var lastUdpLog = 0L

    override fun isAvailable(context: Context): Boolean = true

    override fun start(request: EngineRequest, callback: EngineCallback) {
        this.request = request
        this.callback = callback
        val fd = request.tun ?: throw IllegalStateException("Bundled engine requires a TUN fd")
        this.tun = fd
        running.set(true)
        dnsIp = IpPacket.parseIpv4Address(request.plan.dnsServers.firstOrNull() ?: "10.126.126.2")
            ?: IpPacket.parseIpv4Address("10.126.126.2")!!
        dialer = DialerFactory.forProfile(request.profile, dialContext())
        output = FileOutputStream(fd.fileDescriptor)

        Thread({ readLoop() }, "bpak-tun-reader").apply { isDaemon = true }.start()
        executor.submit {
            // A tunnel is only reported as CONNECTED after a real TCP connection
            // through the upstream proxy succeeds. This is an actual handshake
            // check, not a timer or a UI state change.
            val probeTargets = listOf(
                Target(request.dns.servers.firstOrNull() ?: "1.1.1.1", 443),
                Target("8.8.8.8", 443),
                Target("1.0.0.1", 443)
            )
            var failure: Throwable? = null
            for (target in probeTargets) {
                try {
                    val result = dialer.connect(target, dialContext(timeout = 8_000))
                    result.close()
                    callback.onLog(id, "Handshake probe succeeded via ${request.profile.protocol.display} to ${target.host}:${target.port}")
                    callback.onReady(id, "TUN established; upstream handshake verified")
                    return@submit
                } catch (e: Throwable) {
                    failure = e
                }
            }
            if (running.get()) {
                callback.onFailed(id, "Upstream handshake failed for all probe targets: ${failure?.javaClass?.simpleName}: " +
                    Redaction.redact(failure?.message ?: "unknown error"), failure)
            }
        }
    }

    private fun dialContext(timeout: Int = 15_000): DialContext = DialContext(
        profile = request!!.profile,
        protect = request!!.protect,
        timeoutMs = timeout,
        onLog = { message -> callback?.onLog(id, message) }
    )

    private fun readLoop() {
        val fd = tun ?: return
        val input = FileInputStream(fd.fileDescriptor)
        val buffer = ByteArray(32767)
        try {
            while (running.get()) {
                val length = try { input.read(buffer) } catch (e: Exception) { break }
                if (length <= 0) continue
                up.addAndGet(length.toLong())
                try {
                    handlePacket(buffer, length)
                } catch (e: Throwable) {
                    callback?.onLog(id, "Dropped malformed packet: ${e.javaClass.simpleName}")
                    dropped.incrementAndGet()
                }
            }
        } finally {
            if (running.getAndSet(false)) callback?.onClosed(id)
        }
    }

    private fun handlePacket(raw: ByteArray, length: Int) {
        val version = (raw[0].toInt() ushr 4) and 0xf
        if (version == 4) {
            val ip = IpPacket.parseIpv4(raw, length) ?: return
            val payloadOffset = ip.payloadOffset
            val payloadLength = ip.payloadLength
            when (ip.protocol) {
                IpPacket.TCP -> {
                    val tcp = IpPacket.parseTcp(raw, payloadOffset, payloadLength) ?: return
                    handleTcp(ip.source, ip.destination, tcp.sourcePort, tcp.destinationPort, raw, tcp, ipv6 = false)
                }
                IpPacket.UDP -> {
                    val udp = IpPacket.parseUdp(raw, payloadOffset, payloadLength) ?: return
                    val payload = raw.copyOfRange(udp.payloadOffset, udp.payloadOffset + udp.payloadLength)
                    handleUdp(ip.source, ip.destination, udp.sourcePort, udp.destinationPort, payload, ipv6 = false)
                }
                else -> dropped.incrementAndGet()
            }
        } else if (version == 6) {
            if (length < 40) return
            val nextHeader = raw[6].toInt() and 0xff
            val payloadLength = IpPacket.u16(raw, 4)
            val src = raw.copyOfRange(8, 24)
            val dst = raw.copyOfRange(24, 40)
            when (nextHeader) {
                IpPacket.TCP -> {
                    val tcp = IpPacket.parseTcp(raw, 40, payloadLength) ?: return
                    handleTcp(src, dst, tcp.sourcePort, tcp.destinationPort, raw, tcp, ipv6 = true)
                }
                IpPacket.UDP -> {
                    val udp = IpPacket.parseUdp(raw, 40, payloadLength) ?: return
                    val payload = raw.copyOfRange(udp.payloadOffset, udp.payloadOffset + udp.payloadLength)
                    handleUdp(src, dst, udp.sourcePort, udp.destinationPort, payload, ipv6 = true)
                }
                else -> dropped.incrementAndGet()
            }
        } else dropped.incrementAndGet()
    }

    private fun handleTcp(
        src: ByteArray, dst: ByteArray, srcPort: Int, dstPort: Int,
        raw: ByteArray, tcp: TcpHeader, ipv6: Boolean
    ) {
        val key = flowKey(src, dst, srcPort, dstPort)
        val syn = (tcp.flags and IpPacket.SYN) != 0
        val ack = (tcp.flags and IpPacket.ACK) != 0
        val rst = (tcp.flags and IpPacket.RST) != 0
        val fin = (tcp.flags and IpPacket.FIN) != 0

        if (syn && !ack) {
            val previous = flows.remove(key)
            previous?.close()
            val flow = TcpFlow(key, src, dst, srcPort, dstPort, ipv6,
                theirSeq = (tcp.seq + 1) and 0xffffffffL,
                ourSeq = (kotlin.random.Random.nextLong(0, 1L shl 31)))
            flows[key] = flow
            sendTcp(flow, IpPacket.SYN or IpPacket.ACK, ByteArray(0), advance = 1)
            val target = Target(if (ipv6) IpPacket.ipv6Text(dst) else IpPacket.ipv4Text(dst), dstPort)
            executor.submit {
                try {
                    val result = dialer.connect(target, dialContext())
                    if (!running.get()) { result.close(); return@submit }
                    flow.attach(result)
                    callback?.onLog(id, "TCP flow opened to ${target.host}:${target.port}")
                    pumpUpstream(flow)
                } catch (e: Throwable) {
                    if (running.get()) {
                        callback?.onLog(id, "TCP flow to ${target.host}:${target.port} failed: ${Redaction.redact(e.message ?: e.javaClass.simpleName)}")
                        sendRst(flow)
                        flows.remove(key, flow)
                        flow.close()
                    }
                }
            }
            return
        }

        val flow = flows[key] ?: run { sendRstFor(src, dst, srcPort, dstPort, tcp, ipv6); return }
        if (rst) {
            flows.remove(key, flow)
            flow.close()
            return
        }
        val payload = if (tcp.payloadLength > 0)
            raw.copyOfRange(tcp.payloadOffset, tcp.payloadOffset + tcp.payloadLength) else ByteArray(0)
        if (payload.isNotEmpty()) {
            if (tcp.seq < flow.theirSeq) {
                sendAck(flow)
            } else {
                flow.theirSeq = (tcp.seq + payload.size) and 0xffffffffL
                flow.send(payload)
                sendAck(flow)
            }
        }
        if (fin) {
            flow.theirSeq = (flow.theirSeq + 1) and 0xffffffffL
            flow.closeWrite()
            sendAck(flow)
            sendFin(flow)
            flows.remove(key, flow)
        }
    }

    private fun pumpUpstream(flow: TcpFlow) {
        val buffer = ByteArray(8192)
        try {
            while (running.get() && !flow.closed) {
                val input = flow.input() ?: break
                val n = try { input.read(buffer) } catch (e: Exception) { break }
                if (n <= 0) break
                var offset = 0
                while (offset < n && running.get()) {
                    val size = minOf(1400, n - offset)
                    sendTcp(flow, IpPacket.ACK or IpPacket.PSH, buffer.copyOfRange(offset, offset + size), advance = size)
                    offset += size
                }
            }
        } finally {
            if (running.get() && !flow.finSent) sendFin(flow)
            flows.remove(flow.key, flow)
            flow.close()
        }
    }

    private fun handleUdp(src: ByteArray, dst: ByteArray, srcPort: Int, dstPort: Int, payload: ByteArray, ipv6: Boolean) {
        val isDns = dstPort == 53 && (dst.contentEquals(dnsIp) || (!ipv6 && IpPacket.ipv4Text(dst).startsWith("10.126.126.")))
        if (!isDns) {
            dropped.incrementAndGet()
            val now = System.currentTimeMillis()
            if (now - lastUdpLog > 10_000L) {
                lastUdpLog = now
                callback?.onLog(id, "Non-DNS UDP is not relayed by the bundled engine (${dropped.get()} packets dropped)")
            }
            return
        }
        val query = DnsMessage.parseQuery(payload)
        if (query == null) {
            dropped.incrementAndGet()
            return
        }
        val req = request ?: return
        executor.submit {
            val response = DnsResolver.resolve(
                query.raw, req.dns, req.protect, req.protectDatagram,
                timeoutMs = minOf(req.network.connectTimeoutMs.toInt(), 8_000)
            ) ?: DnsMessage.buildServFail(query)
            val packet = if (ipv6) IpPacket.buildIpv6Udp(dst, src, 53, srcPort, response)
            else IpPacket.buildIpv4Udp(dst, src, 53, srcPort, response)
            writePacket(packet)
            callback?.onLog(id, "DNS ${query.qtype} ${Redaction.redact(query.name)} -> ${if (response.size > 12) "answer" else "error"}")
        }
    }

    private fun sendTcp(flow: TcpFlow, flags: Int, payload: ByteArray, advance: Int = payload.size) {
        val packet = if (flow.ipv6)
            IpPacket.buildIpv6Tcp(flow.dst, flow.src, flow.dstPort, flow.srcPort, flow.ourSeq, flow.theirSeq, flags, payload)
        else
            IpPacket.buildIpv4Tcp(flow.dst, flow.src, flow.dstPort, flow.srcPort, flow.ourSeq, flow.theirSeq, flags, payload)
        writePacket(packet)
        flow.ourSeq = (flow.ourSeq + advance) and 0xffffffffL
    }

    private fun sendAck(flow: TcpFlow) = sendTcp(flow, IpPacket.ACK, ByteArray(0))

    private fun sendFin(flow: TcpFlow) {
        if (flow.finSent) return
        flow.finSent = true
        sendTcp(flow, IpPacket.FIN or IpPacket.ACK, ByteArray(0), advance = 1)
    }

    private fun sendRst(flow: TcpFlow) = sendTcp(flow, IpPacket.RST or IpPacket.ACK, ByteArray(0))

    private fun sendRstFor(src: ByteArray, dst: ByteArray, srcPort: Int, dstPort: Int, tcp: TcpHeader, ipv6: Boolean) {
        val packet = if (ipv6)
            IpPacket.buildIpv6Tcp(dst, src, dstPort, srcPort, 0, (tcp.seq + 1) and 0xffffffffL, IpPacket.RST or IpPacket.ACK)
        else
            IpPacket.buildIpv4Tcp(dst, src, dstPort, srcPort, 0, (tcp.seq + 1) and 0xffffffffL, IpPacket.RST or IpPacket.ACK)
        writePacket(packet)
    }

    private fun writePacket(packet: ByteArray) {
        synchronized(writerLock) {
            val out = output ?: return
            try {
                out.write(packet)
                out.flush()
                down.addAndGet(packet.size.toLong())
            } catch (e: Exception) {
                if (running.get()) callback?.onLog(id, "TUN write failed: ${e.javaClass.simpleName}")
            }
        }
    }

    override fun stop() {
        if (!running.getAndSet(false)) return
        callback?.onLog(id, "Stopping bundled engine")
        flows.values.forEach { runCatching { it.close() } }
        flows.clear()
        runCatching { output?.close() }
        runCatching { tun?.close() }
        executor.shutdownNow()
        callback?.onClosed(id)
    }

    override fun stats(): EngineStats = EngineStats(down.get(), up.get(), dropped.get())

    private fun ipText(address: ByteArray): String =
        if (address.size == 4) IpPacket.ipv4Text(address) else IpPacket.ipv6Text(address)

    private fun flowKey(src: ByteArray, dst: ByteArray, srcPort: Int, dstPort: Int): String =
        "${ipText(src)}:${ipText(dst)}:$srcPort:$dstPort"

    private inner class TcpFlow(
        val key: String, val src: ByteArray, val dst: ByteArray,
        val srcPort: Int, val dstPort: Int, val ipv6: Boolean,
        @Volatile var theirSeq: Long, @Volatile var ourSeq: Long
    ) {
        @Volatile var closed = false
        @Volatile var finSent = false
        @Volatile private var attached: DialResult? = null
        private val pending = ArrayList<ByteArray>()
        private val lock = Any()

        fun attach(result: DialResult) = synchronized(lock) {
            if (closed) { result.close(); return }
            attached = result
            pending.forEach { runCatching { result.output.write(it); result.output.flush() } }
            pending.clear()
        }

        fun send(data: ByteArray) = synchronized(lock) {
            val r = attached
            if (r == null) pending += data
            else runCatching { r.output.write(data); r.output.flush() }
        }

        fun input(): java.io.InputStream? = synchronized(lock) { attached?.input }
        fun closeWrite() = synchronized(lock) { attached?.socket?.runCatching { shutdownOutput() } }

        fun close() {
            closed = true
            synchronized(lock) { runCatching { attached?.close() }; attached = null; pending.clear() }
        }
    }
}
