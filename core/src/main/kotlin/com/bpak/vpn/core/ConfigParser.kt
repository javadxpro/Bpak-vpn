package com.bpak.vpn.core

/** Result of automatic format/protocol detection. */
data class Detection(val format: ConfigFormat, val protocol: Protocol, val scheme: String = "")

object ProtocolDetector {
    private val SCHEME_MAP: Map<String, Protocol> = mapOf(
        "vless" to Protocol.VLESS, "vmess" to Protocol.VMESS, "trojan" to Protocol.TROJAN,
        "trojan-go" to Protocol.TROJAN, "ss" to Protocol.SHADOWSOCKS,
        "ss2022" to Protocol.SHADOWSOCKS_2022, "socks" to Protocol.SOCKS5,
        "socks5" to Protocol.SOCKS5, "socks4" to Protocol.SOCKS4,
        "ssr" to Protocol.SHADOWSOCKS_R,
        "http" to Protocol.HTTP, "https" to Protocol.HTTPS,
        "ssh" to Protocol.SSH, "naive+https" to Protocol.NAIVE, "naive+http" to Protocol.NAIVE,
        "hysteria" to Protocol.HYSTERIA, "hysteria2" to Protocol.HYSTERIA2, "hy2" to Protocol.HYSTERIA2,
        "tuic" to Protocol.TUIC, "anytls" to Protocol.ANYTLS, "masque" to Protocol.MASQUE,
        "wireguard" to Protocol.WIREGUARD, "wg" to Protocol.WIREGUARD,
        "amnezia" to Protocol.AMNEZIA_WG, "awg" to Protocol.AMNEZIA_WG, "vpn" to Protocol.AMNEZIA_WG,
        "openvpn" to Protocol.OPENVPN, "ovpn" to Protocol.OPENVPN, "ikev2" to Protocol.IKEV2,
        "hiddify" to Protocol.UNKNOWN,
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
        if (Regex("(?im)^\\s*(proxies|proxy-groups|rules)\\s*:").containsMatchIn(t)) {
            return Detection(ConfigFormat.CLASH_YAML, Protocol.CLASH_YAML)
        }
        if (ProxyIniParser.looksLikeConfig(t)) return Detection(ConfigFormat.PROXY_INI, Protocol.UNKNOWN)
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
            ConfigFormat.CLASH_YAML -> parseClashYaml(trimmed, source, group, now)
            ConfigFormat.PROXY_INI -> parseProxyIni(trimmed, source, group, now)
            ConfigFormat.SHARE_URI -> {
                val lines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (lines.size > 1) SubscriptionParser.parse(trimmed, source, group, now)
                else parseSingle(lines.first(), detection, source, group, now)
            }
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
        HiddifyLinkParser.parse(line)?.let {
            return ParseResult(
                emptyList(),
                listOf(ValidationIssue("hiddify-link", "Hiddify subscription URL recognized; the remote content is not fetched automatically", Severity.INFO)),
                ConfigFormat.SUBSCRIPTION
            )
        }
        if (d.scheme == "hiddify") {
            return ParseResult(
                emptyList(),
                listOf(ValidationIssue("hiddify-link", "Unsupported or invalid Hiddify install link", Severity.ERROR)),
                ConfigFormat.RAW
            )
        }
        val id = "p" + Encoding.sha256Hex(line).take(16)
        val base = VpnProfile(
            id = id, name = "", group = group, protocol = d.protocol,
            format = d.format, raw = line, source = source, createdAt = now, updatedAt = now
        )
        when (d.format) {
            ConfigFormat.OVPN -> return parseOvpn(line, source, group, now)
            ConfigFormat.WIREGUARD_CONF -> return parseWireGuardConf(line, d.protocol, source, group, now)
            ConfigFormat.CLASH_YAML -> return parseClashYaml(line, source, group, now)
            ConfigFormat.PROXY_INI -> return parseProxyIni(line, source, group, now)
            ConfigFormat.SING_BOX_JSON, ConfigFormat.V2RAY_JSON ->
                return parseDocument(line, d, source, group, now)
            else -> Unit
        }
        val profile: VpnProfile = when (d.scheme) {
            "vmess" -> parseVmess(line, base)
            "ss", "ss2022" -> parseShadowsocks(line, base, d.scheme)
            "ssr" -> parseShadowsocksR(line, base)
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
        val normalizedQuery = q.entries.associate { it.key.lowercase() to it.value }
        val credentials = if (protocol == Protocol.WIREGUARD) {
            Credentials(
                privateKey = normalizedQuery["private_key"] ?: normalizedQuery["privatekey"]
                    ?: u.userInfo.takeIf { it.isNotBlank() && ':' !in it }.orEmpty(),
                publicKey = normalizedQuery["public_key"] ?: normalizedQuery["publickey"].orEmpty(),
                presharedKey = normalizedQuery["preshared_key"] ?: normalizedQuery["presharedkey"] ?: normalizedQuery["psk"].orEmpty()
            )
        } else {
            Credentials(
                username = user,
                password = pass.ifBlank { passwordFromQuery ?: passwordFromUserInfo },
                uuid = q["uuid"] ?: user,
                privateKey = q["private_key"] ?: q["privatekey"] ?: "",
                publicKey = q["public_key"] ?: q["publickey"] ?: "",
                presharedKey = q["presharedkey"] ?: q["psk"] ?: "",
                extras = q.filterKeys { it in setOf("auth", "auth_str", "obfs-password", "password", "token", "flow", "encryption") }
            )
        }
        val p = base.copy(
            name = u.fragment,
            server = server,
            serverPort = port,
            credentials = credentials,
            tls = tls,
            transport = transport,
            fields = q + mapOf("userinfo" to u.userInfo, "path" to u.path),
            unsupportedFields = buildSet {
                q.keys.filterTo(this) {
                    it.lowercase() in setOf("mux", "seed", "keepalive") &&
                        !(protocol == Protocol.WIREGUARD && it.equals("keepalive", ignoreCase = true))
                }
                if (protocol == Protocol.WIREGUARD) {
                    q.keys.filterTo(this) { it.lowercase() !in WireGuardShareUri.supportedQueryFields() }
                }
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

    /**
     * Imports the legacy ShadowsocksR URI shape for storage/export only. There
     * is deliberately no SSR engine capability in this build, so selection will
     * refuse to connect it instead of treating it as ordinary Shadowsocks.
     */
    private fun parseShadowsocksR(line: String, base: VpnProfile): VpnProfile {
        val payload = line.substringAfter("://").substringBefore('#')
        val fragment = Encoding.percentDecode(line.substringAfter('#', ""))
        fun malformed(message: String) = base.copy(
            name = fragment,
            protocol = Protocol.SHADOWSOCKS_R,
            fields = mapOf("parse_error" to message),
            unsupportedFields = setOf("shadowsocksr")
        )
        val decoded = Encoding.base64DecodeUtf8(payload)
            ?: return malformed("ShadowsocksR payload is not valid base64")
        val main = decoded.substringBefore("/?")
        val match = Regex("""^(\[[^\]]+\]|[^:]+):([0-9]{1,5}):([^:]+):([^:]+):([^:]+):(.*)$""")
            .matchEntire(main) ?: return malformed("ShadowsocksR server fields are malformed")
        val host = match.groupValues[1].removeSurrounding("[", "]")
        val port = match.groupValues[2].toIntOrNull()?.takeIf { it in 1..65535 }
            ?: return malformed("ShadowsocksR port is invalid")
        val cipher = match.groupValues[4]
        val password = Encoding.base64DecodeUtf8(match.groupValues[6])
            ?: return malformed("ShadowsocksR password is not valid base64")
        val paramsText = decoded.substringAfter("/?", "")
        val params = LinkedHashMap<String, String>()
        for (part in paramsText.split('&')) {
            if (part.isBlank()) continue
            val separator = part.indexOf('=')
            val key = Encoding.percentDecode(if (separator < 0) part else part.substring(0, separator))
            val value = if (separator < 0) "" else Encoding.percentDecode(part.substring(separator + 1))
            if (key.isNotBlank()) params[key] = value
        }
        fun decodedParam(key: String): String? = params[key]?.let {
            Encoding.base64DecodeUtf8(it) ?: it
        }
        val name = fragment.ifBlank { decodedParam("remarks").orEmpty() }
        val fields = linkedMapOf(
            "method" to cipher,
            "protocol" to match.groupValues[3],
            "obfs" to match.groupValues[5]
        )
        for (key in listOf("obfsparam", "protoparam", "group", "udpport", "uot")) {
            params[key]?.let { fields[key] = decodedParam(key) ?: it }
        }
        return base.copy(
            name = name,
            protocol = Protocol.SHADOWSOCKS_R,
            server = host,
            serverPort = port,
            credentials = Credentials(password = password),
            fields = fields,
            unsupportedFields = setOf("shadowsocksr")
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

    private fun parseProxyIni(text: String, source: String, group: String, now: Long): ParseResult {
        val document = ProxyIniParser.parse(text)
        val profiles = ArrayList<VpnProfile>()
        val issues = ArrayList<ValidationIssue>()
        for (message in document.issues) {
            val fatal = message.startsWith("Proxy INI exceeds") || message.startsWith("No supported local")
            issues += ValidationIssue("proxy-ini", message, if (fatal) Severity.ERROR else Severity.WARNING)
        }
        for ((index, entry) in document.entries.withIndex()) {
            val shareLink = proxyIniShareLink(entry)
            if (shareLink == null) {
                issues += ValidationIssue("line ${index + 1}", "Could not convert this proxy entry to a Bpak profile", Severity.WARNING)
                continue
            }
            val parsed = parseSingle(shareLink, source = source, group = group, now = now)
            val profile = parsed.first
            if (profile == null) {
                issues += ValidationIssue("line ${index + 1}", "Could not parse the converted proxy entry", Severity.WARNING)
                continue
            }
            val named = profile.copy(
                name = entry.name.ifBlank { profile.name },
                source = source,
                group = group,
                createdAt = now,
                updatedAt = now
            )
            profiles += named
            issues += Validator.validate(named).map { it.copy(field = "proxy[${index + 1}].${it.field}") }
        }
        if (profiles.isEmpty() && issues.none { it.severity == Severity.ERROR }) {
            issues += ValidationIssue("proxy-ini", "No supported proxy entries were imported", Severity.ERROR)
        }
        return ParseResult(profiles, issues, ConfigFormat.PROXY_INI, Protocol.UNKNOWN)
    }

    private fun proxyIniShareLink(entry: ProxyIniEntry): String? {
        val type = entry.type.lowercase()
        val options = entry.options
        fun option(vararg keys: String): String? = keys.asSequence()
            .map { it.lowercase().replace('_', '-') }
            .mapNotNull { options[it]?.takeIf(String::isNotBlank) }
            .firstOrNull()
        fun flag(vararg keys: String): Boolean = option(*keys)?.lowercase() in setOf("true", "1", "yes", "on")
        val host = if (entry.server.contains(':') && !entry.server.startsWith('[')) "[${entry.server}]" else entry.server
        val endpoint = "$host:${entry.port}"
        val name = Encoding.percentEncode(entry.name.ifBlank { "${entry.type} · ${entry.server}" })
        val method = option("method", "encrypt-method", "cipher", "encryption-method").orEmpty()
        val username = option("username", "user").orEmpty()
        val password = option("password", "passwd", "auth", "auth-str").orEmpty()
        val uuid = option("uuid", "id", "password", "username", "user").orEmpty()
        val obfs = option("obfs", "network", "transport")?.lowercase().orEmpty()
        val tls = flag("tls", "tls-enabled") || obfs in setOf("wss", "tls", "websocket-tls") ||
            type in setOf("trojan", "hysteria", "hysteria2", "hy2", "tuic", "anytls", "naive", "https")
        val network = when {
            option("network", "transport")?.lowercase() in setOf("ws", "websocket", "grpc", "h2", "http", "http2", "httpupgrade", "http-upgrade", "xhttp", "quic") -> option("network", "transport")!!.lowercase()
            flag("ws", "websocket") || obfs in setOf("ws", "websocket", "wss", "websocket-tls") -> "ws"
            else -> "tcp"
        }
        val wsPath = option("ws-path", "obfs-uri", "path", "uri").orEmpty()
        val headerHost = option("ws-headers", "ws-header")
            ?.let { Regex("(?i)(?:^|[;|,])\\s*host\\s*:\\s*([^;|,]+)").find(it)?.groupValues?.getOrNull(1)?.trim() }
            .orEmpty()
        val wsHost = option("ws-host", "obfs-host", "host").orEmpty().ifBlank { headerHost }
            .ifBlank { option("servername", "sni", "tls-name").orEmpty() }
        val sni = option("sni", "servername", "tls-name", "peer").orEmpty().ifBlank { wsHost }
        val alpn = option("alpn")?.split(',')?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()

        if (type == "ssr") {
            if (method.isBlank() || password.isBlank()) return null
            val ssrProtocol = option("protocol", "ssr-protocol") ?: "origin"
            val ssrObfs = option("obfs", "obfuscation") ?: "plain"
            val encodedPassword = Encoding.base64Encode(password.toByteArray(Charsets.UTF_8), urlSafe = true, padding = false)
            val ssrParams = linkedMapOf<String, String>()
            fun ssrParam(key: String, vararg aliases: String) {
                option(*aliases)?.takeIf(String::isNotBlank)?.let {
                    ssrParams[key] = Encoding.base64Encode(it.toByteArray(Charsets.UTF_8), urlSafe = true, padding = false)
                }
            }
            ssrParam("obfsparam", "obfs-param", "obfsparam")
            ssrParam("protoparam", "protocol-param", "protoparam")
            ssrParam("group", "group")
            ssrParam("udpport", "udp-port", "udpport")
            ssrParam("uot", "uot")
            val ssrBody = "$endpoint:$ssrProtocol:$method:$ssrObfs:$encodedPassword" +
                ssrParams.takeIf { it.isNotEmpty() }?.let { "/?${Encoding.toQuery(it)}" }.orEmpty()
            val encodedBody = Encoding.base64Encode(ssrBody.toByteArray(Charsets.UTF_8), urlSafe = true, padding = false)
            return "ssr://$encodedBody#$name"
        }

        if (type in setOf("vmess")) {
            val json = JValue.JObj(linkedMapOf(
                "v" to JValue.JStr("2"), "ps" to JValue.JStr(entry.name), "add" to JValue.JStr(entry.server),
                "port" to JValue.JNum(entry.port.toString()), "id" to JValue.JStr(uuid),
                "aid" to JValue.JStr(option("alter-id", "alterid", "alter_id") ?: "0"),
                "scy" to JValue.JStr(method.ifBlank { "auto" }), "net" to JValue.JStr(network),
                "type" to JValue.JStr(option("header-type", "type") ?: "none"),
                "host" to JValue.JStr(wsHost), "path" to JValue.JStr(wsPath),
                "tls" to JValue.JStr(if (tls) "tls" else ""), "sni" to JValue.JStr(sni),
                "fp" to JValue.JStr(option("client-fingerprint", "fingerprint") ?: ""),
                "alpn" to JValue.JStr(alpn.joinToString(","))
            ))
            return "vmess://${Encoding.base64Encode(Json.stringify(json).toByteArray(Charsets.UTF_8))}#$name"
        }

        val query = LinkedHashMap<String, String>()
        fun q(key: String, value: String?) { if (!value.isNullOrBlank()) query[key] = value }
        val realityKey = option("public-key", "publickey", "pbk")
        val realityShortId = option("short-id", "shortid", "sid")
        val security = option("security")?.lowercase()
        when (type) {
            "vless" -> {
                q("encryption", "none")
                q("security", if (security == "reality" || !realityKey.isNullOrBlank()) "reality" else if (tls) "tls" else null)
                q("sni", sni)
                q("flow", option("flow"))
                q("type", network.takeIf { it != "tcp" })
                q("path", wsPath.takeIf { network == "ws" || network == "httpupgrade" })
                q("host", wsHost.takeIf { network == "ws" || network == "httpupgrade" })
                q("pbk", realityKey); q("sid", realityShortId)
                q("fp", option("client-fingerprint", "fingerprint"))
                q("alpn", alpn.joinToString(","))
            }
            "trojan" -> {
                q("security", "tls"); q("sni", sni)
                q("type", network.takeIf { it != "tcp" })
                q("path", wsPath.takeIf { network == "ws" || network == "httpupgrade" })
                q("host", wsHost.takeIf { network == "ws" || network == "httpupgrade" })
                q("serviceName", option("grpc-service-name", "service-name"))
                q("alpn", alpn.joinToString(","))
            }
            "ss", "shadowsocks" -> {
                if (option("plugin") != null) q("plugin", option("plugin"))
                q("plugin-opts", option("plugin-opts", "plugin-options"))
            }
            "hysteria", "hysteria2", "hy2" -> {
                q("sni", sni); q("auth", option("auth", "auth-str"))
                q("upmbps", option("up-mbps", "upmbps", "up"))
                q("downmbps", option("down-mbps", "downmbps", "down"))
                q("obfs", option("obfs-password")?.let { option("obfs") ?: "salamander" } ?: option("obfs"))
                q("obfs-password", option("obfs-password", "obfs-pass"))
                q("ports", option("ports", "server-ports"))
            }
            "tuic" -> {
                q("uuid", uuid); q("congestion_control", option("congestion-control", "congestion-controller"))
                q("udp_relay_mode", option("udp-relay-mode"))
                q("zero_rtt_handshake", option("zero-rtt-handshake"))
                q("heartbeat", option("heartbeat")); q("sni", sni)
            }
            "anytls", "naive", "ssh", "socks", "socks5", "http", "https" -> {
                q("sni", sni); q("alpn", alpn.joinToString(","))
            }
        }
        if (network == "grpc") q("serviceName", option("grpc-service-name", "service-name"))
        if (network == "http" || network == "h2" || network == "http2") q("path", wsPath)
        if (network == "xhttp") q("mode", option("mode"))
        if (flag("skip-cert-verify") || option("tls-verification")?.equals("false", true) == true || flag("allow-insecure")) q("insecure", "1")
        if (option("private-key", "privatekey", "key") != null) q("private_key", option("private-key", "privatekey", "key"))
        if (option("preshared-key", "pre-shared-key", "psk") != null) q("presharedkey", option("preshared-key", "pre-shared-key", "psk"))
        if (option("remote-id") != null) q("remote_id", option("remote-id"))

        val consumed = setOf(
            "tag", "name", "server", "port", "username", "user", "password", "passwd", "auth", "auth-str",
            "uuid", "id", "method", "encrypt-method", "cipher", "encryption-method", "alter-id", "alterid",
            "alter_id", "scy", "tls", "tls-enabled", "tls-verification", "skip-cert-verify", "allow-insecure",
            "sni", "servername", "tls-name", "peer", "network", "transport", "ws", "websocket", "ws-path",
            "ws-headers", "ws-header", "obfs-uri", "path", "uri", "ws-host", "obfs-host", "host", "flow", "public-key", "publickey",
            "pbk", "short-id", "shortid", "sid", "security", "client-fingerprint", "fingerprint", "alpn",
            "header-type", "type", "grpc-service-name", "service-name", "up-mbps", "upmbps", "up", "down-mbps",
            "downmbps", "down", "obfs", "obfs-password", "obfs-pass", "ports", "server-ports", "plugin",
            "plugin-opts", "plugin-options", "congestion-control", "congestion-controller", "udp-relay-mode",
            "zero-rtt-handshake", "heartbeat", "private-key", "privatekey", "key", "preshared-key",
            "pre-shared-key", "psk", "remote-id", "mode"
        )
        for ((key, value) in options) if (key !in consumed) q(key, value)

        val scheme = when (type) {
            "shadowsocks" -> "ss"
            "socks" -> "socks5"
            "hy2" -> "hysteria2"
            "naive" -> "naive+https"
            "http" -> if (tls) "https" else "http"
            else -> type
        }
        if (scheme !in setOf("vless", "trojan", "ss", "socks5", "http", "https", "hysteria", "hysteria2", "tuic", "anytls", "naive+https", "ssh")) return null
        val userInfo = when (type) {
            "vless" -> uuid
            "trojan", "hysteria", "hysteria2", "hy2", "anytls" -> password.ifBlank { option("auth", "auth-str").orEmpty() }
            "tuic" -> listOf(uuid, password).filter { it.isNotBlank() }.joinToString(":")
            else -> listOf(username, password).filter { it.isNotBlank() }.joinToString(":")
        }
        val encodedUserInfo = if (type in setOf("vless", "trojan", "hysteria", "hysteria2", "hy2", "anytls")) {
            Encoding.percentEncode(userInfo)
        } else {
            userInfo.split(':').joinToString(":") { Encoding.percentEncode(it) }
        }
        val auth = if (encodedUserInfo.isNotBlank()) "$encodedUserInfo@" else ""
        val queryText = query.takeIf { it.isNotEmpty() }?.let { "?${Encoding.toQuery(it)}" }.orEmpty()
        val fragment = if (entry.name.isNotBlank()) "#$name" else ""
        if (type in setOf("ss", "shadowsocks")) {
            if (method.isBlank() || password.isBlank()) return null
            val encodedMethodPassword = Encoding.base64Encode("$method:$password".toByteArray(Charsets.UTF_8), urlSafe = true, padding = false)
            val ssQuery = query.takeIf { it.isNotEmpty() }?.let { "?${Encoding.toQuery(it)}" }.orEmpty()
            return "ss://$encodedMethodPassword@$endpoint$ssQuery$fragment"
        }
        return "$scheme://$auth$endpoint$queryText$fragment"
    }

    private fun parseClashYaml(text: String, source: String, group: String, now: Long): ParseResult {
        val document = ClashYamlParser.parse(text)
        val profiles = ArrayList<VpnProfile>()
        val issues = ArrayList<ValidationIssue>()
        for (message in document.issues) {
            val fatal = message.startsWith("No top-level proxies") || message.startsWith("Clash YAML exceeds") ||
                (document.proxies.isEmpty() && message.startsWith("The proxies section"))
            issues += ValidationIssue("clash-yaml", message, if (fatal) Severity.ERROR else Severity.WARNING)
        }
        if (document.hasProxyGroups || document.hasRules) {
            issues += ValidationIssue(
                "clash-routing",
                "Proxy groups and Clash routing rules are not translated; each imported proxy is saved as an individual profile",
                Severity.WARNING
            )
        }
        if (document.hasProxyProviders) {
            issues += ValidationIssue(
                "clash-providers",
                "Remote proxy providers are not fetched; only local entries under 'proxies' are imported",
                Severity.WARNING
            )
        }
        for ((index, entry) in document.proxies.withIndex()) {
            val profile = clashProxyProfile(entry, index + 1, source, group, now)
            if (profile == null) {
                val type = entry.values["type"].orEmpty().ifBlank { "unknown" }
                issues += ValidationIssue("proxy[${index + 1}]", "Clash proxy type '$type' is not supported for import", Severity.WARNING)
                continue
            }
            profiles += profile
            issues += Validator.validate(profile).map { it.copy(field = "proxy[${index + 1}].${it.field}") }
            if (profile.tls.allowInsecure) {
                issues += ValidationIssue("proxy[${index + 1}].tls", "Certificate verification is disabled by this profile", Severity.WARNING)
            }
            if (profile.fields["udp"].equals("true", ignoreCase = true)) {
                issues += ValidationIssue("proxy[${index + 1}].udp", "This profile requests UDP; the bundled Kotlin engine only relays TCP/DNS, so a compatible UDP-capable engine is required", Severity.WARNING)
            }
            val hasUpBandwidth = listOf("up", "up-mbps", "upmbps").any { profile.fields[it] != null }
            val hasDownBandwidth = listOf("down", "down-mbps", "downmbps").any { profile.fields[it] != null }
            val hasUnmappedBandwidth = (hasUpBandwidth && profile.fields["up_mbps"] == null) ||
                (hasDownBandwidth && profile.fields["down_mbps"] == null)
            if (hasUnmappedBandwidth) {
                issues += ValidationIssue("proxy[${index + 1}].bandwidth", "Bandwidth values were preserved but not converted to numeric Mbps", Severity.WARNING)
            }
            if (profile.unsupportedFields.isNotEmpty()) {
                issues += profile.unsupportedFields.sorted().map {
                    ValidationIssue("proxy[${index + 1}].$it", "This option is preserved but is not supported by the available Bpak engines", Severity.WARNING)
                }
            }
        }
        if (profiles.isEmpty() && issues.none { it.severity == Severity.ERROR }) {
            issues += ValidationIssue("proxies", "No connectable proxy entries were found in the Clash YAML", Severity.ERROR)
        }
        return ParseResult(profiles, issues, ConfigFormat.CLASH_YAML, Protocol.CLASH_YAML)
    }

    private fun clashProxyProfile(
        entry: ClashYamlProxy,
        index: Int,
        source: String,
        group: String,
        now: Long
    ): VpnProfile? {
        val fields = LinkedHashMap(entry.values)
        fun value(vararg keys: String): String? = keys.asSequence()
            .map { it.lowercase().replace('_', '-') }
            .mapNotNull { fields[it]?.takeIf(String::isNotBlank) }
            .firstOrNull()
        fun bool(vararg keys: String): Boolean? = value(*keys)?.let {
            when (it.lowercase()) { "true", "yes", "1" -> true; "false", "no", "0" -> false; else -> null }
        }
        fun list(vararg keys: String): List<String> = value(*keys).orEmpty()
            .split(',').map { it.trim().trim('"', '\'') }.filter { it.isNotBlank() }

        val type = value("type")?.lowercase() ?: return null
        val name = value("name", "tag")?.takeIf { it.isNotBlank() } ?: "Clash proxy $index"
        if (type in setOf("wireguard", "wg")) {
            return clashWireGuardProfile(entry, name, source, group, now, fields)
        }
        val protocol = when (type) {
            "vless" -> Protocol.VLESS
            "vmess" -> Protocol.VMESS
            "trojan" -> Protocol.TROJAN
            "ss", "shadowsocks" -> if (value("cipher", "method").orEmpty().startsWith("2022-")) Protocol.SHADOWSOCKS_2022 else Protocol.SHADOWSOCKS
            "socks", "socks5" -> Protocol.SOCKS5
            "http" -> if (bool("tls") == true) Protocol.HTTPS else Protocol.HTTP
            "hysteria" -> Protocol.HYSTERIA
            "hysteria2", "hy2" -> Protocol.HYSTERIA2
            "tuic" -> Protocol.TUIC
            "anytls" -> Protocol.ANYTLS
            "naive" -> Protocol.NAIVE
            "ssh" -> Protocol.SSH
            else -> return null
        }
        val server = value("server", "address").orEmpty()
        val port = value("port")?.toIntOrNull() ?: 0
        val method = value("cipher", "method").orEmpty()
        val username = value("username", "user").orEmpty()
        val password = value("password", "auth", "auth-str", "auth_str").orEmpty()
        val uuid = value("uuid", "id") ?: if (protocol == Protocol.TUIC) username else ""
        val privateKey = value("private-key", "privatekey", "private_key").orEmpty()
        val publicKey = value("public-key", "publickey", "public_key").orEmpty()
        val presharedKey = value("pre-shared-key", "preshared-key", "presharedkey").orEmpty()
        val credentials = Credentials(
            username = username,
            password = password,
            uuid = uuid,
            privateKey = privateKey,
            publicKey = publicKey,
            presharedKey = presharedKey,
            extras = if (method.isNotBlank()) mapOf("method" to method) else emptyMap()
        )
        if (method.isNotBlank()) fields["method"] = method
        if (protocol == Protocol.VMESS) {
            fields["aid"] = value("alter-id", "alterid", "alter_id") ?: "0"
            fields["scy"] = value("cipher", "security") ?: "auto"
        }
        value("flow")?.let { fields["flow"] = it }
        fun bandwidthMbps(vararg keys: String): String? {
            val raw = value(*keys) ?: return null
            val match = Regex("^\\s*(\\d+(?:\\.\\d+)?)\\s*(gbps|gbit/s|g|mbps|mbit/s|m|kbps|k)?\\s*$", RegexOption.IGNORE_CASE).matchEntire(raw)
                ?: return null
            val amount = match.groupValues[1].toDoubleOrNull() ?: return null
            val unit = match.groupValues[2].lowercase()
            val multiplier = when {
                unit.startsWith("g") -> 1000.0
                unit.startsWith("k") -> 0.001
                else -> 1.0
            }
            val mbps = amount * multiplier
            if (mbps <= 0.0 || mbps > 100_000.0 || mbps % 1.0 != 0.0) return null
            return mbps.toLong().toString()
        }
        bandwidthMbps("up", "up-mbps", "upmbps")?.let { fields["up_mbps"] = it }
        bandwidthMbps("down", "down-mbps", "downmbps")?.let { fields["down_mbps"] = it }
        value("obfs-password", "obfs.password")?.let { fields["obfs-password"] = it }
        value("obfs", "obfs.type")?.let { fields["obfs"] = it }
        value("ports", "server-ports")?.let { fields["ports"] = it }
        value("congestion-controller", "congestion-control")?.let { fields["congestion_control"] = it }
        value("udp-relay-mode")?.let { fields["udp_relay_mode"] = it }
        value("ws-opts.early-data-header-name")?.let { fields["earlyDataHeaderName"] = it }

        val realityPublicKey = value("reality-opts.public-key", "reality-opts.public_key", "reality.public-key").orEmpty()
        val realityShortId = value("reality-opts.short-id", "reality-opts.short_id", "reality.short-id").orEmpty()
        val hasRealityOptions = fields.keys.any { it.startsWith("reality-opts.") || it.startsWith("reality.") }
        if (hasRealityOptions) fields["security"] = "reality"
        val sni = value("servername", "server-name", "sni", "tls.server-name").orEmpty()
        val tlsEnabled = bool("tls", "tls.enabled") == true || hasRealityOptions || realityPublicKey.isNotBlank() ||
            protocol in setOf(Protocol.TROJAN, Protocol.HYSTERIA, Protocol.HYSTERIA2, Protocol.TUIC, Protocol.ANYTLS, Protocol.NAIVE) ||
            protocol == Protocol.HTTPS
        val tls = TlsOptions(
            enabled = tlsEnabled,
            sni = sni,
            alpn = list("alpn", "tls.alpn"),
            allowInsecure = bool("skip-cert-verify", "allow-insecure") == true,
            fingerprint = value("client-fingerprint", "fingerprint", "utls.fingerprint").orEmpty(),
            realityPublicKey = realityPublicKey,
            realityShortId = realityShortId
        )
        val network = value("network", "transport")?.lowercase().orEmpty()
        val transportKind = when (network) {
            "ws", "websocket" -> TransportKind.WEBSOCKET
            "grpc" -> TransportKind.GRPC
            "h2", "http", "http2" -> TransportKind.HTTP2
            "httpupgrade", "http-upgrade" -> TransportKind.HTTP_UPGRADE
            "quic" -> TransportKind.QUIC
            "xhttp" -> TransportKind.XHTTP
            else -> if (protocol in setOf(Protocol.HYSTERIA, Protocol.HYSTERIA2, Protocol.TUIC)) TransportKind.QUIC else TransportKind.TCP
        }
        val headers = fields.entries
            .filter { it.key.startsWith("ws-opts.headers.") }
            .associate { entry -> entry.key.substringAfterLast('.') to entry.value }
        val wsHost = headers.entries.firstOrNull { it.key.equals("host", ignoreCase = true) }?.value
            ?: value("ws-opts.headers.host", "ws-opts.headers.host")
            ?: ""
        val transport = TransportOptions(
            kind = transportKind,
            host = wsHost,
            path = value("ws-opts.path", "http-opts.path")?.substringBefore(',') ?: "",
            headers = headers,
            serviceName = value("grpc-opts.grpc-service-name", "grpc-opts.service-name") ?: "",
            earlyData = value("ws-opts.max-early-data", "ws-opts.early-data")?.toIntOrNull() ?: 0
        )
        val unsupported = buildSet {
            if (protocol == Protocol.SHADOWSOCKS || protocol == Protocol.SHADOWSOCKS_2022) {
                if (value("plugin") != null || fields.keys.any { it.startsWith("plugin-opts.") }) add("plugin")
            }
            if (value("smux") != null) add("smux")
            if (hasRealityOptions && realityPublicKey.isBlank()) add("reality-public-key")
            if (value("ws-opts.v2ray-http-upgrade") != null) add("ws-opts.v2ray-http-upgrade")
        }
        return VpnProfile(
            id = "p" + Encoding.sha256Hex(entry.raw).take(16),
            name = name,
            group = group,
            protocol = protocol,
            format = ConfigFormat.CLASH_PROXY_ENTRY,
            server = server,
            serverPort = port,
            credentials = credentials,
            tls = tls,
            transport = transport,
            fields = fields,
            unsupportedFields = unsupported,
            raw = entry.raw,
            source = source,
            createdAt = now,
            updatedAt = now
        )
    }

    private fun clashWireGuardProfile(
        entry: ClashYamlProxy,
        name: String,
        source: String,
        group: String,
        now: Long,
        fields: Map<String, String>
    ): VpnProfile? {
        fun value(vararg keys: String): String? = keys.asSequence()
            .map { it.lowercase().replace('_', '-') }
            .mapNotNull { fields[it]?.takeIf(String::isNotBlank) }
            .firstOrNull()
        fun list(vararg keys: String): List<String> = value(*keys).orEmpty()
            .split(',').map { it.trim().trim('"', '\'') }.filter { it.isNotBlank() }
        val server = value("server", "address").orEmpty()
        val port = value("port")?.toIntOrNull() ?: 51820
        fun addresses(raw: String): String = raw.split(',').map { item ->
            val address = item.trim()
            if (address.isBlank() || '/' in address) address else address + if (':' in address) "/128" else "/32"
        }.filter { it.isNotBlank() }.joinToString(", ")
        val interfaceAddresses = addresses(value("ip", "ip-address", "address").orEmpty())
        val allowed = list("allowed-ips", "allowedips").ifEmpty { listOf("0.0.0.0/0", "::/0") }
        val endpointHost = if (server.contains(':') && !server.startsWith('[')) "[$server]" else server
        val conf = buildString {
            appendLine("[Interface]")
            appendLine("PrivateKey = ${value("private-key", "privatekey", "private_key").orEmpty()}")
            if (interfaceAddresses.isNotBlank()) appendLine("Address = $interfaceAddresses")
            val dns = list("dns")
            if (dns.isNotEmpty()) appendLine("DNS = ${dns.joinToString(", ")}")
            value("mtu")?.toIntOrNull()?.let { appendLine("MTU = $it") }
            appendLine("[Peer]")
            appendLine("PublicKey = ${value("public-key", "publickey", "public_key").orEmpty()}")
            value("pre-shared-key", "preshared-key", "presharedkey")?.let { appendLine("PresharedKey = $it") }
            appendLine("Endpoint = $endpointHost:$port")
            appendLine("AllowedIPs = ${allowed.joinToString(", ")}")
            value("persistent-keepalive", "persistent-keep-alive")?.let { appendLine("PersistentKeepalive = $it") }
        }
        val parsed = parseWireGuardConf(conf, Protocol.WIREGUARD, source, group, now).first ?: return null
        val unsupported = buildSet {
            if (value("reserved") != null) add("reserved")
            if (entry.values.keys.any { it in setOf("jc", "jmin", "jmax", "s1", "s2", "h1", "h2", "h3", "h4") }) add("amneziawg-obfuscation")
            if (value("remote-dns-resolve") != null) add("remote-dns-resolve")
        }
        return parsed.copy(
            id = "p" + Encoding.sha256Hex(entry.raw).take(16),
            name = name,
            fields = parsed.fields + entry.values + mapOf("import_format" to "clash-yaml"),
            unsupportedFields = parsed.unsupportedFields + unsupported,
            raw = conf,
            source = source,
            createdAt = now,
            updatedAt = now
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
            ConfigFormat.CLASH_YAML -> "Clash YAML proxy entries are converted individually; proxy groups and routing rules are not translated."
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
