package com.bpak.vpn.core

/** Result of automatic format/protocol detection. */
data class Detection(val format: ConfigFormat, val protocol: Protocol, val scheme: String = "")

object ProtocolDetector {
    private val SCHEME_MAP: Map<String, Protocol> = mapOf(
        "vless" to Protocol.VLESS, "vmess" to Protocol.VMESS, "trojan" to Protocol.TROJAN,
        "trojan-go" to Protocol.TROJAN, "ss" to Protocol.SHADOWSOCKS,
        "ss2022" to Protocol.SHADOWSOCKS_2022, "socks" to Protocol.SOCKS5,
        "socks5" to Protocol.SOCKS5, "socks4" to Protocol.SOCKS4,
        "http" to Protocol.HTTP, "https" to Protocol.HTTPS,
        "ssh" to Protocol.SSH, "naive+https" to Protocol.NAIVE, "naive+http" to Protocol.NAIVE,
        "hysteria" to Protocol.HYSTERIA, "hysteria2" to Protocol.HYSTERIA2, "hy2" to Protocol.HYSTERIA2,
        "tuic" to Protocol.TUIC, "anytls" to Protocol.ANYTLS, "masque" to Protocol.MASQUE,
        "wireguard" to Protocol.WIREGUARD, "wg" to Protocol.WIREGUARD,
        "amnezia" to Protocol.AMNEZIA_WG, "awg" to Protocol.AMNEZIA_WG, "vpn" to Protocol.AMNEZIA_WG,
        "openvpn" to Protocol.OPENVPN, "ovpn" to Protocol.OPENVPN, "ikev2" to Protocol.IKEV2,
        "tailscale" to Protocol.TAILSCALE, "openconnect" to Protocol.OPENCONNECT,
        "psiphon" to Protocol.PSIPHON, "tor" to Protocol.TOR, "dnstt" to Protocol.DNS_TUNNEL,
        "sing-box" to Protocol.SING_BOX_JSON
    )

    fun detect(text: String): Detection {
        val t = text.trim()
        if (t.isEmpty()) return Detection(ConfigFormat.RAW, Protocol.UNKNOWN)
        val scheme = t.substringBefore("://", "").lowercase()
        if (scheme.isNotEmpty() && t.contains("://")) {
            return Detection(ConfigFormat.SHARE_URI, SCHEME_MAP[scheme] ?: Protocol.UNKNOWN, scheme)
        }
        if (t.startsWith("{") || t.startsWith("[")) {
            val json = Json.parseOrNull(t)
            if (json != null) {
                val outbounds = json.get("outbounds")?.asArray() ?: emptyList()
                val isSingBox = outbounds.any { it.get("type") != null } ||
                    json.get("inbounds")?.asArray()?.any { it.get("type") != null } == true ||
                    json.get("endpoints")?.asArray()?.any { it.get("type") != null } == true ||
                    json.get("dns")?.get("servers") != null
                return Detection(
                    if (isSingBox) ConfigFormat.SING_BOX_JSON else ConfigFormat.V2RAY_JSON,
                    if (isSingBox) Protocol.SING_BOX_JSON else Protocol.V2RAY_JSON
                )
            }
            // A base64 subscription can start with '[' only rarely; fall through.
        }
        if (t.contains("[Interface]")) {
            val amnezia = Regex("(?im)^\\s*(Jc|Jmin|Jmax|S1|S2|H1|H2|H3|H4)\\s*=").containsMatchIn(t)
            return Detection(ConfigFormat.WIREGUARD_CONF, if (amnezia) Protocol.AMNEZIA_WG else Protocol.WIREGUARD)
        }
        if (Regex("(?im)^\\s*(client|remote|dev)\\b").containsMatchIn(t) && t.contains("remote ")) {
            return Detection(ConfigFormat.OVPN, Protocol.OPENVPN)
        }
        if (t.contains("proxies:") || t.contains("proxy-groups:")) {
            return Detection(ConfigFormat.CLASH_YAML, Protocol.CLASH_YAML)
        }
        if (t.contains("://") && t.lines().size > 1) {
            return Detection(ConfigFormat.SUBSCRIPTION, Protocol.UNKNOWN)
        }
        val decoded = Encoding.decodeSubscription(t)
        if (decoded !== t && (decoded.contains("://") || decoded.contains("[Interface]"))) {
            return Detection(ConfigFormat.SUBSCRIPTION, Protocol.UNKNOWN)
        }
        return Detection(ConfigFormat.RAW, Protocol.UNKNOWN)
    }
}

