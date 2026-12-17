package com.bpak.vpn.engine.wireguard

import android.content.Context
import com.bpak.vpn.core.*
import com.bpak.vpn.engine.*
import com.bpak.vpn.util.LogBus
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Statistics
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import com.wireguard.config.Interface
import java.io.ByteArrayInputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * WireGuard engine backed by the official Apache-2.0
 * `com.wireguard.android:tunnel` AAR (wireguard-go userspace implementation).
 *
 * Single-service integration: [com.bpak.vpn.service.UnifiedVpnService] extends
 * the AAR's public `GoBackend.VpnService`. Its `onCreate()` completes the
 * backend's private static future before any connection is started, so
 * `GoBackend.setState()` reuses *our* service and its Builder rather than
 * starting the library's own service. The AAR's own service is removed from the
 * merged manifest with `tools:node="remove"`. The backend therefore owns the TUN
 * fd and UDP socket for this engine; [EngineRequest.tun] is null.
 *
 * Threading: `GoBackend.setStateInternal()` resolves peer hostnames with
 * `InetAddress.getAllByName()` inside `InetEndpoint.getResolved()`. Android
 * throws `NetworkOnMainThreadException` for that DNS work, so every backend
 * call runs on a dedicated single-thread executor. Statistics are sampled on
 * that same executor and exposed through a cached, volatile [EngineStats].
 */
class WireGuardEngine(private val context: Context) : VpnEngine {
    override val id: EngineId = EngineId.WIREGUARD_TUNNEL
    override val displayName: String = "WireGuard tunnel (wireguard-go)"

