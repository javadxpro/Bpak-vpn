package com.bpak.vpn.core

/** A Hiddify install deep link that points to a remote subscription. */
data class HiddifyInstallLink(val url: String, val name: String)

/**
 * Extracts the user-supplied subscription URL from Hiddify install links. This
 * parser never fetches the URL; callers can save it as a subscription and let
 * the user decide when to update it.
 */
object HiddifyLinkParser {
    private const val MAX_LINK_LENGTH = 16 * 1024

    fun parse(text: String): HiddifyInstallLink? {
        val raw = text.trim()
        if (raw.isEmpty() || raw.length > MAX_LINK_LENGTH || raw.any { Character.isISOControl(it) }) return null
        val link = UriParser.parse(raw) ?: return null
        if (link.scheme != "hiddify") return null
        val host = link.host.lowercase()
        val pathAction = link.path.trim('/').substringBefore('/').lowercase()
        if (host !in setOf("install-config", "add-profile", "import") &&
            pathAction !in setOf("install-config", "add-profile", "import")) return null
        val url = link.query["url"]?.trim()?.takeIf(String::isNotBlank) ?: return null
        if (url.any { it.isWhitespace() || it.isISOControl() }) return null
        val target = UriParser.parse(url) ?: return null
        if (target.scheme !in setOf("http", "https") || target.host.isBlank()) return null
        val name = (link.query["name"] ?: link.query["remarks"] ?: "Hiddify subscription")
            .trim().take(80).ifBlank { "Hiddify subscription" }
        return HiddifyInstallLink(url, name)
    }
}
