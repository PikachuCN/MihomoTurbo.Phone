package com.mihomoturbo.phone.ui.vpn

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.mihomoturbo.phone.core.EasyTierVPNConfig
import com.mihomoturbo.phone.core.MasqueVPNConfig
import com.mihomoturbo.phone.core.OpenVPNConfig
import com.mihomoturbo.phone.core.SSHVPNConfig
import com.mihomoturbo.phone.core.TailscaleVPNConfig
import com.mihomoturbo.phone.core.TrustTunnelVPNConfig
import com.mihomoturbo.phone.core.VPNImportResult
import com.mihomoturbo.phone.core.VPNProbeConfig
import com.mihomoturbo.phone.core.VPNProfileDetail
import com.mihomoturbo.phone.core.VPNProfileInput
import com.mihomoturbo.phone.core.VPNRoutingConfig
import com.mihomoturbo.phone.core.VPNSecretMask
import com.mihomoturbo.phone.core.VPNSecretsInput
import com.mihomoturbo.phone.core.VPNStaticRoute
import com.mihomoturbo.phone.core.VPNYAMLPreview
import com.mihomoturbo.phone.core.WireGuardVPNConfig
import com.mihomoturbo.phone.core.ZeroTierVPNConfig
import com.mihomoturbo.phone.data.AppStateHolder
import com.mihomoturbo.phone.ui.components.MihomoBadge
import com.mihomoturbo.phone.ui.components.MihomoButton
import com.mihomoturbo.phone.ui.components.MihomoButtonVariant
import com.mihomoturbo.phone.ui.components.MihomoHairlineDivider
import com.mihomoturbo.phone.ui.components.MihomoIconButton
import com.mihomoturbo.phone.ui.components.MihomoInlineBanner
import com.mihomoturbo.phone.ui.components.MihomoSectionHeader
import com.mihomoturbo.phone.ui.components.MihomoSegmentedControl
import com.mihomoturbo.phone.ui.components.MihomoSurfaceCard
import com.mihomoturbo.phone.ui.components.MihomoSwitch
import com.mihomoturbo.phone.ui.components.MihomoTextField
import com.mihomoturbo.phone.ui.components.SegmentOption
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.components.resolveColors
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.theme.MihomoSkinBackdrop
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 构建指定协议的默认表单输入。
 */
internal fun buildDefaultVpnProfileInput(protocol: VpnProtocolId): VPNProfileInput {
    val meta = VpnMeta.getProtocolMeta(protocol)
    val defaultRoutes = meta.defaultIntranetCidrs.map { cidr ->
        VPNStaticRoute(
            cidr = cidr,
            action = VpnRouteAction.Vpn.id,
            enabled = true,
            note = "",
        )
    }
    val baseRouting = VpnMeta.syncRoutingStaticRoutes(
        routing = VPNRoutingConfig(
            intranetCidrs = meta.defaultIntranetCidrs,
            staticRoutes = defaultRoutes,
            intranetDomains = meta.defaultIntranetDomains,
            intranetDns = emptyList(),
            routeMode = VpnRouteMode.Split.id,
            resolveRoutes = false,
            bypassFakeIp = true,
            acceptPushedRoutes = true,
            acceptPushedDns = true,
            autoProtocolDns = meta.defaultAutoProtocolDns,
            includeInVpnGroup = true,
            dialerProxy = "",
            ipVersion = "",
        ),
        routes = defaultRoutes,
    )
    val base = VPNProfileInput(
        name = meta.defaultName,
        protocol = protocol.id,
        enabled = true,
        note = "",
        routing = baseRouting,
        probe = VPNProbeConfig(
            mode = "auto",
            target = "",
            timeoutMs = 6000,
        ),
        secrets = VPNSecretsInput(),
    )
    return when (protocol) {
        VpnProtocolId.WireGuard -> base.copy(
            wireguard = WireGuardVPNConfig(
                port = 51820,
                mtu = 1420,
                persistentKeepalive = 25,
                udp = true,
            ),
        )
        VpnProtocolId.EasyTier -> base.copy(
            easytier = EasyTierVPNConfig(
                dhcp = true,
                peers = listOf(VpnMeta.easyTierPublicPeers.first()),
                tldDnsZone = "et.net",
                udp = true,
                acceptDns = true,
                enableEncryption = true,
                latencyFirst = true,
                noListener = true,
            ),
        )
        VpnProtocolId.Tailscale -> base.copy(
            tailscale = TailscaleVPNConfig(
                ephemeral = false,
                udp = true,
                acceptRoutes = true,
                exitNodeAllowLanAccess = false,
            ),
        )
        VpnProtocolId.ZeroTier -> base.copy(
            zerotier = ZeroTierVPNConfig(
                udp = true,
                remoteDnsResolve = false,
            ),
        )
        VpnProtocolId.Ssh -> base.copy(
            ssh = SSHVPNConfig(
                port = 22,
                username = "root",
                authType = "password",
            ),
        )
        VpnProtocolId.OpenVpn -> base.copy(
            openvpn = OpenVPNConfig(
                port = 1194,
                proto = "udp",
                dev = "tun",
                udp = true,
            ),
        )
        VpnProtocolId.Masque -> base.copy(
            masque = MasqueVPNConfig(
                port = 443,
                mtu = 1280,
                udp = true,
            ),
        )
        VpnProtocolId.TrustTunnel -> base.copy(
            trusttunnel = TrustTunnelVPNConfig(
                port = 443,
                udp = true,
                healthCheck = true,
                quic = false,
            ),
        )
    }
}

private fun normalizeImportedInput(imported: VPNProfileInput, existingId: String): VPNProfileInput {
    val proto = VpnMeta.normalizeProtocol(imported.protocol)
    val base = buildDefaultVpnProfileInput(proto)
    val rawRoutes = VpnMeta.effectiveStaticRoutes(imported.routing)
    val resolvedRoutes = if (existingId.isBlank() && rawRoutes.isEmpty()) {
        VpnMeta.effectiveStaticRoutes(base.routing)
    } else {
        rawRoutes
    }
    val resolvedDomains = if (existingId.isBlank() && imported.routing.intranetDomains.isEmpty()) {
        base.routing.intranetDomains
    } else {
        imported.routing.intranetDomains
    }
    val normalizedRouting = VpnMeta.syncRoutingStaticRoutes(
        routing = imported.routing.copy(
            intranetDomains = resolvedDomains,
            routeMode = VpnMeta.normalizeRouteMode(imported.routing.routeMode).id,
            ipVersion = VpnMeta.normalizeIpVersion(imported.routing.ipVersion),
        ),
        routes = resolvedRoutes,
    )
    return base.copy(
        id = existingId.ifBlank { imported.id },
        name = imported.name.trim().ifEmpty { base.name },
        protocol = proto.id,
        enabled = imported.enabled,
        note = imported.note,
        sortOrder = imported.sortOrder,
        routing = normalizedRouting,
        probe = imported.probe.copy(
            mode = imported.probe.mode.ifBlank { "auto" },
            timeoutMs = if (imported.probe.timeoutMs > 0) imported.probe.timeoutMs else 6000,
        ),
        wireguard = if (proto == VpnProtocolId.WireGuard) imported.wireguard ?: base.wireguard else null,
        easytier = if (proto == VpnProtocolId.EasyTier) imported.easytier ?: base.easytier else null,
        tailscale = if (proto == VpnProtocolId.Tailscale) imported.tailscale ?: base.tailscale else null,
        zerotier = if (proto == VpnProtocolId.ZeroTier) imported.zerotier ?: base.zerotier else null,
        ssh = if (proto == VpnProtocolId.Ssh) imported.ssh ?: base.ssh else null,
        openvpn = if (proto == VpnProtocolId.OpenVpn) imported.openvpn ?: base.openvpn else null,
        masque = if (proto == VpnProtocolId.Masque) imported.masque ?: base.masque else null,
        trusttunnel = if (proto == VpnProtocolId.TrustTunnel) imported.trusttunnel ?: base.trusttunnel else null,
        secrets = imported.secrets,
    )
}

