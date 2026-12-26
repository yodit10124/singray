package com.duocore.app.data

import android.content.Context
import com.duocore.app.model.CoreType
import com.duocore.app.model.Protocol
import com.duocore.app.model.ProxyNode
import com.duocore.app.model.SourceFormat
import com.duocore.app.model.Subscription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL

/**
 * 本地存储（SharedPreferences + JSON）与订阅拉取。
 * 拉取时按用户选的格式偏好设置 UA：很多机场靠 UA 决定返回
 * sing-box JSON、Xray/通用 Base64 还是 Clash YAML。
 */
class NodeRepository(context: Context) {

    private val prefs = context.getSharedPreferences("duocore", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun loadNodes(): List<ProxyNode> {
        val raw = prefs.getString(KEY_NODES, null) ?: return sampleNodes()
        return runCatching {
            (json.parseToJsonElement(raw) as JsonArray).mapNotNull { el ->
                (el as? JsonObject)?.let(::nodeFromJson)
            }
        }.getOrDefault(emptyList())
    }

    fun saveNodes(nodes: List<ProxyNode>) {
        val array = buildJsonArray { nodes.forEach { add(nodeToJson(it)) } }
        prefs.edit().putString(KEY_NODES, array.toString()).apply()
    }

    fun loadSubscriptions(): List<Subscription> {
        val raw = prefs.getString(KEY_SUBS, null) ?: return emptyList()
        return runCatching {
            (json.parseToJsonElement(raw) as JsonArray).mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                Subscription(
                    id = obj.str("id") ?: return@mapNotNull null,
                    name = obj.str("name") ?: "订阅",
                    url = obj.str("url") ?: "",
                    formatPreference = obj.str("formatPreference") ?: "AUTO",
                    detectedFormat = obj.str("detectedFormat")?.let {
                        runCatching { SourceFormat.valueOf(it) }.getOrNull()
                    },
                    nodeCount = obj.int("nodeCount") ?: 0,
                    updatedAt = obj.long("updatedAt") ?: 0L,
                    userInfo = obj.str("userInfo") ?: "",
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveSubscriptions(subs: List<Subscription>) {
        val array = buildJsonArray {
            subs.forEach { sub ->
                add(buildJsonObject {
                    put("id", sub.id)
                    put("name", sub.name)
                    put("url", sub.url)
                    put("formatPreference", sub.formatPreference)
                    sub.detectedFormat?.let { put("detectedFormat", it.name) }
                    put("nodeCount", sub.nodeCount)
                    put("updatedAt", sub.updatedAt)
                    put("userInfo", sub.userInfo)
                })
            }
        }
        prefs.edit().putString(KEY_SUBS, array.toString()).apply()
    }

    fun loadSelectedNodeId(): String? = prefs.getString(KEY_SELECTED, null)
    fun saveSelectedNodeId(id: String?) {
        prefs.edit().putString(KEY_SELECTED, id).apply()
    }

    suspend fun fetchSubscription(sub: Subscription): Pair<ParseResult, String> =
        withContext(Dispatchers.IO) {
            val connection = URL(sub.url).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.setRequestProperty(
                "User-Agent", when (sub.formatPreference) {
                    "SING_BOX" -> "sing-box"
                    "XRAY" -> "v2rayNG/1.9.5"
                    "CLASH" -> "clash.meta"
                    else -> "DuoCore/1.0"
                }
            )
            connection.instanceFollowRedirects = true
            val userInfo = connection.getHeaderField("subscription-userinfo") ?: ""
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            SubscriptionParser.parse(body, sub.id) to userInfo
        }

    // ---------- 节点序列化 ----------

    private fun nodeToJson(node: ProxyNode): JsonObject = buildJsonObject {
        put("id", node.id)
        put("name", node.name)
        put("protocol", node.protocol.name)
        put("server", node.server)
        put("port", node.port)
        put("credential", node.credential)
        put("username", node.username)
        put("method", node.method)
        put("flow", node.flow)
        put("network", node.network)
        put("security", node.security)
        put("sni", node.sni)
        put("host", node.host)
        put("path", node.path)
        put("serviceName", node.serviceName)
        put("fingerprint", node.fingerprint)
        put("publicKey", node.publicKey)
        put("shortId", node.shortId)
        put("alpn", node.alpn)
        put("allowInsecure", node.allowInsecure)
        put("obfs", node.obfs)
        put("obfsPassword", node.obfsPassword)
        put("congestionControl", node.congestionControl)
        put("udpRelayMode", node.udpRelayMode)
        put("plugin", node.plugin)
        put("pluginOpts", node.pluginOpts)
        put("privateKey", node.privateKey)
        put("peerPublicKey", node.peerPublicKey)
        put("localAddress", node.localAddress)
        put("reserved", node.reserved)
        node.subscriptionId?.let { put("subscriptionId", it) }
        put("sourceFormat", node.sourceFormat.name)
        node.preferredCore?.let { put("preferredCore", it.name) }
        node.latencyMs?.let { put("latencyMs", it) }
    }

    private fun nodeFromJson(obj: JsonObject): ProxyNode? {
        val protocol = obj.str("protocol")?.let {
            runCatching { Protocol.valueOf(it) }.getOrNull()
        } ?: return null
        return ProxyNode(
            id = obj.str("id") ?: return null,
            name = obj.str("name") ?: protocol.label,
            protocol = protocol,
            server = obj.str("server") ?: "",
            port = obj.int("port") ?: 443,
            credential = obj.str("credential") ?: "",
            username = obj.str("username") ?: "",
            method = obj.str("method") ?: "",
            flow = obj.str("flow") ?: "",
            network = obj.str("network") ?: "tcp",
            security = obj.str("security") ?: "none",
            sni = obj.str("sni") ?: "",
            host = obj.str("host") ?: "",
            path = obj.str("path") ?: "",
            serviceName = obj.str("serviceName") ?: "",
            fingerprint = obj.str("fingerprint") ?: "",
            publicKey = obj.str("publicKey") ?: "",
            shortId = obj.str("shortId") ?: "",
            alpn = obj.str("alpn") ?: "",
            allowInsecure = obj.bool("allowInsecure") ?: false,
            obfs = obj.str("obfs") ?: "",
            obfsPassword = obj.str("obfsPassword") ?: "",
            congestionControl = obj.str("congestionControl") ?: "",
            udpRelayMode = obj.str("udpRelayMode") ?: "",
            plugin = obj.str("plugin") ?: "",
            pluginOpts = obj.str("pluginOpts") ?: "",
            privateKey = obj.str("privateKey") ?: "",
            peerPublicKey = obj.str("peerPublicKey") ?: "",
            localAddress = obj.str("localAddress") ?: "",
            reserved = obj.str("reserved") ?: "",
            subscriptionId = obj.str("subscriptionId"),
            sourceFormat = obj.str("sourceFormat")?.let {
                runCatching { SourceFormat.valueOf(it) }.getOrNull()
            } ?: SourceFormat.MANUAL,
            preferredCore = CoreType.fromName(obj.str("preferredCore")),
            latencyMs = obj.int("latencyMs"),
        )
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.longOrNull

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

    companion object {
        private const val KEY_NODES = "nodes"
        private const val KEY_SUBS = "subscriptions"
        private const val KEY_SELECTED = "selected_node"

        /** 首次启动的示例节点，演示锁定与可切换两种状态 */
        fun sampleNodes(): List<ProxyNode> = listOf(
            ProxyNode(
                name = "示例 · VLESS Reality",
                protocol = Protocol.VLESS,
                server = "example.com", port = 443,
                credential = "00000000-0000-0000-0000-000000000000",
                flow = "xtls-rprx-vision", security = "reality",
                sni = "www.microsoft.com", fingerprint = "chrome",
                publicKey = "examplePublicKey", shortId = "abcd",
                sourceFormat = SourceFormat.XRAY_JSON, latencyMs = 42,
            ),
            ProxyNode(
                name = "示例 · TUIC（锁 sing-box）",
                protocol = Protocol.TUIC,
                server = "example.com", port = 443,
                username = "00000000-0000-0000-0000-000000000000",
                credential = "password", security = "tls",
                sni = "example.com", congestionControl = "bbr",
                sourceFormat = SourceFormat.SING_BOX_JSON, latencyMs = 58,
            ),
            ProxyNode(
                name = "示例 · Hysteria2（双核可切）",
                protocol = Protocol.HYSTERIA2,
                server = "example.com", port = 443,
                credential = "password", security = "tls", sni = "example.com",
                sourceFormat = SourceFormat.SHARE_LINKS, latencyMs = 66,
            ),
            ProxyNode(
                name = "示例 · VLESS xhttp（锁 Xray）",
                protocol = Protocol.VLESS,
                server = "example.com", port = 443,
                credential = "00000000-0000-0000-0000-000000000000",
                network = "xhttp", security = "tls", sni = "example.com",
                path = "/xhttp",
                sourceFormat = SourceFormat.XRAY_JSON, latencyMs = 71,
            ),
            ProxyNode(
                name = "示例 · AnyTLS（锁 sing-box）",
                protocol = Protocol.ANYTLS,
                server = "example.com", port = 443,
                credential = "password", security = "tls", sni = "example.com",
                sourceFormat = SourceFormat.SING_BOX_JSON, latencyMs = 83,
            ),
            ProxyNode(
                name = "示例 · Trojan WS（双核可切）",
                protocol = Protocol.TROJAN,
                server = "example.com", port = 443,
                credential = "password", network = "ws", security = "tls",
                sni = "example.com", host = "example.com", path = "/trojan",
                sourceFormat = SourceFormat.SHARE_LINKS, latencyMs = 95,
            ),
        )
    }
}
