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

```bash
bash scripts/fetch-cores.sh   # 下载双核心 AAR 到 app/libs（锁定版本 + SHA256）
./gradlew assembleDebug       # 按 ABI 分包，手机装 arm64-v8a 包
./gradlew testDebugUnitTest
```

需要 JDK 17、Android SDK 35。minSdk 26。GitHub Actions 会自动做同样的事。

## 内核

双核心已塞进 APK，AAR 不进 git，由 `scripts/fetch-cores.sh` 按锁定版本下载并校验：

| 核心 | 来源 | 版本 | 接法 |
|---|---|---|---|
| sing-box | singbox-android/libbox | 1.14.10 | `Libbox.setup` + `CommandServer`，TUN 由 libbox 回调 `PlatformInterface.openTun` 建立（`core/SingBoxPlatform.kt`） |
| Xray | XTLS/Xray-core 官方 Android 二进制 + heiher/hev-socks5-tunnel | v26.12.22 / 2.21.0 | 二进制以 `libxray.so` 打包作子进程跑 socks 入站，TUN 经 hev 转发。不能用 libv2ray.aar：与 libbox.aar 同为 gomobile 产物，`go.Seq` 等类冲突且字节码不一致 |

sing-box 是 GPLv3，Xray 是 MPL-2.0，分发 APK 时注意各自授权。

## singbox:// 格式说明

官方格式带连字符，是**导入远程配置**的深链，不是节点链接：

```
sing-box://import-remote-profile?url=<URL编码后的订阅地址>#<URL编码后的名称>
```

粘贴导入和深链都支持这个格式（`singbox://` 无连字符的写法也兼容），
会转成订阅添加并立即拉取。裸订阅 URL、`clash://install-config?url=` 同理。
`xvless://` / `svless://` 前缀可指定节点核心（仍受锁定约束）。

## 目录

```
app/src/main/java/com/duocore/app/
  MainActivity.kt
  model/Models.kt            统一节点模型
  model/CoreCompatibility.kt 核心兼容矩阵（锁定规则）
  data/SubscriptionParser.kt 四种订阅格式解析
  data/NodeRepository.kt     存储 + 按 UA 拉订阅
  core/ConfigBuilders.kt     同一节点生成 sing-box / Xray 两份配置
  core/CoreEngine.kt         双核心引擎（libbox 进程内 / Xray 子进程+hev）
  core/SingBoxPlatform.kt    libbox 平台接口（openTun / protect）
  core/DuoVpnService.kt      VpnService + TUN 分发
  ui/App.kt                  四个页面 + 节点详情
  ui/IosComponents.kt        iOS 风格组件
  ui/theme/IosTheme.kt       iOS 配色与字号
  ui/MainViewModel.kt
app/src/test/                兼容矩阵与订阅解析单元测试
```
