<div align="center">
  <h1>MihomoTurbo 手机版（Android）</h1>
  <p><strong>轻便小巧、克制精致的 Android 原生代理与多协议 VPN 客户端</strong></p>
  <p>Kotlin + Jetpack Compose + 内嵌 Go Mihomo (v1.19.34) 单进程 JNI 架构 · 完整 8 协议 VPN 中心 · 出口风险与分流诊断 · 4 套内置光学皮肤 · 仅约 25.6 MB</p>
</div>

---

## 项目简介

**MihomoTurbo 手机版**基于桌面端 MihomoTurbo Pro 的精简交互哲学与多协议 VPN 引擎重新设计，面向 Android 8.0 及以上设备（`minSdk 26`，`compileSdk / targetSdk 35`，全面适配 Android 15/16 16KB 内存页对齐规范）。

项目彻底剥离桌面端重型专家模块（两阶段主动测速矩阵、跨国链式优化器、离线拓扑地图、VPS SSH 纳管与自定义壁纸上传），将安装包体积、常驻内存与触控效率全部聚焦在移动端最高频的真实场景：
- **单进程原生轻量架构**：无 WebView、无 Flutter 引擎、无独立 `:core` 子进程常驻开销；结合 Go 低内存裁剪标签、APSv2 动态重定位压缩、R8 全量裁剪与 `.so` 压缩打包，单 `arm64-v8a` Release APK 仅 **25.64 MB**，Go 内核常态内存仅约 **9.6 MB**。
- **极简 5 标签与零表情符号美学**：底栏固定为 `代理` / `VPN` / `订阅` / `诊断` / `设置` 五个高频标签（图标居中并融合右上角微角标），共享极简顶栏（仅状态圆点、标题、模式与 VPN 徽章及主题切换按钮）。全界面严格执行零表情符号与 Linear / Apple 1dp 细线规范，并内置 4 套零依赖双主题光学皮肤。
- **纯手动防风控策略**：默认「智能纯手动分组」生成的策略组全部为 `type: select`（`节点选择`、`VPN 出口`、`AI 专用`、`流媒体解锁`、`<中文地区>节点`），绝不生成 `url-test` 等自动跳 IP 策略组，避免会话中出口 IP 漂移触发 AI、流媒体或金融风控；同时完整兼容订阅原始分组模式。

---

## 核心功能与产品特色

### 1. 「代理」首页：双列节点网格、多维排序与真实 Go 内存遥测
- **单手高频布局**：顶部为横向策略组胶囊；工具栏集成节点实时搜索（支持输入 Suggest 提示）、4 项下拉排序（`默认序` / `按地区`可折叠分组一键展开与收起 / `按延迟` / `按速度`）与整组测速。
- **双列紧凑节点卡片**：当前选中节点自动置顶，自动识别中文地区标签与协议徽章（`SS`、`VLESS`、`VMESS`、`TROJAN`、`HY2`、`TUIC` 等），并展示节点延迟与被动实测峰值网速（`Mbps`）；右下角悬浮启停按钮（FAB）支持随时单手开关代理。
- **被动实测峰值网速与会话遥测**：日常传输时通过 250ms 采样与 2s 持续滑窗自动记录节点真实吞吐峰值（零额外测速流量消耗）并持久化反哺排序；底部遥测条实时显示上下行速率、本次会话累计流量与**真实 Go 内核内存胶囊**，点击内存胶囊即可立即触发 Go GC 与内存归还。
- **顶栏模式快捷切换**：顶栏右侧常驻当前代理模式徽章（`规则` / `全局` / `直连`）与已启用 VPN 隧道数量徽章，支持随时一键切换模式与深浅主题。

### 2. 完整 8 协议「VPN 中心」与路由冲突治理
- **全量纯 Go 8 协议支持**：内嵌核心使用 `-tags "with_gvisor,cmfa,with_low_memory,no_fake_tcp"` 编译，完整涵盖：
  - **零配置组网**：**Tailscale**（支持自定义 Headscale 与日志自动捕获浏览器授权链接）、**EasyTier**（多 Peer 与实例状态追踪）、**ZeroTier**（自动提取 10 位节点 ID、解析控制器分配 IP 与托管网段并支持一键加入路由、SSO 授权链接与自定义 Planet/Moon）。
  - **点对点与企业隧道**：**WireGuard / AmneziaWG**、**OpenVPN**（支持内联证书与服务端推送路由自动同步）、**SSH**、**MASQUE**、**TrustTunnel**。
