package com.bpak.vpn.core

import com.bpak.vpn.core.JValue.*
import com.bpak.vpn.core.Json.arr

/** Builds a sing-box JSON configuration for the optional libbox engine. */
object SingBoxConfig {
    data class Options(
        val tunMtu: Int = 1500,
        val ipv6: Boolean = false,
        val dnsMode: DnsMode = DnsMode.DOH,
        val dohUrl: String = "https://cloudflare-dns.com/dns-query",
        val dotHost: String = "1dot1dot1dot1.cloudflare-dns.com",
        val dnsServers: List<String> = listOf("1.1.1.1", "8.8.8.8"),
        val includePackages: Set<String> = emptySet(),
        val excludePackages: Set<String> = emptySet(),
        val bypassLan: Boolean = true,
        val logLevel: String = "warn"
    )

    fun build(profile: VpnProfile, options: Options = Options()): String? {
        if (profile.format == ConfigFormat.SING_BOX_JSON) return mergeDocument(profile.raw, options)
        if (profile.format == ConfigFormat.V2RAY_JSON) return convertV2RayDocument(profile.raw, options)
        if (profile.format == ConfigFormat.CLASH_YAML) return null
        if (profile.protocol == Protocol.OPENVPN) {
            val endpoint = openVpnEndpoint(profile) ?: return null
            return buildConfig(endpoint, options, endpoint = true)
        }
        val outbound = outboundFor(profile) ?: return null
        return buildConfig(outbound as? JObj ?: return null, options)
    }

    private fun buildConfig(main: JObj, options: Options, endpoint: Boolean = false): String {
        val dnsServers = ArrayList<JValue>()
        when (options.dnsMode) {
            DnsMode.DOH -> dnsServers += JObj(linkedMapOf(
                "type" to JStr("https"), "server" to JStr(options.dohUrl), "tag" to JStr("dns-remote"),
                "detour" to JStr("proxy")
            ))
            DnsMode.DOT -> dnsServers += JObj(linkedMapOf(
                "type" to JStr("tls"), "server" to JStr(options.dotHost), "tag" to JStr("dns-remote"),
                "detour" to JStr("proxy")
            ))
            DnsMode.CUSTOM_UDP, DnsMode.TUNNEL -> options.dnsServers.forEach {
                dnsServers += JObj(linkedMapOf("type" to JStr("udp"), "server" to JStr(it), "tag" to JStr("dns-remote"), "detour" to JStr("proxy")))
            }
            DnsMode.SYSTEM -> dnsServers += JObj(linkedMapOf("type" to JStr("local"), "tag" to JStr("dns-local")))
        }
        dnsServers += JObj(linkedMapOf("type" to JStr("fakeip"), "tag" to JStr("dns-fake"), "inet4_range" to JStr("198.18.0.0/15")))

        val rules = ArrayList<JValue>()
        rules += JObj(linkedMapOf("protocol" to JStr("dns"), "action" to JStr("hijack-dns")))
        if (options.includePackages.isNotEmpty()) {
            rules += JObj(linkedMapOf("package_name" to arr(options.includePackages.map { JStr(it) }), "outbound" to JStr("proxy")))
        }
        if (options.excludePackages.isNotEmpty()) {
            rules += JObj(linkedMapOf("package_name" to arr(options.excludePackages.map { JStr(it) }), "outbound" to JStr("direct")))
        }
        if (options.bypassLan) rules += JObj(linkedMapOf("ip_is_private" to JBool(true), "outbound" to JStr("direct")))

        val direct = JObj(linkedMapOf("type" to JStr("direct"), "tag" to JStr("direct")))
        val config = JObj(linkedMapOf(
            "log" to JObj(linkedMapOf("level" to JStr(options.logLevel), "timestamp" to JBool(true))),
            "dns" to JObj(linkedMapOf(
                "servers" to arr(dnsServers), "strategy" to JStr(if (options.ipv6) "prefer_ipv6" else "ipv4_only"),
                "final" to JStr(if (options.dnsMode == DnsMode.SYSTEM) "dns-local" else "dns-remote")
            )),
            "inbounds" to arr(listOf(tunInbound(options))),
            "outbounds" to if (endpoint) arr(listOf(direct)) else arr(listOf(main, direct)),
            "route" to JObj(linkedMapOf(
                "rules" to arr(rules), "final" to JStr("proxy"), "auto_detect_interface" to JBool(true)
            ))
        ))
        if (endpoint) config.values["endpoints"] = arr(listOf(main))
        return Json.stringify(config)
    }

