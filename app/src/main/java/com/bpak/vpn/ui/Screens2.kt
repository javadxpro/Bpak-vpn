package com.bpak.vpn.ui

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.bpak.vpn.core.*
import com.bpak.vpn.data.Container
import com.bpak.vpn.engine.EngineRegistry
import com.bpak.vpn.util.LogBus
import com.bpak.vpn.util.StateBus
import java.net.InetSocketAddress
import java.net.Socket

object AppRoutingScreen : ScreenFactory {
    override val id = "routing"
    override val title = "App routing"

    data class AppEntry(val pkg: String, val label: String)

    private fun installed(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching { pm.queryIntentActivities(main, 0) }.getOrNull() ?: emptyList()
        return resolved.map { info ->
            val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(info.activityInfo.packageName)
            AppEntry(info.activityInfo.packageName, label)
        }.distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
    }

    override fun create(activity: MainActivity): View {
        val root = activity.screenContainer()
        var policy = Container.settings.routing()
        root.addView(activity.heading("Per-application routing", 20f))
        root.addView(activity.body("Split tunnelling is applied by VpnService and is independent of the selected engine.", 12f, true))
        val modes = listOf("All applications", "Include only selected", "Exclude selected")
        root.addView(activity.section("Mode"))
        root.addView(activity.spinner(modes, policy.mode.ordinal) { index ->
            policy = policy.copy(mode = RoutingMode.values()[index])
            Container.settings.update(routing = policy)
        })
        root.addView(activity.toggle("Bypass local network", policy.bypassLan) {
            policy = policy.copy(bypassLan = it)
            Container.settings.update(routing = policy)
        })
        root.addView(activity.body("Selected packages: ${policy.packages.size}", 12f, true))
        val search = activity.input("Search installed applications")
        root.addView(activity.section("Installed applications"))
        root.addView(search)
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        val apps = installed(activity)

        fun render() {
            list.removeAllViews()
            val query = search.text.toString().lowercase()
            val shown = apps.filter { query.isBlank() || it.label.lowercase().contains(query) || it.pkg.lowercase().contains(query) }.take(120)
            for (app in shown) {
                val check = CheckBox(activity).apply {
                    text = "${app.label}  (${app.pkg})"
                    setTextColor(Theme.current.text)
                    textSize = 12f
                    isChecked = policy.packages.contains(app.pkg)
                    setOnCheckedChangeListener { _, checked ->
                        policy = RoutePlanner.toggleApp(policy, app.pkg, checked)
                        Container.settings.update(routing = policy)
                    }
                }
                list.addView(check)
            }
            if (shown.isEmpty()) list.addView(activity.body("No matching applications.", 12f, true))
            if (apps.size > 120) list.addView(activity.body("Showing the first 120 of ${apps.size} applications. Use search to narrow.", 11f, true))
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { render() }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        render()
        root.addView(activity.row(
            activity.secondaryButton("Clear selection") {
                policy = policy.copy(packages = emptySet())
                Container.settings.update(routing = policy)
                render()
            },
            activity.secondaryButton("Select all visible") {
                val query = search.text.toString().lowercase()
                val visible = apps.filter { query.isBlank() || it.label.lowercase().contains(query) }.take(120).map { it.pkg }
                policy = policy.copy(packages = policy.packages + visible)
                Container.settings.update(routing = policy)
                render()
            }
        ))
        return activity.scrollable(root)
    }
}

object DnsScreen : ScreenFactory {
    override val id = "dns"
    override val title = "DNS settings"

