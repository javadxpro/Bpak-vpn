package com.bpak.vpn.ui

import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.bpak.vpn.core.*
import com.bpak.vpn.data.Container
import com.bpak.vpn.core.Subscription
import com.bpak.vpn.engine.EngineRegistry
import com.bpak.vpn.util.LogBus
import com.bpak.vpn.util.VpnSnapshot

interface ScreenFactory {
    val id: String
    val title: String
    fun create(activity: MainActivity): View
}

object Screens {
    fun all(): List<ScreenFactory> = listOf(
        HomeScreen, ProfileListScreen, ConfigEditorScreen, ImportScreen, SubscriptionScreen,
        AppRoutingScreen, DnsScreen, AdvancedNetworkScreen, MonitoringScreen, DiagnosticsScreen,
        EngineScreen, SettingsScreen, AboutScreen
    )
}

object HomeScreen : ScreenFactory {
    override val id = "home"
    override val title = "Dashboard"

    override fun create(activity: MainActivity): View {
        val p = Theme.current
        val root = activity.screenContainer()
        val state = activity.state()
        val profiles = Container.profiles.list()

        val hero = activity.card().apply { setPadding(activity.dp(20), activity.dp(20), activity.dp(20), activity.dp(20)) }
        hero.addView(activity.label("CONNECTION"))
        val stateColor = when (state.state) {
            ConnectionState.CONNECTED -> p.success
            ConnectionState.FAILED -> p.danger
            ConnectionState.DISCONNECTED -> p.muted
            else -> p.warning
        }
        hero.addView(activity.heading(state.state.name.replace('_', ' '), 26f).apply { setTextColor(stateColor) })
        val selected = Container.profiles.byId(Container.settings.selectedProfileId)
        hero.addView(activity.body(selected?.name ?: "No configuration selected", 16f))
        if (selected != null) {
            hero.addView(activity.body("${selected.protocol.display} · ${Redaction.safeServer(selected.server)}:${selected.serverPort}", 13f, true))
        }
        val buttonRow = activity.row().apply { setPadding(0, activity.dp(16), 0, 0) }
        if (state.isActive) {
            buttonRow.addView(activity.primaryButton("Disconnect") { activity.disconnect() })
            buttonRow.addView(activity.secondaryButton("Reconnect") { activity.reconnect(state.profileId) })
        } else {
            buttonRow.addView(activity.primaryButton("Connect") {
                if (selected == null) activity.toast("Import or select a configuration first")
                else activity.connect(selected.id)
            })
        }
        hero.addView(buttonRow)
        if (selected != null) {
            val caps = EngineCapabilities.ALL.filter { selected.protocol in it.protocols }
            hero.addView(activity.body(
                "Engines for this protocol: " + (caps.joinToString { it.engine.display }.ifBlank { "none in this build" }),
                12f, true
            ))
        }
        root.addView(hero)

        val stats = activity.card().apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dp(12)
            }
        }
        stats.addView(activity.label("LIVE TRAFFIC"))
        stats.addView(activity.heading("${formatBytes(state.downSpeed)}/s  ↓   ${formatBytes(state.upSpeed)}/s  ↑", 18f))
        stats.addView(activity.body("Total ${formatBytes(state.downBytes)} down · ${formatBytes(state.upBytes)} up · " +
            "duration ${if (state.connectedSince > 0) formatDuration(System.currentTimeMillis() - state.connectedSince) else "—"}", 13f, true))
        stats.addView(activity.body("Active engine: ${state.engine?.display ?: "—"} · Interface: ${state.tunInterface.ifBlank { "—" }} · " +
            "Latency: ${if (state.latencyMs >= 0) "${state.latencyMs} ms" else "n/a"}", 12f, true))
        val chart = SpeedChartView(activity).apply {
            submit(state.speedHistory)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(110)).apply { topMargin = activity.dp(10) }
        }
        stats.addView(chart)
        root.addView(stats)

        if (state.lastError.isNotBlank()) {
            val error = activity.card().apply { background = rounded(p.surface, 12, p.danger) }
            error.addView(activity.body("Last error: ${Redaction.redact(state.lastError)}", 13f).apply { setTextColor(p.danger) })
            root.addView(error)
        }

        val quick = activity.card()
        quick.addView(activity.section("Quick actions"))
        quick.addView(activity.row(
            activity.secondaryButton("Import") { activity.navigate("import") },
            activity.secondaryButton("Profiles (${profiles.size})") { activity.navigate("profiles") },
            activity.secondaryButton("Monitoring") { activity.navigate("monitoring") }
        ))
        quick.addView(activity.row(
            activity.secondaryButton("Diagnostics") { activity.navigate("diagnostics") },
            activity.secondaryButton("Engines") { activity.navigate("engines") },
            activity.secondaryButton("App routing") { activity.navigate("routing") }
        ))
        root.addView(quick)

        val history = Container.history.list().take(3)
        if (history.isNotEmpty()) {
            val card = activity.card()
            card.addView(activity.section("Recent connections"))
            history.forEach { record ->
                card.addView(activity.body("${record.profileName} · ${record.engine} · ${record.result} · " +
                    "${formatBytes(record.downBytes + record.upBytes)}", 12f, true))
            }
            root.addView(card)
        }
        return activity.scrollable(root)
    }
}

