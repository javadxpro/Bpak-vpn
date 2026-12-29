package com.bpak.vpn.core

/**
 * Dependency-free unit test runner. Kept intentionally simple so the suite runs
 * on the build host with only a JDK + kotlinc, and inside Gradle via
 * `./gradlew :core:verification`.
 */
class TestRunner {
    private val tests = ArrayList<Pair<String, () -> Unit>>()
    private var passed = 0
    private var failed = 0

    fun test(name: String, block: () -> Unit) { tests += name to block }

    fun run(): Int {
        for ((name, block) in tests) {
            try {
                block()
                passed++
                println("PASS  $name")
            } catch (e: Throwable) {
                failed++
                println("FAIL  $name: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        println("\n$passed passed, $failed failed, ${tests.size} total")
        return if (failed == 0) 0 else 1
    }
}

object Assert {
    fun ok(value: Boolean, message: String = "expected true") {
        if (!value) throw AssertionError(message)
    }
    fun <T> eq(expected: T, actual: T, message: String = "values differ") {
        if (expected != actual) throw AssertionError("$message: expected <$expected>, got <$actual>")
    }
    fun contains(haystack: String, needle: String) {
        ok(haystack.contains(needle), "expected <$haystack> to contain <$needle>")
    }
    fun fails(block: () -> Unit) {
        try { block(); throw AssertionError("expected an exception") } catch (e: AssertionError) { throw e } catch (e: Exception) { /* expected */ }
    }
}

fun main(): Unit = kotlin.system.exitProcess(suite())

fun suite(): Int {
    val t = TestRunner()

    // ---------------- JSON codec ----------------
    t.test("JSON parser handles nested objects, arrays, escapes and numbers") {
        val v = Json.parse("""{"a":[1,-2.5,true,false,null,{"b":"x\n\u0041"}],"c":"q"}""") as JValue.JObj
        Assert.eq(6, v.get("a")?.asArray()?.size)
        Assert.eq("x\nA", v.get("a")?.asArray()?.get(5)?.get("b")?.asString())
        Assert.eq(true, v.get("a")?.asArray()?.get(2)?.asBoolean())
        Assert.eq("-2.5", (v.get("a")?.asArray()?.get(1) as JValue.JNum).raw)
    }
    t.test("JSON stringify round-trips and rejects malformed input") {
        val text = """{"type":"vless","server_port":443,"tls":{"enabled":true}}"""
        Assert.eq(text, Json.stringify(Json.parse(text)))
        Assert.fails { Json.parse("""{"a": }""") }
        Assert.fails { Json.parse("""{"a":1} trailing""") }
    }
    t.test("Base64 standard and URL-safe round-trip without padding") {
        val plain = "method:password-with_/+? chars"
        val bytes = plain.toByteArray(Charsets.UTF_8)
        Assert.eq(plain, String(Encoding.base64Decode(Encoding.base64Encode(bytes))!!, Charsets.UTF_8))
        Assert.eq(plain, String(Encoding.base64Decode(Encoding.base64Encode(bytes, urlSafe = true, padding = false))!!, Charsets.UTF_8))
    }

    // ---------------- Protocol detection ----------------
    t.test("protocol detection for every targeted share-link family") {
        val cases = mapOf(
            "vless://uuid@example.com:443?encryption=none&security=tls#N" to Protocol.VLESS,
            "vmess://eyJhZGQiOiJ4In0=#N" to Protocol.VMESS,
            "trojan://pw@example.com:443#N" to Protocol.TROJAN,
            "ss://YWVzLTI1Ni1nY206cGFzcw==@example.com:8388#N" to Protocol.SHADOWSOCKS,
            "ssr://c3NyLWV4YW1wbGU=" to Protocol.SHADOWSOCKS_R,
            "hysteria2://pw@example.com:443#N" to Protocol.HYSTERIA2,
            "tuic://uuid:pw@example.com:443#N" to Protocol.TUIC,
            "socks5://user:pw@example.com:1080#N" to Protocol.SOCKS5,
            "http://example.com:8080#N" to Protocol.HTTP,
            "naive+https://user:pw@example.com:443#N" to Protocol.NAIVE,
            "anytls://pw@example.com:443#N" to Protocol.ANYTLS,
            "vpn://BASE64#N" to Protocol.AMNEZIA_WG,
            "wireguard://key@example.com:51820#N" to Protocol.WIREGUARD
        )
        for ((uri, protocol) in cases) Assert.eq(protocol, ProtocolDetector.detect(uri).protocol, uri)
    }
    t.test("Hiddify install links become manual subscriptions without creating fake proxy nodes") {
        val target = "https://sub.example.com/path?token=a+b"
        val link = "hiddify://install-config/?url=${Encoding.percentEncode(target)}&name=Work%20profile"
        val parsedLink = HiddifyLinkParser.parse(link)
        Assert.eq(target, parsedLink?.url)
        Assert.eq("Work profile", parsedLink?.name)
        val result = ConfigParser.parse(link)
        Assert.eq(ConfigFormat.SUBSCRIPTION, result.format)
        Assert.ok(result.profiles.isEmpty())
        Assert.ok(result.issues.any { it.severity == Severity.INFO && it.message.contains("not fetched") })
        Assert.eq(null, HiddifyLinkParser.parse("hiddify://install-config/?url=javascript%3Aalert(1)"))
        val invalid = ConfigParser.parseSingle("hiddify://install-config/?url=javascript%3Aalert(1)")
        Assert.ok(invalid.profiles.isEmpty())
        Assert.ok(invalid.hasErrors)
    }
    t.test("detects sing-box JSON, V2Ray JSON, Clash YAML, .ovpn and wg.conf") {
        Assert.eq(ConfigFormat.SING_BOX_JSON, ProtocolDetector.detect("""{"outbounds":[{"type":"vless"}]}""").format)
        Assert.eq(ConfigFormat.V2RAY_JSON, ProtocolDetector.detect("""{"outbounds":[{"protocol":"vmess"}]}""").format)
        Assert.eq(ConfigFormat.CLASH_YAML, ProtocolDetector.detect("proxies:\n  - name: x\n").format)
        Assert.eq(ConfigFormat.OVPN, ProtocolDetector.detect("client\nremote vpn.example.com 1194 udp\n").format)
        Assert.eq(ConfigFormat.WIREGUARD_CONF, ProtocolDetector.detect("[Interface]\nPrivateKey=AA==\n").format)
        Assert.eq(Protocol.AMNEZIA_WG, ProtocolDetector.detect("[Interface]\nJc=4\nPrivateKey=AA==\n").protocol)
    }

    t.test("Clash/Stash-compatible YAML imports common nodes as separate profiles and keeps routing-loss explicit") {
        val yaml = """
            mixed-port: 7890
            proxies:
              - name: "VLESS WebSocket"
                type: vless
                server: edge.example.com
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                tls: true
                servername: front.example.com
                network: ws
                ws-opts:
                  path: /tunnel
                  headers:
                    Host: cdn.example.com
              - name: "Shadowsocks"
                type: ss
                server: ss.example.com
                port: 8388
                cipher: aes-256-gcm
                password: secret-pass
            proxy-groups:
              - name: AUTO
                type: select
                proxies: ["VLESS WebSocket", "Shadowsocks"]
            rules:
              - MATCH,AUTO
            proxy-providers:
              local:
                type: file
                path: ./nodes.yaml
        """.trimIndent()
        val result = ConfigParser.parse(yaml, source = "clash-file", group = "Imported")
        Assert.eq(2, result.profiles.size)
        val vless = result.profiles.first { it.name == "VLESS WebSocket" }
        Assert.eq(ConfigFormat.CLASH_PROXY_ENTRY, vless.format)
        Assert.eq(Protocol.VLESS, vless.protocol)
        Assert.eq("front.example.com", vless.tls.sni)
        Assert.eq(TransportKind.WEBSOCKET, vless.transport.kind)
        Assert.eq("/tunnel", vless.transport.path)
        Assert.eq("cdn.example.com", vless.transport.host)
        Assert.eq(EngineId.KOTLIN_PROXY, (EngineSelector.select(vless, setOf(EngineId.KOTLIN_PROXY)) as Selection.Success).engine)
        Assert.contains(SingBoxConfig.build(vless)!!, "\"path\":\"/tunnel\"")

        val shadowsocks = result.profiles.first { it.protocol == Protocol.SHADOWSOCKS }
        Assert.eq("secret-pass", shadowsocks.credentials.password)
        Assert.eq("aes-256-gcm", shadowsocks.fields["method"])
        Assert.ok(result.issues.any { it.field == "clash-routing" && it.severity == Severity.WARNING })
        Assert.ok(result.issues.any { it.field == "clash-providers" && it.severity == Severity.WARNING })
        val exported = vless.export()
        Assert.contains(exported, "proxies:")
        Assert.eq("VLESS WebSocket", ConfigParser.parse(exported).first?.name)
    }
    t.test("Clash YAML inline proxy maps and list scalars are parsed safely") {
        val yaml = """proxies: [{name: "Hysteria 2", type: hysteria2, server: hy.example.com, port: 443, password: "p,#w", alpn: [h3]}]"""
        val result = ConfigParser.parse(yaml)
        Assert.eq(1, result.profiles.size)
        val profile = result.first!!
        Assert.eq(Protocol.HYSTERIA2, profile.protocol)
        Assert.eq("p,#w", profile.credentials.password)
        Assert.eq(listOf("h3"), profile.tls.alpn)
        Assert.eq(TransportKind.QUIC, profile.transport.kind)
    }
    t.test("Clash YAML WireGuard entries convert to the bundled wg.conf engine") {
        val key = Encoding.base64Encode(ByteArray(32) { it.toByte() })
        val yaml = """
            proxies:
              - name: WireGuard node
                type: wireguard
                server: wg.example.com
                port: 51820
                ip: 10.0.0.2/32
                private-key: $key
                public-key: $key
                allowed-ips: [0.0.0.0/0]
                dns: [1.1.1.1, 8.8.8.8]
        """.trimIndent()
        val result = ConfigParser.parse(yaml)
        Assert.eq(1, result.profiles.size)
        val profile = result.first!!
        Assert.eq(Protocol.WIREGUARD, profile.protocol)
        Assert.eq(ConfigFormat.WIREGUARD_CONF, profile.format)
        Assert.contains(profile.raw, "AllowedIPs = 0.0.0.0/0")
        Assert.eq(EngineId.WIREGUARD_TUNNEL, (EngineSelector.select(profile, setOf(EngineId.WIREGUARD_TUNNEL)) as Selection.Success).engine)
    }
    t.test("Surge/Loon/Shadowrocket Proxy sections import VLESS WebSocket and Shadowsocks") {
        val ini = """
            [Proxy]
            "VLESS Node" = vless, edge.example.com, 443, username=11111111-2222-3333-4444-555555555555, tls=true, ws=true, ws-path=/tunnel, ws-headers="Host: cdn.example.com", sni=front.example.com
            "SS Node" = ss, ss.example.com, 8388, encrypt-method=aes-256-gcm, password="p,#w"
            [Proxy Group]
            Auto = select, "VLESS Node", "SS Node"
            [Rule]
            FINAL,Auto
        """.trimIndent()
        Assert.eq(ConfigFormat.PROXY_INI, ProtocolDetector.detect(ini).format)
        val result = ConfigParser.parse(ini, source = "surge-file", group = "iOS")
        Assert.eq(2, result.profiles.size)
        val vless = result.profiles.first { it.protocol == Protocol.VLESS }
        Assert.eq("VLESS Node", vless.name)
        Assert.eq(TransportKind.WEBSOCKET, vless.transport.kind)
        Assert.eq("/tunnel", vless.transport.path)
        Assert.eq("cdn.example.com", vless.transport.host)
        Assert.eq("front.example.com", vless.tls.sni)
        val ss = result.profiles.first { it.protocol == Protocol.SHADOWSOCKS }
        Assert.eq("p,#w", ss.credentials.password)
        Assert.eq("aes-256-gcm", ss.fields["method"])
        Assert.ok(result.issues.any { it.message.contains("groups") && it.severity == Severity.WARNING })
    }
    t.test("Shadowrocket SSR INI entries import faithfully but remain connection-disabled") {
        val ini = """
            [General]
            loglevel = notify
            [Proxy]
            "SSR Node" = ssr, ssr.example.com, 8443, encrypt-method=aes-256-cfb, password="s,#pw", protocol=auth_aes128_md5, protocol-param="user:token", obfs=tls1.2_ticket_auth, obfs-param=cdn.example.com
        """.trimIndent()
        val result = ConfigParser.parse(ini)
        Assert.eq(1, result.profiles.size)
        val profile = result.first!!
        Assert.eq(Protocol.SHADOWSOCKS_R, profile.protocol)
        Assert.eq("s,#pw", profile.credentials.password)
        Assert.eq("auth_aes128_md5", profile.fields["protocol"])
        Assert.eq("tls1.2_ticket_auth", profile.fields["obfs"])
        Assert.eq("cdn.example.com", profile.fields["obfsparam"])
        Assert.eq("user:token", profile.fields["protoparam"])
        Assert.ok(EngineSelector.select(profile, setOf(EngineId.KOTLIN_PROXY, EngineId.LIBBOX)) is Selection.Unsupported)
    }
    t.test("Quantumult X server_local entries and INI subscriptions are converted safely") {
        val ini = """
            [server_local]
            vless=qx.example.com:443, password=11111111-2222-3333-4444-555555555555, obfs=wss, obfs-host=front.example.com, obfs-uri=/x, tls-verification=false, tag=QX Node
            trojan=trojan.example.com:443, password=trojan-secret, tag=Trojan QX
        """.trimIndent()
        val parsed = SubscriptionParser.parse(ini)
        Assert.eq(ConfigFormat.SUBSCRIPTION, parsed.format)
        Assert.eq(2, parsed.profiles.size)
        val vless = parsed.profiles.first { it.protocol == Protocol.VLESS }
        Assert.eq("QX Node", vless.name)
        Assert.eq(TransportKind.WEBSOCKET, vless.transport.kind)
        Assert.eq("/x", vless.transport.path)
        Assert.eq("front.example.com", vless.tls.sni)
        Assert.eq(true, vless.tls.allowInsecure)
        Assert.eq("trojan-secret", parsed.profiles.first { it.protocol == Protocol.TROJAN }.credentials.password)
    }
    t.test("unsupported Clash proxy types are skipped with a warning") {
        val result = ConfigParser.parse("proxies:\n  - name: old node\n    type: ssr\n    server: old.example.com\n    port: 443\n")
        Assert.ok(result.profiles.isEmpty())
        Assert.ok(result.issues.any { it.message.contains("ssr") && it.severity == Severity.WARNING })
        Assert.ok(result.issues.any { it.severity == Severity.ERROR })
    }
    t.test("Clash Reality is gated to libbox and XHTTP is never misrouted as TCP") {
        val realityYaml = """
            proxies:
              - name: Reality node
                type: vless
                server: reality.example.com
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                tls: true
                network: tcp
                reality-opts:
                  public-key: PUBLICKEY
                  short-id: abcd
        """.trimIndent()
        val reality = ConfigParser.parse(realityYaml).first!!
        Assert.eq("PUBLICKEY", reality.tls.realityPublicKey)
        Assert.eq("reality", reality.fields["security"])
        Assert.ok(EngineSelector.select(reality, setOf(EngineId.KOTLIN_PROXY)) is Selection.Unsupported)
        Assert.eq(EngineId.LIBBOX, (EngineSelector.select(reality, setOf(EngineId.LIBBOX)) as Selection.Success).engine)

        val xhttpYaml = """
            proxies:
              - name: XHTTP node
                type: vless
                server: x.example.com
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                network: xhttp
        """.trimIndent()
        val xhttp = ConfigParser.parse(xhttpYaml).first!!
        Assert.eq(TransportKind.XHTTP, xhttp.transport.kind)
        Assert.ok(EngineSelector.select(xhttp, setOf(EngineId.KOTLIN_PROXY, EngineId.LIBBOX)) is Selection.Unsupported)
    }

    // ---------------- Config parsing ----------------
    t.test("VLESS URI parses UUID, TLS, REALITY fields and preserves unknown keys") {
        val uri = "vless://11111111-2222-3333-4444-555555555555@cdn.example.com:443" +
            "?encryption=none&security=reality&sni=www.microsoft.com&type=ws&path=%2Fws&host=cdn.example.com&pbk=ABC&sid=deadbeef&fp=chrome&flow=xtls-rprx-vision&custom=keep#Work"
        val p = ConfigParser.parseSingle(uri).first!!
        Assert.eq("Work", p.name)
        Assert.eq(Protocol.VLESS, p.protocol)
        Assert.eq("cdn.example.com", p.server)
        Assert.eq(443, p.serverPort)
        Assert.eq("11111111-2222-3333-4444-555555555555", p.credentials.uuid)
        Assert.eq(true, p.tls.enabled)
        Assert.eq("ABC", p.tls.realityPublicKey)
        Assert.eq("deadbeef", p.tls.realityShortId)
        Assert.eq(TransportKind.WEBSOCKET, p.transport.kind)
        Assert.eq("/ws", p.transport.path)
        Assert.eq("keep", p.fields["custom"])
        Assert.ok(!p.unsupportedFields.contains("pbk"), "REALITY fields are handled by libbox")
    }
    t.test("password-only Trojan, Hysteria2 and AnyTLS links retain credentials") {
        val trojan = ConfigParser.parseSingle("trojan://secret@trojan.example:443#T").first!!
        Assert.eq("secret", trojan.credentials.password)
        Assert.contains(SingBoxConfig.build(trojan)!!, "\"password\":\"secret\"")

        val hy2 = ConfigParser.parseSingle(
            "hysteria2://hy-secret@hy.example:443?obfs=salamander&obfs-password=obfs-secret&up_mbps=20&down_mbps=100&sni=hy.example#H"
        ).first!!
        Assert.eq("hy-secret", hy2.credentials.password)
        val hy2Json = SingBoxConfig.build(hy2)!!
        Assert.contains(hy2Json, "\"type\":\"hysteria2\"")
        Assert.contains(hy2Json, "\"password\":\"obfs-secret\"")
        Assert.contains(hy2Json, "\"up_mbps\":20")

        val anyTls = ConfigParser.parseSingle("anytls://any-secret@any.example:443#A").first!!
        Assert.eq("any-secret", anyTls.credentials.password)
        Assert.contains(SingBoxConfig.build(anyTls)!!, "\"password\":\"any-secret\"")
    }
    t.test("SOCKS4 conversion retains protocol version") {
        val profile = ConfigParser.parseSingle("socks4://user@proxy.example:1080#S").first!!
        Assert.contains(SingBoxConfig.build(profile)!!, "\"version\":\"4\"")
    }
    t.test("V2Ray JSON conversion handles VLESS Reality and Vision over TCP") {
        val text = """{"outbounds":[{"tag":"proxy","protocol":"vless","settings":{"vnext":[{"address":"v.example","port":443,"users":[{"id":"11111111-2222-3333-4444-555555555555","encryption":"none","flow":"xtls-rprx-vision"}]}]},"streamSettings":{"network":"tcp","security":"reality","realitySettings":{"serverName":"front.example","publicKey":"pk","shortId":"ab12","fingerprint":"chrome"}}},{"tag":"direct","protocol":"freedom"}]}"""
        val profile = ConfigParser.parseSingle(text).first!!
        Assert.eq(ConfigFormat.V2RAY_JSON, profile.format)
        val config = SingBoxConfig.build(profile) ?: error("Supported V2Ray JSON should convert")
        Assert.contains(config, "\"type\":\"vless\"")
        Assert.contains(config, "\"public_key\":\"pk\"")
        Assert.contains(config, "\"server_name\":\"front.example\"")
        Assert.contains(config, "\"flow\":\"xtls-rprx-vision\"")
        Assert.contains(config, "\"fingerprint\":\"chrome\"")
    }
    t.test("V2Ray JSON conversion retains WebSocket path and headers") {
        val text = """{"outbounds":[{"protocol":"vmess","settings":{"vnext":[{"address":"v.example","port":443,"users":[{"id":"11111111-2222-3333-4444-555555555555","security":"auto","alterId":0}]}]},"streamSettings":{"network":"ws","security":"tls","tlsSettings":{"serverName":"front.example","alpn":["h2","http/1.1"]},"wsSettings":{"path":"/tunnel","headers":{"Host":"cdn.example"},"maxEarlyData":1024,"earlyDataHeaderName":"Sec-WebSocket-Protocol"}}}]}"""
        val config = SingBoxConfig.build(ConfigParser.parseSingle(text).first!!) ?: error("Supported V2Ray JSON should convert")
        Assert.contains(config, "\"path\":\"/tunnel\"")
        Assert.contains(config, "\"Host\":\"cdn.example\"")
        Assert.contains(config, "\"max_early_data\":1024")
        Assert.contains(config, "\"early_data_header_name\":\"Sec-WebSocket-Protocol\"")
    }
    t.test("unsupported V2Ray mKCP and routing rules are rejected, not silently dropped") {
        val mkcp = """{"outbounds":[{"protocol":"vmess","settings":{"vnext":[{"address":"v.example","port":443,"users":[{"id":"11111111-2222-3333-4444-555555555555"}]}]},"streamSettings":{"network":"kcp"}}]}"""
        Assert.eq(null, SingBoxConfig.build(ConfigParser.parseSingle(mkcp).first!!))
        val routed = """{"outbounds":[{"protocol":"socks","settings":{"servers":[{"address":"p.example","port":1080}]}}],"routing":{"rules":[{"type":"field","outboundTag":"proxy"}]}}"""
        val routedProfile = ConfigParser.parseSingle(routed).first!!
        Assert.eq(null, SingBoxConfig.build(routedProfile))
        Assert.ok(EngineSelector.select(routedProfile, setOf(EngineId.LIBBOX)) is Selection.Unsupported)
    }

    t.test("VMess base64 JSON parses and reports a missing UUID") {
        val json = """{"v":"2","ps":"VM","add":"vm.example.com","port":"443","id":"not-a-uuid","net":"ws","path":"/p","tls":"tls"}"""
        val uri = "vmess://" + Encoding.base64Encode(json.toByteArray()) + "#VM"
        val p = ConfigParser.parseSingle(uri).first!!
        Assert.eq(Protocol.VMESS, p.protocol)
        Assert.eq("vm.example.com", p.server)
        Assert.eq(TransportKind.WEBSOCKET, p.transport.kind)
        Assert.ok(Validator.validate(p).any { it.field == "uuid" && it.severity == Severity.ERROR })
    }
    t.test("Shadowsocks SIP002, legacy and 2022 forms") {
        val sip = "ss://" + Encoding.base64Encode("aes-256-gcm:hunter2".toByteArray(), urlSafe = true, padding = false) +
            "@ss.example.com:8388/?plugin=obfs-local%3Bobfs%3Dhttp#SS"
        val p = ConfigParser.parseSingle(sip).first!!
        Assert.eq("hunter2", p.credentials.password)
        Assert.eq("aes-256-gcm", p.fields["method"])
        Assert.eq("ss.example.com", p.server)
        Assert.ok(p.unsupportedFields.any { it.startsWith("plugin") })
        val legacy = "ss://" + Encoding.base64Encode("aes-128-gcm:pass@old.example.com:9000".toByteArray()) + "#old"
        val lp = ConfigParser.parseSingle(legacy).first!!
        Assert.eq("old.example.com", lp.server)
        Assert.eq(9000, lp.serverPort)
        val ss2022 = "ss://" + Encoding.base64Encode("2022-blake3-aes-128-gcm:pass".toByteArray(), urlSafe = true, padding = false) + "@h:443#s"
        Assert.eq(Protocol.SHADOWSOCKS_2022, ConfigParser.parseSingle(ss2022).first!!.protocol)
    }
    t.test("ShadowsocksR links import as config-only and never select a false engine") {
        val password = Encoding.base64Encode("secret:pw".toByteArray(), urlSafe = true, padding = false)
        val obfsParam = Encoding.base64Encode("cdn.example.com".toByteArray(), urlSafe = true, padding = false)
        val protocolParam = Encoding.base64Encode("user:token".toByteArray(), urlSafe = true, padding = false)
        val remarks = Encoding.base64Encode("Shadowrocket SSR".toByteArray(), urlSafe = true, padding = false)
        val payload = "ssr.example.com:443:auth_aes128_md5:aes-256-cfb:tls1.2_ticket_auth:$password" +
            "/?obfsparam=$obfsParam&protoparam=$protocolParam&remarks=$remarks"
        val link = "ssr://${Encoding.base64Encode(payload.toByteArray(), urlSafe = true, padding = false)}"
        val profile = ConfigParser.parseSingle(link).first!!
        Assert.eq(Protocol.SHADOWSOCKS_R, profile.protocol)
        Assert.eq("Shadowrocket SSR", profile.name)
        Assert.eq("ssr.example.com", profile.server)
        Assert.eq(443, profile.serverPort)
        Assert.eq("secret:pw", profile.credentials.password)
        Assert.eq("aes-256-cfb", profile.fields["method"])
        Assert.eq("tls1.2_ticket_auth", profile.fields["obfs"])
        Assert.eq("cdn.example.com", profile.fields["obfsparam"])
        Assert.eq("user:token", profile.fields["protoparam"])
        Assert.eq(link, profile.export())
        Assert.ok(EngineSelector.select(profile, setOf(EngineId.KOTLIN_PROXY, EngineId.LIBBOX)) is Selection.Unsupported)
        val subscription = SubscriptionParser.parse(link)
        Assert.eq(1, subscription.profiles.size)
        Assert.eq(Protocol.SHADOWSOCKS_R, subscription.first!!.protocol)
    }
    t.test("unsupported Shadowsocks plugin is preserved but connection is refused") {
        val link = "ss://" + Encoding.base64Encode("aes-256-gcm:secret".toByteArray(), urlSafe = true, padding = false) +
            "@ss.example.com:8388/?plugin=obfs-local%3Bobfs%3Dhttp#SS"
        val profile = ConfigParser.parseSingle(link).first!!
        Assert.ok(profile.unsupportedFields.contains("plugin"))
        Assert.ok(EngineSelector.select(profile, setOf(EngineId.KOTLIN_PROXY, EngineId.LIBBOX)) is Selection.Unsupported)
        Assert.contains(profile.export(), "plugin=")
    }
    t.test("Hysteria URI password, bandwidth, obfs and port hopping map to sing-box") {
        val profile = ConfigParser.parseSingle(
            "hysteria://auth-secret@hy.example:443?upmbps=12&downmbps=80&obfs=salamander&ports=2000-3000#H"
        ).first!!
        val config = SingBoxConfig.build(profile)!!
        Assert.contains(config, "\"auth_str\":\"auth-secret\"")
        Assert.contains(config, "\"up_mbps\":12")
        Assert.contains(config, "\"down_mbps\":80")
        Assert.contains(config, "\"server_ports\":[\"2000-3000\"]")
        Assert.contains(config, "\"obfs\":\"salamander\"")
    }

    t.test("OpenVPN profile keeps remote, proto and inline CA without logging secrets") {
        val ovpn = "client\ndev tun\nproto udp\nremote ovpn.example.com 1194\ncipher AES-256-GCM\n<ca>\n-----BEGIN CERTIFICATE-----\nSECRET\n-----END CERTIFICATE-----\n</ca>\n"
        val p = ConfigParser.parseSingle(ovpn).first!!
        Assert.eq(Protocol.OPENVPN, p.protocol)
        Assert.eq("ovpn.example.com", p.server)
        Assert.eq(1194, p.serverPort)
        Assert.eq("AES-256-GCM", p.fields["cipher"])
        Assert.ok(p.credentials.extras.containsKey("ca"))
        Assert.ok(!Redaction.redact(ovpn).contains("SECRET"))
        val withLibbox = EngineSelector.select(p, setOf(EngineId.LIBBOX))
        Assert.ok(withLibbox is Selection.Success, "supported inline .ovpn profile should select libbox when the caller reports it available")
        Assert.eq(EngineId.LIBBOX, (withLibbox as Selection.Success).engine)
        Assert.ok(EngineSelector.select(p, setOf(EngineId.KOTLIN_PROXY)) is Selection.Unsupported)
    }
    t.test("OpenVPN supports multiple remotes and inline tls-auth, rejects external file references") {
        val ovpn = "client\nproto udp\nremote one.example 1194 udp\nremote two.example 443 tcp-client\nremote-random\nkey-direction 1\n<tls-auth>\nINLINE-TA-KEY\n</tls-auth>\n"
        val profile = ConfigParser.parseSingle(ovpn).first!!
        val config = SingBoxConfig.build(profile) ?: error("supported inline OpenVPN config should convert")
        Assert.contains(config, "\"servers\":[{\"server\":\"one.example\"")
        Assert.contains(config, "\"server\":\"two.example\"")
        Assert.contains(config, "\"type\":\"tls_auth\"")
        Assert.contains(config, "\"direction\":\"client\"")

        val external = "client\nremote vpn.example 1194\nauth-user-pass credentials.txt\n<ca>\nCA\n</ca>\n"
        val externalProfile = ConfigParser.parseSingle(external).first!!
        Assert.eq(null, SingBoxConfig.build(externalProfile))
        Assert.ok(EngineSelector.select(externalProfile, setOf(EngineId.LIBBOX)) is Selection.Unsupported)
    }

    t.test("WireGuard config parses keys and Amnezia obfuscation parameters") {
        val key = Encoding.base64Encode(ByteArray(32) { it.toByte() })
        val conf = "[Interface]\nPrivateKey = $key\nAddress = 10.0.0.2/32\nJc = 4\nJmin = 10\n[Peer]\nPublicKey = $key\nEndpoint = wg.example.com:51820\n"
        val p = ConfigParser.parseSingle(conf).first!!
        Assert.eq(Protocol.AMNEZIA_WG, p.protocol)
        Assert.eq("wg.example.com", p.server)
        Assert.eq(key, p.credentials.privateKey)
        Assert.ok(p.unsupportedFields.contains("Interface.Jc"))
        Assert.ok(Validator.validate(p).none { it.field == "private_key" })
    }
    t.test("complete WireGuard share URI converts to a config and selects the bundled tunnel") {
        val privateKey = Encoding.base64Encode(ByteArray(32) { it.toByte() })
        val publicKey = Encoding.base64Encode(ByteArray(32) { (it + 32).toByte() })
        val link = "wireguard://${Encoding.percentEncode(privateKey)}@wg.example:51820" +
            "?PublicKey=${Encoding.percentEncode(publicKey)}&Address=10.0.0.2%2F32" +
            "&AllowedIPs=0.0.0.0%2F0%2C%3A%3A%2F0&DNS=1.1.1.1%2C8.8.8.8" +
            "&MTU=1380&PersistentKeepalive=25#WG"
        val profile = ConfigParser.parseSingle(link).first!!
        Assert.eq(Protocol.WIREGUARD, profile.protocol)
        Assert.eq(privateKey, profile.credentials.privateKey)
        Assert.eq(publicKey, profile.credentials.publicKey)
        val generated = WireGuardShareUri.toConfigText(profile)!!
        Assert.contains(generated, "Address = 10.0.0.2/32")
        Assert.contains(generated, "AllowedIPs = 0.0.0.0/0, ::/0")
        Assert.contains(generated, "Endpoint = wg.example:51820")
        Assert.contains(generated, "PersistentKeepalive = 25")
        Assert.eq(link, profile.export())
        val selection = EngineSelector.select(profile, setOf(EngineId.WIREGUARD_TUNNEL))
        Assert.ok(selection is Selection.Success)
        Assert.eq(EngineId.WIREGUARD_TUNNEL, (selection as Selection.Success).engine)
    }
    t.test("incomplete or unknown WireGuard URI options are refused") {
        val privateKey = Encoding.base64Encode(ByteArray(32) { it.toByte() })
        val publicKey = Encoding.base64Encode(ByteArray(32) { (it + 32).toByte() })
        val missingRoute = "wireguard://wg.example:51820?privateKey=${Encoding.percentEncode(privateKey)}&publicKey=${Encoding.percentEncode(publicKey)}&address=10.0.0.2%2F32"
        val incomplete = ConfigParser.parseSingle(missingRoute).first!!
        Assert.ok(EngineSelector.select(incomplete, setOf(EngineId.WIREGUARD_TUNNEL)) is Selection.Unsupported)
        Assert.ok(Validator.validate(incomplete).any { it.field == "wireguard" })
        val unknown = ConfigParser.parseSingle(missingRoute + "&reserved=1,2,3").first!!
        Assert.ok(unknown.unsupportedFields.contains("reserved"))
        Assert.ok(EngineSelector.select(unknown, setOf(EngineId.WIREGUARD_TUNNEL)) is Selection.Unsupported)
    }
    t.test("export preserves every query field (no silent discard)") {
        val uri = "vless://11111111-2222-3333-4444-555555555555@h.example:443?encryption=none&type=ws&path=%2Fa&custom=keep&pbk=XYZ#N"
        val p = ConfigParser.parseSingle(uri).first!!
        val exported = p.export()
        Assert.contains(exported, "custom=keep")
        Assert.contains(exported, "pbk=XYZ")
        Assert.contains(exported, "encryption=none")
        val reparsed = ConfigParser.parseSingle(exported).first!!
        Assert.eq("keep", reparsed.fields["custom"])
        Assert.eq("XYZ", reparsed.tls.realityPublicKey)
    }
    t.test("validator rejects invalid ports, hosts and insecure configurations") {
        val bad = ConfigParser.parseSingle("socks5://u:p@bad_host:0#x").first!!
        Assert.ok(!Validator.isConnectable(bad))
        Assert.ok(Validator.validate(bad).any { it.field == "port" })
        val ok = ConfigParser.parseSingle("socks5://u:p@1.2.3.4:1080#x").first!!
        Assert.ok(Validator.isConnectable(ok))
    }

    // ---------------- Subscriptions ----------------
    t.test("subscription base64 decode, splitting and diffing") {
        val body = listOf(
            "vless://11111111-2222-3333-4444-555555555555@a.example:443?encryption=none#A",
            "trojan://pw@b.example:443#B",
            "ss://" + Encoding.base64Encode("aes-128-gcm:pass".toByteArray(), urlSafe = true, padding = false) + "@c.example:8388#C"
        ).joinToString("\n")
        val encoded = Encoding.base64Encode(body.toByteArray())
        val result = SubscriptionParser.parse(encoded)
        Assert.eq(3, result.profiles.size)
        Assert.eq(ConfigFormat.SUBSCRIPTION, result.format)
        val diff = SubscriptionParser.diff(result.profiles.take(2), result.profiles.drop(1) + result.profiles.take(1))
        Assert.eq(1, diff.added.size)
        Assert.eq(0, diff.removed.size)
        val diff2 = SubscriptionParser.diff(result.profiles, result.profiles.take(2))
        Assert.eq(0, diff2.added.size)
        Assert.eq(1, diff2.removed.size)
    }
    t.test("subscription with a JSON document is imported as one profile") {
        val json = """{"outbounds":[{"type":"vless","server":"x","server_port":443,"uuid":"11111111-2222-3333-4444-555555555555"}]}"""
        val result = SubscriptionParser.parse(json)
        Assert.eq(1, result.profiles.size)
        Assert.eq(Protocol.SING_BOX_JSON, result.profiles[0].protocol)
    }
    t.test("Clash YAML subscription is imported as individual proxy profiles") {
        val yaml = """
            proxies:
              - name: Subscription node
                type: trojan
                server: node.example.com
                port: 443
                password: sub-secret
        """.trimIndent()
        val result = SubscriptionParser.parse(yaml)
        Assert.eq(ConfigFormat.SUBSCRIPTION, result.format)
        Assert.eq(1, result.profiles.size)
        Assert.eq(Protocol.TROJAN, result.profiles.single().protocol)
        Assert.eq("sub-secret", result.profiles.single().credentials.password)
    }

    // ---------------- Engine selection ----------------
    t.test("engine selection prefers the bundled engine for supported protocols") {
        val p = ConfigParser.parseSingle("socks5://u:p@1.2.3.4:1080#x").first!!
        val s = EngineSelector.select(p, setOf(EngineId.KOTLIN_PROXY, EngineId.LIBBOX)) as Selection.Success
        Assert.eq(EngineId.KOTLIN_PROXY, s.engine)
    }
    t.test("engine selection uses libbox for protocols only it supports") {
        val p = ConfigParser.parseSingle("vmess://eyJhZGQiOiJ4In0=#x").first!!
        val withLibbox = EngineSelector.select(p, setOf(EngineId.KOTLIN_PROXY, EngineId.LIBBOX))
        Assert.ok(withLibbox is Selection.Success)
        Assert.eq(EngineId.LIBBOX, (withLibbox as Selection.Success).engine)
        val without = EngineSelector.select(p, setOf(EngineId.KOTLIN_PROXY))
        Assert.ok(without is Selection.Unsupported)
    }
    t.test("explicit engine pin is honoured and missing engines are reported") {
        val p = ConfigParser.parseSingle("socks5://u:p@1.2.3.4:1080#x").first!!.copy(engineHint = EngineId.LIBBOX)
        Assert.ok(EngineSelector.select(p, setOf(EngineId.KOTLIN_PROXY)) is Selection.Unsupported)
        Assert.eq(EngineId.LIBBOX, (EngineSelector.select(p, setOf(EngineId.KOTLIN_PROXY, EngineId.LIBBOX)) as Selection.Success).engine)
    }
    t.test("unsupported transports produce a warning instead of a false success") {
        val p = ConfigParser.parseSingle("vless://11111111-2222-3333-4444-555555555555@h:443?encryption=none&security=reality&pbk=KEY#x").first!!
        val warnings = Validator.validate(p)
        Assert.ok(warnings.any { it.field == "pbk" && it.severity == Severity.WARNING })
        Assert.ok(warnings.any { it.field == "transport" || it.message.contains("REALITY") })
    }

    // ---------------- Split tunneling / DNS routing ----------------
    t.test("include-only and exclude split-tunneling plans") {
        val include = RoutePlanner.plan(
            RoutingPolicy(mode = RoutingMode.INCLUDE_ONLY, packages = setOf("com.example.app")),
            DnsSettings(), NetworkSettings()
        )
        Assert.eq(setOf("com.example.app"), include.allowedApplications)
        Assert.ok(include.disallowedApplications.isEmpty())
        val exclude = RoutePlanner.plan(
            RoutingPolicy(mode = RoutingMode.EXCLUDE, packages = setOf("com.example.skip")),
            DnsSettings(), NetworkSettings()
        )
        Assert.eq(setOf("com.example.skip"), exclude.disallowedApplications)
        Assert.ok(exclude.allowedApplications.isEmpty())
    }
    t.test("IPv4/IPv6 routes, LAN bypass and DNS server plan") {
        val plan = RoutePlanner.plan(RoutingPolicy(), DnsSettings(mode = DnsMode.DOH), NetworkSettings(ipv6Enabled = true))
        Assert.ok(plan.routes.contains("0.0.0.0/0"))
        Assert.ok(plan.routes.contains("::/0"))
        Assert.ok(plan.excludedRoutes.contains("192.168.0.0/16"))
        Assert.ok(plan.excludedRoutes.contains("fc00::/7"))
        Assert.eq(2, plan.addresses.size)
        Assert.eq(2, plan.dnsServers.size)
        Assert.eq(1500, plan.mtu)
    }
    t.test("CIDR validation and per-app toggle") {
        Assert.ok(RoutePlanner.validateCidr("10.0.0.0/8"))
        Assert.ok(RoutePlanner.validateCidr("fd00::/8"))
        Assert.ok(!RoutePlanner.validateCidr("999.1.1.1/8"))
        Assert.ok(!RoutePlanner.validateCidr("10.0.0.0/33"))
        val p = RoutePlanner.toggleApp(RoutingPolicy(mode = RoutingMode.INCLUDE_ONLY), "a.b.c", true)
        Assert.ok(p.packages.contains("a.b.c"))
        Assert.ok(!RoutePlanner.toggleApp(p, "a.b.c", false).packages.contains("a.b.c"))
    }

    // ---------------- Connection lifecycle ----------------
    t.test("connection lifecycle: connect -> handshake -> connected -> disconnect") {
        val sm = ConnectionStateMachine()
        Assert.eq(ConnectionAction.REQUEST_PERMISSION, sm.on(ConnectionEvent.CONNECT_REQUESTED).action)
        Assert.eq(ConnectionAction.BUILD_TUN, sm.on(ConnectionEvent.PERMISSION_GRANTED).action)
        Assert.eq(ConnectionAction.START_ENGINE, sm.on(ConnectionEvent.TUN_ESTABLISHED).action)
        Assert.eq(ConnectionState.HANDSHAKING, sm.state)
        Assert.eq(ConnectionAction.NOTIFY_CONNECTED, sm.on(ConnectionEvent.ENGINE_READY).action)
        Assert.eq(ConnectionState.CONNECTED, sm.state)
        Assert.eq(ConnectionAction.STOP_ENGINE, sm.on(ConnectionEvent.DISCONNECT_REQUESTED).action)
        sm.on(ConnectionEvent.DISCONNECT_COMPLETE)
        Assert.eq(ConnectionState.DISCONNECTED, sm.state)
    }
    t.test("permission denial and handshake timeout are honest failures") {
        val sm = ConnectionStateMachine()
        sm.on(ConnectionEvent.CONNECT_REQUESTED)
        Assert.eq(ConnectionState.FAILED, sm.on(ConnectionEvent.PERMISSION_DENIED).state)
        val sm2 = ConnectionStateMachine(autoReconnect = false)
        sm2.on(ConnectionEvent.CONNECT_REQUESTED); sm2.on(ConnectionEvent.PERMISSION_GRANTED)
        sm2.on(ConnectionEvent.TUN_ESTABLISHED)
        Assert.eq(ConnectionState.FAILED, sm2.on(ConnectionEvent.HANDSHAKE_TIMEOUT).state)
    }
    t.test("automatic reconnection uses exponential backoff and recovers") {
        val sm = ConnectionStateMachine(maxAutoRetries = 3, baseRetryMs = 1000)
        sm.on(ConnectionEvent.CONNECT_REQUESTED); sm.on(ConnectionEvent.PERMISSION_GRANTED)
        sm.on(ConnectionEvent.TUN_ESTABLISHED); sm.on(ConnectionEvent.ENGINE_READY)
        val first = sm.on(ConnectionEvent.NETWORK_LOST)
        Assert.eq(ConnectionState.RECONNECTING, first.state)
        Assert.eq(1000L, first.retryDelayMs)
        Assert.eq(ConnectionAction.RESTART_ENGINE, sm.on(ConnectionEvent.NETWORK_AVAILABLE).action)
        sm.on(ConnectionEvent.TUN_ESTABLISHED)
        sm.on(ConnectionEvent.ENGINE_READY)
        Assert.eq(ConnectionState.CONNECTED, sm.state)
        Assert.eq(0, sm.retries)
    }
    t.test("engine crash recovery exhausts retries and reports failure") {
        val sm = ConnectionStateMachine(maxAutoRetries = 2)
        sm.on(ConnectionEvent.CONNECT_REQUESTED); sm.on(ConnectionEvent.PERMISSION_GRANTED)
        sm.on(ConnectionEvent.TUN_ESTABLISHED)
        Assert.eq(ConnectionState.RECONNECTING, sm.on(ConnectionEvent.ENGINE_FAILED).state)
        sm.on(ConnectionEvent.NETWORK_AVAILABLE); sm.on(ConnectionEvent.TUN_ESTABLISHED)
        Assert.eq(ConnectionState.RECONNECTING, sm.on(ConnectionEvent.ENGINE_FAILED).state)
        sm.on(ConnectionEvent.NETWORK_AVAILABLE); sm.on(ConnectionEvent.TUN_ESTABLISHED)
        Assert.eq(ConnectionState.FAILED, sm.on(ConnectionEvent.ENGINE_FAILED).state)
    }

    // ---------------- Packets / DNS ----------------
    t.test("IPv4 header checksum is valid and TCP segment parses") {
        val src = IpPacket.parseIpv4Address("10.0.0.1")!!
        val dst = IpPacket.parseIpv4Address("8.8.8.8")!!
        val packet = IpPacket.buildIpv4Tcp(src, dst, 12345, 443, 1000, 0, IpPacket.SYN, ByteArray(0))
        val header = IpPacket.parseIpv4(packet)!!
        Assert.eq(6, header.protocol)
        Assert.eq("10.0.0.1", IpPacket.ipv4Text(header.source))
        Assert.eq(packet.size, header.totalLength)
        Assert.eq(0, IpPacket.checksum(packet, 0, 20))
        val tcp = IpPacket.parseTcp(packet, header.payloadOffset, header.payloadLength)!!
        Assert.eq(12345, tcp.sourcePort)
        Assert.eq(443, tcp.destinationPort)
        Assert.eq(1000L, tcp.seq)
        Assert.eq(IpPacket.SYN, tcp.flags)
        Assert.eq(0, IpPacket.checksum(packet, header.payloadOffset, header.payloadLength, IpPacket.pseudoHeaderV4(src, dst, 6, header.payloadLength)))
    }
    t.test("IPv6 TCP/UDP packets build with valid transport checksums") {
        val src = IpPacket.parseIpv6Address("fd00::1")!!
        val dst = IpPacket.parseIpv6Address("fd00::2")!!
        Assert.eq(16, src.size)
        val packet = IpPacket.buildIpv6Tcp(src, dst, 1000, 80, 1, 2, IpPacket.ACK or IpPacket.PSH, "hi".toByteArray())
        Assert.eq(6, (packet[0].toInt() ushr 4))
        Assert.eq(6, packet[6].toInt() and 0xff)
        val tcpLength = packet.size - 40
        Assert.eq(0, IpPacket.checksum(packet, 40, tcpLength, IpPacket.pseudoHeaderV6(src, dst, 6, tcpLength)))
        val udp = IpPacket.buildIpv6Udp(src, dst, 53000, 53, ByteArray(4))
        Assert.eq(17, udp[6].toInt() and 0xff)
    }
    t.test("UDP datagram parse and DNS response construction") {
        val src = IpPacket.parseIpv4Address("10.126.126.1")!!
        val dst = IpPacket.parseIpv4Address("10.126.126.2")!!
        val query = byteArrayOf(0x12, 0x34, 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0, 3, 'w'.code.toByte(), 'w'.code.toByte(), 'w'.code.toByte(), 7, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte(), 'p'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(), 3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(), 0, 0, 1, 0, 1)
        val parsed = DnsMessage.parseQuery(query)!!
        Assert.eq("www.example.com", parsed.name)
        Assert.eq(1, parsed.qtype)
        val response = DnsMessage.buildResponse(parsed, listOf("1.2.3.4"))
        Assert.eq(0x12, IpPacket.u16(response, 0) ushr 8)
        Assert.eq(1, IpPacket.u16(response, 6))
        Assert.eq(4, IpPacket.u16(response, response.size - 6))
        val packet = IpPacket.buildIpv4Udp(src, dst, 53, 53000, response)
        val udp = IpPacket.parseUdp(packet, 20, packet.size - 20)!!
        Assert.eq(53, udp.sourcePort)
        Assert.eq(response.size, udp.payloadLength)
    }

    // ---------------- Security ----------------
    t.test("redaction removes UUIDs, private keys, passwords and link credentials") {
        val secret = "vless://11111111-2222-3333-4444-555555555555@h:443?pbk=ABCDEF&password=hunter2#x"
        val r = Redaction.redact(secret)
        Assert.ok(!r.contains("11111111-2222-3333-4444-555555555555"), r)
        Assert.ok(!r.contains("hunter2"), r)
        val keyBlock = "-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----"
        Assert.contains(Redaction.redact(keyBlock), "REDACTED_PRIVATE_KEY")
        Assert.eq(12, Redaction.fingerprint(ConfigParser.parseSingle(secret).first!!).length)
    }
    t.test("fingerprint is stable and different for different configs") {
        val a = ConfigParser.parseSingle("socks5://u:p@1.2.3.4:1080#a").first!!
        val b = ConfigParser.parseSingle("socks5://u:p@1.2.3.4:1080#b").first!!
        Assert.eq(Redaction.fingerprint(a), Redaction.fingerprint(ConfigParser.parseSingle(a.raw).first!!))
        Assert.ok(Redaction.fingerprint(a) != Redaction.fingerprint(b))
    }

    // ---------------- libbox config generation ----------------
    t.test("sing-box config generation for VLESS/WS with TLS and split rules") {
        val p = ConfigParser.parseSingle(
            "vless://11111111-2222-3333-4444-555555555555@h.example:443?encryption=none&security=tls&sni=s.example&type=ws&path=%2Fws#N"
        ).first!!
        val config = SingBoxConfig.build(p, SingBoxConfig.Options(includePackages = setOf("com.example.app")))!!
        val json = Json.parse(config)
        Assert.contains(config, "\"type\":\"tun\"")
        Assert.contains(config, "\"type\":\"vless\"")
        Assert.contains(config, "\"server_name\":\"s.example\"")
        Assert.contains(config, "\"package_name\"")
        Assert.eq("vless", json.get("outbounds")?.asArray()?.first()?.string("type"))
        Assert.eq(2, json.get("outbounds")?.asArray()?.size)
    }
    t.test("OpenVPN .ovpn converts to a sing-box client endpoint with inline certificates") {
        val ovpn = "client\nproto udp\nremote ovpn.example.com 1194\ncipher AES-256-GCM\n<ca>\n-----BEGIN CERTIFICATE-----\nCA-DATA\n-----END CERTIFICATE-----\n</ca>\n<cert>\nCLIENT-CERT\n</cert>\n<key>\nCLIENT-KEY\n</key>\n"
        val profile = ConfigParser.parseSingle(ovpn).first!!
        val config = SingBoxConfig.build(profile) ?: error("OpenVPN profile should convert")
        Assert.contains(config, "\"type\":\"openvpn-client\"")
        Assert.contains(config, "\"endpoints\":[{\"type\":\"openvpn-client\"")
        Assert.contains(config, "\"server\":\"ovpn.example.com\"")
        Assert.contains(config, "CA-DATA")
        Assert.contains(config, "CLIENT-CERT")
        Assert.contains(config, "CLIENT-KEY")
        Assert.eq(EngineId.LIBBOX, (EngineSelector.select(profile, setOf(EngineId.LIBBOX)) as Selection.Success).engine)
    }
    t.test("sing-box endpoint-only JSON is detected as a sing-box document") {
        val text = """{"endpoints":[{"type":"openvpn-client","tag":"vpn"}],"route":{"final":"vpn"}}"""
        Assert.eq(ConfigFormat.SING_BOX_JSON, ProtocolDetector.detect(text).format)
        val profile = ConfigParser.parseSingle(text).first!!
        Assert.eq(Protocol.SING_BOX_JSON, profile.protocol)
        val merged = SingBoxConfig.build(profile)!!
        Assert.contains(merged, "\"type\":\"tun\"")
        Assert.contains(merged, "\"type\":\"openvpn-client\"")
    }

    t.test("raw sing-box documents are merged, not rewritten") {
        val raw = """{"log":{"level":"debug"},"outbounds":[{"type":"direct","tag":"custom"}]}"""
        val p = ConfigParser.parseSingle(raw).first!!
        val config = SingBoxConfig.build(p)!!
        val json = Json.parse(config)
        Assert.eq("debug", json.get("log")?.string("level"))
        Assert.eq("custom", json.get("outbounds")?.asArray()?.first()?.string("tag"))
        Assert.eq("tun", json.get("inbounds")?.asArray()?.first()?.string("type"))
    }
    t.test("unsupported protocols return null config instead of fake JSON") {
        val p = ConfigParser.parseSingle("tor://bridge@example.com:443#x").first!!
        Assert.eq(null, SingBoxConfig.build(p))
        Assert.ok(EngineSelector.select(p, setOf(EngineId.KOTLIN_PROXY, EngineId.LIBBOX)) is Selection.Unsupported)
    }

    // ---------------- Persistence / settings ----------------
    t.test("profile serialization round-trips credentials, TLS, transport and unknown fields") {
        val p = ConfigParser.parseSingle(
            "vless://11111111-2222-3333-4444-555555555555@h.example:443?encryption=none&security=reality&type=ws&path=%2Fa&pbk=KEY&custom=keep#N"
        ).first!!.copy(tags = setOf("work"), engineHint = EngineId.LIBBOX)
        val restored = ProfileSerializer.fromJson(ProfileSerializer.toJson(p))!!
        Assert.eq(p.id, restored.id)
        Assert.eq(p.credentials.uuid, restored.credentials.uuid)
        Assert.eq(p.tls.realityPublicKey, restored.tls.realityPublicKey)
        Assert.eq(p.transport.path, restored.transport.path)
        Assert.eq("keep", restored.fields["custom"])
        Assert.eq(EngineId.LIBBOX, restored.engineHint)
        Assert.eq(p.raw, restored.raw)
        Assert.eq(Protocol.VLESS, restored.protocol)
        Assert.eq(1, ProfileSerializer.fromJsonList(ProfileSerializer.toJsonList(listOf(p))).size)
    }
    t.test("settings serialization preserves routing, DNS and network options") {
        val text = SettingsSerializer.toJson(
            RoutingPolicy(mode = RoutingMode.INCLUDE_ONLY, packages = setOf("com.x"), domainRules = listOf("domain:example.com")),
            DnsSettings(mode = DnsMode.DOT, dotHost = "dns.example"),
            NetworkSettings(mtu = 1400, ipv6Enabled = true, killSwitch = true)
        )
        val (r, d, n) = SettingsSerializer.fromJson(text)
        Assert.eq(RoutingMode.INCLUDE_ONLY, r.mode)
        Assert.eq(setOf("com.x"), r.packages)
        Assert.eq("domain:example.com", r.domainRules.first())
        Assert.eq(DnsMode.DOT, d.mode)
        Assert.eq("dns.example", d.dotHost)
        Assert.eq(1400, n.mtu)
        Assert.eq(true, n.ipv6Enabled)
        Assert.eq(true, n.killSwitch)
    }

    t.test("LAN bypass produces routes that exclude private ranges") {
        val routes = RoutePlanner.routesExcluding(listOf("10.0.0.0/8", "192.168.0.0/16", "127.0.0.0/8"))
        Assert.ok(routes.isNotEmpty())
        Assert.ok(routes.none { it == "0.0.0.0/0" })
        for (cidr in routes) {
            Assert.ok(RoutePlanner.validateCidr(cidr), cidr)
            val base = cidr.substringBefore('/')
            Assert.ok(!base.startsWith("10.") && !base.startsWith("192.168.") && !base.startsWith("127."), cidr)
        }
        val all = RoutePlanner.routesExcluding(emptyList())
        Assert.eq(listOf("0.0.0.0/0"), all)
    }

    // ---------------- Honest engine selection for advanced features ----------------
    t.test("REALITY and XTLS Vision are never routed to the bundled engine") {
        val reality = ConfigParser.parseSingle(
            "vless://11111111-2222-3333-4444-555555555555@cdn.example.com:443?encryption=none&security=reality&pbk=KEY&sid=abcd&type=tcp#R"
        ).first!!
        val onlyBundled = EngineSelector.select(reality, setOf(EngineId.KOTLIN_PROXY))
        Assert.ok(onlyBundled is Selection.Unsupported, "REALITY must not select the bundled engine")
        val withLibbox = EngineSelector.select(reality, setOf(EngineId.KOTLIN_PROXY, EngineId.LIBBOX))
        Assert.eq(EngineId.LIBBOX, (withLibbox as Selection.Success).engine)
        val vision = ConfigParser.parseSingle(
            "vless://11111111-2222-3333-4444-555555555555@cdn.example.com:443?encryption=none&security=tls&flow=xtls-rprx-vision#V"
        ).first!!
        Assert.ok(EngineSelector.select(vision, setOf(EngineId.KOTLIN_PROXY)) is Selection.Unsupported)
    }
    t.test("endpoint-only protocols require a raw sing-box JSON document") {
        val openvpnUri = ConfigParser.parseSingle("openvpn://vpn.example.com:1194").first!!
        val result = EngineSelector.select(openvpnUri, setOf(EngineId.LIBBOX))
        Assert.ok(result is Selection.Unsupported, "an OpenVPN share URI must not be silently converted")
        val rawJson = """{"endpoints":[{"type":"openvpn-client","tag":"proxy"}],"route":{"final":"proxy"}}"""
        val rawProfile = ConfigParser.parseSingle(rawJson).first!!
        Assert.eq(Protocol.SING_BOX_JSON, rawProfile.protocol)
        Assert.eq(EngineId.LIBBOX, (EngineSelector.select(rawProfile, setOf(EngineId.LIBBOX)) as Selection.Success).engine)
        Assert.ok(SingBoxConfig.build(rawProfile)!!.contains("openvpn-client"))
    }
    t.test("MASQUE is unsupported by the pinned stable libbox release") {
        val masque = ConfigParser.parseSingle("masque://example.com:443").first!!
        Assert.ok(EngineSelector.select(masque, setOf(EngineId.LIBBOX, EngineId.KOTLIN_PROXY)) is Selection.Unsupported)
    }
    t.test("sing-box config generation covers Hysteria and NaiveProxy outbounds") {
        val hy = ConfigParser.parseSingle("hysteria://example.com:443?auth=secret").first!!
        Assert.ok(SingBoxConfig.build(hy)!!.contains("\"hysteria\""))
        val naive = ConfigParser.parseSingle("naive+https://user:pass@example.com:443").first!!
        Assert.ok(SingBoxConfig.build(naive)!!.contains("\"naive\""))
    }

    t.test("WireGuard profiles select the bundled WireGuard tunnel engine") {
        val conf = """
            [Interface]
            PrivateKey = YAnz5TF+mX6lLQf2gQyFhG8k1nK0eYy1pQf3tVvB7rT0kHk=
            Address = 10.0.0.2/32
            DNS = 1.1.1.1
            [Peer]
            PublicKey = xTIBA5rboUvnH4htodjb6e697QjLERt1NAB4mZqp8DhssY=
            Endpoint = wg.example.com:51820
            AllowedIPs = 0.0.0.0/0
        """.trimIndent()
        val profile = ConfigParser.parseSingle(conf).first!!
        Assert.eq(Protocol.WIREGUARD, profile.protocol)
        val selection = EngineSelector.select(profile, setOf(EngineId.KOTLIN_PROXY, EngineId.LIBBOX, EngineId.WIREGUARD_TUNNEL))
        Assert.eq(EngineId.WIREGUARD_TUNNEL, (selection as Selection.Success).engine)
        val without = EngineSelector.select(profile, setOf(EngineId.KOTLIN_PROXY))
        Assert.ok(without is Selection.Unsupported)
        Assert.eq(true, EngineCapabilities.WIREGUARD.bundled)
    }

    return t.run()
}
