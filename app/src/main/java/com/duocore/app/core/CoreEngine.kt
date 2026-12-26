package com.duocore.app.core

import android.content.Context
import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.duocore.app.model.CoreType
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.SystemProxyStatus
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import java.io.File

/**
 * VPN 宿主：引擎需要 Android VpnService 的能力时通过它拿，
 * 避免引擎和 Service 互相直接依赖。
 */
interface VpnHost {
    val vpnService: VpnService
    fun protectSocket(fd: Int): Boolean

    /** Xray 用：由宿主先建好 TUN，再把 fd 交给核心 */
    fun establishTun(): ParcelFileDescriptor?
}

interface CoreEngine {
    val core: CoreType
    fun version(context: Context): String
    fun start(context: Context, configJson: String, host: VpnHost)
    fun stop()
}

/**
 * sing-box 引擎（libbox.aar，singbox-android/libbox 1.14.10）。
 * TUN 由 libbox 通过 PlatformInterface.openTun 回调宿主建立，
 * 所以这里不预先建 TUN。
 */
class SingBoxEngine : CoreEngine {
    override val core = CoreType.SING_BOX
    private var commandServer: CommandServer? = null
    private var platform: SingBoxPlatform? = null

    override fun version(context: Context): String =
        runCatching { Libbox.version() }.getOrDefault("sing-box")

    override fun start(context: Context, configJson: String, host: VpnHost) {
        ensureSetup(context)
        Libbox.checkConfig(configJson)
        val platform = SingBoxPlatform(host).also { this.platform = it }
        val handler = object : CommandServerHandler {
            override fun connectSSHAgent(): Int = error("ssh agent not supported")
            override fun getSystemProxyStatus(): SystemProxyStatus =
                error("system proxy not supported")
            override fun serviceReload() {}
            override fun serviceStop() {}
            override fun setSystemProxyEnabled(enabled: Boolean) {}
            override fun triggerNativeCrash() {}
            override fun writeDebugMessage(message: String) {}
        }
        val server = Libbox.newCommandServer(handler, platform)
        commandServer = server
        server.start()
        server.startOrReloadService(configJson, OverrideOptions())
    }

    override fun stop() {
        runCatching { commandServer?.closeService() }
        runCatching { commandServer?.close() }
        commandServer = null
        platform?.closeTun()
        platform = null
    }

    companion object {
        @Volatile
        private var setupDone = false

        @Synchronized
        fun ensureSetup(context: Context) {
            if (setupDone) return
            val base = File(context.filesDir, "sing-box").apply { mkdirs() }
            val working = File(base, "working").apply { mkdirs() }
            Libbox.setup(SetupOptions().apply {
                basePath = base.absolutePath
                workingPath = working.absolutePath
                tempPath = context.cacheDir.absolutePath
                fixAndroidStack = true
            })
            setupDone = true
        }
    }
}

/**
 * Xray 引擎（libv2ray.aar，2dust/AndroidLibXrayLite v26.12.22）。
 * 新版 CoreController.startLoop(config, tunFd) 直接把 VpnService 的
 * TUN fd 传给 Xray 的 tun 入站，不需要 tun2socks 中转。
 * 宿主已把本应用排除在 VPN 之外，核心自身流量不会进 TUN 成环。
 */
class XrayEngine : CoreEngine {
    override val core = CoreType.XRAY
    private var controller: CoreController? = null
    private var tun: ParcelFileDescriptor? = null

    override fun version(context: Context): String =
        runCatching { Libv2ray.checkVersionX() }.getOrDefault("Xray")

    override fun start(context: Context, configJson: String, host: VpnHost) {
        ensureEnv(context)
        val tunFd = host.establishTun()
            ?: error("VPN TUN 建立失败（权限被拒或已被其他 VPN 占用）")
        tun = tunFd
        val callback = object : CoreCallbackHandler {
            override fun onEmitStatus(code: Long, message: String?): Long = 0
            override fun shutdown(): Long = 0
            override fun startup(): Long = 0
        }
        val controller = Libv2ray.newCoreController(callback)
        this.controller = controller
        controller.startLoop(configJson, tunFd.fd)
    }

    override fun stop() {
        runCatching { controller?.stopLoop() }
        controller = null
        runCatching { tun?.close() }
        tun = null
    }

    companion object {
        @Volatile
        private var envDone = false

        /** 把 AAR assets 里的 geoip/geosite 解到 filesDir 并初始化核心环境 */
        @Synchronized
        fun ensureEnv(context: Context) {
            if (envDone) return
            val dir = File(context.filesDir, "xray").apply { mkdirs() }
            for (name in listOf("geoip.dat", "geosite.dat", "geoip-only-cn-private.dat")) {
                val target = File(dir, name)
                if (!target.exists()) {
                    runCatching {
                        context.assets.open(name).use { input ->
                            target.outputStream().use { input.copyTo(it) }
                        }
                    }
                }
            }
            Libv2ray.initCoreEnv(dir.absolutePath, "")
            envDone = true
        }
    }
}

object CoreEngines {
    private val engines: Map<CoreType, CoreEngine> = mapOf(
        CoreType.SING_BOX to SingBoxEngine(),
        CoreType.XRAY to XrayEngine(),
    )

    fun of(core: CoreType): CoreEngine = engines.getValue(core)
}
