package com.duocore.app.core

import com.duocore.app.model.CoreType
import com.duocore.app.model.Protocol
import com.duocore.app.model.ProxyNode
import com.duocore.app.model.RoutingMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * 同一个统一节点，按所选核心生成对应配置。
 * 这是「单独节点切换核心」的落点：切换只换生成器，节点数据不动。
 */
object ConfigBuilders {

    private val pretty = Json { prettyPrint = true }

    fun build(node: ProxyNode, core: CoreType, mode: RoutingMode): String =
        when (core) {
            CoreType.SING_BOX -> pretty.encodeToString(
                JsonObject.serializer(), singBoxConfig(node, mode)
            )
            CoreType.XRAY -> pretty.encodeToString(
                JsonObject.serializer(), xrayConfig(node, mode)
            )
        }

    // ---------------- sing-box ----------------

    fun singBoxConfig(node: ProxyNode, mode: RoutingMode): JsonObject = buildJsonObject {
        putJsonObject("log") {
            put("level", "info")
            put("timestamp", true)
        }
        putJsonObject("dns") {
            putJsonArray("servers") {
                add(buildJsonObject {
                    put("type", "https")
                    put("tag", "remote")
                    put("server", "1.1.1.1")
                    put("detour", "proxy")
                })
                add(buildJsonObject {
                    put("type", "udp")
                    put("tag", "local")
                    put("server", "223.5.5.5")
                })
            }
            if (mode == RoutingMode.RULE) {
                putJsonArray("rules") {
                    add(buildJsonObject {
                        put("rule_set", "geosite-cn")
                        put("action", "route")
                        put("server", "local")
                    })
                }
            }
            put("final", if (mode == RoutingMode.DIRECT) "local" else "remote")
            put("strategy", "prefer_ipv4")
        }
        putJsonArray("inbounds") {
            add(buildJsonObject {
                put("type", "tun")
                put("tag", "tun-in")
                putJsonArray("address") {
                    add("172.19.0.1/30")
                    add("fdfe:dcba:9876::1/126")
                }
                put("auto_route", true)
                put("strict_route", true)
                put("stack", "mixed")
            })
            add(buildJsonObject {
                put("type", "mixed")
                put("tag", "mixed-in")
                put("listen", "127.0.0.1")
                put("listen_port", 2080)
            })
        }
        if (node.protocol == Protocol.WIREGUARD) {
            putJsonArray("endpoints") {
                add(buildJsonObject {
                    put("type", "wireguard")
                    put("tag", "proxy")
                    put("mtu", 1408)
                    putJsonArray("address") {
                        node.localAddress.split(",").map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .ifEmpty { listOf("172.16.0.2/32") }
                            .forEach { add(it) }
                    }
                    put("private_key", node.privateKey)
                    putJsonArray("peers") {
                        add(buildJsonObject {
                            put("address", node.server)
                            put("port", node.port)
                            put("public_key", node.peerPublicKey)
                            putJsonArray("allowed_ips") {
                                add("0.0.0.0/0")
                                add("::/0")
                            }
                            put("persistent_keepalive_interval", 25)
                        })
                    }
                })
            }
        }
        putJsonArray("outbounds") {
            if (node.protocol != Protocol.WIREGUARD) add(singBoxOutbound(node))
            add(buildJsonObject {
                put("type", "direct")
                put("tag", "direct")
            })
        }
        putJsonObject("route") {
            put("auto_detect_interface", true)
            put("default_domain_resolver", "local")
            put(
                "final", when (mode) {
                    RoutingMode.GLOBAL, RoutingMode.RULE -> "proxy"
                    RoutingMode.DIRECT -> "direct"
                }
            )
            if (mode == RoutingMode.RULE) {
                // 国内域名/IP 直连的规则集，经代理下载并缓存
                putJsonArray("rule_set") {
                    add(buildJsonObject {
                        put("tag", "geoip-cn")
                        put("type", "remote")
                        put("format", "binary")
                        put(
                            "url",
                            "https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-cn.srs"
                        )
                        put("download_detour", "proxy")
                        put("update_interval", "1d")
                    })
                    add(buildJsonObject {
                        put("tag", "geosite-cn")
                        put("type", "remote")
                        put("format", "binary")
                        put(
                            "url",
                            "https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-cn.srs"
                        )
                        put("download_detour", "proxy")
                        put("update_interval", "1d")
                    })
                }
            }
            putJsonArray("rules") {
                add(buildJsonObject {
                    put("action", "sniff")
                })
                add(buildJsonObject {
                    put("protocol", "dns")
                    put("action", "hijack-dns")
                })
                if (mode != RoutingMode.GLOBAL) {
                    add(buildJsonObject {
                        put("ip_is_private", true)
                        put("outbound", "direct")
                    })
                }
                if (mode == RoutingMode.RULE) {
                    add(buildJsonObject {
                        putJsonArray("rule_set") {
                            add("geoip-cn")
                            add("geosite-cn")
                        }
                        put("action", "route")
                        put("outbound", "direct")
                    })
                }
            }
        }
    }

