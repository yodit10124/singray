package com.duocore.app.core

import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.RoutePrefixIterator
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState

/**
 * libbox 的 Android 平台接口实现（最小可用集）：
 *  - openTun：按 sing-box 给的 TunOptions 用 VpnService.Builder 建 TUN
 *  - autoDetectInterfaceControl：protect 核心 socket，防回环
 * 其余能力（shell / bridge / neighbor / 通知）本客户端不用，明确报不支持，
 * 让核心走它自己的默认路径。
 */
class SingBoxPlatform(private val host: VpnHost) : PlatformInterface {

    private var tun: ParcelFileDescriptor? = null

    fun closeTun() {
        runCatching { tun?.close() }
        tun = null
    }

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        host.protectSocket(fd)
    }

    override fun openTun(options: TunOptions): Int {
        if (VpnService.prepare(host.vpnService) != null) {
            error("android: missing vpn permission")
        }
        val builder = host.vpnService.Builder()
            .setSession("singray")
            .setMtu(options.mtu)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }
        options.inet4Address.forEachPrefix { address, prefix ->
            builder.addAddress(address, prefix)
        }
        options.inet6Address.forEachPrefix { address, prefix ->
            builder.addAddress(address, prefix)
        }
        if (options.autoRoute) {
            options.inet4RouteAddress.forEachPrefix { address, prefix ->
                builder.addRoute(address, prefix)
            }
            options.inet6RouteAddress.forEachPrefix { address, prefix ->
                builder.addRoute(address, prefix)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                options.inet4RouteExcludeAddress.forEachPrefix { address, prefix ->
                    builder.excludeRoute(
                        android.net.IpPrefix(
                            java.net.InetAddress.getByName(address), prefix
                        )
                    )
                }
                options.inet6RouteExcludeAddress.forEachPrefix { address, prefix ->
                    builder.excludeRoute(
                        android.net.IpPrefix(
                            java.net.InetAddress.getByName(address), prefix
                        )
                    )
                }
            }
            runCatching { options.dnsServerAddress.forEachString { builder.addDnsServer(it) } }
        }
        val includePackages = options.includePackage.toList()
        val excludePackages = options.excludePackage.toList()
        if (includePackages.isNotEmpty()) {
            includePackages.forEach { pkg ->
                runCatching { builder.addAllowedApplication(pkg) }
            }
        } else {
            // 本应用不进 TUN，避免核心流量回环；配置里另有排除包一并加上
            runCatching {
                builder.addDisallowedApplication(host.vpnService.packageName)
            }
            excludePackages.forEach { pkg ->
                runCatching { builder.addDisallowedApplication(pkg) }
            }
        }
        val established = builder.establish()
            ?: error("android: establish VPN failed")
        tun = established
        return established.fd
    }

    override fun localDNSTransport(): LocalDNSTransport? = null

    override fun getInterfaces(): NetworkInterfaceIterator {
        val interfaces = mutableListOf<NetworkInterface>()
        runCatching {
            val enumeration = java.net.NetworkInterface.getNetworkInterfaces()
            while (enumeration.hasMoreElements()) {
                val ni = enumeration.nextElement()
                if (!ni.isUp) continue
                interfaces += NetworkInterface().apply {
                    index = ni.index
                    mtu = runCatching { ni.mtu }.getOrDefault(1500)
                    name = ni.name
                    addresses = StringListIterator(
                        ni.interfaceAddresses.mapNotNull { ia ->
                            ia.address?.hostAddress?.let { "$it/${ia.networkPrefixLength}" }
                        }
                    )
                    flags = 0
                    type = 0
                }
            }
        }
        val iterator = interfaces.iterator()
        return object : NetworkInterfaceIterator {
            override fun hasNext(): Boolean = iterator.hasNext()
            override fun next(): NetworkInterface = iterator.next()
        }
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner = error("findConnectionOwner not supported")

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {}
    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {}
    override fun startNeighborMonitor(listener: NeighborUpdateListener) {
        error("neighbor monitor not supported")
    }
    override fun closeNeighborMonitor(listener: NeighborUpdateListener) {}
    override fun registerMyInterface(name: String) {}
    override fun clearDNSCache() {}
    override fun readWIFIState(): WIFIState? = null
    override fun includeAllNetworks(): Boolean = false
    override fun underNetworkExtension(): Boolean = false
    override fun underAppStore(): Boolean = false
    override fun tailscaleHostname(): String = ""
    override fun sendNotification(notification: Notification) {}
    override fun cancelNotification(identifier: String, typeID: Int) {}
    override fun usePlatformBridge(): Boolean = false
    override fun createBridge(options: BridgeOptions): BridgeSession =
        error("bridge not supported")
    override fun usePlatformShell(): Boolean = false
    override fun checkPlatformShell() {
        error("shell not supported")
    }
    override fun lookupUser(username: String): PlatformUser =
        error("lookupUser not supported")
    override fun lookupSFTPServer(): String = error("sftp not supported")
    override fun readSystemSSHHostKey(): String = error("ssh host key not supported")
    override fun openShellSession(
        user: PlatformUser,
        command: String,
        environ: StringIterator,
        term: String,
        columns: Int,
        rows: Int,
    ): ShellSession = error("shell not supported")

    private fun RoutePrefixIterator.forEachPrefix(action: (String, Int) -> Unit) {
        while (hasNext()) {
            val prefix = next()
            action(prefix.address(), prefix.prefix())
        }
    }

    private fun StringIterator.forEachString(action: (String) -> Unit) {
        while (hasNext()) action(next())
    }

    private fun StringIterator.toList(): List<String> {
        val list = mutableListOf<String>()
        forEachString { list += it }
        return list
    }
}

class StringListIterator(private val values: List<String>) : StringIterator {
    private var index = 0
    override fun hasNext(): Boolean = index < values.size
    override fun len(): Int = values.size
    override fun next(): String = values[index++]
}
