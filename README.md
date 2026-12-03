<div align="center">
  <h1>MihomoTurbo 手机版（Android）</h1>
  <p><strong>轻便小巧、克制精致的 Android 原生代理与多协议 VPN 客户端</strong></p>
  <p>Kotlin + Jetpack Compose + 内嵌 Go Mihomo (v1.19.34) 单进程 JNI 架构 · 完整 8 协议 VPN 中心 · 零表情符号极简美学</p>
</div>

---

## 项目简介

**MihomoTurbo 手机版**基于桌面端 MihomoTurbo Pro 的精简模式与多协议 VPN 引擎重新设计，面向 Android 8.0 及以上设备（`minSdk 26`，全面适配 Android 15/16 16KB 内存页对齐规范）。

应用刻意剥离桌面端重型诊断与专家优化模块，将体积、内存与交互全部聚焦在手机日常最高频的核心体验上：
- **单进程原生轻量架构**：无 WebView、无 Flutter 引擎、无独立子进程常驻开销，结合 R8 全量裁剪、`arm64-v8a` 单架构发布包与 Android APSv2 动态重定位压缩，保持极低内存与紧凑体积。
- **精简 4 标签与克制美学**：底栏固定为 `代理` / `VPN` / `订阅` / `设置` 四个高频标签，严格延续 Linear / Apple 中性色板、1dp 细线描边与零表情符号规范，支持跟随系统深浅色与顶栏一键切换。
- **防风控手动策略**：默认智能分组全部采用纯手动 `select` 策略组（`节点选择`、`VPN 出口`、`AI 专用`、`流媒体解锁`、`<中文地区>节点`），杜绝自动跳 IP 引发的服务风控；同时完整兼容订阅原始分组模式。

---

## 核心功能特性

### 1. 精简模式首屏「代理」页（1:1 复刻桌面精简模式）
- **核心控制卡片**：集成代理总开关、`规则 / 全局 / 直连` 三态分段开关，以及 `虚拟网卡 TUN`、`分应用代理`、`局域网共享` 三个高频快捷状态芯片。
- **单手高频操控**：横向策略组胶囊、实时节点搜索、排序循环（默认序 / 按延迟 / 按速度）、单节点与整组延迟测速、以及单列紧凑节点卡片（自动剥离国旗 Emoji，清晰展示中文地区名、协议徽章与被动实测峰值 `Mbps`）。
- **被动实测峰值网速与一键释存**：日常浏览或下载时通过 250ms 采样与 2s 持续滑窗自动记录节点真实吞吐峰值并持久化反哺展示；底部紧凑遥测条实时呈现上下行速率与内存占用，点击内存胶囊即可立即触发 Go GC 与内存归还。

### 2. 完整 8 协议「VPN 中心」
- **零配置组网**：内置纯 Go 编译的 **Tailscale**（支持自定义 Headscale 与日志自动捕获浏览器授权链接）、**EasyTier**（多 Peer 与实例状态追踪）与 **ZeroTier**（自动提取 10 位节点 ID、SSO 授权链接与自定义 Planet/Moon）。
- **点对点与企业隧道**：完整支持 **WireGuard / AmneziaWG**、**OpenVPN**（支持内联证书）、**SSH**、**MASQUE** 与 **TrustTunnel**。
- **多形态导入与独立运行**：支持 `.conf` / `.ovpn` / YAML 一键导入与扫码导入、内网 CIDR 与域名分流前置规则、协议自动 DNS（`tailscale://`、`easytier://` 及自定义 `nameserver-policy`）、TCP/HTTP 连通性探活，以及无订阅节点的**独立 VPN 运行模式**。
- **Keystore 硬件保护 AES-256-GCM 密库**：所有 VPN 私钥与凭据均以 AES-256-GCM 加密保存在 `vpn_secrets.enc`，32 字节主密钥由 Android Keystore 硬件加密封装，应用启动时动态解封并经 JNI 注入 Go 内存，绝不落盘明文密钥。

