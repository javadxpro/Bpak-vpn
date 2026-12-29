package com.bpak.vpn.core

/** Parsed node from a Surge/Loon [Proxy] or Quantumult X [server_local] section. */
data class ProxyIniEntry(
    val name: String,
    val type: String,
    val server: String,
    val port: Int,
    val options: Map<String, String>,
    val section: String
)

data class ProxyIniDocument(
    val entries: List<ProxyIniEntry>,
    val sections: Set<String>,
    val issues: List<String>
)

/**
 * Safe, deliberately limited reader for common Surge, Loon and Quantumult X
 * local proxy lines. It ignores policy/filter sections and never evaluates
 * scripts, modules, remote resources, or arbitrary directives.
 */
object ProxyIniParser {
    private val supportedSections = setOf("proxy", "proxies", "server_local")
    private val supportedTypes = setOf(
        "ss", "shadowsocks", "ssr", "vmess", "vless", "trojan", "socks", "socks5",
        "http", "https", "hysteria", "hysteria2", "hy2", "tuic", "anytls", "naive", "ssh"
    )

    fun looksLikeConfig(text: String): Boolean = text.lineSequence().any { line ->
        sectionName(stripComment(line).trim())?.let { it in supportedSections } == true
    }

    fun parse(text: String): ProxyIniDocument {
        if (text.length > 8 * 1024 * 1024) {
            return ProxyIniDocument(emptyList(), emptySet(), listOf("Proxy INI exceeds the 8 MiB import limit"))
        }
        var currentSection = ""
        val sections = linkedSetOf<String>()
        val entries = ArrayList<ProxyIniEntry>()
        val issues = ArrayList<String>()

        for ((lineNumber, original) in text.removePrefix("\uFEFF").lineSequence().withIndex()) {
            val line = stripComment(original).trim()
            if (line.isEmpty()) continue
            val parsedSection = sectionName(line)
            if (parsedSection != null) {
                currentSection = parsedSection
                sections += parsedSection
                continue
            }
            if (currentSection !in supportedSections) continue
            val pair = splitPair(line, '=') ?: continue
            val left = unquote(pair.first.trim())
            val values = splitCsv(pair.second)
            if (values.isEmpty()) continue

            val qxType = left.lowercase()
            val entry = if (currentSection == "server_local" || qxType in supportedTypes) {
                parseQuantumultEntry(qxType, left, values, currentSection)
            } else {
                parseNamedProxy(left, values, currentSection)
            }
            if (entry == null) {
                if (currentSection == "server_local" || values.firstOrNull()?.lowercase()?.let { it in supportedTypes } == true) {
                    issues += "Line ${lineNumber + 1}: proxy entry could not be parsed and was skipped"
                }
                continue
            }
            if (entry.type !in supportedTypes) {
                issues += "Line ${lineNumber + 1}: proxy type '${entry.type}' is not supported and was skipped"
                continue
            }
            entries += entry
        }

        if (sections.any { it in supportedSections } && entries.isEmpty()) {
            issues += "No supported local proxy entries were found in the INI file"
        }
        if (sections.any { it in setOf("proxy group", "policy", "filter", "filter_local", "rule", "rules") }) {
            issues += "Proxy groups, policies and routing rules are not translated; imported nodes become individual profiles"
        }
        return ProxyIniDocument(entries, sections, issues.distinct())
    }

    private fun parseNamedProxy(name: String, values: List<String>, section: String): ProxyIniEntry? {
        if (values.size < 3) return null
        val type = values[0].trim().lowercase()
        val server = unquote(values[1].trim())
        val port = values[2].trim().toIntOrNull() ?: return null
        val options = parseOptions(values.drop(3))
        return ProxyIniEntry(name = name, type = type, server = server, port = port, options = options, section = section)
    }

