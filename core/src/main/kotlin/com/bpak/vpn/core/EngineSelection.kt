package com.bpak.vpn.core

/**
 * Engine capability registry. A protocol is only considered connectable when an
 * *available* engine declares support for it AND for its transport.
 *
 * A capability describes what an engine can carry; it is selectable only when
 * the runtime registry confirms that engine is available in this APK.
 */
data class EngineCapability(
    val engine: EngineId,
    val bundled: Boolean,
    val protocols: Set<Protocol>,
    val transports: Set<TransportKind> = setOf(TransportKind.TCP, TransportKind.WEBSOCKET),
    val requiresTlsLibrary: Boolean = false,
    /**
     * Protocols this engine can only carry inside a raw sing-box JSON endpoint
     * (not from a share URI). Share URIs for these protocols are rejected by the
     * selector instead of being converted to an invalid configuration.
     */
    val rawDocumentOnly: Set<Protocol> = emptySet(),
    val note: String = ""
)

object EngineCapabilities {
    val KOTLIN = EngineCapability(
        engine = EngineId.KOTLIN_PROXY,
        bundled = true,
        protocols = setOf(
            Protocol.SOCKS4, Protocol.SOCKS5, Protocol.HTTP, Protocol.HTTPS,
            Protocol.SHADOWSOCKS, Protocol.TROJAN, Protocol.VLESS, Protocol.DIRECT
        ),
        transports = setOf(TransportKind.TCP, TransportKind.WEBSOCKET),
        note = "TCP relay + DNS forwarding over VpnService; no QUIC, REALITY, XTLS or UDP relay except DNS."
    )

    val LIBBOX = EngineCapability(
        engine = EngineId.LIBBOX,
        bundled = false,
        protocols = setOf(
            Protocol.VLESS, Protocol.VMESS, Protocol.TROJAN, Protocol.SHADOWSOCKS,
            Protocol.SHADOWSOCKS_2022, Protocol.SOCKS5, Protocol.HTTP, Protocol.SSH,
            Protocol.HYSTERIA, Protocol.HYSTERIA2, Protocol.TUIC, Protocol.ANYTLS,
            Protocol.NAIVE, Protocol.OPENVPN, Protocol.SING_BOX_JSON, Protocol.V2RAY_JSON,
            Protocol.OPENCONNECT,
            Protocol.TAILSCALE, Protocol.TOR
        ),
        transports = setOf(
            TransportKind.TCP, TransportKind.WEBSOCKET, TransportKind.GRPC,
            TransportKind.HTTP, TransportKind.HTTP2, TransportKind.HTTP_UPGRADE,
            TransportKind.QUIC
        ),
        requiresTlsLibrary = true,
        rawDocumentOnly = setOf(
            Protocol.OPENCONNECT, Protocol.TAILSCALE, Protocol.TOR
        ),
        note = "GPL-3.0 sing-box v1.14.9 source-build path exists, but no validated AAR/TUN hand-off is included in the verified APK. OpenConnect/Tailscale/Tor require raw sing-box JSON."
    )

    val XRAY = EngineCapability(
        engine = EngineId.XRAY_CORE,
        bundled = false,
        protocols = setOf(Protocol.VLESS, Protocol.VMESS, Protocol.TROJAN, Protocol.SHADOWSOCKS, Protocol.SOCKS5, Protocol.HTTP, Protocol.WIREGUARD),
        transports = setOf(TransportKind.TCP, TransportKind.WEBSOCKET, TransportKind.GRPC, TransportKind.HTTP2, TransportKind.XHTTP, TransportKind.REALITY),
        note = "Not integrated in this build (no verified Xray Android artifact pinned)."
    )

    val WIREGUARD = EngineCapability(
        engine = EngineId.WIREGUARD_TUNNEL, bundled = true,
        protocols = setOf(Protocol.WIREGUARD),
        transports = emptySet(),
        note = "com.wireguard.android:tunnel 1.0.20250531 (wireguard-go, UDP); supports complete .conf files and a validated wireguard:// URI subset. UnifiedVpnService extends GoBackend.VpnService; the AAR service is removed from the merged manifest, so no second service is started."
    )

