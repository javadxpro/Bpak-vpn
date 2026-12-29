package com.bpak.vpn.ui

import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.bpak.vpn.core.ConnectionState
import com.bpak.vpn.core.EngineCapabilities
import com.bpak.vpn.core.Redaction
import com.bpak.vpn.data.Container
import com.bpak.vpn.util.StateBus
import com.bpak.vpn.util.VpnSnapshot

/** Persistent dashboard: live values update in place instead of rebuilding the whole screen. */
internal class LiveDashboardView(private val activity: MainActivity) : LinearLayout(activity) {
    private val handler = Handler(Looper.getMainLooper())
    private var snapshot = StateBus.get()
    private var queuedSnapshot: VpnSnapshot? = null
    private var pendingUpdate: Runnable? = null

    private val connectionStatus = ConnectionStatusView(activity)
    private val stateTitle = activity.heading("Disconnected", 24f)
    private val stateSubtitle = activity.body("Choose a configuration and connect to start.", 12f, true)
    private val profileTitle = activity.body("", 16f)
    private val profileDetails = activity.body("", 12f, true)
    private val engineCompatibility = activity.body("", 11f, true)
    private val downloadValue = activity.heading("0 B/s", 17f)
    private val uploadValue = activity.heading("0 B/s", 17f)
    private val totalValue = activity.body("", 12f, true)
    private val engineValue = activity.body("", 12f, true)
    private val errorText = activity.body("", 12f)
    private val chart = SpeedChartView(activity)
    private val connectButton = activity.primaryButton("Connect VPN") { onPrimaryAction() }
    private val reconnectButton = activity.secondaryButton("Reconnect") {
        val profileId = snapshot.profileId.ifBlank { Container.settings.selectedProfileId }
        if (profileId.isBlank()) activity.toast("Select a configuration before reconnecting")
        else activity.reconnect(profileId)
    }
    private var lastRenderedState: ConnectionState? = null

    private val stateListener: (VpnSnapshot) -> Unit = { next ->
        if (next.state != snapshot.state) {
            pendingUpdate?.let(handler::removeCallbacks)
            pendingUpdate = null
            queuedSnapshot = null
            render(next)
        } else {
            queuedSnapshot = next
            if (pendingUpdate == null) {
                val task = Runnable {
                    val latest = queuedSnapshot
                    queuedSnapshot = null
                    pendingUpdate = null
                    if (latest != null) render(latest)
                }
                pendingUpdate = task
                handler.postDelayed(task, 160L)
            }
        }
    }

    init {
        orientation = VERTICAL
        setPadding(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(24))
        buildViews()
        render(snapshot)
        StateBus.addListener(stateListener)
    }