    private fun mergeDocument(raw: String, options: Options): String? {
        val parsed = Json.parseOrNull(raw) as? JObj ?: return null
        val root = JObj(LinkedHashMap(parsed.values))
        val inbounds = (root.values["inbounds"] as? JArr)?.values?.toMutableList() ?: mutableListOf()
        val hasTun = inbounds.any { it.string("type") == "tun" }
        if (!hasTun) inbounds += tunInbound(options)
        root.values["inbounds"] = arr(inbounds)
        if (root.values["log"] == null) root.values["log"] = JObj(linkedMapOf("level" to JStr(options.logLevel)))
        return Json.stringify(root)
    }

    private fun tunInbound(options: Options): JObj = JObj(linkedMapOf(
        "type" to JStr("tun"), "tag" to JStr("tun-in"),
        "mtu" to JNum(options.tunMtu.toString()),
        "auto_route" to JBool(false),
        "strict_route" to JBool(false),
        "platform" to JObj(linkedMapOf("http_proxy" to JObj(linkedMapOf("enabled" to JBool(false)))))
    ))

    /**
     * Converts the common, single-proxy V2Ray/Xray JSON form to sing-box.
     * Routing chains, multiple proxy outbounds, mKCP and XHTTP are rejected
     * rather than silently discarding semantics. The raw source remains stored.
     */
    private fun convertV2RayDocument(raw: String, options: Options): String? {
        val root = Json.parseOrNull(raw) as? JObj ?: return null
        val outbounds = root.get("outbounds")?.asArray() ?: return null
        val routing = root.get("routing")
        if (routing?.get("rules")?.asArray().orEmpty().isNotEmpty() ||
            routing?.get("balancers")?.asArray().orEmpty().isNotEmpty() ||
            root.get("observatory") != null || root.get("burstObservatory") != null) return null
        val proxyCandidates = outbounds.filter {
            val protocol = (it.string("protocol") ?: "").lowercase()
            protocol !in setOf("freedom", "blackhole", "dns")
        }
        if (proxyCandidates.size != 1) return null
        val main = convertV2RayOutbound(proxyCandidates.single()) ?: return null
        return buildConfig(main, options)
    }

