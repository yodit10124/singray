package com.duocore.app.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.duocore.app.MainActivity
import com.duocore.app.model.CoreType
import com.duocore.app.model.ProxyNode
import com.duocore.app.model.RoutingMode

/**
 * VPN 服务：按节点生效的核心分发。
 *  - sing-box：libbox 回调 openTun 建 TUN（见 SingBoxPlatform）
 *  - Xray：这里先建 TUN，fd 交给 CoreController.startLoop 的 tun 入站
 */
class DuoVpnService : VpnService(), VpnHost {

    private var engine: CoreEngine? = null
    private var xrayTun: ParcelFileDescriptor? = null

    override val vpnService: VpnService get() = this

    override fun protectSocket(fd: Int): Boolean = protect(fd)

    override fun establishTun(): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession("singray")
            .setMtu(9000)
            .addAddress("172.19.0.1", 30)
            .addAddress("fdfe:dcba:9876::1", 126)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
            .addDnsServer("1.1.1.1")
            .addDnsServer("223.5.5.5")
            .setBlocking(false)
        // 自己的流量不进 TUN，避免核心成环
        runCatching { builder.addDisallowedApplication(packageName) }
        xrayTun = builder.establish()
        return xrayTun
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpn()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val node = NodeHolder.node
                if (node != null) startVpn(node, NodeHolder.mode)
            }
        }
        return START_STICKY
    }

    private fun startVpn(node: ProxyNode, mode: RoutingMode) {
        startForeground(NOTIFICATION_ID, buildNotification(node))
        val core = node.effectiveCore
        val config = ConfigBuilders.build(node, core, mode)
        engine = CoreEngines.of(core)
        // 核心启动可能阻塞（建 TUN、拨号），放后台线程
        Thread {
            runCatching {
                engine?.start(this, config, this)
                VpnState.setRunning(true, node, core)
            }.onFailure { error ->
                VpnState.setError(error.message ?: "核心启动失败")
                stopVpn()
            }
        }.start()
    }

    private fun stopVpn() {
        runCatching { engine?.stop() }
        engine = null
        runCatching { xrayTun?.close() }
        xrayTun = null
        VpnState.setRunning(false, null, null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        stopVpn()
        super.onRevoke()
    }

    override fun onDestroy() {
        runCatching { engine?.stop() }
        runCatching { xrayTun?.close() }
        super.onDestroy()
    }

    private fun buildNotification(node: ProxyNode): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, "singray 连接", NotificationManager.IMPORTANCE_LOW
            )
        )
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("singray 已连接")
            .setContentText("${node.name} · ${node.effectiveCore.label}")
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_START = "com.duocore.app.START"
        const val ACTION_STOP = "com.duocore.app.STOP"
        private const val CHANNEL_ID = "singray_vpn"
        private const val NOTIFICATION_ID = 1
    }
}

/** Activity 与 Service 之间传当前节点，避免把整节点塞进 Intent。 */
object NodeHolder {
    @Volatile var node: ProxyNode? = null
    @Volatile var mode: RoutingMode = RoutingMode.RULE
}

object VpnState {
    @Volatile var running: Boolean = false
        private set
    @Volatile var node: ProxyNode? = null
        private set
    @Volatile var core: CoreType? = null
        private set
    @Volatile var lastError: String? = null
        private set

    private val listeners = mutableSetOf<() -> Unit>()

    fun addListener(listener: () -> Unit) { listeners += listener }
    fun removeListener(listener: () -> Unit) { listeners -= listener }

    fun setRunning(value: Boolean, node: ProxyNode?, core: CoreType?) {
        running = value
        this.node = node
        this.core = core
        if (value) lastError = null
        listeners.forEach { it() }
    }

    fun setError(message: String) {
        lastError = message
        listeners.forEach { it() }
    }
}
