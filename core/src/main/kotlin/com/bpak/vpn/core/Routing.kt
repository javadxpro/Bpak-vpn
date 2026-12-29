package com.bpak.vpn.core

enum class RoutingMode { ALL, INCLUDE_ONLY, EXCLUDE }

enum class DnsMode { SYSTEM, CUSTOM_UDP, DOH, DOT, TUNNEL }

data class AppRoutingRule(val packageName: String, val viaVpn: Boolean)

data class RoutingPolicy(
    val mode: RoutingMode = RoutingMode.ALL,
    val packages: Set<String> = emptySet(),
    val perAppOverrides: Map<String, Boolean> = emptyMap(),
    val bypassLan: Boolean = true,
    val bypassLocalNetworks: Set<String> = DEFAULT_LAN,
    val domainRules: List<String> = emptyList(),
    val ipRules: List<String> = emptyList(),
    val geoIpRules: List<String> = emptyList()
) {
    companion object {
        val DEFAULT_LAN = setOf(
            "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "127.0.0.0/8",
            "169.254.0.0/16", "224.0.0.0/4", "255.255.255.255/32",
            "fc00::/7", "fe80::/10", "ff00::/8", "::1/128"
        )
    }
}

data class DnsSettings(
    val mode: DnsMode = DnsMode.DOH,
    val servers: List<String> = listOf("1.1.1.1", "8.8.8.8"),
    val dohUrl: String = "https://cloudflare-dns.com/dns-query",
    val dotHost: String = "1dot1dot1dot1.cloudflare-dns.com",
    val leakProtection: Boolean = true,
    val blockPlaintextDns: Boolean = true,
    val customDomains: Map<String, String> = emptyMap()
)

data class NetworkSettings(
    val mtu: Int = 1500,
    val ipv4Address: String = "10.126.126.1/32",
    val ipv6Address: String = "fd00:6261:616b::1/128",
    val ipv6Enabled: Boolean = false,
    val killSwitch: Boolean = false,
    val autoReconnect: Boolean = true,
    val connectTimeoutMs: Long = 15_000L,
    val persistAcrossReboot: Boolean = false,
    val allowLanBypass: Boolean = true,
    val tcpOnly: Boolean = false
)

/** Pure representation of what the Android VpnService.Builder must be told. */
data class VpnRoutePlan(
    val addresses: List<String>,
    val routes: List<String>,
    val excludedRoutes: List<String>,
    val dnsServers: List<String>,
    val allowedApplications: Set<String>,
    val disallowedApplications: Set<String>,
    val mtu: Int,
    val ipv6Enabled: Boolean
)

object RoutePlanner {
    val V4_ALL = listOf("0.0.0.0/0")
    val V6_ALL = listOf("::/0")

    fun plan(policy: RoutingPolicy, dns: DnsSettings, network: NetworkSettings): VpnRoutePlan {
        val routes = ArrayList<String>()
        routes += V4_ALL
        if (network.ipv6Enabled) routes += V6_ALL
        val excluded = if (policy.bypassLan) policy.bypassLocalNetworks.toList() else emptyList()
        val (allowed, disallowed) = when (policy.mode) {
            RoutingMode.ALL -> emptySet<String>() to emptySet()
            RoutingMode.INCLUDE_ONLY -> policy.packages to emptySet()
            RoutingMode.EXCLUDE -> emptySet<String>() to policy.packages
        }
        val addresses = listOf(network.ipv4Address) + if (network.ipv6Enabled) listOf(network.ipv6Address) else emptyList()
        val dnsServers = when {
            network.ipv6Enabled -> listOf("10.126.126.2", "fd00:6261:616b::2")
            else -> listOf("10.126.126.2")
        }
        return VpnRoutePlan(addresses, routes, excluded, dnsServers, allowed, disallowed, network.mtu, network.ipv6Enabled)
    }

    /** Applies a per-app include/exclude toggle. Returns the new immutable policy. */
    fun toggleApp(policy: RoutingPolicy, packageName: String, viaVpn: Boolean): RoutingPolicy {
        val set = policy.packages.toMutableSet()
        if (viaVpn) set += packageName else set -= packageName
        return policy.copy(packages = set)
    }

    /**
     * Android's VpnService.Builder has no "exclude route" API. To bypass local
     * networks we subtract the excluded CIDRs from 0.0.0.0/0 and install only
     * the remaining ranges into the TUN. IPv4 only (IPv6 needs a 128-bit range
     * splitter and is documented as a limitation when enabled).
     */
    fun routesExcluding(excluded: Collection<String>): List<String> {
        var ranges = mutableListOf(0L to 0xffffffffL)
        for (cidr in excluded) {
            val parts = cidr.split('/')
            if (parts.size != 2 || parts[0].contains(':')) continue
            val prefix = parts[1].toIntOrNull() ?: continue
            if (prefix !in 0..32) continue
            val base = ipv4ToLong(parts[0]) ?: continue
            val mask = if (prefix == 0) 0L else (0xffffffffL shl (32 - prefix)) and 0xffffffffL
            val start = base and mask
            val end = (start or (mask.inv() and 0xffffffffL)) and 0xffffffffL
            val next = ArrayList<Pair<Long, Long>>()
            for ((a, b) in ranges) {
                if (end < a || start > b) { next += a to b; continue }
                if (start > a) next += a to (start - 1)
                if (end < b) next += (end + 1) to b
            }
            ranges = next
        }
        val result = ArrayList<String>()
        for ((a, b) in ranges) result += rangeToCidrs(a, b)
        return result
    }

    private fun ipv4ToLong(text: String): Long? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        var value = 0L
        for (p in parts) {
            val v = p.toLongOrNull() ?: return null
            if (v !in 0..255) return null
            value = (value shl 8) or v
        }
        return value
    }

    private fun rangeToCidrs(start: Long, end: Long): List<String> {
        val out = ArrayList<String>()
        var current = start
        while (current <= end) {
            val alignment = if (current == 0L) 1L shl 32 else (current and -current).coerceAtMost(1L shl 32)
            var size = alignment
            while (size > 1 && current + size - 1 > end) size /= 2
            val hostBits = java.lang.Long.numberOfTrailingZeros(size)
            val prefix = (32 - hostBits).coerceIn(0, 32)
            out += "${longToIpv4(current)}/$prefix"
            current += size
        }
        return out
    }

    private fun longToIpv4(value: Long): String = listOf(24, 16, 8, 0).joinToString(".") { ((value ushr it) and 0xff).toString() }

    fun validateCidr(cidr: String): Boolean {
        val parts = cidr.split('/')
        if (parts.size != 2) return false
        val prefix = parts[1].toIntOrNull() ?: return false
        return if (parts[0].contains(':')) prefix in 0..128 else prefix in 0..32 && isValidIpv4(parts[0])
    }

    fun isValidIpv4(s: String): Boolean {
        val parts = s.split('.')
        return parts.size == 4 && parts.all { it.toIntOrNull()?.let { n -> n in 0..255 } == true }
    }

    fun isValidIpv6(s: String): Boolean = s.contains(':') && s.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' }
}