    private fun convertV2RayOutbound(source: JValue): JObj? {
        val protocol = (source.string("protocol") ?: "").lowercase()
        val settings = source.get("settings")
        if (source.get("proxySettings") != null || source.get("mux") != null || source.get("sendThrough") != null) return null
        val serverConfig = when (protocol) {
            "vless", "vmess" -> settings?.get("vnext")?.asArray()?.firstOrNull()
            "trojan", "shadowsocks", "socks", "http" -> settings?.get("servers")?.asArray()?.firstOrNull()
            "freedom" -> null
            else -> return null
        }
        if (protocol != "freedom" && serverConfig == null) return null
        val serverList = when (protocol) {
            "vless", "vmess" -> settings?.get("vnext")?.asArray().orEmpty()
            "trojan", "shadowsocks", "socks", "http" -> settings?.get("servers")?.asArray().orEmpty()
            else -> emptyList()
        }
        if (serverList.size != 1) return null
        val server = serverConfig?.string("address") ?: ""
        val port = serverConfig?.int("port") ?: 0
        if (protocol != "freedom" && (server.isBlank() || port !in 1..65535)) return null
        val fields = linkedMapOf<String, JValue>("tag" to JStr("proxy"))
        if (server.isNotBlank()) fields["server"] = JStr(server)
        if (port > 0) fields["server_port"] = JNum(port.toString())
        when (protocol) {
            "vless", "vmess" -> {
                val users = serverConfig?.get("users")?.asArray().orEmpty()
                if (users.size != 1) return null
                val user = users.single()
                val id = user.string("id") ?: user.string("uuid") ?: return null
                fields["type"] = JStr(protocol)
                fields["uuid"] = JStr(id)
                if (protocol == "vless") {
                    val flow = user.string("flow") ?: ""
                    if (flow.isNotBlank()) fields["flow"] = JStr(flow)
                } else {
                    fields["security"] = JStr(user.string("security") ?: "auto")
                    val alterId = user.int("alterId") ?: user.string("alterId")?.toIntOrNull()
                        ?: user.int("alter_id") ?: user.string("alter_id")?.toIntOrNull() ?: 0
                    fields["alter_id"] = JNum(alterId.toString())
                }
            }
            "trojan" -> {
                fields["type"] = JStr("trojan")
                fields["password"] = JStr(serverConfig?.string("password") ?: return null)
            }
            "shadowsocks" -> {
                fields["type"] = JStr("shadowsocks")
                fields["method"] = JStr(serverConfig?.string("method") ?: return null)
                fields["password"] = JStr(serverConfig.string("password") ?: return null)
            }
            "socks", "http" -> {
                fields["type"] = JStr(protocol)
                if (protocol == "socks") fields["version"] = JStr(serverConfig?.string("version") ?: "5")
                val user = serverConfig?.get("users")?.asArray()?.firstOrNull()
                user?.string("user")?.takeIf { it.isNotBlank() }?.let { fields["username"] = JStr(it) }
                user?.string("pass")?.takeIf { it.isNotBlank() }?.let { fields["password"] = JStr(it) }
            }
            "freedom" -> {
                fields["type"] = JStr("direct")
                fields.remove("tag")
                fields["tag"] = JStr("proxy")
            }
        }
        val stream = source.get("streamSettings")
        if (stream?.get("sockopt")?.asObject()?.isNotEmpty() == true) return null
        val network = (stream?.string("network") ?: "tcp").lowercase()
        val security = (stream?.string("security") ?: "none").lowercase()
        if (security !in setOf("none", "tls", "reality")) return null
        val tlsSource = stream?.get("tlsSettings")
        val realitySource = stream?.get("realitySettings")
        if (tlsSource?.get("certificates")?.asArray()?.isNotEmpty() == true) return null
        if (security == "reality" && tlsSource != null) return null
        if (security == "tls" || security == "reality" || protocol == "trojan") {
            val tls = linkedMapOf<String, JValue>("enabled" to JBool(true))
            val serverName = tlsSource?.string("serverName") ?: realitySource?.string("serverName")
            serverName?.takeIf { it.isNotBlank() }?.let { tls["server_name"] = JStr(it) }
            if (tlsSource?.get("allowInsecure")?.asBoolean() == true) tls["insecure"] = JBool(true)
            tlsSource?.get("alpn")?.asArray()?.takeIf { it.isNotEmpty() }?.let { tls["alpn"] = JArr(it) }
            val fingerprint = tlsSource?.string("fingerprint") ?: realitySource?.string("fingerprint")
            fingerprint?.takeIf { it.isNotBlank() }?.let {
                tls["utls"] = JObj(linkedMapOf("enabled" to JBool(true), "fingerprint" to JStr(it)))
            }
            if (security == "reality") {
                val publicKey = realitySource?.string("publicKey") ?: realitySource?.string("public_key") ?: return null
                val reality = linkedMapOf<String, JValue>("enabled" to JBool(true), "public_key" to JStr(publicKey))
                (realitySource?.string("shortId") ?: realitySource?.string("short_id"))?.takeIf { it.isNotBlank() }?.let { reality["short_id"] = JStr(it) }
                tls["reality"] = JObj(reality)
            }
            fields["tls"] = JObj(tls)
        }
        val transport = when (network) {
            "tcp" -> null
            "ws" -> {
                val ws = stream?.get("wsSettings")
                if (ws?.get("maxEarlyData")?.asInt() != null && (ws.get("maxEarlyData")?.asInt() ?: 0) < 0) return null
                val headers = JObj(linkedMapOf())
                ws?.get("headers")?.asObject()?.forEach { (k, v) -> headers.values[k] = v }
                val wsOptions = linkedMapOf<String, JValue>(
                    "type" to JStr("ws"), "path" to JStr(ws?.string("path") ?: "/"), "headers" to headers
                )
                ws?.get("maxEarlyData")?.asInt()?.takeIf { it > 0 }?.let { wsOptions["max_early_data"] = JNum(it.toString()) }
                ws?.string("earlyDataHeaderName")?.takeIf { it.isNotBlank() }?.let { wsOptions["early_data_header_name"] = JStr(it) }
                JObj(wsOptions)
            }
            "grpc" -> {
                val grpc = stream?.get("grpcSettings")
                if (grpc?.get("multiMode")?.asBoolean() == true) return null
                JObj(linkedMapOf("type" to JStr("grpc"), "service_name" to JStr(grpc?.string("serviceName") ?: "")))
            }
            "h2", "http" -> {
                val h2 = stream?.get("httpSettings")
                val hostValue = h2?.get("host")
                val hosts = when (hostValue) {
                    is JArr -> hostValue
                    is JStr -> JArr(hostValue.value.split(',').filter { it.isNotBlank() }.map { JStr(it.trim()) })
                    else -> JArr(emptyList())
                }
                val httpOptions = linkedMapOf<String, JValue>(
                    "type" to JStr("http"), "host" to hosts, "path" to JStr(h2?.string("path") ?: "/")
                )
                h2?.string("method")?.takeIf { it.isNotBlank() }?.let { httpOptions["method"] = JStr(it) }
                h2?.get("headers")?.let { httpOptions["headers"] = it }
                JObj(httpOptions)
            }
            "httpupgrade" -> {
                val upgrade = stream?.get("httpupgradeSettings")
                val options = linkedMapOf<String, JValue>(
                    "type" to JStr("httpupgrade"), "host" to JStr(upgrade?.string("host") ?: ""),
                    "path" to JStr(upgrade?.string("path") ?: "/")
                )
                upgrade?.get("headers")?.let { options["headers"] = it }
                JObj(options)
            }
            "quic" -> {
                if (stream?.get("quicSettings")?.asObject()?.isNotEmpty() == true) return null
                JObj(linkedMapOf("type" to JStr("quic")))
            }
            else -> return null // mKCP, XHTTP, domain sockets, etc. are deliberately not approximated.
        }
        if (transport != null) fields["transport"] = transport
        return JObj(fields)
    }

