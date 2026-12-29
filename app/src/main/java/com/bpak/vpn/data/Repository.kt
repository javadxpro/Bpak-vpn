package com.bpak.vpn.data

import android.content.Context
import com.bpak.vpn.core.*
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

data class ConnectionRecord(
    val profileId: String, val profileName: String, val engine: String,
    val startedAt: Long, val endedAt: Long, val downBytes: Long, val upBytes: Long,
    val result: String
)

class ProfileRepository(private val vault: SecureStore) {
    private val lock = Any()
    private val cache = ArrayList<VpnProfile>()

    init { load() }

    private fun load() = synchronized(lock) {
        cache.clear()
        runCatching { vault.get("profiles")?.let { cache += ProfileSerializer.fromJsonList(it) } }
    }

    private fun persist() = synchronized(lock) {
        vault.put("profiles", ProfileSerializer.toJsonList(cache))
    }

    fun list(): List<VpnProfile> = synchronized(lock) { cache.toList() }
    fun byId(id: String): VpnProfile? = synchronized(lock) { cache.firstOrNull { it.id == id } }
    fun groups(): List<String> = list().map { it.group }.distinct().sorted()

    fun add(profile: VpnProfile): Boolean = synchronized(lock) {
        if (cache.any { it.id == profile.id }) false else { cache += profile; persist(); true }
    }

    fun addAll(profiles: Collection<VpnProfile>): Int = synchronized(lock) {
        var added = 0
        for (p in profiles) if (cache.none { it.id == p.id }) { cache += p; added++ }
        if (added > 0) persist()
        added
    }

    fun update(profile: VpnProfile) = synchronized(lock) {
        val index = cache.indexOfFirst { it.id == profile.id }
        if (index >= 0) cache[index] = profile else cache += profile
        persist()
    }

    fun delete(id: String) = synchronized(lock) { cache.removeAll { it.id == id }; persist() }

    fun duplicate(id: String): VpnProfile? = synchronized(lock) {
        val source = cache.firstOrNull { it.id == id } ?: return null
        val copy = source.copy(
            id = "p" + Encoding.sha256Hex(source.id + System.currentTimeMillis()).take(16),
            name = source.name + " (copy)",
            createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()
        )
        cache += copy
        persist()
        copy
    }

    fun importText(text: String, source: String, group: String): ParseResult {
        val result = ConfigParser.parse(text, source, group, System.currentTimeMillis())
        addAll(result.profiles.map { if (group != "Default") it.copy(group = group) else it })
        return result
    }

    fun exportAll(): String = list().joinToString("\n") { it.export() }
}

class SubscriptionRepository(private val vault: SecureStore) {
    private val lock = Any()
    private val cache = ArrayList<Subscription>()

    init { runCatching { vault.get("subscriptions") }.getOrNull()?.let { text ->
        (Json.parseOrNull(text) as? JValue.JArr)?.values?.forEach { v ->
            ProfileSerializer.fromJsonSubscription(Json.stringify(v))?.let { cache += it }
        }
    } }

    private fun persist() = synchronized(lock) {
        vault.put("subscriptions", Json.stringify(JValue.JArr(cache.map { Json.parse(ProfileSerializer.toJsonSubscription(it)) })))
    }

    fun list(): List<Subscription> = synchronized(lock) { cache.toList() }
    fun add(s: Subscription) = synchronized(lock) { cache += s; persist() }
    fun update(s: Subscription) = synchronized(lock) {
        val i = cache.indexOfFirst { it.id == s.id }
        if (i >= 0) cache[i] = s else cache += s
        persist()
    }
    fun remove(id: String) = synchronized(lock) { cache.removeAll { it.id == id }; persist() }

    /** Performs the network fetch on the caller's thread (always a background thread). */
    fun fetch(url: String, etag: String, timeoutMs: Int = 15_000): SubscriptionFetch =
        fetchWithRedirects(url, etag, timeoutMs, 0)