data class UriParts(
    val scheme: String,
    val userInfo: String,
    val host: String,
    val port: Int?,
    val path: String,
    val query: Map<String, String>,
    val fragment: String,
    val raw: String
)

object UriParser {
    fun parse(raw: String): UriParts? {
        val schemeEnd = raw.indexOf("://")
        if (schemeEnd <= 0) return null
        val scheme = raw.substring(0, schemeEnd).lowercase()
        var rest = raw.substring(schemeEnd + 3)
        val fragment = rest.substringAfterLast('#', "").let { Encoding.percentDecode(it) }
        rest = rest.substringBeforeLast('#')
        val queryString = rest.substringAfter('?', "")
        val query = if (queryString.isEmpty()) emptyMap() else Encoding.parseQuery(queryString)
        rest = rest.substringBefore('?')
        val authority = rest.substringBefore('/')
        val path = "/" + rest.substringAfter('/', "")
        val userInfo = authority.substringBeforeLast('@', "")
        val hostPort = authority.substringAfterLast('@')
        val host: String
        val port: Int?
        if (hostPort.startsWith('[')) {
            val end = hostPort.indexOf(']')
            host = if (end > 0) hostPort.substring(1, end) else hostPort
            port = hostPort.substringAfter(']').removePrefix(":").toIntOrNull()
        } else {
            val colon = hostPort.lastIndexOf(':')
            host = if (colon > 0) hostPort.substring(0, colon) else hostPort
            port = if (colon > 0) hostPort.substring(colon + 1).toIntOrNull() else null
        }
        return UriParts(scheme, Encoding.percentDecode(userInfo), host, port, path, query, fragment, raw)
    }
}

object ConfigParser {
    fun parse(text: String, source: String = "manual", group: String = "Default", now: Long = 0L): ParseResult {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ParseResult(emptyList(), listOf(ValidationIssue("input", "Configuration is empty")), ConfigFormat.RAW)
        val detection = ProtocolDetector.detect(trimmed)
        return when (detection.format) {
            ConfigFormat.SUBSCRIPTION -> SubscriptionParser.parse(trimmed, source, group, now)
            ConfigFormat.SING_BOX_JSON, ConfigFormat.V2RAY_JSON -> parseDocument(trimmed, detection, source, group, now)
            ConfigFormat.WIREGUARD_CONF -> parseWireGuardConf(trimmed, detection.protocol, source, group, now)
            ConfigFormat.OVPN -> parseOvpn(trimmed, source, group, now)
            ConfigFormat.SHARE_URI -> {
                val lines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (lines.size > 1) SubscriptionParser.parse(trimmed, source, group, now)
                else parseSingle(lines.first(), detection, source, group, now)
            }
            ConfigFormat.CLASH_YAML -> parseDocument(trimmed, detection, source, group, now)
            else -> ParseResult(emptyList(), listOf(ValidationIssue("format", "Unrecognised configuration format; nothing was imported")), ConfigFormat.RAW)
        }
    }

    fun parseSingle(
        line: String,
        detection: Detection = ProtocolDetector.detect(line),
        source: String = "manual",
        group: String = "Default",
        now: Long = 0L
    ): ParseResult {
        val d = if (detection == Detection(ConfigFormat.RAW, Protocol.UNKNOWN)) ProtocolDetector.detect(line) else detection
        val id = "p" + Encoding.sha256Hex(line).take(16)
        val base = VpnProfile(
            id = id, name = "", group = group, protocol = d.protocol,
            format = d.format, raw = line, source = source, createdAt = now, updatedAt = now
        )
        when (d.format) {
            ConfigFormat.OVPN -> return parseOvpn(line, source, group, now)
            ConfigFormat.WIREGUARD_CONF -> return parseWireGuardConf(line, d.protocol, source, group, now)
            ConfigFormat.SING_BOX_JSON, ConfigFormat.V2RAY_JSON, ConfigFormat.CLASH_YAML ->
                return parseDocument(line, d, source, group, now)
            else -> Unit
        }
        val profile: VpnProfile = when (d.scheme) {
            "vmess" -> parseVmess(line, base)
            "ss", "ss2022" -> parseShadowsocks(line, base, d.scheme)
            "vpn", "amnezia", "awg" -> parseAmnezia(line, base)
            else -> parseGenericUri(line, base, d.protocol)
        }
        val named = if (profile.name.isBlank()) profile.copy(name = defaultName(profile)) else profile
        val issues = Validator.validate(named)
        return ParseResult(listOf(named), issues, d.format, named.protocol)
    }