- **多形态导入与独立运行**：支持新建向导、`.conf` / `.ovpn` / YAML 一键导入、剪贴板粘贴与扫码导入，支持按隧道名、协议、网段或域名快速检索；支持在**无任何订阅节点**的情况下直接启用独立 VPN 模式。
- **LPM 静态路由冲突检测与分流增强**：自动检测多条启用隧道间的重复静态路由网段，高亮提示高优先级命中隧道并提供一键调整路由入口；支持内网 CIDR/域名分流前置、排除路由规则、协议内置自动 DNS（`tailscale://`、`easytier://` 及自定义 `nameserver-policy`）与一键 TCP/HTTP 连通性探活。
- **Android Keystore 硬件密库**：所有 VPN 私钥与敏感凭据采用 AES-256-GCM 加密落盘于 `vpn_secrets.enc`，32 字节主密钥经由 `AndroidKeyStore` 硬件加密封装，启动时动态解封并经 JNI 注入 Go 内存，磁盘全程零明文。

### 3. 独立一级「诊断」页：出口 IP 纯净度、AI / 流媒体解锁与 20 站分流矩阵
- **双子选项卡与灵活检测目标**：顶部切换 `出口与风险` 与 `网站分流`，支持按 `当前出口`、`指定节点` 或 `本机直连` 三种目标发起探测，提供「一键全测」、**隐私打码开关**（一键隐藏敏感 IP 与地理细节）及检测摘要一键复制。
- **出口 IP 纯净度与多源风控画像**：以 `Cloudflare Trace` + `ip.net.coffee` 为主源（内存缓存 10 分钟），并自动降级至 `ipapi.is` / `ipinfo.io` / `ip-api.com` 与本地 `Country.mmdb`；支持多策略分组出口槽位对比、0–100 环形纯净度仪表盘、住宅/机房 IP 画像、ASN 归属、风险标签流与防风控建议。
- **5 大 AI 与 6 大流媒体并发解锁探测**：实时并行检测 **ChatGPT、Claude、Gemini、Perplexity、Copilot** 以及 **Netflix（区分完整解锁与仅自制剧）、Disney+、YouTube Premium、TikTok、Spotify、Bilibili 港澳台**，同时展示解锁地区中文名、延迟、命中规则与实际出站。
- **20 站高频分流矩阵与自定义域名检测**：支持输入任意域名、IP（含 IPv6）或 URL 实时查看命中规则、最终出站与连通延迟；内置 20 个国内外高频站点（国内直连、海外通用、开发社交、AI 服务、流媒体）并发流式探测，支持分类筛选、仅看异常与点击单站复测。

### 4. 「订阅」管理与 CameraX + ZXing 轻量扫码
- **四合一导入方式**：支持 `链接`、`文本`、`文件`（本地 `.yaml`）、`扫码` 四种入口，兼容 Clash / Mihomo YAML、Base64 订阅、`proxy-providers` 及多协议节点 URI（`vmess`、`vless`、`trojan`、`ss`、`ssr`、`hysteria2`、`tuic`、`wireguard`、`anytls` 等），自动执行跨源指纹去重。
- **极轻量原生扫码**：基于 **CameraX + ZXing Core** 实现二维码识别（含闪光灯控制与相册选图识别），不引入体积庞大的 ML Kit。
- **双策略一键切换**：支持在「智能纯手动分组」与「订阅原始分组」之间即时切换，自动前置已启用 VPN 内网分流规则，并兼容桌面端 MihomoTurbo 导出模板。

### 5. 「设置」四维分栏、4 套内置光学皮肤与原生系统集成
设置页顶部划分为 `代理` / `内核` / `外观` / `系统` 四个清晰子选项卡：
- **代理**：统一收口代理模式（`规则 / 全局 / 直连`）、免 Root 虚拟网卡 TUN（`VpnService + gVisor` 协议栈，Go `dialer.DefaultSocketHook` 经 JNI 直调 `VpnService.protect(fd)` 彻底防回环）、分应用代理（全部代理 / 白名单 / 黑名单，按应用名与包名快速检索）与允许局域网共享。
- **内核**：配置混合代理监听端口（HTTP / SOCKS5）、绕过局域网地址、IPv6 协议栈开关、被动实测峰值网速管理、低内存模式与 `GOMEMLIMIT` 软上限（`32 / 48 / 64 / 96 MB`）、内核日志级别，以及内置 `228.5 KB` 轻量 CN+Private `Country.mmdb`（开箱即用 `GEOIP,CN,DIRECT`，支持多镜像一键更新完整库或本地导入）。
- **外观（4 套双主题光学皮肤引擎）**：基于原生 Compose Canvas 零外部依赖绘制，内置 **原生默认**（零光场覆写纯色基线）、**极光琉璃**、**琥珀暖雾**、**翡翠深海** 4 套双主题光学皮肤；支持 **液态玻璃 / 云母 / 纯色** 三种表面材质、**通透琉璃 / 均衡护眼 / 柔雾沉浸** 预设、护眼遮罩强度、卡片通透度与圆角（8–20dp）实时预览调节及首帧外观缓存（消除冷启动闪烁）。
- **系统与 Android 原生体验**：
  - **诊断抽屉**：按需打开全屏「活跃连接」与「运行日志」抽屉，实时查看转发连接、命中规则与 VPN 握手日志。
  - **隐私优先 HTTPS 在线升级**：客户端不内置任何默认更新服务器地址，支持接入自建 Cloudflare R2 公开域名或前置 Worker + Bearer 令牌（令牌经 Android Keystore AES-256-GCM 硬件加密存储），支持冷启动静默检查微角标提醒、直连失败自动回退代理重试、64 位 SHA-256 强校验与系统安装器一键覆盖升级。
  - **自定义单行常驻通知与快捷磁贴**：采用定制单行通知布局实时展示运行模式、当前节点、上下行速率与一键「断开连接」按钮；支持下拉控制中心快捷磁贴（`TileService`）、Android 单色主题应用图标（Monochrome Adaptive Icon）与 Wi-Fi / 蜂窝网络切换自动清理旧连接及 DNS 缓存。