object ProfileListScreen : ScreenFactory {
    override val id = "profiles"
    override val title = "Configurations"

    override fun create(activity: MainActivity): View {
        val root = activity.screenContainer()
        val p = Theme.current
        root.addView(activity.heading("Saved configurations", 20f))
        root.addView(activity.body("Imported credentials are stored encrypted. Unknown fields are preserved.", 12f, true))
        val search = activity.input("Search by name, server or protocol")
        root.addView(search)
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)

        fun render() {
            list.removeAllViews()
            val query = search.text.toString().trim().lowercase()
            val profiles = Container.profiles.list().filter {
                query.isBlank() || it.name.lowercase().contains(query) || it.server.lowercase().contains(query) ||
                    it.protocol.display.lowercase().contains(query)
            }
            if (profiles.isEmpty()) {
                list.addView(activity.body("No configurations yet. Use Import to add one.", 14f, true))
                return
            }
            for (profile in profiles) {
                val card = activity.card().apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = activity.dp(10)
                    }
                }
                card.addView(activity.heading(profile.name, 16f))
                card.addView(activity.body("${profile.protocol.display} · ${Redaction.safeServer(profile.server)}:${profile.serverPort} · ${profile.group}", 12f, true))
                card.addView(activity.body("Format: ${profile.format} · Source: ${profile.source} · " +
                    "Preserved fields: ${profile.fields.size}", 11f, true))
                val issues = Validator.validate(profile).filter { it.severity == Severity.ERROR }
                if (issues.isNotEmpty()) card.addView(activity.body("Invalid: ${issues.first().message}", 12f).apply { setTextColor(p.danger) })
                val selection = EngineSelector.select(profile, EngineRegistry.buildAll(activity).keys)
                val engineText = when (selection) {
                    is Selection.Success -> selection.engine.display
                    is Selection.Unsupported -> "Unsupported: ${selection.reason.take(40)}"
                }
                card.addView(activity.badge(engineText, if (selection is Selection.Success) p.success else p.warning))
                val buttons = activity.row(
                    activity.primaryButton("Connect") {
                        Container.settings.selectedProfileId = profile.id
                        activity.connect(profile.id)
                    },
                    activity.secondaryButton("Edit") {
                        ConfigEditorScreen.profileId = profile.id
                        activity.navigate("editor")
                    },
                    activity.secondaryButton("Copy") {
                        val copy = Container.profiles.duplicate(profile.id)
                        activity.toast(if (copy != null) "Configuration duplicated" else "Duplicate failed")
                        render()
                    }
                )
                card.addView(buttons)
                card.addView(activity.row(
                    activity.secondaryButton("Export") { activity.shareRawText(profile.export()) },
                    activity.dangerButton("Delete") {
                        Container.profiles.delete(profile.id)
                        activity.toast("Configuration deleted")
                        render()
                    }
                ))
                list.addView(card)
            }
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { render() }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        render()
        val actions = activity.row(
            activity.primaryButton("Import") { activity.navigate("import") },
            activity.secondaryButton("New") { ConfigEditorScreen.profileId = ""; activity.navigate("editor") },
            activity.secondaryButton("Export all (redacted)") { activity.shareText(Container.profiles.exportAll()) }
        )
        root.addView(actions)
        return activity.scrollable(root)
    }
}

object ConfigEditorScreen : ScreenFactory {
    override val id = "editor"
    override val title = "Configuration editor"
    var profileId: String = ""