    private fun defaultName(p: VpnProfile): String = when {
        p.server.isNotBlank() -> "${p.protocol.display} · ${p.server}${if (p.serverPort > 0) ":${p.serverPort}" else ""}"
        p.protocol != Protocol.UNKNOWN -> "${p.protocol.display} · ${p.id}"
        else -> "Imported profile ${p.id}"
    }

    private fun parseGenericUri(line: String, base: VpnProfile, protocol: Protocol): VpnProfile {
        val u = UriParser.parse(line) ?: return base.copy(fields = mapOf("parse_error" to "malformed URI"))
        val q = u.query
        val user = u.userInfo.substringBefore(':', u.userInfo)
        val pass = u.userInfo.substringAfter(':', "")
        val server = u.host
        val port = u.port ?: defaultPort(protocol, q)
        val tls = TlsOptions(
            enabled = q["security"] in setOf("tls", "reality") || u.scheme in setOf("https", "trojan", "hysteria2", "hy2", "tuic", "anytls", "masque", "naive+https"),
            sni = q["sni"] ?: q["peer"] ?: q["host"] ?: "",
            alpn = (q["alpn"] ?: "").split(",").filter { it.isNotBlank() },
            allowInsecure = q["insecure"] in setOf("1", "true", "yes") || q["allowInsecure"] == "1" || q["skip_cert_verify"] == "1",
            fingerprint = q["fp"] ?: "",
            realityPublicKey = q["pbk"] ?: "",
            realityShortId = q["sid"] ?: "",
            certificate = q["cert"] ?: ""
        )
        val transportKind = when (q["type"]?.lowercase() ?: q["net"]?.lowercase() ?: "tcp") {
            "ws", "websocket" -> TransportKind.WEBSOCKET
            "grpc" -> TransportKind.GRPC
            "http", "h2", "http2" -> TransportKind.HTTP2
            "httpupgrade", "http-upgrade" -> TransportKind.HTTP_UPGRADE
            "quic" -> TransportKind.QUIC
            "xhttp" -> TransportKind.XHTTP
            "reality" -> TransportKind.REALITY
            else -> TransportKind.TCP
        }
        val transport = TransportOptions(
            kind = transportKind,
            host = q["host"] ?: q["headers"] ?: "",
            path = q["path"] ?: "",
            headers = parseHeaders(q["header"] ?: q["headers"] ?: ""),
            serviceName = q["serviceName"] ?: q["service-name"] ?: "",
            earlyData = q["ed"]?.toIntOrNull() ?: 0,
            mode = q["mode"] ?: ""
        )
        val passwordFromQuery = q["password"] ?: q["auth"] ?: q["auth_str"] ?: q["token"]
        val passwordFromUserInfo = when (protocol) {
            // These share-link schemes encode a single password before `@`, not user:password.
            Protocol.TROJAN, Protocol.HYSTERIA, Protocol.HYSTERIA2, Protocol.ANYTLS -> user
            else -> ""
        }
        val credentials = Credentials(
            username = user,
            password = pass.ifBlank { passwordFromQuery ?: passwordFromUserInfo },
            uuid = q["uuid"] ?: user,
            privateKey = q["private_key"] ?: q["privatekey"] ?: "",
            publicKey = q["public_key"] ?: q["publickey"] ?: "",
            presharedKey = q["presharedkey"] ?: q["psk"] ?: "",
            extras = q.filterKeys { it in setOf("auth", "auth_str", "obfs-password", "password", "token", "flow", "encryption") }
        )
        val p = base.copy(
            name = u.fragment,
            server = server,
            serverPort = port,
            credentials = credentials,
            tls = tls,
            transport = transport,
            fields = q + mapOf("userinfo" to u.userInfo, "path" to u.path),
            unsupportedFields = buildSet {
                q.keys.filterTo(this) { it in setOf("mux", "seed", "keepalive") }
                if (q.containsKey("mode") && transportKind == TransportKind.XHTTP) add("mode")
                if (q.containsKey("plugin") && protocol in setOf(Protocol.SHADOWSOCKS, Protocol.SHADOWSOCKS_2022)) add("plugin")
                if (q.containsKey("obfs") && protocol !in setOf(Protocol.HYSTERIA, Protocol.HYSTERIA2)) add("obfs")
                if ((q.containsKey("obfs-password") || q.containsKey("obfsPassword")) && protocol != Protocol.HYSTERIA2) add("obfs-password")
                if (q.containsKey("flow") && protocol != Protocol.VLESS) add("flow")
                if ((q.containsKey("pbk") || q.containsKey("sid")) && protocol != Protocol.VLESS) add("reality")
                if (q.containsKey("serviceName") && transportKind != TransportKind.GRPC) add("serviceName")
                if (q.containsKey("ed") && transportKind != TransportKind.WEBSOCKET) add("ed")
                if (q.containsKey("cert") && protocol != Protocol.OPENVPN) add("cert")
                if (q.containsKey("alpn") && !tls.enabled) add("alpn")
            }
        )
        return p
    }