---

## 实机界面预览（Android 16 模拟器）

以下截图采集自 Android 16 模拟器（`Medium_Phone_API_36.1`，`x86_64`，`1080x2400 @ 420dpi`）真实运行态，完整覆盖最新 5 标签主框架、诊断双子页、设置四子页、深浅双主题及内置光学皮肤效果，实机检查零崩溃、零文字重叠、零溢出与零系统栏遮挡。

### 核心五页与设置分栏（原生浅色为主）

<table>
  <tr>
    <td align="center" width="25%">
      <img src="./docs/screenshots/light_proxy.png" alt="浅色代理首页" width="205" />
      <br />
      <sub><strong>代理首页（浅色）</strong><br />双列节点网格、4 项排序、悬浮启停与 Go 真实内存条</sub>
    </td>
    <td align="center" width="25%">
      <img src="./docs/screenshots/light_vpn.png" alt="浅色 VPN 中心" width="205" />
      <br />
      <sub><strong>VPN 中心（浅色）</strong><br />8 协议隧道管理、快捷导入与 LPM 路由冲突提示</sub>
    </td>
    <td align="center" width="25%">
      <img src="./docs/screenshots/light_subscriptions.png" alt="浅色订阅管理" width="205" />
      <br />
      <sub><strong>订阅管理（浅色）</strong><br />链接/文本/文件/扫码导入与纯手动防跳 IP 策略</sub>
    </td>
    <td align="center" width="25%">
      <img src="./docs/screenshots/light_diagnostics_exit.png" alt="浅色诊断出口与风险" width="205" />
      <br />
      <sub><strong>诊断 · 出口与风险</strong><br />出口 IP 纯净度画像、5 大 AI 与 6 大流媒体解锁</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="25%">
      <img src="./docs/screenshots/light_diagnostics_sites.png" alt="浅色诊断网站分流" width="205" />
      <br />
      <sub><strong>诊断 · 网站分流</strong><br />自定义域名探测与 20 站高频分流矩阵筛选</sub>
    </td>
    <td align="center" width="25%">
      <img src="./docs/screenshots/light_settings_proxy.png" alt="浅色设置代理页" width="205" />
      <br />
      <sub><strong>设置 · 代理</strong><br />规则/全局/直连、虚拟网卡 TUN 与分应用代理</sub>
    </td>
    <td align="center" width="25%">
      <img src="./docs/screenshots/light_settings_system.png" alt="浅色设置系统页" width="205" />
      <br />
      <sub><strong>设置 · 系统</strong><br />连接日志抽屉、HTTPS 在线升级与密库内存状态</sub>
    </td>
    <td align="center" width="25%">
      <img src="./docs/screenshots/dark_settings_core.png" alt="深色设置内核页" width="205" />
      <br />
      <sub><strong>设置 · 内核（深色）</strong><br />混合端口、被动峰值测速、GOMEMLIMIT 与 GeoIP</sub>
    </td>
  </tr>
</table>

### 深色主题与内置光学皮肤（极光琉璃 · 液态玻璃）

<table>
  <tr>
    <td align="center" width="25%">
      <img src="./docs/screenshots/dark_proxy.png" alt="深色代理首页" width="205" />
      <br />
      <sub><strong>代理首页（原生深色）</strong><br />#09090B / #111114 中性深色基线与 1dp 细线</sub>
    </td>
    <td align="center" width="25%">
      <img src="./docs/screenshots/dark_vpn.png" alt="深色 VPN 中心" width="205" />
      <br />
      <sub><strong>VPN 中心（原生深色）</strong><br />WireGuard / Tailscale / OpenVPN 隧道与路由探活</sub>
    </td>
    <td align="center" width="25%">
      <img src="./docs/screenshots/dark_skin_manager_aurora.png" alt="深色皮肤管理极光琉璃" width="205" />
      <br />
      <sub><strong>光学皮肤管理（深色）</strong><br />4 套双主题光学皮肤、液态玻璃材质与实时预览</sub>
    </td>
    <td align="center" width="25%">
      <img src="./docs/screenshots/light_proxy_aurora.png" alt="浅色极光琉璃代理首页" width="205" />
      <br />
      <sub><strong>极光琉璃（浅色代理页）</strong><br />Compose Canvas 多层径向光场与通透琉璃折射卡片</sub>
    </td>
  </tr>