    private fun openVpnEndpoint(profile: VpnProfile): JObj? {
        if (profile.format != ConfigFormat.OVPN) return null
        val f = profile.fields.mapKeys { it.key.lowercase() }
        val inline = profile.credentials.extras.mapKeys { it.key.lowercase() }
        val harmless = setOf("client", "dev", "proto", "remote", "remote-random", "resolv-retry", "nobind", "persist-key", "persist-tun", "verb", "auth-nocache", "tls-client")
        val supported = harmless + setOf(
            "cipher", "data-ciphers", "data-ciphers-fallback", "auth", "compress", "comp-lzo",
            "allow-compression", "mssfix", "topology", "auth-user-pass", "explicit-exit-notify",
            "remote-cert-tls", "verify-x509-name", "tls-version-min", "tls-version-max", "tls-cipher",
            "tls-auth", "tls-crypt", "tls-crypt-v2", "key-direction", "secret", "auth-retry",
            "ping", "ping-restart", "tls-timeout", "hand-window", "reneg-sec", "reneg-bytes", "reneg-pkts"
        )
        if (f.keys.any { key -> key !in supported && !key.matches(Regex("remote\\.\\d+")) }) return null
        if (inline.keys.any { it !in setOf("ca", "cert", "key", "auth-user-pass", "tls-auth", "tls-crypt", "tls-crypt-v2", "secret") }) return null

        val remoteValues = f.entries
            .filter { it.key.matches(Regex("remote\\.\\d+")) }
            .sortedBy { it.key.substringAfter('.').toIntOrNull() ?: Int.MAX_VALUE }
            .map { it.value }
            .ifEmpty { listOfNotNull(f["remote"]) }
        if (remoteValues.isEmpty()) return null
        val dev = f["dev"]?.lowercase()?.takeIf { it.isNotBlank() }
        if (dev != null && dev !in setOf("tun", "tun0", "tun1", "tun-ipv6")) return null
        val proto = (f["proto"] ?: "udp").lowercase()
        val defaultNetwork = when {
            proto.startsWith("tcp") -> "tcp"
            proto.startsWith("udp") -> "udp"
            else -> return null
        }
        val servers = remoteValues.map { remote ->
            val parts = remote.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            if (parts.isEmpty() || parts.size > 3) return null
            val server = parts[0]
            val port = parts.getOrNull(1)?.toIntOrNull() ?: 1194
            if (server.isBlank() || port !in 1..65535) return null
            val network = parts.getOrNull(2)?.lowercase()?.let {
                when {
                    it.startsWith("tcp") -> "tcp"
                    it.startsWith("udp") -> "udp"
                    else -> return null
                }
            } ?: defaultNetwork
            JObj(linkedMapOf(
                "server" to JStr(server), "server_port" to JNum(port.toString()), "network" to JStr(network)
            ))
        }
        val firstServer = servers.first()
        val fields = linkedMapOf<String, JValue>(
            "type" to JStr("openvpn-client"), "tag" to JStr("proxy"),
            "mode" to JStr(if (inline.containsKey("secret") || f.containsKey("secret")) "static_key" else "tls"),
            "network" to JStr(defaultNetwork)
        )
        if (servers.size == 1) {
            fields["server"] = firstServer.get("server")!!
            fields["server_port"] = firstServer.get("server_port")!!
        } else {
            fields["servers"] = arr(servers)
        }
        if (f.containsKey("remote-random")) fields["remote_random"] = JBool(true)
        if (profile.credentials.username.isNotBlank()) fields["username"] = JStr(profile.credentials.username)
        if (profile.credentials.password.isNotBlank()) fields["password"] = JStr(profile.credentials.password)
        if (f.containsKey("auth-user-pass") && (profile.credentials.username.isBlank() || profile.credentials.password.isBlank())) return null

        f["cipher"]?.takeIf { it.isNotBlank() }?.let { fields["cipher"] = JStr(it) }
        f["data-ciphers"]?.split(':', ',')?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }?.let {
            fields["data_ciphers"] = arr(it.map { cipher -> JStr(cipher) })
        }
        f["data-ciphers-fallback"]?.takeIf { it.isNotBlank() }?.let { fields["data_ciphers_fallback"] = JStr(it) }
        f["auth"]?.takeIf { it.isNotBlank() }?.let { fields["auth"] = JStr(it) }
        f["compress"]?.takeIf { it.isNotBlank() }?.let { fields["compression"] = JStr(it) }
        f["comp-lzo"]?.let { fields["compression_lzo"] = JStr(it.ifBlank { "yes" }) }
        f["allow-compression"]?.takeIf { it.isNotBlank() }?.let { fields["allow_compression"] = JStr(it) }
        f["topology"]?.takeIf { it.isNotBlank() }?.let { fields["topology"] = JStr(it) }
        f["mssfix"]?.takeIf { it.isNotBlank() }?.let {
            val parts = it.split(Regex("\\s+"))
            val mss = parts.firstOrNull()?.toUIntOrNull() ?: return null
            fields["mss_fix"] = JNum(mss.toString())
            if (parts.getOrNull(1) == "mtu") fields["mss_fix_mode"] = JStr("mtu")
        }
        f["explicit-exit-notify"]?.takeIf { it.isNotBlank() }?.let {
            fields["explicit_exit_notify"] = JNum(it.toUIntOrNull()?.toString() ?: return null)
        }
        f["auth-retry"]?.takeIf { it.isNotBlank() }?.let { fields["auth_retry"] = JStr(it) }
        f["ping"]?.let { fields["ping_interval"] = JStr(asDuration(it)) }
        f["ping-restart"]?.let { fields["ping_restart"] = JStr(asDuration(it)) }
        f["tls-timeout"]?.let { fields["tls_timeout"] = JStr(asDuration(it)) }
        f["hand-window"]?.let { fields["handshake_window"] = JStr(asDuration(it)) }
        f["reneg-sec"]?.let { fields["renegotiate_interval"] = JStr(asDuration(it)) }
        f["reneg-bytes"]?.toULongOrNull()?.let { fields["renegotiate_bytes"] = JNum(it.toString()) }
        f["reneg-pkts"]?.toULongOrNull()?.let { fields["renegotiate_packets"] = JNum(it.toString()) }

