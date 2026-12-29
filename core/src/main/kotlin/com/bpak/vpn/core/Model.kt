package com.bpak.vpn.core

/** Protocol families understood by the unified configuration layer. */
enum class Protocol(val wire: String, val display: String) {
    WIREGUARD("wireguard", "WireGuard"),
    AMNEZIA_WG("amneziawg", "AmneziaWG"),
    OPENVPN("openvpn", "OpenVPN"),
    IKEV2("ikev2", "IKEv2/IPsec"),
    VLESS("vless", "VLESS"),
    VMESS("vmess", "VMess"),
    TROJAN("trojan", "Trojan"),
    SHADOWSOCKS("shadowsocks", "Shadowsocks"),
    SHADOWSOCKS_R("shadowsocksr", "ShadowsocksR"),
    SHADOWSOCKS_2022("shadowsocks-2022", "Shadowsocks 2022"),
    SOCKS4("socks4", "SOCKS4"),
    SOCKS5("socks5", "SOCKS5"),
    HTTP("http", "HTTP proxy"),
    HTTPS("https", "HTTPS proxy"),
    SSH("ssh", "SSH tunnel"),
    NAIVE("naive", "NaiveProxy"),
    HYSTERIA("hysteria", "Hysteria"),
    HYSTERIA2("hysteria2", "Hysteria2"),
    TUIC("tuic", "TUIC"),
    ANYTLS("anytls", "AnyTLS"),
    MASQUE("masque", "MASQUE"),
    TAILSCALE("tailscale", "Tailscale"),
    OPENCONNECT("openconnect", "OpenConnect"),
    PSIPHON("psiphon", "Psiphon"),
    TOR("tor", "Tor"),
    DNS_TUNNEL("dns-tunnel", "DNS tunnel"),
    SING_BOX_JSON("sing-box", "sing-box JSON"),
    V2RAY_JSON("v2ray-json", "V2Ray/Xray JSON"),
    CLASH_YAML("clash-yaml", "Clash YAML"),
    DIRECT("direct", "Direct"),
    UNKNOWN("unknown", "Unknown");

    companion object {
        fun fromWire(value: String): Protocol =
            values().firstOrNull { it.wire.equals(value, ignoreCase = true) } ?: UNKNOWN
    }
}

enum class EngineId(val display: String, val description: String) {
    KOTLIN_PROXY("Bundled proxy engine", "In-process Kotlin TUN engine: TCP proxy relay, DNS over UDP, and SOCKS/HTTP/SS/Trojan/VLESS dialers."),
    LIBBOX("sing-box / libbox", "Optional GPL-3.0 adapter; not included in the verified APK until the source-built AAR and Android TUN hand-off pass runtime integration."),
    WIREGUARD_TUNNEL("WireGuard tunnel", "com.wireguard.android:tunnel userspace backend; accepts .conf files and a validated wireguard:// URI subset."),
    OPENVPN3("OpenVPN 3", "OpenVPN 3 Core C++ library (AGPL-3.0)."),
    PLATFORM_IKEV2("Platform IKEv2", "Android Ikev2VpnProfile / VpnManager (API 30+)."),
    TAILSCALE_ENGINE("Tailscale", "libtailscale / tailscale-android engine."),
    OPENCONNECT_ENGINE("OpenConnect", "libopenconnect native engine."),
    PSIPHON_ENGINE("Psiphon", "Psiphon tunnel-core Go library."),
    TOR_ENGINE("Tor", "Tor / obfs4 / Snowflake engine."),
    DNS_TUNNEL_ENGINE("DNS tunnel", "dnstt / slipstream style DNS tunnel engine."),
    XRAY_CORE("Xray-core", "XTLS/Xray-core gomobile or process engine."),
    NONE("None", "No engine is available for this protocol.");
}

enum class TransportKind { TCP, WEBSOCKET, GRPC, HTTP, HTTP2, HTTP_UPGRADE, QUIC, XHTTP, REALITY }

enum class ConfigFormat {
    SHARE_URI, SING_BOX_JSON, V2RAY_JSON, CLASH_YAML, CLASH_PROXY_ENTRY, PROXY_INI, OVPN,
    WIREGUARD_CONF, AMNEZIA_URI, SUBSCRIPTION, RAW
}

enum class Severity { ERROR, WARNING, INFO }

data class ValidationIssue(val field: String, val message: String, val severity: Severity = Severity.ERROR) {
    override fun toString(): String = "[${severity.name}] $field: $message"
}

data class Credentials(
    val username: String = "",
    val password: String = "",
    val uuid: String = "",
    val privateKey: String = "",
    val publicKey: String = "",
    val presharedKey: String = "",
    /** Protocol-specific secrets that are preserved but never logged. */
    val extras: Map<String, String> = emptyMap()
) {
    fun isEmpty(): Boolean = username.isEmpty() && password.isEmpty() && uuid.isEmpty() &&
        privateKey.isEmpty() && publicKey.isEmpty() && presharedKey.isEmpty() && extras.isEmpty()
}

data class TlsOptions(
    val enabled: Boolean = false,
    val sni: String = "",
    val alpn: List<String> = emptyList(),
    val allowInsecure: Boolean = false,
    val fingerprint: String = "",
    val realityPublicKey: String = "",
    val realityShortId: String = "",
    val certificate: String = ""
)

data class TransportOptions(
    val kind: TransportKind = TransportKind.TCP,
    val host: String = "",
    val path: String = "",
    val headers: Map<String, String> = emptyMap(),
    val serviceName: String = "",
    val earlyData: Int = 0,
    val mode: String = ""
)

/**
 * A protocol-neutral profile. `raw` always holds the exact imported bytes and
 * `fields` holds every recognised key (including ones this build cannot use),
 * so importing and exporting never silently loses credentials or parameters.
 */
data class VpnProfile(
    val id: String,
    val name: String,
    val group: String = "Default",
    val protocol: Protocol = Protocol.UNKNOWN,
    val format: ConfigFormat = ConfigFormat.SHARE_URI,
    val server: String = "",
    val serverPort: Int = 0,
    val credentials: Credentials = Credentials(),
    val tls: TlsOptions = TlsOptions(),
    val transport: TransportOptions = TransportOptions(),
    /** All query/config keys, decoded. Unknown keys are preserved verbatim. */
    val fields: Map<String, String> = emptyMap(),
    /** Keys the current bundled engine cannot honour (surfaced in the UI as warnings). */
    val unsupportedFields: Set<String> = emptySet(),
    val engineHint: EngineId? = null,
    val raw: String = "",
    val source: String = "manual",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val tags: Set<String> = emptySet()
) {
    val address: String get() = if (server.contains(':')) "[$server]:$serverPort" else "$server:$serverPort"

    /** Converts the profile back into a share link / document without losing unknown fields. */
    fun export(): String = ConfigExporter.export(this)
}

data class ParseResult(
    val profiles: List<VpnProfile>,
    val issues: List<ValidationIssue>,
    val format: ConfigFormat,
    val detectedProtocol: Protocol = Protocol.UNKNOWN
) {
    val first: VpnProfile? get() = profiles.firstOrNull()
    val hasErrors: Boolean get() = issues.any { it.severity == Severity.ERROR }
}
