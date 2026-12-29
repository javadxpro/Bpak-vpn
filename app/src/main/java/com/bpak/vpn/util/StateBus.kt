package com.bpak.vpn.util

import android.os.Handler
import android.os.Looper
import com.bpak.vpn.core.ConnectionState
import com.bpak.vpn.core.EngineId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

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

/**
 * Process-local VPN state. Producers may run on tunnel/engine threads, but listeners are always
 * called on the Android main thread so view code never races or writes from a worker thread.
 */
object StateBus {
    @Volatile private var current = VpnSnapshot()
    private val listeners = CopyOnWriteArrayList<(VpnSnapshot) -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val notificationQueued = AtomicBoolean(false)
    private val lock = Any()

    fun get(): VpnSnapshot = current

    fun update(block: VpnSnapshot.() -> VpnSnapshot) {
        synchronized(lock) {
            current = current.block()
        }
        notifyListeners()
    }

    fun addListener(listener: (VpnSnapshot) -> Unit) {
        listeners.addIfAbsent(listener)
        notifyListeners()
    }

    fun removeListener(listener: (VpnSnapshot) -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        if (notificationQueued.compareAndSet(false, true)) {
            mainHandler.postDelayed({
                notificationQueued.set(false)
                notifyOnMainThread()
            }, 50L)
        }
    }

    private fun notifyOnMainThread() {
        val snapshot = current
        listeners.forEach { listener -> runCatching { listener(snapshot) } }
    }
}
