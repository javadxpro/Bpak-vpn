package com.bpak.vpn.core

/** A deliberately small, non-executing reader for the proxy section of Clash/Mihomo YAML. */
data class ClashYamlProxy(val values: Map<String, String>, val raw: String)

data class ClashYamlDocument(
    val proxies: List<ClashYamlProxy>,
    val hasProxyGroups: Boolean,
    val hasRules: Boolean,
    val issues: List<String>,
    val hasProxyProviders: Boolean = false
)

/**
 * Reads only ordinary YAML mappings/sequences used by Clash proxy entries. It
 * does not resolve tags, anchors, aliases, remote providers, or arbitrary YAML
 * object types; those are reported rather than evaluated. This keeps import
 * safe and dependency-free while covering common Clash Meta node definitions.
 */
object ClashYamlParser {
    private data class Line(val original: String, val indent: Int, val content: String)

    fun parse(text: String): ClashYamlDocument {
        if (text.length > 8 * 1024 * 1024) {
            return ClashYamlDocument(emptyList(), false, false, listOf("Clash YAML exceeds the 8 MiB import limit"))
        }
        val issues = ArrayList<String>()
        val lines = ArrayList<Line>()
        for (original in text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').lines()) {
            val leading = original.takeWhile { it == ' ' || it == '\t' }
            val indent = leading.length
            if ('\t' in leading) issues += "Tabs are not supported for YAML indentation"
            val content = stripComment(original.drop(indent)).trimEnd()
            lines += Line(original, indent, content)
        }
        if (issues.isNotEmpty()) return ClashYamlDocument(emptyList(), false, false, issues.distinct())

        fun topLevelKey(line: Line): String? {
            if (line.indent != 0 || line.content.isBlank() || line.content.startsWith("-") || line.content in setOf("---", "...")) return null
            val pair = splitPair(line.content) ?: return null
            return unquote(pair.first).trim().lowercase()
        }

        val roots = lines.mapNotNull(::topLevelKey).toSet()
        val sectionStart = lines.indexOfFirst { topLevelKey(it) == "proxies" }
        if (sectionStart < 0) {
            return ClashYamlDocument(emptyList(), "proxy-groups" in roots, "rules" in roots, listOf("No top-level proxies section was found"))
        }
        val sectionEnd = (sectionStart + 1 until lines.size).firstOrNull { topLevelKey(lines[it]) != null } ?: lines.size
        val header = splitPair(lines[sectionStart].content)?.second?.trim().orEmpty()

        val proxies = ArrayList<ClashYamlProxy>()
        if (header.startsWith("[")) {
            proxies += parseFlowSequence(header).mapNotNull { item ->
                val values = parseFlowMap(item)
                if (values.isEmpty()) null else ClashYamlProxy(values, "proxies:\n  - {${item.trim().removePrefix("{").removeSuffix("}")}}")
            }
        } else {
            val sectionLines = (sectionStart + 1 until sectionEnd).toList()
            val sequenceIndent = sectionLines.asSequence()
                .map { lines[it] }
                .filter { it.content.startsWith("-") }
                .minOfOrNull { it.indent }
            if (sequenceIndent != null) {
                val starts = sectionLines.filter { index ->
                    val line = lines[index]
                    line.indent == sequenceIndent && line.content.startsWith("-")
                }
                for ((position, start) in starts.withIndex()) {
                    val end = starts.getOrNull(position + 1) ?: sectionEnd
                    val block = (start until end).map { lines[it] }
                    val values = parseEntry(block, sequenceIndent)
                    if (values.isEmpty()) {
                        issues += "Proxy entry ${proxies.size + 1} is empty or uses unsupported YAML syntax"
                        continue
                    }
                    val raw = "proxies:\n" + block.joinToString("\n") { it.original }
                    proxies += ClashYamlProxy(values, raw)
                }
            }
        }

        if (proxies.isEmpty() && issues.isEmpty()) issues += "The proxies section contains no proxy entries"
        if (text.contains(Regex("(?m)(^|\\s)[&*][A-Za-z0-9_-]+"))) {
            issues += "YAML anchors/aliases were not resolved; imported proxy fields are read literally"
        }
        return ClashYamlDocument(
            proxies = proxies,
            hasProxyGroups = "proxy-groups" in roots,
            hasRules = "rules" in roots,
            issues = issues.distinct(),
            hasProxyProviders = "proxy-providers" in roots
        )
    }