    override fun create(activity: MainActivity): View {
        val root = activity.screenContainer()
        var dns = Container.settings.dns()
        root.addView(activity.heading("DNS", 20f))
        root.addView(activity.body("Queries sent to the virtual TUN DNS address are forwarded over a protected socket.", 12f, true))
        root.addView(activity.section("Resolution mode"))
        val modes = listOf("DNS over HTTPS", "DNS over TLS", "Custom UDP resolver", "Plain DNS over TCP", "System-like fallback")
        val modeOrder = listOf(DnsMode.DOH, DnsMode.DOT, DnsMode.CUSTOM_UDP, DnsMode.SYSTEM, DnsMode.TUNNEL)
        root.addView(activity.spinner(modes, modeOrder.indexOf(dns.mode).coerceAtLeast(0)) { index ->
            dns = dns.copy(mode = modeOrder[index])
        })
        val doh = activity.input("DoH endpoint", dns.dohUrl)
        val dot = activity.input("DoT hostname", dns.dotHost)
        val servers = activity.input("Resolver IPs (comma separated)", dns.servers.joinToString(", "))
        root.addView(activity.section("Endpoints"))
        root.addView(doh); root.addView(dot); root.addView(servers)
        root.addView(activity.section("Leak protection"))
        root.addView(activity.toggle("Prevent plaintext DNS to system resolvers", dns.blockPlaintextDns) { dns = dns.copy(blockPlaintextDns = it) })
        root.addView(activity.toggle("Force all DNS through the selected resolver", dns.leakProtection) { dns = dns.copy(leakProtection = it) })
        root.addView(activity.body(
            "Note: the resolver endpoint itself is reached outside the tunnel (VpnService.protect). " +
                "This prevents plaintext DNS leaks but is not an anonymity guarantee.", 11f, true
        ))
        root.addView(activity.primaryButton("Save DNS settings") {
            val parsedServers = servers.text.toString().split(",").map { it.trim() }.filter { it.isNotBlank() }
            dns = dns.copy(
                dohUrl = doh.text.toString().trim(),
                dotHost = dot.text.toString().trim(),
                servers = parsedServers.ifEmpty { listOf("1.1.1.1") }
            )
            Container.settings.update(dns = dns)
            activity.toast("DNS settings saved (applies on next connect)")
        })
        return activity.scrollable(root)
    }
}

object AdvancedNetworkScreen : ScreenFactory {
    override val id = "advanced"
    override val title = "Advanced network"

    override fun create(activity: MainActivity): View {
        val root = activity.screenContainer()
        var network = Container.settings.network()
        var routing = Container.settings.routing()
        root.addView(activity.heading("Advanced network settings", 20f))
        val mtu = activity.input("MTU (576–9000)", network.mtu.toString())
        val timeout = activity.input("Connection timeout (ms)", network.connectTimeoutMs.toString())
        root.addView(activity.section("Interface"))
        root.addView(mtu); root.addView(timeout)
        root.addView(activity.toggle("IPv6 (TUN address + default route)", network.ipv6Enabled) { network = network.copy(ipv6Enabled = it) })
        root.addView(activity.toggle("Local network bypass", network.allowLanBypass) { network = network.copy(allowLanBypass = it) })
        root.addView(activity.section("Resilience"))
        root.addView(activity.toggle("Automatic reconnection", network.autoReconnect) { network = network.copy(autoReconnect = it) })
        root.addView(activity.toggle("Reconnect after device boot", network.persistAcrossReboot) { network = network.copy(persistAcrossReboot = it) })
        root.addView(activity.toggle("Best-effort kill switch", network.killSwitch) { network = network.copy(killSwitch = it) })
        root.addView(activity.body(
            "Kill switch keeps the TUN up with no packet forwarding after an engine failure. " +
                "Only Android's system setting 'Block connections without VPN' provides a hard guarantee.", 11f, true
        ))
        root.addView(activity.section("Routing rules (advanced)"))
        root.addView(activity.body("Domain, IP and GeoIP rules are exported to engines that support them (libbox).", 11f, true))
        val domains = activity.input("Domain rules, one per line (domain:example.com)", routing.domainRules.joinToString("\n"), multiline = true)
        val ips = activity.input("IP/CIDR rules, one per line", routing.ipRules.joinToString("\n"), multiline = true)
        val geo = activity.input("GeoIP rules, one per line", routing.geoIpRules.joinToString("\n"), multiline = true)
        root.addView(domains); root.addView(ips); root.addView(geo)
        val invalid = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(invalid)
        root.addView(activity.primaryButton("Save network settings") {
            val mtuValue = mtu.text.toString().toIntOrNull()
            if (mtuValue == null || mtuValue !in 576..9000) { activity.toast("MTU must be between 576 and 9000"); return@primaryButton }
            val timeoutValue = timeout.text.toString().toLongOrNull() ?: 15_000L
            network = network.copy(mtu = mtuValue, connectTimeoutMs = timeoutValue.coerceIn(1000L, 120_000L))
            val ipRules = ips.text.toString().lines().map { it.trim() }.filter { it.isNotBlank() }
            val bad = ipRules.filter { !RoutePlanner.validateCidr(it) }
            invalid.removeAllViews()
            if (bad.isNotEmpty()) {
                invalid.addView(activity.body("Invalid CIDRs ignored: ${bad.joinToString()}", 12f).apply { setTextColor(Theme.current.danger) })
            }
            routing = routing.copy(
                domainRules = domains.text.toString().lines().map { it.trim() }.filter { it.isNotBlank() },
                ipRules = ipRules.filter { RoutePlanner.validateCidr(it) },
                geoIpRules = geo.text.toString().lines().map { it.trim() }.filter { it.isNotBlank() }
            )
            Container.settings.update(routing = routing, network = network)
            activity.toast("Network settings saved (applies on next connect)")
        })
        return activity.scrollable(root)
    }
}

object MonitoringScreen : ScreenFactory {
    override val id = "monitoring"
    override val title = "Monitoring"