    override fun create(activity: MainActivity): View {
        val root = activity.screenContainer()
        val existing = profileId.takeIf { it.isNotBlank() }?.let { Container.profiles.byId(it) }
        root.addView(activity.heading(if (existing == null) "New configuration" else "Edit configuration", 20f))
        root.addView(activity.body("The raw configuration is the source of truth. Unknown fields are preserved on save.", 12f, true))
        val name = activity.input("Display name", existing?.name ?: "")
        val group = activity.input("Group", existing?.group ?: "Default")
        val raw = activity.input("Raw configuration (share link, JSON, .ovpn or wg.conf)", existing?.raw ?: "", multiline = true)
        root.addView(activity.section("Identity"))
        root.addView(name); root.addView(group)
        root.addView(activity.section("Raw configuration"))
        root.addView(raw)
        val issuesView = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(issuesView)

        fun showIssues(text: String) {
            val parsed = ConfigParser.parseSingle(text, source = "manual")
            issuesView.removeAllViews()
            issuesView.addView(activity.label("Detected: ${parsed.detectedProtocol.display} / ${parsed.format}"))
            val issues = parsed.issues.take(12)
            if (issues.isEmpty()) issuesView.addView(activity.body("No validation issues found.", 12f))
            issues.forEach { issue ->
                issuesView.addView(activity.body("${issue}", 12f).apply {
                    setTextColor(when (issue.severity) {
                        Severity.ERROR -> Theme.current.danger
                        Severity.WARNING -> Theme.current.warning
                        else -> Theme.current.muted
                    })
                })
            }
        }
        showIssues(raw.text.toString())
        raw.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { showIssues(s.toString()) }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        root.addView(activity.row(
            activity.primaryButton("Validate & save") {
                val text = raw.text.toString()
                val result = ConfigParser.parseSingle(text, source = "manual")
                val profile = result.first
                if (profile == null || result.detectedProtocol == Protocol.UNKNOWN) {
                    activity.toast("Could not detect a supported configuration format")
                    return@primaryButton
                }
                val errors = Validator.validate(profile).filter { it.severity == Severity.ERROR }
                if (errors.isNotEmpty()) {
                    activity.toast("Cannot save: ${errors.first().message}")
                    return@primaryButton
                }
                val id = existing?.id ?: "p" + Encoding.sha256Hex(text + System.currentTimeMillis()).take(16)
                val saved = profile.copy(
                    id = id,
                    name = name.text.toString().ifBlank { profile.name },
                    group = group.text.toString().ifBlank { "Default" },
                    createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )
                Container.profiles.update(saved)
                Container.settings.selectedProfileId = id
                profileId = id
                activity.toast("Configuration saved")
                activity.navigate("profiles")
            },
            activity.secondaryButton("Paste clipboard") {
                val manager = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                raw.setText(manager?.primaryClip?.getItemAt(0)?.text?.toString() ?: "")
            },
            activity.secondaryButton("Back") { activity.navigate("profiles") }
        ))
        return activity.scrollable(root)
    }
}

object ImportScreen : ScreenFactory {
    override val id = "import"
    override val title = "Import configuration"

    override fun create(activity: MainActivity): View {
        val root = activity.screenContainer()
        root.addView(activity.heading("Import", 20f))
        root.addView(activity.body("Files, clipboard, QR codes, URLs and subscriptions. Credentials are encrypted at rest.", 12f, true))
        val group = activity.input("Group name", "Default")
        root.addView(activity.section("Target group"))
        root.addView(group)
        val text = activity.input("Paste share links, JSON, .ovpn, wg.conf or a subscription body", "", multiline = true)
        root.addView(activity.section("Paste / clipboard"))
        root.addView(text)
        val resultView = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(resultView)

        fun doImport(content: String, source: String, onDone: (() -> Unit)? = null) {
            if (content.isBlank()) { activity.toast("Nothing to import"); return }
            val result = activity.import(content, source, group.text.toString().ifBlank { "Default" })
            resultView.removeAllViews()
            resultView.addView(activity.body("Imported ${result.profiles.size} configuration(s) · ${result.issues.size} note(s)", 13f))
            result.issues.take(15).forEach { issue ->
                resultView.addView(activity.body(issue.toString(), 11f, true))
            }
            Container.settings.selectedProfileId = result.first?.id ?: Container.settings.selectedProfileId
            activity.toast("Imported ${result.profiles.size} configuration(s)")
            onDone?.invoke()
        }

        root.addView(activity.row(
            activity.primaryButton("Import pasted") { doImport(text.text.toString(), "paste") },
            activity.secondaryButton("Paste clipboard") {
                val manager = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                text.setText(manager?.primaryClip?.getItemAt(0)?.text?.toString() ?: "")
            }
        ))
        root.addView(activity.section("Other sources"))
        root.addView(activity.row(
            activity.secondaryButton("Open local file") { activity.openFile() },
            activity.secondaryButton("Scan QR code") { activity.openQrScanner() }
        ))
        val url = activity.input("https://example.com/subscription")
        root.addView(url)
        root.addView(activity.row(
            activity.secondaryButton("Import from URL") {
                val link = url.text.toString().trim()
                activity.async({
                    val fetched = Container.subscriptions.fetch(link, "")
                    fetched.body?.let { doImportFromBackground(it, "url:$link", group.text.toString()); "Fetched and imported ${fetched.body.lines().size} line(s)" }
                        ?: "Fetch failed: ${fetched.error}"
                }) { message -> activity.toast(message); activity.refresh() }
            },
            activity.secondaryButton("Add as subscription") {
                val link = url.text.toString().trim()
                if (!link.startsWith("http")) { activity.toast("Enter a valid URL"); return@secondaryButton }
                Container.subscriptions.add(
                    Subscription(
                        id = "s" + Encoding.sha256Hex(link).take(12),
                        name = link.substringAfterLast('/').take(40).ifBlank { "Subscription" },
                        url = link, group = group.text.toString().ifBlank { "Subscriptions" }
                    )
                )
                activity.toast("Subscription added; open Subscription manager to update it")
                activity.navigate("subscriptions")
            }
        ))
        return activity.scrollable(root)
    }

