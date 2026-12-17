package com.bpak.vpn.core

/**
 * Engine capability registry. A protocol is only considered connectable when an
 * *available* engine declares support for it AND for its transport.
 *
 * The bundled engine is compiled into the app. Every other engine must be
 * registered at runtime by the app (e.g. when an optional libbox.aar is present)
 * before it can be selected.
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
            Protocol.WIREGUARD, Protocol.HYSTERIA, Protocol.HYSTERIA2, Protocol.TUIC,
            Protocol.ANYTLS, Protocol.NAIVE, Protocol.OPENVPN, Protocol.SING_BOX_JSON,
            Protocol.DIRECT, Protocol.HYSTERIA, Protocol.OPENCONNECT,
            Protocol.TAILSCALE, Protocol.TOR
        ),
        transports = setOf(
            TransportKind.TCP, TransportKind.WEBSOCKET, TransportKind.GRPC,
            TransportKind.HTTP, TransportKind.HTTP2, TransportKind.QUIC,
            TransportKind.XHTTP, TransportKind.REALITY
        ),
        requiresTlsLibrary = true,
        rawDocumentOnly = setOf(
            Protocol.OPENVPN, Protocol.OPENCONNECT, Protocol.TAILSCALE, Protocol.TOR
        ),
        note = "sing-box v1.14.9 libbox AAR. Endpoint families require a raw sing-box JSON document; exact feature set depends on build tags."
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
        note = "com.wireguard.android:tunnel 1.0.20250531 (wireguard-go, UDP). UnifiedVpnService extends GoBackend.VpnService; the AAR service is removed from the merged manifest, so no second service is started."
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
        // REALITY / XTLS Vision cannot be carried by the bundled engine: if
        // libbox (or Xray) is absent, report Unsupported rather than connecting
        // with a dialer that will certainly fail.
        val needsAdvancedTls = profile.tls.realityPublicKey.isNotBlank() ||
            profile.fields["security"]?.equals("reality", ignoreCase = true) == true ||
            profile.transport.kind == TransportKind.REALITY ||
            profile.fields["flow"]?.contains("vision", ignoreCase = true) == true ||
            profile.fields["flow"]?.contains("xtls", ignoreCase = true) == true
        if (needsAdvancedTls && candidates.none { it.engine == EngineId.LIBBOX || it.engine == EngineId.XRAY_CORE }) {
            return Selection.Unsupported(
                "REALITY/XTLS Vision requires the optional libbox or Xray engine",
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
        // WireGuard is UDP-only, but TransportKind has no UDP member and wg.conf
        // carries its own endpoint/AllowedIPs. Its capability therefore declares
        // no share-URI transport and is exempt from the transport-kind check.
        val usable = candidates.filter { capability ->
            profile.protocol in capability.protocols &&
                (profile.transport.kind in capability.transports ||
                    capability.engine == EngineId.WIREGUARD_TUNNEL ||
                    profile.protocol in setOf(Protocol.SING_BOX_JSON, Protocol.V2RAY_JSON, Protocol.CLASH_YAML)) &&
                !(needsAdvancedTls && capability.engine == EngineId.KOTLIN_PROXY) &&
                !(profile.protocol in capability.rawDocumentOnly && profile.format != ConfigFormat.SING_BOX_JSON)
        }
        val chosen = explicit?.takeIf { capability ->
            profile.protocol in capability.protocols &&
                !(needsAdvancedTls && capability.engine == EngineId.KOTLIN_PROXY) &&
                !(profile.protocol in capability.rawDocumentOnly && profile.format != ConfigFormat.SING_BOX_JSON)
        } ?: usable.minByOrNull { if (it.bundled) 0 else 1 }
        if (chosen == null) {
            val capable = EngineCapabilities.ALL.filter { profile.protocol in it.protocols }.map { it.engine }
            val reason = when {
                capable.isEmpty() -> "No engine in the registry implements ${profile.protocol.display}"
                profile.protocol in EngineCapabilities.LIBBOX.rawDocumentOnly && profile.format != ConfigFormat.SING_BOX_JSON ->
                    "${profile.protocol.display} is supported by libbox only inside a raw sing-box JSON endpoint, not from this share URI"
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
                warnings += ValidationIssue("reality", "REALITY is not supported by the bundled engine", Severity.WARNING)
            }
            if (profile.protocol == Protocol.VLESS && profile.fields["flow"]?.contains("vision") == true) {
                warnings += ValidationIssue("flow", "XTLS Vision is not supported by the bundled engine", Severity.WARNING)
            }
        }
        return Selection.Success(chosen.engine, warnings)
    }

    /** Human-readable engine status for the Engine management screen. */
    fun status(engine: EngineId, available: Set<EngineId>): String {
        val cap = EngineCapabilities.byId(engine) ?: return "Unknown engine"
        return when {
            engine in available -> "Available"
            cap.bundled -> "Bundled (not registered)"
            else -> "Not installed — ${cap.note}"
        }
    }
}
