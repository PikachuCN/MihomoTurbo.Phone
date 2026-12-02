package com.mihomoturbo.phone.ui.vpn

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.mihomoturbo.phone.core.VPNRoutingConfig
import com.mihomoturbo.phone.core.VPNStaticRoute
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import java.net.URI

/**
 * 全部 8 种内嵌纯 Go VPN 协议标识（对应核心 `-tags "with_gvisor,cmfa"`）。
 */
enum class VpnProtocolId(val id: String) {
    Tailscale("tailscale"),
    EasyTier("easytier"),
    ZeroTier("zerotier"),
    WireGuard("wireguard"),
    OpenVpn("openvpn"),
    Ssh("ssh"),
    Masque("masque"),
    TrustTunnel("trusttunnel"),
}

/**
 * VPN 协议分组类别：零配置组网 / 点对点与企业隧道。
 */
enum class VpnProtocolCategory(val id: String) {
    Mesh("mesh"),
    Tunnel("tunnel"),
}

/**
 * VPN 隧道运行状态枚举。
 */
enum class VpnRuntimeState(val id: String) {
    Disabled("disabled"),
    Idle("idle"),
    Connecting("connecting"),
    Connected("connected"),
    AuthRequired("auth_required"),
    Error("error"),
}

/**
 * VPN 配置快速导入格式。
 */
enum class VpnImportKind(val id: String) {
    WireGuard("wireguard"),
    OpenVpn("openvpn"),
    Yaml("yaml"),
}

/**
 * VPN 隧道探活模式。
 */
enum class VpnProbeMode(val id: String) {
    Auto("auto"),
    Tcp("tcp"),
    Http("http"),
}

/**
 * VPN 隧道流量接管模式。
 */
enum class VpnRouteMode(
    val id: String,
    val label: String,
    val shortLabel: String,
    val description: String,
    val tone: SemanticTone,
) {
    Split(
        id = "split",
        label = "按路由分流",
        shortLabel = "分流",
        description = "仅静态路由、服务端推送路由与内网域名走此隧道，其余流量按主代理规则分流",
        tone = SemanticTone.Accent,
    ),
    Private(
        id = "private",
        label = "接管私网",
        shortLabel = "接管私网",
        description = "除静态路由外，自动接管全部 RFC1918 私网段（10/8、172.16/12、192.168/16），优先于全局绕过局域网",
        tone = SemanticTone.Violet,
    ),
    Global(
        id = "global",
        label = "全局接管",
        shortLabel = "全局接管",
        description = "将全部常规 TCP/UDP 流量经此隧道转发，自动保留回环、链路本地、组播与排除路由直连",
        tone = SemanticTone.Amber,
    ),
}

/**
 * 静态路由条目动作（走此隧道或排除直连）。
 */
enum class VpnRouteAction(
    val id: String,
    val label: String,
    val shortLabel: String,
    val tone: SemanticTone,
) {
    Vpn(
        id = "vpn",
        label = "走此隧道",
        shortLabel = "走隧道",
        tone = SemanticTone.Accent,
    ),
    Direct(
        id = "direct",
        label = "排除直连",
        shortLabel = "排除直连",
        tone = SemanticTone.Amber,
    ),
}

/**
 * VPN 编辑器三段分页签。
 */
enum class VpnEditorTab(
    val id: String,
    val label: String,
) {
    Connection(id = "connection", label = "连接配置"),
    Routing(id = "routing", label = "路由与 DNS"),
    Diagnostics(id = "diagnostics", label = "探活与预览"),
}

@Immutable
data class VpnIpVersionOption(
    val value: String,
    val label: String,
    val shortLabel: String,
    val description: String,
)

@Immutable
data class StaticRouteParseResult(
    val valid: Boolean,
    val route: VPNStaticRoute? = null,
    val error: String? = null,
    val warning: String? = null,
)

@Immutable
data class StaticRouteBatchError(
    val lineNumber: Int,
    val rawLine: String,
    val error: String,
)

@Immutable
data class StaticRouteBatchParseResult(
    val routes: List<VPNStaticRoute> = emptyList(),
    val errors: List<StaticRouteBatchError> = emptyList(),
    val warnings: List<String> = emptyList(),
)

@Immutable
data class VpnFieldHints(
    val endpoint: String,
    val auth: String,
    val intranet: String,
    val dns: String,
    val probe: String,
    val advanced: String,
    val importHint: String,
)

@Immutable
data class VpnProtocolMeta(
    val id: VpnProtocolId,
    val category: VpnProtocolCategory,
    val categoryLabel: String,
    val title: String,
    val shortLabel: String,
    val defaultName: String,
    val description: String,
    val icon: ImageVector,
    val tone: SemanticTone,
    val defaultPort: Int,
    val requiresServerPort: Boolean,
    val supportsAutoDns: Boolean,
    val autoDnsLabel: String,
    val autoDnsDescription: String,
    val supportsStateReset: Boolean,
    val defaultIntranetCidrs: List<String>,
    val defaultIntranetDomains: List<String>,
    val defaultAutoProtocolDns: Boolean,
    val suggestedProbePlaceholder: String,
    val primaryImportKind: VpnImportKind?,
    val fieldHints: VpnFieldHints,
) {
    val protocolKey: String
        get() = id.id
}

@Immutable
data class VpnCategoryMeta(
    val id: VpnProtocolCategory,
    val title: String,
    val subtitle: String,
)

@Immutable
data class IntranetCidrPreset(
    val cidr: String,
    val label: String,
    val description: String,
)

@Immutable
data class VpnStatusDisplay(
    val state: VpnRuntimeState,
    val label: String,
    val shortLabel: String,
    val description: String,
    val tone: SemanticTone,
    val pulse: Boolean,
)

@Immutable
data class VpnValidationResult(
    val valid: Boolean,
    val normalized: String? = null,
    val error: String? = null,
    val warning: String? = null,
)

/**
 * VPN 中心协议元数据、预设常量、状态展示映射与客户端中文校验工具。
 */
object VpnMeta {

    val categories: List<VpnCategoryMeta> = listOf(
        VpnCategoryMeta(
            id = VpnProtocolCategory.Mesh,
            title = "零配置组网 / 内网穿透",
            subtitle = "无需公网 IP 或复杂端口映射，加入同一虚拟网络即可互访设备与内网服务",
        ),
        VpnCategoryMeta(
            id = VpnProtocolCategory.Tunnel,
            title = "点对点 / 企业隧道",
            subtitle = "连接公司网关、校园网或自建服务器，支持标准配置文件与高强度加密传输",
        ),
    )

    val protocolOrder: List<VpnProtocolId> = listOf(
        VpnProtocolId.Tailscale,
        VpnProtocolId.EasyTier,
        VpnProtocolId.ZeroTier,
        VpnProtocolId.WireGuard,
        VpnProtocolId.OpenVpn,
        VpnProtocolId.Ssh,
        VpnProtocolId.Masque,
        VpnProtocolId.TrustTunnel,
    )