    private fun parseHeaders(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return raw.split("|", ";").mapNotNull {
            val i = it.indexOf(':')
            if (i <= 0) null else it.substring(0, i).trim() to it.substring(i + 1).trim()
        }.toMap()
    }

    private fun defaultPort(protocol: Protocol, q: Map<String, String>): Int = when (protocol) {
        Protocol.HTTP, Protocol.HTTPS -> 8080
        Protocol.SOCKS4, Protocol.SOCKS5 -> 1080
        Protocol.SSH -> 22
        Protocol.OPENVPN -> 1194
        Protocol.IKEV2 -> 500
        Protocol.VLESS, Protocol.VMESS, Protocol.TROJAN, Protocol.ANYTLS, Protocol.MASQUE -> 443
        Protocol.HYSTERIA, Protocol.HYSTERIA2 -> 443
        Protocol.TUIC -> 443
        Protocol.WIREGUARD, Protocol.AMNEZIA_WG -> 51820
        Protocol.SHADOWSOCKS, Protocol.SHADOWSOCKS_2022 -> 8388
        else -> q["port"]?.toIntOrNull() ?: 443
    }

    private fun parseVmess(line: String, base: VpnProfile): VpnProfile {
        val payload = line.removePrefix("vmess://").substringBefore('#')
        val name = Encoding.percentDecode(line.substringAfter('#', ""))
        val jsonText = Encoding.base64DecodeUtf8(payload)
            ?: return base.copy(name = name, fields = mapOf("parse_error" to "vmess payload is not valid base64"))
        val json = Json.parseOrNull(jsonText)
            ?: return base.copy(name = name, fields = mapOf("parse_error" to "vmess payload is not valid JSON"))
        val add = json.string("add") ?: ""
        val port = json.int("port") ?: 443
        val net = json.string("net") ?: "tcp"
        val tlsEnabled = json.string("tls") in setOf("tls", "true", "1")
        val q = linkedMapOf<String, String>()
        for ((k, v) in json.asObject()) q[k] = v.asString() ?: v.asLong()?.toString() ?: v.asBoolean()?.toString() ?: ""
        return base.copy(
            name = json.string("ps")?.takeIf { it.isNotBlank() } ?: name,
            protocol = Protocol.VMESS,
            server = add, serverPort = port,
            credentials = Credentials(uuid = json.string("id") ?: "", extras = mapOf("aid" to (json.string("aid") ?: "0"))),
            tls = TlsOptions(
                enabled = tlsEnabled,
                sni = json.string("sni") ?: json.string("host") ?: "",
                alpn = (json.string("alpn") ?: "").split(",").filter { it.isNotBlank() },
                fingerprint = json.string("fp") ?: ""
            ),
            transport = TransportOptions(
                kind = when (net) { "ws" -> TransportKind.WEBSOCKET; "grpc" -> TransportKind.GRPC; "h2" -> TransportKind.HTTP2; else -> TransportKind.TCP },
                host = json.string("host") ?: "",
                path = json.string("path") ?: "",
                serviceName = json.string("path") ?: ""
            ),
            fields = q,
            unsupportedFields = emptySet()
        )
    }

