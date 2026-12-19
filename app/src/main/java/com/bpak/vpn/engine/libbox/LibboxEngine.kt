package com.bpak.vpn.engine.libbox

import android.content.Context
import com.bpak.vpn.core.*
import com.bpak.vpn.engine.*
import java.io.File
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * Optional sing-box / libbox engine.
 *
 * The libbox AAR is NOT committed to this repository. It is a GPL-3.0 gomobile
 * artifact intended to be built from a pinned upstream commit by
 * tools/build-libbox.sh; that build has not yet been verified in this branch.
 * This adapter therefore binds the generated Java API by reflection:
 *
 *   io.nekohasekai.libbox.Libbox.setup(SetupOptions)
 *   io.nekohasekai.libbox.Libbox.checkConfig(config)
 *   io.nekohasekai.libbox.Libbox.newCommandServer(handler, platformInterface)
 *   CommandServer.start() / startOrReloadService(config, overrideOptions)
 *
 * All calls are guarded, and any mismatch or native failure is reported as an
 * engine error instead of crashing the VPN service. When the AAR is absent the
 * engine simply reports unavailable and the bundled engine remains usable.
 *
 * The source adapter type-checks against Android stubs, but the source-built AAR
 * and generated runtime API have not yet been verified in this checkout. It has
 * not been integration-tested on a device.
 */
class LibboxEngine(private val context: Context) : VpnEngine {
    override val id: EngineId = EngineId.LIBBOX
    override val displayName: String = "sing-box / libbox"

    private var libboxClass: Class<*>? = null
    private var platformInterfaceClass: Class<*>? = null
    private var handlerClass: Class<*>? = null
    private var commandServer: Any? = null
    private var running = false
    private var unavailableReason = ""

    init {
        runCatching {
            libboxClass = Class.forName("io.nekohasekai.libbox.Libbox")
            platformInterfaceClass = Class.forName("io.nekohasekai.libbox.PlatformInterface")
            handlerClass = Class.forName("io.nekohasekai.libbox.CommandServerHandler")
        }.onFailure {
            unavailableReason = "libbox.aar is not installed (${it.javaClass.simpleName})"
        }
    }

    override fun isAvailable(context: Context): Boolean = libboxClass != null && platformInterfaceClass != null && handlerClass != null

    fun unavailableReason(): String = unavailableReason

    override fun start(request: EngineRequest, callback: EngineCallback) {
        if (!isAvailable(context)) {
            callback.onFailed(id, unavailableReason.ifBlank { "libbox is unavailable" }, null)
            return
        }
        val config = SingBoxConfig.build(request.profile, request.singBoxOptions)
        if (config == null) {
            callback.onFailed(id, "This profile cannot be expressed as a sing-box configuration by this build", null)
            return
        }
        try {
            val libbox = libboxClass!!
            // 1. Initialise the Go runtime with app-private paths.
            val setupClass = Class.forName("io.nekohasekai.libbox.SetupOptions")
            val setup = setupClass.getDeclaredConstructor().newInstance()
            val base = File(context.filesDir, "libbox")
            val work = File(base, "work").apply { mkdirs() }
            val temp = File(base, "tmp").apply { mkdirs() }
            setField(setup, "basePath", base.absolutePath)
            setField(setup, "workingPath", work.absolutePath)
            setField(setup, "tempPath", temp.absolutePath)
            setField(setup, "debug", false)
            setField(setup, "logMaxLines", 500)
            invokeStatic(libbox, "setup", arrayOf(setupClass), arrayOf(setup))

            // 2. Validate the generated configuration with the core itself.
            invokeStatic(libbox, "checkConfig", arrayOf(String::class.java), arrayOf(config))
            callback.onLog(id, "libbox.checkConfig accepted generated configuration")

            // 3. Platform interface: hand the single VpnService TUN fd to the core.
            val platformProxy = Proxy.newProxyInstance(
                platformInterfaceClass!!.classLoader,
                arrayOf(platformInterfaceClass!!),
                PlatformHandler(request, callback)
            )
            val handlerProxy = Proxy.newProxyInstance(
                handlerClass!!.classLoader,
                arrayOf(handlerClass!!),
                GenericHandler(callback)
            )

            // 4. Create and start the command server / box service.
            val server = invokeStatic(
                libbox, "newCommandServer",
                arrayOf(handlerClass!!, platformInterfaceClass!!),
                arrayOf(handlerProxy, platformProxy)
            ) ?: throw IllegalStateException("newCommandServer returned null")
            commandServer = server
            val startMethod = server.javaClass.methods.firstOrNull { it.name.equals("start", true) && it.parameterTypes.isEmpty() }
                ?: throw IllegalStateException("CommandServer.start() not found")
            startMethod.invoke(server)

            val overrideClass = Class.forName("io.nekohasekai.libbox.OverrideOptions")
            val override = overrideClass.getDeclaredConstructor().newInstance()
            val reload = server.javaClass.methods.firstOrNull {
                it.name.equals("startOrReloadService", true) && it.parameterTypes.size == 2
            } ?: throw IllegalStateException("CommandServer.startOrReloadService() not found")
            reload.invoke(server, config, override)
            running = true
            callback.onReady(id, "libbox service started with pinned sing-box configuration")
        } catch (e: Throwable) {
            running = false
            commandServer = null
            callback.onFailed(id, "libbox start failed: ${Redaction.redact(e.message ?: e.javaClass.simpleName)}", e)
        }
    }