</table>

---

## 工程验收与体积指标

### 自动化测试与静态检查结果

| 验收维度 | 检查项 | 实测结果 |
| --- | --- | --- |
| Go 核心静态检查 | `go vet -tags with_gvisor ./...` | **0 警告 / 0 错误** |
| Go 核心单元测试 | `go test -tags with_gvisor -count=1 ./...` | **7/7 包全部通过**（覆盖 `model`、`store`、`subscription`、8 协议 `vpn`、`proxycore`、`diagnostics`、`bridge`） |
| Android 单元测试 | `.\gradlew.bat testDebugUnitTest` | **73/73 用例全部通过**（覆盖 11 个测试套件：核心模型、状态容器、代理网格排序、光学皮肤、VPN 静态路由、诊断格式化、单行通知与在线升级） |
| Android Lint 静态检查 | `.\gradlew.bat lintDebug` | **0 Error / 0 代码 Warning** |
| 原生 JNI 与 16KB 页对齐 | `llvm-readelf` 强校验 | **全部 ELF LOAD 段 `Align=0x4000`（16KB 页对齐），5 个 JNI 导出符号完整** |
| Android 16 模拟器双主题验收 | `Medium_Phone_API_36.1`（`x86_64`，`1080x2400 @ 420dpi`） | **0 Crash / 0 CheckJNI 报错**，5 标签主界面、光学皮肤与深浅双主题全量实机截屏验收通过，Go 内核常态内存约 `9.6 MB` |

### Release `arm64-v8a` APK 实测体积构成

| 产物 / 组成项 | 实测体积 | 技术说明 |
| --- | --- | --- |
| `app-release.apk`（单 `arm64-v8a`） | **25.64 MB**（`26,887,736 bytes`） | 开启 R8 全量裁剪、资源压缩与 `useLegacyPackaging = true` 压缩打包，安装解压后完整兼容 Android 15/16 16KB 内存页设备，较未压缩打包 67.34 MB 直降超 61% |
| 核心库：`libmihomocore.so`（全 8 协议 + 诊断引擎） | **23.00 MB**（压缩后；解压后 `65.23 MB`） | 启用 `-tags "with_gvisor,cmfa,with_low_memory,no_fake_tcp"`、`-trimpath`、`-ldflags="-s -w"` 与 APSv2 动态重定位压缩（`-Wl,--pack-dyn-relocs=android`） |
| 应用代码：R8 单 DEX（`classes.dex`） | **1.85 MB**（压缩后；解压后 `3.92 MB`） | Kotlin + Jetpack Compose + 光学皮肤引擎 + 诊断界面 + 在线升级 + CameraX + ZXing Core 全量逻辑，零 `material-icons-extended` / ML Kit |
| 内置地理库：轻量 CN+Private `Country.mmdb` | **103.1 KB**（压缩后；原始 `228.5 KB`） | 开箱即用 `GEOIP,CN,DIRECT`，完整版支持在设置页按需联网更新或本地导入 |

---

## 系统架构