    private fun parseEntry(block: List<Line>, sequenceIndent: Int): Map<String, String> {
        val values = LinkedHashMap<String, String>()
        val parents = ArrayList<Pair<Int, String>>()

        fun put(pathParts: List<String>, rawValue: String) {
            val path = pathParts.map(::normaliseKey).filter { it.isNotBlank() }.joinToString(".")
            if (path.isBlank()) return
            val value = rawValue.trim()
            when {
                value.startsWith("{") && value.endsWith("}") -> {
                    for ((key, nested) in parseFlowMap(value)) values["$path.${normaliseKey(key)}"] = nested
                }
                value.startsWith("[") && value.endsWith("]") -> {
                    values[path] = parseFlowSequence(value).joinToString(",") { unquote(it.trim()) }
                }
                else -> values[path] = scalar(value)
            }
        }

        for ((index, line) in block.withIndex()) {
            if (line.content.isBlank()) continue
            var content = line.content
            var indent = line.indent
            if (index == 0) {
                content = content.removePrefix("-").trimStart()
                indent = sequenceIndent + 2
                if (content.isBlank()) continue
                if (content.startsWith("{") && content.endsWith("}")) return parseFlowMap(content)
            }
            if (content.startsWith("-") && splitPair(content.removePrefix("-").trimStart()) == null) {
                val path = parents.map { it.second }
                if (path.isNotEmpty()) {
                    val key = path.map(::normaliseKey).joinToString(".")
                    val item = scalar(content.removePrefix("-").trim())
                    values[key] = listOfNotNull(values[key]?.takeIf { it.isNotBlank() }, item).joinToString(",")
                }
                continue
            }
            val pair = splitPair(content) ?: continue
            while (parents.isNotEmpty() && parents.last().first >= indent) parents.removeAt(parents.lastIndex)
            val key = unquote(pair.first).trim()
            if (key.isBlank()) continue
            val value = pair.second.trim()
            if (value.isEmpty() || value == "|" || value == ">" || value.startsWith("|-") || value.startsWith(">-")) {
                parents += indent to key
            } else {
                put(parents.map { it.second } + key, value)
            }
        }
        return values
    }

    private fun parseFlowMap(raw: String): Map<String, String> {
        val body = raw.trim().removePrefix("{").removeSuffix("}")
        val out = LinkedHashMap<String, String>()
        for (entry in splitTopLevel(body, ',')) {
            val pair = splitPair(entry.trim()) ?: continue
            val key = normaliseKey(pair.first)
            val value = pair.second.trim()
            out[key] = if (value.startsWith("[") && value.endsWith("]")) {
                parseFlowSequence(value).joinToString(",") { unquote(it.trim()) }
            } else scalar(value)
        }
        return out
    }

    private fun parseFlowSequence(raw: String): List<String> {
        val body = raw.trim().removePrefix("[").removeSuffix("]")
        if (body.isBlank()) return emptyList()
        return splitTopLevel(body, ',').map { it.trim() }.filter { it.isNotBlank() }
    }

    private fun splitPair(text: String): Pair<String, String>? {
        var single = false
        var double = false
        var escaped = false
        var braces = 0
        var brackets = 0
        for (index in text.indices) {
            val ch = text[index]
            if (double && escaped) { escaped = false; continue }
            if (double && ch == '\\') { escaped = true; continue }
            if (!double && ch == '\'') { single = !single; continue }
            if (!single && ch == '"') { double = !double; continue }
            if (single || double) continue
            when (ch) {
                '{' -> braces++
                '}' -> braces--
                '[' -> brackets++
                ']' -> brackets--
                ':' -> if (braces == 0 && brackets == 0) return text.substring(0, index).trim() to text.substring(index + 1).trim()
            }
        }
        return null
    }

    private fun splitTopLevel(text: String, delimiter: Char): List<String> {
        val result = ArrayList<String>()
        var single = false
        var double = false
        var escaped = false
        var braces = 0
        var brackets = 0
        var start = 0
        for (index in text.indices) {
            val ch = text[index]
            if (double && escaped) { escaped = false; continue }
            if (double && ch == '\\') { escaped = true; continue }
            if (!double && ch == '\'') { single = !single; continue }
            if (!single && ch == '"') { double = !double; continue }
            if (single || double) continue
            when (ch) {
                '{' -> braces++
                '}' -> braces--
                '[' -> brackets++
                ']' -> brackets--
                delimiter -> if (braces == 0 && brackets == 0) {
                    result += text.substring(start, index)
                    start = index + 1
                }
            }
        }
        result += text.substring(start)
        return result
    }

    private fun stripComment(line: String): String {
        var single = false
        var double = false
        var escaped = false
        for (index in line.indices) {
            val ch = line[index]
            if (double && escaped) { escaped = false; continue }
            if (double && ch == '\\') { escaped = true; continue }
            if (!double && ch == '\'') { single = !single; continue }
            if (!single && ch == '"') { double = !double; continue }
            if (!single && !double && ch == '#' && (index == 0 || line[index - 1].isWhitespace())) return line.substring(0, index).trimEnd()
        }
        return line
    }

    private fun scalar(raw: String): String {
        val value = raw.trim()
        if (value.startsWith("!!str ")) return scalar(value.removePrefix("!!str "))
        if (value.length >= 2 && value.first() == '\'' && value.last() == '\'') {
            return value.substring(1, value.length - 1).replace("''", "'")
        }
        if (value.length >= 2 && value.first() == '"' && value.last() == '"') {
            return (Json.parseOrNull(value) as? JValue.JStr)?.value ?: value.substring(1, value.length - 1)
        }
        return if (value == "~" || value.equals("null", true)) "" else value
    }

    private fun unquote(raw: String): String = scalar(raw.trim())
    private fun normaliseKey(raw: String): String = unquote(raw).trim().lowercase().replace('_', '-')
}
