package com.bpak.vpn.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.bpak.vpn.data.Container
import com.bpak.vpn.util.LogBus

/** Restores the last connection after boot when the user explicitly enabled it. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_LOCKED_BOOT_COMPLETED)) return
        Container.init(context)
        val settings = Container.settings
        if (!settings.network().persistAcrossReboot) return
        val id = settings.selectedProfileId
        if (id.isBlank()) return
        LogBus.i("boot", "Restoring previous VPN connection")
        UnifiedVpnService.connect(context, id)
    }
}