```mermaid
flowchart TB
    subgraph UI["Android 原生 UI 层 (Kotlin + Jetpack Compose + 原生光学皮肤引擎)"]
        ProxyUI["代理首页 (双列网格 / 地区折叠 / 悬浮启停 / Go 内存条)"]
        VpnUI["VPN 中心 (8 协议管理 / 快捷导入 / LPM 路由冲突检测)"]
        SubUI["订阅管理与 CameraX + ZXing 轻量扫码"]
        DiagUI["独立诊断页 (出口风险画像 / AI 与流媒体解锁 / 20 站分流)"]
        SetUI["设置四子页 (代理 / 内核 / 4 套光学皮肤 / 系统与在线升级)"]
        Tile["Quick Settings 下拉快捷磁贴"]
    end

    subgraph AndroidSys["Android 系统、状态与升级层"]
        State["AppStateHolder (StateFlow 单一状态源 + AppearanceCache)"]
        VpnSvc["MihomoVpnService (VpnService + 单行实时网速通知)"]
        Keystore["VaultKeyManager & UpdateTokenStore (Android Keystore 加密封装)"]
        Updater["AppUpdateClient & AppInstaller (HTTPS/R2 更新 + SHA-256 校验)"]
        NetMon["ConnectivityManager 网络切换监听"]
    end

    subgraph Bridge["单进程 JNI 原生桥接层 (C + CGO c-shared)"]
        KotlinBridge["CoreBridge.kt (JSON-RPC + 异步事件回调 + protectSocket)"]
        CShim["core/cmd/androidlib (16KB 页对齐 + APSv2 重定位压缩)"]
    end

    subgraph GoCore["内嵌 Go 核心层 (libmihomocore.so)"]
        Router["core/bridge (JSON-RPC 路由器与事件广播)"]
        CoreMgr["core/proxycore (Mihomo v1.19.34 / TUN FD / 实测网速 / GOMEMLIMIT)"]
        VPNMod["core/vpn (8 协议构建 / 导入 / OpenVPN 路由 / AES-GCM 密库)"]
        DiagMod["core/diagnostics (出口风险多源探测 / 5 AI + 6 流媒体 / 20 站矩阵)"]
        SubMod["core/subscription (YAML/Base64/URI 解析去重 / 纯手动分组模板)"]
    end

    ProxyUI --> State
    VpnUI --> State
    SubUI --> State
    DiagUI --> State
    SetUI --> State
    Tile --> VpnSvc
    State <--> VpnSvc
    State <--> KotlinBridge
    State <--> Updater
    VpnSvc <--> KotlinBridge
    Keystore --> KotlinBridge
    Keystore --> Updater
    NetMon --> VpnSvc
    KotlinBridge <--> CShim
    CShim <--> Router
    Router --> CoreMgr
    Router --> VPNMod
    Router --> DiagMod
    Router --> SubMod
    CoreMgr -- "dialer.DefaultSocketHook -> protect(fd)" --> CShim
```

---

## 目录结构

| 路径 | 说明 |
| --- | --- |
| `AGENTS.md` | 工程规范、七项核心不变量、模块契约与标准验证流程 |
| `core/` | 独立 Go Module（`mihomoturbo-phone/core`），含 `model`、`store`、`subscription`、`vpn`、`proxycore`、`diagnostics`、`bridge` |
| `core/cmd/androidlib/` | Android JNI 共享库编译入口（输出 16KB 对齐的 `libmihomocore.so`） |
| `android/` | Android Gradle 工程（Gradle 8.11.1 + AGP 8.7.3 + Kotlin 2.1.0 + Jetpack Compose） |
| `android/app/src/main/java/com/mihomoturbo/phone/ui/` | Compose 界面层，包含 `theme/`（4 套光学皮肤）、`proxy/`、`vpn/`、`subscriptions/`、`diagnostics/`、`settings/`、`icons/` |
| `android/app/src/main/java/com/mihomoturbo/phone/update/` | 隐私优先 HTTPS / R2 在线升级客户端、Keystore 令牌密库与 FileProvider 安装引导 |
| `android/app/src/main/assets/geo/` | 内置轻量 CN+Private `Country.mmdb` 离线地理库（228.5 KB） |
| `android/app/src/main/res/` | 自适应与单色主题应用图标、单行常驻通知布局、Edge-to-Edge 深浅主题与备份排除规则 |
| `version.properties` | 基线版本配置（首个 Release 与手动大版本跃升下限） |
| `.github/workflows/` | GitHub Actions 自动编译发版（`release.yml`）与 PR 持续质检（`ci.yml`）流水线 |
| `scripts/build-core.ps1` | Windows 自动定位本机 Android NDK 并交叉编译 16KB 页对齐与重定位压缩的 `libmihomocore.so` |
| `scripts/build-core.sh` | Linux / macOS 跨平台 JNI 核心编译脚本（含 16KB 对齐与 5 个 JNI 符号完整性强校验） |
| `scripts/build-apk.ps1` | 串联 Go 单元测试、JNI 核心编译、Android 单测/Lint 与 APK 打包并输出体积报告 |
| `scripts/release_version.py` | 基于 Git 标签与中文提交规范的语义化版本号自动递进及 Release Notes 生成引擎 |
| `scripts/r2_manifest.py` | Cloudflare R2 在线升级清单（`latest.json`）生成与 SHA-256 校验脚本 |
| `scripts/publish-release.ps1` | Windows 一键版本预览、UTF-8 中文提交与触发 GitHub 自动发布辅助脚本 |
| `docs/screenshots/` | Android 16 模拟器最新双主题与光学皮肤实机验收截图归档 |

---

## 开发环境与构建说明

### 前置依赖

