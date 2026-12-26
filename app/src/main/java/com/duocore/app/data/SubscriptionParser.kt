package com.duocore.app.data

import com.duocore.app.model.Protocol
import com.duocore.app.model.ProxyNode
import com.duocore.app.model.SourceFormat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.URLDecoder
import java.util.Base64

data class ParseResult(
    val format: SourceFormat,
    val nodes: List<ProxyNode>,
    val skipped: Int = 0,
)

/**
 * 订阅解析器，自动识别四种格式：
 *  1. sing-box JSON（outbounds[] 里是 type/server/server_port，WireGuard 在 endpoints[]）
 *  2. Xray JSON（outbounds[] 里是 protocol/settings/streamSettings）
 *  3. 分享链接列表 / Base64 打包的链接列表（vless:// vmess:// trojan:// ss://
 *     hysteria2:// tuic:// anytls:// naive+https:// socks:// wireguard:// …）
 *  4. Clash YAML（proxies: 段，基础字段）
 */
object SubscriptionParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(content: String, subscriptionId: String? = null): ParseResult {
        val text = content.trim().trimStart('﻿')
        require(text.isNotEmpty()) { "订阅内容为空" }

        if (text.startsWith("{") || text.startsWith("[")) {
            return parseJson(text, subscriptionId)
        }
        if (text.contains("proxies:") && !text.contains("://")) {
            return parseClashYaml(text, subscriptionId)
        }
        // Base64 打包
        val decoded = tryBase64Decode(text)
        val linkText = if (decoded != null && decoded.contains("://")) decoded else text
        return parseLinks(linkText, subscriptionId)
    }

    // ---------- JSON：sing-box / Xray ----------

    private fun parseJson(text: String, subscriptionId: String?): ParseResult {
        val root = json.parseToJsonElement(text)
        val configs: List<JsonObject> = when (root) {
            is JsonArray -> root.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(root)
            else -> emptyList()
        }
        val nodes = mutableListOf<ProxyNode>()
        var format = SourceFormat.SING_BOX_JSON
        var skipped = 0

        for (config in configs) {
            val outbounds = (config["outbounds"] as? JsonArray).orEmpty()
            for (el in outbounds) {
                val ob = el as? JsonObject ?: continue
                when {
                    ob.containsKey("protocol") -> {
                        format = SourceFormat.XRAY_JSON
                        parseXrayOutbound(ob, subscriptionId)?.let(nodes::add) ?: skipped++
                    }
                    ob.containsKey("type") -> {
                        parseSingBoxOutbound(ob, subscriptionId)?.let(nodes::add) ?: skipped++
                    }
                    else -> skipped++
                }
            }
            // sing-box 新版 WireGuard 在 endpoints[]
            val endpoints = (config["endpoints"] as? JsonArray).orEmpty()
            for (el in endpoints) {
                val ep = el as? JsonObject ?: continue
                if (ep.str("type") == "wireguard") {
                    parseSingBoxWireGuardEndpoint(ep, subscriptionId)?.let(nodes::add) ?: skipped++
                }
            }
        }
        return ParseResult(format, nodes, skipped)
    }

    private fun parseSingBoxOutbound(ob: JsonObject, subscriptionId: String?): ProxyNode? {
        val type = ob.str("type") ?: return null
        if (type in setOf("direct", "block", "dns", "selector", "urltest")) return null
        val protocol = Protocol.fromSingBoxType(type) ?: return null
        val tls = ob["tls"] as? JsonObject
        val reality = tls?.get("reality") as? JsonObject
        val transport = ob["transport"] as? JsonObject
        val headers = transport?.get("headers") as? JsonObject
        return ProxyNode(
            name = ob.str("tag") ?: protocol.label,
            protocol = protocol,
            server = ob.str("server") ?: "",
            port = ob.int("server_port") ?: 443,
            credential = ob.str("uuid") ?: ob.str("password") ?: "",
            username = ob.str("username") ?: "",
            method = ob.str("method") ?: ob.str("security") ?: "",
            flow = ob.str("flow") ?: "",
            network = transport?.str("type") ?: "tcp",
            security = when {
                reality?.bool("enabled") == true -> "reality"
                tls?.bool("enabled") == true -> "tls"
                protocol in setOf(
                    Protocol.HYSTERIA, Protocol.HYSTERIA2, Protocol.TUIC,
                    Protocol.ANYTLS, Protocol.NAIVE, Protocol.SHADOWTLS, Protocol.TROJAN,
                ) -> "tls"
                else -> "none"
            },
            sni = tls?.str("server_name") ?: "",
            host = headers?.str("Host") ?: transport?.str("host") ?: "",
            path = transport?.str("path") ?: "",
            serviceName = transport?.str("service_name") ?: "",
            fingerprint = (tls?.get("utls") as? JsonObject)?.str("fingerprint") ?: "",
            publicKey = reality?.str("public_key") ?: "",
            shortId = reality?.str("short_id") ?: "",
            alpn = (tls?.get("alpn") as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?.joinToString(",") ?: "",
            allowInsecure = tls?.bool("insecure") ?: false,
            obfs = (ob["obfs"] as? JsonObject)?.str("type") ?: "",
            obfsPassword = (ob["obfs"] as? JsonObject)?.str("password") ?: "",
            congestionControl = ob.str("congestion_control") ?: "",
            udpRelayMode = ob.str("udp_relay_mode") ?: "",
            plugin = ob.str("plugin") ?: "",
            pluginOpts = ob.str("plugin_opts") ?: "",
            subscriptionId = subscriptionId,
            sourceFormat = SourceFormat.SING_BOX_JSON,
        )
    }

    private fun parseSingBoxWireGuardEndpoint(ep: JsonObject, subscriptionId: String?): ProxyNode? {
        val peer = ((ep["peers"] as? JsonArray)?.firstOrNull() as? JsonObject) ?: return null
        val address = (ep["address"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?.joinToString(",") ?: ""
        return ProxyNode(
            name = ep.str("tag") ?: "WireGuard",
            protocol = Protocol.WIREGUARD,
            server = peer.str("address") ?: "",
            port = peer.int("port") ?: 51820,
            privateKey = ep.str("private_key") ?: "",
            peerPublicKey = peer.str("public_key") ?: "",
            localAddress = address,
            subscriptionId = subscriptionId,
            sourceFormat = SourceFormat.SING_BOX_JSON,
        )
    }

    private fun parseXrayOutbound(ob: JsonObject, subscriptionId: String?): ProxyNode? {
        val protocolName = ob.str("protocol") ?: return null
        if (protocolName in setOf("freedom", "blackhole", "dns", "loopback")) return null
        val protocol = Protocol.fromXrayProtocol(protocolName) ?: return null
        val settings = ob["settings"] as? JsonObject ?: JsonObject(emptyMap())
        val stream = ob["streamSettings"] as? JsonObject
        val tlsSettings = stream?.get("tlsSettings") as? JsonObject
        val realitySettings = stream?.get("realitySettings") as? JsonObject
        val ws = stream?.get("wsSettings") as? JsonObject
        val grpc = stream?.get("grpcSettings") as? JsonObject
        val xhttp = stream?.get("xhttpSettings") as? JsonObject
        val httpupgrade = stream?.get("httpupgradeSettings") as? JsonObject

        var server = ""
        var port = 443
        var credential = ""
        var username = ""
        var method = ""
        var flow = ""
        var privateKey = ""
        var peerPublicKey = ""
        var localAddress = ""

        val vnext = ((settings["vnext"] as? JsonArray)?.firstOrNull() as? JsonObject)
        val serverEntry = ((settings["servers"] as? JsonArray)?.firstOrNull() as? JsonObject)
        when {
            vnext != null -> {
                server = vnext.str("address") ?: ""
                port = vnext.int("port") ?: 443
                val user = ((vnext["users"] as? JsonArray)?.firstOrNull() as? JsonObject)
                credential = user?.str("id") ?: ""
                flow = user?.str("flow") ?: ""
                method = user?.str("security") ?: ""
            }
            serverEntry != null -> {
                server = serverEntry.str("address") ?: ""
                port = serverEntry.int("port") ?: 443
                credential = serverEntry.str("password") ?: ""
                username = serverEntry.str("user") ?: serverEntry.str("username") ?: ""
                method = serverEntry.str("method") ?: ""
                flow = serverEntry.str("flow") ?: ""
            }
            protocol == Protocol.WIREGUARD -> {
                privateKey = settings.str("secretKey") ?: ""
                localAddress = (settings["address"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    ?.joinToString(",") ?: ""
                val peer = ((settings["peers"] as? JsonArray)?.firstOrNull() as? JsonObject)
                peerPublicKey = peer?.str("publicKey") ?: ""
                val endpoint = peer?.str("endpoint") ?: ""
                server = endpoint.substringBeforeLast(":").trim('[', ']')
                port = endpoint.substringAfterLast(":").toIntOrNull() ?: 51820
            }
            protocol == Protocol.HYSTERIA2 -> {
                server = settings.str("address") ?: ""
                port = settings.int("port") ?: 443
                credential = settings.str("auth") ?: settings.str("password") ?: ""
            }
            // Xray 26.12.22+ 扁平 settings：address/port/凭据直接在 settings 里
            settings.str("address") != null -> {
                server = settings.str("address") ?: ""
                port = settings.int("port") ?: 443
                credential = settings.str("id")
                    ?: settings.str("password")
                    ?: settings.str("pass")
                    ?: settings.str("auth") ?: ""
                username = settings.str("user") ?: settings.str("username") ?: ""
                method = settings.str("method") ?: settings.str("security") ?: ""
                flow = settings.str("flow") ?: ""
            }
        }

        return ProxyNode(
            name = ob.str("tag") ?: protocol.label,
            protocol = protocol,
            server = server,
            port = port,
            credential = credential,
            username = username,
            method = method,
            flow = flow,
            network = stream?.str("network") ?: "tcp",
            security = stream?.str("security") ?: "none",
            sni = tlsSettings?.str("serverName") ?: realitySettings?.str("serverName") ?: "",
            host = (ws?.get("headers") as? JsonObject)?.str("Host")
                ?: xhttp?.str("host") ?: httpupgrade?.str("host") ?: "",
            path = ws?.str("path") ?: xhttp?.str("path") ?: httpupgrade?.str("path") ?: "",
            serviceName = grpc?.str("serviceName") ?: "",
            fingerprint = tlsSettings?.str("fingerprint")
                ?: realitySettings?.str("fingerprint") ?: "",
            publicKey = realitySettings?.str("publicKey") ?: "",
            shortId = realitySettings?.str("shortId") ?: "",
            alpn = (tlsSettings?.get("alpn") as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?.joinToString(",") ?: "",
            allowInsecure = tlsSettings?.bool("allowInsecure") ?: false,
            privateKey = privateKey,
            peerPublicKey = peerPublicKey,
            localAddress = localAddress,
            subscriptionId = subscriptionId,
            sourceFormat = SourceFormat.XRAY_JSON,
        )
    }

    // ---------- 分享链接 ----------

    private fun parseLinks(text: String, subscriptionId: String?): ParseResult {
        val nodes = mutableListOf<ProxyNode>()
        var skipped = 0
        for (line in text.lineSequence()) {
            val link = line.trim()
            if (link.isEmpty() || !link.contains("://")) continue
            runCatching { parseLink(link, subscriptionId) }
                .getOrNull()?.let(nodes::add) ?: skipped++
        }
        return ParseResult(SourceFormat.SHARE_LINKS, nodes, skipped)
    }

    /**
     * 识别「导入远程配置」类链接，返回 (名称, 订阅URL)：
     *  - sing-box 官方格式 sing-box://import-remote-profile?url=<编码后的URL>#<名称>
     *  - singbox:// 同上（非官方别名，部分面板这么写）
     *  - clash:// / v2rayng:// 等 install-config?url= 形式
     *  - 裸 https:// 订阅地址
     * 不是这类链接返回 null。
     */
    fun extractRemoteProfile(text: String): Pair<String, String>? {
        val trimmed = text.trim()
        if (trimmed.contains('\n')) return null
        val lower = trimmed.lowercase()
        val importSchemes = listOf(
            "sing-box://", "singbox://", "singray://",
            "clash://", "clashmeta://", "v2rayng://", "v2rayn://", "hiddify://",
        )
        if (importSchemes.any { lower.startsWith(it) }) {
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val query = parseQuery(uri.rawQuery)
            val url = query["url"]?.let { urlDecode(it) }
                ?: trimmed.substringAfter("import/", "")
                    .substringBefore("#")
                    .takeIf { it.startsWith("http") }
                ?: return null
            if (!url.startsWith("http://") && !url.startsWith("https://")) return null
            val name = query["name"]?.let { urlDecode(it) }
                ?: uri.rawFragment?.let { urlDecode(it) }
                ?: "订阅"
            return name to url
        }
        if ((lower.startsWith("https://") || lower.startsWith("http://")) &&
            !trimmed.contains(' ')
        ) {
            return "订阅" to trimmed
        }
        return null
    }

    fun parseLink(link: String, subscriptionId: String? = null): ProxyNode? {
        // Hiddify 风格前缀：xvless:// 指定 Xray，svless:// 指定 sing-box
        // （仍受核心锁定约束，锁定的节点不会被前缀带偏）
        val lower = link.lowercase()
        if ((lower.startsWith("x") || lower.startsWith("s")) &&
            !lower.startsWith("ss://") && !lower.startsWith("socks")
        ) {
            val stripped = link.substring(1)
            val strippedScheme = stripped.substringBefore("://").lowercase()
            if (strippedScheme in setOf(
                    "vless", "vmess", "trojan", "ss", "hysteria2", "hy2",
                    "hysteria", "tuic", "anytls",
                )
            ) {
                val node = parseLink(stripped, subscriptionId) ?: return null
                val wanted = if (lower.startsWith("x")) {
                    com.duocore.app.model.CoreType.XRAY
                } else {
                    com.duocore.app.model.CoreType.SING_BOX
                }
                return if (wanted in node.allowedCores) {
                    node.copy(preferredCore = wanted)
                } else node
            }
        }
        val scheme = link.substringBefore("://").lowercase()
        return when (scheme) {
            "vmess" -> parseVmessLink(link, subscriptionId)
            "ss" -> parseShadowsocksLink(link, subscriptionId)
            "vless", "trojan", "socks", "socks5", "http", "https",
            "hysteria", "hysteria2", "hy2", "tuic", "anytls",
            "naive+https", "naive", "shadowtls", "wireguard", "wg",
            -> parseUriLink(scheme, link, subscriptionId)
            else -> null
        }
    }

    private fun parseUriLink(scheme: String, link: String, subscriptionId: String?): ProxyNode? {
        val uri = URI(link)
        val query = parseQuery(uri.rawQuery)
        val name = uri.rawFragment?.let { urlDecode(it) }
            ?: query["remarks"] ?: scheme.uppercase()
        val protocol = when (scheme) {
            "vless" -> Protocol.VLESS
            "trojan" -> Protocol.TROJAN
            "socks", "socks5" -> Protocol.SOCKS
            "http", "https" -> Protocol.HTTP
            "hysteria" -> Protocol.HYSTERIA
            "hysteria2", "hy2" -> Protocol.HYSTERIA2
            "tuic" -> Protocol.TUIC
            "anytls" -> Protocol.ANYTLS
            "naive+https", "naive" -> Protocol.NAIVE
            "shadowtls" -> Protocol.SHADOWTLS
            "wireguard", "wg" -> Protocol.WIREGUARD
            else -> return null
        }
        val userInfo = uri.rawUserInfo?.let { urlDecode(it) } ?: ""
        val (username, credential) = when (protocol) {
            Protocol.TUIC -> {
                val parts = userInfo.split(":", limit = 2)
                (parts.getOrNull(0) ?: "") to (parts.getOrNull(1) ?: "")
            }
            Protocol.SOCKS, Protocol.HTTP, Protocol.NAIVE -> {
                val parts = userInfo.split(":", limit = 2)
                if (parts.size == 2) parts[0] to parts[1] else "" to userInfo
            }
            else -> "" to userInfo
        }
        val defaultSecurity = when (protocol) {
            Protocol.TROJAN, Protocol.HYSTERIA, Protocol.HYSTERIA2,
            Protocol.TUIC, Protocol.ANYTLS, Protocol.NAIVE, Protocol.SHADOWTLS,
            -> "tls"
            else -> "none"
        }
        return ProxyNode(
            name = name,
            protocol = protocol,
            server = uri.host ?: return null,
            port = if (uri.port > 0) uri.port else 443,
            credential = credential,
            username = username,
            flow = query["flow"] ?: "",
            network = query["type"] ?: query["network"] ?: "tcp",
            security = query["security"] ?: defaultSecurity,
            sni = query["sni"] ?: query["peer"] ?: "",
            host = query["host"] ?: "",
            path = query["path"]?.let { urlDecode(it) } ?: "",
            serviceName = query["serviceName"] ?: "",
            fingerprint = query["fp"] ?: "",
            publicKey = query["pbk"] ?: "",
            shortId = query["sid"] ?: "",
            alpn = query["alpn"] ?: "",
            allowInsecure = query["allowInsecure"] == "1" || query["insecure"] == "1",
            obfs = query["obfs"] ?: "",
            obfsPassword = query["obfs-password"] ?: "",
            congestionControl = query["congestion_control"] ?: "",
            udpRelayMode = query["udp_relay_mode"] ?: "",
            privateKey = if (protocol == Protocol.WIREGUARD) credential else "",
            peerPublicKey = query["publickey"] ?: query["publicKey"] ?: "",
            localAddress = query["address"] ?: "",
            reserved = query["reserved"] ?: "",
            extras = query,
            subscriptionId = subscriptionId,
            sourceFormat = SourceFormat.SHARE_LINKS,
        )
    }

    private fun parseVmessLink(link: String, subscriptionId: String?): ProxyNode? {
        val payload = link.removePrefix("vmess://").substringBefore("#")
        // 新式 vmess://uuid@host:port?... 走 URI 解析
        if (payload.contains("@")) {
            val node = parseUriLink("vless", "vless://" + link.removePrefix("vmess://"), subscriptionId)
            return node?.copy(protocol = Protocol.VMESS)
        }
        val decoded = tryBase64Decode(payload) ?: return null
        val obj = json.parseToJsonElement(decoded) as? JsonObject ?: return null
        return ProxyNode(
            name = obj.str("ps") ?: "VMess",
            protocol = Protocol.VMESS,
            server = obj.str("add") ?: return null,
            port = obj.str("port")?.toIntOrNull() ?: obj.int("port") ?: 443,
            credential = obj.str("id") ?: "",
            method = obj.str("scy") ?: "auto",
            network = obj.str("net") ?: "tcp",
            security = if (obj.str("tls") == "tls") "tls" else "none",
            sni = obj.str("sni") ?: "",
            host = obj.str("host") ?: "",
            path = obj.str("path") ?: "",
            subscriptionId = subscriptionId,
            sourceFormat = SourceFormat.SHARE_LINKS,
        )
    }

    private fun parseShadowsocksLink(link: String, subscriptionId: String?): ProxyNode? {
        val fragment = link.substringAfter("#", "")
        val body = link.removePrefix("ss://").substringBefore("#").substringBefore("?")
        val query = parseQuery(link.substringAfter("?", "").substringBefore("#"))
        var method = ""
        var password = ""
        var host = ""
        var port = 443
        if (body.contains("@")) {
            val userInfo = body.substringBeforeLast("@")
            val hostPort = body.substringAfterLast("@")
            val decoded = tryBase64Decode(userInfo) ?: urlDecode(userInfo)
            method = decoded.substringBefore(":")
            password = decoded.substringAfter(":", "")
            host = hostPort.substringBeforeLast(":").trim('[', ']')
            port = hostPort.substringAfterLast(":").toIntOrNull() ?: 443
        } else {
            val decoded = tryBase64Decode(body) ?: return null
            // method:password@host:port
            val cred = decoded.substringBeforeLast("@")
            val hostPort = decoded.substringAfterLast("@")
            method = cred.substringBefore(":")
            password = cred.substringAfter(":", "")
            host = hostPort.substringBeforeLast(":").trim('[', ']')
            port = hostPort.substringAfterLast(":").toIntOrNull() ?: 443
        }
        val pluginRaw = query["plugin"]?.let { urlDecode(it) } ?: ""
        return ProxyNode(
            name = if (fragment.isNotEmpty()) urlDecode(fragment) else "Shadowsocks",
            protocol = Protocol.SHADOWSOCKS,
            server = host,
            port = port,
            credential = password,
            method = method,
            plugin = pluginRaw.substringBefore(";"),
            pluginOpts = pluginRaw.substringAfter(";", ""),
            subscriptionId = subscriptionId,
            sourceFormat = SourceFormat.SHARE_LINKS,
        )
    }

    // ---------- Clash YAML（基础字段） ----------

    private fun parseClashYaml(text: String, subscriptionId: String?): ParseResult {
        val nodes = mutableListOf<ProxyNode>()
        var skipped = 0
        val blocks = text.split(Regex("(?m)^\\s*-\\s+name:")).drop(1)
        for (block in blocks) {
            fun field(key: String): String =
                Regex("(?m)^\\s*$key:\\s*\"?([^\"\\n]+)\"?\\s*$")
                    .find(block)?.groupValues?.get(1)?.trim() ?: ""
            val type = field("type").lowercase()
            val protocol = when (type) {
                "vless" -> Protocol.VLESS
                "vmess" -> Protocol.VMESS
                "trojan" -> Protocol.TROJAN
                "ss" -> Protocol.SHADOWSOCKS
                "socks5" -> Protocol.SOCKS
                "http" -> Protocol.HTTP
                "hysteria" -> Protocol.HYSTERIA
                "hysteria2" -> Protocol.HYSTERIA2
                "tuic" -> Protocol.TUIC
                "anytls" -> Protocol.ANYTLS
                "wireguard" -> Protocol.WIREGUARD
                else -> null
            }
            if (protocol == null) {
                skipped++
                continue
            }
            nodes += ProxyNode(
                name = block.lineSequence().firstOrNull()?.trim()?.trim('"') ?: protocol.label,
                protocol = protocol,
                server = field("server"),
                port = field("port").toIntOrNull() ?: 443,
                credential = field("uuid").ifEmpty { field("password") },
                method = field("cipher"),
                network = field("network").ifEmpty { "tcp" },
                security = if (field("tls") == "true") "tls" else "none",
                sni = field("sni").ifEmpty { field("servername") },
                allowInsecure = field("skip-cert-verify") == "true",
                subscriptionId = subscriptionId,
                sourceFormat = SourceFormat.CLASH_YAML,
            )
        }
        return ParseResult(SourceFormat.CLASH_YAML, nodes, skipped)
    }

    // ---------- 工具 ----------

    private fun parseQuery(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx < 0) null
            else urlDecode(pair.substring(0, idx)) to urlDecode(pair.substring(idx + 1))
        }.toMap()
    }

    private fun urlDecode(s: String): String =
        runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    fun tryBase64Decode(s: String): String? {
        val cleaned = s.replace("\\s".toRegex(), "")
            .replace('-', '+').replace('_', '/')
        if (cleaned.length < 8) return null
        val padded = cleaned + "=".repeat((4 - cleaned.length % 4) % 4)
        return runCatching {
            String(Base64.getDecoder().decode(padded), Charsets.UTF_8)
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull
            ?: (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

    private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())
}