    override fun create(activity: MainActivity): View = object : LinearLayout(activity) {
        private val listener: (com.bpak.vpn.util.VpnSnapshot) -> Unit = { render(it) }
        private lateinit var values: TextView
        private lateinit var chart: SpeedChartView
        private lateinit var details: TextView

        init {
            orientation = VERTICAL
            setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(24))
            addView(context.heading("Live monitoring", 20f))
            values = context.heading("", 18f)
            addView(values)
            chart = SpeedChartView(context).apply {
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, context.dp(160))
            }
            addView(chart)
            details = context.body("", 13f)
            addView(details)
            addView(context.section("Packet loss"))
            addView(context.body("Not measurable from VpnService without an active probe stream. " +
                "The dashboard shows dropped non-DNS UDP packets instead of inventing a packet-loss figure.", 12f, true))
            addView(context.section("Diagnostic log"))
            addView(LogView(context))
            StateBus.addListener(listener)
        }

        private fun render(snapshot: com.bpak.vpn.util.VpnSnapshot) {
            values.text = "${formatBytes(snapshot.downSpeed)}/s ↓   ${formatBytes(snapshot.upSpeed)}/s ↑"
            chart.submit(snapshot.speedHistory)
            details.text = "State: ${snapshot.state} · Duration: " +
                "${if (snapshot.connectedSince > 0) formatDuration(System.currentTimeMillis() - snapshot.connectedSince) else "—"}\n" +
                "Downloaded: ${formatBytes(snapshot.downBytes)} · Uploaded: ${formatBytes(snapshot.upBytes)}\n" +
                "Protocol: ${snapshot.protocol} · Engine: ${snapshot.engine?.display ?: "—"}\n" +
                "Server: ${snapshot.server} · Interface: ${snapshot.tunInterface.ifBlank { "—" }}\n" +
                "Latency to server: ${if (snapshot.latencyMs >= 0) "${snapshot.latencyMs} ms" else "n/a"}\n" +
                "Dropped UDP packets: ${snapshot.droppedPackets}\n" +
                "Last error: ${snapshot.lastError.ifBlank { "none" }}"
        }

        override fun onDetachedFromWindow() {
            StateBus.removeListener(listener)
            super.onDetachedFromWindow()
        }
    }
}

object DiagnosticsScreen : ScreenFactory {
    override val id = "diagnostics"
    override val title = "Diagnostics"