    private val executor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "bpak-wireguard").apply { isDaemon = true }
        }
    private val generation = AtomicLong(0L)

    @Volatile private var backend: GoBackend? = null
    @Volatile private var tunnel: Tunnel? = null
    @Volatile private var running = false
    @Volatile private var lastStats = EngineStats()
    @Volatile private var statsTask: ScheduledFuture<*>? = null

    override fun isAvailable(context: Context): Boolean = try {
        Class.forName("com.wireguard.android.backend.GoBackend")
        Class.forName("com.wireguard.config.Config")
        true
    } catch (e: Throwable) {
        false
    }

    override fun start(request: EngineRequest, callback: EngineCallback) {
        val config = try {
            buildConfig(request)
        } catch (e: Exception) {
            callback.onFailed(id, "WireGuard configuration error: ${Redaction.redact(e.message ?: e.javaClass.simpleName)}", e)
            return
        }
        val myGen = generation.incrementAndGet()
        running = false
        statsTask?.cancel(false)
        statsTask = null
        executor.submit {
            if (myGen != generation.get()) return@submit
            try {
                val backend = GoBackend(context)
                val tunnel = object : Tunnel {
                    override fun getName(): String = "bpak"
                    override fun onStateChange(newState: Tunnel.State) {
                        LogBus.d(id.display, "WireGuard state -> $newState")
                    }
                }
                this.backend = backend
                this.tunnel = tunnel
                val state = backend.setState(tunnel, Tunnel.State.UP, config)
                if (myGen != generation.get()) {
                    // A newer connect/disconnect superseded this start; tear down.
                    withoutStoppingService { backend.setState(tunnel, Tunnel.State.DOWN, null) }
                    return@submit
                }
                if (state == Tunnel.State.UP) {
                    running = true
                    lastStats = EngineStats()
                    scheduleStats(myGen)
                    callback.onReady(id, "WireGuard tunnel established with com.wireguard.android:tunnel 1.0.20250531")
                } else {
                    callback.onFailed(id, "WireGuard backend returned $state instead of UP", null)
                }
            } catch (e: Throwable) {
                if (myGen == generation.get()) {
                    running = false
                    callback.onFailed(id, "WireGuard start failed: ${Redaction.redact(e.message ?: e.javaClass.simpleName)}", e)
                }
            }
        }
    }

    override fun stop() {
        generation.incrementAndGet()
        running = false
        statsTask?.cancel(false)
        statsTask = null
        executor.submit {
            val b = backend ?: return@submit
            val t = tunnel ?: return@submit
            try {
                withoutStoppingService { b.setState(t, Tunnel.State.DOWN, null) }
            } catch (e: Exception) {
                LogBus.w(id.display, "WireGuard shutdown reported ${e.javaClass.simpleName}")
            }
            lastStats = EngineStats()
        }
    }

    override fun stats(): EngineStats = lastStats

    override fun shutdown() {
        generation.incrementAndGet()
        running = false
        statsTask?.cancel(false)
        statsTask = null
        executor.shutdownNow()
    }

    private fun scheduleStats(myGen: Long) {
        statsTask?.cancel(false)
        statsTask = executor.scheduleAtFixedRate({
            if (!running || myGen != generation.get()) return@scheduleAtFixedRate
            val b = backend ?: return@scheduleAtFixedRate
            val t = tunnel ?: return@scheduleAtFixedRate
            try {
                val s: Statistics = b.getStatistics(t)
                lastStats = EngineStats(s.totalRx(), s.totalTx(), 0L)
            } catch (e: Exception) {
                // Keep the periodic task alive; a transient native read failure
                // simply leaves the previously cached counters in place.
            }
        }, 1L, 1L, TimeUnit.SECONDS)
    }

    /**
     * Rebuilds the immutable WireGuard [Config] so the app-level per-app split
     * tunnelling policy applies to this engine too. All original interface/peer
     * fields are preserved; only included/excluded package sets are replaced.
     * Address, DNS, MTU and routes come from the wg.conf itself, because
     * GoBackend builds the TUN from the parsed Config.
     */
    private fun buildConfig(request: EngineRequest): Config {
        val parsed = Config.parse(ByteArrayInputStream(request.profile.raw.toByteArray(Charsets.UTF_8)))
        val original = parsed.getInterface()
        val iface = Interface.Builder()
            .addAddresses(original.addresses)
            .addDnsServers(original.dnsServers)
            .addDnsSearchDomains(original.dnsSearchDomains)
            .setKeyPair(original.keyPair)
        original.listenPort.orElse(null)?.let { iface.setListenPort(it) }
        original.mtu.orElse(null)?.let { iface.setMtu(it) }
        request.plan.allowedApplications.forEach { iface.includeApplication(it) }
        request.plan.disallowedApplications.forEach { iface.excludeApplication(it) }
        return Config.Builder()
            .setInterface(iface.build())
            .addPeers(parsed.peers)
            .build()
    }

    /**
     * `GoBackend.setState(..., DOWN, ...)` calls `stopSelf()` on whichever
     * VpnService completed its private static future. Swapping in an incomplete
     * future for the duration of that call makes the TimeoutException branch
     * fire instead, so our coordinated service survives disconnect/reconnect.
     * The completed future is restored immediately afterwards. If reflection
     * ever fails (e.g. a renamed field after minification), the block still
     * runs once and the service's own lifecycle handles the rest.
     */
    private fun <T> withoutStoppingService(block: () -> T): T {
        val field = try {
            GoBackend::class.java.getDeclaredField("vpnService").apply { isAccessible = true }
        } catch (e: Throwable) {
            LogBus.w(id.display, "Could not suppress GoBackend.stopSelf(); continuing")
            return block()
        }
        val original = try {
            field.get(null)
        } catch (e: Throwable) {
            null
        }
        if (original == null) {
            LogBus.w(id.display, "Could not suppress GoBackend.stopSelf(); continuing")
            return block()
        }
        val incomplete = try {
            val method = original.javaClass.getDeclaredMethod("newIncompleteFuture").apply { isAccessible = true }
            method.invoke(original)
        } catch (e: Throwable) {
            LogBus.w(id.display, "Could not suppress GoBackend.stopSelf(); continuing")
            return block()
        }
        try {
            field.set(null, incomplete)
        } catch (e: Throwable) {
            LogBus.w(id.display, "Could not suppress GoBackend.stopSelf(); continuing")
            return block()
        }
        return try {
            block()
        } finally {
            try {
                field.set(null, original)
            } catch (e: Throwable) {
                LogBus.w(id.display, "Could not restore GoBackend future")
            }
        }
    }
}