    val PLATFORM_IKEV2 = EngineCapability(
        engine = EngineId.PLATFORM_IKEV2, bundled = false,
        protocols = setOf(Protocol.IKEV2),
        note = "Android Ikev2VpnProfile (API 30+); platform-managed VPN conflicts with a single VpnService."
    )

    val ALL = listOf(KOTLIN, LIBBOX, XRAY, WIREGUARD, PLATFORM_IKEV2)

    fun byId(id: EngineId): EngineCapability? = ALL.firstOrNull { it.engine == id }
}

sealed class Selection {
    data class Success(val engine: EngineId, val warnings: List<ValidationIssue> = emptyList()) : Selection()
    data class Unsupported(val reason: String, val suggestions: List<EngineId> = emptyList()) : Selection()
}

object EngineSelector {
    /**
     * Chooses an engine for a profile. `available` must only contain engines that
     * are actually present and initialised at runtime.
     */
    fun select(profile: VpnProfile, available: Set<EngineId>): Selection {
        val candidates = EngineCapabilities.ALL.filter { it.engine in available }
        // REALITY / XTLS Vision require a runtime that implements those TLS
        // extensions; never let the Kotlin proxy engine claim them.
        val needsAdvancedTls = profile.tls.realityPublicKey.isNotBlank() ||
            profile.fields["security"]?.equals("reality", ignoreCase = true) == true ||
            profile.transport.kind == TransportKind.REALITY ||
            profile.fields["flow"]?.contains("vision", ignoreCase = true) == true ||
            profile.fields["flow"]?.contains("xtls", ignoreCase = true) == true
        if (needsAdvancedTls && candidates.none { it.engine == EngineId.LIBBOX || it.engine == EngineId.XRAY_CORE }) {
            return Selection.Unsupported(
                "REALITY/XTLS Vision requires an available libbox or Xray engine",
                listOf(EngineId.LIBBOX, EngineId.XRAY_CORE)
            )
        }
        val explicit = profile.engineHint?.let { hint -> candidates.firstOrNull { it.engine == hint } }
        if (profile.engineHint != null && explicit == null) {
            return Selection.Unsupported(
                "Pinned engine '${profile.engineHint!!.display}' is not installed",
                candidates.filter { profile.protocol in it.protocols }.map { it.engine }
            )
        }
        // WireGuard is UDP-only, but TransportKind has no UDP member and its
        // config carries the endpoint/AllowedIPs. Its capability declares no
        // share-URI transport and is exempt from the transport-kind check.
        val usable = candidates.filter { capability -> supportsProfile(capability, profile, needsAdvancedTls) }
        val chosen = if (explicit != null) {
            if (!supportsProfile(explicit, profile, needsAdvancedTls)) {
                return Selection.Unsupported(
                    "Pinned engine '${explicit.engine.display}' cannot carry this profile or its configuration format",
                    usable.map { it.engine }
                )
            }
            explicit
        } else {
            usable.minByOrNull { if (it.bundled) 0 else 1 }
        }
        if (chosen == null) {
            val capable = EngineCapabilities.ALL.filter { profile.protocol in it.protocols }.map { it.engine }
            val reason = when {
                capable.isEmpty() -> "No engine in the registry implements ${profile.protocol.display}"
                profile.protocol in EngineCapabilities.LIBBOX.rawDocumentOnly && profile.format != ConfigFormat.SING_BOX_JSON ->
                    "${profile.protocol.display} is supported by libbox only inside a raw sing-box JSON endpoint, not from this share URI"
                profile.protocol == Protocol.OPENVPN && profile.format !in setOf(ConfigFormat.OVPN, ConfigFormat.SING_BOX_JSON) ->
                    "OpenVPN share URIs are not self-contained; import a .ovpn profile or raw sing-box JSON"
                profile.protocol == Protocol.OPENVPN && profile.format == ConfigFormat.OVPN && SingBoxConfig.build(profile) == null ->
                    "This .ovpn profile uses unsupported directives or external files; inline supported materials and retry, or use a dedicated OpenVPN client"
                profile.protocol == Protocol.WIREGUARD && profile.format == ConfigFormat.SHARE_URI && WireGuardShareUri.toConfigText(profile) == null ->
                    "This WireGuard share URI is incomplete or has unsupported values; import a complete wg.conf instead"
                profile.protocol == Protocol.WIREGUARD && profile.format !in setOf(ConfigFormat.WIREGUARD_CONF, ConfigFormat.SHARE_URI) ->
                    "WireGuard requires a complete wg.conf or a supported wireguard:// share URI"
                profile.format == ConfigFormat.V2RAY_JSON && SingBoxConfig.build(profile) == null ->
                    "This V2Ray/Xray JSON uses features outside the supported single-outbound converter; the original document is preserved"
                profile.unsupportedFields.isNotEmpty() ->
                    "This profile requires unsupported share-link fields: ${profile.unsupportedFields.sorted().joinToString()}; export is preserved but connection is refused"
                profile.transport.kind == TransportKind.XHTTP ->
                    "XHTTP is not supported by pinned sing-box v1.14.9; Xray support is not integrated in this build"
                profile.transport.kind !in EngineCapabilities.KOTLIN.transports ->
                    "Transport ${profile.transport.kind.name.lowercase()} is not supported by an installed engine"
                else -> "Protocol ${profile.protocol.display} requires an engine that is not installed: " +
                    capable.joinToString { it.display }
            }
            return Selection.Unsupported(reason, capable)
        }
        val warnings = ArrayList<ValidationIssue>()
        if (chosen.engine == EngineId.KOTLIN_PROXY) {
            if (profile.transport.kind == TransportKind.WEBSOCKET && profile.protocol !in setOf(Protocol.VLESS, Protocol.TROJAN)) {
                warnings += ValidationIssue("transport", "WebSocket transport is only implemented for VLESS/Trojan in the bundled engine", Severity.WARNING)
            }
            if (profile.tls.realityPublicKey.isNotBlank()) {
                warnings += ValidationIssue("reality", "REALITY is not supported by the Kotlin engine", Severity.WARNING)
            }
            if (profile.protocol == Protocol.VLESS && profile.fields["flow"]?.contains("vision") == true) {
                warnings += ValidationIssue("flow", "XTLS Vision is not supported by the Kotlin engine", Severity.WARNING)
            }
        }
        return Selection.Success(chosen.engine, warnings)
    }

