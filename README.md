# DuoCore — sing-box / Xray 双核心安卓客户端

Jetpack Compose 界面，按 iOS 设计语言做：大标题、inset grouped 列表、
发丝分隔线、systemBlue/systemGreen、UISegmentedControl 样式分段控件、
半透明底部标签栏、深色模式跟随系统。

## 核心需求怎么落的

### 每个节点单独切换核心
每个节点有自己的 `preferredCore`，互不影响，持久化保存；
订阅更新时按「名称+协议+地址」匹配，保留你给旧节点选的核心。
切换核心不改节点数据，只换配置生成器（`ConfigBuilders`）。

### 不支持的协议自动锁定
`model/CoreCompatibility.kt` 是唯一的兼容矩阵，分三层：

| 情况 | 锁定 |
|---|---|
| TUIC / AnyTLS / ShadowTLS / NaiveProxy / Hysteria(v1) / SSH | sing-box |
| xhttp(SplitHTTP) / mKCP 传输 | Xray |
| v2ray QUIC 传输、Shadowsocks plugin（obfs 等） | sing-box |
| VLESS / VMess / Trojan / Shadowsocks / SOCKS / HTTP / WireGuard / Hysteria2 | 双核可切 |

锁定节点在界面上：分段控件里不支持的一侧置灰带小锁、点不动，
并显示原因（如「TUIC 协议只有 sing-box 支持，已锁定 sing-box」）。
数据层也有兜底：`ProxyNode.withCore()` 对锁定节点直接抛错，
`effectiveCore` 无视越界的用户选择。

### 订阅兼容
`data/SubscriptionParser.kt` 自动识别四种格式，归一成统一节点模型：

1. **sing-box JSON** — `outbounds[]` 的 type/server/server_port，
   WireGuard 读 `endpoints[]`
2. **Xray JSON** — `outbounds[]` 的 protocol/settings/streamSettings
3. **分享链接 / Base64 打包** — vless、vmess（两种格式）、trojan、ss（SIP002）、
   hysteria、hysteria2/hy2、tuic、anytls、naive+https、shadowtls、
   socks、http、wireguard
4. **Clash YAML** — proxies 段基础字段

添加订阅时可选拉取格式：选 sing-box 用 `sing-box` UA 拉（机场返回 sing-box JSON），
选 Xray 用 `v2rayNG` UA 拉（返回通用链接），选 Clash 用 `clash.meta` UA，
自动则按内容识别。节点详情页可以预览当前核心生成的完整配置 JSON。

## 构建

用 Android Studio 打开本目录即可，或命令行：

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

需要 JDK 17、Android SDK 35。minSdk 26。

## 接入真核心（重要）

当前工程的界面、订阅解析、配置生成、VPN 服务骨架都是完整的，
但**两个核心的 AAR 没有打包进 APK**（体积与授权原因，需要你自己放）：

1. **sing-box**：用 gomobile 从 SagerNet/sing-box 构建 `libbox.aar`
   （参考 sing-box for Android 官方客户端的构建方式），放到 `app/libs/`。
2. **Xray**：从 AndroidLibXrayLite 的 Release 下载 `libv2ray.aar`，
   放到 `app/libs/`。
3. 在 `app/build.gradle.kts` 取消对应 `implementation(files(...))` 的注释。
4. 在 `core/CoreEngine.kt` 的两个 `start()` 里按注释补齐调用：
   - sing-box：`Libbox.setup(...)` + 实现 `PlatformInterface`
     （`openTun` 返回 VpnService 的 TUN fd、`autoDetectInterfaceControl`
     里调 `protect()`），再 `Libbox.newService(config, platform).start()`。
   - Xray：`Libv2ray.newV2RayPoint(support, false)`，设置
     `configureFileContent` 后 `runLoop(false)`；TUN 流量需要
     tun2socks（hev-socks5-tunnel）转到配置里的 socks 入站 10808，
     因为 Xray 本身不接管 TUN。

未打包时点连接会明确提示「核心未打包」，不会假装连上。
设置页会显示两个核心的打包状态与版本号。

## 目录

```
app/src/main/java/com/duocore/app/
  MainActivity.kt
  model/Models.kt            统一节点模型
  model/CoreCompatibility.kt 核心兼容矩阵（锁定规则）
  data/SubscriptionParser.kt 四种订阅格式解析
  data/NodeRepository.kt     存储 + 按 UA 拉订阅
  core/ConfigBuilders.kt     同一节点生成 sing-box / Xray 两份配置
  core/CoreEngine.kt         双核心引擎抽象（反射调用 AAR）
  core/DuoVpnService.kt      VpnService + TUN 分发
  ui/App.kt                  四个页面 + 节点详情
  ui/IosComponents.kt        iOS 风格组件
  ui/theme/IosTheme.kt       iOS 配色与字号
  ui/MainViewModel.kt
app/src/test/                兼容矩阵与订阅解析单元测试
```