    private fun singBoxOutbound(node: ProxyNode): JsonObject = buildJsonObject {
        put(
            "type", when (node.protocol) {
                Protocol.SHADOWSOCKS -> "shadowsocks"
                Protocol.HYSTERIA2 -> "hysteria2"
                Protocol.NAIVE -> "naive"
                else -> node.protocol.name.lowercase()
            }
        )
        put("tag", "proxy")
        put("server", node.server)
        put("server_port", node.port)
        when (node.protocol) {
            Protocol.VLESS, Protocol.VMESS -> {
                put("uuid", node.credential)
                if (node.flow.isNotBlank()) put("flow", node.flow)
                if (node.protocol == Protocol.VMESS) {
                    put("security", node.method.ifBlank { "auto" })
                    put("alter_id", 0)
                }
                put("packet_encoding", "xudp")
            }
            Protocol.TROJAN, Protocol.HYSTERIA, Protocol.HYSTERIA2,
            Protocol.ANYTLS, Protocol.SHADOWTLS,
            -> put("password", node.credential)
            Protocol.TUIC -> {
                put("uuid", node.username)
                put("password", node.credential)
                if (node.congestionControl.isNotBlank()) {
                    put("congestion_control", node.congestionControl)
                }
                if (node.udpRelayMode.isNotBlank()) {
                    put("udp_relay_mode", node.udpRelayMode)
                }
            }
            Protocol.SHADOWSOCKS -> {
                put("method", node.method.ifBlank { "aes-256-gcm" })
                put("password", node.credential)
                if (node.plugin.isNotBlank()) {
                    put("plugin", node.plugin)
                    if (node.pluginOpts.isNotBlank()) put("plugin_opts", node.pluginOpts)
                }
            }
            Protocol.SOCKS -> {
                put("version", "5")
                if (node.username.isNotBlank()) put("username", node.username)
                if (node.credential.isNotBlank()) put("password", node.credential)
            }
            Protocol.HTTP, Protocol.NAIVE, Protocol.SSH -> {
                if (node.username.isNotBlank()) put("username", node.username)
                if (node.credential.isNotBlank()) put("password", node.credential)
            }
            Protocol.WIREGUARD -> Unit
        }
        if (node.protocol == Protocol.HYSTERIA2 && node.obfs.isNotBlank()) {
            putJsonObject("obfs") {
                put("type", node.obfs)
                put("password", node.obfsPassword)
            }
        }
        if (node.security == "tls" || node.security == "reality") {
            putJsonObject("tls") {
                put("enabled", true)
                put("server_name", node.sni.ifBlank { node.server })
                if (node.allowInsecure) put("insecure", true)
                if (node.alpn.isNotBlank()) {
                    putJsonArray("alpn") {
                        node.alpn.split(",").map { it.trim() }.forEach { add(it) }
                    }
                }
                if (node.fingerprint.isNotBlank()) {
                    putJsonObject("utls") {
                        put("enabled", true)
                        put("fingerprint", node.fingerprint)
                    }
                }
                if (node.security == "reality") {
                    putJsonObject("reality") {
                        put("enabled", true)
                        put("public_key", node.publicKey)
                        put("short_id", node.shortId)
                    }
                }
            }
        }
        val network = node.network.lowercase()
        if (network !in setOf("tcp", "raw", "")) {
            putJsonObject("transport") {
                put(
                    "type", when (network) {
                        "ws" -> "ws"
                        "grpc" -> "grpc"
                        "httpupgrade" -> "httpupgrade"
                        "h2", "http" -> "http"
                        "quic" -> "quic"
                        else -> network
                    }
                )
                if (node.path.isNotBlank()) put("path", node.path)
                if (node.serviceName.isNotBlank()) put("service_name", node.serviceName)
                if (node.host.isNotBlank()) {
                    if (network == "ws") {
                        putJsonObject("headers") { put("Host", node.host) }
                    } else {
                        putJsonArray("host") { add(node.host) }
                    }
                }
            }
        }
    }

