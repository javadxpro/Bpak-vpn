package com.bpak.vpn.core

/** Base64 + percent-encoding helpers implemented without java.util.Base64 (Android minSdk 23). */
object Encoding {
    private const val STD = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun base64Encode(input: ByteArray, urlSafe: Boolean = false, padding: Boolean = true): String {
        val alphabet = if (urlSafe) URL else STD
        val sb = StringBuilder(((input.size + 2) / 3) * 4)
        var i = 0
        while (i + 3 <= input.size) {
            val n = ((input[i].toInt() and 0xff) shl 16) or
                ((input[i + 1].toInt() and 0xff) shl 8) or (input[i + 2].toInt() and 0xff)
            sb.append(alphabet[(n ushr 18) and 63]).append(alphabet[(n ushr 12) and 63])
                .append(alphabet[(n ushr 6) and 63]).append(alphabet[n and 63])
            i += 3
        }
        val rest = input.size - i
        if (rest == 1) {
            val n = (input[i].toInt() and 0xff) shl 16
            sb.append(alphabet[(n ushr 18) and 63]).append(alphabet[(n ushr 12) and 63])
            if (padding) sb.append("==")
        } else if (rest == 2) {
            val n = ((input[i].toInt() and 0xff) shl 16) or ((input[i + 1].toInt() and 0xff) shl 8)
            sb.append(alphabet[(n ushr 18) and 63]).append(alphabet[(n ushr 12) and 63])
                .append(alphabet[(n ushr 6) and 63])
            if (padding) sb.append('=')
        }
        return sb.toString()
    }

    fun base64Decode(input: String): ByteArray? {
        val clean = input.trim().replace("\r", "").replace("\n", "").replace(" ", "+")
        if (clean.isEmpty()) return ByteArray(0)
        val urlSafe = clean.contains('-') || clean.contains('_')
        val alphabet = if (urlSafe) URL else STD
        val stripped = clean.trimEnd('=')
        val out = ArrayList<Byte>(stripped.length * 3 / 4)
        var buffer = 0
        var bits = 0
        for (c in stripped) {
            val v = alphabet.indexOf(c)
            if (v < 0) return null
            buffer = (buffer shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.add(((buffer ushr bits) and 0xff).toByte())
            }
        }
        return out.toByteArray()
    }

    fun base64DecodeUtf8(input: String): String? = base64Decode(input)?.let { String(it, Charsets.UTF_8) }

    /** Decodes a subscription body: raw share-link list, or a base64-encoded list. */
    fun decodeSubscription(body: String): String {
        val trimmed = body.trim()
        if (trimmed.contains("://")) return trimmed
        val candidate = base64DecodeUtf8(trimmed) ?: return trimmed
        return if (candidate.contains("://") || candidate.contains("[Interface]")) candidate else trimmed
    }

    fun percentDecode(s: String, plusAsSpace: Boolean = false): String {
        val bytes = ArrayList<Byte>()
        var i = 0
        while (i < s.length) {
            when {
                s[i] == '%' && i + 2 < s.length -> {
                    val hi = Character.digit(s[i + 1], 16)
                    val lo = Character.digit(s[i + 2], 16)
                    if (hi >= 0 && lo >= 0) { bytes.add(((hi shl 4) or lo).toByte()); i += 3 }
                    else { bytes.add(s[i].toString().toByteArray()[0]); i++ }
                }
                plusAsSpace && s[i] == '+' -> { bytes.add(' '.toString().toByteArray()[0]); i++ }
                else -> {
                    val b = s.substring(i, i + 1).toByteArray(Charsets.UTF_8)
                    bytes.addAll(b.asList())
                    i++
                }
            }
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    fun parseQuery(query: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        if (query.isEmpty()) return result
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val idx = part.indexOf('=')
            val key = if (idx < 0) part else part.substring(0, idx)
            val value = if (idx < 0) "" else part.substring(idx + 1)
            result[percentDecode(key, plusAsSpace = true)] = percentDecode(value, plusAsSpace = true)
        }
        return result
    }

    fun toQuery(fields: Map<String, String>): String = buildString {
        fields.entries.forEachIndexed { index, (k, v) ->
            if (index > 0) append('&')
            append(percentEncode(k)).append('=').append(percentEncode(v))
        }
    }

    fun percentEncode(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            if ((c in 'a'.code..'z'.code) || (c in 'A'.code..'Z'.code) || (c in '0'.code..'9'.code) ||
                c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            ) sb.append(c.toChar()) else sb.append('%').append("%02X".format(c))
        }
        return sb.toString()
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    fun sha256Hex(input: String): String = hex(java.security.MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8)))
}