    val protocols: Map<VpnProtocolId, VpnProtocolMeta> by lazy {
        linkedMapOf(
            VpnProtocolId.Tailscale to VpnProtocolMeta(
                id = VpnProtocolId.Tailscale,
                category = VpnProtocolCategory.Mesh,
                categoryLabel = "零配置组网",
                title = "Tailscale",
                shortLabel = "TS",
                defaultName = "Tailscale 组网",
                description = "免公网 IP 组建跨设备私网，支持浏览器一键授权与 Headscale 自建控制端",
                icon = MihomoIcons.Network,
                tone = SemanticTone.Accent,
                defaultPort = 0,
                requiresServerPort = false,
                supportsAutoDns = true,
                autoDnsLabel = "自动接管 MagicDNS",
                autoDnsDescription = "自动将 ts.net 与下方内网域名交给 Tailscale 内置 DNS（tailscale://）解析",
                supportsStateReset = true,
                defaultIntranetCidrs = listOf("100.64.0.0/10"),
                defaultIntranetDomains = listOf("ts.net"),
                defaultAutoProtocolDns = true,
                suggestedProbePlaceholder = "例如 100.64.0.1:22 或 http://nas.tailnet.ts.net:5000",
                primaryImportKind = null,
                fieldHints = VpnFieldHints(
                    endpoint = "填写设备在 Tailnet 中显示的主机名；使用 Headscale 时可填写自定义控制服务器 URL",
                    auth = "AuthKey 可留空：保存并启用后点击「连接 / 探活」，系统会自动抓取浏览器授权登录链接",
                    intranet = "默认预填 CGNAT 网段 100.64.0.0/10 与 ts.net；如有 Subnet Router 可追加公司内网段",
                    dns = "开启 MagicDNS 自动接管即可直接用设备名访问，无需手动填写内网 DNS 服务器",
                    probe = "填写 Tailnet 内某台设备的 IP:端口 或内网 HTTP 地址，一键唤醒并检测连通性",
                    advanced = "可配置子网路由接收（accept-routes）、出口节点（exit-node）与临时节点模式",
                    importHint = "支持粘贴 Mihomo Tailscale YAML 片段快速回填",
                ),
            ),
            VpnProtocolId.EasyTier to VpnProtocolMeta(
                id = VpnProtocolId.EasyTier,
                category = VpnProtocolCategory.Mesh,
                categoryLabel = "零配置组网",
                title = "EasyTier",
                shortLabel = "ET",
                defaultName = "EasyTier 异地组网",
                description = "去中心化 P2P 异地组网，内置打洞与公共中继，适合家庭 NAS 与远程办公",
                icon = MihomoIcons.Waypoints,
                tone = SemanticTone.Emerald,
                defaultPort = 11010,
                requiresServerPort = false,
                supportsAutoDns = true,
                autoDnsLabel = "自动接管 EasyTier 内置 DNS",
                autoDnsDescription = "自动将 et.net（或自定义后缀）与内网域名交给 EasyTier 内置 DNS（easytier://）解析",
                supportsStateReset = true,
                defaultIntranetCidrs = listOf("10.144.0.0/24"),
                defaultIntranetDomains = listOf("et.net"),
                defaultAutoProtocolDns = true,
                suggestedProbePlaceholder = "例如 10.144.0.1:22 或 http://10.144.0.2:8080",
                primaryImportKind = null,
                fieldHints = VpnFieldHints(
                    endpoint = "填写与对端一致的网络名称及至少一个引导节点，如 tcp://public.easytier.top:11010",
                    auth = "网络密钥将加密保存于本地凭据密库，同网络内所有节点需保持一致",
                    intranet = "默认预填 10.144.0.0/24 与 et.net，请按实际虚拟网段或子网代理网段调整",
                    dns = "开启内置 DNS 接管后，可直接通过 <设备名>.et.net 访问组网内设备",
                    probe = "填写 EasyTier 组网内对端虚拟 IP:端口，首次探活会唤醒内嵌实例并建立连接",
                    advanced = "支持 DHCP、加密算法、低延迟优先、KCP/QUIC 代理与子网转发（proxy-networks）",
                    importHint = "支持粘贴 Mihomo EasyTier YAML 片段快速回填",
                ),
            ),
            VpnProtocolId.ZeroTier to VpnProtocolMeta(
                id = VpnProtocolId.ZeroTier,
                category = VpnProtocolCategory.Mesh,
                categoryLabel = "零配置组网",
                title = "ZeroTier",
                shortLabel = "ZT",
                defaultName = "ZeroTier 虚拟局域网",
                description = "输入 16 位网络 ID 即可加入虚拟局域网，支持自建 Planet 与 Moon 节点",
                icon = MihomoIcons.Radar,
                tone = SemanticTone.Amber,
                defaultPort = 9993,
                requiresServerPort = false,
                supportsAutoDns = false,
                autoDnsLabel = "",
                autoDnsDescription = "",
                supportsStateReset = true,
                defaultIntranetCidrs = emptyList(),
                defaultIntranetDomains = emptyList(),
                defaultAutoProtocolDns = false,
                suggestedProbePlaceholder = "例如 10.147.20.1:22 或 http://192.168.192.10:8080",
                primaryImportKind = null,
                fieldHints = VpnFieldHints(
                    endpoint = "填写 16 位十六进制 ZeroTier Network ID（如 8056c2e21c000001）",
                    auth = "首次启用并探活后将自动生成 10 位节点 ID，复制前往 ZeroTier 控制台勾选授权即可上线",
                    intranet = "请添加该 ZeroTier 网络分配的虚拟网段（如 10.147.0.0/16 或 192.168.192.0/24）",
                    dns = "如虚拟局域网内有自建 DNS，可在此填写其内网 IP 以便自动解析内网域名",
                    probe = "填写虚拟局域网内已授权设备的 IP:端口，点击「连接 / 探活」同时触发上线握手",
                    advanced = "可自定义自建 Planet（Base64/路径）、Moon Orbit 节点、MTU 与固定 Identity 密钥",
                    importHint = "支持粘贴 Mihomo ZeroTier YAML 片段快速回填",
                ),
            ),
            VpnProtocolId.WireGuard to VpnProtocolMeta(
                id = VpnProtocolId.WireGuard,
                category = VpnProtocolCategory.Tunnel,
                categoryLabel = "点对点 / 企业隧道",
                title = "WireGuard",
                shortLabel = "WG",
                defaultName = "WireGuard 隧道",
                description = "极简高性能 UDP 加密隧道，支持一键导入 .conf 与 AmneziaWG 混淆扩展",
                icon = MihomoIcons.Shield,
                tone = SemanticTone.Rose,
                defaultPort = 51820,
                requiresServerPort = true,
                supportsAutoDns = false,
                autoDnsLabel = "",
                autoDnsDescription = "",
                supportsStateReset = false,
                defaultIntranetCidrs = emptyList(),
                defaultIntranetDomains = emptyList(),
                defaultAutoProtocolDns = false,
                suggestedProbePlaceholder = "例如 10.0.0.1:22 或 http://10.8.0.1:8080",
                primaryImportKind = VpnImportKind.WireGuard,
                fieldHints = VpnFieldHints(
                    endpoint = "填写 WireGuard 服务端地址、UDP 端口（默认 51820）与本机分配的内网 IP",
                    auth = "填写本机私钥（加密保存于密库）与服务端公钥；如有预共享密钥可在高级区填写",
                    intranet = "导入 .conf 时会自动提取非全流量 AllowedIPs 作为内网分流网段",
                    dns = "填写内网 DNS 服务器 IP 后，将自动启用隧道内远程 DNS 解析（remote-dns-resolve）",
                    probe = "填写对端网关或内网主机端口（如 10.0.0.1:22），验证握手与内网可达性",
                    advanced = "支持 MTU、Keepalive、Reserved、多 Peer 以及 AmneziaWG（Jc/Jmin/Jmax/S/H/I）混淆参数",
                    importHint = "可直接导入标准 WireGuard / AmneziaWG .conf 配置文件，自动拆分 IPv4/IPv6 与内网网段",
                ),
            ),
            VpnProtocolId.OpenVpn to VpnProtocolMeta(
                id = VpnProtocolId.OpenVpn,
                category = VpnProtocolCategory.Tunnel,
                categoryLabel = "点对点 / 企业隧道",
                title = "OpenVPN",
                shortLabel = "OVPN",
                defaultName = "OpenVPN 企业隧道",
                description = "经典企业与校园内网 VPN，支持一键导入 .ovpn 及内联证书与账号认证",
                icon = MihomoIcons.Lock,
                tone = SemanticTone.Amber,
                defaultPort = 1194,
                requiresServerPort = true,
                supportsAutoDns = false,
                autoDnsLabel = "",
                autoDnsDescription = "",
                supportsStateReset = false,
                defaultIntranetCidrs = emptyList(),
                defaultIntranetDomains = emptyList(),
                defaultAutoProtocolDns = false,
                suggestedProbePlaceholder = "例如 10.8.0.1:443 或 http://oa.corp.local",
                primaryImportKind = VpnImportKind.OpenVpn,
                fieldHints = VpnFieldHints(
                    endpoint = "填写 OpenVPN 网关域名/IP、端口（默认 1194）与传输协议（UDP 或 TCP）",
                    auth = "支持 CA + 客户端证书/私钥、用户名密码或双重认证；密钥与密码均加密存入密库",
                    intranet = "导入 .ovpn 时会自动解析 route 路由指令并建议加入内网分流网段",
                    dns = "填写企业内网 DNS IP 后，内网域名将通过 OpenVPN 隧道内部解析",
                    probe = "填写企业内网 OA/Git/堡垒机地址（TCP 或 HTTP）快速验证连接状态",
                    advanced = "支持加密套件（cipher/data-ciphers）、摘要算法、tls-auth/tls-crypt/v2 与 LZO 压缩",
                    importHint = "推荐直接导入 .ovpn 文件，自动解析内联 <ca>/<cert>/<key>/<tls-crypt> 证书区块",
                ),
            ),
            VpnProtocolId.Ssh to VpnProtocolMeta(
                id = VpnProtocolId.Ssh,
                category = VpnProtocolCategory.Tunnel,
                categoryLabel = "点对点 / 企业隧道",
                title = "SSH",
                shortLabel = "SSH",
                defaultName = "SSH 内网隧道",
                description = "免服务端部署，直连堡垒机或自建 Linux 服务器转发访问内网端口",
                icon = MihomoIcons.Terminal,
                tone = SemanticTone.Emerald,
                defaultPort = 22,
                requiresServerPort = true,
                supportsAutoDns = false,
                autoDnsLabel = "",
                autoDnsDescription = "",
                supportsStateReset = false,
                defaultIntranetCidrs = emptyList(),
                defaultIntranetDomains = emptyList(),
                defaultAutoProtocolDns = false,
                suggestedProbePlaceholder = "例如 127.0.0.1:3306 或 10.0.0.10:22",
                primaryImportKind = null,
                fieldHints = VpnFieldHints(
                    endpoint = "填写堡垒机或自建 Linux 服务器的地址、SSH 端口（默认 22）与登录用户名",
                    auth = "支持密码登录或 PEM 私钥登录（可附带私钥口令），密钥加密存于密库不落盘明文",
                    intranet = "添加该服务器可达的内网网段或内网域名，所有匹配流量将经 SSH 隧道转发",
                    dns = "如目标内网依赖内部 DNS，可填写内网 DNS IP 配合域名后缀解析",
                    probe = "填写目标内网数据库/Web/SSH 服务的 IP:端口，直接通过 SSH 隧道探测连通性",
                    advanced = "可固定服务端 HostKey 指纹及 HostKeyAlgorithms 以防止中间人风险",
                    importHint = "支持粘贴 Mihomo SSH YAML 片段快速回填配置",
                ),
            ),
            VpnProtocolId.Masque to VpnProtocolMeta(
                id = VpnProtocolId.Masque,
                category = VpnProtocolCategory.Tunnel,
                categoryLabel = "点对点 / 企业隧道",
                title = "MASQUE",
                shortLabel = "MASQUE",
                defaultName = "MASQUE 隧道",
                description = "基于 HTTP/3 QUIC 的新一代穿透隧道，兼容 Cloudflare WARP 与自建端点",
                icon = MihomoIcons.Zap,
                tone = SemanticTone.Violet,
                defaultPort = 443,
                requiresServerPort = true,
                supportsAutoDns = false,
                autoDnsLabel = "",
                autoDnsDescription = "",
                supportsStateReset = false,
                defaultIntranetCidrs = emptyList(),
                defaultIntranetDomains = emptyList(),
                defaultAutoProtocolDns = false,
                suggestedProbePlaceholder = "例如 172.16.0.1:443 或 https://www.gstatic.com/generate_204",
                primaryImportKind = null,
                fieldHints = VpnFieldHints(
                    endpoint = "填写 MASQUE 服务端地址、端口（默认 443）、本机隧道 IP 与 TLS SNI",
                    auth = "填写客户端 ECDSA 私钥（加密存入密库）与服务端公钥（均为 Base64 编码的 ECDSA DER 密钥）",
                    intranet = "按需添加需经 MASQUE 隧道访问的内网网段或企业域名",
                    dns = "配置内网 DNS 后自动开启 remote-dns-resolve 通过隧道内部解析",
                    probe = "填写内网地址或 HTTP 探测 URL；留空时默认探测公网连通性",
                    advanced = "支持自定义 URI、底层承载模式（默认 H3 / h2 / h3-l4proxy）、拥塞控制（BBR/Cubic）、CWND 与 MTU",
                    importHint = "支持粘贴 Mihomo MASQUE YAML 片段快速回填",
                ),
            ),
            VpnProtocolId.TrustTunnel to VpnProtocolMeta(
                id = VpnProtocolId.TrustTunnel,
                category = VpnProtocolCategory.Tunnel,
                categoryLabel = "点对点 / 企业隧道",
                title = "TrustTunnel",
                shortLabel = "TT",
                defaultName = "TrustTunnel 隧道",
                description = "基于 HTTP/2 与 HTTP/3 的现代 TLS 隧道，适合高限制企业网络穿透",
                icon = MihomoIcons.KeyRound,
                tone = SemanticTone.Accent,
                defaultPort = 443,
                requiresServerPort = true,
                supportsAutoDns = false,
                autoDnsLabel = "",
                autoDnsDescription = "",
                supportsStateReset = false,
                defaultIntranetCidrs = emptyList(),
                defaultIntranetDomains = emptyList(),
                defaultAutoProtocolDns = false,
                suggestedProbePlaceholder = "例如 10.0.0.1:443 或 http://internal.corp.local",
                primaryImportKind = null,
                fieldHints = VpnFieldHints(
                    endpoint = "填写 TrustTunnel 服务端地址、端口（默认 443）、SNI 并按需开启 QUIC（HTTP/3）",
                    auth = "填写认证用户名与密码（密码加密保存于本地凭据密库），可选客户端证书",
                    intranet = "添加需要通过 TrustTunnel 访问的企业内网网段与域名后缀",
                    dns = "如有企业内网 DNS，可在此填写 IP 以便域名走隧道解析",
                    probe = "填写内网服务 TCP 端口或 HTTP 地址以验证隧道握手与连通性",
                    advanced = "支持 ALPN、TLS 指纹、证书校验、QUIC 拥塞控制与连接池上下限",
                    importHint = "支持粘贴 Mihomo TrustTunnel YAML 片段快速回填",
                ),
            ),
        )
    }

