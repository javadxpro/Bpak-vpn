package com.bpak.vpn.core

import com.bpak.vpn.core.JValue.*
import com.bpak.vpn.core.Json.arr

/** Stable, dependency-free serialization of profiles and settings for the encrypted vault. */
object ProfileSerializer {
    fun toJson(p: VpnProfile): String = Json.stringify(JObj(linkedMapOf(
        "id" to JStr(p.id), "name" to JStr(p.name), "group" to JStr(p.group),
        "protocol" to JStr(p.protocol.wire), "format" to JStr(p.format.name),
        "server" to JStr(p.server), "serverPort" to JNum(p.serverPort.toString()),
        "credentials" to JObj(linkedMapOf(
            "username" to JStr(p.credentials.username), "password" to JStr(p.credentials.password),
            "uuid" to JStr(p.credentials.uuid), "privateKey" to JStr(p.credentials.privateKey),
            "publicKey" to JStr(p.credentials.publicKey), "presharedKey" to JStr(p.credentials.presharedKey),
            "extras" to JObj(mapToJson(p.credentials.extras))
        )),
        "tls" to JObj(linkedMapOf(
            "enabled" to JBool(p.tls.enabled), "sni" to JStr(p.tls.sni),
            "alpn" to arr(p.tls.alpn.map { JStr(it) }), "allowInsecure" to JBool(p.tls.allowInsecure),
            "fingerprint" to JStr(p.tls.fingerprint), "realityPublicKey" to JStr(p.tls.realityPublicKey),
            "realityShortId" to JStr(p.tls.realityShortId), "certificate" to JStr(p.tls.certificate)
        )),
        "transport" to JObj(linkedMapOf(
            "kind" to JStr(p.transport.kind.name), "host" to JStr(p.transport.host),
            "path" to JStr(p.transport.path), "headers" to JObj(mapToJson(p.transport.headers)),
            "serviceName" to JStr(p.transport.serviceName), "earlyData" to JNum(p.transport.earlyData.toString()),
            "mode" to JStr(p.transport.mode)
        )),
        "fields" to JObj(mapToJson(p.fields)),
        "unsupportedFields" to arr(p.unsupportedFields.sorted().map { JStr(it) }),
        "engineHint" to JStr(p.engineHint?.name ?: ""),
        "raw" to JStr(p.raw), "source" to JStr(p.source),
        "createdAt" to JNum(p.createdAt.toString()), "updatedAt" to JNum(p.updatedAt.toString()),
        "tags" to arr(p.tags.sorted().map { JStr(it) })
    )))

    fun fromJson(text: String): VpnProfile? {
        val o = Json.parseOrNull(text) as? JObj ?: return null
        val c = o.get("credentials") ?: return null
        val tls = o.get("tls")
        val tr = o.get("transport")
        return VpnProfile(
            id = o.string("id") ?: return null,
            name = o.string("name") ?: "",
            group = o.string("group") ?: "Default",
            protocol = Protocol.fromWire(o.string("protocol") ?: "unknown"),
            format = runCatching { ConfigFormat.valueOf(o.string("format") ?: "SHARE_URI") }.getOrDefault(ConfigFormat.SHARE_URI),
            server = o.string("server") ?: "",
            serverPort = o.int("serverPort") ?: 0,
            credentials = Credentials(
                username = c.string("username") ?: "", password = c.string("password") ?: "",
                uuid = c.string("uuid") ?: "", privateKey = c.string("privateKey") ?: "",
                publicKey = c.string("publicKey") ?: "", presharedKey = c.string("presharedKey") ?: "",
                extras = jsonToMap(c.get("extras"))
            ),
            tls = TlsOptions(
                enabled = tls?.bool("enabled") ?: false, sni = tls?.string("sni") ?: "",
                alpn = tls?.get("alpn")?.asArray()?.mapNotNull { it.asString() } ?: emptyList(),
                allowInsecure = tls?.bool("allowInsecure") ?: false,
                fingerprint = tls?.string("fingerprint") ?: "",
                realityPublicKey = tls?.string("realityPublicKey") ?: "",
                realityShortId = tls?.string("realityShortId") ?: "",
                certificate = tls?.string("certificate") ?: ""
            ),
            transport = TransportOptions(
                kind = runCatching { TransportKind.valueOf(tr?.string("kind") ?: "TCP") }.getOrDefault(TransportKind.TCP),
                host = tr?.string("host") ?: "", path = tr?.string("path") ?: "",
                headers = jsonToMap(tr?.get("headers")), serviceName = tr?.string("serviceName") ?: "",
                earlyData = tr?.int("earlyData") ?: 0, mode = tr?.string("mode") ?: ""
            ),
            fields = jsonToMap(o.get("fields")),
            unsupportedFields = o.get("unsupportedFields")?.asArray()?.mapNotNull { it.asString() }?.toSet() ?: emptySet(),
            engineHint = o.string("engineHint")?.takeIf { it.isNotBlank() }?.let { runCatching { EngineId.valueOf(it) }.getOrNull() },
            raw = o.string("raw") ?: "", source = o.string("source") ?: "manual",
            createdAt = o.get("createdAt")?.asLong() ?: 0L, updatedAt = o.get("updatedAt")?.asLong() ?: 0L,
            tags = o.get("tags")?.asArray()?.mapNotNull { it.asString() }?.toSet() ?: emptySet()
        )
    }

    fun toJsonList(profiles: Collection<VpnProfile>): String = Json.stringify(arr(profiles.map { Json.parse(toJson(it)) }))
    fun fromJsonList(text: String): List<VpnProfile> = (Json.parseOrNull(text) as? JArr)?.values?.mapNotNull { fromJson(Json.stringify(it)) } ?: emptyList()

