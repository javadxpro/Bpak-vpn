package com.bpak.vpn.core

/**
 * A small, dependency-free JSON reader/writer.
 *
 * It exists because the configuration core must run unchanged on a plain JVM,
 * inside Android (minSdk 23) and inside unit tests without pulling a JSON library
 * into the build. It is deliberately strict enough to reject malformed configs.
 */
sealed class JValue {
    object JNull : JValue()
    data class JBool(val value: Boolean) : JValue()
    data class JNum(val raw: String) : JValue()
    data class JStr(val value: String) : JValue()
    data class JArr(val values: List<JValue>) : JValue()
    data class JObj(val values: LinkedHashMap<String, JValue>) : JValue()

    fun asString(): String? = (this as? JStr)?.value
    fun asBoolean(): Boolean? = (this as? JBool)?.value
    fun asLong(): Long? = (this as? JNum)?.raw?.toLongOrNull()
    fun asInt(): Int? = asLong()?.toInt()
    fun asArray(): List<JValue> = (this as? JArr)?.values ?: emptyList()
    fun asObject(): Map<String, JValue> = (this as? JObj)?.values ?: emptyMap()
    fun get(key: String): JValue? = (this as? JObj)?.values?.get(key)
    fun string(key: String): String? = get(key)?.asString()
    fun bool(key: String): Boolean? = get(key)?.asBoolean()
    fun int(key: String): Int? = get(key)?.asInt()
}

object Json {
    fun parse(text: String): JValue {
        val p = Parser(text)
        val value = p.readValue()
        p.skipWs()
        if (!p.eof()) throw IllegalArgumentException("Trailing JSON content at offset ${p.pos}")
        return value
    }

    fun parseOrNull(text: String): JValue? = try {
        parse(text)
    } catch (e: Exception) {
        null
    }

    fun obj(vararg pairs: Pair<String, JValue>): JValue =
        JValue.JObj(linkedMapOf<String, JValue>().apply { pairs.forEach { put(it.first, it.second) } })

    fun str(value: String): JValue = JValue.JStr(value)
    fun num(value: Number): JValue = JValue.JNum(value.toString())
    fun bool(value: Boolean): JValue = JValue.JBool(value)
    fun arr(values: Iterable<JValue>): JValue = JValue.JArr(values.toList())

    fun stringify(value: JValue): String {
        val sb = StringBuilder()
        write(value, sb)
        return sb.toString()
    }

    private fun write(value: JValue, sb: StringBuilder) {
        when (value) {
            is JValue.JNull -> sb.append("null")
            is JValue.JBool -> sb.append(if (value.value) "true" else "false")
            is JValue.JNum -> sb.append(value.raw)
            is JValue.JStr -> writeString(value.value, sb)
            is JValue.JArr -> {
                sb.append('[')
                value.values.forEachIndexed { i, v -> if (i > 0) sb.append(','); write(v, sb) }
                sb.append(']')
            }
            is JValue.JObj -> {
                sb.append('{')
                var first = true
                for ((k, v) in value.values) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(k, sb)
                    sb.append(':')
                    write(v, sb)
                }
                sb.append('}')
            }
        }
    }

    private fun writeString(s: String, sb: StringBuilder) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        sb.append('"')
    }

    private class Parser(private val s: String) {
        var pos: Int = 0
            private set
        fun eof(): Boolean = pos >= s.length
        fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun readValue(): JValue {
            skipWs()
            if (eof()) throw IllegalArgumentException("Unexpected end of JSON")
            return when (s[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> JValue.JStr(readString())
                't' -> { literal("true"); JValue.JBool(true) }
                'f' -> { literal("false"); JValue.JBool(false) }
                'n' -> { literal("null"); JValue.JNull }
                else -> readNumber()
            }
        }

        private fun literal(word: String) {
            if (!s.startsWith(word, pos)) throw IllegalArgumentException("Invalid literal at $pos")
            pos += word.length
        }

        private fun readObject(): JValue {
            pos++ // {
            val map = linkedMapOf<String, JValue>()
            skipWs()
            if (!eof() && s[pos] == '}') { pos++; return JValue.JObj(map) }
            while (true) {
                skipWs()
                if (eof() || s[pos] != '"') throw IllegalArgumentException("Expected object key at $pos")
                val key = readString()
                skipWs()
                if (eof() || s[pos] != ':') throw IllegalArgumentException("Expected ':' at $pos")
                pos++
                map[key] = readValue()
                skipWs()
                if (eof()) throw IllegalArgumentException("Unterminated object")
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return JValue.JObj(map) }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun readArray(): JValue {
            pos++ // [
            val list = ArrayList<JValue>()
            skipWs()
            if (!eof() && s[pos] == ']') { pos++; return JValue.JArr(list) }
            while (true) {
                list.add(readValue())
                skipWs()
                if (eof()) throw IllegalArgumentException("Unterminated array")
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return JValue.JArr(list) }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun readString(): String {
            pos++ // opening quote
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (pos >= s.length) break
                        when (val e = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) throw IllegalArgumentException("Bad unicode escape")
                                sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Bad escape \\$e")
                        }
                    }
                    c < ' ' -> throw IllegalArgumentException("Control character in string")
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun readNumber(): JValue {
            val start = pos
            if (s[pos] == '-') pos++
            while (pos < s.length && (s[pos].isDigit())) pos++
            if (pos < s.length && s[pos] == '.') {
                pos++
                while (pos < s.length && s[pos].isDigit()) pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                while (pos < s.length && s[pos].isDigit()) pos++
            }
            val raw = s.substring(start, pos)
            if (raw.isEmpty() || raw == "-") throw IllegalArgumentException("Invalid number at $start")
            return JValue.JNum(raw)
        }
    }
}
