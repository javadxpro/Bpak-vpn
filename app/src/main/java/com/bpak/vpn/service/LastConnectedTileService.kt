package com.bpak.vpn.service

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.bpak.vpn.R
import com.bpak.vpn.data.Container
import com.bpak.vpn.ui.MainActivity
import com.bpak.vpn.util.StateBus
import com.bpak.vpn.util.VpnSnapshot

/** Quick Settings toggle for the most recently successfully connected profile. */
class LastConnectedTileService : TileService() {
    companion object {
        private const val TILE_REQUEST_CODE = 4202
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val stateListener: (VpnSnapshot) -> Unit = { snapshot ->
        mainHandler.post { updateTile(snapshot) }
    }

    override fun onStartListening() {
        super.onStartListening()
        Container.init(this)
        StateBus.addListener(stateListener)
    }

    override fun onStopListening() {
        StateBus.removeListener(stateListener)
        super.onStopListening()
    }

    override fun onDestroy() {
        StateBus.removeListener(stateListener)
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            unlockAndRun { handleTileClick() }
        } else {
            handleTileClick()
        }
    }

    private fun handleTileClick() {
        Container.init(this)
        val snapshot = StateBus.get()
        if (snapshot.isActive) {
            UnifiedVpnService.disconnect(this)
            return
        }
        if (snapshot.state == com.bpak.vpn.core.ConnectionState.DISCONNECTING) return

        val profileId = resolveLastConnectedProfileId()
        if (profileId.isNullOrBlank()) {
            openMainActivity(profileId = null)
            return
        }

        if (VpnService.prepare(this) != null) {
            // The VPN consent dialog must be shown by an Activity. MainActivity
            // resumes this exact tile request after the user grants permission.
            openMainActivity(profileId)
        } else {
            UnifiedVpnService.connect(this, profileId)
        }
    }

    private fun resolveLastConnectedProfileId(): String? {
        val stored = Container.settings.lastConnectedProfileId
        if (stored.isNotBlank() && Container.profiles.byId(stored) != null) return stored

        // Upgrade path for installations that have connection history but predate
        // the dedicated last-connected preference.
        val fromHistory = Container.history.list().firstNotNullOfOrNull { record ->
            record.profileId.takeIf { it.isNotBlank() && Container.profiles.byId(it) != null }
        }
        if (!fromHistory.isNullOrBlank()) Container.settings.lastConnectedProfileId = fromHistory
        return fromHistory
    }

    private fun openMainActivity(profileId: String?) {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (profileId.isNullOrBlank()) {
                putExtra(MainActivity.EXTRA_SCREEN, "profiles")
                putExtra(MainActivity.EXTRA_QUICK_SETTINGS_SETUP, true)
            } else {
                putExtra(MainActivity.EXTRA_CONNECT_PROFILE_ID, profileId)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                TILE_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun updateTile(snapshot: VpnSnapshot) {
        val tile = qsTile ?: return
        val profileAvailable = resolveLastConnectedProfileId() != null
        tile.label = getString(R.string.quick_settings_tile_label)
        tile.state = if (snapshot.isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                snapshot.state == com.bpak.vpn.core.ConnectionState.CONNECTED -> getString(R.string.quick_settings_connected)
                snapshot.isActive -> getString(R.string.quick_settings_connecting)
                profileAvailable -> getString(R.string.quick_settings_connect_last)
                else -> getString(R.string.quick_settings_connect_once)
            }
        }
        tile.updateTile()
    }
}
