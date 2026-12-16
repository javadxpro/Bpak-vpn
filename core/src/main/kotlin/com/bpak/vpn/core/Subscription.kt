package com.bpak.vpn.core

data class Subscription(
    val id: String,
    val name: String,
    val url: String,
    val group: String = "Subscriptions",
    val enabled: Boolean = true,
    val lastUpdated: Long = 0L,
    val lastEtag: String = "",
    val lastError: String = "",
    val profileIds: Set<String> = emptySet()
)

object SubscriptionParser {
    /** Splits a subscription body into individual share links / documents. */
    fun parse(text: String, source: String = "subscription", group: String = "Subscriptions", now: Long = 0L): ParseResult {
        val body = Encoding.decodeSubscription(text)
        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
        if (lines.isEmpty()) return ParseResult(emptyList(), listOf(ValidationIssue("subscription", "Subscription contained no configurations")), ConfigFormat.SUBSCRIPTION)
        // A single multi-line document (JSON / .ovpn / wg.conf) is one profile, not many links.
        if (lines.size > 1 && body.contains("[Interface]") && !body.lines().any { it.contains("://") }) {
            return ConfigParser.parse(body, source, group, now).copy(format = ConfigFormat.SUBSCRIPTION)
        }
        if (body.trimStart().startsWith("{")) {
            return ConfigParser.parse(body, source, group, now).copy(format = ConfigFormat.SUBSCRIPTION)
        }
        val profiles = ArrayList<VpnProfile>()
        val issues = ArrayList<ValidationIssue>()
        for ((index, line) in lines.withIndex()) {
            val d = ProtocolDetector.detect(line)
            if (d.format == ConfigFormat.RAW || d.protocol == Protocol.UNKNOWN) {
                issues += ValidationIssue("line ${index + 1}", "Unrecognised subscription entry was kept as raw text", Severity.WARNING)
            }
            val parsed = ConfigParser.parseSingle(line, d, source, group, now)
            profiles += parsed.profiles
            issues += parsed.issues.map { it.copy(field = "line ${index + 1}: ${it.field}") }
        }
        return ParseResult(profiles, issues, ConfigFormat.SUBSCRIPTION)
    }

    /** Produces a stable diff so a subscription update never duplicates unchanged nodes. */
    fun diff(old: List<VpnProfile>, incoming: List<VpnProfile>): SubscriptionDiff {
        val byId = old.associateBy { it.id }.toMutableMap()
        val added = incoming.filter { it.id !in byId }
        val removed = byId.keys - incoming.map { it.id }.toSet()
        return SubscriptionDiff(added, removed.toList(), incoming.size)
    }

    data class SubscriptionDiff(val added: List<VpnProfile>, val removed: List<String>, val total: Int)
}