    override fun stop() {
        if (!running) return
        running = false
        val server = commandServer ?: return
        runCatching {
            server.javaClass.methods.firstOrNull { it.name.equals("closeService", true) && it.parameterTypes.isEmpty() }?.invoke(server)
            server.javaClass.methods.firstOrNull { it.name.equals("close", true) && it.parameterTypes.isEmpty() }?.invoke(server)
        }
        commandServer = null
    }

    /**
     * libbox owns the TUN fd in this mode and the current adapter does not expose
     * the command-server traffic counters. Returning zeros (and the UI showing
     * "n/a") is deliberate: no estimated or invented throughput is displayed.
     */
    override fun stats(): EngineStats = EngineStats(0, 0, 0)

    private fun setField(target: Any, name: String, value: Any) {
        // gomobile generates both public fields and setXxx() setters depending
        // on the tool version; try both without failing the whole start-up.
        runCatching {
            val field = target.javaClass.getField(name)
            field.isAccessible = true
            field.set(target, value)
        }.onFailure {
            val setterName = "set" + name.replaceFirstChar { it.uppercase() }
            runCatching {
                val setter = target.javaClass.methods.firstOrNull { it.name.equals(setterName, true) && it.parameterTypes.size == 1 }
                setter?.invoke(target, value)
            }
        }
    }

    private fun invokeStatic(clazz: Class<*>, name: String, types: Array<Class<*>>, args: Array<Any?>): Any? {
        val method = clazz.methods.firstOrNull { m ->
            m.name.equals(name, true) && m.parameterTypes.contentEquals(types)
        } ?: clazz.methods.firstOrNull { m -> m.name.equals(name, true) && m.parameterTypes.size == types.size }
            ?: throw NoSuchMethodException("Libbox.$name not found in the installed AAR")
        return method.invoke(null, *args)
    }

    private inner class PlatformHandler(
        private val request: EngineRequest,
        private val callback: EngineCallback
    ) : InvocationHandler {
        override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
            val name = method.name.lowercase()
            return when {
                name.contains("opentun") -> request.tun?.fd ?: -1
                name.contains("autodetectinterfacecontrol") -> {
                    val fd = (args?.getOrNull(0) as? Number)?.toInt()
                    if (fd != null && fd > 0) runCatching { request.protectFd(fd) }
                    null // no error
                }
                name.contains("useplatformautodetectinterfacecontrol") -> true
                name.contains("localdnstransport") -> null
                name.contains("undernetworkextension") || name.contains("underappstore") -> false
                name.contains("includeallnetworks") -> true
                name.contains("tailscalehostname") -> android.os.Build.MODEL ?: "android"
                name.contains("useplatformbridge") || name.contains("useplatformshell") -> false
                method.returnType == Boolean::class.javaPrimitiveType -> false
                method.returnType == Int::class.javaPrimitiveType -> 0
                method.returnType == Long::class.javaPrimitiveType -> 0L
                method.returnType == String::class.java -> ""
                else -> null
            }
        }
    }

    /** Default implementation of the many CommandServerHandler callbacks. */
    private inner class GenericHandler(private val callback: EngineCallback) : InvocationHandler {
        override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
            val name = method.name.lowercase()
            if (name.contains("writelog") || name.contains("writemessage")) {
                val message = args?.lastOrNull() as? String
                if (!message.isNullOrBlank()) callback.onLog(id, Redaction.redact(message))
            }
            if (name.contains("servicealert") || name.contains("seterror")) {
                val message = args?.lastOrNull() as? String
                if (!message.isNullOrBlank()) callback.onLog(id, "[core] ${Redaction.redact(message)}")
            }
            return when {
                method.returnType == Boolean::class.javaPrimitiveType -> false
                method.returnType == Int::class.javaPrimitiveType -> 0
                method.returnType == Long::class.javaPrimitiveType -> 0L
                method.returnType == String::class.java -> ""
                else -> null
            }
        }
    }
}