    override fun create(activity: MainActivity): View {
        val root = activity.screenContainer()
        root.addView(activity.heading("Diagnostics", 20f))
        val results = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(results)
        root.addView(activity.primaryButton("Run checks") {
            results.removeAllViews()
            results.addView(activity.body("Running…", 13f, true))
            activity.async({
                val report = StringBuilder()
                val profile = Container.profiles.byId(Container.settings.selectedProfileId)
                if (profile == null) report.append("FAIL  No configuration selected\n")
                else {
                    val validation = Validator.validate(profile)
                    report.append(if (validation.none { it.severity == Severity.ERROR }) "PASS  Configuration validation\n" else "FAIL  Configuration validation\n")
                    validation.forEach { report.append("      ${it}\n") }
                    val engines = EngineRegistry.buildAll(activity)
                    report.append("INFO  Installed engines: ${engines.keys.joinToString { it.display }}\n")
                    val selection = EngineSelector.select(profile, engines.keys)
                    report.append(when (selection) {
                        is Selection.Success -> "PASS  Engine selection: ${selection.engine.display}\n"
                        is Selection.Unsupported -> "FAIL  Engine selection: ${selection.reason}\n"
                    })
                    try {
                        val socket = Socket()
                        socket.connect(InetSocketAddress(profile.server, profile.serverPort), 5000)
                        socket.close()
                        report.append("PASS  TCP reachability to ${Redaction.safeServer(profile.server)}:${profile.serverPort}\n")
                    } catch (e: Exception) {
                        report.append("FAIL  TCP reachability: ${e.javaClass.simpleName}\n")
                    }
                    val config = SingBoxConfig.build(profile)
                    report.append(if (config == null) "INFO  No sing-box config generated for this format\n" else "PASS  sing-box config generated (${config.length} bytes)\n")
                }
                report.append("INFO  Saved profiles: ${Container.profiles.list().size}\n")
                report.append("INFO  Subscriptions: ${Container.subscriptions.list().size}\n")
                report.append("INFO  Connection history entries: ${Container.history.list().size}\n")
                report.append("INFO  Split-tunnel packages: ${Container.settings.routing().packages.size}\n")
                report.toString()
            }) { text ->
                results.removeAllViews()
                text.lines().forEach { line ->
                    results.addView(activity.body(line, 12f).apply {
                        setTextColor(when {
                            line.startsWith("FAIL") -> Theme.current.danger
                            line.startsWith("PASS") -> Theme.current.success
                            else -> Theme.current.muted
                        })
                    })
                }
            }
        })
        fun buildDiagnosticReport(): String {
            val snapshot = StateBus.get()
            @Suppress("DEPRECATION")
            val appVersion = runCatching {
                activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
            }.getOrNull() ?: "unknown"
            return buildString {
                append("Bpak VPN diagnostic report\n")
                append("App version: ${Redaction.redact(appVersion)}\n")
                append("Android API: ${android.os.Build.VERSION.SDK_INT}\n")
                append("State: ${snapshot.state}\n")
                append("Profile: ${Redaction.redact(snapshot.profileName.ifBlank { "<none>" })}\n")
                append("Protocol: ${Redaction.redact(snapshot.protocol.ifBlank { "<none>" })}\n")
                append("Engine: ${Redaction.redact(snapshot.engine?.display ?: "<none>")}\n")
                append("Server: ${Redaction.redact(Redaction.safeServer(snapshot.server))}\n")
                append("Traffic: rx=${snapshot.downBytes} bytes, tx=${snapshot.upBytes} bytes\n")
                append("Last error: ${Redaction.redact(snapshot.lastError.ifBlank { "none" })}\n")
                append("Saved profiles: ${Container.profiles.list().size}\n")
                append("Installed engines: ${EngineRegistry.buildAll(activity).keys.joinToString { it.display }}\n")
                append("Logs (up to 500 recent entries; redacted):\n")
                LogBus.snapshot().forEach { append(Redaction.redact(it)).append('\n') }
                append("\nRaw profile contents are not included. Secret redaction is best-effort; review before sharing.\n")
                append("This report may include the VPN server hostname or IP address.\n")
            }
        }
        root.addView(activity.primaryButton("Save redacted logs to Documents") {
            activity.saveDiagnosticReport(buildDiagnosticReport())
        })
        root.addView(activity.row(
            activity.secondaryButton("Share redacted report") {
                activity.shareText(buildDiagnosticReport())
            },
            activity.secondaryButton("Clear logs") {
                LogBus.clear()
                LogBus.log("diagnostics", "In-memory log buffer cleared by user")
                activity.toast("In-memory log buffer cleared; exported Documents files are not deleted")
            }
        ))
        root.addView(activity.section("Live log (redacted)"))
        root.addView(LogView(activity))
        return activity.scrollable(root)
    }
}