### 3. 「订阅」管理与 CameraX + ZXing 轻量扫码
- 支持订阅链接、剪贴板文本、本地 `.yaml` 文件与多协议节点 URI（`vmess`、`vless`、`trojan`、`ss`、`ssr`、`hysteria2`、`tuic`、`wireguard`、`anytls` 等）解析与指纹去重。
- 基于 **CameraX + ZXing Core** 实现极轻量二维码扫码（含闪光灯切换与相册选图识别），无需引入体积庞大的 ML Kit。
- 支持一键切换「智能纯手动分组」与「订阅原始分组」，并兼容桌面端 MihomoTurbo 导出配置模板。

### 4. 「设置」、分应用代理、诊断抽屉与 Android 原生系统集成
- **免 Root 虚拟网卡 TUN**：通过 Android `VpnService` 结合 Mihomo `gVisor` TUN 协议栈接管系统流量，并经 JNI 直调 `VpnService.protect(fd)` 彻底避免出站回环；同时支持纯本地 MixedPort 代理模式。
- **分应用代理**：支持全部代理、白名单（仅选中应用走代理）与黑名单（跳过选中应用）三种模式，按应用名称与包名快速搜索筛选。
- **系统级保活与快捷操控**：常驻前台实时网速通知（实时刷新当前节点、模式、上下行速率与一键「断开连接」动作）、系统下拉控制中心快捷磁贴（`TileService` 同步状态与一键启停），以及 Wi-Fi / 蜂窝网络切换自动清理旧连接与 DNS 缓存。
- **轻量诊断与离线 GeoIP**：按需展开「活跃连接」与「运行日志」全屏抽屉便于排查代理与 VPN 握手日志；内置 228.5 KB 轻量 CN+Private `Country.mmdb` 实现开箱即用国内直连，设置页支持多镜像一键更新完整版数据库或本地导入。

---

## 工程验收与体积指标

### 自动化测试与静态检查结果

| 验收维度 | 检查项 | 实测结果 |
| --- | --- | --- |
| Go 核心静态检查 | `go vet -tags with_gvisor ./...` | **0 警告 / 0 错误** |
| Go 核心单元测试 | `go test -tags with_gvisor -count=1 ./...` | **6/6 包全部通过**（覆盖 `model`、`store`、`subscription`、8 协议 `vpn`、`proxycore`、`bridge`） |
| Android 单元测试 | `.\gradlew.bat :app:testDebugUnitTest` | **13/13 用例全部通过** |
| Android Lint 静态检查 | `.\gradlew.bat :app:lintDebug` | **0 Error / 0 代码 Warning** |
| 原生 JNI 与页对齐校验 | `llvm-readelf` 与 `zipalign -c -P 16` | **全部 4 个 LOAD 段 `Align=0x4000`（16KB 页对齐），5 个 JNI 导出符号完整** |
| Android 16 模拟器实机验证 | `x86_64`（`1080x2400 @ 420dpi`）冷启动与端到端导入 | **0 Crash / 0 CheckJNI 报错**，`libmihomocore.so` 16KB 对齐直映加载成功，`vpn_secrets.enc` 磁盘 **0 明文私钥** |
| 全屏弹窗系统栏优化 | Commit `0c3ea01`（VPN 编辑器 / 分应用 / 连接与日志抽屉） | 消除全屏 `Dialog` 浅色状态栏半透明蒙层并同步深浅系统栏图标，复验单测 13/13、Lint 0 警告、`app-release.apk` 67.34 MB |

### Release `arm64-v8a` APK 实测体积构成

