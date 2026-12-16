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
        if (profile.format == ConfigFormat.V2RAY_JSON || profile.format == ConfigFormat.CLASH_YAML) return null
        val outbound = outboundFor(profile) ?: return null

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

        val config = JObj(linkedMapOf(
            "log" to JObj(linkedMapOf("level" to JStr(options.logLevel), "timestamp" to JBool(true))),
            "dns" to JObj(linkedMapOf(
                "servers" to arr(dnsServers),
                "strategy" to JStr("ipv4_only"),
                "final" to JStr("dns-remote")
            )),
            "inbounds" to arr(listOf(JObj(linkedMapOf(
                "type" to JStr("tun"),
                "tag" to JStr("tun-in"),
                "mtu" to JNum(options.tunMtu.toString()),
                "auto_detect_interface" to JBool(true),
                "platform" to JObj(linkedMapOf("http_proxy" to JObj(linkedMapOf("enabled" to JBool(false)))))
            )))),
            "outbounds" to arr(listOf(outbound, JObj(linkedMapOf("type" to JStr("direct"), "tag" to JStr("direct"))))),
            "route" to JObj(linkedMapOf(
                "rules" to arr(rules),
                "final" to JStr("proxy"),
                "auto_detect_interface" to JBool(true)
            ))
        ))
        return Json.stringify(config)
    }

    private fun mergeDocument(raw: String, options: Options): String? {
        val parsed = Json.parseOrNull(raw) as? JObj ?: return null
        val root = JObj(LinkedHashMap(parsed.values))
        val existing = root.values["inbounds"] as? JArr
        if (existing == null || existing.values.isEmpty()) {
            root.values["inbounds"] = arr(listOf(JObj(linkedMapOf(
                "type" to JStr("tun"), "tag" to JStr("tun-in"),
                "mtu" to JNum(options.tunMtu.toString()), "auto_detect_interface" to JBool(true)
            ))))
        }
        if (root.values["log"] == null) root.values["log"] = JObj(linkedMapOf("level" to JStr(options.logLevel)))
        return Json.stringify(root)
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
                fields["flow"] = JStr(p.fields["flow"] ?: "")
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
                fields["version"] = JStr("5")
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
                fields["auth_str"] = JStr(p.credentials.password)
            }
            Protocol.HYSTERIA2 -> {
                fields["type"] = JStr("hysteria2")
                fields["password"] = JStr(p.credentials.password)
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
            }
            Protocol.ANYTLS -> {
                fields["type"] = JStr("anytls")
                fields["password"] = JStr(p.credentials.password)
            }
            Protocol.WIREGUARD -> {
                fields["type"] = JStr("wireguard")
                fields["private_key"] = JStr(p.credentials.privateKey)
                fields["peer_public_key"] = JStr(p.credentials.publicKey)
            }
            Protocol.SSH -> {
                fields["type"] = JStr("ssh")
                fields["user"] = JStr(p.credentials.username)
                fields["password"] = JStr(p.credentials.password)
            }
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
                JObj(linkedMapOf(
                    "type" to JStr("ws"),
                    "path" to JStr(p.transport.path.ifBlank { "/" }),
                    "headers" to JObj(headers)
                ))
            }
            TransportKind.GRPC -> JObj(linkedMapOf("type" to JStr("grpc"), "service_name" to JStr(p.transport.serviceName)))
            TransportKind.HTTP2 -> JObj(linkedMapOf("type" to JStr("http"), "host" to arr(p.transport.host.split(",").filter { it.isNotBlank() }.map { JStr(it) })))
            TransportKind.QUIC -> JObj(linkedMapOf("type" to JStr("quic")))
            else -> null
        }
        if (transport != null) fields["transport"] = transport
        return JObj(fields)
    }
}