object EngineScreen : ScreenFactory {
    override val id = "engines"
    override val title = "Engine management"

    override fun create(activity: MainActivity): View {
        val root = activity.screenContainer()
        root.addView(activity.heading("Engine management", 20f))
        root.addView(activity.body("One VpnService, multiple engines behind a common interface. Only installed engines can be selected.", 12f, true))
        val available = EngineRegistry.buildAll(activity).keys
        for (cap in EngineCapabilities.ALL) {
            val card = activity.card()
            card.addView(activity.heading(cap.engine.display, 16f))
            card.addView(activity.body(cap.engine.description, 12f, true))
            card.addView(activity.badge(EngineSelector.status(cap.engine, available),
                if (cap.engine in available) Theme.current.success else Theme.current.warning))
            card.addView(activity.body("Protocols: ${cap.protocols.joinToString { it.display }}", 11f, true))
            card.addView(activity.body("Transports: ${cap.transports.joinToString { it.name.lowercase() }}", 11f, true))
            if (cap.note.isNotBlank()) card.addView(activity.body(cap.note, 11f, true))
            root.addView(card)
        }
        val missing = EngineCapabilities.ALL.filter { it.engine !in available }
        if (missing.isNotEmpty()) {
            val card = activity.card()
            card.addView(activity.section("Not installed"))
            card.addView(activity.body(
                "CI is configured to source-build and bundle the GPL-3.0 libbox AAR, but that APK build has " +
                    "not yet been verified in this branch. For a local source build, run tools/build-libbox.sh " +
                    "before Gradle; no prebuilt libbox binary is stored in this repository.", 12f, true
            ))
            root.addView(card)
        }
        return activity.scrollable(root)
    }
}

object SettingsScreen : ScreenFactory {
    override val id = "settings"
    override val title = "General settings"

    override fun create(activity: MainActivity): View {
        val root = activity.screenContainer()
        val settings = Container.settings
        root.addView(activity.heading("Settings", 20f))
        root.addView(activity.section("Appearance"))
        root.addView(activity.body("Choose System, Light or Dark. Theme changes apply immediately.", 12f, true))
        val appearanceGroup = RadioGroup(activity).apply {
            orientation = RadioGroup.HORIZONTAL
            setPadding(0, activity.dp(4), 0, activity.dp(4))
        }
        val appearanceOptions = listOf("System", "Light", "Dark")
        val appearanceRadios = appearanceOptions.map { label ->
            RadioButton(activity).apply {
                text = label
                textSize = 13f
                setTextColor(Theme.current.text)
                id = View.generateViewId()
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }.also { appearanceGroup.addView(it) }
        }
        val selectedAppearance = when {
            settings.followSystemTheme -> 0
            settings.darkTheme -> 2
            else -> 1
        }
        appearanceRadios[selectedAppearance].isChecked = true
        appearanceGroup.setOnCheckedChangeListener { _, checkedId ->
            val selected = appearanceRadios.indexOfFirst { it.id == checkedId }
            if (selected < 0) return@setOnCheckedChangeListener
            settings.followSystemTheme = selected == 0
            settings.darkTheme = selected == 2
            activity.recreate()
        }
        root.addView(appearanceGroup)
        root.addView(activity.section("Accessibility"))
        root.addView(activity.toggle("Reduce motion", settings.reduceMotion) {
            settings.reduceMotion = it
        })
        root.addView(activity.body("Disables decorative screen transitions, button scaling and continuous status animation. Android's system animation setting is respected too.", 11f, true))
        root.addView(activity.section("Connection"))
        root.addView(activity.toggle("Connect automatically when the app opens", settings.autoConnectOnStart) {
            settings.autoConnectOnStart = it
        })
        root.addView(activity.toggle("Verbose engine logs", settings.verboseLogs) {
            settings.verboseLogs = it
        })
        val selected = Container.profiles.byId(settings.selectedProfileId)
        root.addView(activity.body("Default configuration: ${selected?.name ?: "none selected"}", 12f, true))
        root.addView(activity.section("Privacy"))
        root.addView(activity.body(
            "No telemetry, analytics, crash upload or advertising. Configurations are encrypted with an " +
                "Android Keystore key and excluded from backups. Logs are redacted and kept in memory unless " +
                "you explicitly export them. A report can include the server hostname/IP; raw profiles are " +
                "not added, and credential redaction is best-effort. Review it before sharing.", 12f, true
        ))
        root.addView(activity.row(
            activity.secondaryButton("Clear connection history") {
                Container.history.clear()
                activity.toast("History cleared")
            },
            activity.secondaryButton("Battery optimisation info") {
                activity.toast("For reliable background VPN, disable battery optimisation for Bpak VPN in Android settings")
            }
        ))
        return activity.scrollable(root)
    }
}