    val easyTierPublicPeers: List<String> = listOf(
        "tcp://public.easytier.top:11010",
        "tcp://public2.easytier.cn:11010",
    )

    val intranetCidrPresets: List<IntranetCidrPreset> = listOf(
        IntranetCidrPreset(
            cidr = "10.0.0.0/8",
            label = "10.0.0.0/8",
            description = "A 类企业私网",
        ),
        IntranetCidrPreset(
            cidr = "172.16.0.0/12",
            label = "172.16.0.0/12",
            description = "B 类私网 / 容器段",
        ),
        IntranetCidrPreset(
            cidr = "192.168.0.0/16",
            label = "192.168.0.0/16",
            description = "C 类局域网 / 家庭路由",
        ),
        IntranetCidrPreset(
            cidr = "100.64.0.0/10",
            label = "100.64.0.0/10",
            description = "CGNAT / Tailscale 组网段",
        ),
    )

    val excludeCidrPresets: List<IntranetCidrPreset> = listOf(
        IntranetCidrPreset(
            cidr = "192.168.1.0/24",
            label = "排除 192.168.1.0/24",
            description = "常见光猫 / 家庭局域网段直连",
        ),
        IntranetCidrPreset(
            cidr = "192.168.0.0/24",
            label = "排除 192.168.0.0/24",
            description = "常见家庭路由器默认段直连",
        ),
        IntranetCidrPreset(
            cidr = "192.168.31.0/24",
            label = "排除 192.168.31.0/24",
            description = "常见家用路由器局域网段直连",
        ),
        IntranetCidrPreset(
            cidr = "192.168.50.0/24",
            label = "排除 192.168.50.0/24",
            description = "常见双频路由器局域网段直连",
        ),
    )

    val ipVersionOptions: List<VpnIpVersionOption> = listOf(
        VpnIpVersionOption(
            value = "",
            label = "默认双栈",
            shortLabel = "默认",
            description = "不覆写 ip-version，跟随内核与系统网络策略",
        ),
        VpnIpVersionOption(
            value = "ipv4-prefer",
            label = "优先 IPv4",
            shortLabel = "优先 v4",
            description = "优先使用 IPv4 连接隧道网关，失败时回退 IPv6",
        ),
        VpnIpVersionOption(
            value = "ipv4",
            label = "仅 IPv4",
            shortLabel = "仅 v4",
            description = "强制仅通过 IPv4 解析并连接隧道网关",
        ),
        VpnIpVersionOption(
            value = "ipv6-prefer",
            label = "优先 IPv6",
            shortLabel = "优先 v6",
            description = "优先使用 IPv6 连接隧道网关，失败时回退 IPv4",
        ),
        VpnIpVersionOption(
            value = "ipv6",
            label = "仅 IPv6",
            shortLabel = "仅 v6",
            description = "强制仅通过 IPv6 解析并连接隧道网关",
        ),
    )