| 工具 | 版本建议 | 说明 |
| --- | --- | --- |
| **Go** | `1.26+` | 用于本机单元测试与交叉编译内嵌 Mihomo 核心 |
| **JDK** | `JDK 21`（Android Studio JBR） | 运行 Gradle 8.11.1 与 Android 构建任务 |
| **Android SDK** | API `35`（Android 15） | 需包含 `platforms/android-35`、`platform-tools`（建议配置 `ANDROID_HOME` 并加入 `PATH`） |
| **Android NDK** | `r27c`（`27.2.12479018`）或更高 27.x/28.x | 需支持 Android 15/16 16KB 内存页对齐与 APSv2 重定位压缩链接参数 |

### 1. 运行 Go 核心检查与单元测试

```powershell
Push-Location .\core
$env:CGO_ENABLED = "0"
go vet -tags with_gvisor ./...
go test -tags with_gvisor -v -count=1 ./...
Pop-Location
```

### 2. 编译内嵌 JNI 核心库

```powershell
# 编译 arm64-v8a（真机发布默认）
.\scripts\build-core.ps1 -Abi arm64-v8a

# 编译 x86_64（本地模拟器调试）
.\scripts\build-core.ps1 -Abi x86_64

# 同时编译双架构
.\scripts\build-core.ps1 -Abi all
```

编译产物会输出至 `android/app/src/main/jniLibs/<abi>/libmihomocore.so`（不纳入 Git 版本库）。

### 3. 一键打包 APK

```powershell
# 默认打包 arm64-v8a Release APK（含 R8 裁剪与资源压缩）
.\scripts\build-apk.ps1

# 打包 x86_64 Debug APK 供本地模拟器安装联调
.\scripts\build-apk.ps1 -DebugEmulator

# 打包前同时运行 Android 单元测试与 Lint 静态检查
.\scripts\build-apk.ps1 -RunAndroidChecks
```

若需使用正式签名密钥打包 Release APK，可通过环境变量传入：`MIHOMO_KEYSTORE_PATH`、`MIHOMO_KEYSTORE_PASSWORD`、`MIHOMO_KEY_ALIAS`、`MIHOMO_KEY_PASSWORD`；未提供时自动回退为本地 debug 签名以便直接安装测试。

---

## GitHub 自动编译、Releases 与 Cloudflare R2 在线升级

仓库已集成 GitHub Actions 编译与发布流水线（[`.github/workflows/release.yml`](./.github/workflows/release.yml) 与 [`.github/workflows/ci.yml`](./.github/workflows/ci.yml)）。**日常普通 `git push` 仅同步代码，不会触发 GitHub 编译与发布**；仅当执行本地 `scripts/publish-release.ps1` 推送 `vX.Y.Z` 发布标签（或在 GitHub Actions 网页端手动触发）时，才会自动执行 **Go 单测 -> NDK r27c 交叉编译 16KB 对齐 JNI 核心 -> Android 单测与 Lint -> Release APK 打包 -> 发布 GitHub Release（含 SHA-256 校验文件与中文更新日志）-> 可选同步 Cloudflare R2**。

### 自动版本号递进规则

版本递进引擎（[`scripts/release_version.py`](./scripts/release_version.py)）以仓库最新 `vX.Y.Z` Git 标签为基线，结合增量提交的中文规范前缀自动推算下一版本，并按 `major * 1_000_000 + minor * 1_000 + patch` 生成严格单调递增的 Android `versionCode`：

| 提交类型 / 触发情形 | 版本号递进规则 | 示例 |
| --- | --- | --- |
| 仓库尚无历史 `vX.Y.Z` 标签 | 读取根目录 `version.properties` 首次发布 | `v1.0.0`（`versionCode: 1000000`） |
| 破坏性变更（`!:` / `！:` 或正文含 `破坏性变更:` / `BREAKING CHANGE:`） | 主版本号 +1（`MAJOR`） | `v1.1.2` -> `v2.0.0` |
| 新增功能（`新增:` / `新增(...):` / `feat`） | 次版本号 +1（`MINOR`） | `v1.0.0` -> `v1.1.0` -> `v1.2.0` |
| 修复、优化、重构、构建、维护等代码变更（`修复` / `优化` / `重构` / `构建`） | 修订号 +1（`PATCH`） | `v1.1.0` -> `v1.1.1` |
| 仅修改文档（全部为 `文档:` 或仅改动 `*.md` / `docs/**`）或包含 `[skip release]` | 自动跳过发布 | 不产生冗余 Release |

### 日常开发与发布方式

