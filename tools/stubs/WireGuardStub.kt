// Local type-check stubs only. The real implementation is the pinned Maven AAR.
package com.wireguard.android.backend

import android.content.Context
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue

class GoBackend(private val context: Context) {
    fun setState(tunnel: Tunnel, state: Tunnel.State, config: com.wireguard.config.Config?): Tunnel.State = state
    fun getStatistics(tunnel: Tunnel): Statistics = Statistics()
    fun getVersion(): String = "stub"

    open class VpnService : android.net.VpnService() {
        open fun getBuilder(): android.net.VpnService.Builder = Builder()
        override fun onCreate() { super.onCreate() }
    }

    // Mirrors the private static future so the reflection helper type-checks.
    private class GhettoCompletableFuture<V> {
        private val completion = LinkedBlockingQueue<V>(1)
        private val result = FutureTask<V> { completion.peek() as V }
        fun complete(value: V): Boolean { val ok = completion.offer(value); if (ok) result.run(); return ok }
        fun get(): V = result.get()
        fun isDone(): Boolean = !completion.isEmpty()
        fun newIncompleteFuture(): GhettoCompletableFuture<V> = GhettoCompletableFuture()
    }
}

interface Tunnel {
    fun getName(): String
    fun onStateChange(newState: State)
    enum class State { DOWN, TOGGLE, UP }
}

class Statistics {
    data class PeerStats(val rxBytes: Long, val txBytes: Long, val latestHandshakeEpochMillis: Long)
    fun totalRx(): Long = 0L
    fun totalTx(): Long = 0L
    fun peers(): Array<Key> = emptyArray()
    fun peer(key: Key): PeerStats? = null
}

class Key