    private fun fetchWithRedirects(url: String, etag: String, timeoutMs: Int, redirects: Int): SubscriptionFetch {
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return SubscriptionFetch(error = "Only http(s) subscription URLs are allowed")
        }
        if (redirects > 3) return SubscriptionFetch(error = "Too many redirects")
        // The manifest disables cleartext traffic for HttpURLConnection. For a
        // user-initiated http:// subscription URL we perform the request over a
        // plain Socket instead; https:// still uses the platform TLS stack.
        if (url.startsWith("http://")) return fetchHttpOverSocket(url, etag, timeoutMs, redirects)
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "BpakVPN/0.1")
                setRequestProperty("Accept-Encoding", "identity")
                if (etag.isNotBlank()) setRequestProperty("If-None-Match", etag)
            }
            val code = connection.responseCode
            when (code) {
                304 -> SubscriptionFetch(notModified = true)
                200 -> {
                    val bytes = connection.inputStream.use { it.readBytes() }
                    if (bytes.size > 8 * 1024 * 1024) SubscriptionFetch(error = "Subscription exceeds 8 MiB")
                    else SubscriptionFetch(body = String(bytes, Charsets.UTF_8), etag = connection.getHeaderField("ETag") ?: "")
                }
                else -> SubscriptionFetch(error = "HTTP $code")
            }
        } catch (e: Exception) {
            SubscriptionFetch(error = e.javaClass.simpleName + ": " + (e.message ?: "fetch failed"))
        } finally {
            connection?.disconnect()
        }
    }

    private fun fetchHttpOverSocket(urlText: String, etag: String, timeoutMs: Int, redirects: Int): SubscriptionFetch {
        var socket: java.net.Socket? = null
        return try {
            val url = URL(urlText)
            val port = if (url.port > 0) url.port else 80
            val path = (url.path ?: "/").ifBlank { "/" } + (url.query?.let { "?$it" } ?: "")
            socket = java.net.Socket()
            socket.connect(java.net.InetSocketAddress(url.host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            val request = "GET $path HTTP/1.1\r\n" +
                "Host: ${url.host}\r\n" +
                "User-Agent: BpakVPN/0.1\r\n" +
                "Accept: */*\r\n" +
                "Accept-Encoding: identity\r\n" +
                (if (etag.isNotBlank()) "If-None-Match: $etag\r\n" else "") +
                "Connection: close\r\n\r\n"
            socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
            socket.getOutputStream().flush()
            val raw = socket.getInputStream().use { it.readBytes() }
            if (raw.size > 8 * 1024 * 1024) return SubscriptionFetch(error = "Subscription exceeds 8 MiB")
            val separator = "\r\n\r\n".toByteArray(Charsets.US_ASCII)
            val headerEnd = indexOf(raw, separator)
            if (headerEnd < 0) return SubscriptionFetch(error = "Malformed HTTP response")
            val header = String(raw, 0, headerEnd, Charsets.ISO_8859_1)
            val lines = header.lines()
            val status = lines.firstOrNull() ?: return SubscriptionFetch(error = "Malformed HTTP status line")
            val code = status.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            val headers = lines.drop(1).associate { line ->
                val i = line.indexOf(':')
                if (i > 0) line.substring(0, i).trim().lowercase() to line.substring(i + 1).trim() else "" to ""
            }
            when {
                code == 304 -> SubscriptionFetch(notModified = true)
                code in 300..399 -> {
                    val location = headers["location"]
                        ?: return SubscriptionFetch(error = "HTTP $code without Location header")
                    val resolved = URL(url, location).toString()
                    fetchWithRedirects(resolved, etag, timeoutMs, redirects + 1)
                }
                code != 200 -> SubscriptionFetch(error = "HTTP $code")
                else -> {
                    val bodyStart = headerEnd + separator.size
                    val body = if (headers["transfer-encoding"]?.contains("chunked") == true)
                        dechunk(raw.copyOfRange(bodyStart, raw.size)) else raw.copyOfRange(bodyStart, raw.size)
                    SubscriptionFetch(body = String(body, Charsets.UTF_8), etag = headers["etag"] ?: "")
                }
            }
        } catch (e: Exception) {
            SubscriptionFetch(error = e.javaClass.simpleName + ": " + (e.message ?: "fetch failed"))
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun dechunk(input: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var offset = 0
        while (offset < input.size) {
            var lineEnd = offset
            while (lineEnd + 1 < input.size && !(input[lineEnd] == '\r'.code.toByte() && input[lineEnd + 1] == '\n'.code.toByte())) lineEnd++
            if (lineEnd + 1 >= input.size) break
            val sizeLine = String(input, offset, lineEnd - offset, Charsets.US_ASCII).substringBefore(';').trim()
            val size = sizeLine.toIntOrNull(16) ?: break
            offset = lineEnd + 2
            if (size == 0) break
            if (offset + size > input.size) break
            out.write(input, offset, size)
            offset += size + 2 // trailing CRLF
        }
        return out.toByteArray()
    }

    data class SubscriptionFetch(val body: String? = null, val etag: String = "", val notModified: Boolean = false, val error: String = "")
}

class HistoryRepository(private val vault: SecureStore) {
    private val lock = Any()
    private val cache = ArrayList<ConnectionRecord>()

    init {
        runCatching { vault.get("history") }.getOrNull()?.let { text ->
            (Json.parseOrNull(text) as? JValue.JArr)?.values?.forEach { v ->
                val o = v.asObject()
                cache += ConnectionRecord(
                    o["profileId"]?.asString() ?: "", o["profileName"]?.asString() ?: "",
                    o["engine"]?.asString() ?: "", o["startedAt"]?.asLong() ?: 0L,
                    o["endedAt"]?.asLong() ?: 0L, o["downBytes"]?.asLong() ?: 0L,
                    o["upBytes"]?.asLong() ?: 0L, o["result"]?.asString() ?: ""
                )
            }
        }
    }

    private fun persist() = synchronized(lock) {
        val arr = JValue.JArr(cache.takeLast(200).map { r ->
            JValue.JObj(linkedMapOf(
                "profileId" to JValue.JStr(r.profileId), "profileName" to JValue.JStr(r.profileName),
                "engine" to JValue.JStr(r.engine), "startedAt" to JValue.JNum(r.startedAt.toString()),
                "endedAt" to JValue.JNum(r.endedAt.toString()), "downBytes" to JValue.JNum(r.downBytes.toString()),
                "upBytes" to JValue.JNum(r.upBytes.toString()), "result" to JValue.JStr(r.result)
            ))
        })
        vault.put("history", Json.stringify(arr))
    }

    fun add(record: ConnectionRecord) = synchronized(lock) { cache += record; persist() }
    fun list(): List<ConnectionRecord> = synchronized(lock) { cache.toList().asReversed() }
    fun clear() = synchronized(lock) { cache.clear(); persist() }
}

class SettingsRepository(private val vault: SecureStore, context: Context) {
    private val prefs = context.getSharedPreferences("bpak_settings", Context.MODE_PRIVATE)
    private val state = AtomicReference(load())

    private fun load(): Triple<RoutingPolicy, DnsSettings, NetworkSettings> =
        runCatching { vault.get("settings")?.let { SettingsSerializer.fromJson(it) } }.getOrNull()
            ?: Triple(RoutingPolicy(), DnsSettings(), NetworkSettings())

    fun routing(): RoutingPolicy = state.get().first
    fun dns(): DnsSettings = state.get().second
    fun network(): NetworkSettings = state.get().third
    fun update(routing: RoutingPolicy? = null, dns: DnsSettings? = null, network: NetworkSettings? = null) {
        val old = state.get()
        val next = Triple(routing ?: old.first, dns ?: old.second, network ?: old.third)
        state.set(next)
        vault.put("settings", SettingsSerializer.toJson(next.first, next.second, next.third))
    }
    var darkTheme: Boolean
        get() = prefs.getBoolean("dark_theme", false)
        set(value) { prefs.edit().putBoolean("dark_theme", value).apply() }
    var followSystemTheme: Boolean
        get() = prefs.getBoolean("follow_system_theme", true)
        set(value) { prefs.edit().putBoolean("follow_system_theme", value).apply() }
    var selectedProfileId: String
        get() = prefs.getString("selected_profile", "") ?: ""
        set(value) { prefs.edit().putString("selected_profile", value).apply() }
    /** The most recent profile whose engine reached CONNECTED successfully. */
    var lastConnectedProfileId: String
        get() = prefs.getString("last_connected_profile", "") ?: ""
        set(value) { prefs.edit().putString("last_connected_profile", value).apply() }
    var autoConnectOnStart: Boolean
        get() = prefs.getBoolean("auto_connect_on_start", false)
        set(value) { prefs.edit().putBoolean("auto_connect_on_start", value).apply() }
    var verboseLogs: Boolean
        get() = prefs.getBoolean("verbose_logs", false)
        set(value) { prefs.edit().putBoolean("verbose_logs", value).apply() }
    var reduceMotion: Boolean
        get() = prefs.getBoolean("reduce_motion", false)
        set(value) { prefs.edit().putBoolean("reduce_motion", value).apply() }
}

object Container {
    @Volatile private var initialized = false
    lateinit var app: Context; private set
    lateinit var vault: SecureStore; private set
    lateinit var profiles: ProfileRepository; private set
    lateinit var subscriptions: SubscriptionRepository; private set
    lateinit var history: HistoryRepository; private set
    lateinit var settings: SettingsRepository; private set

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val ctx = context.applicationContext
            val store = SecureStore(ctx)
            app = ctx
            vault = store
            profiles = ProfileRepository(store)
            subscriptions = SubscriptionRepository(store)
            history = HistoryRepository(store)
            settings = SettingsRepository(store, ctx)
            initialized = true
        }
    }
}