1. **日常提交与普通推送（不触发编译）**：常规开发直接 `git commit` + `git push origin main` 即可同步代码至 GitHub，不会消耗 Actions 构建时长或产生冗余 Release。
2. **使用一键发布脚本触发 GitHub 编译与发版（Windows PowerShell）**：
   ```powershell
   # 仅预览下次发布将递进的目标版本号与中文 Release Notes（不打标、不推送）
   .\scripts\publish-release.ps1 -DryRun

   # 一键暂存改动、UTF-8 中文提交、推送 main 并自动创建推送 vX.Y.Z 标签触发 GitHub 编译发版
   .\scripts\publish-release.ps1 -All -CommitMessage "新增(功能): 描述本次新功能"

   # 将当前已提交的 main 分支推送并自动打标触发编译发版
   .\scripts\publish-release.ps1

   # 显式跃升次版本或指定版本号并打标推送（如强制发布文档更新或大版本跃升）
   .\scripts\publish-release.ps1 -Bump minor
   .\scripts\publish-release.ps1 -Version 2.0.0
   ```
3. **GitHub 网页端手动触发**：在仓库 `Actions -> 自动编译与发布 Release -> Run workflow` 中支持手动选择递进类型（`auto` / `minor` / `patch` / `major`）、自定义版本号、额外打包 `x86_64` APK 或创建 Draft / Pre-release。

### 配置正式 Release 签名 Secrets（推荐，支持手机端无缝覆盖升级）

未配置签名密钥时，CI 会自动回退为临时 Debug 签名以便立即产出可安装 APK；但临时签名每次运行均不同，跨版本升级时 Android 会提示签名冲突。建议在 GitHub 仓库 `Settings -> Secrets and variables -> Actions` 中配置以下 4 项 Secrets 以启用持久化正式签名：

| Secret 名称 | 说明 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | `.jks` / `.keystore` 文件的 Base64 编码内容 |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore 仓库密码 |
| `ANDROID_KEY_ALIAS` | 签名密钥别名（Alias） |
| `ANDROID_KEY_PASSWORD` | 签名密钥密码 |

本地生成签名密钥并导出 Base64 的参考命令（Windows PowerShell）：

```powershell
keytool -genkeypair -v -keystore mihomoturbo-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias mihomoturbo
[Convert]::ToBase64String([IO.File]::ReadAllBytes("mihomoturbo-release.jks")) | Set-Clipboard
```

> 请勿将 `.jks` / `.keystore` 文件提交至 Git 仓库（`.gitignore` 已默认排除）。

### 同步发布至 Cloudflare R2（支持私有仓库手机端在线升级）

为便于私有 GitHub 仓库在不公开代码、不分发 GitHub Token 的前提下向手机端提供稳定的 HTTPS 在线更新源，发布流水线在 `gh release create` 之后自动串联了 **Cloudflare R2 两阶段原子同步** 步骤：

- 打包完成后自动运行 [`scripts/r2_manifest.py`](./scripts/r2_manifest.py) 生成全相对路径的 `latest.json`（含精确 `sizeBytes`、`sha256`、`abi` 与零表情符号中文更新说明）。
- 先上传不可变版本归档产物（`releases/<tag>/*.apk` 与 `SHA256SUMS.txt`），全部成功后再于正式版（非 Pre-release）最后覆盖 `latest.json`，避免手机端读到半成品清单；Draft 草稿发布自动跳过同步。
- 当 4 项必填 Secrets 均未配置时，CI 自动跳过 R2 同步并在摘要给出提示；若仅配置了其中部分项，CI 将立即报错列出缺失项以防隐性发布断链。

#### 1. 配置 Cloudflare R2 Secrets

| Secret 名称 | 是否必填 | 说明 |
| --- | --- | --- |
| `R2_ENDPOINT` | 必填 | Cloudflare R2 S3 API 端点，例如 `https://<ACCOUNT_ID>.r2.cloudflarestorage.com` |
| `R2_BUCKET` | 必填 | 目标 R2 存储桶名称，例如 `mihomoturbo-releases` |
| `R2_ACCESS_KEY_ID` | 必填 | 具备目标存储桶对象读写权限的 R2 API Token Access Key ID |
| `R2_SECRET_ACCESS_KEY` | 必填 | 对应的 R2 API Token Secret Access Key |
| `R2_PREFIX` | 可选 | 桶内对象前缀路径，例如 `mihomoturbo`（自动去除首尾 `/`；留空则直接写入桶根目录） |
| `R2_PUBLIC_BASE_URL` | 可选 | 桶根目录对应的公开访问域名（例如 `https://updates.example.com`），仅用于 GitHub Actions 运行摘要展示预览链接，不会写入 `latest.json` 或 APK |

#### 2. R2 存储桶目录结构与缓存策略

若配置 `R2_PREFIX=mihomoturbo`，对象路径统一前置 `mihomoturbo/`（未配置则直接位于根目录）：

