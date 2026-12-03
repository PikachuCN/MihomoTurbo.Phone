# AGENTS.md — MihomoTurbo 手机版工程指南

本文档面向参与 **MihomoTurbo.Phone（Android）** 仓库开发、重构与验收的 AI 编程智能体及工程师，明确本项目的技术栈基线、不可违背的核心工程不变量、目录职责边界以及标准构建与测试流程。

---

## 1. 项目全景

**MihomoTurbo.Phone** 参考桌面端项目 MihomoTurbo Pro 的精简模式与完整 8 协议 VPN 引擎，打造轻便小巧、界面克制精致的 Android 原生代理与 VPN 客户端。项目彻底移除桌面版专家模式（主动两阶段测速矩阵、跨国链式优化器、离线路由拓扑地图、VPS SSH 纳管、自定义壁纸上传与外部皮肤插件），聚焦移动端高频场景：**代理接管、手动节点切换、订阅管理扫码、完整 8 协议 VPN 中心、出口 IP 风险检测与 AI / 流媒体解锁及网站分流诊断，以及轻量零依赖的内置 4 套双主题光学皮肤与材质调节**。

### 技术栈基线

| 层级 | 关键技术与版本 |
| --- | --- |
| 应用标识 | 应用名 `MihomoTurbo`，包名 `com.mihomoturbo.phone`，`minSdk = 26`，`compileSdk = 35`，`targetSdk = 35` |
| Android 构建栈 | Gradle `8.11.1`、AGP `8.7.3`、Kotlin `2.1.0`、Java 17 字节码（JDK 21 / Android Studio JBR 运行） |
| Android UI 栈 | Jetpack Compose（BOM `2024.12.01`）+ Material 3 底层原语 + 自定义 1.5dp 矢量图标（严禁 `material-icons-extended`） |
| 序列化与并发 | `kotlinx-serialization-json 1.7.3`、`kotlinx-coroutines-android 1.9.0` |
| 扫码组件 | CameraX `1.4.1`（`core`/`camera2`/`lifecycle`/`view`）+ `com.google.zxing:core 3.5.3`（严禁 ML Kit） |
| 内嵌代理核心 | Go `1.26+`（Module `mihomoturbo-phone/core`）+ `github.com/metacubex/mihomo v1.19.34`（编译标签 `-tags "with_gvisor,cmfa,with_low_memory,no_fake_tcp"`） |
| 交叉编译工具链 | Android NDK r27c（`27.2.12479018`，Clang 18），通过 `-buildmode=c-shared` 输出 `libmihomocore.so` |
| 跨层通信契约 | 单进程 JNI 桥接（`com.mihomoturbo.phone.core.CoreBridge` <-> `core/cmd/androidlib` -> `core/bridge`），JSON-RPC 命令 + 异步事件回调 + `protectSocket(fd)` |
| 本地持久化 | Android 私有目录 `filesDir/data/` 原子 JSON、`filesDir/mihomo/` GeoIP 与 VPN 运行态、Android Keystore 加密封装的 AES-256-GCM 密库 |

---

## 2. 核心工程不变量

修改或新增任何代码前，必须确保以下七项红线规则始终成立：

### 不变量 1：零表情符号与 Linear / Apple 1dp 细线视觉规范
- **全仓库零表情符号**：界面文案、按钮、策略组名称、节点展示名、通知栏文案、日志提示及 Markdown 文档中**严禁出现任何 emoji、国旗字符或粗糙文字符号**。所有图标统一使用 1.5dp 线条的自定义 `ImageVector` 或单色 `VectorDrawable`，状态使用几何圆点表达。
- **精确复刻克制中性色板与 1dp 细线体系**：
  - 默认皮肤「原生默认」严格保持既有浅/深中性色板基线，零光场覆写：
    - 浅色模式：`RootBg #FBFBFD`、`CardBg #FFFFFF`、`InsetBg #F4F4F6`、`Border rgba(24,24,27,0.09)`、`TextPrimary #18181B`、`Accent #2563EB`、`Emerald #059669`、`Amber #D97706`、`Rose #E11D48`、`Violet #7C3AED`。
    - 深色模式：`RootBg #09090B`、`CardBg #111114`、`InsetBg #18181C`、`Border rgba(255,255,255,0.08)`、`TextPrimary #F4F4F5`、`Accent #60A5FA`、`Emerald #34D399`、`Amber #FBBF24`、`Rose #FB7185`、`Violet #A78BFA`。
  - 其他内置双主题光学皮肤（`极光琉璃`、`琥珀暖雾`、`翡翠深海`）与材质调节（液态玻璃 / 云母 / 纯色、护眼遮罩、卡片通透度与圆角）采用原生 Compose Canvas 零依赖绘制，同样严格共享 1dp 细线、高对比度文字与零表情符号规范，不包含壁纸上传或外部皮肤插件。