| 产物 / 组成项 | 实测体积 | 技术说明 |
| --- | --- | --- |
| `app-release.apk`（单 `arm64-v8a`） | **67.34 MB** | 开启 R8 全量裁剪、资源压缩与 `useLegacyPackaging = false`，满足 `zipalign -P 16` 严格 16KB 页对齐 |
| 核心库：`libmihomocore.so`（全 8 协议） | **64.71 MB**（未压缩 `STORED`） | 启用 `-tags "with_gvisor,cmfa,with_low_memory,no_fake_tcp"` 与 APSv2 动态重定位压缩（`-Wl,--pack-dyn-relocs=android`），较优化前 72.52 MB 直降 7.81 MB |
| 应用代码：R8 单 DEX（`classes.dex`） | **1.60 MB**（压缩后） | Kotlin + Jetpack Compose + CameraX + ZXing Core 全量逻辑，零 `material-icons-extended` / ML Kit |
| 内置地理库：轻量 CN+Private `Country.mmdb` | **228.5 KB** | 开箱即用 `GEOIP,CN,DIRECT`，完整版支持在设置页按需一键更新 |
| Zip / AAB 网络分发压缩体积 | **约 24 MB** | APK 内 `.so` 按 Android 15/16 规范采用未压缩 `STORED` 直接内存映射（安装时免二次解压到 `/data/app/.../lib`，降低实际装机磁盘占用），网络压缩分发体积约 24 MB |

---

## 实机界面预览（Android 16 模拟器）

以下截图采集自 Android 16 模拟器（`x86_64`，`1080x2400 @ 420dpi`）真实运行态，覆盖浅色核心四页、深色主题实时切换及冷启动空状态引导，全界面严格零表情符号与 1dp 细线规范。

### 核心四页（浅色模式）

<table>
  <tr>
    <td align="center" width="25%">
      <img src="./docs/screenshots/light_proxy.png" alt="浅色代理主页" width="210" />
      <br />
      <sub><strong>代理主页（精简模式）</strong><br />核心控制卡、纯手动策略组与多地区节点</sub>
    </td>
    <td align="center" width="25%">
      <img src="./docs/screenshots/light_vpn.png" alt="浅色 VPN 中心" width="210" />
      <br />
      <sub><strong>VPN 中心（8 协议）</strong><br />WireGuard / Tailscale 隧道卡片与快捷导入</sub>
    </td>
    <td align="center" width="25%">
      <img src="./docs/screenshots/light_subscriptions.png" alt="浅色订阅管理" width="210" />
      <br />
      <sub><strong>订阅管理与扫码</strong><br />本地 YAML 导入、指纹去重与双策略切换</sub>
    </td>
    <td align="center" width="25%">
      <img src="./docs/screenshots/light_settings.png" alt="浅色设置页" width="210" />
      <br />
      <sub><strong>设置与分应用代理</strong><br />端口、局域网共享与低内存内核参数</sub>
    </td>
  </tr>
</table>

### 深色模式切换、安全状态与冷启动引导

<table>
  <tr>
    <td align="center" width="33%">
      <img src="./docs/screenshots/dark_settings.png" alt="深色设置页顶部" width="230" />
      <br />
      <sub><strong>深色设置页（顶部）</strong><br />顶栏深浅主题一键实时切换（#09090B / #111114）</sub>
    </td>
    <td align="center" width="33%">
      <img src="./docs/screenshots/dark_settings_bottom.png" alt="深色设置页底部" width="230" />
      <br />
      <sub><strong>深色设置页（底部）</strong><br />内置 228.5 KB GeoIP 与 Android Keystore AES-256-GCM 状态</sub>
    </td>
    <td align="center" width="33%">
      <img src="./docs/screenshots/mt_cold_start.png" alt="浅色冷启动空状态" width="230" />
      <br />
      <sub><strong>冷启动空状态引导</strong><br />引导导入订阅或直接启用独立 VPN 模式</sub>
    </td>
  </tr>
</table>

---

## 系统架构

