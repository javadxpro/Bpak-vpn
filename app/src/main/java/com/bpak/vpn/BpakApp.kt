package com.bpak.vpn

import android.app.Application
import com.bpak.vpn.data.Container
import com.bpak.vpn.util.LogBus
import com.bpak.vpn.core.Redaction

class BpakApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Container.init(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            // Never write an imported configuration or a raw stack trace containing
            // credentials into logcat or the in-app log buffer.
            LogBus.e("crash", "Uncaught exception on ${thread.name}: ${throwable.javaClass.simpleName}: " +
                Redaction.redact(throwable.message ?: "no message"))
            previous?.uncaughtException(thread, throwable)
        }
    }
}
