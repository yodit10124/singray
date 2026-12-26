package com.duocore.app.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.duocore.app.model.CoreType
import com.duocore.app.model.ProxyNode
import com.duocore.app.model.RoutingMode
import com.duocore.app.ui.theme.ios
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class Tab(val label: String) {
    HOME("首页"), NODES("节点"), SUBSCRIPTIONS("订阅"), SETTINGS("设置")
}

@Composable
fun DuoApp(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsState()
    var tab by remember { mutableStateOf(Tab.HOME) }
    var detailNode by remember { mutableStateOf<ProxyNode?>(null) }
    var showAddSubscription by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.clearMessage()
        }
    }
    // 详情页跟随最新节点数据（切换核心后立刻刷新锁定状态）
    val currentDetail = detailNode?.let { d -> state.nodes.firstOrNull { it.id == d.id } }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) viewModel.connect()
    }
    val toggleConnection = {
        if (state.connected) {
            viewModel.disconnect()
        } else {
            val prepareIntent = viewModel.prepareVpn()
            if (prepareIntent != null) vpnPermissionLauncher.launch(prepareIntent)
            else viewModel.connect()
        }
    }

    Scaffold(
        containerColor = ios.groupedBackground,
        snackbarHost = {
            SnackbarHost(snackbar) { data ->
                Snackbar(
                    containerColor = Color(0xFF2C2C2E),
                    contentColor = Color.White,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) { Text(data.visuals.message) }
            }
        },
        bottomBar = {
            IosTabBar(tab) { tab = it }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .background(ios.groupedBackground)
        ) {
            when (tab) {
                Tab.HOME -> HomeScreen(
                    state = state,
                    onToggleConnection = toggleConnection,
                    onSelectCore = { node, core -> viewModel.setNodeCore(node, core) },
                    onRoutingMode = viewModel::setRoutingMode,
                    onOpenNodes = { tab = Tab.NODES },
                )
                Tab.NODES -> NodesScreen(
                    state = state,
                    onSelect = viewModel::selectNode,
                    onDetail = { detailNode = it },
                    onTestAll = viewModel::testAllLatency,
                    onImport = { showImport = true },
                )
                Tab.SUBSCRIPTIONS -> SubscriptionsScreen(
                    state = state,
                    onAdd = { showAddSubscription = true },
                    onRefresh = viewModel::refreshSubscription,
                    onRefreshAll = viewModel::refreshAllSubscriptions,
                    onDelete = viewModel::deleteSubscription,
                )
                Tab.SETTINGS -> SettingsScreen(
                    state = state,
                    viewModel = viewModel,
                    onImport = { showImport = true },
                )
            }
        }
    }

    if (currentDetail != null) {
        NodeDetailSheet(
            node = currentDetail,
            config = viewModel.generatedConfig(currentDetail),
            onSelectCore = { core -> viewModel.setNodeCore(currentDetail, core) },
            onTestLatency = { viewModel.testLatency(currentDetail) },
            onDelete = {
                viewModel.deleteNode(currentDetail)
                detailNode = null
            },
            onDismiss = { detailNode = null },
        )
    }
    if (showAddSubscription) {
        AddSubscriptionDialog(
            onDismiss = { showAddSubscription = false },
            onConfirm = { name, url, format ->
                viewModel.addSubscription(name, url, format)
                showAddSubscription = false
            },
        )
    }
    if (showImport) {
        ImportDialog(
            onDismiss = { showImport = false },
            onConfirm = { text ->
                viewModel.importFromText(text)
                showImport = false
            },
        )
    }
}

/** iOS 底部标签栏：半透明 + 发丝顶线，选中蓝色 */
@Composable
private fun IosTabBar(selected: Tab, onSelect: (Tab) -> Unit) {
    Column(Modifier.background(ios.tabBar)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(ios.separator)
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 18.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            val items = listOf(
                Tab.HOME to Icons.Filled.Home,
                Tab.NODES to Icons.Filled.List,
                Tab.SUBSCRIPTIONS to Icons.Filled.Subscriptions,
                Tab.SETTINGS to Icons.Filled.Settings,
            )
            items.forEach { (tab, icon) ->
                val isSelected = tab == selected
                val color = if (isSelected) ios.blue else ios.secondaryLabel
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(72.dp)
                        .clickable { onSelect(tab) }
                        .padding(vertical = 2.dp),
                ) {
                    Icon(icon, contentDescription = tab.label, tint = color, modifier = Modifier.size(25.dp))
                    Spacer(Modifier.height(2.dp))
                    Text(tab.label, fontSize = 10.sp, color = color)
                }
            }
        }
    }
}

