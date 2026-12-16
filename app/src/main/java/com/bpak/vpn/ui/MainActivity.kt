package com.bpak.vpn.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.VpnService
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.bpak.vpn.core.*
import com.bpak.vpn.data.Container
import com.bpak.vpn.service.UnifiedVpnService
import com.bpak.vpn.util.LogBus
import com.bpak.vpn.util.StateBus
import com.bpak.vpn.util.VpnSnapshot

class MainActivity : Activity() {
    companion object {
        private const val REQ_VPN_PERMISSION = 1001
        private const val REQ_OPEN_DOCUMENT = 1002
        private const val REQ_QR_SCAN = 1003
        const val EXTRA_SCREEN = "screen"
    }

    private lateinit var content: FrameLayout
    private lateinit var titleView: TextView
    private lateinit var statusView: TextView
    private var currentScreen = "home"
    private var pendingProfileId = ""
    private val navButtons = LinkedHashMap<String, Button>()
    private val stateListener: (VpnSnapshot) -> Unit = { updateStatus(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Container.init(this)
        val p = Theme.resolve(this)
        val wide = resources.configuration.screenWidthDp >= 600

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.background)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(p.surface)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        titleView = heading("Bpak VPN", 20f).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(titleView)
        header.addView(badge("Multi-engine", p.accent))
        root.addView(header, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        content = FrameLayout(this)
        val nav = buildNavigation(wide)
        if (wide) {
            val middle = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            nav.layoutParams = LinearLayout.LayoutParams(dp(230), ViewGroup.LayoutParams.MATCH_PARENT)
            middle.addView(nav)
            content.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            middle.addView(content)
            root.addView(middle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            root.addView(nav, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        statusView = body("", 12f, true).apply {
            setBackgroundColor(p.surfaceAlt)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(statusView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)

        StateBus.addListener(stateListener)
        navigate(intent?.getStringExtra(EXTRA_SCREEN) ?: "home")
        if (Container.settings.autoConnectOnStart && Container.settings.selectedProfileId.isNotBlank() &&
            !StateBus.get().isActive
        ) {
            connect(Container.settings.selectedProfileId)
        }
    }

    private fun buildNavigation(wide: Boolean): View {
        val p = Theme.current
        val column = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            setBackgroundColor(p.surface)
            if (wide) setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        navButtons.clear()
        for (screen in Screens.all()) {
            val button = Button(this).apply {
                text = screen.title
                isAllCaps = false
                textSize = 13f
                setTextColor(if (screen.id == currentScreen) Color.WHITE else p.text)
                background = rounded(if (screen.id == currentScreen) p.primary else p.surface, 10)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener { navigate(screen.id) }
                layoutParams = if (wide)
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }
                else
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            }
            column.addView(button)
            navButtons[screen.id] = button
        }
        return if (wide) ScrollView(this).apply { addView(column) }
        else HorizontalScrollView(this).apply {
            setBackgroundColor(p.surface)
            addView(column)
        }
    }

    fun navigate(id: String) {
        val screen = Screens.all().firstOrNull { it.id == id } ?: return
        currentScreen = id
        titleView.text = screen.title
        content.removeAllViews()
        content.addView(screen.create(this))
        for ((id, button) in navButtons) {
            button.setTextColor(if (id == currentScreen) Color.WHITE else Theme.current.text)
            button.background = rounded(if (id == currentScreen) Theme.current.primary else Theme.current.surface, 10)
        }
    }

    fun refresh() {
        val id = currentScreen
        val screen = Screens.all().firstOrNull { it.id == id } ?: return
        content.removeAllViews()
        content.addView(screen.create(this))
    }

    private fun updateStatus(snapshot: VpnSnapshot) {
        val state = snapshot.state.name.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
        statusView.text = "$state · ${formatBytes(snapshot.downSpeed)}/s ↓  ${formatBytes(snapshot.upSpeed)}/s ↑  ·  " +
            "${formatBytes(snapshot.downBytes)} / ${formatBytes(snapshot.upBytes)} total"
        if (currentScreen == "home" || currentScreen == "monitoring") refreshIfVisible(snapshot)
    }

    private var lastRefresh = 0L
    private fun refreshIfVisible(snapshot: VpnSnapshot) {
        val now = System.currentTimeMillis()
        if (now - lastRefresh < 900L) return
        lastRefresh = now
        // The screens poll StateBus themselves; only the home screen needs a rebuild.
        if (currentScreen == "home") refresh()
    }

    fun state(): VpnSnapshot = StateBus.get()

    fun connect(profileId: String) {
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            pendingProfileId = profileId
            @Suppress("DEPRECATION")
            startActivityForResult(prepareIntent, REQ_VPN_PERMISSION)
        } else {
            UnifiedVpnService.connect(this, profileId)
        }
    }

    fun disconnect() = UnifiedVpnService.disconnect(this)
    fun reconnect(profileId: String) = UnifiedVpnService.reconnect(this, profileId)

    fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    fun async(block: () -> String, onDone: (String) -> Unit) {
        Thread {
            val result = try { block() } catch (e: Exception) { "Error: ${e.javaClass.simpleName}: ${e.message}" }
            runOnUiThread { onDone(result) }
        }.apply { name = "bpak-ui-async"; start() }
    }

    fun import(text: String, source: String, group: String = "Default"): ParseResult =
        Container.profiles.importText(text, source, group)

    fun openFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_OPEN_DOCUMENT)
    }

    fun openQrScanner() {
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(this, QrScannerActivity::class.java), REQ_QR_SCAN)
    }

    fun shareText(text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, Redaction.redact(text))
        }
        // Export is intentionally explicit: raw credentials are never auto-shared
        // through a chooser without the user pressing an export button.
        startActivity(Intent.createChooser(intent, "Export configuration"))
    }

    fun shareRawText(text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(intent, "Export configuration (contains secrets)"))
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_VPN_PERMISSION -> {
                if (resultCode == RESULT_OK) UnifiedVpnService.connect(this, pendingProfileId)
                else toast("VPN permission was not granted")
            }
            REQ_OPEN_DOCUMENT -> {
                val uri = data?.data
                if (resultCode == RESULT_OK && uri != null) {
                    async({
                        val name = contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else "file"
                        } ?: "file"
                        val text = contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() } ?: ""
                        val result = import(text, "file:$name")
                        "Imported ${result.profiles.size} profile(s) from $name. ${result.issues.count { it.severity == Severity.ERROR }} error(s)."
                    }) { message -> toast(message); refresh() }
                }
            }
            REQ_QR_SCAN -> {
                val scanned = data?.getStringExtra("scan_result")
                if (!scanned.isNullOrBlank()) {
                    val result = import(scanned, "qr")
                    toast("Imported ${result.profiles.size} configuration(s) from QR code")
                    refresh()
                }
            }
        }
    }

    override fun onDestroy() {
        StateBus.removeListener(stateListener)
        super.onDestroy()
    }
}

fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
}

fun formatDuration(milliseconds: Long): String {
    val seconds = milliseconds / 1000
    return "%02d:%02d:%02d".format(seconds / 3600, (seconds / 60) % 60, seconds % 60)
}