- **首屏精简布局与极简导航**：全部 5 个主页面顶栏保持极简（仅状态圆点、`MihomoTurbo` 标题、右侧代理模式徽章、VPN 状态徽章与主题切换按钮，不展示「精简」等页面标签）；设置页顶部采用 4 功能选项卡（`代理` / `内核` / `外观` / `系统`），其中「代理模式（规则 / 全局 / 直连）」与「接管与分享（虚拟网卡 TUN、分应用代理、允许局域网共享）」统一归集于「代理」选项卡；首屏「代理」页聚焦节点切换，采用横向策略组胶囊 + 搜索（含 Suggest 提示）/4 项下拉排序（含按国家地区分组一键折叠与展开）/测速工具栏 + 双列小卡片节点网格 + 右下角悬浮启停按钮 + 实时速率与真实 Go 内核内存一键释存条；独立一级「诊断」页采用顶部双子选项卡（`出口与风险` / `网站分流`），提供出口 IP 纯净度与多分组槽位画像、5 大 AI / 6 大流媒体解锁与 20 站分流矩阵实时诊断；底栏固定为 5 标签：`代理` / `VPN` / `订阅` / `诊断` / `设置`（图标居中并融合右上角微角标）。
- **双主题视觉验收红线**：涉及 UI 或样式变更时，必须在 Android 模拟器或真机上完成**浅色与深色双主题**实机截图检查，确保零文字重叠、零横向溢出、零状态栏/导航栏遮挡。

### 不变量 2：单进程内嵌 JNI 与 Android 15/16 16KB 内存页对齐
- **单进程低内存架构**：严禁将代理核心拆分至独立 `:core` 进程，避免引入第二个 ART 虚拟机约 25–35 MB 的常驻内存开销与跨进程 FD 传递复杂性。
- **零回环套接字保护**：`MihomoVpnService` 建立 TUN 接口时必须排除应用自身包名，同时 Go 核心必须将 `dialer.DefaultSocketHook` 绑定至 JNI 回调 `CoreBridge.protectSocket(fd)`，直接调用 `VpnService.protect(fd)` 杜绝出站流量回环。
- **16KB 页对齐与压缩瘦身打包**：`scripts/build-core.ps1` 编译 `libmihomocore.so` 时必须启用 `-Wl,-z,max-page-size=16384` 与 `-Wl,--pack-dyn-relocs=android`（兼容 Android 6.0+ / `minSdk 26`，显著缩减动态重定位表体积）并校验 ELF LOAD 段对齐为 `Align=0x4000`；`android/app/build.gradle.kts` 使用 `packaging.jniLibs.useLegacyPackaging = true` 对 `.so` 压缩打包，安装解压后完整兼容 Android 15/16 16KB 内存页设备，同时将独立 Release APK 体积从约 67.3 MB 压降至约 25.4 MB。

### 不变量 3：纯手动 `select` 防跳 IP 与中文地区识别
- **严禁自动跳 IP 策略组**：默认 `smart` 分组策略生成的全部代理组必须为 `type: select`（手动选择），包含 `节点选择`、`VPN 出口`、`AI 专用`、`流媒体解锁`、`<中文地区>节点` 等；**绝对禁止生成 `url-test` 等自动切换组**，防止出口 IP 在会话中漂移触发 AI、流媒体或金融风控。
- **订阅原始策略兼容**：`subscription` 策略保留订阅原始分组及离线安全规则，并自动前置注入已启用 VPN 隧道的内网分流规则与 `VPN 出口`。
- **节点展示清洁化**：解析订阅与构建节点列表时自动剥离节点名中的国旗 Emoji，统一以简洁中文地区名与协议徽章展示。

