package com.bpak.vpn.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import com.wireguard.android.backend.GoBackend
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.bpak.vpn.core.*
import com.bpak.vpn.data.ConnectionRecord
import com.bpak.vpn.data.Container
import com.bpak.vpn.engine.*
import com.bpak.vpn.ui.MainActivity
import com.bpak.vpn.util.LogBus
import com.bpak.vpn.util.StateBus
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/**
 * The single coordinated VPN service for the entire application.
 *
 * It owns the VPN permission, foreground notification, state machine,
 * monitoring and crash recovery. For the bundled Kotlin and optional libbox
 * engines it also builds the TUN and hands the fd through [EngineRequest].
 * The WireGuard engine is the one exception: this service extends the
 * WireGuard AAR's public `GoBackend.VpnService`, so `GoBackend` establishes the
 * TUN through this very instance. No second service is started; the AAR's own
 * service is removed from the merged manifest.
 */
class UnifiedVpnService : GoBackend.VpnService() {

    companion object {
        const val ACTION_CONNECT = "com.bpak.vpn.CONNECT"
        const val ACTION_DISCONNECT = "com.bpak.vpn.DISCONNECT"
        const val ACTION_RECONNECT = "com.bpak.vpn.RECONNECT"
        const val ACTION_PERMISSION_REQUIRED = "com.bpak.vpn.PERMISSION_REQUIRED"
        const val EXTRA_PROFILE_ID = "profile_id"
        private const val CHANNEL_ID = "bpak_vpn_status"
        private const val NOTIFICATION_ID = 4201

        fun connect(context: Context, profileId: String) {
            val intent = Intent(context, UnifiedVpnService::class.java).apply {
                action = ACTION_CONNECT
                putExtra(EXTRA_PROFILE_ID, profileId)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun disconnect(context: Context) {
            context.startService(Intent(context, UnifiedVpnService::class.java).apply { action = ACTION_DISCONNECT })
        }

        fun reconnect(context: Context, profileId: String) {
            val intent = Intent(context, UnifiedVpnService::class.java).apply {
                action = ACTION_RECONNECT
                putExtra(EXTRA_PROFILE_ID, profileId)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val background = Executors.newSingleThreadExecutor()
    private lateinit var engines: Map<EngineId, VpnEngine>
    private var activeEngine: VpnEngine? = null
    private var tun: ParcelFileDescriptor? = null
    private var profile: VpnProfile? = null
    private var stateMachine = ConnectionStateMachine()
    private var connectedSince = 0L
    private var lastDown = 0L
    private var lastUp = 0L
    private var lastSampleTime = 0L
    private val speedHistory = ArrayList<Long>()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var timeoutRunnable: Runnable? = null
    private var statsRunnable: Runnable? = null
    private var retryRunnable: Runnable? = null
    private var lastFailure = ""
    private var sessionStarted = 0L

    override fun onCreate() {
        super.onCreate()
        engines = EngineRegistry.buildAll(this)
        createChannel()
        startForegroundNotification("Starting VPN")
        LogBus.i("service", "Service created. Engines: " + engines.keys.joinToString { it.display })
        registerNetworkMonitor()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Completes GoBackend's static future again (harmless) and preserves
        // its always-on callback path. The future is already completed by
        // super.onCreate() before any connection can start.
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_CONNECT -> {
                val id = intent.getStringExtra(EXTRA_PROFILE_ID).orEmpty()
                if (id.isBlank()) {
                    Container.settings.selectedProfileId.let { selected ->
                        if (selected.isNotBlank()) connectInternal(selected) else permissionOrFailure("No profile selected")
                    }
                } else connectInternal(id)
            }
            ACTION_RECONNECT -> {
                val id = intent.getStringExtra(EXTRA_PROFILE_ID).orEmpty().ifBlank { profile?.id.orEmpty() }
                reconnectInternal(id)
            }
            ACTION_DISCONNECT -> stopTunnel(userInitiated = true, result = "Disconnected by user")
            ACTION_PERMISSION_REQUIRED -> permissionOrFailure("VPN permission required")
            else -> {
                // Always-on VPN / system restart: resume the last selected profile.
                val selected = Container.settings.selectedProfileId
                if (selected.isNotBlank()) connectInternal(selected)
            }
        }
        return START_STICKY
    }

    private fun permissionOrFailure(reason: String) {
        StateBus.update { copy(state = ConnectionState.FAILED, lastError = reason) }
        LogBus.w("service", reason)
        sendBroadcast(Intent(ACTION_PERMISSION_REQUIRED).setPackage(packageName))
    }

    private fun connectInternal(profileId: String) {
        val p = Container.profiles.byId(profileId)
        if (p == null) {
            permissionOrFailure("Selected configuration no longer exists")
            return
        }
        val validation = Validator.validate(p).filter { it.severity == Severity.ERROR }
        if (validation.isNotEmpty()) {
            permissionOrFailure("Configuration invalid: ${validation.first().message}")
            return
        }
        val selection = EngineSelector.select(p, engines.keys)
        if (selection is Selection.Unsupported) {
            permissionOrFailure(selection.reason)
            return
        }
        val engineId = (selection as Selection.Success).engine
        val engine = engines[engineId]
        if (engine == null) {
            permissionOrFailure("Engine ${engineId.display} is not installed")
            return
        }
        if (VpnService.prepare(this) != null) {
            permissionOrFailure("VPN permission has not been granted")
            return
        }
        profile = p
        Container.settings.selectedProfileId = p.id
        activeEngine?.stop()
        activeEngine = engine
        stateMachine = ConnectionStateMachine(
            maxAutoRetries = 3,
            autoReconnect = Container.settings.network().autoReconnect
        )
        stateMachine.on(ConnectionEvent.CONNECT_REQUESTED)
        stateMachine.on(ConnectionEvent.PERMISSION_GRANTED)
        StateBus.update {
            copy(
                state = ConnectionState.STARTING_TUN, profileId = p.id, profileName = p.name,
                server = p.address, protocol = p.protocol.display, engine = engineId,
                lastError = "", connectedSince = 0L, downBytes = 0L, upBytes = 0L,
                downSpeed = 0L, upSpeed = 0L, speedHistory = emptyList(), tunInterface = ""
            )
        }
        selection.warnings.forEach { LogBus.w("config", it.toString()) }
        startTunAndEngine(p, engine)
    }

    private fun startTunAndEngine(p: VpnProfile, engine: VpnEngine) {
        val routing = Container.settings.routing()
        val dns = Container.settings.dns()
        val network = Container.settings.network()
        val plan = RoutePlanner.plan(routing, dns, network)
        // WireGuard's GoBackend establishes the TUN itself through this very
        // service's Builder; all other engines receive the fd from us.
        val selfManagedTun = engine.id == EngineId.WIREGUARD_TUNNEL
        val fd = if (selfManagedTun) null else buildTun(plan, routing, network)
        if (!selfManagedTun && fd == null) {
            fail("VpnService.Builder.establish() returned null (another VPN may be active)")
            return
        }
        tun = fd
        stateMachine.on(ConnectionEvent.TUN_ESTABLISHED)
        sessionStarted = System.currentTimeMillis()
        val request = EngineRequest(
            profile = p, tun = fd, plan = plan, dns = dns, network = network,
            singBoxOptions = SingBoxConfig.Options(
                tunMtu = network.mtu, ipv6 = network.ipv6Enabled, dnsMode = dns.mode,
                dohUrl = dns.dohUrl, dotHost = dns.dotHost, dnsServers = dns.servers,
                includePackages = if (routing.mode == RoutingMode.INCLUDE_ONLY) routing.packages else emptySet(),
                excludePackages = if (routing.mode == RoutingMode.EXCLUDE) routing.packages else emptySet(),
                bypassLan = routing.bypassLan
            ),
            protect = { socket -> protect(socket) },
            protectDatagram = { datagram -> protect(datagram) },
            protectFd = { rawFd -> protect(rawFd) }
        )
        timeoutRunnable?.let { handler.removeCallbacks(it) }
        // WireGuard reports a peer-handshake timeout from its own stats loop,
        // which runs every 500 ms and enforces at least a 5 s timeout. Give that
        // engine callback a small grace period so this generic guard does not
        // mask its actionable handshake error at the same deadline.
        val startupTimeoutMs = if (engine.id == EngineId.WIREGUARD_TUNNEL) {
            network.connectTimeoutMs.coerceAtLeast(5_000L) + 2_000L
        } else network.connectTimeoutMs
        timeoutRunnable = Runnable {
            if (stateMachine.state != ConnectionState.CONNECTED) {
                fail("Connection timed out before the tunnel was established")
            }
        }.also { handler.postDelayed(it, startupTimeoutMs) }
        try {
            engine.start(request, engineCallback)
        } catch (e: Throwable) {
            fail("Engine initialisation threw ${e.javaClass.simpleName}: ${Redaction.redact(e.message ?: "")}")
        }
    }

    private fun buildTun(plan: VpnRoutePlan, routing: RoutingPolicy, network: NetworkSettings): ParcelFileDescriptor? {
        val builder = Builder().setSession("Bpak VPN")
        builder.setMtu(network.mtu)
        val intent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        builder.setConfigureIntent(intent)
        for (address in plan.addresses) {
            val prefix = address.substringAfter('/', "32").toIntOrNull() ?: 32
            builder.addAddress(address.substringBefore('/'), prefix)
        }
        val v4Routes = if (routing.bypassLan && network.allowLanBypass) {
            RoutePlanner.routesExcluding(routing.bypassLocalNetworks.filter { !it.contains(':') })
        } else listOf("0.0.0.0/0")
        for (route in v4Routes) {
            val prefix = route.substringAfter('/', "0").toIntOrNull() ?: 0
            builder.addRoute(route.substringBefore('/'), prefix)
        }
        if (network.ipv6Enabled) builder.addRoute("::", 0)
        for (dns in plan.dnsServers) builder.addDnsServer(dns)
        when (routing.mode) {
            RoutingMode.INCLUDE_ONLY -> plan.allowedApplications.forEach {
                runCatching { builder.addAllowedApplication(it) }.onFailure { LogBus.w("routing", "Cannot allow $it") }
            }
            RoutingMode.EXCLUDE -> plan.disallowedApplications.forEach {
                runCatching { builder.addDisallowedApplication(it) }.onFailure { LogBus.w("routing", "Cannot exclude $it") }
            }
            RoutingMode.ALL -> Unit
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
        return builder.establish()
    }

    private val engineCallback = object : EngineCallback {
        override fun onReady(engine: EngineId, detail: String) {
            handler.post {
                timeoutRunnable?.let { handler.removeCallbacks(it) }
                val transition = stateMachine.on(ConnectionEvent.ENGINE_READY)
                if (stateMachine.state != ConnectionState.CONNECTED) {
                    LogBus.w("service", "Unexpected ready transition: ${transition.action}")
                    return@post
                }
                connectedSince = System.currentTimeMillis()
                lastDown = 0L; lastUp = 0L; lastSampleTime = connectedSince
                speedHistory.clear()
                profile?.id?.takeIf { it.isNotBlank() }?.let { Container.settings.lastConnectedProfileId = it }
                StateBus.update {
                    copy(
                        state = ConnectionState.CONNECTED, engine = engine, lastError = "",
                        connectedSince = connectedSince,
                        tunInterface = if (engine == EngineId.WIREGUARD_TUNNEL)
                            "WireGuard TUN (managed by GoBackend)"
                        else "tun0 (fd ${tun?.fd ?: -1})"
                    )
                }
                LogBus.i("engine", "${engine.display}: $detail")
                updateNotification("Connected · ${profile?.name ?: "VPN"}")
                startStatsLoop()
                background.submit { measureLatency() }
            }
        }

        override fun onFailed(engine: EngineId, reason: String, cause: Throwable?) {
            handler.post { handleEngineFailure(reason) }
        }

        override fun onLog(engine: EngineId, message: String) {
            LogBus.d(engine.display, message)
        }

        override fun onTraffic(downloadedBytes: Long, uploadedBytes: Long, droppedPackets: Long) {
            StateBus.update { copy(downBytes = downloadedBytes, upBytes = uploadedBytes, droppedPackets = droppedPackets) }
        }

        override fun onClosed(engine: EngineId) {
            LogBus.i("engine", "${engine.display} closed")
        }
    }

    private fun handleEngineFailure(reason: String) {
        timeoutRunnable?.let { handler.removeCallbacks(it) }
        timeoutRunnable = null
        lastFailure = reason
        LogBus.e("engine", reason)
        val transition = stateMachine.on(ConnectionEvent.ENGINE_FAILED)
        when (transition.action) {
            ConnectionAction.WAIT_RETRY -> {
                StateBus.update { copy(state = ConnectionState.RECONNECTING, lastError = reason) }
                updateNotification("Reconnecting")
                retryRunnable?.let { handler.removeCallbacks(it) }
                retryRunnable = Runnable {
                    val p = profile ?: return@Runnable
                    val engine = activeEngine ?: return@Runnable
                    activeEngine?.stop()
                    closeTun()
                    LogBus.i("service", "Automatic reconnection attempt (${stateMachine.retries})")
                    startTunAndEngine(p, engine)
                }.also { handler.postDelayed(it, transition.retryDelayMs) }
            }
            ConnectionAction.NOTIFY_FAILED -> {
                StateBus.update { copy(state = ConnectionState.FAILED, lastError = reason) }
                updateNotification("Connection failed")
                if (Container.settings.network().killSwitch) {
                    // Best-effort kill switch: keep the TUN established but stop relaying.
                    // Android's system-level "Block connections without VPN" is stronger.
                    LogBus.w("security", "Kill switch engaged: tunnel left up with no packet forwarding")
                } else stopTunnel(userInitiated = false, result = reason)
            }
            else -> Unit
        }
    }

    private fun fail(message: String) {
        timeoutRunnable?.let { handler.removeCallbacks(it) }
        handleEngineFailure(message)
    }

    private fun reconnectInternal(profileId: String) {
        stopTunnel(userInitiated = false, result = "Reconnecting", recordHistory = false)
        connectInternal(profileId.ifBlank { Container.settings.selectedProfileId })
    }

    private fun stopTunnel(userInitiated: Boolean, result: String, recordHistory: Boolean = true) {
        timeoutRunnable?.let { handler.removeCallbacks(it) }
        retryRunnable?.let { handler.removeCallbacks(it) }
        statsRunnable?.let { handler.removeCallbacks(it) }
        val engine = activeEngine
        val p = profile
        val current = StateBus.get()
        try {
            engine?.stop()
        } catch (e: Throwable) {
            LogBus.w("service", "Engine stop failed: ${e.javaClass.simpleName}")
        }
        closeTun()
        activeEngine = null
        if (recordHistory && p != null && current.connectedSince > 0L) {
            Container.history.add(
                ConnectionRecord(
                    profileId = p.id, profileName = p.name, engine = current.engine?.display ?: "",
                    startedAt = current.connectedSince, endedAt = System.currentTimeMillis(),
                    downBytes = current.downBytes, upBytes = current.upBytes, result = result
                )
            )
        }
        stateMachine.on(ConnectionEvent.DISCONNECT_COMPLETE)
        StateBus.update {
            copy(state = ConnectionState.DISCONNECTED, connectedSince = 0L, downSpeed = 0L, upSpeed = 0L,
                lastError = if (userInitiated) "" else result, tunInterface = "")
        }
        LogBus.i("service", result)
        updateNotification("Disconnected")
        if (userInitiated) stopForeground(STOP_FOREGROUND_REMOVE)
        if (userInitiated) stopSelf()
    }

    private fun closeTun() {
        runCatching { tun?.close() }
        tun = null
    }

    private fun startStatsLoop() {
        statsRunnable?.let { handler.removeCallbacks(it) }
        val task = object : Runnable {
            override fun run() {
                if (stateMachine.state != ConnectionState.CONNECTED) return
                val engine = activeEngine ?: return
                val s = engine.stats()
                val now = System.currentTimeMillis()
                val elapsed = (now - lastSampleTime).coerceAtLeast(1)
                val downSpeed = ((s.downBytes - lastDown) * 1000L / elapsed)
                val upSpeed = ((s.upBytes - lastUp) * 1000L / elapsed)
                lastDown = s.downBytes; lastUp = s.upBytes; lastSampleTime = now
                speedHistory += downSpeed
                while (speedHistory.size > 60) speedHistory.removeAt(0)
                StateBus.update {
                    copy(downBytes = s.downBytes, upBytes = s.upBytes, droppedPackets = s.droppedPackets,
                        downSpeed = downSpeed, upSpeed = upSpeed, speedHistory = speedHistory.toList())
                }
                handler.postDelayed(this, 1000L)
            }
        }
        statsRunnable = task
        handler.postDelayed(task, 1000L)
    }

    private fun measureLatency() {
        val p = profile ?: return
        if (p.server.isBlank()) return
        val start = System.currentTimeMillis()
        var socket: Socket? = null
        try {
            socket = Socket()
            protect(socket)
            socket.connect(InetSocketAddress(p.server, p.serverPort), 5000)
            handler.post { StateBus.update { copy(latencyMs = System.currentTimeMillis() - start) } }
        } catch (e: Exception) {
            handler.post { StateBus.update { copy(latencyMs = -1L) } }
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun registerNetworkMonitor() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                handler.post {
                    if (stateMachine.state == ConnectionState.RECONNECTING) {
                        val t = stateMachine.on(ConnectionEvent.NETWORK_AVAILABLE)
                        if (t.action == ConnectionAction.RESTART_ENGINE) {
                            val p = profile ?: return@post
                            val engine = activeEngine ?: return@post
                            activeEngine?.stop()
                            closeTun()
                            startTunAndEngine(p, engine)
                        }
                    }
                }
            }

            override fun onLost(network: Network) {
                handler.post {
                    if (stateMachine.state == ConnectionState.CONNECTED) {
                        LogBus.w("network", "Default network lost")
                        val t = stateMachine.on(ConnectionEvent.NETWORK_LOST)
                        if (t.action == ConnectionAction.WAIT_RETRY) {
                            retryRunnable = Runnable {
                                val p = profile ?: return@Runnable
                                val engine = activeEngine ?: return@Runnable
                                startTunAndEngine(p, engine)
                            }.also { handler.postDelayed(it, t.retryDelayMs) }
                        }
                    }
                }
            }
        }
        networkCallback = callback
        runCatching {
            val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            manager.registerNetworkCallback(request, callback)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(CHANNEL_ID, "VPN status", NotificationManager.IMPORTANCE_LOW)
        channel.description = "Connection state and traffic"
        manager.createNotificationChannel(channel)
    }

    private fun notification(text: String): Notification {
        val intent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL_ID)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setContentTitle("Bpak VPN")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(intent)
            .setOngoing(true)
            .build()
    }

    private fun startForegroundNotification(text: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification(text), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else startForeground(NOTIFICATION_ID, notification(text))
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, notification(text))
    }

    override fun onRevoke() {
        LogBus.w("service", "VPN permission revoked by the system")
        stopTunnel(userInitiated = false, result = "VPN permission revoked")
        super.onRevoke()
    }

    override fun onDestroy() {
        retryRunnable?.let { handler.removeCallbacks(it) }
        statsRunnable?.let { handler.removeCallbacks(it) }
        timeoutRunnable?.let { handler.removeCallbacks(it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            networkCallback?.let {
                runCatching { (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it) }
            }
        }
        background.shutdownNow()
        if (::engines.isInitialized) engines.values.forEach { runCatching { it.shutdown() } }
        super.onDestroy()
    }
}