    private fun buildViews() {
        val hero = activity.card().apply {
            setPadding(activity.dp(18), activity.dp(16), activity.dp(18), activity.dp(16))
        }
        hero.addView(activity.label("VPN CONNECTION"))

        val connectionRow = LinearLayout(activity).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, activity.dp(8), 0, activity.dp(6))
        }
        connectionRow.addView(connectionStatus, LinearLayout.LayoutParams(activity.dp(92), activity.dp(92)))
        val statusColumn = LinearLayout(activity).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = activity.dp(12)
            }
        }
        stateTitle.maxLines = 1
        statusColumn.addView(stateTitle)
        statusColumn.addView(stateSubtitle)
        connectionRow.addView(statusColumn)
        hero.addView(connectionRow)

        hero.addView(activity.divider())
        hero.addView(profileTitle)
        hero.addView(profileDetails.apply { setPadding(0, activity.dp(3), 0, 0) })
        hero.addView(engineCompatibility.apply { setPadding(0, activity.dp(3), 0, 0) })

        val actions = activity.row().apply { setPadding(0, activity.dp(12), 0, 0) }
        actions.addView(connectButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        reconnectButton.visibility = View.GONE
        actions.addView(reconnectButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = activity.dp(8)
        })
        hero.addView(actions)
        addView(hero)

        val stats = activity.card().apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dp(12)
            }
        }
        stats.addView(activity.label("LIVE TRAFFIC"))
        val speedRow = LinearLayout(activity).apply {
            orientation = HORIZONTAL
            setPadding(0, activity.dp(7), 0, activity.dp(4))
        }
        speedRow.addView(metricColumn("DOWNLOAD", downloadValue), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        speedRow.addView(metricColumn("UPLOAD", uploadValue), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        stats.addView(speedRow)
        totalValue.setPadding(0, activity.dp(4), 0, 0)
        stats.addView(totalValue)
        engineValue.setPadding(0, activity.dp(3), 0, 0)
        stats.addView(engineValue)
        chart.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(116)).apply {
            topMargin = activity.dp(10)
        }
        stats.addView(chart)
        addView(stats)

        val errorCard = activity.card().apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dp(10)
            }
            background = rounded(Theme.current.surface, 12, Theme.current.danger)
            visibility = View.GONE
            tag = "dashboard-error"
        }
        errorText.setTextColor(Theme.current.danger)
        errorCard.addView(errorText)
        addView(errorCard)

        val quick = activity.card().apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dp(12)
            }
        }
        quick.addView(activity.section("Quick actions"))
        quick.addView(activity.row(
            activity.secondaryButton("Import") { activity.navigate("import") },
            activity.secondaryButton("Configurations (${Container.profiles.list().size})") { activity.navigate("profiles") },
            activity.secondaryButton("Monitoring") { activity.navigate("monitoring") }
        ))
        quick.addView(activity.row(
            activity.secondaryButton("Diagnostics") { activity.navigate("diagnostics") },
            activity.secondaryButton("Engines") { activity.navigate("engines") },
            activity.secondaryButton("App routing") { activity.navigate("routing") }
        ))
        addView(quick)

        val history = Container.history.list().take(3)
        if (history.isNotEmpty()) {
            val historyCard = activity.card().apply {
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = activity.dp(12)
                }
            }
            historyCard.addView(activity.section("Recent connections"))
            history.forEach { record ->
                historyCard.addView(activity.body(
                    "${record.profileName} · ${record.engine} · ${record.result} · ${formatBytes(record.downBytes + record.upBytes)}",
                    12f, true
                ))
            }
            addView(historyCard)
        }
    }

    private fun metricColumn(caption: String, value: TextView): LinearLayout = LinearLayout(activity).apply {
        orientation = VERTICAL
        addView(activity.label(caption))
        addView(value)
    }

    private fun render(next: VpnSnapshot) {
        snapshot = next
        connectionStatus.submit(next)
        val newState = next.state
        val changed = lastRenderedState != null && lastRenderedState != newState
        val stateColor = when (newState) {
            ConnectionState.CONNECTED -> Theme.current.success
            ConnectionState.FAILED -> Theme.current.danger
            ConnectionState.DISCONNECTED -> Theme.current.muted
            else -> Theme.current.warning
        }
        stateTitle.text = when (newState) {
            ConnectionState.DISCONNECTED -> "Disconnected"
            ConnectionState.WAITING_FOR_PERMISSION -> "Permission required"
            ConnectionState.STARTING_TUN -> "Starting tunnel"
            ConnectionState.HANDSHAKING -> "Securing session"
            ConnectionState.CONNECTED -> "Connected"
            ConnectionState.RECONNECTING -> "Reconnecting"
            ConnectionState.DISCONNECTING -> "Disconnecting"
            ConnectionState.FAILED -> "Connection failed"
        }
        stateTitle.setTextColor(stateColor)
        stateSubtitle.text = when (newState) {
            ConnectionState.DISCONNECTED -> "VPN traffic protection is not active."
            ConnectionState.WAITING_FOR_PERMISSION -> "Approve Android's VPN permission request to continue."
            ConnectionState.STARTING_TUN -> "Preparing the Android VPN interface…"
            ConnectionState.HANDSHAKING -> "Tunnel is ready; waiting for the server handshake."
            ConnectionState.CONNECTED -> "VPN connection established."
            ConnectionState.RECONNECTING -> "Connection interrupted; automatic retry is in progress."
            ConnectionState.DISCONNECTING -> "Closing the VPN connection…"
            ConnectionState.FAILED -> "The VPN connection could not be established."
        }
        if (changed && activity.uiMotionEnabled()) {
            stateTitle.animate().cancel()
            stateTitle.alpha = 0.45f
            stateTitle.translationY = activity.dp(3).toFloat()
            stateTitle.animate().alpha(1f).translationY(0f).setDuration(200L).start()
        }
        lastRenderedState = newState

        val activeProfile = if (next.profileId.isNotBlank()) Container.profiles.byId(next.profileId) else null
        val selected = activeProfile ?: Container.profiles.byId(Container.settings.selectedProfileId)
        profileTitle.text = selected?.name ?: next.profileName.takeIf { it.isNotBlank() } ?: "No configuration selected"
        profileDetails.text = if (selected != null) {
            "${selected.protocol.display} · ${Redaction.safeServer(selected.server)}:${selected.serverPort} · ${selected.group}"
        } else if (next.server.isNotBlank()) {
            "${next.protocol} · ${Redaction.safeServer(next.server)}"
        } else {
            "Import a configuration to start a VPN connection."
        }
        engineCompatibility.text = if (selected == null) "" else {
            val compatible = EngineCapabilities.ALL.filter { selected.protocol in it.protocols }
            "Engines for this protocol: " + (compatible.joinToString { it.engine.display }.ifBlank { "none in this build" })
        }

        val connecting = when (newState) {
            ConnectionState.WAITING_FOR_PERMISSION -> "Approve permission to continue"
            ConnectionState.STARTING_TUN -> "Preparing secure interface"
            ConnectionState.HANDSHAKING -> "Waiting for server"
            ConnectionState.RECONNECTING -> "Retrying connection"
            ConnectionState.DISCONNECTING -> "Closing tunnel"
            else -> ""
        }
        val connectedFor = if (next.connectedSince > 0L) formatDuration(System.currentTimeMillis() - next.connectedSince) else "—"
        val latency = if (next.latencyMs >= 0) "${next.latencyMs} ms" else "n/a"
        val engine = next.engine?.display ?: "—"
        engineValue.text = when {
            connecting.isNotBlank() -> "$connecting · Engine: $engine"
            newState == ConnectionState.CONNECTED -> "Engine: $engine · Interface: ${next.tunInterface.ifBlank { "—" }} · Latency: $latency · Connected: $connectedFor"
            else -> "Engine: $engine · Interface: ${next.tunInterface.ifBlank { "—" }} · Latency: $latency"
        }
        downloadValue.text = "${formatBytes(next.downSpeed)}/s"
        uploadValue.text = "${formatBytes(next.upSpeed)}/s"
        totalValue.text = "Total  ${formatBytes(next.downBytes)} down  ·  ${formatBytes(next.upBytes)} up"
        chart.submit(next.speedHistory)

        val errorCard = findViewWithTag<View>("dashboard-error")
        val hasError = next.lastError.isNotBlank() && (newState == ConnectionState.FAILED || newState == ConnectionState.RECONNECTING)
        errorCard?.visibility = if (hasError) View.VISIBLE else View.GONE
        if (hasError) errorText.text = Redaction.redact(next.lastError)

        val disconnecting = newState == ConnectionState.DISCONNECTING
        val waitingForPermission = newState == ConnectionState.WAITING_FOR_PERMISSION
        connectButton.text = when {
            disconnecting -> "Disconnecting…"
            waitingForPermission -> "Cancel request"
            next.isActive -> "Disconnect"
            else -> "Connect VPN"
        }
        connectButton.isEnabled = !disconnecting
        reconnectButton.visibility = if (next.isActive && newState != ConnectionState.RECONNECTING) View.VISIBLE else View.GONE
        val selectedId = next.profileId.ifBlank { Container.settings.selectedProfileId }
        reconnectButton.isEnabled = selectedId.isNotBlank()
    }

    private fun onPrimaryAction() {
        if (snapshot.isActive || snapshot.state == ConnectionState.DISCONNECTING ||
            snapshot.state == ConnectionState.WAITING_FOR_PERMISSION
        ) {
            activity.disconnect()
            return
        }
        val selected = Container.profiles.byId(Container.settings.selectedProfileId)
        if (selected == null) activity.toast("Import or select a configuration first")
        else activity.connect(selected.id)
    }

    override fun onDetachedFromWindow() {
        StateBus.removeListener(stateListener)
        pendingUpdate?.let(handler::removeCallbacks)
        pendingUpdate = null
        queuedSnapshot = null
        super.onDetachedFromWindow()
    }
}
