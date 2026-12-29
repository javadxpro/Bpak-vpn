package com.bpak.vpn.core

object ConfigExporter {
    private val DOCUMENT_FORMATS = setOf(
        ConfigFormat.SING_BOX_JSON, ConfigFormat.V2RAY_JSON, ConfigFormat.CLASH_YAML,
        ConfigFormat.CLASH_PROXY_ENTRY, ConfigFormat.OVPN, ConfigFormat.WIREGUARD_CONF
    )

    /** Round-trips a profile. Document formats are returned verbatim so no field is lost. */
    fun export(profile: VpnProfile): String {
        if (profile.format in DOCUMENT_FORMATS) return profile.raw
        if (profile.protocol == Protocol.VMESS || profile.protocol == Protocol.AMNEZIA_WG ||
            profile.protocol == Protocol.WIREGUARD || profile.protocol == Protocol.SHADOWSOCKS ||
            profile.protocol == Protocol.SHADOWSOCKS_R || profile.protocol == Protocol.SHADOWSOCKS_2022
        ) return profile.raw
        val scheme = schemeFor(profile.protocol)
        val internal = setOf("userinfo", "path", "parse_error", "outbound_count")
        val query = profile.fields.filterKeys { it !in internal }
        val userInfo = profile.fields["userinfo"]
            ?: when {
                profile.credentials.username.isNotBlank() && profile.credentials.password.isNotBlank() ->
                    Encoding.percentEncode(profile.credentials.username) + ":" + Encoding.percentEncode(profile.credentials.password)
                profile.credentials.username.isNotBlank() -> Encoding.percentEncode(profile.credentials.username)
                else -> ""
            }
        val host = if (profile.server.contains(':')) "[${profile.server}]" else profile.server
        val sb = StringBuilder(scheme).append("://")
        if (userInfo.isNotEmpty()) sb.append(userInfo).append('@')
        sb.append(host)
        if (profile.serverPort > 0) sb.append(':').append(profile.serverPort)
        if (query.isNotEmpty()) sb.append('?').append(Encoding.toQuery(query))
        if (profile.name.isNotBlank()) sb.append('#').append(Encoding.percentEncode(profile.name))
        return sb.toString()
    }

    private fun schemeFor(p: Protocol): String = when (p) {
        Protocol.VLESS -> "vless"; Protocol.VMESS -> "vmess"; Protocol.TROJAN -> "trojan"
        Protocol.SHADOWSOCKS -> "ss"; Protocol.SHADOWSOCKS_R -> "ssr"; Protocol.SHADOWSOCKS_2022 -> "ss2022"
        Protocol.SOCKS4 -> "socks4"; Protocol.SOCKS5 -> "socks5"
        Protocol.HTTP -> "http"; Protocol.HTTPS -> "https"; Protocol.SSH -> "ssh"
        Protocol.NAIVE -> "naive+https"; Protocol.HYSTERIA -> "hysteria"
        Protocol.HYSTERIA2 -> "hysteria2"; Protocol.TUIC -> "tuic"; Protocol.ANYTLS -> "anytls"
        Protocol.MASQUE -> "masque"; Protocol.WIREGUARD -> "wireguard"
        Protocol.AMNEZIA_WG -> "vpn"; Protocol.OPENVPN -> "openvpn"; Protocol.IKEV2 -> "ikev2"
        Protocol.TAILSCALE -> "tailscale"; Protocol.OPENCONNECT -> "openconnect"
        Protocol.PSIPHON -> "psiphon"; Protocol.TOR -> "tor"; Protocol.DNS_TUNNEL -> "dnstt"
        else -> "unknown"
    }
}