    val statusMap: Map<VpnRuntimeState, VpnStatusDisplay> = mapOf(
        VpnRuntimeState.Disabled to VpnStatusDisplay(
            state = VpnRuntimeState.Disabled,
            label = "未启用",
            shortLabel = "未启用",
            description = "当前隧道已停用，不会加载到代理内核中",
            tone = SemanticTone.Neutral,
            pulse = false,
        ),
        VpnRuntimeState.Idle to VpnStatusDisplay(
            state = VpnRuntimeState.Idle,
            label = "待连接",
            shortLabel = "待连接",
            description = "已加载至内核，访问内网或点击「连接 / 探活」时将按需建立隧道",
            tone = SemanticTone.Accent,
            pulse = false,
        ),
        VpnRuntimeState.Connecting to VpnStatusDisplay(
            state = VpnRuntimeState.Connecting,
            label = "连接中",
            shortLabel = "连接中",
            description = "正在建立握手或初始化组网实例",
            tone = SemanticTone.Accent,
            pulse = true,
        ),
        VpnRuntimeState.Connected to VpnStatusDisplay(
            state = VpnRuntimeState.Connected,
            label = "已就绪",
            shortLabel = "已就绪",
            description = "隧道已上线，内网分流规则与出站正常工作",
            tone = SemanticTone.Emerald,
            pulse = false,
        ),
        VpnRuntimeState.AuthRequired to VpnStatusDisplay(
            state = VpnRuntimeState.AuthRequired,
            label = "等待登录授权",
            shortLabel = "待授权",
            description = "需要在浏览器登录或在控制台勾选授权本设备节点后才可通信",
            tone = SemanticTone.Amber,
            pulse = true,
        ),
        VpnRuntimeState.Error to VpnStatusDisplay(
            state = VpnRuntimeState.Error,
            label = "异常",
            shortLabel = "异常",
            description = "隧道握手或配置存在异常，请查看状态提示并重新探活",
            tone = SemanticTone.Rose,
            pulse = false,
        ),
    )

    // -------------------------------------------------------------------------
    // Lookup & Normalization Helpers
    // -------------------------------------------------------------------------

    fun normalizeProtocol(raw: String?): VpnProtocolId {
        return when (raw.orEmpty().trim().lowercase()) {
            "wg", "wireguard" -> VpnProtocolId.WireGuard
            "ts", "tailscale" -> VpnProtocolId.Tailscale
            "et", "easytier" -> VpnProtocolId.EasyTier
            "zt", "zerotier" -> VpnProtocolId.ZeroTier
            "ovpn", "openvpn" -> VpnProtocolId.OpenVpn
            "ssh" -> VpnProtocolId.Ssh
            "masque" -> VpnProtocolId.Masque
            "tt", "trusttunnel" -> VpnProtocolId.TrustTunnel
            else -> VpnProtocolId.WireGuard
        }
    }

    fun isVpnProtocol(raw: String?): Boolean {
        val key = raw.orEmpty().trim().lowercase()
        return VpnProtocolId.entries.any { it.id == key }
    }

    fun getProtocolMeta(id: VpnProtocolId): VpnProtocolMeta {
        return protocols.getValue(id)
    }

    fun getProtocolMeta(raw: String?): VpnProtocolMeta {
        return getProtocolMeta(normalizeProtocol(raw))
    }

    fun getProtocolsByCategory(category: VpnProtocolCategory): List<VpnProtocolMeta> {
        return protocolOrder
            .map { getProtocolMeta(it) }
            .filter { it.category == category }
    }

    fun normalizeRuntimeState(raw: String?): VpnRuntimeState {
        return when (raw.orEmpty().trim().lowercase()) {
            "disabled" -> VpnRuntimeState.Disabled
            "idle" -> VpnRuntimeState.Idle
            "connecting" -> VpnRuntimeState.Connecting
            "connected" -> VpnRuntimeState.Connected
            "auth_required" -> VpnRuntimeState.AuthRequired
            "error" -> VpnRuntimeState.Error
            else -> VpnRuntimeState.Idle
        }
    }

    fun getStatusDisplay(rawState: String?, enabled: Boolean = true): VpnStatusDisplay {
        if (!enabled) {
            return statusMap.getValue(VpnRuntimeState.Disabled)
        }
        return statusMap.getValue(normalizeRuntimeState(rawState))
    }

    fun getProtocolShortLabel(rawProtocol: String?): String {
        return getProtocolMeta(rawProtocol).shortLabel
    }

    fun normalizeRouteMode(raw: String?): VpnRouteMode {
        return when (raw.orEmpty().trim().lowercase()) {
            "private" -> VpnRouteMode.Private
            "global" -> VpnRouteMode.Global
            else -> VpnRouteMode.Split
        }
    }

    fun normalizeRouteAction(raw: String?): VpnRouteAction {
        return when (raw.orEmpty().trim().lowercase()) {
            "direct", "exclude", "bypass" -> VpnRouteAction.Direct
            else -> VpnRouteAction.Vpn
        }
    }

    fun normalizeIpVersion(raw: String?): String {
        return when (raw.orEmpty().trim().lowercase()) {
            "ipv4" -> "ipv4"
            "ipv6" -> "ipv6"
            "ipv4-prefer" -> "ipv4-prefer"
            "ipv6-prefer" -> "ipv6-prefer"
            else -> ""
        }
    }

    fun getIpVersionOption(raw: String?): VpnIpVersionOption {
        val normalized = normalizeIpVersion(raw)
        return ipVersionOptions.firstOrNull { it.value == normalized } ?: ipVersionOptions.first()
    }

    /**
     * 解析 CIDR 的掩码前缀长度（IPv4 为 0..32，IPv6 为 0..128），格式非法时返回 -1。
     */
    fun cidrPrefixLength(cidr: String): Int {
        val clean = cidr.trim()
        val slash = clean.indexOf('/')
        if (slash <= 0 || slash != clean.lastIndexOf('/')) return -1
        val ipPart = clean.substring(0, slash)
        val prefix = clean.substring(slash + 1).toIntOrNull() ?: return -1
        return when {
            isValidIpv4(ipPart) && prefix in 0..32 -> prefix
            isValidIpv6(ipPart) && prefix in 0..128 -> prefix
            else -> -1
        }
    }

