package com.bpak.vpn.ui

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.HapticFeedbackConstants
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
        private const val REQ_SAVE_DIAGNOSTIC_LOGS = 1004
        const val EXTRA_SCREEN = "screen"
        const val EXTRA_CONNECT_PROFILE_ID = "quick_settings_connect_profile_id"
        const val EXTRA_QUICK_SETTINGS_SETUP = "quick_settings_setup"
        private const val STATE_SCREEN = "current_screen"
    }

    private lateinit var content: FrameLayout
    private lateinit var titleView: TextView
    private lateinit var statusView: TextView
    private var currentScreen = "home"
    private var pendingProfileId = ""
    private var pendingDiagnosticLogExport: String? = null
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
        val launchIntent = intent
        navigate(savedInstanceState?.getString(STATE_SCREEN) ?: launchIntent?.getStringExtra(EXTRA_SCREEN) ?: "home")
        val handledQuickSettingsLaunch = handleQuickSettingsLaunch(launchIntent)
        if (!handledQuickSettingsLaunch && Container.settings.autoConnectOnStart &&
            Container.settings.selectedProfileId.isNotBlank() && !StateBus.get().isActive
        ) {
            connect(Container.settings.selectedProfileId)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!handleQuickSettingsLaunch(intent)) {
            intent.getStringExtra(EXTRA_SCREEN)?.let { navigate(it) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_SCREEN, currentScreen)
        super.onSaveInstanceState(outState)
    }

    private fun handleQuickSettingsLaunch(launchIntent: Intent?): Boolean {
        launchIntent ?: return false
        val setup = launchIntent.getBooleanExtra(EXTRA_QUICK_SETTINGS_SETUP, false)
        val profileId = launchIntent.getStringExtra(EXTRA_CONNECT_PROFILE_ID)
        if (!setup && profileId == null) return false

        launchIntent.removeExtra(EXTRA_QUICK_SETTINGS_SETUP)
        launchIntent.removeExtra(EXTRA_CONNECT_PROFILE_ID)
        setIntent(launchIntent)
        if (!profileId.isNullOrBlank()) {
            if (StateBus.get().isActive) toast("A VPN connection is already active")
            else connect(profileId)
        } else {
            navigate("profiles")
            toast("Connect a configuration once; Quick Settings will remember the last connected one")
        }
        return true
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
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    navigate(screen.id)
                }
                installPressFeedback()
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
        content.animateScreenEntrance()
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

    fun import(text: String, source: String, group: String = "Default"): ParseResult {
        val hiddify = HiddifyLinkParser.parse(text)
        if (hiddify != null) {
            val existing = Container.subscriptions.list().firstOrNull { it.url == hiddify.url }
            if (existing == null) {
                Container.subscriptions.add(
                    Subscription(
                        id = "s" + Encoding.sha256Hex(hiddify.url).take(12),
                        name = hiddify.name,
                        url = hiddify.url,
                        group = group.takeIf { it.isNotBlank() && it != "Default" } ?: "Subscriptions"
                    )
                )
            }
            val status = if (existing == null) "Hiddify subscription saved; update it manually to fetch profiles" else "Hiddify subscription already exists; no network request was made"
            return ConfigParser.parseSingle(text).copy(
                issues = listOf(ValidationIssue("hiddify-link", status, Severity.INFO)),
                format = ConfigFormat.SUBSCRIPTION
            )
        }
        return Container.profiles.importText(text, source, group)
    }

    /**
     * Saves a redacted diagnostic report directly to Documents on Android 10+
     * using MediaStore (no broad storage permission). Older Android versions
     * use the system document picker so the user can choose the Documents folder.
     */
    fun saveDiagnosticReport(report: String) {
        val safeReport = Redaction.redact(report)
        val timestamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS", java.util.Locale.US)
            .format(java.util.Date())
        val fileName = "BpakVPN-diagnostics-$timestamp.txt"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                saveReportToDocuments(fileName, safeReport)
                LogBus.i("diagnostics", "Redacted diagnostic report saved to Documents/$fileName")
                toast("Saved to /storage/emulated/0/Documents/$fileName")
                return
            } catch (e: Exception) {
                LogBus.w("diagnostics", "MediaStore save failed (${e.javaClass.simpleName}); opening document picker")
                toast("Could not save directly; choose Documents in the file picker")
            }
        }

        pendingDiagnosticLogExport = safeReport
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, fileName)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_SAVE_DIAGNOSTIC_LOGS)
        } catch (e: Exception) {
            pendingDiagnosticLogExport = null
            LogBus.e("diagnostics", "Could not open document picker: ${e.javaClass.simpleName}")
            toast("Could not save the log; no file picker is available")
        }
    }

    private fun saveReportToDocuments(fileName: String, report: String) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values
        )
            ?: throw IllegalStateException("Could not create a Documents entry")
        try {
            val output = contentResolver.openOutputStream(uri, "w")
                ?: throw IllegalStateException("Could not open the diagnostic file")
            output.use { stream -> stream.write(report.toByteArray(Charsets.UTF_8)) }
            val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (contentResolver.update(uri, published, null, null) <= 0) {
                throw IllegalStateException("Could not publish the diagnostic file")
            }
        } catch (e: Exception) {
            runCatching { contentResolver.delete(uri, null, null) }
            throw e
        }
    }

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
                        val hiddify = HiddifyLinkParser.parse(text)
                        val result = import(text, "file:$name")
                        if (hiddify != null) "Saved Hiddify subscription '${hiddify.name}' from $name; it was not fetched."
                        else "Imported ${result.profiles.size} profile(s) from $name. ${result.issues.count { it.severity == Severity.ERROR }} error(s)."
                    }) { message -> toast(message); refresh() }
                }
            }
            REQ_QR_SCAN -> {
                val scanned = data?.getStringExtra("scan_result")
                if (!scanned.isNullOrBlank()) {
                    val hiddify = HiddifyLinkParser.parse(scanned)
                    val result = import(scanned, "qr")
                    toast(if (hiddify != null) "Hiddify subscription saved; update it manually to fetch profiles" else "Imported ${result.profiles.size} configuration(s) from QR code")
                    refresh()
                }
            }
            REQ_SAVE_DIAGNOSTIC_LOGS -> {
                val report = pendingDiagnosticLogExport
                pendingDiagnosticLogExport = null
                val uri = data?.data
                if (resultCode == RESULT_OK && report != null && uri != null) {
                    try {
                        val output = contentResolver.openOutputStream(uri, "w")
                            ?: throw IllegalStateException("Could not open the selected file")
                        output.use { stream -> stream.write(report.toByteArray(Charsets.UTF_8)) }
                        LogBus.i("diagnostics", "Redacted diagnostic report saved using the document picker")
                        toast("Diagnostic log saved. You can now attach the .txt file")
                    } catch (e: Exception) {
                        LogBus.e("diagnostics", "Document picker save failed: ${e.javaClass.simpleName}")
                        toast("Could not write the diagnostic log")
                    }
                } else if (resultCode != RESULT_CANCELED) {
                    toast("Diagnostic log was not saved")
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