    private fun parseShadowsocks(line: String, base: VpnProfile, scheme: String): VpnProfile {
        val payload = line.substringAfter("://").substringBefore('#')
        val name = Encoding.percentDecode(line.substringAfter('#', ""))
        val at = payload.indexOf('@')
        val encodedUser = if (at > 0) payload.substring(0, at) else payload
        val decoded = Encoding.base64DecodeUtf8(encodedUser)
        // SIP002: ss://BASE64(method:password)@host:port/?plugin=...#tag
        val sip002 = if (at > 0) decoded?.takeIf { it.contains(":") } else null
        if (sip002 != null) {
            val query = line.substringAfter('?', "").substringBefore('#')
            val method = sip002.substringBefore(':')
            val password = sip002.substringAfter(':')
            val hostPort = payload.substring(at + 1).substringBefore('/')
            val u = UriParser.parse("ss://$hostPort/?$query#$name")
            return base.copy(
                name = name, protocol = if (method.contains("2022")) Protocol.SHADOWSOCKS_2022 else Protocol.SHADOWSOCKS,
                server = u?.host ?: hostPort.substringBeforeLast(':'),
                serverPort = u?.port ?: 8388,
                credentials = Credentials(password = password, extras = mapOf("method" to method)),
                fields = mapOf("method" to method) + (u?.query ?: emptyMap()),
                unsupportedFields = (u?.query?.keys ?: emptySet()).filter { it.startsWith("plugin") }.toSet()
            )
        }
        // Legacy: ss://BASE64(method:password@host:port)
        val legacy = Encoding.base64DecodeUtf8(payload) ?: payload
        val methodPass = legacy.substringBefore('@')
        val hostPort = legacy.substringAfter('@')
        val method = methodPass.substringBefore(':')
        val password = methodPass.substringAfter(':')
        return base.copy(
            name = name, protocol = if (method.contains("2022")) Protocol.SHADOWSOCKS_2022 else Protocol.SHADOWSOCKS,
            server = hostPort.substringBeforeLast(':'),
            serverPort = hostPort.substringAfterLast(':').toIntOrNull() ?: 8388,
            credentials = Credentials(password = password, extras = mapOf("method" to method)),
            fields = mapOf("method" to method)
        )
    }

    private fun parseAmnezia(line: String, base: VpnProfile): VpnProfile {
        val payload = line.substringAfter("://").substringBefore('#')
        val name = Encoding.percentDecode(line.substringAfter('#', ""))
        val decoded = Encoding.base64DecodeUtf8(payload) ?: payload
        val json = Json.parseOrNull(decoded)
        val fields = json?.asObject()?.mapValues { (_, v) -> v.asString() ?: v.asLong()?.toString() ?: "" } ?: mapOf("raw" to decoded)
        return base.copy(
            name = name, protocol = Protocol.AMNEZIA_WG,
            server = fields["hostName"] ?: fields["host"] ?: fields["server"] ?: "",
            serverPort = fields["port"]?.toIntOrNull() ?: 51820,
            credentials = Credentials(privateKey = fields["privateKey"] ?: fields["private_key"] ?: "", publicKey = fields["publicKey"] ?: ""),
            fields = fields,
            unsupportedFields = fields.keys.filter { it.startsWith("J") || it.startsWith("S") || it.startsWith("H") }.toSet()
        )
    }

    private fun parseDocument(text: String, detection: Detection, source: String, group: String, now: Long): ParseResult {
        val id = "p" + Encoding.sha256Hex(text).take(16)
        val fields = if (detection.format == ConfigFormat.SING_BOX_JSON || detection.format == ConfigFormat.V2RAY_JSON) {
            val json = Json.parseOrNull(text)
            val outbounds = json?.get("outbounds")?.asArray() ?: emptyList()
            mapOf("outbound_count" to outbounds.size.toString()) +
                outbounds.mapIndexed { i, o -> "outbound_$i" to (o.string("type") ?: o.string("protocol") ?: "?") }.toMap()
        } else emptyMap()
        val profile = VpnProfile(
            id = id, name = "${detection.protocol.display} document · ${id.take(8)}", group = group,
            protocol = detection.protocol, format = detection.format, fields = fields,
            raw = text, source = source, createdAt = now, updatedAt = now
        )
        val engineNote = when (detection.format) {
            ConfigFormat.SING_BOX_JSON -> "Raw sing-box JSON is passed to libbox; connection still depends on valid options and Android integration."
            ConfigFormat.V2RAY_JSON -> "V2Ray/Xray JSON conversion is limited to a single supported proxy outbound without custom routing; unsupported documents remain preserved."
            ConfigFormat.CLASH_YAML -> "Clash YAML is preserved, but no Clash-to-sing-box converter is enabled in this build."
            else -> "This document is preserved and requires a compatible engine."
        }
        val issues = Validator.validate(profile) + ValidationIssue("engine", engineNote, Severity.WARNING)
        return ParseResult(listOf(profile), issues, detection.format, detection.protocol)
    }

