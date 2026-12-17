package com.bpak.vpn.util

import com.bpak.vpn.core.Redaction
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object LogBus {
    private const val MAX = 500
    private val entries = ArrayDeque<String>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun interface Listener { fun onLogChanged() }

    @Synchronized
    fun log(tag: String, message: String) {
        val line = "${stamp.format(System.currentTimeMillis())} [$tag] ${Redaction.redact(message)}"
        entries.addLast(line)
        while (entries.size > MAX) entries.removeFirst()
        notifyListeners()
    }

    fun d(tag: String, message: String) = log(tag, message)
    fun i(tag: String, message: String) = log(tag, message)
    fun w(tag: String, message: String) = log(tag, "[warn] $message")
    fun e(tag: String, message: String) = log(tag, "[error] $message")

    @Synchronized
    fun snapshot(): List<String> = entries.toList()

    @Synchronized
    fun clear() {
        entries.clear()
        notifyListeners()
    }

    fun addListener(listener: () -> Unit) { listeners.add(listener) }
    fun removeListener(listener: () -> Unit) { listeners.remove(listener) }
    private fun notifyListeners() { listeners.forEach { runCatching { it() } } }
}
