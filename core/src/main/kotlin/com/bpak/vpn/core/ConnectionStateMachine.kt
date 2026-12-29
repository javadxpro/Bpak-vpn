package com.bpak.vpn.core

enum class ConnectionState {
    DISCONNECTED, WAITING_FOR_PERMISSION, STARTING_TUN, HANDSHAKING, CONNECTED,
    RECONNECTING, DISCONNECTING, FAILED
}

enum class ConnectionEvent {
    CONNECT_REQUESTED, PERMISSION_GRANTED, PERMISSION_DENIED, TUN_ESTABLISHED,
    ENGINE_READY, ENGINE_FAILED, HANDSHAKE_TIMEOUT, NETWORK_LOST, NETWORK_AVAILABLE,
    DISCONNECT_REQUESTED, DISCONNECT_COMPLETE, PROCESS_RESTARTED
}

enum class ConnectionAction {
    NONE, REQUEST_PERMISSION, BUILD_TUN, START_ENGINE, STOP_ENGINE, RESTART_ENGINE,
    NOTIFY_CONNECTED, NOTIFY_FAILED, WAIT_RETRY, CLEAR_STATE
}

data class Transition(
    val state: ConnectionState,
    val action: ConnectionAction,
    val retryDelayMs: Long = 0L,
    val reason: String = ""
)

/**
 * Deterministic, Android-free connection lifecycle model. The VpnService owns one
 * instance and drives it with events; this makes lifecycle, timeout, reconnect
 * and engine-crash behaviour unit-testable without an emulator.
 */
class ConnectionStateMachine(
    private val maxAutoRetries: Int = 3,
    private val baseRetryMs: Long = 1_000L,
    private val autoReconnect: Boolean = true
) {
    var state: ConnectionState = ConnectionState.DISCONNECTED
        private set
    var retries: Int = 0
        private set
    var lastReason: String = ""
        private set

    fun on(event: ConnectionEvent): Transition {
        val previous = state
        val transition = compute(event)
        state = transition.state
        if (transition.reason.isNotEmpty()) lastReason = transition.reason
        if (state == ConnectionState.CONNECTED) retries = 0
        if (previous == ConnectionState.RECONNECTING && state == ConnectionState.CONNECTED) retries = 0
        return transition
    }

    private fun compute(event: ConnectionEvent): Transition = when (event) {
        ConnectionEvent.CONNECT_REQUESTED -> when (state) {
            ConnectionState.DISCONNECTED, ConnectionState.FAILED ->
                Transition(ConnectionState.WAITING_FOR_PERMISSION, ConnectionAction.REQUEST_PERMISSION)
            else -> Transition(state, ConnectionAction.NONE)
        }
        ConnectionEvent.PERMISSION_GRANTED -> when (state) {
            ConnectionState.WAITING_FOR_PERMISSION -> Transition(ConnectionState.STARTING_TUN, ConnectionAction.BUILD_TUN)
            else -> Transition(state, ConnectionAction.NONE)
        }
        ConnectionEvent.PERMISSION_DENIED -> Transition(ConnectionState.FAILED, ConnectionAction.NOTIFY_FAILED, reason = "VPN permission was not granted")
        ConnectionEvent.TUN_ESTABLISHED -> when (state) {
            ConnectionState.STARTING_TUN, ConnectionState.RECONNECTING -> Transition(ConnectionState.HANDSHAKING, ConnectionAction.START_ENGINE)
            else -> Transition(state, ConnectionAction.NONE)
        }
        ConnectionEvent.ENGINE_READY -> when (state) {
            ConnectionState.HANDSHAKING, ConnectionState.RECONNECTING -> Transition(ConnectionState.CONNECTED, ConnectionAction.NOTIFY_CONNECTED)
            else -> Transition(state, ConnectionAction.NONE)
        }
        ConnectionEvent.ENGINE_FAILED, ConnectionEvent.HANDSHAKE_TIMEOUT, ConnectionEvent.NETWORK_LOST -> {
            val reason = when (event) {
                ConnectionEvent.HANDSHAKE_TIMEOUT -> "Handshake timed out"
                ConnectionEvent.NETWORK_LOST -> "Underlying network was lost"
                else -> "Engine failed"
            }
            if (autoReconnect && retries < maxAutoRetries && state != ConnectionState.DISCONNECTING) {
                val delay = baseRetryMs * (1L shl retries.coerceAtMost(5))
                retries++
                Transition(ConnectionState.RECONNECTING, ConnectionAction.WAIT_RETRY, delay, reason)
            } else {
                Transition(ConnectionState.FAILED, ConnectionAction.NOTIFY_FAILED, reason = reason)
            }
        }
        ConnectionEvent.NETWORK_AVAILABLE -> when (state) {
            ConnectionState.RECONNECTING -> Transition(ConnectionState.STARTING_TUN, ConnectionAction.RESTART_ENGINE)
            else -> Transition(state, ConnectionAction.NONE)
        }
        ConnectionEvent.PROCESS_RESTARTED -> Transition(ConnectionState.FAILED, ConnectionAction.NOTIFY_FAILED, reason = "VPN process was restarted by the system")
        ConnectionEvent.DISCONNECT_REQUESTED -> when (state) {
            ConnectionState.DISCONNECTED, ConnectionState.FAILED -> Transition(ConnectionState.DISCONNECTED, ConnectionAction.CLEAR_STATE)
            else -> Transition(ConnectionState.DISCONNECTING, ConnectionAction.STOP_ENGINE)
        }
        ConnectionEvent.DISCONNECT_COMPLETE -> Transition(ConnectionState.DISCONNECTED, ConnectionAction.CLEAR_STATE)
    }
}