    // ---------------- Xray ----------------

    fun xrayConfig(node: ProxyNode, mode: RoutingMode): JsonObject = buildJsonObject {
        putJsonObject("log") { put("loglevel", "warning") }
        putJsonObject("dns") {
            putJsonArray("servers") {
                if (mode == RoutingMode.RULE) {
                    add(buildJsonObject {
                        put("address", "223.5.5.5")
                        putJsonArray("domains") { add("geosite:cn") }
                        putJsonArray("expectIPs") { add("geoip:cn") }
                    })
                }
                add("https://1.1.1.1/dns-query")
                if (mode != RoutingMode.RULE) add("223.5.5.5")
            }
            put("queryStrategy", "UseIPv4")
        }
        // Xray 以子进程跑 socks 入站，TUN 流量经 hev-socks5-tunnel 转进来
        // （见 XrayEngine）；http 入站保留给本机应用手动走代理。
        putJsonArray("inbounds") {
            add(buildJsonObject {
                put("tag", "socks-in")
                put("port", 10808)
                put("listen", "127.0.0.1")
                put("protocol", "socks")
                putJsonObject("settings") {
                    put("auth", "noauth")
                    put("udp", true)
                }
                putJsonObject("sniffing") {
                    put("enabled", true)
                    putJsonArray("destOverride") {
                        add("http")
                        add("tls")
                        add("quic")
                    }
                }
            })
            add(buildJsonObject {
                put("tag", "http-in")
                put("port", 10809)
                put("listen", "127.0.0.1")
                put("protocol", "http")
            })
        }
        putJsonArray("outbounds") {
            add(xrayOutbound(node))
            add(buildJsonObject {
                put("tag", "direct")
                put("protocol", "freedom")
            })
            add(buildJsonObject {
                put("tag", "block")
                put("protocol", "blackhole")
            })
            add(buildJsonObject {
                put("tag", "dns-out")
                put("protocol", "dns")
            })
        }
        putJsonObject("routing") {
            put("domainStrategy", "IPIfNonMatch")
            putJsonArray("rules") {
                // DNS 查询交给 Xray 的 dns 模块处理
                add(buildJsonObject {
                    put("type", "field")
                    put("outboundTag", "dns-out")
                    put("port", "53")
                })
                if (mode == RoutingMode.DIRECT) {
                    add(buildJsonObject {
                        put("type", "field")
                        put("outboundTag", "direct")
                        put("network", "tcp,udp")
                    })
                } else if (mode == RoutingMode.RULE) {
                    add(buildJsonObject {
                        put("type", "field")
                        put("outboundTag", "direct")
                        putJsonArray("domain") { add("geosite:cn") }
                    })
                    add(buildJsonObject {
                        put("type", "field")
                        put("outboundTag", "direct")
                        putJsonArray("ip") {
                            add("geoip:private")
                            add("geoip:cn")
                        }
                    })
                }
            }
        }
    }