    fun toJsonSubscription(s: Subscription): String = Json.stringify(JObj(linkedMapOf(
        "id" to JStr(s.id), "name" to JStr(s.name), "url" to JStr(s.url), "group" to JStr(s.group),
        "enabled" to JBool(s.enabled), "lastUpdated" to JNum(s.lastUpdated.toString()),
        "lastEtag" to JStr(s.lastEtag), "lastError" to JStr(s.lastError),
        "profileIds" to arr(s.profileIds.map { JStr(it) })
    )))

    fun fromJsonSubscription(text: String): Subscription? {
        val o = Json.parseOrNull(text) as? JObj ?: return null
        return Subscription(
            id = o.string("id") ?: return null, name = o.string("name") ?: "",
            url = o.string("url") ?: "", group = o.string("group") ?: "Subscriptions",
            enabled = o.bool("enabled") ?: true, lastUpdated = o.get("lastUpdated")?.asLong() ?: 0L,
            lastEtag = o.string("lastEtag") ?: "", lastError = o.string("lastError") ?: "",
            profileIds = o.get("profileIds")?.asArray()?.mapNotNull { it.asString() }?.toSet() ?: emptySet()
        )
    }

    private fun mapToJson(map: Map<String, String>): LinkedHashMap<String, JValue> {
        val out = LinkedHashMap<String, JValue>()
        for ((k, v) in map) out[k] = JStr(v)
        return out
    }

    private fun jsonToMap(value: JValue?): Map<String, String> =
        value?.asObject()?.mapValues { (_, v) -> v.asString() ?: v.asLong()?.toString() ?: v.asBoolean()?.toString() ?: "" } ?: emptyMap()
}

/** Non-secret preferences are serialized as JSON so the format stays inspectable. */
object SettingsSerializer {
    fun toJson(routing: RoutingPolicy, dns: DnsSettings, network: NetworkSettings): String = Json.stringify(JObj(linkedMapOf(
        "routing" to JObj(linkedMapOf(
            "mode" to JStr(routing.mode.name), "packages" to arr(routing.packages.sorted().map { JStr(it) }),
            "bypassLan" to JBool(routing.bypassLan),
            "domainRules" to arr(routing.domainRules.map { JStr(it) }),
            "ipRules" to arr(routing.ipRules.map { JStr(it) }),
            "geoIpRules" to arr(routing.geoIpRules.map { JStr(it) })
        )),
        "dns" to JObj(linkedMapOf(
            "mode" to JStr(dns.mode.name), "servers" to arr(dns.servers.map { JStr(it) }),
            "dohUrl" to JStr(dns.dohUrl), "dotHost" to JStr(dns.dotHost),
            "leakProtection" to JBool(dns.leakProtection), "blockPlaintextDns" to JBool(dns.blockPlaintextDns)
        )),
        "network" to JObj(linkedMapOf(
            "mtu" to JNum(network.mtu.toString()), "ipv6Enabled" to JBool(network.ipv6Enabled),
            "killSwitch" to JBool(network.killSwitch), "autoReconnect" to JBool(network.autoReconnect),
            "connectTimeoutMs" to JNum(network.connectTimeoutMs.toString()),
            "persistAcrossReboot" to JBool(network.persistAcrossReboot),
            "allowLanBypass" to JBool(network.allowLanBypass)
        ))
    )))

    fun fromJson(text: String): Triple<RoutingPolicy, DnsSettings, NetworkSettings> {
        val o = Json.parseOrNull(text) as? JObj
        val r = o?.get("routing"); val d = o?.get("dns"); val n = o?.get("network")
        val routing = RoutingPolicy(
            mode = runCatching { RoutingMode.valueOf(r?.string("mode") ?: "ALL") }.getOrDefault(RoutingMode.ALL),
            packages = r?.get("packages")?.asArray()?.mapNotNull { it.asString() }?.toSet() ?: emptySet(),
            bypassLan = r?.bool("bypassLan") ?: true,
            domainRules = r?.get("domainRules")?.asArray()?.mapNotNull { it.asString() } ?: emptyList(),
            ipRules = r?.get("ipRules")?.asArray()?.mapNotNull { it.asString() } ?: emptyList(),
            geoIpRules = r?.get("geoIpRules")?.asArray()?.mapNotNull { it.asString() } ?: emptyList()
        )
        val dns = DnsSettings(
            mode = runCatching { DnsMode.valueOf(d?.string("mode") ?: "DOH") }.getOrDefault(DnsMode.DOH),
            servers = d?.get("servers")?.asArray()?.mapNotNull { it.asString() }?.takeIf { it.isNotEmpty() } ?: listOf("1.1.1.1", "8.8.8.8"),
            dohUrl = d?.string("dohUrl") ?: "https://cloudflare-dns.com/dns-query",
            dotHost = d?.string("dotHost") ?: "1dot1dot1dot1.cloudflare-dns.com",
            leakProtection = d?.bool("leakProtection") ?: true,
            blockPlaintextDns = d?.bool("blockPlaintextDns") ?: true
        )
        val network = NetworkSettings(
            mtu = n?.int("mtu") ?: 1500, ipv6Enabled = n?.bool("ipv6Enabled") ?: false,
            killSwitch = n?.bool("killSwitch") ?: false, autoReconnect = n?.bool("autoReconnect") ?: true,
            connectTimeoutMs = n?.get("connectTimeoutMs")?.asLong() ?: 15_000L,
            persistAcrossReboot = n?.bool("persistAcrossReboot") ?: false,
            allowLanBypass = n?.bool("allowLanBypass") ?: true
        )
        return Triple(routing, dns, network)
    }
}
