package com.duocore.app.model

import java.util.UUID

/** 两个核心。每个节点单独记住自己用哪个核心，互不影响。 */
enum class CoreType(val label: String) {
    SING_BOX("sing-box"),
    XRAY("Xray");

    companion object {
        fun fromName(name: String?): CoreType? = entries.firstOrNull { it.name == name }
    }
}

enum class Protocol(val label: String) {
    VLESS("VLESS"),
    VMESS("VMess"),
    TROJAN("Trojan"),
    SHADOWSOCKS("Shadowsocks"),
    SOCKS("SOCKS"),
    HTTP("HTTP"),
    WIREGUARD("WireGuard"),
    HYSTERIA("Hysteria"),
    HYSTERIA2("Hysteria2"),
    TUIC("TUIC"),
    SHADOWTLS("ShadowTLS"),
    ANYTLS("AnyTLS"),
    NAIVE("NaiveProxy"),
    SSH("SSH");

    companion object {
        fun fromSingBoxType(type: String): Protocol? = when (type.lowercase()) {
            "vless" -> VLESS
            "vmess" -> VMESS
            "trojan" -> TROJAN
            "shadowsocks" -> SHADOWSOCKS
            "socks" -> SOCKS
            "http" -> HTTP
            "wireguard" -> WIREGUARD
            "hysteria" -> HYSTERIA
            "hysteria2" -> HYSTERIA2
            "tuic" -> TUIC
            "shadowtls" -> SHADOWTLS
            "anytls" -> ANYTLS
            "naive" -> NAIVE
            "ssh" -> SSH
            else -> null
        }

        fun fromXrayProtocol(protocol: String): Protocol? = when (protocol.lowercase()) {
            "vless" -> VLESS
            "vmess" -> VMESS
            "trojan" -> TROJAN
            "shadowsocks" -> SHADOWSOCKS
            "socks" -> SOCKS
            "http" -> HTTP
            "wireguard" -> WIREGUARD
            // Xray 现在的 hysteria outbound 是 Hysteria2
            "hysteria", "hysteria2" -> HYSTERIA2
            else -> null
        }
    }
}

/** 订阅来源格式，决定节点默认核心与更新时用的 UA。 */
enum class SourceFormat(val label: String) {
    SING_BOX_JSON("sing-box"),
    XRAY_JSON("Xray"),
    SHARE_LINKS("通用链接"),
    CLASH_YAML("Clash"),
    MANUAL("手动");

    val defaultCore: CoreType
        get() = if (this == XRAY_JSON) CoreType.XRAY else CoreType.SING_BOX
}

/**
 * 统一节点模型：不管订阅是 sing-box JSON、Xray JSON 还是分享链接，
 * 都先归一成这个结构，启动时再按所选核心生成对应配置。
 */
data class ProxyNode(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val protocol: Protocol,
    val server: String,
    val port: Int,
    /** UUID / 密码，按协议解释 */
    val credential: String = "",
    val username: String = "",
    /** Shadowsocks 加密方式 / VMess security */
    val method: String = "",
    val flow: String = "",
    /** tcp / ws / grpc / httpupgrade / h2 / xhttp / mkcp / quic */
    val network: String = "tcp",
    /** none / tls / reality */
    val security: String = "none",
    val sni: String = "",
    val host: String = "",
    val path: String = "",
    val serviceName: String = "",
    val fingerprint: String = "",
    val publicKey: String = "",
    val shortId: String = "",
    val alpn: String = "",
    val allowInsecure: Boolean = false,
    val obfs: String = "",
    val obfsPassword: String = "",
    val congestionControl: String = "",
    val udpRelayMode: String = "",
    val plugin: String = "",
    val pluginOpts: String = "",
    // WireGuard
    val privateKey: String = "",
    val peerPublicKey: String = "",
    val localAddress: String = "",
    val reserved: String = "",
    /** 解析时没归一的原始参数，生成配置时透传 */
    val extras: Map<String, String> = emptyMap(),
    val subscriptionId: String? = null,
    val sourceFormat: SourceFormat = SourceFormat.MANUAL,
    /** 用户为这个节点单独选的核心；null = 用来源默认 */
    val preferredCore: CoreType? = null,
    val latencyMs: Int? = null,
) {
    val allowedCores: Set<CoreType> get() = CoreCompatibility.allowedCores(this)

    /** 是否被锁定在某一个核心（另一个核心不支持） */
    val isCoreLocked: Boolean get() = allowedCores.size == 1

    val lockedReason: String? get() = CoreCompatibility.lockedReason(this)

    /** 实际生效的核心：用户选择优先，但不允许越过锁定 */
    val effectiveCore: CoreType
        get() = CoreCompatibility.resolve(this, preferredCore)

    fun withCore(core: CoreType): ProxyNode {
        require(core in allowedCores) {
            "${protocol.label} 节点不支持 ${core.label}：${lockedReason ?: ""}"
        }
        return copy(preferredCore = core)
    }
}

data class Subscription(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String,
    /** AUTO / SING_BOX / XRAY：决定请求 UA，让机场返回对应格式 */
    val formatPreference: String = "AUTO",
    val detectedFormat: SourceFormat? = null,
    val nodeCount: Int = 0,
    val updatedAt: Long = 0L,
    val userInfo: String = "",
)

enum class RoutingMode(val label: String) {
    RULE("规则"),
    GLOBAL("全局"),
    DIRECT("直连"),
}
