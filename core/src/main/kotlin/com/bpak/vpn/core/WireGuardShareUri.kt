package com.bpak.vpn.core

/**
 * Converts the deliberately small, self-contained `wireguard://` share-link
 * subset into a normal WireGuard config. WireGuard has no single URI standard,
 * so links with unknown query fields are refused by the parser/engine selector
 * instead of silently losing those options.
 */
object WireGuardShareUri {
    private val knownFields = setOf(
        "privatekey", "private_key", "publickey", "public_key",
        "presharedkey", "preshared_key", "psk", "address", "addresses",
        "allowedips", "allowed_ips", "allowed-ips", "dns", "mtu",
        "keepalive", "persistentkeepalive", "persistent_keepalive"
    )

    fun supportedQueryFields(): Set<String> = knownFields

    /** Returns a complete WireGuard config, or null when the URI is incomplete/unsafe. */
    fun toConfigText(profile: VpnProfile): String? {
        if (profile.protocol != Protocol.WIREGUARD || profile.format != ConfigFormat.SHARE_URI) return null
        if (profile.unsupportedFields.isNotEmpty()) return null
        if (profile.fields["path"].orEmpty().let { it.isNotBlank() && it != "/" }) return null
        if (profile.fields.keys.any {
                it.lowercase() !in knownFields && it.lowercase() !in setOf("userinfo", "path")
            }) return null
        val query = profile.fields.entries.associate { it.key.lowercase() to it.value }
        fun value(vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
            query[key.lowercase()]?.takeIf { it.isNotBlank() }
        }.orEmpty()
        fun safe(value: String): Boolean = value.isNotBlank() && value.none { it == '\r' || it == '\n' }
        fun list(value: String): List<String>? {
            if (!safe(value)) return null
            val items = value.split(',').map { it.trim() }
            return items.takeIf { it.isNotEmpty() && it.all(::safe) }
        }
        fun validKey(key: String): Boolean = safe(key) && key.none(Char::isWhitespace) && Encoding.base64Decode(key)?.size == 32
        fun validCidr(value: String): Boolean {
            val parts = value.split('/')
            if (parts.size != 2) return false
            val prefix = parts[1].toIntOrNull() ?: return false
            return if (parts[0].contains(':')) {
                prefix in 0..128 && IpPacket.parseIpv6Address(parts[0]) != null
            } else {
                prefix in 0..32 && IpPacket.parseIpv4Address(parts[0]) != null
            }
        }

        val privateKey = profile.credentials.privateKey
            .ifBlank { value("privatekey", "private_key") }
            .ifBlank { profile.fields["userinfo"].orEmpty().takeIf { ':' !in it }.orEmpty() }
        val publicKey = profile.credentials.publicKey.ifBlank { value("publickey", "public_key") }
        val presharedKey = profile.credentials.presharedKey.ifBlank { value("presharedkey", "preshared_key", "psk") }
        val addresses = list(value("address", "addresses")) ?: return null
        val allowedIps = list(value("allowedips", "allowed_ips", "allowed-ips")) ?: return null
        if (!validKey(privateKey) || !validKey(publicKey)) return null
        if (presharedKey.isNotBlank() && !validKey(presharedKey)) return null
        if (addresses.any { !validCidr(it) } || allowedIps.any { !validCidr(it) }) return null
        if (profile.server.isBlank() || profile.serverPort !in 1..65535) return null
        if (!Regex("^[A-Za-z0-9._:-]+$").matches(profile.server)) return null
        if (profile.server.contains(':') && IpPacket.parseIpv6Address(profile.server) == null) return null

        val dns = value("dns").takeIf { it.isNotBlank() }?.let(::list)
        if (value("dns").isNotBlank() && dns == null) return null
        val mtu = value("mtu").takeIf { it.isNotBlank() }?.toIntOrNull()
        if (value("mtu").isNotBlank() && (mtu == null || mtu !in 576..65535)) return null
        val keepaliveRaw = value("keepalive", "persistentkeepalive", "persistent_keepalive")
        val keepalive = keepaliveRaw.takeIf { it.isNotBlank() }?.toIntOrNull()
        if (keepaliveRaw.isNotBlank() && (keepalive == null || keepalive !in 0..65535)) return null

        val endpointHost = if (profile.server.contains(':')) "[${profile.server}]" else profile.server
        return buildString {
            append("[Interface]\n")
            append("PrivateKey = ").append(privateKey).append('\n')
            append("Address = ").append(addresses.joinToString(", ")).append('\n')
            dns?.let { append("DNS = ").append(it.joinToString(", ")).append('\n') }
            mtu?.let { append("MTU = ").append(it).append('\n') }
            append("\n[Peer]\n")
            append("PublicKey = ").append(publicKey).append('\n')
            if (presharedKey.isNotBlank()) append("PresharedKey = ").append(presharedKey).append('\n')
            append("AllowedIPs = ").append(allowedIps.joinToString(", ")).append('\n')
            append("Endpoint = ").append(endpointHost).append(':').append(profile.serverPort).append('\n')
            keepalive?.let { append("PersistentKeepalive = ").append(it).append('\n') }
        }
    }
}