    private fun supportsProfile(capability: EngineCapability, profile: VpnProfile, needsAdvancedTls: Boolean): Boolean {
        if (profile.protocol !in capability.protocols) return false
        if (profile.unsupportedFields.isNotEmpty() && profile.format != ConfigFormat.SING_BOX_JSON) return false
        if (needsAdvancedTls && capability.engine == EngineId.KOTLIN_PROXY) return false
        if (profile.format != ConfigFormat.SING_BOX_JSON && profile.protocol in capability.rawDocumentOnly) return false
        if (profile.protocol == Protocol.OPENVPN && profile.format !in setOf(ConfigFormat.OVPN, ConfigFormat.SING_BOX_JSON)) return false
        if (profile.protocol == Protocol.WIREGUARD) {
            if (profile.format !in setOf(ConfigFormat.WIREGUARD_CONF, ConfigFormat.SHARE_URI)) return false
            if (profile.format == ConfigFormat.SHARE_URI && WireGuardShareUri.toConfigText(profile) == null) return false
        }
        val document = profile.protocol in setOf(Protocol.SING_BOX_JSON, Protocol.V2RAY_JSON, Protocol.CLASH_YAML)
        val wireGuardConfig = capability.engine == EngineId.WIREGUARD_TUNNEL &&
            profile.protocol == Protocol.WIREGUARD && profile.format in setOf(ConfigFormat.WIREGUARD_CONF, ConfigFormat.SHARE_URI)
        val transportSupported = profile.transport.kind in capability.transports || document || wireGuardConfig
        if (!transportSupported) return false
        return when (capability.engine) {
            EngineId.LIBBOX -> SingBoxConfig.build(profile) != null
            EngineId.WIREGUARD_TUNNEL -> wireGuardConfig
            else -> true
        }
    }

    /** Human-readable engine status for the Engine management screen. */
    fun status(engine: EngineId, available: Set<EngineId>): String {
        val cap = EngineCapabilities.byId(engine) ?: return "Unknown engine"
        return when {
            engine in available -> "Available"
            engine == EngineId.LIBBOX -> "Not bundled in this APK — AAR/TUN runtime integration is not verified"
            cap.bundled -> "Bundled (not registered)"
            else -> "Not installed — ${cap.note}"
        }
    }
}
