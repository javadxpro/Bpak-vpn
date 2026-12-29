package com.bpak.vpn.core

object Validator {
    private val UUID_RE = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    private val HOST_RE = Regex("^[A-Za-z0-9._:\\[\\]-]+$")
    private val SUPPORTED_SS_METHODS = setOf(
        "aes-128-gcm", "aes-192-gcm", "aes-256-gcm", "chacha20-ietf-poly1305",
        "xchacha20-ietf-poly1305", "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm",
        "2022-blake3-chacha20-poly1305", "none", "aes-128-cfb", "aes-256-cfb"
    )

    fun validate(p: VpnProfile): List<ValidationIssue> {
        val issues = ArrayList<ValidationIssue>()
        if (p.format in setOf(ConfigFormat.SING_BOX_JSON, ConfigFormat.V2RAY_JSON, ConfigFormat.CLASH_YAML)) {
            if (p.raw.isBlank()) issues += ValidationIssue("raw", "Document is empty")
            return issues + unknownFieldWarnings(p)
        }
        if (p.server.isBlank()) issues += ValidationIssue("server", "Server address is missing")
        else if (!HOST_RE.matches(p.server)) issues += ValidationIssue("server", "Server address contains unsupported characters")
        if (p.serverPort !in 1..65535) issues += ValidationIssue("port", "Port must be between 1 and 65535 (got ${p.serverPort})")
        if (p.fields.containsKey("parse_error")) issues += ValidationIssue("parse", p.fields.getValue("parse_error"))

        when (p.protocol) {
            Protocol.VLESS -> {
                if (!UUID_RE.matches(p.credentials.uuid)) issues += ValidationIssue("uuid", "VLESS requires a valid UUID")
                if (p.fields["encryption"].let { it != null && it != "none" }) {
                    issues += ValidationIssue("encryption", "Unsupported VLESS encryption '${p.fields["encryption"]}'", Severity.WARNING)
                }
            }
            Protocol.VMESS -> if (!UUID_RE.matches(p.credentials.uuid)) issues += ValidationIssue("uuid", "VMess requires a valid UUID")
            Protocol.TROJAN -> if (p.credentials.password.isBlank()) issues += ValidationIssue("password", "Trojan requires a password")
            Protocol.SHADOWSOCKS, Protocol.SHADOWSOCKS_2022 -> {
                val method = p.fields["method"] ?: ""
                if (method.isBlank()) issues += ValidationIssue("method", "Shadowsocks cipher is missing")
                else if (method !in SUPPORTED_SS_METHODS) issues += ValidationIssue("method", "Unknown Shadowsocks cipher '$method'", Severity.WARNING)
                if (p.credentials.password.isBlank()) issues += ValidationIssue("password", "Shadowsocks password is missing")
            }
            Protocol.WIREGUARD, Protocol.AMNEZIA_WG -> {
                val key = p.credentials.privateKey
                if (key.isBlank() && p.format == ConfigFormat.WIREGUARD_CONF) issues += ValidationIssue("private_key", "WireGuard private key is missing")
                if (key.isNotBlank() && Encoding.base64Decode(key)?.size != 32) {
                    issues += ValidationIssue("private_key", "WireGuard private key must be 32 base64-encoded bytes")
                }
                if (p.credentials.publicKey.isBlank() && p.format == ConfigFormat.WIREGUARD_CONF) {
                    issues += ValidationIssue("public_key", "Peer public key is missing")
                }
                if (p.protocol == Protocol.WIREGUARD && p.format == ConfigFormat.SHARE_URI &&
                    WireGuardShareUri.toConfigText(p) == null) {
                    issues += ValidationIssue(
                        "wireguard",
                        "WireGuard share URI must include valid keys, interface address, AllowedIPs, and a reachable endpoint"
                    )
                }
            }
            Protocol.OPENVPN -> if (p.format == ConfigFormat.OVPN && !p.fields.containsKey("remote")) {
                issues += ValidationIssue("remote", "OpenVPN profile has no remote directive")
            }
            else -> Unit
        }

        if (p.tls.enabled && p.tls.sni.isBlank() && p.tls.allowInsecure) {
            issues += ValidationIssue("tls", "TLS without SNI and with certificate verification disabled is unsafe", Severity.WARNING)
        }
        if (p.transport.kind in setOf(TransportKind.GRPC, TransportKind.HTTP2, TransportKind.HTTP_UPGRADE, TransportKind.XHTTP, TransportKind.QUIC, TransportKind.REALITY)) {
            val support = if (p.transport.kind == TransportKind.XHTTP) "not supported by pinned sing-box v1.14.9; requires a separate Xray engine" else "requires the bundled sing-box/libbox engine"
            issues += ValidationIssue(
                "transport",
                "${p.transport.kind.name.lowercase()} $support; it is not implemented by the Kotlin engine",
                Severity.WARNING
            )
        }
        val flow = p.fields["flow"] ?: ""
        if (flow.contains("vision") || flow.contains("xtls")) {
            issues += ValidationIssue("flow", "XTLS Vision requires a core with VLESS-flow support (libbox/Xray); the Kotlin engine does not implement it", Severity.WARNING)
        }
        if (p.tls.realityPublicKey.isNotBlank()) {
            issues += ValidationIssue("pbk", "REALITY requires uTLS/REALITY support (available in the pinned libbox core, not the Kotlin engine)", Severity.WARNING)
        }
        issues += unknownFieldWarnings(p)
        return issues
    }

    private fun unknownFieldWarnings(p: VpnProfile): List<ValidationIssue> =
        p.unsupportedFields.map {
            ValidationIssue(it, "Field '$it' is preserved but not mapped by this share-link converter", Severity.INFO)
        }

    fun isConnectable(p: VpnProfile): Boolean = validate(p).none { it.severity == Severity.ERROR }
}