```mermaid
flowchart TB
    subgraph UI["Android 原生 UI 层 (Kotlin + Jetpack Compose)"]
        ProxyUI["代理主页 (精简模式复刻)"]
        VpnUI["VPN 中心 (8 协议管理与导入)"]
        SubUI["订阅管理与 CameraX/ZXing 扫码"]
        SetUI["设置 / 分应用代理 / 连接与日志抽屉"]
        Tile["Quick Settings 下拉快捷磁贴"]
    end

    subgraph AndroidSys["Android 系统与状态层"]
        State["AppStateHolder (StateFlow 单一状态源)"]
        VpnSvc["MihomoVpnService (VpnService + 实时网速通知)"]
        Keystore["VaultKeyManager (Android Keystore 密钥封装)"]
        NetMon["ConnectivityManager 网络切换监听"]
    end

    subgraph Bridge["JNI 原生桥接层 (C + CGO c-shared)"]
        KotlinBridge["CoreBridge.kt (JSON-RPC + 异步回调 + protectSocket)"]
        CShim["core/cmd/androidlib (16KB 页对齐 ELF)"]
    end

    subgraph GoCore["内嵌 Go 核心层 (libmihomocore.so, -tags with_gvisor,cmfa,with_low_memory,no_fake_tcp)"]
        Router["core/bridge (JSON-RPC 路由器与事件广播)"]
        CoreMgr["core/proxycore (Mihomo v1.19.34 / TUN FD / 实测网速 / 低内存)"]
        VPNMod["core/vpn (8 协议构建 / 导入 / 状态追踪 / AES-GCM 密库)"]
        SubMod["core/subscription (YAML/Base64/URI 解析去重 / 双策略模板)"]
    end

    ProxyUI --> State
    VpnUI --> State
    SubUI --> State
    SetUI --> State
    Tile --> VpnSvc
    State <--> VpnSvc
    State <--> KotlinBridge
    VpnSvc <--> KotlinBridge
    Keystore --> KotlinBridge
    NetMon --> VpnSvc
    KotlinBridge <--> CShim
    CShim <--> Router
    Router --> CoreMgr
    Router --> VPNMod
    Router --> SubMod
    CoreMgr -- "dialer.DefaultSocketHook -> protect(fd)" --> CShim
```

---

## 目录结构

| 路径 | 说明 |
| --- | --- |
| `AGENTS.md` | 工程规范、核心不变量、模块契约与标准验证流程 |
| `core/` | 独立 Go Module（`mihomoturbo-phone/core`），包含代理内核、订阅、8 协议 VPN、纯 Go JSON-RPC 与 JNI 入口 |
| `core/cmd/androidlib/` | Android JNI 共享库编译入口（输出 `libmihomocore.so`） |
| `android/` | Android Gradle 工程（Gradle 8.11.1 + AGP 8.7.3 + Kotlin 2.1.0 + Jetpack Compose） |
| `android/app/src/main/assets/geo/` | 内置轻量 CN+Private `Country.mmdb` 离线地理库（228.5 KB） |
| `android/app/src/main/res/` | 应用多分辨率与自适应图标、中文文案、Edge-to-Edge 深浅主题与备份排除规则 |
| `version.properties` | 基线版本配置（首个 Release 与手动大版本跃升下限） |
| `.github/workflows/` | GitHub Actions 自动编译发版（`release.yml`）与 PR 持续质检（`ci.yml`）流水线 |
| `scripts/build-core.ps1` | Windows 自动定位本机 Android NDK 并交叉编译 16KB 页对齐与重定位压缩的 `libmihomocore.so` |
| `scripts/build-core.sh` | Linux / macOS 跨平台 JNI 核心编译脚本（含 16KB 对齐与 5 个 JNI 符号完整性强校验） |
| `scripts/build-apk.ps1` | 串联 Go 单元测试、JNI 核心编译与 Gradle APK 打包并统计体积 |
| `scripts/release_version.py` | 基于 Git 标签与中文提交规范的语义化版本号自动递进及 Release Notes 生成引擎 |
| `scripts/publish-release.ps1` | Windows 一键版本预览、UTF-8 中文提交与触发 GitHub 自动发布辅助脚本 |
| `docs/screenshots/` | Android 16 模拟器实机双主题验收截图归档 |

---

## 开发环境与构建说明

### 前置依赖

| 工具 | 版本建议 | 说明 |
| --- | --- | --- |
| **Go** | `1.26+` | 用于单元测试与交叉编译内嵌 Mihomo 核心 |
| **JDK** | `JDK 21`（Android Studio JBR） | 运行 Gradle 8.11.1 与 Android 构建任务 |
| **Android SDK** | API `35`（Android 15） | 需包含 `platforms/android-35` 与 `platform-tools` |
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