        val tls = linkedMapOf<String, JValue>()
        fun inlineMaterial(option: String, target: String): Boolean {
            val block = inline[option]?.trim()?.takeIf { it.isNotEmpty() }
            val path = f[option]?.takeIf { it.isNotBlank() }
            if (path != null && block == null) return false // External paths are not resolvable from an imported .ovpn.
            if (block != null) tls[target] = arr(listOf(JStr(block)))
            return true
        }
        if (!inlineMaterial("ca", "certificate") ||
            !inlineMaterial("cert", "client_certificate") ||
            !inlineMaterial("key", "client_key")) return null
        if (tls.containsKey("client_certificate") != tls.containsKey("client_key")) return null
        f["remote-cert-tls"]?.takeIf { it.isNotBlank() }?.let { tls["remote_certificate_tls"] = JStr(it) }
        f["verify-x509-name"]?.takeIf { it.isNotBlank() }?.let {
            val parts = it.split(Regex("\\s+"))
            tls["server_name"] = JStr(parts[0])
            tls["server_name_type"] = JStr(parts.getOrNull(1) ?: "name")
        }
        f["tls-version-min"]?.takeIf { it.isNotBlank() }?.let { tls["version_min"] = JStr(it) }
        f["tls-version-max"]?.takeIf { it.isNotBlank() }?.let { tls["version_max"] = JStr(it) }
        f["tls-cipher"]?.takeIf { it.isNotBlank() }?.let { tls["cipher"] = JStr(it) }
        val wraps = listOf("tls-auth" to "tls_auth", "tls-crypt" to "tls_crypt", "tls-crypt-v2" to "tls_crypt_v2")
            .filter { (option, _) -> inline[option]?.isNotBlank() == true }
        if (wraps.size > 1) return null
        for ((option, type) in wraps) {
            if (f[option]?.isNotBlank() == true && inline[option].isNullOrBlank()) return null
            val wrap = linkedMapOf<String, JValue>(
                "type" to JStr(type), "key" to arr(listOf(JStr(inline.getValue(option).trim())))
            )
            f["key-direction"]?.takeIf { it.isNotBlank() }?.let {
                wrap["direction"] = JStr(when (it) { "0" -> "server"; "1" -> "client"; "server", "client" -> it; else -> return null })
            }
            tls["control_wrap"] = JObj(wrap)
        }
        if (wraps.isEmpty() && f["tls-auth"]?.isNotBlank() == true ||
            wraps.isEmpty() && f["tls-crypt"]?.isNotBlank() == true ||
            wraps.isEmpty() && f["tls-crypt-v2"]?.isNotBlank() == true) return null
        if (inline.containsKey("secret") || f.containsKey("secret")) {
            val secret = inline["secret"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            fields["static_key"] = arr(listOf(JStr(secret)))
            f["key-direction"]?.takeIf { it.isNotBlank() }?.let {
                fields["key_direction"] = JStr(when (it) { "0" -> "server"; "1" -> "client"; "server", "client" -> it; else -> return null })
            }
        }
        if (tls.isNotEmpty()) fields["tls"] = JObj(tls)
        return JObj(fields)
    }