    private fun xrayOutbound(node: ProxyNode): JsonObject = buildJsonObject {
        put("tag", "proxy")
        put(
            "protocol", when (node.protocol) {
                Protocol.SHADOWSOCKS -> "shadowsocks"
                Protocol.HYSTERIA2 -> "hysteria"
                else -> node.protocol.name.lowercase()
            }
        )
        // Xray 26.12.22 起删除嵌套 vnext/servers，统一扁平 settings
        putJsonObject("settings") {
            when (node.protocol) {
                Protocol.VLESS -> {
                    put("address", node.server)
                    put("port", node.port)
                    put("id", node.credential)
                    put("encryption", "none")
                    if (node.flow.isNotBlank()) put("flow", node.flow)
                }
                Protocol.VMESS -> {
                    put("address", node.server)
                    put("port", node.port)
                    put("id", node.credential)
                    put("alterId", 0)
                    put("security", node.method.ifBlank { "auto" })
                }
                Protocol.TROJAN -> {
                    put("address", node.server)
                    put("port", node.port)
                    put("password", node.credential)
                    if (node.flow.isNotBlank()) put("flow", node.flow)
                }
                Protocol.SHADOWSOCKS -> {
                    put("address", node.server)
                    put("port", node.port)
                    put("method", node.method.ifBlank { "aes-256-gcm" })
                    put("password", node.credential)
                }
                Protocol.SOCKS, Protocol.HTTP -> {
                    put("address", node.server)
                    put("port", node.port)
                    if (node.username.isNotBlank()) put("user", node.username)
                    if (node.credential.isNotBlank()) put("pass", node.credential)
                }
                Protocol.WIREGUARD -> {
                    put("secretKey", node.privateKey)
                    putJsonArray("address") {
                        node.localAddress.split(",").map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .ifEmpty { listOf("172.16.0.2/32") }
                            .forEach { add(it) }
                    }
                    putJsonArray("peers") {
                        add(buildJsonObject {
                            put("publicKey", node.peerPublicKey)
                            put("endpoint", "${node.server}:${node.port}")
                            putJsonArray("allowedIPs") {
                                add("0.0.0.0/0")
                                add("::/0")
                            }
                            put("keepAlive", 25)
                        })
                    }
                    put("mtu", 1408)
                }
                Protocol.HYSTERIA2 -> {
                    put("version", 2)
                    put("address", node.server)
                    put("port", node.port)
                    put("auth", node.credential)
                }
                else -> Unit // 被锁定到 sing-box 的协议不会走到这里
            }
        }
        if (node.protocol !in setOf(Protocol.WIREGUARD)) {
            putJsonObject("streamSettings") {
                val network = node.network.lowercase().ifBlank { "tcp" }
                put(
                    "network", when (network) {
                        "tcp" -> "raw"
                        "splithttp" -> "xhttp"
                        else -> network
                    }
                )
                put("security", node.security.ifBlank { "none" })
                if (node.security == "tls") {
                    putJsonObject("tlsSettings") {
                        put("serverName", node.sni.ifBlank { node.server })
                        if (node.allowInsecure) put("allowInsecure", true)
                        if (node.fingerprint.isNotBlank()) {
                            put("fingerprint", node.fingerprint)
                        }
                        if (node.alpn.isNotBlank()) {
                            putJsonArray("alpn") {
                                node.alpn.split(",").map { it.trim() }.forEach { add(it) }
                            }
                        }
                    }
                }
                if (node.security == "reality") {
                    putJsonObject("realitySettings") {
                        put("serverName", node.sni.ifBlank { node.server })
                        put("fingerprint", node.fingerprint.ifBlank { "chrome" })
                        put("publicKey", node.publicKey)
                        put("shortId", node.shortId)
                        put("spiderX", "/")
                    }
                }
                when (network) {
                    "ws" -> putJsonObject("wsSettings") {
                        put("path", node.path.ifBlank { "/" })
                        if (node.host.isNotBlank()) {
                            putJsonObject("headers") { put("Host", node.host) }
                        }
                    }
                    "grpc" -> putJsonObject("grpcSettings") {
                        put("serviceName", node.serviceName)
                        put("multiMode", false)
                    }
                    "xhttp", "splithttp" -> putJsonObject("xhttpSettings") {
                        put("path", node.path.ifBlank { "/" })
                        if (node.host.isNotBlank()) put("host", node.host)
                        put("mode", node.extras["mode"] ?: "auto")
                    }
                    "httpupgrade" -> putJsonObject("httpupgradeSettings") {
                        put("path", node.path.ifBlank { "/" })
                        if (node.host.isNotBlank()) put("host", node.host)
                    }
                    "mkcp", "kcp" -> putJsonObject("kcpSettings") {
                        put("mtu", 1350)
                        put("tti", 50)
                    }
                }
                if (node.protocol == Protocol.HYSTERIA2 && node.obfs.isNotBlank()) {
                    putJsonObject("hysteriaSettings") {
                        put("version", 2)
                        put("auth", node.credential)
                    }
                }
            }
        }
    }
}