## GitHub 自动编译与 Releases 自动发布

仓库已集成 GitHub Actions 全自动编译与发布流水线（[`.github/workflows/release.yml`](./.github/workflows/release.yml) 与 [`.github/workflows/ci.yml`](./.github/workflows/ci.yml)），每次向 `main` 分支推送代码时自动完成 **Go 单测 -> NDK r27c 交叉编译 16KB 对齐 JNI 核心 -> Android 单测与 Lint -> Release APK 打包 -> 自动递进版本号并发布 GitHub Release（含 SHA-256 校验文件与中文更新日志）**。

### 自动版本号递进规则

版本递进引擎（[`scripts/release_version.py`](./scripts/release_version.py)）以仓库最新 `vX.Y.Z` Git 标签为基线，结合增量提交的中文规范前缀自动推算下一版本，并按 `major * 1_000_000 + minor * 1_000 + patch` 生成严格单调递增的 Android `versionCode`：

| 提交类型 / 触发情形 | 版本号递进规则 | 示例 |
| --- | --- | --- |
| 仓库尚无历史 `vX.Y.Z` 标签 | 读取根目录 `version.properties` 首次发布 | `v1.0.0`（`versionCode: 1000000`） |
| 破坏性变更（`!:` / `！:` 或正文含 `破坏性变更:` / `BREAKING CHANGE:`） | 主版本号 +1（`MAJOR`） | `v1.1.2` -> `v2.0.0` |
| 新增功能（`新增:` / `新增(...):` / `feat`） | 次版本号 +1（`MINOR`） | `v1.0.0` -> `v1.1.0` -> `v1.2.0` |
| 修复、优化、重构、构建、维护等代码变更（`修复` / `优化` / `重构` / `构建`） | 修订号 +1（`PATCH`） | `v1.1.0` -> `v1.1.1` |
| 仅修改文档（全部为 `文档:` 或仅改动 `*.md` / `docs/**`）或包含 `[skip release]` | 自动跳过发布 | 不产生冗余 Release |

### 日常使用方式

1. **直接推送 `main` 自动发版**：按中文规范提交新功能（如 `新增(诊断): ...`）并执行 `git push origin main`，GitHub Actions 将自动递进版本号、打标签并发布最新 Release。
2. **使用本地一键发布脚本（Windows PowerShell）**：
   ```powershell
   # 仅预览下次推送将递进的目标版本号与中文 Release Notes
   .\scripts\publish-release.ps1 -DryRun

   # 一键暂存改动、UTF-8 中文提交并推送至 main 触发自动编译发版
   .\scripts\publish-release.ps1 -All -CommitMessage "新增(功能): 描述本次新功能"

   # 如需显式跃升次版本或指定版本号并打标推送
   .\scripts\publish-release.ps1 -Tag -Bump minor
   ```
3. **GitHub 网页端手动触发**：在仓库 `Actions -> 自动编译与发布 Release -> Run workflow` 中支持手动选择递进类型（`auto` / `minor` / `patch` / `major`）、自定义版本号、额外打包 `x86_64` APK 或创建 Draft / Pre-release。

### 配置正式 Release 签名 Secrets（推荐，支持手机端无缝覆盖升级）

未配置签名密钥时，CI 会自动回退为临时 Debug 签名以便立即产出可安装的 APK；但临时签名每次运行均不同，跨版本升级时 Android 会提示签名冲突。建议在 GitHub 仓库 `Settings -> Secrets and variables -> Actions` 中配置以下 4 项 Secrets 以启用持久化正式签名：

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

---

## 隐私与本地数据说明

- 所有订阅源、分流策略、VPN 档案与被动实测速率均仅保存在本机应用私有目录，不包含任何遥测、统计上报或云端同步。
- VPN 敏感凭据通过 Android Keystore 保护的主密钥经 AES-256-GCM 加密存储，且应用显式禁用系统云备份（`allowBackup="false"`）。
- 卸载应用后，所有本地数据、GeoIP 缓存与 VPN 状态目录会随应用私有目录一并清除。