```text
<prefix>/
  latest.json                                  # Content-Type: application/json; charset=utf-8
                                               # Cache-Control: no-cache, no-store, must-revalidate
  releases/
    v1.2.0/
      MihomoTurbo-v1.2.0-arm64-v8a.apk         # Content-Type: application/vnd.android.package-archive
                                               # Cache-Control: public, max-age=31536000, immutable
      MihomoTurbo-v1.2.0-x86_64.apk            # 仅勾选 include_x86_64 时产出
      SHA256SUMS.txt                           # Content-Type: text/plain; charset=utf-8
                                               # Cache-Control: public, max-age=31536000, immutable
```

`latest.json` 中的产物路径始终使用相对路径（`releases/<tag>/<fileName>`），后续更换自定义域名或前置 Worker 路由时无需重写历史清单。

#### 3. 公开域名直连或可选 Cloudflare Worker Bearer 鉴权

- **方式 A：R2 自定义域名公开分发**：在 Cloudflare 控制台为目标 R2 存储桶绑定自定义域名（例如 `https://updates.example.com`），手机端只需填写该 HTTPS 地址即可直连，无需填写访问令牌。
- **方式 B：前置 Cloudflare Worker + Bearer 令牌私密分发**：保持 R2 存储桶为私有状态，部署一个绑定该桶（变量名 `UPDATES_BUCKET`）并设置 Secret `UPDATE_AUTH_TOKEN` 的 Worker：

```javascript
export default {
  async fetch(request, env) {
    if (request.method !== "GET" && request.method !== "HEAD") {
      return new Response("Method Not Allowed", { status: 405 });
    }

    const expected = `Bearer ${env.UPDATE_AUTH_TOKEN || ""}`;
    const actual = request.headers.get("Authorization") || "";
    if (!env.UPDATE_AUTH_TOKEN || actual !== expected) {
      return new Response("Unauthorized", {
        status: 401,
        headers: { "WWW-Authenticate": "Bearer" },
      });
    }

    const url = new URL(request.url);
    const key = decodeURIComponent(url.pathname).replace(/^\/+/, "");
    if (!key || key.includes("..") || key.includes("\\")) {
      return new Response("Bad Request", { status: 400 });
    }

    const allowed =
      key === "latest.json" ||
      key.endsWith("/latest.json") ||
      key.startsWith("releases/") ||
      key.includes("/releases/");
    if (!allowed) {
      return new Response("Not Found", { status: 404 });
    }

    const object = await env.UPDATES_BUCKET.get(key);
    if (!object) {
      return new Response("Not Found", { status: 404 });
    }

    const headers = new Headers();
    object.writeHttpMetadata(headers);
    headers.set("etag", object.httpEtag);
    headers.set("Content-Length", String(object.size));
    if (key === "latest.json" || key.endsWith("/latest.json")) {
      headers.set("Cache-Control", "no-cache, no-store, must-revalidate");
    }
    return new Response(request.method === "HEAD" ? null : object.body, { headers });
  },
};
```

#### 4. 手机端配置方法（「设置 -> 系统 -> 在线升级」）

出于隐私与安全原则，客户端**绝不内置默认升级服务器地址**；未配置服务器地址时禁止检查更新且不会发起任何外部网络请求。

1. 打开手机端 **MihomoTurbo**，进入底栏 **设置** -> 顶部 **系统** -> **在线升级** 卡片，点击 **配置服务器**。
2. 填写 **升级服务器地址**（仅允许 `https://`），以下三种格式均自动兼容：
   - 根域名：`https://updates.example.com`（自动请求 `/latest.json`）
   - 带前缀路径：`https://updates.example.com/mihomoturbo`（自动请求 `/mihomoturbo/latest.json`）
   - 完整清单链接：`https://updates.example.com/mihomoturbo/latest.json`
3. 若使用 Worker 私有鉴权，填写可选 **访问令牌**（不含 `Bearer ` 前缀）；令牌通过 Android Keystore AES-256-GCM 硬件加密持久化，绝不以明文落盘，且仅向同源 HTTPS 请求发送。
4. 保存后点击 **检查更新** 即可拉取最新版本；后续应用冷启动将静默检查一次并在底栏「设置」显示微角标提醒。网络请求默认直连优先，若代理运行中直连失败将自动回退经由本地混合代理重试；APK 下载完成后自动执行 64 位 SHA-256 强校验并通过系统安装器拉起覆盖安装（建议提前配置 `ANDROID_KEYSTORE_*` 正式签名 Secrets 以确保无缝覆盖）。

---

## 隐私与本地数据说明

- 所有订阅源、分流策略、VPN 档案、外观配置与被动实测速率均仅保存在本机应用私有目录，不包含任何遥测、统计上报或未经授权的外部网络请求。
- VPN 敏感凭据与在线升级访问令牌均通过 Android Keystore 硬件保护的密钥经 AES-256-GCM 加密存储，且应用显式禁用系统云备份（`allowBackup="false"`）。
- 卸载应用后，所有本地数据、GeoIP 缓存与 VPN 状态目录会随应用私有目录一并清除。