    /**
     * 按 LPM 最长前缀优先排序静态路由（前缀降序；相同前缀时排除直连 direct 优先于走隧道 vpn）。
     */
    fun sortStaticRoutesByLpm(routes: List<VPNStaticRoute>): List<VPNStaticRoute> {
        return routes.withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<VPNStaticRoute>> { cidrPrefixLength(it.value.cidr) }
                    .thenBy { if (normalizeRouteAction(it.value.action) == VpnRouteAction.Direct) 0 else 1 }
                    .thenBy { it.index },
            )
            .map { it.value }
    }

    /**
     * 读取隧道当前生效的结构化静态路由；兼容旧配置仅存在 intranetCidrs 的情况。
     */
    fun effectiveStaticRoutes(routing: VPNRoutingConfig): List<VPNStaticRoute> {
        if (routing.staticRoutes.isNotEmpty()) {
            return routing.staticRoutes
        }
        return routing.intranetCidrs
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .map { cidr ->
                VPNStaticRoute(
                    cidr = cidr,
                    action = VpnRouteAction.Vpn.id,
                    enabled = true,
                    note = "",
                )
            }
    }

    /**
     * 更新结构化静态路由并同步镜像启用中的走隧道网段回旧版 intranetCidrs，保持向后兼容。
     */
    fun syncRoutingStaticRoutes(
        routing: VPNRoutingConfig,
        routes: List<VPNStaticRoute>,
    ): VPNRoutingConfig {
        val mirroredCidrs = routes
            .filter { it.enabled && normalizeRouteAction(it.action) == VpnRouteAction.Vpn }
            .map { it.cidr.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return routing.copy(
            staticRoutes = routes,
            intranetCidrs = mirroredCidrs,
        )
    }

    // -------------------------------------------------------------------------
    // Client-Side Format Validators (Friendly Chinese Messages)
    // -------------------------------------------------------------------------

    private val DOMAIN_LABEL_REGEX = Regex("^[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?$")
    private val HEX_16_REGEX = Regex("^[0-9a-fA-F]{16}$")
    private val IPV4_PART_REGEX = Regex("^\\d{1,3}$")
    private val IPV6_GROUP_REGEX = Regex("^[0-9a-fA-F]{1,4}$")
    private val PORT_DIGITS_REGEX = Regex("^\\d{1,5}$")
    private val WHITESPACE_REGEX = Regex("\\s")
    private val SCHEME_PREFIX_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    private val DOMAIN_FORBIDDEN_REGEX = Regex("[\\s/\\\\:?#]")
    private val DNS_SCHEME_REGEX = Regex("^(udp|tcp|tls|https|quic)://", RegexOption.IGNORE_CASE)
    private val HTTP_SCHEME_REGEX = Regex("^https?://", RegexOption.IGNORE_CASE)
    private val BRACKET_HOST_PORT_REGEX = Regex("^\\[([^\\]]+)]:(\\d{1,5})$")
    private val WHITESPACE_SPLIT_REGEX = Regex("\\s+")
    private val NEWLINE_SPLIT_REGEX = Regex("\\r\\n|\\n|\\r")
    private val PUSH_DIRECTIVE_REGEX = Regex("^push\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val ROUTE_V6_DIRECTIVE_REGEX = Regex("^route-ipv6\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val ROUTE_V4_DIRECTIVE_REGEX = Regex("^route\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val OPENVPN_GATEWAY_KEYWORDS = setOf("vpn_gateway", "net_gateway", "remote_host", "default")

    fun isValidIpv4(raw: String): Boolean {
        val parts = raw.split('.')
        if (parts.size != 4) return false
        for (part in parts) {
            if (!IPV4_PART_REGEX.matches(part)) return false
            if (part.length > 1 && part.startsWith('0')) return false
            val num = part.toIntOrNull() ?: return false
            if (num !in 0..255) return false
        }
        return true
    }

    fun isValidIpv6(raw: String): Boolean {
        val addr = raw.removePrefix("[").removeSuffix("]")
        if (addr.isEmpty() || !addr.contains(':')) return false
        if (addr.contains(":::")) return false

        val doubleColonParts = addr.split("::")
        if (doubleColonParts.size > 2) return false

        fun parseGroups(segment: String): Int? {
            if (segment.isEmpty()) return 0
            val groups = segment.split(':')
            var count = 0
            for (i in groups.indices) {
                val group = groups[i]
                if (group.isEmpty()) return null
                // 允许末尾内嵌 IPv4 地址（例如 ::ffff:192.0.2.1）
                if (i == groups.lastIndex && group.contains('.')) {
                    if (!isValidIpv4(group)) return null
                    count += 2
                } else {
                    if (!IPV6_GROUP_REGEX.matches(group)) return null
                    count += 1
                }
            }
            return count
        }

        if (doubleColonParts.size == 1) {
            return parseGroups(doubleColonParts[0]) == 8
        }

        val left = parseGroups(doubleColonParts[0]) ?: return false
        val right = parseGroups(doubleColonParts[1]) ?: return false
        return left + right < 8
    }

    fun isValidHostname(raw: String): Boolean {
        val host = raw.trim().removeSuffix(".")
        if (host.isEmpty() || host.length > 253) return false
        val labels = host.split('.')
        for (label in labels) {
            if (label.isEmpty() || !DOMAIN_LABEL_REGEX.matches(label)) return false
        }
        return true
    }

    fun isBroadPublicCidr(cidr: String): Boolean {
        val clean = cidr.trim().lowercase()
        return clean == "0.0.0.0/0" || clean == "::/0" || clean == "0:0:0:0:0:0:0:0/0"
    }

    fun validateCidr(raw: String): VpnValidationResult {
        val clean = raw.trim()
        if (clean.isEmpty()) {
            return VpnValidationResult(
                valid = false,
                error = "请输入内网 IP 网段，例如 10.0.0.0/8",
            )
        }
        if (WHITESPACE_REGEX.containsMatchIn(clean)) {
            return VpnValidationResult(
                valid = false,
                error = "网段中不能包含空格，请逐条添加",
            )
        }

        val slashIdx = clean.indexOf('/')
        if (slashIdx < 0) {
            if (isValidIpv4(clean)) {
                return VpnValidationResult(
                    valid = false,
                    error = "缺少子网掩码长度，单个主机请写为 $clean/32，网段可写为 /24",
                )
            }
            if (isValidIpv6(clean)) {
                return VpnValidationResult(
                    valid = false,
                    error = "缺少 IPv6 前缀长度，单个主机请写为 $clean/128，网段可写为 /64",
                )
            }
            return VpnValidationResult(
                valid = false,
                error = "格式无效，请使用 CIDR 格式（如 192.168.50.0/24 或 fd00::/8）",
            )
        }

        val ipPart = clean.substring(0, slashIdx)
        val prefixStr = clean.substring(slashIdx + 1)
        if (!IPV4_PART_REGEX.matches(prefixStr)) {
            return VpnValidationResult(
                valid = false,
                error = "掩码前缀必须为非负整数（如 /24 或 /64）",
            )
        }
        val prefix = prefixStr.toIntOrNull()
            ?: return VpnValidationResult(valid = false, error = "掩码前缀格式无效")

        if (isValidIpv4(ipPart)) {
            if (prefix !in 0..32) {
                return VpnValidationResult(
                    valid = false,
                    error = "IPv4 掩码长度须在 0 到 32 之间",
                )
            }
            val normalized = "$ipPart/$prefix"
            return VpnValidationResult(
                valid = true,
                normalized = normalized,
                warning = if (prefix == 0) {
                    "0.0.0.0/0 会接管全部 IPv4 流量，可能影响常规上网，建议仅填写内网段"
                } else {
                    null
                },
            )
        }

        if (isValidIpv6(ipPart)) {
            if (prefix !in 0..128) {
                return VpnValidationResult(
                    valid = false,
                    error = "IPv6 前缀长度须在 0 到 128 之间",
                )
            }
            val normalized = "${ipPart.removePrefix("[").removeSuffix("]").lowercase()}/$prefix"
            return VpnValidationResult(
                valid = true,
                normalized = normalized,
                warning = if (prefix == 0) {
                    "::/0 会接管全部 IPv6 流量，建议仅填写内网 IPv6 前缀"
                } else {
                    null
                },
            )
        }

        return VpnValidationResult(
            valid = false,
            error = "IP 地址无效，请检查格式（如 10.144.0.0/24 或 fd7a:115c:a1e0::/48）",
        )
    }

    fun normalizeDomainInput(raw: String): String {
        var clean = raw.trim().lowercase()
        while (clean.startsWith("*.") || clean.startsWith("+.") || clean.startsWith(".")) {
            clean = if (clean.startsWith("*.") || clean.startsWith("+.")) {
                clean.substring(2)
            } else {
                clean.substring(1)
            }
        }
        return clean.removeSuffix(".")
    }

    fun validateDomain(raw: String): VpnValidationResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return VpnValidationResult(
                valid = false,
                error = "请输入内网域名或后缀，例如 corp.local 或 ts.net",
            )
        }
        if (SCHEME_PREFIX_REGEX.containsMatchIn(trimmed)) {
            return VpnValidationResult(
                valid = false,
                error = "请仅填写域名或后缀，不要包含 http:// 或协议前缀",
            )
        }
        if (DOMAIN_FORBIDDEN_REGEX.containsMatchIn(trimmed)) {
            return VpnValidationResult(
                valid = false,
                error = "域名不能包含空格、路径或端口，例如应写 corp.local",
            )
        }

        val normalized = normalizeDomainInput(trimmed)
        if (normalized.isEmpty()) {
            return VpnValidationResult(
                valid = false,
                error = "请输入有效的内网域名后缀，例如 corp.local",
            )
        }
        if (isValidIpv4(normalized) || isValidIpv6(normalized)) {
            return VpnValidationResult(
                valid = false,
                error = "检测到 IP 地址，请将 IP/网段添加到「内网 IP 网段」中",
            )
        }
        if (normalized.length > 253) {
            return VpnValidationResult(
                valid = false,
                error = "域名总长度不能超过 253 个字符",
            )
        }
        if (normalized.contains("..")) {
            return VpnValidationResult(
                valid = false,
                error = "域名格式无效，不能包含连续的点号",
            )
        }

        val labels = normalized.split('.')
        for (label in labels) {
            if (!DOMAIN_LABEL_REGEX.matches(label)) {
                return VpnValidationResult(
                    valid = false,
                    error = "域名仅支持字母、数字和连字符（-），且首尾不能为连字符",
                )
            }
        }

        return VpnValidationResult(valid = true, normalized = normalized)
    }

    fun validateDnsServer(raw: String): VpnValidationResult {
        val clean = raw.trim()
        if (clean.isEmpty()) {
            return VpnValidationResult(
                valid = false,
                error = "请输入内网 DNS 服务器地址，例如 10.0.0.53",
            )
        }
        if (WHITESPACE_REGEX.containsMatchIn(clean)) {
            return VpnValidationResult(
                valid = false,
                error = "DNS 地址不能包含空格",
            )
        }

        if (isValidIpv4(clean) || isValidIpv6(clean)) {
            return VpnValidationResult(valid = true, normalized = clean)
        }

        val lower = clean.lowercase()
        if (lower == "system" || lower.startsWith("dhcp://")) {
            return VpnValidationResult(valid = true, normalized = clean)
        }

        if (DNS_SCHEME_REGEX.containsMatchIn(clean)) {
            return runCatching {
                val uri = URI(clean)
                val host = uri.host
                if (host.isNullOrBlank()) {
                    VpnValidationResult(valid = false, error = "DNS 地址缺少主机名或 IP")
                } else if (uri.port != -1 && uri.port !in 1..65535) {
                    VpnValidationResult(valid = false, error = "DNS 端口须在 1 到 65535 之间")
                } else {
                    VpnValidationResult(valid = true, normalized = clean)
                }
            }.getOrElse {
                VpnValidationResult(valid = false, error = "DNS URL 格式无效，请检查地址与端口")
            }
        }

        val bracketMatch = BRACKET_HOST_PORT_REGEX.matchEntire(clean)
        if (bracketMatch != null) {
            val ip6 = bracketMatch.groupValues[1]
            val port = bracketMatch.groupValues[2].toIntOrNull() ?: -1
            if (!isValidIpv6(ip6)) {
                return VpnValidationResult(valid = false, error = "方括号内的 IPv6 地址格式无效")
            }
            if (port !in 1..65535) {
                return VpnValidationResult(valid = false, error = "DNS 端口须在 1 到 65535 之间")
            }
            return VpnValidationResult(valid = true, normalized = clean)
        }

        val lastColon = clean.lastIndexOf(':')
        if (lastColon > 0 && clean.indexOf(':') == lastColon) {
            val host = clean.substring(0, lastColon)
            val portStr = clean.substring(lastColon + 1)
            if (!PORT_DIGITS_REGEX.matches(portStr)) {
                return VpnValidationResult(valid = false, error = "DNS 端口必须为 1-65535 的数字")
            }
            val port = portStr.toIntOrNull() ?: -1
            if (port !in 1..65535) {
                return VpnValidationResult(valid = false, error = "DNS 端口须在 1 到 65535 之间")
            }
            if (isValidIpv4(host) || isValidHostname(host)) {
                return VpnValidationResult(valid = true, normalized = clean)
            }
        }

        return VpnValidationResult(
            valid = false,
            error = "请输入有效的 DNS IP 或地址，例如 10.0.0.53 或 10.0.0.53:53",
        )
    }

    fun detectProbeMode(target: String): String {
        val clean = target.trim()
        if (clean.isEmpty()) return "empty"
        if (HTTP_SCHEME_REGEX.containsMatchIn(clean)) return "http"
        return "tcp"
    }

    fun validateProbeTarget(
        raw: String,
        mode: VpnProbeMode = VpnProbeMode.Auto,
    ): VpnValidationResult {
        val clean = raw.trim()
        if (clean.isEmpty()) {
            return VpnValidationResult(valid = true, normalized = "")
        }
        if (WHITESPACE_REGEX.containsMatchIn(clean)) {
            return VpnValidationResult(valid = false, error = "探活目标不能包含空格")
        }

        val hasHttpScheme = HTTP_SCHEME_REGEX.containsMatchIn(clean)
        if (hasHttpScheme) {
            if (mode == VpnProbeMode.Tcp) {
                return VpnValidationResult(
                    valid = false,
                    error = "TCP 探活模式请直接填写 主机:端口（如 10.0.0.1:22），不要加 http://",
                )
            }
            return runCatching {
                val uri = URI(clean)
                val scheme = uri.scheme?.lowercase()
                if (scheme != "http" && scheme != "https") {
                    VpnValidationResult(valid = false, error = "HTTP 探活仅支持 http:// 或 https:// 协议")
                } else if (uri.host.isNullOrBlank()) {
                    VpnValidationResult(valid = false, error = "HTTP 探活地址缺少主机名或 IP")
                } else if (uri.port != -1 && uri.port !in 1..65535) {
                    VpnValidationResult(valid = false, error = "URL 端口号须在 1 到 65535 之间")
                } else {
                    VpnValidationResult(valid = true, normalized = clean)
                }
            }.getOrElse {
                VpnValidationResult(
                    valid = false,
                    error = "HTTP 探活地址格式无效，例如 http://192.168.10.1:8080/health",
                )
            }
        }

        if (clean.contains("://")) {
            return VpnValidationResult(
                valid = false,
                error = "探活目标仅支持 TCP（主机:端口）或 HTTP（http:// / https://）",
            )
        }

        if (mode == VpnProbeMode.Http) {
            return VpnValidationResult(
                valid = false,
                error = "HTTP 探活目标需以 http:// 或 https:// 开头",
            )
        }

        val bracketMatch = BRACKET_HOST_PORT_REGEX.matchEntire(clean)
        if (bracketMatch != null) {
            val ip6 = bracketMatch.groupValues[1]
            val port = bracketMatch.groupValues[2].toIntOrNull() ?: -1
            if (!isValidIpv6(ip6)) {
                return VpnValidationResult(valid = false, error = "IPv6 地址格式无效，例如 [fd00::1]:22")
            }
            if (port !in 1..65535) {
                return VpnValidationResult(valid = false, error = "端口号须在 1 到 65535 之间")
            }
            return VpnValidationResult(valid = true, normalized = clean)
        }

        val lastColon = clean.lastIndexOf(':')
        if (lastColon <= 0 || clean.indexOf(':') != lastColon) {
            return VpnValidationResult(
                valid = false,
                error = "TCP 探活目标需包含端口，例如 10.0.0.1:22 或 nas.corp.local:443（IPv6 请用 [地址]:端口）",
            )
        }

        val host = clean.substring(0, lastColon)
        val portStr = clean.substring(lastColon + 1)
        if (!PORT_DIGITS_REGEX.matches(portStr)) {
            return VpnValidationResult(valid = false, error = "端口号必须为 1 到 65535 之间的整数")
        }
        val port = portStr.toIntOrNull() ?: -1
        if (port !in 1..65535) {
            return VpnValidationResult(valid = false, error = "端口号须在 1 到 65535 之间")
        }
        if (!isValidIpv4(host) && !isValidHostname(host)) {
            return VpnValidationResult(
                valid = false,
                error = "主机名或 IP 格式无效，例如 10.0.0.1:22 或 git.corp.local:443",
            )
        }

        return VpnValidationResult(valid = true, normalized = clean)
    }

    fun validateZeroTierNetworkId(raw: String): VpnValidationResult {
        val clean = raw.trim().lowercase()
        if (clean.isEmpty()) {
            return VpnValidationResult(
                valid = false,
                error = "请输入 16 位十六进制 ZeroTier 网络 ID",
            )
        }
        if (!HEX_16_REGEX.matches(clean)) {
            return VpnValidationResult(
                valid = false,
                error = "ZeroTier 网络 ID 必须为 16 位十六进制字符（0-9、a-f），例如 8056c2e21c000001",
            )
        }
        return VpnValidationResult(valid = true, normalized = clean)
    }

    fun validatePort(port: Int): VpnValidationResult {
        if (port !in 1..65535) {
            return VpnValidationResult(
                valid = false,
                error = "端口号须为 1 到 65535 之间的整数",
            )
        }
        return VpnValidationResult(valid = true, normalized = port.toString())
    }

    fun validatePortString(raw: String): VpnValidationResult {
        val clean = raw.trim()
        if (clean.isEmpty()) {
            return VpnValidationResult(valid = false, error = "请输入 1 到 65535 之间的端口号")
        }
        if (!PORT_DIGITS_REGEX.matches(clean)) {
            return VpnValidationResult(valid = false, error = "端口号必须为 1 到 65535 之间的整数")
        }
        val port = clean.toIntOrNull()
            ?: return VpnValidationResult(valid = false, error = "端口号须为 1 到 65535 之间的整数")
        return validatePort(port)
    }

    fun validateServerAddress(raw: String): VpnValidationResult {
        val clean = raw.trim()
        if (clean.isEmpty()) {
            return VpnValidationResult(valid = false, error = "请输入服务端域名或 IP 地址")
        }
        if (WHITESPACE_REGEX.containsMatchIn(clean)) {
            return VpnValidationResult(valid = false, error = "服务端地址不能包含空格")
        }
        if (clean.contains("://")) {
            return VpnValidationResult(valid = false, error = "请仅填写域名或 IP，不要包含协议前缀")
        }
        val stripped = clean.removePrefix("[").removeSuffix("]")
        if (isValidIpv4(stripped) || isValidIpv6(stripped) || isValidHostname(stripped)) {
            return VpnValidationResult(valid = true, normalized = stripped)
        }
        return VpnValidationResult(
            valid = false,
            error = "服务端地址格式无效，请输入有效的域名、IPv4 或 IPv6 地址",
        )
    }

    // -------------------------------------------------------------------------
    // Static Route Parsing & Batch Import Helpers
    // -------------------------------------------------------------------------

    /**
     * 解析单条静态路由输入，支持：
     * - 标准 CIDR（10.20.0.0/16、fd00::/48）
     * - 传统 IPv4 子网掩码（192.168.50.0 255.255.255.0 或 192.168.50.0/255.255.255.0）
     * - OpenVPN 指令行（route 172.20.0.0 255.255.0.0、push "route ..."、route-ipv6 ...）
     * - 单主机 IP 自动补 /32 或 /128
     * - ! 前缀表示排除直连，# 或 ; 表示行尾备注
     */
    fun parseStaticRouteInput(
        raw: String,
        defaultAction: VpnRouteAction = VpnRouteAction.Vpn,
        noteOverride: String? = null,
    ): StaticRouteParseResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return StaticRouteParseResult(
                valid = false,
                error = "请输入静态路由目标，例如 10.20.0.0/16 或 192.168.50.0 255.255.255.0",
            )
        }

        val commentIdx = trimmed.indexOfFirst { it == '#' || it == ';' }
        var body = if (commentIdx >= 0) trimmed.substring(0, commentIdx).trim() else trimmed
        val inlineNote = if (commentIdx >= 0) trimmed.substring(commentIdx + 1).trim() else ""
        if (body.isEmpty()) {
            return StaticRouteParseResult(
                valid = false,
                error = "仅包含备注符号，请输入有效的 IP 或网段",
            )
        }

        var action = defaultAction
        var explicitAction = false
        if (body.startsWith("!")) {
            action = VpnRouteAction.Direct
            explicitAction = true
            body = body.substring(1).trim()
            if (body.isEmpty()) {
                return StaticRouteParseResult(
                    valid = false,
                    error = "排除前缀 ! 后缺少目标网段，例如 !192.168.1.0/24",
                )
            }
        }

        var fromRouteDirective = false
        var forceIpv6 = false

        val pushMatch = PUSH_DIRECTIVE_REGEX.matchEntire(body)
        if (pushMatch != null) {
            var inner = pushMatch.groupValues[1].trim()
            if (inner.length >= 2 && (
                    (inner.startsWith("\"") && inner.endsWith("\"")) ||
                        (inner.startsWith("'") && inner.endsWith("'"))
                    )
            ) {
                inner = inner.substring(1, inner.length - 1).trim()
            }
            if (inner.isEmpty()) {
                return StaticRouteParseResult(
                    valid = false,
                    error = "push 指令内容为空，例如 push \"route 10.20.0.0 255.255.0.0\"",
                )
            }
            body = inner
        }

        val routeV6Match = ROUTE_V6_DIRECTIVE_REGEX.matchEntire(body)
        if (routeV6Match != null) {
            fromRouteDirective = true
            forceIpv6 = true
            body = routeV6Match.groupValues[1].trim()
        } else {
            val routeV4Match = ROUTE_V4_DIRECTIVE_REGEX.matchEntire(body)
            if (routeV4Match != null) {
                fromRouteDirective = true
                body = routeV4Match.groupValues[1].trim()
            } else if (pushMatch != null) {
                return StaticRouteParseResult(
                    valid = false,
                    error = "仅支持解析 push \"route ...\" 或 push \"route-ipv6 ...\" 路由指令",
                )
            }
        }

        val tokens = body.split(WHITESPACE_SPLIT_REGEX).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) {
            return StaticRouteParseResult(
                valid = false,
                error = "请输入有效的静态路由网段或 IP 地址",
            )
        }

        val cidrResult: Pair<String?, String?> = when {
            forceIpv6 -> {
                val target = tokens[0]
                if (!explicitAction && tokens.size >= 2 && tokens[1].equals("net_gateway", ignoreCase = true)) {
                    action = VpnRouteAction.Direct
                }
                parseIpv6TargetToCanonicalCidr(target)
            }

            fromRouteDirective -> {
                val first = tokens[0]
                if (first.contains('/')) {
                    if (!explicitAction && tokens.size >= 2 && tokens[1].equals("net_gateway", ignoreCase = true)) {
                        action = VpnRouteAction.Direct
                    }
                    parseSingleTokenCidrOrIp(first)
                } else if (tokens.size == 1) {
                    parseSingleTokenCidrOrIp(first)
                } else {
                    val second = tokens[1]
                    if (isValidIpv4(first)) {
                        if (second.lowercase() in OPENVPN_GATEWAY_KEYWORDS) {
                            if (!explicitAction && second.equals("net_gateway", ignoreCase = true)) {
                                action = VpnRouteAction.Direct
                            }
                            canonicalizeIpv4Cidr(first, 32) to null
                        } else {
                            val prefix = ipv4MaskToPrefix(second)
                            if (prefix == null) {
                                null to "子网掩码无效（须为连续掩码，如 255.255.255.0）"
                            } else {
                                if (!explicitAction && tokens.size >= 3 && tokens[2].equals("net_gateway", ignoreCase = true)) {
                                    action = VpnRouteAction.Direct
                                }
                                canonicalizeIpv4Cidr(first, prefix) to null
                            }
                        }
                    } else if (isValidIpv6(first)) {
                        if (!explicitAction && second.equals("net_gateway", ignoreCase = true)) {
                            action = VpnRouteAction.Direct
                        }
                        canonicalizeIpv6Cidr(first, 128) to null
                    } else {
                        null to "route 指令中的目标 IP 无效：$first"
                    }
                }
            }

            tokens.size == 1 -> parseSingleTokenCidrOrIp(tokens[0])

            tokens.size == 2 -> {
                val ipToken = tokens[0]
                val maskToken = tokens[1]
                if (!isValidIpv4(ipToken)) {
                    null to "网段加掩码格式仅支持 IPv4 地址，例如 192.168.50.0 255.255.255.0"
                } else {
                    val prefix = ipv4MaskToPrefix(maskToken)
                    if (prefix == null) {
                        null to "子网掩码无效（须为连续掩码，如 255.255.255.0）"
                    } else {
                        canonicalizeIpv4Cidr(ipToken, prefix) to null
                    }
                }
            }

            else -> null to "单条路由包含过多空格分隔项，多条导入请使用「批量粘贴」或 OpenVPN route 指令"
        }

        val normalizedCidr = cidrResult.first
        val error = cidrResult.second
        if (normalizedCidr == null || error != null) {
            return StaticRouteParseResult(
                valid = false,
                error = error ?: "静态路由格式无效",
            )
        }

        val finalNote = noteOverride?.trim()?.ifEmpty { null } ?: inlineNote
        val warning = buildStaticRouteWarning(normalizedCidr, action)
        return StaticRouteParseResult(
            valid = true,
            route = VPNStaticRoute(
                cidr = normalizedCidr,
                action = action.id,
                enabled = true,
                note = finalNote,
            ),
            warning = warning,
        )
    }

    /**
     * 批量解析多行（或逗号分隔）静态路由文本，自动跳过空行与注释行并去重。
     */
    fun parseStaticRoutesBatch(
        raw: String,
        defaultAction: VpnRouteAction = VpnRouteAction.Vpn,
    ): StaticRouteBatchParseResult {
        if (raw.isBlank()) {
            return StaticRouteBatchParseResult()
        }
        val routes = mutableListOf<VPNStaticRoute>()
        val indexByCidr = LinkedHashMap<String, Int>()
        val errors = mutableListOf<StaticRouteBatchError>()
        val warnings = LinkedHashSet<String>()

        val lines = raw.split(NEWLINE_SPLIT_REGEX)
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith(";")) {
                return@forEachIndexed
            }

            val commentIdx = trimmed.indexOfFirst { it == '#' || it == ';' }
            val bodyPart = if (commentIdx >= 0) trimmed.substring(0, commentIdx).trim() else trimmed
            val noteSuffix = if (commentIdx >= 0) trimmed.substring(commentIdx).trim() else ""

            val candidates = if (bodyPart.contains(',') && !bodyPart.contains('"') && !bodyPart.contains('\'')) {
                bodyPart.split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .map { item -> if (noteSuffix.isNotEmpty()) "$item $noteSuffix" else item }
            } else {
                listOf(trimmed)
            }

            for (candidate in candidates) {
                val parsed = parseStaticRouteInput(candidate, defaultAction)
                if (parsed.valid && parsed.route != null) {
                    val route = parsed.route
                    val key = route.cidr.lowercase()
                    val existingIdx = indexByCidr[key]
                    if (existingIdx == null) {
                        indexByCidr[key] = routes.size
                        routes.add(route)
                    } else {
                        val prev = routes[existingIdx]
                        routes[existingIdx] = prev.copy(
                            action = route.action,
                            note = route.note.ifBlank { prev.note },
                        )
                    }
                    if (!parsed.warning.isNullOrBlank()) {
                        warnings.add(parsed.warning)
                    }
                } else {
                    errors.add(
                        StaticRouteBatchError(
                            lineNumber = idx + 1,
                            rawLine = candidate,
                            error = parsed.error ?: "静态路由格式无效",
                        ),
                    )
                }
            }
        }

        return StaticRouteBatchParseResult(
            routes = routes,
            errors = errors,
            warnings = warnings.toList(),
        )
    }

    private fun buildStaticRouteWarning(cidr: String, action: VpnRouteAction): String? {
        if (!isBroadPublicCidr(cidr)) return null
        return when (action) {
            VpnRouteAction.Vpn -> {
                if (cidr.startsWith("0.0.0.0")) {
                    "0.0.0.0/0 会匹配全部 IPv4 流量；如需全部流量走此隧道，建议直接切换「全局接管」模式"
                } else {
                    "::/0 会匹配全部 IPv6 流量；如需全部流量走此隧道，建议直接切换「全局接管」模式"
                }
            }
            VpnRouteAction.Direct -> {
                "排除 $cidr 会使默认全部流量直连，请确认是否仅需排除特定局域网段"
            }
        }
    }

    private fun parseIpv6TargetToCanonicalCidr(token: String): Pair<String?, String?> {
        val slashIdx = token.indexOf('/')
        if (slashIdx < 0) {
            return if (isValidIpv6(token)) {
                canonicalizeIpv6Cidr(token, 128) to null
            } else {
                null to "route-ipv6 指令仅支持有效的 IPv6 地址或前缀，例如 fd00::/48"
            }
        }
        if (slashIdx != token.lastIndexOf('/')) {
            return null to "IPv6 前缀格式无效，不能包含多个斜杠"
        }
        val ipPart = token.substring(0, slashIdx)
        val prefixPart = token.substring(slashIdx + 1)
        if (!isValidIpv6(ipPart)) {
            return null to "route-ipv6 指令中的 IPv6 地址无效：$ipPart"
        }
        if (!IPV4_PART_REGEX.matches(prefixPart)) {
            return null to "IPv6 前缀长度必须为 0 到 128 之间的整数"
        }
        val prefix = prefixPart.toIntOrNull()
            ?: return null to "IPv6 前缀长度无效"
        if (prefix !in 0..128) {
            return null to "IPv6 前缀长度须在 0 到 128 之间"
        }
        return canonicalizeIpv6Cidr(ipPart, prefix) to null
    }

    private fun parseSingleTokenCidrOrIp(token: String): Pair<String?, String?> {
        val slashIdx = token.indexOf('/')
        if (slashIdx < 0) {
            return when {
                isValidIpv4(token) -> canonicalizeIpv4Cidr(token, 32) to null
                isValidIpv6(token) -> canonicalizeIpv6Cidr(token, 128) to null
                else -> null to "格式无效，支持 CIDR（10.20.0.0/16）、掩码（192.168.50.0 255.255.255.0）或单 IP"
            }
        }
        if (slashIdx != token.lastIndexOf('/')) {
            return null to "网段格式无效，不能包含多个斜杠"
        }
        val ipPart = token.substring(0, slashIdx)
        val maskPart = token.substring(slashIdx + 1)
        if (maskPart.isEmpty()) {
            return null to "斜杠后缺少掩码长度或子网掩码，例如 192.168.50.0/24"
        }

        if (isValidIpv4(ipPart)) {
            if (maskPart.contains('.')) {
                val prefix = ipv4MaskToPrefix(maskPart)
                    ?: return null to "子网掩码无效（须为连续掩码，如 255.255.255.0）"
                return canonicalizeIpv4Cidr(ipPart, prefix) to null
            }
            if (!IPV4_PART_REGEX.matches(maskPart)) {
                return null to "掩码前缀必须为非负整数（如 /24）或点分掩码（如 /255.255.255.0）"
            }
            val prefix = maskPart.toIntOrNull()
                ?: return null to "掩码前缀格式无效"
            if (prefix !in 0..32) {
                return null to "IPv4 掩码长度须在 0 到 32 之间"
            }
            return canonicalizeIpv4Cidr(ipPart, prefix) to null
        }

        if (isValidIpv6(ipPart)) {
            if (!IPV4_PART_REGEX.matches(maskPart)) {
                return null to "IPv6 前缀长度必须为 0 到 128 之间的整数"
            }
            val prefix = maskPart.toIntOrNull()
                ?: return null to "IPv6 前缀长度无效"
            if (prefix !in 0..128) {
                return null to "IPv6 前缀长度须在 0 到 128 之间"
            }
            return canonicalizeIpv6Cidr(ipPart, prefix) to null
        }

        return null to "IP 地址无效，请检查格式（如 10.20.0.0/16 或 fd00::/48）"
    }

    private fun parseIpv4ToLong(ip: String): Long? {
        val parts = ip.split('.')
        if (parts.size != 4) return null
        var value = 0L
        for (part in parts) {
            if (!IPV4_PART_REGEX.matches(part)) return null
            if (part.length > 1 && part.startsWith('0')) return null
            val octet = part.toIntOrNull() ?: return null
            if (octet !in 0..255) return null
            value = (value shl 8) or octet.toLong()
        }
        return value
    }

    private fun formatIpv4FromLong(value: Long): String {
        val a = (value ushr 24) and 0xFFL
        val b = (value ushr 16) and 0xFFL
        val c = (value ushr 8) and 0xFFL
        val d = value and 0xFFL
        return "$a.$b.$c.$d"
    }

    private fun ipv4MaskToPrefix(maskStr: String): Int? {
        val mask = parseIpv4ToLong(maskStr) ?: return null
        if (mask == 0L) return 0
        val inv = mask.inv() and 0xFFFFFFFFL
        if ((inv and (inv + 1L)) != 0L) return null
        return java.lang.Long.bitCount(mask)
    }

    private fun canonicalizeIpv4Cidr(ip: String, prefix: Int): String {
        val raw = parseIpv4ToLong(ip) ?: return "$ip/$prefix"
        val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val network = raw and mask
        return "${formatIpv4FromLong(network)}/$prefix"
    }

    private fun parseIpv6ToGroups(raw: String): IntArray? {
        val addr = raw.removePrefix("[").removeSuffix("]")
        if (addr.isEmpty() || !addr.contains(':') || addr.contains(":::")) return null
        val doubleColonParts = addr.split("::")
        if (doubleColonParts.size > 2) return null

        fun parseSegment(segment: String, allowEmbeddedIpv4: Boolean): List<Int>? {
            if (segment.isEmpty()) return emptyList()
            val parts = segment.split(':')
            val out = ArrayList<Int>(parts.size + 1)
            for (i in parts.indices) {
                val part = parts[i]
                if (part.isEmpty()) return null
                if (allowEmbeddedIpv4 && i == parts.lastIndex && part.contains('.')) {
                    val v4 = parseIpv4ToLong(part) ?: return null
                    out.add(((v4 ushr 16) and 0xFFFFL).toInt())
                    out.add((v4 and 0xFFFFL).toInt())
                } else {
                    if (!IPV6_GROUP_REGEX.matches(part)) return null
                    out.add(part.toInt(16))
                }
            }
            return out
        }

        if (doubleColonParts.size == 1) {
            val groups = parseSegment(doubleColonParts[0], allowEmbeddedIpv4 = true) ?: return null
            if (groups.size != 8) return null
            return IntArray(8) { groups[it] }
        }

        val left = parseSegment(doubleColonParts[0], allowEmbeddedIpv4 = false) ?: return null
        val right = parseSegment(doubleColonParts[1], allowEmbeddedIpv4 = true) ?: return null
        if (left.size + right.size >= 8) return null
        val zeroCount = 8 - left.size - right.size
        val result = IntArray(8)
        var idx = 0
        for (g in left) result[idx++] = g
        idx += zeroCount
        for (g in right) result[idx++] = g
        return result
    }

    private fun formatIpv6Groups(groups: IntArray): String {
        var bestStart = -1
        var bestLen = 0
        var curStart = -1
        var curLen = 0
        for (i in 0 until 8) {
            if (groups[i] == 0) {
                if (curStart == -1) {
                    curStart = i
                    curLen = 1
                } else {
                    curLen++
                }
                if (curLen > bestLen) {
                    bestStart = curStart
                    bestLen = curLen
                }
            } else {
                curStart = -1
                curLen = 0
            }
        }
        if (bestLen < 2) {
            bestStart = -1
            bestLen = 0
        }
        val sb = StringBuilder()
        var i = 0
        while (i < 8) {
            if (i == bestStart) {
                sb.append("::")
                i += bestLen
                continue
            }
            if (i > 0 && i != bestStart + bestLen) {
                sb.append(':')
            }
            sb.append(groups[i].toString(16))
            i++
        }
        return sb.toString()
    }

    private fun canonicalizeIpv6Cidr(ip: String, prefix: Int): String {
        val groups = parseIpv6ToGroups(ip)
            ?: return "${ip.removePrefix("[").removeSuffix("]").lowercase()}/$prefix"
        for (i in 0 until 8) {
            val bits = (prefix - i * 16).coerceIn(0, 16)
            val mask = if (bits == 0) 0 else (0xFFFF shl (16 - bits)) and 0xFFFF
            groups[i] = groups[i] and mask
        }
        return "${formatIpv6Groups(groups)}/$prefix"
    }
}