object AboutScreen : ScreenFactory {
    override val id = "about"
    override val title = "About & licenses"

    override fun create(activity: MainActivity): View {
        val root = activity.screenContainer()
        root.addView(activity.heading("Bpak VPN", 22f))
        root.addView(activity.body("Version 0.2.1 · Unified multi-protocol VPN client", 13f, true))
        val card = activity.card()
        card.addView(activity.section("Architecture"))
        card.addView(activity.body(
            "A single Android VpnService owns the TUN interface, DNS, routes and per-app rules. " +
                "Engines implement one common interface; the bundled Kotlin engine performs TCP relaying and " +
                "DNS forwarding. A source-built sing-box/libbox AAR is configured for CI APKs, but this branch's " +
                "AAR build and Android runtime integration are not yet verified.", 12f
        ))
        root.addView(card)
        val licenses = activity.card()
        licenses.addView(activity.section("Upstream projects and licenses"))
        listOf(
            "SagerNet/sing-box — GPL-3.0 (CI is configured to build libbox from pinned source; not yet verified)",
            "WireGuard/wireguard-android — Apache-2.0 (bundled tunnel AAR 1.0.20250531)",
            "OpenVPN/openvpn3 — AGPL-3.0 (research reference; not bundled)",
            "XTLS/Xray-core — MPL-2.0 (research reference; not bundled)",
            "amnezia-vpn/amneziawg-android — Apache-2.0 (reference)",
            "CluvexStudio/ZedSecure — AGPL-3.0 (architecture reference)",
            "Leadaxe/LxBox — GPL-3.0 (architecture reference)",
            "hiddify/hiddify-app — GPL-3.0 (architecture reference)",
            "ZXing — Apache-2.0 (QR decoding)",
            "This application — Apache-2.0"
        ).forEach { licenses.addView(activity.body(it, 11f, true)) }
        root.addView(licenses)
        val limits = activity.card()
        limits.addView(activity.section("Known limitations"))
        listOf(
            "Bundled engine relays TCP and DNS only; other UDP (QUIC, games) is dropped.",
            "REALITY, XTLS Vision, gRPC, HTTP/2, HTTPUpgrade and QUIC need the libbox engine; this branch's source build is not verified. XHTTP is not supported by pinned sing-box v1.14.9.",
            "OpenVPN .ovpn supports only mapped inline materials; IKEv2/IPsec, AmneziaWG, Psiphon, DNS tunnels and MASQUE still need separate engines. OpenConnect, Tailscale and Tor require raw sing-box JSON (Tor also needs a user-supplied binary).",
            "CI is configured to source-build the pinned libbox AAR; the build and APK contents have not yet been verified. Local source builds can run tools/build-libbox.sh.",
            "No physical-device or controlled-server integration tests have been performed in this repository yet."
        ).forEach { limits.addView(activity.body("• $it", 12f, true)) }
        root.addView(limits)
        root.addView(activity.body("See docs/ in the source repository for the full audit, compatibility matrix, architecture and test results.", 12f, true))
        return activity.scrollable(root)
    }
}