    private fun parseQuantumultEntry(type: String, fallbackName: String, values: List<String>, section: String): ProxyIniEntry? {
        val endpoint = unquote(values.firstOrNull()?.trim().orEmpty())
        val hostPort = parseHostPort(endpoint) ?: return null
        val options = parseOptions(values.drop(1))
        val name = options["tag"]?.takeIf(String::isNotBlank) ?: fallbackName
        return ProxyIniEntry(name, type, hostPort.first, hostPort.second, options, section)
    }

    private fun parseOptions(parts: List<String>): Map<String, String> {
        val options = LinkedHashMap<String, String>()
        for (rawPart in parts) {
            val part = rawPart.trim()
            if (part.isBlank()) continue
            val pair = splitPair(part, '=')
            val key = (pair?.first ?: part).trim().trim('"', '\'').lowercase().replace('_', '-')
            val value = pair?.second?.let(::unquote)?.trim().orEmpty().ifBlank { "true" }
            if (key.isNotBlank()) options[key] = value
        }
        return options
    }

    private fun parseHostPort(raw: String): Pair<String, Int>? {
        val value = raw.trim()
        if (value.startsWith('[')) {
            val end = value.indexOf(']')
            if (end < 0) return null
            val host = value.substring(1, end)
            val port = value.substring(end + 1).removePrefix(":").toIntOrNull() ?: return null
            return host to port
        }
        val separator = value.lastIndexOf(':')
        if (separator <= 0) return null
        val port = value.substring(separator + 1).toIntOrNull() ?: return null
        return value.substring(0, separator) to port
    }

    private fun splitCsv(text: String): List<String> {
        val parts = ArrayList<String>()
        var start = 0
        var quote = '\u0000'
        var escaped = false
        for (index in text.indices) {
            val ch = text[index]
            if (quote == '"' && escaped) { escaped = false; continue }
            if (quote == '"' && ch == '\\') { escaped = true; continue }
            if (quote == '\u0000' && ch in setOf('\'', '"')) { quote = ch; continue }
            if (quote != '\u0000' && ch == quote) { quote = '\u0000'; continue }
            if (quote == '\u0000' && ch == ',') {
                parts += text.substring(start, index).trim()
                start = index + 1
            }
        }
        parts += text.substring(start).trim()
        return parts.filter(String::isNotBlank)
    }

    private fun splitPair(text: String, delimiter: Char): Pair<String, String>? {
        var quote = '\u0000'
        var escaped = false
        for (index in text.indices) {
            val ch = text[index]
            if (quote == '"' && escaped) { escaped = false; continue }
            if (quote == '"' && ch == '\\') { escaped = true; continue }
            if (quote == '\u0000' && ch in setOf('\'', '"')) { quote = ch; continue }
            if (quote != '\u0000' && ch == quote) { quote = '\u0000'; continue }
            if (quote == '\u0000' && ch == delimiter) return text.substring(0, index) to text.substring(index + 1)
        }
        return null
    }

    private fun sectionName(line: String): String? {
        if (!line.startsWith('[') || !line.endsWith(']')) return null
        return line.substring(1, line.length - 1).trim().lowercase()
    }

    private fun stripComment(line: String): String {
        var quote = '\u0000'
        var escaped = false
        for (index in line.indices) {
            val ch = line[index]
            if (quote == '"' && escaped) { escaped = false; continue }
            if (quote == '"' && ch == '\\') { escaped = true; continue }
            if (quote == '\u0000' && ch in setOf('\'', '"')) { quote = ch; continue }
            if (quote != '\u0000' && ch == quote) { quote = '\u0000'; continue }
            if (quote == '\u0000' && ch in setOf('#', ';') && (index == 0 || line[index - 1].isWhitespace())) return line.substring(0, index)
        }
        return line
    }

    private fun unquote(raw: String): String {
        val text = raw.trim()
        if (text.length < 2) return text
        return when {
            text.first() == '"' && text.last() == '"' ->
                (Json.parseOrNull(text) as? JValue.JStr)?.value ?: text.substring(1, text.length - 1)
            text.first() == '\'' && text.last() == '\'' -> text.substring(1, text.length - 1).replace("''", "'")
            else -> text
        }
    }
}