/**
 * 完整 8 协议 VPN 隧道全屏编辑抽屉（3 分段页签：连接配置 / 路由与 DNS / 探活与预览）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VpnEditorSheet(
    initialProtocol: VpnProtocolId,
    editingDetail: VPNProfileDetail?,
    initialImportResult: VPNImportResult?,
    dialerProxySuggestions: List<String>,
    stateHolder: AppStateHolder,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    initialTab: VpnEditorTab = VpnEditorTab.Connection,
) {
    val context = LocalContext.current
    val colors = MihomoTheme.colors
    val scope = rememberCoroutineScope()
    val appUiState by stateHolder.uiState.collectAsState()

    SyncVpnFullscreenDialogSystemBars(isDark = colors.isDark)

    val isEditing = editingDetail != null
    val initialInput = remember(editingDetail, initialImportResult, initialProtocol) {
        when {
            editingDetail != null -> normalizeImportedInput(editingDetail.toInput(), editingDetail.profile.id)
            initialImportResult != null -> normalizeImportedInput(initialImportResult.input, "")
            else -> buildDefaultVpnProfileInput(initialProtocol)
        }
    }

    var form by remember(initialInput) { mutableStateOf(initialInput) }
    var activeTab by remember(initialTab, editingDetail?.profile?.id) { mutableStateOf(initialTab) }
    var liveCachedPush by remember(editingDetail) { mutableStateOf(editingDetail?.profile?.cachedPush) }
    var liveRuntime by remember(editingDetail) { mutableStateOf(editingDetail?.runtime) }
    val secretMask = remember(editingDetail) { editingDetail?.secretMask ?: VPNSecretMask() }

    val protocol = VpnMeta.normalizeProtocol(form.protocol)
    val meta = VpnMeta.getProtocolMeta(protocol)

    val liveSummary = remember(appUiState.vpns, form.id) {
        if (form.id.isBlank()) null else appUiState.vpns.firstOrNull { it.id == form.id }
    }
    var seenSummaryPush by remember(editingDetail, form.id) { mutableStateOf(liveSummary?.cachedPush) }
    var seenSummaryRuntime by remember(editingDetail, form.id) { mutableStateOf(liveSummary?.runtime) }
    LaunchedEffect(liveSummary?.cachedPush, liveSummary?.runtime) {
        val summary = liveSummary ?: return@LaunchedEffect
        val pushChanged = summary.cachedPush != seenSummaryPush
        val runtimeChanged = summary.runtime != seenSummaryRuntime
        if (pushChanged) {
            seenSummaryPush = summary.cachedPush
            liveCachedPush = summary.cachedPush
        } else if (liveCachedPush == null && summary.cachedPush != null) {
            liveCachedPush = summary.cachedPush
        }
        if (runtimeChanged) {
            seenSummaryRuntime = summary.runtime
            liveRuntime = summary.runtime
        } else if (liveRuntime == null) {
            liveRuntime = summary.runtime
        }
    }
    val effectiveCachedPush = liveCachedPush ?: liveSummary?.cachedPush
    val effectiveRuntime = liveRuntime ?: liveSummary?.runtime
    val syncingPush = form.id.isNotBlank() && form.id in appUiState.syncingPushedVpnIds

    var importNotes by remember(initialImportResult) {
        mutableStateOf(initialImportResult?.notes.orEmpty())
    }
    var importWarnings by remember(initialImportResult) {
        mutableStateOf(initialImportResult?.warnings.orEmpty())
    }
    var showYamlImportBox by remember { mutableStateOf(false) }
    var yamlImportText by remember { mutableStateOf("") }
    var importingBusy by remember { mutableStateOf(false) }

    var advancedExpanded by remember { mutableStateOf(false) }
    var awgExpanded by remember(form.wireguard?.amneziaWg != null) {
        mutableStateOf(form.wireguard?.amneziaWg != null)
    }

    var previewResult by remember { mutableStateOf<VPNYAMLPreview?>(null) }
    var previewRevealSecrets by remember { mutableStateOf(false) }
    var previewLoading by remember { mutableStateOf(false) }

    var validationError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }

    val connectionScroll = rememberScrollState()
    val routingScroll = rememberScrollState()
    val diagnosticsScroll = rememberScrollState()

    val openConfigFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            importingBusy = true
            val readResult = withContext(Dispatchers.IO) {
                readTextAndNameFromUri(context, uri)
            }
            if (readResult == null) {
                stateHolder.showToast("无法读取所选配置文件", isError = true)
                importingBusy = false
                return@launch
            }
            val (fileName, content) = readResult
            val importRes = when (protocol) {
                VpnProtocolId.OpenVpn -> stateHolder.importVpnOpenVpn(content, fileName)
                VpnProtocolId.WireGuard -> stateHolder.importVpnWireGuard(content, fileName)
                else -> stateHolder.importVpnYaml(content)
            }
            importingBusy = false
            importRes.fold(
                onSuccess = { res ->
                    form = normalizeImportedInput(res.input, form.id)
                    importNotes = res.notes
                    importWarnings = res.warnings
                    validationError = null
                    previewResult = null
                    stateHolder.showToast("已解析配置文件「${fileName.ifBlank { "配置" }}」并回填表单")
                },
                onFailure = { err ->
                    stateHolder.showToast(err.message ?: "解析配置文件失败", isError = true)
                },
            )
        }
    }

    BackHandler(onBack = onDismiss)

    fun switchProtocol(nextProto: VpnProtocolId) {
        if (nextProto == protocol || isEditing) return
        val prevName = form.name
        val prevDefaultName = meta.defaultName
        val nextDefault = buildDefaultVpnProfileInput(nextProto)
        form = nextDefault.copy(
            name = if (prevName.isBlank() || prevName == prevDefaultName) nextDefault.name else prevName,
            note = form.note,
        )
        validationError = null
        previewResult = null
        advancedExpanded = false
        awgExpanded = false
    }

    fun prepareFormForSubmission(): VPNProfileInput {
        val syncedRouting = VpnMeta.syncRoutingStaticRoutes(
            routing = form.routing.copy(
                routeMode = VpnMeta.normalizeRouteMode(form.routing.routeMode).id,
                ipVersion = VpnMeta.normalizeIpVersion(form.routing.ipVersion),
            ),
            routes = VpnMeta.effectiveStaticRoutes(form.routing),
        )
        return form.copy(routing = syncedRouting)
    }

    fun validateFormBeforeSave(candidate: VPNProfileInput): String? {
        if (candidate.name.trim().isEmpty()) return "请填写隧道名称"
        val probeCheck = VpnMeta.validateProbeTarget(
            candidate.probe.target,
            when (candidate.probe.mode.lowercase()) {
                "tcp" -> VpnProbeMode.Tcp
                "http" -> VpnProbeMode.Http
                else -> VpnProbeMode.Auto
            },
        )
        if (!probeCheck.valid) return probeCheck.error

        return when (protocol) {
            VpnProtocolId.WireGuard -> {
                val cfg = candidate.wireguard ?: WireGuardVPNConfig()
                if (cfg.ip.isBlank() && cfg.ipv6.isBlank()) {
                    return "WireGuard 至少需要填写本机 IPv4 或 IPv6 地址"
                }
                if (candidate.secrets.wireguardPrivateKey.isBlank() && !secretMask.hasWireguardPrivateKey) {
                    return "WireGuard 缺少本机私钥"
                }
                if (cfg.peers.isNotEmpty()) {
                    cfg.peers.forEachIndexed { idx, peer ->
                        val srvCheck = VpnMeta.validateServerAddress(peer.server)
                        if (!srvCheck.valid) return "WireGuard 对端 #${idx + 1} ${srvCheck.error}"
                        val portCheck = VpnMeta.validatePort(peer.port)
                        if (!portCheck.valid) return "WireGuard 对端 #${idx + 1} ${portCheck.error}"
                        if (peer.publicKey.isBlank()) return "WireGuard 对端 #${idx + 1} 缺少对端公钥"
                    }
                    null
                } else {
                    val srvCheck = VpnMeta.validateServerAddress(cfg.server)
                    if (!srvCheck.valid) return "WireGuard ${srvCheck.error}"
                    val portCheck = VpnMeta.validatePort(cfg.port)
                    if (!portCheck.valid) return "WireGuard ${portCheck.error}"
                    if (cfg.publicKey.isBlank()) return "WireGuard 缺少服务端公钥"
                    null
                }
            }
            VpnProtocolId.EasyTier -> {
                val cfg = candidate.easytier ?: EasyTierVPNConfig()
                if (cfg.networkName.isBlank()) return "EasyTier 缺少网络名称"
                null
            }
            VpnProtocolId.Tailscale -> null
            VpnProtocolId.ZeroTier -> {
                val cfg = candidate.zerotier ?: ZeroTierVPNConfig()
                val netCheck = VpnMeta.validateZeroTierNetworkId(cfg.network)
                if (!netCheck.valid) return netCheck.error
                null
            }
            VpnProtocolId.Ssh -> {
                val cfg = candidate.ssh ?: SSHVPNConfig()
                val srvCheck = VpnMeta.validateServerAddress(cfg.server)
                if (!srvCheck.valid) return "SSH ${srvCheck.error}"
                val portCheck = VpnMeta.validatePort(cfg.port)
                if (!portCheck.valid) return "SSH ${portCheck.error}"
                if (cfg.username.isBlank()) return "SSH 缺少登录用户名"
                if (cfg.authType == "key") {
                    if (candidate.secrets.sshPrivateKey.isBlank() &&
                        (!secretMask.hasSshPrivateKey || candidate.secrets.clearSshPrivateKey)
                    ) {
                        return "SSH 私钥认证模式需要提供 PEM 私钥"
                    }
                } else {
                    if (candidate.secrets.sshPassword.isBlank() &&
                        (!secretMask.hasSshPassword || candidate.secrets.clearSshPassword)
                    ) {
                        return "SSH 密码认证模式需要提供密码"
                    }
                }
                null
            }
            VpnProtocolId.OpenVpn -> {
                val cfg = candidate.openvpn ?: OpenVPNConfig()
                val srvCheck = VpnMeta.validateServerAddress(cfg.server)
                if (!srvCheck.valid) return "OpenVPN ${srvCheck.error}"
                val portCheck = VpnMeta.validatePort(cfg.port)
                if (!portCheck.valid) return "OpenVPN ${portCheck.error}"
                if (cfg.ca.isBlank()) return "OpenVPN 缺少 CA 证书内容"
                null
            }
            VpnProtocolId.Masque -> {
                val cfg = candidate.masque ?: MasqueVPNConfig()
                val srvCheck = VpnMeta.validateServerAddress(cfg.server)
                if (!srvCheck.valid) return "MASQUE ${srvCheck.error}"
                val portCheck = VpnMeta.validatePort(cfg.port)
                if (!portCheck.valid) return "MASQUE ${portCheck.error}"
                if (cfg.publicKey.isBlank()) return "MASQUE 缺少服务端公钥"
                if (candidate.secrets.masquePrivateKey.isBlank() && !secretMask.hasMasquePrivateKey) {
                    return "MASQUE 缺少客户端 ECDSA 私钥"
                }
                if (cfg.network != "h3-l4proxy" && cfg.ip.isBlank() && cfg.ipv6.isBlank()) {
                    return "MASQUE 至少需要填写本机隧道 IPv4 或 IPv6 地址"
                }
                null
            }
            VpnProtocolId.TrustTunnel -> {
                val cfg = candidate.trusttunnel ?: TrustTunnelVPNConfig()
                val srvCheck = VpnMeta.validateServerAddress(cfg.server)
                if (!srvCheck.valid) return "TrustTunnel ${srvCheck.error}"
                val portCheck = VpnMeta.validatePort(cfg.port)
                if (!portCheck.valid) return "TrustTunnel ${portCheck.error}"
                null
            }
        }
    }

    fun triggerPreview(reveal: Boolean) {
        scope.launch {
            previewLoading = true
            previewRevealSecrets = reveal
            val payload = prepareFormForSubmission()
            val res = stateHolder.previewVpnYaml(payload, reveal)
            previewLoading = false
            res.fold(
                onSuccess = { previewResult = it },
                onFailure = { err ->
                    stateHolder.showToast(err.message ?: "生成 YAML 预览失败", isError = true)
                },
            )
        }
    }

    fun mergePushedIntoDraft(includeDns: Boolean) {
        val pushedRoutes = effectiveRuntime?.pushedRoutes.orEmpty()
            .ifEmpty { effectiveCachedPush?.routes.orEmpty() }
        val pushedDns = effectiveRuntime?.pushedDns.orEmpty()
            .ifEmpty { effectiveCachedPush?.dns.orEmpty() }
        val currentRoutes = VpnMeta.effectiveStaticRoutes(form.routing).toMutableList()
        var addedRoutes = 0
        for (rawCidr in pushedRoutes) {
            val clean = rawCidr.trim()
            if (clean.isEmpty()) continue
            val exists = currentRoutes.any { it.cidr.trim().equals(clean, ignoreCase = true) }
            if (!exists) {
                currentRoutes.add(
                    VPNStaticRoute(
                        cidr = clean,
                        action = VpnRouteAction.Vpn.id,
                        enabled = true,
                        note = "来自服务端推送",
                    ),
                )
                addedRoutes++
            }
        }
        val nextDns = if (includeDns && pushedDns.isNotEmpty()) {
            (form.routing.intranetDns + pushedDns).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        } else {
            form.routing.intranetDns
        }
        val nextRouting = VpnMeta.syncRoutingStaticRoutes(
            routing = form.routing.copy(intranetDns = nextDns),
            routes = currentRoutes,
        )
        form = form.copy(routing = nextRouting)
        previewResult = null
        if (!isEditing || form.id.isBlank()) {
            stateHolder.showToast(
                if (addedRoutes > 0) "已将 $addedRoutes 条推送路由写入当前草稿" else "推送路由均已在静态路由表中",
            )
        }
    }

    MihomoSkinBackdrop(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // 顶部栏（含固定 3 分段页签，共享 barBg 表面）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.barBg)
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MihomoIconButton(
                        icon = MihomoIcons.ChevronLeft,
                        contentDescription = "返回",
                        onClick = onDismiss,
                        size = 34.dp,
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = if (isEditing) "编辑 VPN 隧道" else "新建 ${meta.title}",
                                color = colors.textPrimary,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            MihomoBadge(
                                text = meta.shortLabel,
                                tone = meta.tone,
                            )
                        }
                        Text(
                            text = meta.categoryLabel,
                            color = colors.textMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                        )
                    }

                    MihomoButton(
                        text = "保存",
                        onClick = {
                            val prepared = prepareFormForSubmission()
                            val err = validateFormBeforeSave(prepared)
                            if (err != null) {
                                validationError = err
                                return@MihomoButton
                            }
                            validationError = null
                            form = prepared
                            scope.launch {
                                saving = true
                                val result = stateHolder.saveVpn(prepared)
                                saving = false
                                if (result.isSuccess) {
                                    onSaved()
                                } else {
                                    validationError = result.exceptionOrNull()?.message ?: "保存 VPN 隧道失败"
                                }
                            }
                        },
                        variant = MihomoButtonVariant.Primary,
                        loading = saving,
                        compact = true,
                    )
                }

                // 固定 3 分段页签：连接配置 / 路由与 DNS / 探活与预览
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                ) {
                    MihomoSegmentedControl(
                        options = listOf(
                            SegmentOption(VpnEditorTab.Connection, VpnEditorTab.Connection.label),
                            SegmentOption(VpnEditorTab.Routing, VpnEditorTab.Routing.label),
                            SegmentOption(VpnEditorTab.Diagnostics, VpnEditorTab.Diagnostics.label),
                        ),
                        selectedValue = activeTab,
                        onSelect = { activeTab = it },
                        equalWidth = true,
                        compact = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                MihomoHairlineDivider()
            }

            // 页签正文滚动区
            val currentScroll = when (activeTab) {
                VpnEditorTab.Connection -> connectionScroll
                VpnEditorTab.Routing -> routingScroll
                VpnEditorTab.Diagnostics -> diagnosticsScroll
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(currentScroll)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!validationError.isNullOrBlank()) {
                    MihomoInlineBanner(
                        text = validationError.orEmpty(),
                        tone = SemanticTone.Rose,
                        icon = MihomoIcons.AlertCircle,
                        maxLines = 4,
                    )
                }

                when (activeTab) {
                    VpnEditorTab.Connection -> {
                        if (importNotes.isNotEmpty()) {
                            MihomoInlineBanner(
                                text = importNotes.joinToString("；"),
                                tone = SemanticTone.Emerald,
                                icon = MihomoIcons.Check,
                                maxLines = 4,
                            )
                        }

                        if (importWarnings.isNotEmpty()) {
                            MihomoInlineBanner(
                                text = importWarnings.joinToString("；"),
                                tone = SemanticTone.Amber,
                                icon = MihomoIcons.AlertCircle,
                                maxLines = 4,
                            )
                        }

                        // 1. 协议切换（新建模式）与快捷导入工具条
                        MihomoSurfaceCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(12.dp),
                        ) {
                            if (!isEditing) {
                                Text(
                                    text = "协议类型",
                                    color = colors.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    VpnMeta.protocolOrder.forEach { protoId ->
                                        val itemMeta = VpnMeta.getProtocolMeta(protoId)
                                        val active = protoId == protocol
                                        val toneColors = itemMeta.tone.resolveColors()
                                        val chipShape = RoundedCornerShape(8.dp)
                                        Row(
                                            modifier = Modifier
                                                .clip(chipShape)
                                                .background(if (active) toneColors.background else colors.insetBg, chipShape)
                                                .border(
                                                    1.dp,
                                                    if (active) toneColors.border else colors.border,
                                                    chipShape,
                                                )
                                                .clickable(role = Role.Tab) { switchProtocol(protoId) }
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(
                                                imageVector = itemMeta.icon,
                                                contentDescription = null,
                                                tint = if (active) toneColors.foreground else colors.textMuted,
                                                modifier = Modifier.size(13.dp),
                                            )
                                            Text(
                                                text = itemMeta.title,
                                                color = if (active) toneColors.foreground else colors.textSecondary,
                                                fontSize = 12.sp,
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                            }

                            Text(
                                text = meta.description,
                                color = colors.textMuted,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (meta.primaryImportKind == VpnImportKind.WireGuard ||
                                    meta.primaryImportKind == VpnImportKind.OpenVpn
                                ) {
                                    val importBtnLabel = if (meta.primaryImportKind == VpnImportKind.WireGuard) {
                                        "导入 .conf"
                                    } else {
                                        "导入 .ovpn"
                                    }
                                    MihomoButton(
                                        text = importBtnLabel,
                                        onClick = { openConfigFileLauncher.launch(arrayOf("*/*")) },
                                        variant = MihomoButtonVariant.Secondary,
                                        leadingIcon = MihomoIcons.FileUp,
                                        loading = importingBusy,
                                        compact = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                MihomoButton(
                                    text = if (showYamlImportBox) "收起 YAML 粘贴" else "粘贴 YAML 回填",
                                    onClick = { showYamlImportBox = !showYamlImportBox },
                                    variant = MihomoButtonVariant.Secondary,
                                    leadingIcon = MihomoIcons.ClipboardPaste,
                                    compact = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }

                            AnimatedVisibility(visible = showYamlImportBox) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    MihomoTextField(
                                        value = yamlImportText,
                                        onValueChange = { yamlImportText = it },
                                        label = "Mihomo VPN YAML 片段",
                                        placeholder = "粘贴单个 proxies 条目或 YAML 片段...",
                                        supportingText = meta.fieldHints.importHint,
                                        singleLine = false,
                                        minLines = 3,
                                        maxLines = 7,
                                        monospace = true,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        MihomoButton(
                                            text = "粘贴剪贴板",
                                            onClick = {
                                                val clip = readClipboardText(context)
                                                if (!clip.isNullOrBlank()) {
                                                    yamlImportText = clip
                                                } else {
                                                    stateHolder.showToast("剪贴板暂无文本内容", isError = true)
                                                }
                                            },
                                            variant = MihomoButtonVariant.Secondary,
                                            compact = true,
                                            modifier = Modifier.weight(1f),
                                        )
                                        MihomoButton(
                                            text = "解析并回填",
                                            onClick = {
                                                val content = yamlImportText.trim()
                                                if (content.isEmpty()) {
                                                    stateHolder.showToast("请先粘贴 YAML 内容", isError = true)
                                                    return@MihomoButton
                                                }
                                                scope.launch {
                                                    importingBusy = true
                                                    val res = stateHolder.importVpnYaml(content)
                                                    importingBusy = false
                                                    res.fold(
                                                        onSuccess = { parsed ->
                                                            form = normalizeImportedInput(parsed.input, form.id)
                                                            importNotes = parsed.notes
                                                            importWarnings = parsed.warnings
                                                            showYamlImportBox = false
                                                            yamlImportText = ""
                                                            validationError = null
                                                            previewResult = null
                                                            stateHolder.showToast("已解析 YAML 并回填表单")
                                                        },
                                                        onFailure = { err ->
                                                            stateHolder.showToast(err.message ?: "解析 YAML 失败", isError = true)
                                                        },
                                                    )
                                                }
                                            },
                                            variant = MihomoButtonVariant.Primary,
                                            loading = importingBusy,
                                            compact = true,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }

                        // 2. 基础信息卡
                        MihomoSurfaceCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(12.dp),
                        ) {
                            MihomoSectionHeader(
                                title = "基础信息",
                                trailing = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = if (form.enabled) "已启用" else "已停用",
                                            color = if (form.enabled) colors.emerald else colors.textMuted,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        MihomoSwitch(
                                            checked = form.enabled,
                                            onCheckedChange = { form = form.copy(enabled = it) },
                                        )
                                    }
                                },
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            MihomoTextField(
                                value = form.name,
                                onValueChange = { form = form.copy(name = it) },
                                label = "隧道名称",
                                placeholder = meta.defaultName,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            MihomoTextField(
                                value = form.note,
                                onValueChange = { form = form.copy(note = it) },
                                label = "备注（可选）",
                                placeholder = "例如 公司内网 / 家庭 NAS / 校园网关",
                            )
                        }

                        // 3. 协议专属配置与凭据卡
                        MihomoSurfaceCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(12.dp),
                        ) {
                            MihomoSectionHeader(
                                title = "${meta.title} 连接与认证",
                                subtitle = meta.fieldHints.endpoint,
                            )
                            Spacer(modifier = Modifier.height(10.dp))

                            when (protocol) {
                                VpnProtocolId.Tailscale -> TailscaleProtocolFields(
                                    cfg = form.tailscale ?: TailscaleVPNConfig(),
                                    secrets = form.secrets,
                                    mask = secretMask,
                                    meta = meta,
                                    advancedExpanded = advancedExpanded,
                                    onToggleAdvanced = { advancedExpanded = !advancedExpanded },
                                    onUpdateCfg = { form = form.copy(tailscale = it) },
                                    onUpdateSecrets = { form = form.copy(secrets = it) },
                                )
                                VpnProtocolId.EasyTier -> EasyTierProtocolFields(
                                    cfg = form.easytier ?: EasyTierVPNConfig(),
                                    secrets = form.secrets,
                                    mask = secretMask,
                                    meta = meta,
                                    advancedExpanded = advancedExpanded,
                                    onToggleAdvanced = { advancedExpanded = !advancedExpanded },
                                    onUpdateCfg = { form = form.copy(easytier = it) },
                                    onUpdateSecrets = { form = form.copy(secrets = it) },
                                )
                                VpnProtocolId.ZeroTier -> ZeroTierProtocolFields(
                                    cfg = form.zerotier ?: ZeroTierVPNConfig(),
                                    secrets = form.secrets,
                                    mask = secretMask,
                                    meta = meta,
                                    advancedExpanded = advancedExpanded,
                                    onToggleAdvanced = { advancedExpanded = !advancedExpanded },
                                    onUpdateCfg = { form = form.copy(zerotier = it) },
                                    onUpdateSecrets = { form = form.copy(secrets = it) },
                                )
                                VpnProtocolId.WireGuard -> WireGuardProtocolFields(
                                    cfg = form.wireguard ?: WireGuardVPNConfig(),
                                    secrets = form.secrets,
                                    mask = secretMask,
                                    meta = meta,
                                    advancedExpanded = advancedExpanded,
                                    awgExpanded = awgExpanded,
                                    onToggleAdvanced = { advancedExpanded = !advancedExpanded },
                                    onToggleAwg = { awgExpanded = !awgExpanded },
                                    onUpdateCfg = { form = form.copy(wireguard = it) },
                                    onUpdateSecrets = { form = form.copy(secrets = it) },
                                )
                                VpnProtocolId.OpenVpn -> OpenVpnProtocolFields(
                                    cfg = form.openvpn ?: OpenVPNConfig(),
                                    secrets = form.secrets,
                                    mask = secretMask,
                                    meta = meta,
                                    advancedExpanded = advancedExpanded,
                                    onToggleAdvanced = { advancedExpanded = !advancedExpanded },
                                    onUpdateCfg = { form = form.copy(openvpn = it) },
                                    onUpdateSecrets = { form = form.copy(secrets = it) },
                                )
                                VpnProtocolId.Ssh -> SshProtocolFields(
                                    cfg = form.ssh ?: SSHVPNConfig(),
                                    secrets = form.secrets,
                                    mask = secretMask,
                                    meta = meta,
                                    advancedExpanded = advancedExpanded,
                                    onToggleAdvanced = { advancedExpanded = !advancedExpanded },
                                    onUpdateCfg = { form = form.copy(ssh = it) },
                                    onUpdateSecrets = { form = form.copy(secrets = it) },
                                )
                                VpnProtocolId.Masque -> MasqueProtocolFields(
                                    cfg = form.masque ?: MasqueVPNConfig(),
                                    secrets = form.secrets,
                                    mask = secretMask,
                                    meta = meta,
                                    advancedExpanded = advancedExpanded,
                                    onToggleAdvanced = { advancedExpanded = !advancedExpanded },
                                    onUpdateCfg = { form = form.copy(masque = it) },
                                    onUpdateSecrets = { form = form.copy(secrets = it) },
                                )
                                VpnProtocolId.TrustTunnel -> TrustTunnelProtocolFields(
                                    cfg = form.trusttunnel ?: TrustTunnelVPNConfig(),
                                    secrets = form.secrets,
                                    mask = secretMask,
                                    meta = meta,
                                    advancedExpanded = advancedExpanded,
                                    onToggleAdvanced = { advancedExpanded = !advancedExpanded },
                                    onUpdateCfg = { form = form.copy(trusttunnel = it) },
                                    onUpdateSecrets = { form = form.copy(secrets = it) },
                                )
                            }
                        }
                    }

                    VpnEditorTab.Routing -> {
                        VpnRoutingTab(
                            protocol = protocol,
                            meta = meta,
                            profileId = form.id,
                            isEditing = isEditing,
                            routing = form.routing,
                            cachedPush = effectiveCachedPush,
                            runtime = effectiveRuntime,
                            syncingPush = syncingPush,
                            dialerProxySuggestions = dialerProxySuggestions,
                            onUpdateRouting = { nextRouting ->
                                form = form.copy(routing = nextRouting)
                                previewResult = null
                            },
                            onSyncPushedRoutes = {
                                if (isEditing && form.id.isNotBlank()) {
                                    stateHolder.syncVpnPushedRoutes(form.id) { res ->
                                        res.onSuccess { synced ->
                                            liveCachedPush = synced.detail.profile.cachedPush ?: synced.pushed
                                            liveRuntime = synced.detail.runtime
                                            previewResult = null
                                        }
                                    }
                                } else {
                                    stateHolder.showToast("请先保存该 VPN 隧道后再拉取服务端推送路由", isError = true)
                                }
                            },
                            onPromotePushedRoutes = { includeDns ->
                                mergePushedIntoDraft(includeDns)
                                if (isEditing && form.id.isNotBlank()) {
                                    stateHolder.promoteVpnPushedRoutes(form.id, includeDns) { res ->
                                        res.onSuccess { promoted ->
                                            liveCachedPush = promoted.detail.profile.cachedPush
                                            liveRuntime = promoted.detail.runtime
                                        }
                                    }
                                }
                            },
                            onShowToast = { msg, isErr -> stateHolder.showToast(msg, isError = isErr) },
                        )
                    }

                    VpnEditorTab.Diagnostics -> {
                        // 连通性探活配置卡
                        MihomoSurfaceCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(12.dp),
                        ) {
                            MihomoSectionHeader(
                                title = "连通性探活配置",
                                subtitle = meta.fieldHints.probe,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            MihomoSegmentedControl(
                                options = listOf(
                                    SegmentOption("auto", "自动识别"),
                                    SegmentOption("tcp", "TCP 端口"),
                                    SegmentOption("http", "HTTP 请求"),
                                ),
                                selectedValue = form.probe.mode.lowercase().ifBlank { "auto" },
                                onSelect = { mode ->
                                    form = form.copy(probe = form.probe.copy(mode = mode))
                                },
                                equalWidth = true,
                                compact = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            val probeModeEnum = when (form.probe.mode.lowercase()) {
                                "tcp" -> VpnProbeMode.Tcp
                                "http" -> VpnProbeMode.Http
                                else -> VpnProbeMode.Auto
                            }
                            val probeCheck = VpnMeta.validateProbeTarget(form.probe.target, probeModeEnum)
                            MihomoTextField(
                                value = form.probe.target,
                                onValueChange = { form = form.copy(probe = form.probe.copy(target = it)) },
                                label = "探活目标（可选）",
                                placeholder = meta.suggestedProbePlaceholder,
                                isError = !probeCheck.valid,
                                supportingText = probeCheck.error,
                                monospace = true,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            MihomoTextField(
                                value = if (form.probe.timeoutMs > 0) form.probe.timeoutMs.toString() else "",
                                onValueChange = { raw ->
                                    val v = raw.filter { it.isDigit() }.toIntOrNull() ?: 0
                                    form = form.copy(probe = form.probe.copy(timeoutMs = v))
                                },
                                label = "探活超时（毫秒）",
                                placeholder = "6000",
                                monospace = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                        }

                        // YAML 校验预览与状态目录重置卡
                        MihomoSurfaceCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(12.dp),
                        ) {
                            MihomoSectionHeader(
                                title = "Mihomo YAML 校验与预览",
                                subtitle = "调用内嵌 Mihomo 真实解析器校验出站、前置路由、Fake-IP 过滤与多隧道冲突",
                            )
                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                MihomoButton(
                                    text = "生成校验预览",
                                    onClick = { triggerPreview(previewRevealSecrets) },
                                    variant = MihomoButtonVariant.Primary,
                                    leadingIcon = MihomoIcons.Terminal,
                                    loading = previewLoading,
                                    compact = true,
                                    modifier = Modifier.weight(1f),
                                )
                                if (previewResult != null) {
                                    MihomoButton(
                                        text = if (previewRevealSecrets) "遮蔽凭据" else "显示凭据",
                                        onClick = { triggerPreview(!previewRevealSecrets) },
                                        variant = MihomoButtonVariant.Secondary,
                                        leadingIcon = if (previewRevealSecrets) MihomoIcons.EyeOff else MihomoIcons.Eye,
                                        compact = true,
                                    )
                                }
                            }

                            val preview = previewResult
                            if (preview != null) {
                                Spacer(modifier = Modifier.height(10.dp))
                                if (preview.valid) {
                                    MihomoInlineBanner(
                                        text = "内核解析校验通过（前置路由 ${preview.rules.size} 条，Fake-IP 绕过 ${preview.fakeIpFilter.size} 条）",
                                        tone = SemanticTone.Emerald,
                                        icon = MihomoIcons.Check,
                                    )
                                } else {
                                    MihomoInlineBanner(
                                        text = preview.validationError.ifBlank { "配置校验未通过，请核查必填项" },
                                        tone = SemanticTone.Rose,
                                        icon = MihomoIcons.AlertCircle,
                                        maxLines = 4,
                                    )
                                }

                                if (preview.conflicts.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    MihomoInlineBanner(
                                        text = "多隧道路由冲突提醒：${preview.conflicts.joinToString("；")}",
                                        tone = SemanticTone.Amber,
                                        icon = MihomoIcons.AlertCircle,
                                        maxLines = 5,
                                    )
                                }

                                if (preview.warnings.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    MihomoInlineBanner(
                                        text = preview.warnings.joinToString("；"),
                                        tone = SemanticTone.Amber,
                                        icon = MihomoIcons.Info,
                                        maxLines = 4,
                                    )
                                }

                                if (preview.proxyYaml.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(colors.insetBg)
                                            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                                            .padding(10.dp),
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = "出站 YAML（${if (preview.secretsRevealed) "含明文凭据" else "凭据已遮蔽"}）",
                                                    color = colors.textMuted,
                                                    fontSize = 11.sp,
                                                )
                                                MihomoButton(
                                                    text = "复制",
                                                    onClick = {
                                                        copyTextToClipboard(context, "Mihomo VPN YAML", preview.proxyYaml)
                                                        stateHolder.showToast("已复制 VPN YAML 配置")
                                                    },
                                                    variant = MihomoButtonVariant.Ghost,
                                                    leadingIcon = MihomoIcons.Copy,
                                                    compact = true,
                                                )
                                            }
                                            Text(
                                                text = preview.proxyYaml.trimEnd(),
                                                color = colors.textPrimary,
                                                style = MihomoTextStyles.monoCode,
                                            )
                                            if (preview.rules.isNotEmpty()) {
                                                MihomoHairlineDivider()
                                                Text(
                                                    text = "前置分流规则（${preview.rules.size} 条）：\n" +
                                                        preview.rules.joinToString("\n"),
                                                    color = colors.textSecondary,
                                                    style = MihomoTextStyles.monoCode,
                                                )
                                            }
                                            if (preview.fakeIpFilter.isNotEmpty()) {
                                                MihomoHairlineDivider()
                                                Text(
                                                    text = "Fake-IP 绕过列表（${preview.fakeIpFilter.size} 条）：\n" +
                                                        preview.fakeIpFilter.joinToString("\n"),
                                                    color = colors.textSecondary,
                                                    style = MihomoTextStyles.monoCode,
                                                )
                                            }
                                            if (preview.dnsNameservers.isNotEmpty()) {
                                                MihomoHairlineDivider()
                                                Text(
                                                    text = "内网 DNS 策略：\n" + preview.dnsNameservers.entries.joinToString("\n") {
                                                        "${it.key}: ${it.value}"
                                                    },
                                                    color = colors.textSecondary,
                                                    style = MihomoTextStyles.monoCode,
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // 状态目录重置（Tailscale / EasyTier / ZeroTier 编辑模式）
                            if (isEditing && meta.supportsStateReset && form.id.isNotBlank()) {
                                Spacer(modifier = Modifier.height(12.dp))
                                MihomoHairlineDivider()
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "重置本地运行状态目录",
                                            color = colors.textPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = "清空本地节点身份与登录缓存，下次连接将重新触发授权握手",
                                            color = colors.textMuted,
                                            fontSize = 11.sp,
                                            lineHeight = 15.sp,
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    MihomoButton(
                                        text = "重置状态",
                                        onClick = { showResetConfirm = true },
                                        variant = MihomoButtonVariant.Danger,
                                        leadingIcon = MihomoIcons.RotateCcw,
                                        compact = true,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            containerColor = colors.modalSurface,
            title = {
                Text(
                    text = "确认重置状态目录？",
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            text = {
                Text(
                    text = "此操作将清空「${form.name}」的本地组网身份与会话状态文件，不会删除当前隧道配置。重置后可能需要重新完成浏览器授权或节点批准。",
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetConfirm = false
                        stateHolder.resetVpnState(form.id)
                    },
                ) {
                    Text("确认重置", color = colors.rose, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text("取消", color = colors.textSecondary)
                }
            },
        )
    }
}

// =============================================================================
// 8 协议专属表单区段（高级参数委托至 VpnProtocolAdvancedFields.kt）
// =============================================================================

@Composable
private fun TailscaleProtocolFields(
    cfg: TailscaleVPNConfig,
    secrets: VPNSecretsInput,
    mask: VPNSecretMask,
    meta: VpnProtocolMeta,
    advancedExpanded: Boolean,
    onToggleAdvanced: () -> Unit,
    onUpdateCfg: (TailscaleVPNConfig) -> Unit,
    onUpdateSecrets: (VPNSecretsInput) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MihomoTextField(
            value = cfg.hostname,
            onValueChange = { onUpdateCfg(cfg.copy(hostname = it)) },
            label = "设备主机名（可选）",
            placeholder = "如 mihomo-phone",
        )
        VpnSecretField(
            label = "AuthKey（可选，留空可浏览器授权）",
            value = secrets.tailscaleAuthKey,
            onValueChange = { onUpdateSecrets(secrets.copy(tailscaleAuthKey = it)) },
            hasSaved = mask.hasTailscaleAuthKey,
            cleared = secrets.clearTailscaleAuthKey,
            onToggleClear = { cleared ->
                onUpdateSecrets(
                    secrets.copy(
                        clearTailscaleAuthKey = cleared,
                        tailscaleAuthKey = if (cleared) "" else secrets.tailscaleAuthKey,
                    ),
                )
            },
            placeholder = "tskey-auth-...",
            supportingText = meta.fieldHints.auth,
        )
        MihomoTextField(
            value = cfg.controlUrl,
            onValueChange = { onUpdateCfg(cfg.copy(controlUrl = it)) },
            label = "Headscale 控制服务器 URL（可选）",
            placeholder = "官方 Tailscale 请留空；自建填写 https://headscale.example.com",
            monospace = true,
        )
        AdvancedSectionToggle(
            expanded = advancedExpanded,
            hint = meta.fieldHints.advanced,
            onToggle = onToggleAdvanced,
        )
        AnimatedVisibility(visible = advancedExpanded) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CompactSwitchRow(
                    title = "接收子网路由（accept-routes）",
                    subtitle = "接收 Tailnet 内其他 Subnet Router 广播的内网段",
                    checked = cfg.acceptRoutes ?: true,
                    onCheckedChange = { onUpdateCfg(cfg.copy(acceptRoutes = it)) },
                )
                MihomoTextField(
                    value = cfg.exitNode,
                    onValueChange = { onUpdateCfg(cfg.copy(exitNode = it)) },
                    label = "出口节点（exit-node，可选）",
                    placeholder = "填写出口节点 IP 或主机名",
                    monospace = true,
                )
                CompactSwitchRow(
                    title = "出口节点允许局域网直连",
                    checked = cfg.exitNodeAllowLanAccess ?: false,
                    onCheckedChange = { onUpdateCfg(cfg.copy(exitNodeAllowLanAccess = it)) },
                )
                CompactSwitchRow(
                    title = "临时节点模式（ephemeral）",
                    subtitle = "离线后自动从 Tailscale 控制台清理设备记录",
                    checked = cfg.ephemeral,
                    onCheckedChange = { onUpdateCfg(cfg.copy(ephemeral = it)) },
                )
                CompactSwitchRow(
                    title = "启用 UDP 转发",
                    checked = cfg.udp,
                    onCheckedChange = { onUpdateCfg(cfg.copy(udp = it)) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EasyTierProtocolFields(
    cfg: EasyTierVPNConfig,
    secrets: VPNSecretsInput,
    mask: VPNSecretMask,
    meta: VpnProtocolMeta,
    advancedExpanded: Boolean,
    onToggleAdvanced: () -> Unit,
    onUpdateCfg: (EasyTierVPNConfig) -> Unit,
    onUpdateSecrets: (VPNSecretsInput) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MihomoTextField(
            value = cfg.networkName,
            onValueChange = { onUpdateCfg(cfg.copy(networkName = it)) },
            label = "网络名称（network-name，必填）",
            placeholder = "与对端保持一致的组网名称",
        )
        VpnSecretField(
            label = "网络密钥（network-secret）",
            value = secrets.easytierNetworkSecret,
            onValueChange = { onUpdateSecrets(secrets.copy(easytierNetworkSecret = it)) },
            hasSaved = mask.hasEasytierNetworkSecret,
            cleared = secrets.clearEasytierNetworkSecret,
            onToggleClear = { cleared ->
                onUpdateSecrets(
                    secrets.copy(
                        clearEasytierNetworkSecret = cleared,
                        easytierNetworkSecret = if (cleared) "" else secrets.easytierNetworkSecret,
                    ),
                )
            },
            placeholder = "同网络所有节点一致的共享密钥",
            supportingText = meta.fieldHints.auth,
        )
        MihomoTextField(
            value = cfg.peers.joinToString("\n"),
            onValueChange = { raw ->
                onUpdateCfg(cfg.copy(peers = splitMultiLineOrComma(raw)))
            },
            label = "引导中继节点（peers，每行一个）",
            placeholder = "tcp://public.easytier.top:11010",
            singleLine = false,
            minLines = 2,
            maxLines = 5,
            monospace = true,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            VpnMeta.easyTierPublicPeers.forEach { peer ->
                val exists = peer in cfg.peers
                PresetChip(
                    text = if (exists) "$peer 已填入" else "+ $peer",
                    active = exists,
                    onClick = {
                        if (!exists) {
                            onUpdateCfg(cfg.copy(peers = cfg.peers + peer))
                        }
                    },
                )
            }
        }
        CompactSwitchRow(
            title = "自动 DHCP 分配虚拟 IP",
            subtitle = "关闭后可手动指定固定虚拟 IPv4 地址",
            checked = cfg.dhcp,
            onCheckedChange = { onUpdateCfg(cfg.copy(dhcp = it)) },
        )
        if (!cfg.dhcp) {
            MihomoTextField(
                value = cfg.ipv4,
                onValueChange = { onUpdateCfg(cfg.copy(ipv4 = it)) },
                label = "静态虚拟 IPv4（如 10.144.0.2）",
                placeholder = "10.144.0.2",
                monospace = true,
            )
        }
        MihomoTextField(
            value = cfg.hostname,
            onValueChange = { onUpdateCfg(cfg.copy(hostname = it)) },
            label = "设备主机名（可选）",
            placeholder = "如 phone-client",
        )
        AdvancedSectionToggle(
            expanded = advancedExpanded,
            hint = meta.fieldHints.advanced,
            onToggle = onToggleAdvanced,
        )
        AnimatedVisibility(visible = advancedExpanded) {
            EasyTierAdvancedFields(
                cfg = cfg,
                secrets = secrets,
                mask = mask,
                onUpdateCfg = onUpdateCfg,
                onUpdateSecrets = onUpdateSecrets,
            )
        }
    }
}

@Composable
private fun ZeroTierProtocolFields(
    cfg: ZeroTierVPNConfig,
    secrets: VPNSecretsInput,
    mask: VPNSecretMask,
    meta: VpnProtocolMeta,
    advancedExpanded: Boolean,
    onToggleAdvanced: () -> Unit,
    onUpdateCfg: (ZeroTierVPNConfig) -> Unit,
    onUpdateSecrets: (VPNSecretsInput) -> Unit,
) {
    val netCheck = if (cfg.network.isNotBlank()) VpnMeta.validateZeroTierNetworkId(cfg.network) else null
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MihomoTextField(
            value = cfg.network,
            onValueChange = { onUpdateCfg(cfg.copy(network = it.trim())) },
            label = "16 位网络 ID（network，必填）",
            placeholder = "8056c2e21c000001",
            isError = netCheck != null && !netCheck.valid,
            supportingText = netCheck?.error ?: meta.fieldHints.auth,
            monospace = true,
        )
        MihomoTextField(
            value = cfg.planet,
            onValueChange = { onUpdateCfg(cfg.copy(planet = it)) },
            label = "自建 Planet（Base64 或路径，可选）",
            placeholder = "留空使用官方 ZeroTier Planet",
            singleLine = false,
            minLines = 2,
            maxLines = 4,
            monospace = true,
        )
        AdvancedSectionToggle(
            expanded = advancedExpanded,
            hint = meta.fieldHints.advanced,
            onToggle = onToggleAdvanced,
        )
        AnimatedVisibility(visible = advancedExpanded) {
            ZeroTierAdvancedFields(
                cfg = cfg,
                secrets = secrets,
                mask = mask,
                onUpdateCfg = onUpdateCfg,
                onUpdateSecrets = onUpdateSecrets,
            )
        }
    }
}

@Composable
private fun WireGuardProtocolFields(
    cfg: WireGuardVPNConfig,
    secrets: VPNSecretsInput,
    mask: VPNSecretMask,
    meta: VpnProtocolMeta,
    advancedExpanded: Boolean,
    awgExpanded: Boolean,
    onToggleAdvanced: () -> Unit,
    onToggleAwg: () -> Unit,
    onUpdateCfg: (WireGuardVPNConfig) -> Unit,
    onUpdateSecrets: (VPNSecretsInput) -> Unit,
) {
    val multiPeerActive = cfg.peers.isNotEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (multiPeerActive) {
            MihomoInlineBanner(
                text = "当前已配置 ${cfg.peers.size} 个多对端 Peers（位于高级参数区），下方单对端端点与公钥可留空。",
                tone = SemanticTone.Accent,
                icon = MihomoIcons.Info,
                maxLines = 2,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = cfg.server,
                onValueChange = { onUpdateCfg(cfg.copy(server = it.trim())) },
                label = if (multiPeerActive) "默认服务端地址（可选）" else "服务端地址（必填）",
                placeholder = "vpn.example.com",
                monospace = true,
                modifier = Modifier.weight(2f),
            )
            MihomoTextField(
                value = if (cfg.port > 0) cfg.port.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(port = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "端口",
                placeholder = "51820",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = cfg.ip,
                onValueChange = { onUpdateCfg(cfg.copy(ip = it.trim())) },
                label = "本机内网 IPv4",
                placeholder = "10.0.0.2",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = cfg.ipv6,
                onValueChange = { onUpdateCfg(cfg.copy(ipv6 = it.trim())) },
                label = "本机 IPv6（可选）",
                placeholder = "fd00::2",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
        }
        VpnSecretField(
            label = "本机私钥（private-key，必填）",
            value = secrets.wireguardPrivateKey,
            onValueChange = { onUpdateSecrets(secrets.copy(wireguardPrivateKey = it.trim())) },
            hasSaved = mask.hasWireguardPrivateKey,
            cleared = false,
            onToggleClear = null,
            placeholder = "Base64 编码的 44 位私钥",
            supportingText = meta.fieldHints.auth,
        )
        MihomoTextField(
            value = cfg.publicKey,
            onValueChange = { onUpdateCfg(cfg.copy(publicKey = it.trim())) },
            label = if (multiPeerActive) "默认服务端公钥（可选）" else "服务端公钥（public-key，必填）",
            placeholder = "Base64 编码的对端公钥",
            monospace = true,
        )
        AdvancedSectionToggle(
            expanded = advancedExpanded,
            hint = meta.fieldHints.advanced,
            onToggle = onToggleAdvanced,
        )
        AnimatedVisibility(visible = advancedExpanded) {
            WireGuardAdvancedFields(
                cfg = cfg,
                secrets = secrets,
                mask = mask,
                awgExpanded = awgExpanded,
                onToggleAwg = onToggleAwg,
                onUpdateCfg = onUpdateCfg,
                onUpdateSecrets = onUpdateSecrets,
            )
        }
    }
}

@Composable
private fun OpenVpnProtocolFields(
    cfg: OpenVPNConfig,
    secrets: VPNSecretsInput,
    mask: VPNSecretMask,
    meta: VpnProtocolMeta,
    advancedExpanded: Boolean,
    onToggleAdvanced: () -> Unit,
    onUpdateCfg: (OpenVPNConfig) -> Unit,
    onUpdateSecrets: (VPNSecretsInput) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = cfg.server,
                onValueChange = { onUpdateCfg(cfg.copy(server = it.trim())) },
                label = "网关地址（必填）",
                placeholder = "ovpn.corp.com",
                monospace = true,
                modifier = Modifier.weight(2f),
            )
            MihomoTextField(
                value = if (cfg.port > 0) cfg.port.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(port = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "端口",
                placeholder = "1194",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        MihomoSegmentedControl(
            options = listOf(
                SegmentOption("udp", "UDP 传输"),
                SegmentOption("tcp", "TCP 传输"),
            ),
            selectedValue = if (cfg.proto.lowercase().startsWith("tcp")) "tcp" else "udp",
            onSelect = { onUpdateCfg(cfg.copy(proto = it)) },
            equalWidth = true,
            compact = true,
            modifier = Modifier.fillMaxWidth(),
        )
        MihomoTextField(
            value = cfg.ca,
            onValueChange = { onUpdateCfg(cfg.copy(ca = it)) },
            label = "CA 证书（PEM，必填）",
            placeholder = "-----BEGIN CERTIFICATE-----\n...",
            singleLine = false,
            minLines = 3,
            maxLines = 6,
            monospace = true,
        )
        MihomoTextField(
            value = cfg.username,
            onValueChange = { onUpdateCfg(cfg.copy(username = it)) },
            label = "用户名（可选）",
            placeholder = "账号认证时填写",
        )
        VpnSecretField(
            label = "账号密码（可选）",
            value = secrets.openvpnPassword,
            onValueChange = { onUpdateSecrets(secrets.copy(openvpnPassword = it)) },
            hasSaved = mask.hasOpenvpnPassword,
            cleared = secrets.clearOpenvpnPassword,
            onToggleClear = { cleared ->
                onUpdateSecrets(
                    secrets.copy(
                        clearOpenvpnPassword = cleared,
                        openvpnPassword = if (cleared) "" else secrets.openvpnPassword,
                    ),
                )
            },
            placeholder = "登录密码",
        )
        MihomoTextField(
            value = cfg.cert,
            onValueChange = { onUpdateCfg(cfg.copy(cert = it)) },
            label = "客户端证书（cert PEM，可选）",
            placeholder = "-----BEGIN CERTIFICATE-----\n...",
            singleLine = false,
            minLines = 2,
            maxLines = 5,
            monospace = true,
        )
        VpnSecretField(
            label = "客户端私钥（key PEM，可选）",
            value = secrets.openvpnKey,
            onValueChange = { onUpdateSecrets(secrets.copy(openvpnKey = it)) },
            hasSaved = mask.hasOpenvpnKey,
            cleared = secrets.clearOpenvpnKey,
            onToggleClear = { cleared ->
                onUpdateSecrets(
                    secrets.copy(
                        clearOpenvpnKey = cleared,
                        openvpnKey = if (cleared) "" else secrets.openvpnKey,
                    ),
                )
            },
            placeholder = "-----BEGIN PRIVATE KEY-----",
            singleLine = false,
        )
        AdvancedSectionToggle(
            expanded = advancedExpanded,
            hint = meta.fieldHints.advanced,
            onToggle = onToggleAdvanced,
        )
        AnimatedVisibility(visible = advancedExpanded) {
            OpenVpnAdvancedFields(
                cfg = cfg,
                secrets = secrets,
                mask = mask,
                onUpdateCfg = onUpdateCfg,
                onUpdateSecrets = onUpdateSecrets,
            )
        }
    }
}

@Composable
private fun SshProtocolFields(
    cfg: SSHVPNConfig,
    secrets: VPNSecretsInput,
    mask: VPNSecretMask,
    meta: VpnProtocolMeta,
    advancedExpanded: Boolean,
    onToggleAdvanced: () -> Unit,
    onUpdateCfg: (SSHVPNConfig) -> Unit,
    onUpdateSecrets: (VPNSecretsInput) -> Unit,
) {
    val authType = if (cfg.authType == "key") "key" else "password"
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = cfg.server,
                onValueChange = { onUpdateCfg(cfg.copy(server = it.trim())) },
                label = "服务器地址（必填）",
                placeholder = "bastion.example.com",
                monospace = true,
                modifier = Modifier.weight(2f),
            )
            MihomoTextField(
                value = if (cfg.port > 0) cfg.port.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(port = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "SSH 端口",
                placeholder = "22",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        MihomoTextField(
            value = cfg.username,
            onValueChange = { onUpdateCfg(cfg.copy(username = it.trim())) },
            label = "登录用户名（必填）",
            placeholder = "root",
            monospace = true,
        )
        MihomoSegmentedControl(
            options = listOf(
                SegmentOption("password", "密码认证"),
                SegmentOption("key", "PEM 私钥认证"),
            ),
            selectedValue = authType,
            onSelect = { onUpdateCfg(cfg.copy(authType = it)) },
            equalWidth = true,
            compact = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (authType == "password") {
            VpnSecretField(
                label = "SSH 登录密码",
                value = secrets.sshPassword,
                onValueChange = { onUpdateSecrets(secrets.copy(sshPassword = it)) },
                hasSaved = mask.hasSshPassword,
                cleared = secrets.clearSshPassword,
                onToggleClear = { cleared ->
                    onUpdateSecrets(
                        secrets.copy(
                            clearSshPassword = cleared,
                            sshPassword = if (cleared) "" else secrets.sshPassword,
                        ),
                    )
                },
                placeholder = "输入服务器登录密码",
                supportingText = meta.fieldHints.auth,
            )
        } else {
            VpnSecretField(
                label = "PEM 私钥内容（必填）",
                value = secrets.sshPrivateKey,
                onValueChange = { onUpdateSecrets(secrets.copy(sshPrivateKey = it)) },
                hasSaved = mask.hasSshPrivateKey,
                cleared = secrets.clearSshPrivateKey,
                onToggleClear = { cleared ->
                    onUpdateSecrets(
                        secrets.copy(
                            clearSshPrivateKey = cleared,
                            sshPrivateKey = if (cleared) "" else secrets.sshPrivateKey,
                        ),
                    )
                },
                placeholder = "-----BEGIN OPENSSH PRIVATE KEY-----",
                singleLine = false,
            )
            VpnSecretField(
                label = "私钥口令（Passphrase，可选）",
                value = secrets.sshPrivateKeyPassphrase,
                onValueChange = { onUpdateSecrets(secrets.copy(sshPrivateKeyPassphrase = it)) },
                hasSaved = mask.hasSshPassphrase,
                cleared = secrets.clearSshPassphrase,
                onToggleClear = { cleared ->
                    onUpdateSecrets(
                        secrets.copy(
                            clearSshPassphrase = cleared,
                            sshPrivateKeyPassphrase = if (cleared) "" else secrets.sshPrivateKeyPassphrase,
                        ),
                    )
                },
                placeholder = "无口令私钥请留空",
            )
        }
        AdvancedSectionToggle(
            expanded = advancedExpanded,
            hint = meta.fieldHints.advanced,
            onToggle = onToggleAdvanced,
        )
        AnimatedVisibility(visible = advancedExpanded) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MihomoTextField(
                    value = cfg.hostKey.joinToString("\n"),
                    onValueChange = { onUpdateCfg(cfg.copy(hostKey = splitMultiLineOrComma(it))) },
                    label = "服务端 HostKey 指纹（每行一个，可选）",
                    placeholder = "ssh-ed25519 AAAAC3...",
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                    monospace = true,
                )
                MihomoTextField(
                    value = cfg.hostKeyAlgorithms.joinToString(","),
                    onValueChange = { onUpdateCfg(cfg.copy(hostKeyAlgorithms = splitMultiLineOrComma(it))) },
                    label = "HostKey 算法列表（逗号分隔，可选）",
                    placeholder = "ssh-ed25519,rsa-sha2-512",
                    monospace = true,
                )
            }
        }
    }
}

@Composable
private fun MasqueProtocolFields(
    cfg: MasqueVPNConfig,
    secrets: VPNSecretsInput,
    mask: VPNSecretMask,
    meta: VpnProtocolMeta,
    advancedExpanded: Boolean,
    onToggleAdvanced: () -> Unit,
    onUpdateCfg: (MasqueVPNConfig) -> Unit,
    onUpdateSecrets: (VPNSecretsInput) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = cfg.server,
                onValueChange = { onUpdateCfg(cfg.copy(server = it.trim())) },
                label = "服务端地址（必填）",
                placeholder = "engage.cloudflareclient.com",
                monospace = true,
                modifier = Modifier.weight(2f),
            )
            MihomoTextField(
                value = if (cfg.port > 0) cfg.port.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(port = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "端口",
                placeholder = "443",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = cfg.ip,
                onValueChange = { onUpdateCfg(cfg.copy(ip = it.trim())) },
                label = "本机隧道 IPv4",
                placeholder = "172.16.0.2",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            MihomoTextField(
                value = cfg.ipv6,
                onValueChange = { onUpdateCfg(cfg.copy(ipv6 = it.trim())) },
                label = "本机隧道 IPv6（可选）",
                placeholder = "2606:4700::2",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
        }
        VpnSecretField(
            label = "客户端 ECDSA 私钥（private-key，必填）",
            value = secrets.masquePrivateKey,
            onValueChange = { onUpdateSecrets(secrets.copy(masquePrivateKey = it.trim())) },
            hasSaved = mask.hasMasquePrivateKey,
            cleared = false,
            onToggleClear = null,
            placeholder = "Base64 编码的 ECDSA 私钥",
            supportingText = meta.fieldHints.auth,
        )
        MihomoTextField(
            value = cfg.publicKey,
            onValueChange = { onUpdateCfg(cfg.copy(publicKey = it.trim())) },
            label = "服务端公钥（public-key，必填）",
            placeholder = "Base64 编码的 ECDSA 公钥",
            monospace = true,
        )
        MihomoTextField(
            value = cfg.sni,
            onValueChange = { onUpdateCfg(cfg.copy(sni = it.trim())) },
            label = "TLS SNI（可选）",
            placeholder = "consumer-masque.cloudflareclient.com",
            monospace = true,
        )
        AdvancedSectionToggle(
            expanded = advancedExpanded,
            hint = meta.fieldHints.advanced,
            onToggle = onToggleAdvanced,
        )
        AnimatedVisibility(visible = advancedExpanded) {
            MasqueAdvancedFields(
                cfg = cfg,
                onUpdateCfg = onUpdateCfg,
            )
        }
    }
}

@Composable
private fun TrustTunnelProtocolFields(
    cfg: TrustTunnelVPNConfig,
    secrets: VPNSecretsInput,
    mask: VPNSecretMask,
    meta: VpnProtocolMeta,
    advancedExpanded: Boolean,
    onToggleAdvanced: () -> Unit,
    onUpdateCfg: (TrustTunnelVPNConfig) -> Unit,
    onUpdateSecrets: (VPNSecretsInput) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MihomoTextField(
                value = cfg.server,
                onValueChange = { onUpdateCfg(cfg.copy(server = it.trim())) },
                label = "服务端地址（必填）",
                placeholder = "tt.example.com",
                monospace = true,
                modifier = Modifier.weight(2f),
            )
            MihomoTextField(
                value = if (cfg.port > 0) cfg.port.toString() else "",
                onValueChange = { onUpdateCfg(cfg.copy(port = it.filter(Char::isDigit).toIntOrNull() ?: 0)) },
                label = "端口",
                placeholder = "443",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        MihomoTextField(
            value = cfg.username,
            onValueChange = { onUpdateCfg(cfg.copy(username = it.trim())) },
            label = "认证用户名（可选）",
            placeholder = "用户名",
        )
        VpnSecretField(
            label = "认证密码（可选）",
            value = secrets.trusttunnelPassword,
            onValueChange = { onUpdateSecrets(secrets.copy(trusttunnelPassword = it)) },
            hasSaved = mask.hasTrusttunnelPassword,
            cleared = secrets.clearTrusttunnelPassword,
            onToggleClear = { cleared ->
                onUpdateSecrets(
                    secrets.copy(
                        clearTrusttunnelPassword = cleared,
                        trusttunnelPassword = if (cleared) "" else secrets.trusttunnelPassword,
                    ),
                )
            },
            placeholder = "输入认证密码",
            supportingText = meta.fieldHints.auth,
        )
        MihomoTextField(
            value = cfg.sni,
            onValueChange = { onUpdateCfg(cfg.copy(sni = it.trim())) },
            label = "TLS SNI（可选）",
            placeholder = "留空默认使用服务端域名",
            monospace = true,
        )
        CompactSwitchRow(
            title = "启用 HTTP/3 QUIC 传输",
            subtitle = "弱网环境下可降低建连延迟，默认使用 HTTP/2",
            checked = cfg.quic,
            onCheckedChange = { onUpdateCfg(cfg.copy(quic = it)) },
        )
        AdvancedSectionToggle(
            expanded = advancedExpanded,
            hint = meta.fieldHints.advanced,
            onToggle = onToggleAdvanced,
        )
        AnimatedVisibility(visible = advancedExpanded) {
            TrustTunnelAdvancedFields(
                cfg = cfg,
                secrets = secrets,
                mask = mask,
                onUpdateCfg = onUpdateCfg,
                onUpdateSecrets = onUpdateSecrets,
            )
        }
    }
}

// =============================================================================
// 包内共享复用表单辅助组件
// =============================================================================

@Composable
internal fun VpnSecretField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    hasSaved: Boolean,
    cleared: Boolean,
    onToggleClear: ((Boolean) -> Unit)?,
    placeholder: String,
    supportingText: String? = null,
    singleLine: Boolean = true,
) {
    val colors = MihomoTheme.colors
    val showingSaved = hasSaved && value.isEmpty() && !cleared

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = colors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (showingSaved) {
                    MihomoBadge(
                        text = "已加密保存",
                        tone = SemanticTone.Emerald,
                    )
                } else if (cleared) {
                    MihomoBadge(
                        text = "保存后清除",
                        tone = SemanticTone.Amber,
                    )
                }
                if (hasSaved && onToggleClear != null) {
                    Text(
                        text = if (cleared) "撤销" else "清除",
                        color = if (cleared) colors.accent else colors.rose,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(role = Role.Button) { onToggleClear(!cleared) }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
        }

        MihomoTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = when {
                cleared -> "保存后将移除已加密保存的凭据"
                showingSaved -> "留空保持原有加密凭据，输入新值可覆盖"
                else -> placeholder
            },
            supportingText = supportingText,
            singleLine = singleLine,
            minLines = if (singleLine) 1 else 3,
            maxLines = if (singleLine) 1 else 6,
            isSecret = singleLine,
            monospace = true,
            enabled = !cleared,
        )
    }
}

@Composable
internal fun AdvancedSectionToggle(
    expanded: Boolean,
    hint: String,
    onToggle: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.insetBg, shape)
            .border(1.dp, colors.border, shape)
            .clickable(role = Role.Button, onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = MihomoIcons.SlidersHorizontal,
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(14.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (expanded) "收起高级参数" else "展开高级参数",
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!expanded && hint.isNotBlank()) {
                Text(
                    text = hint,
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = if (expanded) MihomoIcons.ChevronDown else MihomoIcons.ChevronRight,
            contentDescription = null,
            tint = colors.textMuted,
            modifier = Modifier.size(15.dp),
        )
    }
}

@Composable
internal fun CompactSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
) {
    val colors = MihomoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }
        MihomoSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun PresetChip(
    text: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (active) colors.accentBg else colors.insetBg, shape)
            .border(1.dp, if (active) colors.accentBorder else colors.border, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            color = if (active) colors.accent else colors.textSecondary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RemovableTagFlow(
    items: List<String>,
    tone: SemanticTone,
    onRemove: (String) -> Unit,
) {
    val toneColors = tone.resolveColors()
    val shape = RoundedCornerShape(6.dp)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items.forEach { item ->
            Row(
                modifier = Modifier
                    .clip(shape)
                    .background(toneColors.background, shape)
                    .border(1.dp, toneColors.border, shape)
                    .padding(start = 8.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item,
                    color = toneColors.foreground,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                Icon(
                    imageVector = MihomoIcons.Close,
                    contentDescription = "移除",
                    tint = toneColors.foreground,
                    modifier = Modifier
                        .size(13.dp)
                        .clickable(role = Role.Button) { onRemove(item) },
                )
            }
        }
    }
}

internal fun splitMultiLineOrComma(raw: String): List<String> {
    return raw.split("\n", "\r", ",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
}

internal fun readTextAndNameFromUri(context: Context, uri: Uri): Pair<String, String>? {
    val resolver = context.contentResolver
    val fileName = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull().orEmpty()

    val content = runCatching {
        resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
    }.getOrNull() ?: return null

    return fileName to content
}

internal fun readClipboardText(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = cm.primaryClip ?: return null
    if (clip.itemCount <= 0) return null
    return clip.getItemAt(0)?.coerceToText(context)?.toString()
}

internal fun copyTextToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
private fun SyncVpnFullscreenDialogSystemBars(isDark: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    SideEffect {
        val dialogWindow = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        dialogWindow.setDimAmount(0f)
        dialogWindow.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        dialogWindow.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        dialogWindow.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
        dialogWindow.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
        )
        WindowCompat.setDecorFitsSystemWindows(dialogWindow, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attrs = dialogWindow.attributes
            attrs.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            dialogWindow.attributes = attrs
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            @Suppress("DEPRECATION")
            dialogWindow.isStatusBarContrastEnforced = false
            dialogWindow.isNavigationBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            @Suppress("DEPRECATION")
            dialogWindow.statusBarColor = AndroidColor.TRANSPARENT
            @Suppress("DEPRECATION")
            dialogWindow.navigationBarColor = AndroidColor.TRANSPARENT
        }
        val controller = WindowCompat.getInsetsController(dialogWindow, view)
        controller.isAppearanceLightStatusBars = !isDark
        controller.isAppearanceLightNavigationBars = !isDark
    }
}