    private fun asDuration(value: String): String {
        val trimmed = value.trim()
        return if (trimmed.toDoubleOrNull() != null) "${trimmed}s" else trimmed
    }

    private fun copyStringField(
        profile: VpnProfile, output: MutableMap<String, JValue>, source: String, target: String,
        vararg aliases: String, number: Boolean = false
    ) {
        val value = (listOf(source) + aliases).firstNotNullOfOrNull { profile.fields[it]?.takeIf(String::isNotBlank) } ?: return
        if (number && value.toLongOrNull() == null) return
        output[target] = if (number) JNum(value) else JStr(value)
    }

    private fun copyStringListField(profile: VpnProfile, output: MutableMap<String, JValue>, target: String, vararg sources: String) {
        val value = sources.firstNotNullOfOrNull { profile.fields[it]?.takeIf(String::isNotBlank) } ?: return
        val items = value.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        if (items.isNotEmpty()) output[target] = arr(items.map { JStr(it) })
    }

    private fun copyBooleanField(profile: VpnProfile, output: MutableMap<String, JValue>, source: String, target: String, vararg aliases: String) {
        val raw = (listOf(source) + aliases).firstNotNullOfOrNull { profile.fields[it]?.takeIf(String::isNotBlank) } ?: return
        val value = raw.toBooleanStrictOrNull() ?: when (raw) { "1", "yes" -> true; "0", "no" -> false; else -> return }
        output[target] = JBool(value)
    }

