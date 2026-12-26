package com.duocore.app.core

import android.content.Context
import com.duocore.app.model.CoreType

/**
 * 核心引擎抽象。UI 与配置生成不关心核心怎么跑，
 * 只把生成好的 JSON + TUN fd 交给对应引擎。
 */
interface CoreEngine {
    val core: CoreType

    /** 核心 AAR 是否已打包进 APK */
    fun isBundled(context: Context): Boolean

    fun version(context: Context): String

    /**
     * @param configJson ConfigBuilders 生成的配置
     * @param tunFd VpnService 建立的 TUN 文件描述符（sing-box 直接接管；
     *              Xray 走 tun2socks 转 socks 入站）
     * @param protect VpnService.protect，防止核心自身流量进 TUN 成环
     */
    fun start(
        context: Context,
        configJson: String,
        tunFd: Int,
        protect: (Int) -> Boolean,
    )

    fun stop()
}

class CoreNotBundledException(core: CoreType) : IllegalStateException(
    "${core.label} 核心未打包：把对应 AAR 放到 app/libs 并在 app/build.gradle.kts " +
        "取消注释后重新构建。界面、订阅解析与配置生成不受影响。"
)

/**
 * sing-box 引擎：通过反射调用 libbox（SagerNet gomobile 产物），
 * 这样工程在没有 AAR 时也能编译、跑界面与解析逻辑。
 * 接入真核心时把 libbox.aar 放进 app/libs 即可，这里无需改代码路径之外的东西；
 * PlatformInterface 的实现（openTun / protect / 日志）建议按 sing-box for Android
 * 官方客户端的做法补齐，见 README「接入真核心」。
 */
class SingBoxEngine : CoreEngine {
    override val core = CoreType.SING_BOX
    private var service: Any? = null

    override fun isBundled(context: Context): Boolean =
        runCatching { Class.forName("io.nekohasekai.libbox.Libbox") }.isSuccess

    override fun version(context: Context): String {
        if (!isBundled(context)) return "未打包"
        return runCatching {
            val libbox = Class.forName("io.nekohasekai.libbox.Libbox")
            libbox.getMethod("version").invoke(null) as? String ?: "libbox"
        }.getOrDefault("libbox")
    }

    override fun start(
        context: Context,
        configJson: String,
        tunFd: Int,
        protect: (Int) -> Boolean,
    ) {
        if (!isBundled(context)) throw CoreNotBundledException(core)
        // 真核心接入点：
        //   Libbox.setup(SetupOptions().apply { basePath = ...; workingPath = ... })
        //   val platform = DuoPlatformInterface(context, tunFd, protect)
        //   service = Libbox.newService(configJson, platform).also { it.start() }
        throw CoreNotBundledException(core)
    }

    override fun stop() {
        runCatching {
            service?.javaClass?.getMethod("close")?.invoke(service)
        }
        service = null
    }
}

/**
 * Xray 引擎：通过反射调用 AndroidLibXrayLite 的 libv2ray。
 * Xray 不直接接管 TUN，DuoVpnService 会把 TUN 经 tun2socks 转到
 * 配置里的 socks 入站（127.0.0.1:10808）。
 */
class XrayEngine : CoreEngine {
    override val core = CoreType.XRAY
    private var point: Any? = null

    override fun isBundled(context: Context): Boolean =
        runCatching { Class.forName("libv2ray.Libv2ray") }.isSuccess

    override fun version(context: Context): String {
        if (!isBundled(context)) return "未打包"
        return runCatching {
            val lib = Class.forName("libv2ray.Libv2ray")
            lib.getMethod("checkVersionX").invoke(null) as? String ?: "Xray"
        }.getOrDefault("Xray")
    }

    override fun start(
        context: Context,
        configJson: String,
        tunFd: Int,
        protect: (Int) -> Boolean,
    ) {
        if (!isBundled(context)) throw CoreNotBundledException(core)
        // 真核心接入点（与 v2rayNG 相同）：
        //   val support = object : V2RayVPNServiceSupportsSet {
        //       override fun protect(fd: Long): Boolean = protect(fd.toInt())
        //       ...
        //   }
        //   point = Libv2ray.newV2RayPoint(support, false).apply {
        //       configureFileContent = configJson
        //       runLoop(false)
        //   }
        throw CoreNotBundledException(core)
    }

    override fun stop() {
        runCatching {
            point?.javaClass?.getMethod("stopLoop")?.invoke(point)
        }
        point = null
    }
}

object CoreEngines {
    private val engines: Map<CoreType, CoreEngine> = mapOf(
        CoreType.SING_BOX to SingBoxEngine(),
        CoreType.XRAY to XrayEngine(),
    )

    fun of(core: CoreType): CoreEngine = engines.getValue(core)
}