    private fun doImportFromBackground(content: String, source: String, group: String) {
        Container.profiles.importText(content, source, group)
    }
}

object SubscriptionScreen : ScreenFactory {
    override val id = "subscriptions"
    override val title = "Subscriptions"

    override fun create(activity: MainActivity): View {
        val root = activity.screenContainer()
        root.addView(activity.heading("Subscription manager", 20f))
        root.addView(activity.body("Updates are fetched over HTTPS when possible. ETag is used to avoid redundant downloads.", 12f, true))
        val url = activity.input("https://example.com/subscription")
        root.addView(url)
        root.addView(activity.primaryButton("Add subscription") {
            val link = url.text.toString().trim()
            if (!link.startsWith("http")) { activity.toast("Enter a valid http(s) URL"); return@primaryButton }
            Container.subscriptions.add(
                Subscription(id = "s" + Encoding.sha256Hex(link).take(12), name = "Subscription", url = link)
            )
            activity.toast("Subscription added")
            activity.refresh()
        })
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        for (s in Container.subscriptions.list()) {
            val card = activity.card()
            card.addView(activity.heading(s.name, 15f))
            card.addView(activity.body("URL: ${Redaction.redact(s.url)}", 11f, true))
            card.addView(activity.body("Group: ${s.group} · Nodes: ${s.profileIds.size} · " +
                "Updated: ${if (s.lastUpdated > 0) java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(s.lastUpdated) else "never"}", 11f, true))
            if (s.lastError.isNotBlank()) card.addView(activity.body("Error: ${s.lastError}", 11f).apply { setTextColor(Theme.current.danger) })
            card.addView(activity.toggle("Enabled", s.enabled) { value -> Container.subscriptions.update(s.copy(enabled = value)) })
            card.addView(activity.row(
                activity.primaryButton("Update") {
                    activity.async({
                        val fetched = Container.subscriptions.fetch(s.url, s.lastEtag)
                        when {
                            fetched.error.isNotBlank() -> {
                                Container.subscriptions.update(s.copy(lastError = fetched.error))
                                "Update failed: ${fetched.error}"
                            }
                            fetched.notModified -> {
                                Container.subscriptions.update(s.copy(lastUpdated = System.currentTimeMillis(), lastError = ""))
                                "Subscription unchanged (HTTP 304)"
                            }
                            else -> {
                                val result = SubscriptionParser.parse(fetched.body!!, "subscription:${s.id}", s.group)
                                val added = Container.profiles.addAll(result.profiles)
                                Container.subscriptions.update(s.copy(
                                    lastUpdated = System.currentTimeMillis(), lastEtag = fetched.etag, lastError = "",
                                    profileIds = result.profiles.map { it.id }.toSet()
                                ))
                                "Updated: ${result.profiles.size} nodes, $added new"
                            }
                        }
                    }) { message -> activity.toast(message); activity.refresh() }
                },
                activity.dangerButton("Remove") {
                    Container.subscriptions.remove(s.id)
                    activity.toast("Subscription removed")
                    activity.refresh()
                }
            ))
            list.addView(card)
        }
        if (Container.subscriptions.list().isEmpty()) root.addView(activity.body("No subscriptions yet.", 13f, true))
        return activity.scrollable(root)
    }
}