    fun outboundFor(profile: VpnProfile): JValue? {
        val fields = LinkedHashMap<String, JValue>()
        val p = profile
        fields["tag"] = JStr("proxy")
        fields["server"] = JStr(p.server)
        fields["server_port"] = JNum(p.serverPort.toString())
        when (p.protocol) {
            Protocol.VLESS -> {
                fields["type"] = JStr("vless")
                fields["uuid"] = JStr(p.credentials.uuid)
                p.fields["flow"]?.takeIf { it.isNotBlank() }?.let { fields["flow"] = JStr(it) }
            }
            Protocol.VMESS -> {
                fields["type"] = JStr("vmess")
                fields["uuid"] = JStr(p.credentials.uuid)
                fields["security"] = JStr(p.fields["scy"] ?: "auto")
                fields["alter_id"] = JNum(p.fields["aid"] ?: "0")
            }
            Protocol.TROJAN -> {
                fields["type"] = JStr("trojan")
                fields["password"] = JStr(p.credentials.password)
            }
            Protocol.SHADOWSOCKS, Protocol.SHADOWSOCKS_2022 -> {
                fields["type"] = JStr("shadowsocks")
                fields["method"] = JStr(p.fields["method"] ?: "")
                fields["password"] = JStr(p.credentials.password)
            }
            Protocol.SOCKS5, Protocol.SOCKS4 -> {
                fields["type"] = JStr("socks")
                fields["version"] = JStr(if (p.protocol == Protocol.SOCKS4) "4" else "5")
                if (p.credentials.username.isNotBlank()) fields["username"] = JStr(p.credentials.username)
                if (p.credentials.password.isNotBlank()) fields["password"] = JStr(p.credentials.password)
            }
            Protocol.HTTP, Protocol.HTTPS -> {
                fields["type"] = JStr("http")
                if (p.credentials.username.isNotBlank()) fields["username"] = JStr(p.credentials.username)
                if (p.credentials.password.isNotBlank()) fields["password"] = JStr(p.credentials.password)
            }
            Protocol.HYSTERIA -> {
                fields["type"] = JStr("hysteria")
                p.credentials.password.takeIf { it.isNotBlank() }?.let { fields["auth_str"] = JStr(it) }
                copyStringField(p, fields, "up_mbps", "up_mbps", "upmbps", number = true)
                copyStringField(p, fields, "down_mbps", "down_mbps", "downmbps", number = true)
                copyStringField(p, fields, "obfs", "obfs")
                copyStringListField(p, fields, "server_ports", "server_ports", "ports")
            }
            Protocol.HYSTERIA2 -> {
                fields["type"] = JStr("hysteria2")
                p.credentials.password.takeIf { it.isNotBlank() }?.let { fields["password"] = JStr(it) }
                copyStringField(p, fields, "up_mbps", "up_mbps", "upmbps", number = true)
                copyStringField(p, fields, "down_mbps", "down_mbps", "downmbps", number = true)
                val obfsType = p.fields["obfs"]
                if (!obfsType.isNullOrBlank()) {
                    val obfs = linkedMapOf<String, JValue>("type" to JStr(obfsType))
                    (p.fields["obfs-password"] ?: p.fields["obfsPassword"])?.takeIf { it.isNotBlank() }?.let { obfs["password"] = JStr(it) }
                    fields["obfs"] = JObj(obfs)
                }
                copyStringListField(p, fields, "server_ports", "server_ports", "ports")
            }
            Protocol.NAIVE -> {
                fields["type"] = JStr("naive")
                fields["username"] = JStr(p.credentials.username)
                fields["password"] = JStr(p.credentials.password)
            }
            Protocol.TUIC -> {
                fields["type"] = JStr("tuic")
                fields["uuid"] = JStr(p.credentials.uuid)
                fields["password"] = JStr(p.credentials.password)
                copyStringField(p, fields, "congestion_control", "congestion_control", "congestion-control")
                copyStringField(p, fields, "udp_relay_mode", "udp_relay_mode", "udp-relay-mode")
                copyBooleanField(p, fields, "zero_rtt_handshake", "zero_rtt_handshake", "zero-rtt-handshake")
                copyStringField(p, fields, "heartbeat", "heartbeat")
            }
            Protocol.ANYTLS -> {
                fields["type"] = JStr("anytls")
                fields["password"] = JStr(p.credentials.password)
                copyStringField(p, fields, "idle_session_check_interval", "idle_session_check_interval")
                copyStringField(p, fields, "idle_session_timeout", "idle_session_timeout")
                copyStringField(p, fields, "min_idle_session", "min_idle_session", number = true)
            }
            Protocol.WIREGUARD -> return null // WireGuard is a sing-box endpoint, not a proxy outbound; wg.conf uses the dedicated engine.
            Protocol.SSH -> {
                fields["type"] = JStr("ssh")
                fields["user"] = JStr(p.credentials.username)
                p.credentials.password.takeIf { it.isNotBlank() }?.let { fields["password"] = JStr(it) }
                p.credentials.privateKey.takeIf { it.isNotBlank() }?.let { fields["private_key"] = arr(listOf(JStr(it))) }
                p.credentials.extras["private_key_passphrase"]?.takeIf { it.isNotBlank() }?.let { fields["private_key_passphrase"] = JStr(it) }
            }
            Protocol.OPENVPN -> return null // OpenVPN is a sing-box endpoint, built by build().
            else -> return null
        }
        if (p.tls.enabled) {
            val tls = LinkedHashMap<String, JValue>()
            tls["enabled"] = JBool(true)
            if (p.tls.sni.isNotBlank()) tls["server_name"] = JStr(p.tls.sni)
            if (p.tls.allowInsecure) tls["insecure"] = JBool(true)
            if (p.tls.alpn.isNotEmpty()) tls["alpn"] = arr(p.tls.alpn.map { JStr(it) })
            if (p.tls.fingerprint.isNotBlank()) tls["utls"] = JObj(linkedMapOf("enabled" to JBool(true), "fingerprint" to JStr(p.tls.fingerprint)))
            if (p.tls.realityPublicKey.isNotBlank()) {
                tls["reality"] = JObj(linkedMapOf(
                    "enabled" to JBool(true),
                    "public_key" to JStr(p.tls.realityPublicKey),
                    "short_id" to JStr(p.tls.realityShortId)
                ))
            }
            fields["tls"] = JObj(tls)
        }
        val transport = when (p.transport.kind) {
            TransportKind.WEBSOCKET -> {
                val headers = LinkedHashMap<String, JValue>()
                for ((k, v) in p.transport.headers) headers[k] = JStr(v)
                if (p.transport.host.isNotBlank() && headers.keys.none { it.equals("Host", ignoreCase = true) }) {
                    headers["Host"] = JStr(p.transport.host)
                }
                val ws = linkedMapOf<String, JValue>(
                    "type" to JStr("ws"),
                    "path" to JStr(p.transport.path.ifBlank { "/" }),
                    "headers" to JObj(headers)
                )
                if (p.transport.earlyData > 0) ws["max_early_data"] = JNum(p.transport.earlyData.toString())
                (p.fields["earlyDataHeaderName"] ?: p.fields["eh"] ?: p.fields["early_data_header_name"])
                    ?.takeIf { it.isNotBlank() }?.let { ws["early_data_header_name"] = JStr(it) }
                JObj(ws)
            }
            TransportKind.GRPC -> JObj(linkedMapOf("type" to JStr("grpc"), "service_name" to JStr(p.transport.serviceName)))
            TransportKind.HTTP_UPGRADE -> JObj(linkedMapOf(
                "type" to JStr("httpupgrade"),
                "host" to JStr(p.transport.host),
                "path" to JStr(p.transport.path.ifBlank { "/" }),
                "headers" to JObj(linkedMapOf<String, JValue>().apply { p.transport.headers.forEach { (key, value) -> put(key, JStr(value)) } })
            ))
            TransportKind.HTTP2, TransportKind.HTTP -> JObj(linkedMapOf(
                "type" to JStr("http"),
                "host" to arr(p.transport.host.split(",").filter { it.isNotBlank() }.map { JStr(it) }),
                "path" to JStr(p.transport.path.ifBlank { "/" })
            ))
            TransportKind.QUIC -> JObj(linkedMapOf("type" to JStr("quic")))
            else -> null
        }
        if (transport != null) fields["transport"] = transport
        return JObj(fields)
    }
}
