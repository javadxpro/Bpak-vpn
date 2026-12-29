package com.bpak.vpn.core

/**
 * Safe logging: every log line that may contain imported configuration data goes
 * through this redactor. Patterns cover UUIDs, base64 keys, passwords, private
 * keys, query parameters and full share links.
 */
object Redaction {
    private val SENSITIVE_KEYS = setOf(
        "password", "pass", "passwd", "pwd", "id", "uuid", "auth", "auth_str", "token",
        "private_key", "privatekey", "private-key", "presharedkey", "preshared_key",
        "psk", "secret", "key", "pbk", "sid", "password", "credentials", "cookie",
        "authorization", "proxy-authorization", "fingerprint", "cert", "ca", "tls-auth"
    )

    private val UUID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    private val LONG_B64 = Regex("(?<![A-Za-z0-9+/=_-])[A-Za-z0-9+/=_-]{24,}(?![A-Za-z0-9+/=_-])")
    private val PRIVATE_KEY_BLOCK = Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----")
    private val INLINE_SECRET_BLOCK = Regex("<(ca|cert|key|tls-auth|tls-crypt|extra-certs)[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE)

    fun redact(text: String): String {
        var out = PRIVATE_KEY_BLOCK.replace(text, "[REDACTED_PRIVATE_KEY]")
        out = INLINE_SECRET_BLOCK.replace(out, "[REDACTED_INLINE_DATA]")
        out = UUID.replace(out, "[REDACTED_UUID]")
        // Replace sensitive key/value pairs in query strings, JSON and .ovpn files.
        val sb = StringBuilder()
        for (line in out.lines()) {
            var l = line
            if (l.contains("://")) {
                val schemeEnd = l.indexOf("://")
                val tail = l.substring(schemeEnd + 3)
                val at = tail.lastIndexOf('@')
                if (at > 0 && at < 200) {
                    l = l.substring(0, schemeEnd + 3) + "[REDACTED_CREDENTIALS]@" + tail.substring(at + 1)
                }
            }
            l = Regex("(?i)([\"']?[A-Za-z0-9_\\-]*(?:password|passwd|pass|pwd|secret|token|key|auth|uuid|id|pbk|sid|cookie)[\"']?\\s*[:=]\\s*)([\"']?)([^\\s,;&\"']+)([\"']?)")
                .replace(l) { m -> m.groupValues[1] + m.groupValues[2] + "[REDACTED]" + m.groupValues[4] }
            sb.append(l).append('\n')
        }
        out = sb.toString().trimEnd('\n')
        out = LONG_B64.replace(out) { m -> if (m.value.contains('=') || m.value.length >= 32) "[REDACTED_B64]" else m.value }
        return out
    }

    fun redactFields(fields: Map<String, String>): Map<String, String> =
        fields.mapValues { (k, v) ->
            if (SENSITIVE_KEYS.any { k.lowercase().contains(it) }) "[REDACTED]" else redact(v)
        }

    /** Short, non-reversible identifier suitable for diagnostics and history. */
    fun fingerprint(profile: VpnProfile): String =
        Encoding.sha256Hex(profile.raw + profile.protocol.wire).take(12)

    fun safeServer(server: String): String = if (server.isEmpty()) "<unset>" else server
}
