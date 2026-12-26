package com.duocore.app.ui

import android.app.Application
import android.content.Intent
import android.net.VpnService
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.duocore.app.core.ConfigBuilders
import com.duocore.app.core.CoreEngines
import com.duocore.app.core.DuoVpnService
import com.duocore.app.core.NodeHolder
import com.duocore.app.core.VpnState
import com.duocore.app.data.NodeRepository
import com.duocore.app.data.SubscriptionParser
import com.duocore.app.model.CoreType
import com.duocore.app.model.ProxyNode
import com.duocore.app.model.RoutingMode
import com.duocore.app.model.Subscription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

data class UiState(
    val nodes: List<ProxyNode> = emptyList(),
    val subscriptions: List<Subscription> = emptyList(),
    val selectedNodeId: String? = null,
    val connected: Boolean = false,
    val routingMode: RoutingMode = RoutingMode.RULE,
    val busy: Boolean = false,
    val message: String? = null,
) {
    val selectedNode: ProxyNode?
        get() = nodes.firstOrNull { it.id == selectedNodeId } ?: nodes.firstOrNull()
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = NodeRepository(application)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val vpnListener: () -> Unit = {
        _state.update {
            it.copy(
                connected = VpnState.running,
                message = VpnState.lastError ?: it.message,
            )
        }
    }

    init {
        val nodes = repository.loadNodes()
        _state.value = UiState(
            nodes = nodes,
            subscriptions = repository.loadSubscriptions(),
            selectedNodeId = repository.loadSelectedNodeId() ?: nodes.firstOrNull()?.id,
        )
        VpnState.addListener(vpnListener)
    }

    override fun onCleared() {
        VpnState.removeListener(vpnListener)
        super.onCleared()
    }

    fun selectNode(node: ProxyNode) {
        repository.saveSelectedNodeId(node.id)
        _state.update { it.copy(selectedNodeId = node.id) }
    }

    /** 单独切换某个节点的核心；锁定节点在 UI 层已禁用，这里再兜底校验。 */
    fun setNodeCore(node: ProxyNode, core: CoreType) {
        if (core !in node.allowedCores) {
            _state.update { it.copy(message = node.lockedReason ?: "该节点不支持 ${core.label}") }
            return
        }
        val updated = _state.value.nodes.map {
            if (it.id == node.id) it.copy(preferredCore = core) else it
        }
        repository.saveNodes(updated)
        _state.update { it.copy(nodes = updated) }
        // 若正在连接的就是这个节点，提示重连生效
        if (_state.value.connected && _state.value.selectedNodeId == node.id) {
            _state.update { it.copy(message = "已切换到 ${core.label}，重连后生效") }
        }
    }

    fun setRoutingMode(mode: RoutingMode) {
        _state.update { it.copy(routingMode = mode) }
    }

    fun addSubscription(name: String, url: String, formatPreference: String) {
        val sub = Subscription(
            name = name.ifBlank { "订阅" },
            url = url.trim(),
            formatPreference = formatPreference,
        )
        val subs = _state.value.subscriptions + sub
        repository.saveSubscriptions(subs)
        _state.update { it.copy(subscriptions = subs) }
        refreshSubscription(sub)
    }

    fun refreshSubscription(sub: Subscription) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            runCatching { repository.fetchSubscription(sub) }
                .onSuccess { (result, userInfo) ->
                    applySubscriptionResult(sub, result.nodes, result.format, userInfo)
                    _state.update {
                        it.copy(
                            busy = false,
                            message = "「${sub.name}」更新完成：${result.nodes.size} 个节点" +
                                "（${result.format.label} 格式）" +
                                if (result.skipped > 0) "，跳过 ${result.skipped} 个不支持的" else "",
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(busy = false, message = "订阅更新失败：${error.message}")
                    }
                }
        }
    }

    fun refreshAllSubscriptions() {
        _state.value.subscriptions.forEach(::refreshSubscription)
    }

    fun deleteSubscription(sub: Subscription) {
        val subs = _state.value.subscriptions.filterNot { it.id == sub.id }
        val nodes = _state.value.nodes.filterNot { it.subscriptionId == sub.id }
        repository.saveSubscriptions(subs)
        repository.saveNodes(nodes)
        _state.update { it.copy(subscriptions = subs, nodes = nodes) }
    }

    /**
     * 粘贴导入：vless:// 等分享链接、链接列表、Base64、sing-box JSON、
     * Xray JSON、Clash YAML 都认；sing-box://import-remote-profile、
     * singbox:// 和裸订阅 URL 会转成订阅添加并立即拉取。
     */
    fun importFromText(text: String) {
        SubscriptionParser.extractRemoteProfile(text)?.let { (name, url) ->
            addSubscription(name, url, "AUTO")
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            runCatching {
                withContext(Dispatchers.Default) {
                    SubscriptionParser.parse(text, subscriptionId = null)
                }
            }.onSuccess { result ->
                if (result.nodes.isEmpty()) {
                    _state.update { it.copy(busy = false, message = "没有解析到节点") }
                    return@onSuccess
                }
                val nodes = _state.value.nodes + result.nodes
                repository.saveNodes(nodes)
                _state.update {
                    it.copy(
                        busy = false,
                        nodes = nodes,
                        selectedNodeId = it.selectedNodeId ?: result.nodes.first().id,
                        message = "已导入 ${result.nodes.size} 个节点（${result.format.label} 格式）",
                    )
                }
            }.onFailure { error ->
                _state.update { it.copy(busy = false, message = "导入失败：${error.message}") }
            }
        }
    }

    fun deleteNode(node: ProxyNode) {
        val nodes = _state.value.nodes.filterNot { it.id == node.id }
        repository.saveNodes(nodes)
        _state.update {
            it.copy(
                nodes = nodes,
                selectedNodeId = if (it.selectedNodeId == node.id) {
                    nodes.firstOrNull()?.id
                } else it.selectedNodeId,
            )
        }
    }

    private fun applySubscriptionResult(
        sub: Subscription,
        newNodes: List<ProxyNode>,
        format: com.duocore.app.model.SourceFormat,
        userInfo: String,
    ) {
        // 保留用户给旧节点单独选的核心（按 名称+协议+地址 匹配）
        val oldByKey = _state.value.nodes
            .filter { it.subscriptionId == sub.id }
            .associateBy { "${it.name}|${it.protocol}|${it.server}:${it.port}" }
        val merged = newNodes.map { node ->
            val old = oldByKey["${node.name}|${node.protocol}|${node.server}:${node.port}"]
            if (old?.preferredCore != null && old.preferredCore in node.allowedCores) {
                node.copy(preferredCore = old.preferredCore, latencyMs = old.latencyMs)
            } else node
        }
        val nodes = _state.value.nodes.filterNot { it.subscriptionId == sub.id } + merged
        val updatedSub = sub.copy(
            detectedFormat = format,
            nodeCount = merged.size,
            updatedAt = System.currentTimeMillis(),
            userInfo = userInfo,
        )
        val subs = _state.value.subscriptions.map {
            if (it.id == sub.id) updatedSub else it
        }
        repository.saveNodes(nodes)
        repository.saveSubscriptions(subs)
        _state.update { it.copy(nodes = nodes, subscriptions = subs) }
    }

    /** TCP 连通性测速（不经代理，直连节点端口） */
    fun testLatency(node: ProxyNode) {
        viewModelScope.launch {
            val latency = withContext(Dispatchers.IO) {
                runCatching {
                    val start = System.currentTimeMillis()
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(node.server, node.port), 3000)
                    }
                    (System.currentTimeMillis() - start).toInt()
                }.getOrNull()
            }
            val nodes = _state.value.nodes.map {
                if (it.id == node.id) it.copy(latencyMs = latency ?: -1) else it
            }
            repository.saveNodes(nodes)
            _state.update { it.copy(nodes = nodes) }
        }
    }

    fun testAllLatency() {
        _state.value.nodes.forEach(::testLatency)
    }

    /** 返回需要先弹 VPN 授权的 Intent；null 表示可直接启动 */
    fun prepareVpn(): Intent? = VpnService.prepare(getApplication())

    fun connect() {
        val node = _state.value.selectedNode ?: run {
            _state.update { it.copy(message = "先选一个节点") }
            return
        }
        NodeHolder.node = node
        NodeHolder.mode = _state.value.routingMode
        val intent = Intent(getApplication(), DuoVpnService::class.java)
            .setAction(DuoVpnService.ACTION_START)
        getApplication<Application>().startForegroundService(intent)
    }

    fun disconnect() {
        val intent = Intent(getApplication(), DuoVpnService::class.java)
            .setAction(DuoVpnService.ACTION_STOP)
        getApplication<Application>().startService(intent)
    }

    fun generatedConfig(node: ProxyNode): String =
        ConfigBuilders.build(node, node.effectiveCore, _state.value.routingMode)

    fun coreVersion(core: CoreType): String =
        CoreEngines.of(core).version(getApplication())

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }

    fun newId(): String = UUID.randomUUID().toString()
}