/** 核心分段控件：锁定核心置灰带锁 */
@Composable
fun CoreSegmentedControl(
    node: ProxyNode,
    onSelectCore: (CoreType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cores = listOf(CoreType.SING_BOX, CoreType.XRAY)
    IosSegmentedControl(
        options = cores.map { core ->
            val allowed = core in node.allowedCores
            SegmentOption(
                label = core.label,
                enabled = allowed,
                locked = !allowed,
            )
        },
        selectedIndex = cores.indexOf(node.effectiveCore),
        onSelect = { index -> onSelectCore(cores[index]) },
        modifier = modifier,
    )
}

@Composable
private fun HomeScreen(
    state: UiState,
    onToggleConnection: () -> Unit,
    onSelectCore: (ProxyNode, CoreType) -> Unit,
    onRoutingMode: (RoutingMode) -> Unit,
    onOpenNodes: () -> Unit,
) {
    val node = state.selectedNode
    Column(Modifier.verticalScroll(rememberScrollState())) {
        LargeTitle("DuoCore", "sing-box / Xray 双核心")

        // 连接卡片
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(ios.card)
                .padding(vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .size(104.dp)
                    .shadow(8.dp, CircleShape, clip = false)
                    .clip(CircleShape)
                    .background(if (state.connected) ios.green else ios.blue)
                    .clickable(onClick = onToggleConnection),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.PowerSettingsNew,
                    contentDescription = if (state.connected) "断开" else "连接",
                    tint = Color.White,
                    modifier = Modifier.size(44.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                if (state.connected) "已连接" else "未连接",
                style = MaterialTheme.typography.headlineMedium,
                color = ios.label,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                node?.let { "${it.name} · ${it.effectiveCore.label}" } ?: "还没有节点，去订阅页添加",
                style = MaterialTheme.typography.bodyMedium,
                color = ios.secondaryLabel,
            )
        }
        Spacer(Modifier.height(24.dp))

        if (node != null) {
            GroupedSection(
                header = "当前节点",
                footer = node.lockedReason
                    ?: "这个节点两个核心都支持，可以自由切换；切换只影响这个节点。",
            ) {
                IosRow(
                    title = node.name,
                    subtitle = "${node.protocol.label} · ${node.server}:${node.port}",
                    icon = Icons.Filled.Bolt,
                    iconBackground = ios.blue,
                    showChevron = true,
                    onClick = onOpenNodes,
                )
                InsetDivider()
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "运行核心",
                            style = MaterialTheme.typography.bodyLarge,
                            color = ios.label,
                        )
                        if (node.isCoreLocked) {
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = null,
                                tint = ios.orange,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                "已锁定",
                                style = MaterialTheme.typography.bodySmall,
                                color = ios.orange,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    CoreSegmentedControl(node, { core -> onSelectCore(node, core) }, Modifier.fillMaxWidth())
                }
            }
        }

        GroupedSection(header = "路由模式") {
            Column(Modifier.padding(16.dp)) {
                val modes = RoutingMode.entries
                IosSegmentedControl(
                    options = modes.map { SegmentOption(it.label) },
                    selectedIndex = modes.indexOf(state.routingMode),
                    onSelect = { onRoutingMode(modes[it]) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun NodesScreen(
    state: UiState,
    onSelect: (ProxyNode) -> Unit,
    onDetail: (ProxyNode) -> Unit,
    onTestAll: () -> Unit,
    onImport: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = state.nodes.filter {
        query.isBlank() ||
            it.name.contains(query, ignoreCase = true) ||
            it.protocol.label.contains(query, ignoreCase = true) ||
            it.server.contains(query, ignoreCase = true)
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                LargeTitle("节点", "${state.nodes.size} 个节点")
            }
            IconButton(onClick = onTestAll) {
                Icon(Icons.Filled.Speed, contentDescription = "全部测速", tint = ios.blue)
            }
            IconButton(onClick = onImport) {
                Icon(Icons.Filled.Add, contentDescription = "导入", tint = ios.blue)
            }
            Spacer(Modifier.width(8.dp))
        }
        // iOS 搜索框
        Row(
            Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(ios.segmentedTrack)
                .padding(horizontal = 10.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = ios.secondaryLabel, modifier = Modifier.size(18.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索", color = ios.secondaryLabel) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(16.dp))

        if (filtered.isEmpty()) {
            GroupedSection {
                IosRow(title = "没有节点", subtitle = "去订阅页添加，或点右上角粘贴导入")
            }
        } else {
            GroupedSection {
                filtered.forEachIndexed { index, node ->
                    NodeRow(
                        node = node,
                        selected = node.id == state.selectedNode?.id,
                        onClick = { onSelect(node) },
                        onDetail = { onDetail(node) },
                    )
                    if (index < filtered.lastIndex) InsetDivider(startIndent = 16)
                }
            }
        }
    }
}

@Composable
private fun NodeRow(
    node: ProxyNode,
    selected: Boolean,
    onClick: () -> Unit,
    onDetail: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                node.name,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = ios.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Badge(node.protocol.label, ios.blue)
                Spacer(Modifier.width(6.dp))
                Badge(
                    node.effectiveCore.label + if (node.isCoreLocked) " · 锁定" else "",
                    if (node.effectiveCore == CoreType.SING_BOX) ios.purple else ios.orange,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "${node.server}:${node.port}",
                    style = MaterialTheme.typography.bodySmall,
                    color = ios.secondaryLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        node.latencyMs?.let { latency ->
            Text(
                if (latency < 0) "超时" else "${latency} ms",
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    latency < 0 -> ios.red
                    latency < 100 -> ios.green
                    latency < 250 -> ios.orange
                    else -> ios.red
                },
            )
            Spacer(Modifier.width(4.dp))
        }
        if (selected) {
            Icon(Icons.Filled.Check, contentDescription = "已选", tint = ios.blue, modifier = Modifier.size(20.dp))
        }
        IconButton(onClick = onDetail, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Filled.Info, contentDescription = "详情", tint = ios.tertiaryLabel, modifier = Modifier.size(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NodeDetailSheet(
    node: ProxyNode,
    config: String,
    onSelectCore: (CoreType) -> Unit,
    onTestLatency: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var showConfig by remember { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = ios.groupedBackground,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp)
        ) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text(node.name, style = MaterialTheme.typography.headlineMedium, color = ios.label)
                Spacer(Modifier.height(4.dp))
                Text(
                    "${node.protocol.label} · ${node.server}:${node.port}" +
                        if (node.network != "tcp") " · ${node.network}" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ios.secondaryLabel,
                )
            }
            Spacer(Modifier.height(20.dp))

            GroupedSection(
                header = "运行核心（仅此节点）",
                footer = node.lockedReason
                    ?: "两个核心都支持这个节点，切换后按新核心重新生成配置。",
            ) {
                Column(Modifier.padding(16.dp)) {
                    CoreSegmentedControl(node, onSelectCore, Modifier.fillMaxWidth())
                }
            }

            GroupedSection(header = "信息") {
                IosRow(title = "协议", value = node.protocol.label)
                InsetDivider(startIndent = 16)
                IosRow(title = "传输", value = node.network)
                InsetDivider(startIndent = 16)
                IosRow(title = "安全", value = node.security)
                InsetDivider(startIndent = 16)
                IosRow(title = "来源", value = node.sourceFormat.label)
                InsetDivider(startIndent = 16)
                IosRow(
                    title = "延迟",
                    value = node.latencyMs?.let { if (it < 0) "超时" else "$it ms" } ?: "未测",
                )
            }

            GroupedSection {
                IosRow(
                    title = "测速",
                    icon = Icons.Filled.Speed,
                    iconBackground = ios.green,
                    onClick = onTestLatency,
                )
                InsetDivider()
                IosRow(
                    title = "查看 ${node.effectiveCore.label} 配置",
                    icon = Icons.Filled.List,
                    iconBackground = ios.purple,
                    showChevron = true,
                    onClick = { showConfig = !showConfig },
                )
                InsetDivider()
                IosRow(
                    title = "删除节点",
                    icon = Icons.Filled.Delete,
                    iconBackground = ios.red,
                    onClick = onDelete,
                )
            }

            if (showConfig) {
                GroupedSection(header = "${node.effectiveCore.label} 配置预览") {
                    Text(
                        config,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = ios.label,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SubscriptionsScreen(
    state: UiState,
    onAdd: () -> Unit,
    onRefresh: (com.duocore.app.model.Subscription) -> Unit,
    onRefreshAll: () -> Unit,
    onDelete: (com.duocore.app.model.Subscription) -> Unit,
) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                LargeTitle("订阅", "sing-box / Xray / 通用链接自动识别")
            }
            IconButton(onClick = onRefreshAll) {
                Icon(Icons.Filled.Refresh, contentDescription = "全部更新", tint = ios.blue)
            }
            IconButton(onClick = onAdd) {
                Icon(Icons.Filled.Add, contentDescription = "添加订阅", tint = ios.blue)
            }
            Spacer(Modifier.width(8.dp))
        }

        if (state.subscriptions.isEmpty()) {
            GroupedSection(
                footer = "添加时可选格式：选 sing-box 会以 sing-box 的 UA 拉取，机场会返回 sing-box JSON；" +
                    "选 Xray 会以 v2rayNG 的 UA 拉取，返回通用链接；自动则按内容识别。"
            ) {
                IosRow(
                    title = "添加订阅",
                    subtitle = "还没有订阅，点这里添加",
                    icon = Icons.Filled.CloudDownload,
                    iconBackground = ios.blue,
                    showChevron = true,
                    onClick = onAdd,
                )
            }
        } else {
            state.subscriptions.forEach { sub ->
                GroupedSection {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SettingsIcon(Icons.Filled.Subscriptions, ios.blue)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(sub.name, style = MaterialTheme.typography.bodyLarge, color = ios.label)
                            Spacer(Modifier.height(3.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                sub.detectedFormat?.let {
                                    Badge(it.label, ios.blue)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    "${sub.nodeCount} 个节点" +
                                        if (sub.updatedAt > 0) {
                                            " · " + SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                                                .format(Date(sub.updatedAt))
                                        } else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ios.secondaryLabel,
                                )
                            }
                            Text(
                                sub.url,
                                style = MaterialTheme.typography.bodySmall,
                                color = ios.tertiaryLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = { onRefresh(sub) }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "更新", tint = ios.blue)
                        }
                        IconButton(onClick = { onDelete(sub) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "删除", tint = ios.red)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    state: UiState,
    viewModel: MainViewModel,
    onImport: () -> Unit,
) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        LargeTitle("设置")

        GroupedSection(
            header = "核心",
            footer = "双核心已打包进 APK：sing-box 走 libbox，Xray 走 libv2ray，" +
                "每个节点按自己的核心选择运行。",
        ) {
            IosRow(
                title = "sing-box",
                subtitle = "TUIC / AnyTLS / ShadowTLS / Naive 等",
                icon = Icons.Filled.Bolt,
                iconBackground = ios.purple,
                value = viewModel.coreVersion(CoreType.SING_BOX),
            )
            InsetDivider()
            IosRow(
                title = "Xray",
                subtitle = "xhttp / mKCP 等",
                icon = Icons.Filled.Bolt,
                iconBackground = ios.orange,
                value = viewModel.coreVersion(CoreType.XRAY),
            )
        }

        GroupedSection(header = "导入") {
            IosRow(
                title = "粘贴导入",
                subtitle = "链接 / Base64 / sing-box JSON / Xray JSON / Clash",
                icon = Icons.Filled.ContentPaste,
                iconBackground = ios.green,
                showChevron = true,
                onClick = onImport,
            )
        }

        GroupedSection(header = "关于") {
            IosRow(title = "DuoCore", value = "1.0.0")
            InsetDivider(startIndent = 16)
            IosRow(title = "节点", value = "${state.nodes.size} 个")
            InsetDivider(startIndent = 16)
            IosRow(
                title = "锁定 sing-box 的节点",
                value = "${state.nodes.count { it.isCoreLocked && it.effectiveCore == CoreType.SING_BOX }} 个",
            )
            InsetDivider(startIndent = 16)
            IosRow(
                title = "锁定 Xray 的节点",
                value = "${state.nodes.count { it.isCoreLocked && it.effectiveCore == CoreType.XRAY }} 个",
            )
        }
    }
}

@Composable
private fun AddSubscriptionDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String, String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var formatIndex by remember { mutableStateOf(0) }
    val formats = listOf("AUTO" to "自动", "SING_BOX" to "sing-box", "XRAY" to "Xray", "CLASH" to "Clash")
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ios.card,
        shape = RoundedCornerShape(20.dp),
        title = { Text("添加订阅", color = ios.label) },
        text = {
            Column {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("名称") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = url, onValueChange = { url = it },
                    label = { Text("订阅链接") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(14.dp))
                Text("拉取格式", style = MaterialTheme.typography.bodySmall, color = ios.secondaryLabel)
                Spacer(Modifier.height(6.dp))
                IosSegmentedControl(
                    options = formats.map { SegmentOption(it.second) },
                    selectedIndex = formatIndex,
                    onSelect = { formatIndex = it },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (url.isNotBlank()) onConfirm(name, url, formats[formatIndex].first) },
            ) { Text("添加并更新", color = ios.blue) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = ios.blue) }
        },
    )
}

@Composable
private fun ImportDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ios.card,
        shape = RoundedCornerShape(20.dp),
        title = { Text("粘贴导入", color = ios.label) },
        text = {
            Column {
                Text(
                    "支持 vless:// 等分享链接、Base64、sing-box JSON、Xray JSON、Clash YAML、" +
                        "sing-box://import-remote-profile 和订阅 URL，自动识别。",
                    style = MaterialTheme.typography.bodySmall,
                    color = ios.secondaryLabel,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    label = { Text("粘贴内容") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (text.isNotBlank()) onConfirm(text) },
            ) { Text("导入", color = ios.blue) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = ios.blue) }
        },
    )
}
