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
import hev.htproxy.TProxyService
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
 * Xray 引擎：官方 Android 二进制子进程 + hev-socks5-tunnel。
 *
 * 为什么不用 libv2ray.aar：它和 libbox.aar 都是 gomobile 产物，
 * 都带 go.Seq / go.Universe 等类，放同一 APK 会 Duplicate class，
 * 且两份字节码不完全一致，不能简单删一份。
 * 所以 Xray 以 libxray.so 形式打包（jniLibs，安装时解到 nativeLibraryDir），
 * 作为子进程跑 socks 入站，TUN 流量经 hev 转发进来。
 * 本应用已被排除在 VPN 之外，子进程同 uid，核心流量不会进 TUN 成环。
 */
class XrayEngine : CoreEngine {
    override val core = CoreType.XRAY
    private var process: Process? = null
    private var tun: ParcelFileDescriptor? = null

    override fun version(context: Context): String {
        val binary = xrayBinary(context)
        if (!binary.exists()) return "Xray（未打包）"
        return runCatching {
            val proc = ProcessBuilder(binary.absolutePath, "version")
                .redirectErrorStream(true).start()
            val output = proc.inputStream.bufferedReader().readText()
            proc.waitFor()
            output.lineSequence().firstOrNull()?.trim() ?: "Xray"
        }.getOrDefault("Xray")
    }

    override fun start(context: Context, configJson: String, host: VpnHost) {
        val binary = xrayBinary(context)
        check(binary.exists()) { "Xray 二进制未打包：${binary.absolutePath}" }
        val dir = File(context.filesDir, "xray").apply { mkdirs() }
        val configFile = File(dir, "config.json").apply { writeText(configJson) }
        extractGeoAssets(context, dir)

        val logFile = File(dir, "xray.log")
        val proc = try {
            ProcessBuilder(
            binary.absolutePath, "run", "-c", configFile.absolutePath
        )
            .directory(dir)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile))
            .apply {
                environment()["XRAY_LOCATION_ASSET"] = dir.absolutePath
            }
            .start()
        } catch (e: Exception) {
            error(
                "Xray 二进制执行失败：${e.message}" +
                    "（exists=${binary.exists()} canExecute=${binary.canExecute()} " +
                    "path=${binary.absolutePath}）"
            )
        }
        process = proc
        // 给核心一点启动时间，提前退出就把日志尾巴报出来
        Thread.sleep(600)
        if (!proc.isAlive) {
            val tail = runCatching {
                logFile.readLines().takeLast(5).joinToString("\n")
            }.getOrDefault("")
            error("Xray 启动失败：$tail")
        }

        val tunFd = host.establishTun()
            ?: error("VPN TUN 建立失败（权限被拒或已被其他 VPN 占用）")
        tun = tunFd
        val hevConfig = File(dir, "hev.yml").apply {
            writeText(
                """
                tunnel:
                  mtu: 9000
                  ipv4: 172.19.0.1
                  ipv6: 'fdfe:dcba:9876::1'
                  icmp: 'reply'
                socks5:
                  port: 10808
                  address: 127.0.0.1
                  udp: 'udp'
                misc:
                  log-level: warn
                """.trimIndent()
            )
        }
        check(TProxyService.TProxyStartService(hevConfig.absolutePath, tunFd.fd)) {
            "hev tun2socks 启动失败"
        }
    }

    override fun stop() {
        runCatching { TProxyService.TProxyStopService() }
        runCatching { process?.destroy() }
        process = null
        runCatching { tun?.close() }
        tun = null
    }

    private fun xrayBinary(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, "libxray.so")

    private fun extractGeoAssets(context: Context, dir: File) {
        for (name in listOf("geoip.dat", "geosite.dat")) {
            val target = File(dir, name)
            if (!target.exists()) {
                runCatching {
                    context.assets.open(name).use { input ->
                        target.outputStream().use { input.copyTo(it) }
                    }
                }
            }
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
