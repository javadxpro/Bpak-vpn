package com.bpak.vpn.util

import com.bpak.vpn.core.ConnectionState
import com.bpak.vpn.core.EngineId
import com.bpak.vpn.core.VpnProfile
import java.util.concurrent.CopyOnWriteArrayList

data class VpnSnapshot(
    val state: ConnectionState = ConnectionState.DISCONNECTED,
    val profileId: String = "",
    val profileName: String = "",
    val server: String = "",
    val protocol: String = "",
    val engine: EngineId? = null,
    val connectedSince: Long = 0L,
    val downBytes: Long = 0L,
    val upBytes: Long = 0L,
    val downSpeed: Long = 0L,
    val upSpeed: Long = 0L,
    val lastError: String = "",
    val tunInterface: String = "",
    val latencyMs: Long = -1L,
    val droppedPackets: Long = 0L,
    val speedHistory: List<Long> = emptyList()
) {
    val isActive: Boolean get() = state == ConnectionState.CONNECTED || state == ConnectionState.HANDSHAKING ||
        state == ConnectionState.STARTING_TUN || state == ConnectionState.RECONNECTING
}

object StateBus {
    @Volatile private var current = VpnSnapshot()
    private val listeners = CopyOnWriteArrayList<(VpnSnapshot) -> Unit>()

    fun get(): VpnSnapshot = current
    fun update(block: VpnSnapshot.() -> VpnSnapshot) {
        val next = current.block()
        current = next
        listeners.forEach { runCatching { it(next) } }
    }
    fun addListener(listener: (VpnSnapshot) -> Unit) {
        listeners.add(listener)
        listener(current)
    }
    fun removeListener(listener: (VpnSnapshot) -> Unit) { listeners.remove(listener) }
}