### 不变量 4：完整 8 协议 VPN 中心与独立运行能力
- **全量 8 协议纯 Go 编译**：使用 `-tags "with_gvisor,cmfa,with_low_memory,no_fake_tcp"` 编译内嵌 Mihomo 核心（在不影响任何常用代理与全部 8 协议的前提下降低缓冲内存占用并剔除 Android 免 Root 不可用的 FakeTCP 依赖），完整支持 **Tailscale、EasyTier、ZeroTier、WireGuard/AmneziaWG、OpenVPN、SSH、MASQUE、TrustTunnel** 全部 8 种 VPN 协议。
- **多形态运行与导入**：支持纯代理模式（`tunFd <= 0`，仅开本地 MixedPort）、全局 TUN 模式（`tunFd > 0`，gVisor 协议栈 + DNS 劫持）、以及无订阅节点的独立 VPN 模式；完整支持 `.conf` / `.ovpn` / YAML 导入、日志实时捕获 Tailscale 授权链接与 ZeroTier 节点 ID、内网 CIDR/域名分流前置与协议自动 DNS。

### 不变量 5：Android Keystore 硬件密钥与凭据零明文落盘
- **密库密钥隔离**：VPN 凭据密库（`vpn_secrets.enc`）采用纯 AES-256-GCM 加密。32 字节主密钥必须经由 Android Keystore（`AndroidKeyStore`，`AES/GCM/NoPadding`）加密封装后保存，应用启动时由 Kotlin 层 `VaultKeyManager` 解封并通过 JNI 注入 Go 内存，严禁以明文形式写入磁盘。
- **禁止云端备份敏感数据**：`AndroidManifest.xml` 保持 `android:allowBackup="false"`，并通过 `backup_rules.xml` 与 `data_extraction_rules.xml` 排除应用私有文件与偏好设置。

### 不变量 6：轻量化依赖与 APK 体积红线
- **严控依赖膨胀**：严禁引入 `material-icons-extended`、Google ML Kit、WebView 或重型跨端引擎。
- **发布版全量裁剪**：Release 构建强制开启 `isMinifyEnabled = true`、`isShrinkResources = true`，默认仅打包 `arm64-v8a`（可通过 `-PabiFilter=...` 覆盖）；Go 核心编译固定使用 `-tags "with_gvisor,cmfa,with_low_memory,no_fake_tcp"`、`-trimpath`、`-ldflags="-s -w"` 与 `-Wl,--pack-dyn-relocs=android`；`proguard-rules.pro` 必须完整保留 `CoreBridge` JNI 签名与 `@Serializable` 数据模型。
- **轻量内置 GeoIP**：APK 仅内置约 200 KB 的 CN+Private 轻量版 `Country.mmdb`（支持开箱即用 `GEOIP,CN,DIRECT`），完整版数据库由用户在设置页按需联网一键更新或本地导入。

### 不变量 7：中文 Git 提交规范与构建产物隔离
- **全程中文提交**：每次提交必须使用中文类型前缀、范围、标题与正文（格式 `<中文类型>(<中文范围>): <中文描述>`，如 `新增`、`修复`、`优化`、`重构`、`文档`、`测试`、`样式`、`构建`、`维护`、`回滚`），严禁英文前缀或任何 emoji。
- **Windows UTF-8 防乱码提交**：在 Windows PowerShell 环境下，先将 UTF-8 提交说明写入临时文件，通过 `git commit -F <path>` 提交后立即删除临时文件；除非用户明确要求，否则不主动执行 `git push`。
- **二进制产物不入库**：`*.so`、`*.apk`、`android/app/src/main/jniLibs/`、`android/local.properties` 与 `.gradle/` 等产物均在 `.gitignore` 中排除，由统一脚本现场编译生成。

---

## 3. 目录职责与清单组件约定

### 仓库目录结构