    private fun parseOvpn(text: String, source: String, group: String, now: Long): ParseResult {
        val fields = LinkedHashMap<String, String>()
        val inlineBlocks = LinkedHashMap<String, String>()
        var currentBlock: StringBuilder? = null
        for (line in text.lines()) {
            val t = line.trim()
            if (t.startsWith("<") && t.endsWith(">") && !t.startsWith("</")) {
                val key = t.removePrefix("<").removeSuffix(">").lowercase()
                currentBlock = StringBuilder()
                inlineBlocks[key] = ""
                continue
            }
            if (t.startsWith("</")) {
                currentBlock?.let { sb -> inlineBlocks.entries.lastOrNull { it.value.isEmpty() }?.setValue(sb.toString()) }
                currentBlock = null
                continue
            }
            if (currentBlock != null) { currentBlock.append(t).append('\n'); continue }
            if (t.isEmpty() || t.startsWith("#") || t.startsWith(";")) continue
            val parts = t.split(Regex("\\s+"), limit = 2)
            val key = parts[0].lowercase()
            val value = parts.getOrElse(1) { "" }
            if (key.equals("remote", ignoreCase = true)) {
                val index = fields.keys.count { it.startsWith("remote.") }
                fields["remote.$index"] = value
                fields.putIfAbsent("remote", value)
            } else {
                fields[key] = value
            }
        }
        val firstRemote = fields["remote.0"] ?: fields["remote"] ?: ""
        val remote = firstRemote.split(Regex("\\s+")).filter { it.isNotBlank() }
        val server = remote.getOrElse(0) { "" }
        val port = remote.getOrElse(1) { "1194" }.toIntOrNull() ?: 1194
        val authLines = inlineBlocks["auth-user-pass"]?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val id = "p" + Encoding.sha256Hex(text).take(16)
        val profile = VpnProfile(
            id = id, name = firstRemote.takeIf { it.isNotBlank() }?.let { "OpenVPN · $it" } ?: "OpenVPN profile",
            group = group, protocol = Protocol.OPENVPN, format = ConfigFormat.OVPN,
            server = server, serverPort = port,
            credentials = Credentials(
                username = authLines.getOrNull(0) ?: "",
                password = authLines.getOrNull(1) ?: "",
                extras = inlineBlocks
            ),
            tls = TlsOptions(enabled = fields.containsKey("tls-client") || fields.containsKey("client") || inlineBlocks.containsKey("ca")),
            transport = TransportOptions(kind = TransportKind.TCP),
            fields = fields, unsupportedFields = emptySet(),
            raw = text, source = source, createdAt = now, updatedAt = now
        )
        return ParseResult(listOf(profile), Validator.validate(profile), ConfigFormat.OVPN, Protocol.OPENVPN)
    }

    private fun parseWireGuardConf(text: String, protocol: Protocol, source: String, group: String, now: Long): ParseResult {
        val fields = LinkedHashMap<String, String>()
        var section = ""
        for (line in text.lines()) {
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) continue
            if (t.startsWith("[")) { section = t; continue }
            val i = t.indexOf('=')
            if (i > 0) fields[section.removePrefix("[").removeSuffix("]") + "." + t.substring(0, i).trim()] = t.substring(i + 1).trim()
        }
        val endpoint = fields["Peer.Endpoint"] ?: fields["peer.Endpoint"] ?: ""
        val id = "p" + Encoding.sha256Hex(text).take(16)
        val profile = VpnProfile(
            id = id, name = "${protocol.display} · ${endpoint.ifBlank { id.take(8) }}", group = group,
            protocol = protocol, format = ConfigFormat.WIREGUARD_CONF,
            server = endpoint.substringBeforeLast(':'), serverPort = endpoint.substringAfterLast(':').toIntOrNull() ?: 51820,
            credentials = Credentials(
                privateKey = fields["Interface.PrivateKey"] ?: "",
                publicKey = fields["Peer.PublicKey"] ?: "",
                presharedKey = fields["Peer.PresharedKey"] ?: "",
                extras = fields.filterKeys { it.startsWith("Interface.") || it.startsWith("Peer.") }
            ),
            fields = fields,
            unsupportedFields = fields.keys.filter { it.substringAfter('.') in setOf("Jc", "Jmin", "Jmax", "S1", "S2", "H1", "H2", "H3", "H4", "I1", "I2", "I3", "I4", "I5") }.toSet(),
            raw = text, source = source, createdAt = now, updatedAt = now
        )
        return ParseResult(listOf(profile), Validator.validate(profile), ConfigFormat.WIREGUARD_CONF, protocol)
    }
}
