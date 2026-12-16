package com.bpak.vpn.engine

import android.content.Context
import android.os.ParcelFileDescriptor
import com.bpak.vpn.core.*
import java.net.DatagramSocket
import java.net.Socket

data class EngineRequest(
    val profile: VpnProfile,
    val tun: ParcelFileDescriptor,
    val plan: VpnRoutePlan,
    val dns: DnsSettings,
    val network: NetworkSettings,
    val singBoxOptions: SingBoxConfig.Options,
    val protect: (Socket) -> Boolean,
    val protectDatagram: (DatagramSocket) -> Boolean,
    val protectFd: (Int) -> Boolean
)

interface EngineCallback {
    fun onReady(engine: EngineId, detail: String)
    fun onFailed(engine: EngineId, reason: String, cause: Throwable?)
    fun onLog(engine: EngineId, message: String)
    fun onTraffic(downloadedBytes: Long, uploadedBytes: Long, droppedPackets: Long)
    fun onClosed(engine: EngineId)
}

data class EngineStats(val downBytes: Long = 0L, val upBytes: Long = 0L, val droppedPackets: Long = 0L)

/**
 * The single contract every engine must implement. The service owns the TUN
 * interface and the VPN permission; an engine only owns its own I/O and threads.
 */
interface VpnEngine {
    val id: EngineId
    val displayName: String
    fun isAvailable(context: Context): Boolean
    fun start(request: EngineRequest, callback: EngineCallback)
    fun stop()
    fun stats(): EngineStats
}

object EngineRegistry {
    private val engines = LinkedHashMap<EngineId, (Context) -> VpnEngine>()

    fun register(id: EngineId, factory: (Context) -> VpnEngine) { engines[id] = factory }

    fun buildAll(context: Context): Map<EngineId, VpnEngine> {
        if (engines.isEmpty()) {
            register(EngineId.KOTLIN_PROXY) { com.bpak.vpn.engine.proxy.ProxyEngine(it) }
            register(EngineId.LIBBOX) { com.bpak.vpn.engine.libbox.LibboxEngine(it) }
        }
        return engines.mapValues { (_, factory) -> factory(context) }.filterValues { it.isAvailable(context) }
    }
}
