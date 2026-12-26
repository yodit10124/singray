package com.duocore.app.model

/**
 * 核心兼容矩阵 —— 决定每个节点能不能切换核心。
 *
 * 规则分三层，任一层命中就锁定：
 *  1. 协议层：TUIC / AnyTLS / ShadowTLS / Naive / Hysteria(v1) / SSH 只有 sing-box；
 *     Hysteria2 现在两个核心都有，可以自由切换。
 *  2. 传输层：xhttp(SplitHTTP) / mKCP 只有 Xray；v2ray QUIC 传输只有 sing-box。
 *  3. 特性层：Shadowsocks plugin（obfs / v2ray-plugin）只有 sing-box。
 */
object CoreCompatibility {

    private val singBoxProtocols: Set<Protocol> = Protocol.entries.toSet()

    private val xrayProtocols: Set<Protocol> = setOf(
        Protocol.VLESS,
        Protocol.VMESS,
        Protocol.TROJAN,
        Protocol.SHADOWSOCKS,
        Protocol.SOCKS,
        Protocol.HTTP,
        Protocol.WIREGUARD,
        Protocol.HYSTERIA2,
    )

    private val xrayOnlyNetworks = setOf("xhttp", "splithttp", "mkcp", "kcp")
    private val singBoxOnlyNetworks = setOf("quic")

    fun allowedCores(node: ProxyNode): Set<CoreType> {
        var allowed = mutableSetOf<CoreType>()
        if (node.protocol in singBoxProtocols) allowed += CoreType.SING_BOX
        if (node.protocol in xrayProtocols) allowed += CoreType.XRAY

        when (node.network.lowercase()) {
            in xrayOnlyNetworks -> allowed = mutableSetOf(CoreType.XRAY)
            in singBoxOnlyNetworks -> allowed = mutableSetOf(CoreType.SING_BOX)
        }
        if (node.protocol == Protocol.SHADOWSOCKS && node.plugin.isNotBlank()) {
            allowed = mutableSetOf(CoreType.SING_BOX)
        }
        // 理论上不会为空；兜底给 sing-box，避免节点不可用
        return allowed.ifEmpty { setOf(CoreType.SING_BOX) }
    }

    /** 被锁定时给用户看的原因；没锁定返回 null。 */
    fun lockedReason(node: ProxyNode): String? {
        val allowed = allowedCores(node)
        if (allowed.size > 1) return null
        val only = allowed.first()
        val other = if (only == CoreType.SING_BOX) CoreType.XRAY else CoreType.SING_BOX
        val why = when {
            node.network.lowercase() in xrayOnlyNetworks ->
                "${node.network} 传输只有 Xray 支持"
            node.network.lowercase() in singBoxOnlyNetworks ->
                "QUIC 传输只有 sing-box 支持"
            node.protocol == Protocol.SHADOWSOCKS && node.plugin.isNotBlank() ->
                "Shadowsocks plugin（${node.plugin}）只有 sing-box 支持"
            else -> "${node.protocol.label} 协议只有 ${only.label} 支持"
        }
        return "$why，已锁定 ${only.label}，不能切换到 ${other.label}"
    }

    /**
     * 解析实际核心：锁定节点无视用户选择；
     * 未锁定时用用户选择，没有选择则用订阅来源的默认核心。
     */
    fun resolve(node: ProxyNode, preferred: CoreType?): CoreType {
        val allowed = allowedCores(node)
        if (allowed.size == 1) return allowed.first()
        if (preferred != null && preferred in allowed) return preferred
        val fallback = node.sourceFormat.defaultCore
        return if (fallback in allowed) fallback else allowed.first()
    }

    fun canUse(node: ProxyNode, core: CoreType): Boolean = core in allowedCores(node)
}