| 路径 | 职责与边界 |
| --- | --- |
| `core/model/` | 代理、订阅、移动端配置（`MobileConfig`）、遥测、8 协议 VPN 与出口/分流诊断（`diagnostics_types.go`）共享领域模型 |
| `core/store/` | 线程安全原子 JSON 持久化（`config.json`、`subscriptions.json`、`sub_templates.json`、`real_speeds.json`） |
| `core/subscription/` | 多格式订阅抓取与解析（YAML / Base64 / 多协议 URI / `proxy-providers`）、指纹去重、模板提取与中文地区识别 |
| `core/vpn/` | 8 协议出站构建与校验、`.conf`/`.ovpn`/YAML 导入、日志状态追踪、TCP/HTTP 探活与 AES-256-GCM 密库 |
| `core/proxycore/` | Android 适配版 Mihomo 生命周期、TUN FD 与 `protectSocket` 挂钩、双策略编译、规则实时匹配、被动实测网速、低内存控制与 GeoIP 更新 |
| `core/diagnostics/` | 出口 IP 纯净度与多源风险画像、5 大 AI 与 6 大流媒体解锁、20 站高频分流矩阵及自定义域名探测引擎 |
| `core/bridge/` | 纯 Go（无 CGO）应用服务外观与 JSON-RPC 统一路由器，支持在 Windows 本机直接运行全量单元测试 |
| `core/cmd/androidlib/` | `//go:build android && cgo` 的 `package main` JNI 入口（导出 `CoreBridge` 原生符号，编译为 `libmihomocore.so`） |
| `android/app/src/main/java/com/mihomoturbo/phone/core/` | `CoreBridge.kt`、`VaultKeyManager.kt`、`CoreModels.kt` |
| `android/app/src/main/java/com/mihomoturbo/phone/service/` | `MihomoVpnService.kt`、`MihomoTileService.kt` |
| `android/app/src/main/java/com/mihomoturbo/phone/data/` | `AppStateHolder.kt`（应用级 `StateFlow` 单一状态源） |
| `android/app/src/main/java/com/mihomoturbo/phone/ui/` | `theme/`、`icons/`、`proxy/`、`vpn/`、`subscriptions/`、`diagnostics/`、`settings/` Compose 界面层 |
| `android/app/src/main/assets/geo/` | 内置轻量 CN+Private `Country.mmdb`（首次启动同步至 Mihomo HomeDir） |
| `scripts/` | 统一构建脚本 `build-core.ps1`（交叉编译 JNI 核心）与 `build-apk.ps1`（全链路测试与打包） |

### `AndroidManifest.xml` 已声明组件契约

所有后续 Android 开发者必须严格匹配清单中已声明的类路径：
- `com.mihomoturbo.phone.MihomoApplication`（应用入口）
- `com.mihomoturbo.phone.MainActivity`（单 Activity 主界面）
- `com.mihomoturbo.phone.VpnPermissionActivity`（快捷磁贴透明 VPN 授权引导页）
- `com.mihomoturbo.phone.service.MihomoVpnService`（`BIND_VPN_SERVICE`，`foregroundServiceType="specialUse"`）
- `com.mihomoturbo.phone.service.MihomoTileService`（`BIND_QUICK_SETTINGS_TILE`）

---

## 4. 构建、测试与验证命令

### Go 核心静态检查与单元测试（本机免 NDK 运行）

```powershell
Push-Location "J:\Vibe Coding\MihomoTurbo.Phone\core"
$env:CGO_ENABLED = "0"
go vet -tags with_gvisor ./...
go test -tags with_gvisor -v -count=1 ./...
Pop-Location
```

### 编译 Android JNI 核心库（`libmihomocore.so`）

```powershell
# 仅编译 arm64-v8a（默认，供真机 Release 打包）
.\scripts\build-core.ps1 -Abi arm64-v8a

# 仅编译 x86_64（供本地 Android 模拟器调试）
.\scripts\build-core.ps1 -Abi x86_64

# 同时编译 arm64-v8a 与 x86_64
.\scripts\build-core.ps1 -Abi all
```

### 一键全链路构建 APK

```powershell
# 默认：Go 核心测试 -> arm64-v8a 核心编译 -> Release APK（R8 裁剪 + 体积报告）
.\scripts\build-apk.ps1

# 模拟器调试：Go 核心测试 -> x86_64 核心编译 -> x86_64 Debug APK
.\scripts\build-apk.ps1 -DebugEmulator

# 同时执行 Android 单元测试与 Lint 检查
.\scripts\build-apk.ps1 -RunAndroidChecks
```

### 单独运行 Android Gradle 检查

```powershell
Push-Location "J:\Vibe Coding\MihomoTurbo.Phone\android"
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest lintDebug
Pop-Location
```

---

## 5. 提交前自检清单

在提交代码或汇报完成前，逐项核验：
1. **零表情符号审计**：代码字符串、资源 `strings.xml`、策略组名与文档中不包含任何 emoji 或国旗符号。
2. **核心不变量完好**：纯手动 `select` 策略组、单进程 JNI + `protectSocket`、16KB 页对齐标志、Android Keystore 密库注入及轻量依赖边界未被破坏。
3. **测试与检查全绿**：`go vet`、`go test`、`build-core.ps1`、`testDebugUnitTest`、`lintDebug` 均无报错。
4. **体积与实机验收**：Release `arm64-v8a` APK 体积控制在预期轻量化区间；涉及 UI 改动时已完成深浅双主题截图验证。
5. **中文 Git 提交**：仅暂存本任务相关文件，采用 UTF-8 中文日志提交，工作区无残留临时文件或未忽略的 `.so`/`.apk` 产物。
