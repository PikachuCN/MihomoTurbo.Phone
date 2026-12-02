package com.mihomoturbo.phone.ui.vpn

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mihomoturbo.phone.core.VPNImportResult
import com.mihomoturbo.phone.core.VPNProfileDetail
import com.mihomoturbo.phone.core.VPNProfileSummary
import com.mihomoturbo.phone.data.AppStateHolder
import com.mihomoturbo.phone.data.AppUiState
import com.mihomoturbo.phone.ui.components.MihomoBadge
import com.mihomoturbo.phone.ui.components.MihomoButton
import com.mihomoturbo.phone.ui.components.MihomoButtonVariant
import com.mihomoturbo.phone.ui.components.MihomoHairlineDivider
import com.mihomoturbo.phone.ui.components.MihomoIconButton
import com.mihomoturbo.phone.ui.components.MihomoInlineBanner
import com.mihomoturbo.phone.ui.components.MihomoSearchBar
import com.mihomoturbo.phone.ui.components.MihomoSectionHeader
import com.mihomoturbo.phone.ui.components.MihomoSurfaceCard
import com.mihomoturbo.phone.ui.components.MihomoSwitch
import com.mihomoturbo.phone.ui.components.MihomoTextField
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.components.resolveColors
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 完整 8 协议 VPN 中心主界面。
 */
@Composable
fun VpnCenterScreen(
    uiState: AppUiState,
    stateHolder: AppStateHolder,
    onOpenVpnGroup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MihomoTheme.colors
    val scope = rememberCoroutineScope()

    var searchQuery by remember { mutableStateOf("") }
    var filterProtocol by remember { mutableStateOf<VpnProtocolId?>(null) }

    var showProtocolPicker by remember { mutableStateOf(false) }
    var showYamlPasteDialog by remember { mutableStateOf(false) }
    var yamlPasteDraft by remember { mutableStateOf("") }
    var yamlImporting by remember { mutableStateOf(false) }

    var editorOpen by remember { mutableStateOf(false) }
    var editorProtocol by remember { mutableStateOf(VpnProtocolId.Tailscale) }
    var editorInitialTab by remember { mutableStateOf(VpnEditorTab.Connection) }
    var editingDetail by remember { mutableStateOf<VPNProfileDetail?>(null) }
    var initialImportResult by remember { mutableStateOf<VPNImportResult?>(null) }
    var loadingEditId by remember { mutableStateOf<String?>(null) }
    var loadingEditTab by remember { mutableStateOf<VpnEditorTab?>(null) }

    var deleteConfirmTarget by remember { mutableStateOf<VPNProfileSummary?>(null) }
    var pendingFileImportKind by remember { mutableStateOf<VpnImportKind>(VpnImportKind.WireGuard) }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { readTextAndNameFromUri(context, uri) }
            if (loaded == null) {
                stateHolder.showToast("无法读取所选 VPN 配置文件", isError = true)
                return@launch
            }
            val (fileName, content) = loaded
            val result = when (pendingFileImportKind) {
                VpnImportKind.OpenVpn -> stateHolder.importVpnOpenVpn(content, fileName)
                VpnImportKind.WireGuard -> stateHolder.importVpnWireGuard(content, fileName)
                VpnImportKind.Yaml -> stateHolder.importVpnYaml(content)
            }
            result.fold(
                onSuccess = { imported ->
                    editingDetail = null
                    initialImportResult = imported
                    editorProtocol = VpnMeta.normalizeProtocol(imported.input.protocol)
                    editorInitialTab = VpnEditorTab.Connection
                    editorOpen = true
                },
                onFailure = { err ->
                    stateHolder.showToast(err.message ?: "解析 VPN 配置文件失败", isError = true)
                },
            )
        }
    }

    val vpns = uiState.vpns
    val enabledCount = remember(vpns) { vpns.count { it.enabled } }
    val totalRuleCount = remember(vpns, uiState.status.vpnRuleCount) {
        val calc = vpns.filter { it.enabled }.sumOf { p ->
            if (p.ruleCount > 0) {
                p.ruleCount
            } else {
                val routeCount = VpnMeta.effectiveStaticRoutes(p.routing).count { it.enabled }
                routeCount + p.routing.intranetDomains.size
            }
        }
        maxOf(calc, uiState.status.vpnRuleCount)
    }

    val filteredVpns = remember(vpns, searchQuery, filterProtocol) {
        val q = searchQuery.trim().lowercase()
        vpns.filter { p ->
            val proto = VpnMeta.normalizeProtocol(p.protocol)
            if (filterProtocol != null && proto != filterProtocol) return@filter false
            if (q.isEmpty()) return@filter true
            val meta = VpnMeta.getProtocolMeta(proto)
            p.name.lowercase().contains(q) ||
                meta.title.lowercase().contains(q) ||
                meta.shortLabel.lowercase().contains(q) ||
                p.endpointSummary.lowercase().contains(q) ||
                p.note.lowercase().contains(q) ||
                p.routing.intranetCidrs.any { it.lowercase().contains(q) } ||
                p.routing.staticRoutes.any { it.cidr.lowercase().contains(q) || it.note.lowercase().contains(q) } ||
                p.routing.intranetDomains.any { it.lowercase().contains(q) } ||
                p.cachedPush?.routes.orEmpty().any { it.lowercase().contains(q) }
        }
    }

    val dialerSuggestions = remember(uiState.groups) {
        val list = mutableListOf<String>()
        uiState.groups.forEach { g ->
            if (g.name.isNotBlank() && g.name != "VPN 出口") {
                list.add(g.name)
            }
        }
        list.distinct()
    }

    fun openCreateEditor(proto: VpnProtocolId) {
        editingDetail = null
        initialImportResult = null
        editorProtocol = proto
        editorInitialTab = VpnEditorTab.Connection
        editorOpen = true
    }

    fun openEditEditor(profileId: String, tab: VpnEditorTab = VpnEditorTab.Connection) {
        if (loadingEditId != null) return
        scope.launch {
            loadingEditId = profileId
            loadingEditTab = tab
            val res = stateHolder.getVpnDetail(profileId)
            loadingEditId = null
            loadingEditTab = null
            res.fold(
                onSuccess = { detail ->
                    editingDetail = detail
                    initialImportResult = null
                    editorProtocol = VpnMeta.normalizeProtocol(detail.profile.protocol)
                    editorInitialTab = tab
                    editorOpen = true
                },
                onFailure = { err ->
                    stateHolder.showToast(err.message ?: "读取 VPN 详情失败", isError = true)
                },
            )
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 顶部概览与快捷操作卡
        item(key = "vpn_header") {
            MihomoSurfaceCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "VPN 中心",
                            color = colors.textPrimary,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "已启用 $enabledCount / ${vpns.size}",
                                color = colors.textMuted,
                                style = MihomoTextStyles.tabularSmall,
                            )
                            Text(
                                text = "内网规则 $totalRuleCount 条",
                                color = colors.textMuted,
                                style = MihomoTextStyles.tabularSmall,
                            )
                        }
                    }

                    MihomoButton(
                        text = "VPN 出口",
                        onClick = onOpenVpnGroup,
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.Shield,
                        compact = true,
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // 快捷操作行（新建 / .conf / .ovpn / YAML）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MihomoButton(
                        text = "新建隧道",
                        onClick = { showProtocolPicker = true },
                        variant = MihomoButtonVariant.Primary,
                        leadingIcon = MihomoIcons.Plus,
                        compact = true,
                    )
                    MihomoButton(
                        text = "导入 .conf",
                        onClick = {
                            pendingFileImportKind = VpnImportKind.WireGuard
                            openDocumentLauncher.launch(arrayOf("*/*"))
                        },
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.FileUp,
                        compact = true,
                    )
                    MihomoButton(
                        text = "导入 .ovpn",
                        onClick = {
                            pendingFileImportKind = VpnImportKind.OpenVpn
                            openDocumentLauncher.launch(arrayOf("*/*"))
                        },
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.FileUp,
                        compact = true,
                    )
                    MihomoButton(
                        text = "粘贴 YAML",
                        onClick = {
                            yamlPasteDraft = ""
                            showYamlPasteDialog = true
                        },
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.ClipboardPaste,
                        compact = true,
                    )
                }
            }
        }

        // 密库异常告警（如有）
        if (!uiState.vaultError.isNullOrBlank()) {
            item(key = "vault_error") {
                MihomoInlineBanner(
                    text = "凭据密库提示：${uiState.vaultError}",
                    tone = SemanticTone.Amber,
                    icon = MihomoIcons.AlertCircle,
                )
            }
        }

        // 内网接管运行态提示（启用了带内网规则的 VPN 但核心未启动或 TUN 未激活）
        if (enabledCount > 0 && (!uiState.status.running || !uiState.status.tunActive)) {
            item(key = "vpn_runtime_hint") {
                val hintText = if (!uiState.status.running) {
                    "代理内核尚未启动；前往「代理」页启动后，已启用的 VPN 隧道与内网规则将自动生效（支持无订阅独立运行）。"
                } else {
                    "当前为纯本地代理模式（未开启 TUN），需通过系统代理端口访问内网；开启「虚拟网卡 TUN」即可全局接管内网流量。"
                }
                MihomoInlineBanner(
                    text = hintText,
                    tone = SemanticTone.Accent,
                    icon = MihomoIcons.Info,
                    maxLines = 3,
                )
            }
        }

        // 有隧道时展示搜索与协议筛选条
        if (vpns.isNotEmpty()) {
            item(key = "vpn_filter") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (vpns.size >= 3 || searchQuery.isNotEmpty()) {
                        MihomoSearchBar(
                            query = searchQuery,
                            onQueryChange = { searchQuery = it },
                            placeholder = "搜索隧道名、协议、网段或域名...",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    val presentProtocols = remember(vpns) {
                        VpnMeta.protocolOrder.filter { proto ->
                            vpns.any { VpnMeta.normalizeProtocol(it.protocol) == proto }
                        }
                    }
                    if (presentProtocols.size > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FilterProtocolPill(
                                label = "全部 ${vpns.size}",
                                active = filterProtocol == null,
                                tone = SemanticTone.Accent,
                                onClick = { filterProtocol = null },
                            )
                            presentProtocols.forEach { proto ->
                                val meta = VpnMeta.getProtocolMeta(proto)
                                val count = vpns.count { VpnMeta.normalizeProtocol(it.protocol) == proto }
                                FilterProtocolPill(
                                    label = "${meta.title} $count",
                                    active = filterProtocol == proto,
                                    tone = meta.tone,
                                    onClick = {
                                        filterProtocol = if (filterProtocol == proto) null else proto
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 空状态：直接展示 8 协议分组快捷创建卡片
        if (vpns.isEmpty()) {
            item(key = "vpn_empty_catalog") {
                VpnProtocolCatalogCards(
                    onSelectProtocol = ::openCreateEditor,
                )
            }
        } else if (filteredVpns.isEmpty()) {
            item(key = "vpn_filter_empty") {
                MihomoSurfaceCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(20.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "没有匹配的 VPN 隧道",
                            color = colors.textPrimary,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        MihomoButton(
                            text = "重置筛选条件",
                            onClick = {
                                searchQuery = ""
                                filterProtocol = null
                            },
                            variant = MihomoButtonVariant.Secondary,
                            compact = true,
                        )
                    }
                }
            }
        } else {
            items(
                items = filteredVpns,
                key = { it.id },
            ) { profile ->
                VpnProfileCard(
                    profile = profile,
                    probing = profile.id in uiState.probingVpnIds,
                    syncingPush = profile.id in uiState.syncingPushedVpnIds,
                    loadingRouting = loadingEditId == profile.id && loadingEditTab == VpnEditorTab.Routing,
                    loadingEdit = loadingEditId == profile.id && loadingEditTab == VpnEditorTab.Connection,
                    onToggle = { enabled -> stateHolder.toggleVpn(profile.id, enabled) },
                    onProbe = { stateHolder.probeVpn(profile.id) },
                    onSyncPush = { stateHolder.syncVpnPushedRoutes(profile.id) },
                    onPromoteRoutes = { stateHolder.promoteVpnPushedRoutes(profile.id, includeDns = false) },
                    onOpenRouting = { openEditEditor(profile.id, VpnEditorTab.Routing) },
                    onOpenDiagnostics = { openEditEditor(profile.id, VpnEditorTab.Diagnostics) },
                    onEdit = { openEditEditor(profile.id, VpnEditorTab.Connection) },
                    onDelete = { deleteConfirmTarget = profile },
                    onOpenAuthUrl = { url ->
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(intent) }.onFailure {
                            copyTextToClipboard(context, "VPN 授权链接", url)
                            stateHolder.showToast("无法打开浏览器，已将授权链接复制到剪贴板")
                        }
                    },
                    onCopyText = { label, text ->
                        copyTextToClipboard(context, label, text)
                        stateHolder.showToast("已复制$label")
                    },
                )
            }
        }

        item(key = "vpn_bottom_spacer") {
            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    // 新建协议选择弹窗（按 2 大分类展示 8 协议）
    if (showProtocolPicker) {
        VpnProtocolPickerDialog(
            onSelect = { proto ->
                showProtocolPicker = false
                openCreateEditor(proto)
            },
            onDismiss = { showProtocolPicker = false },
        )
    }

    // 粘贴 YAML 导入弹窗
    if (showYamlPasteDialog) {
        AlertDialog(
            onDismissRequest = { if (!yamlImporting) showYamlPasteDialog = false },
            containerColor = colors.modalSurface,
            title = {
                Text(
                    text = "粘贴 Mihomo VPN YAML",
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "支持粘贴任一 8 协议的 Mihomo proxies 条目或 YAML 片段，系统将自动识别协议并回填编辑页。",
                        color = colors.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                    MihomoTextField(
                        value = yamlPasteDraft,
                        onValueChange = { yamlPasteDraft = it },
                        placeholder = "- name: corp-wg\n  type: wireguard\n  server: ...",
                        singleLine = false,
                        minLines = 4,
                        maxLines = 8,
                        monospace = true,
                    )
                    MihomoButton(
                        text = "从剪贴板粘贴",
                        onClick = {
                            val clip = readClipboardText(context)
                            if (!clip.isNullOrBlank()) {
                                yamlPasteDraft = clip
                            } else {
                                stateHolder.showToast("剪贴板暂无文本内容", isError = true)
                            }
                        },
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.ClipboardPaste,
                        compact = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !yamlImporting && yamlPasteDraft.isNotBlank(),
                    onClick = {
                        scope.launch {
                            yamlImporting = true
                            val res = stateHolder.importVpnYaml(yamlPasteDraft.trim())
                            yamlImporting = false
                            res.fold(
                                onSuccess = { imported ->
                                    showYamlPasteDialog = false
                                    editingDetail = null
                                    initialImportResult = imported
                                    editorProtocol = VpnMeta.normalizeProtocol(imported.input.protocol)
                                    editorInitialTab = VpnEditorTab.Connection
                                    editorOpen = true
                                },
                                onFailure = { err ->
                                    stateHolder.showToast(err.message ?: "解析 VPN YAML 失败", isError = true)
                                },
                            )
                        }
                    },
                ) {
                    Text(
                        text = if (yamlImporting) "解析中..." else "解析并编辑",
                        color = colors.accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !yamlImporting,
                    onClick = { showYamlPasteDialog = false },
                ) {
                    Text("取消", color = colors.textSecondary)
                }
            },
        )
    }

    // 删除确认弹窗
    val targetDelete = deleteConfirmTarget
    if (targetDelete != null) {
        AlertDialog(
            onDismissRequest = { deleteConfirmTarget = null },
            containerColor = colors.modalSurface,
            title = {
                Text(
                    text = "删除 VPN 隧道？",
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            text = {
                Text(
                    text = "确定要永久删除「${targetDelete.name}」吗？其加密凭据与本地运行状态目录将一并清除。",
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = targetDelete.id
                        deleteConfirmTarget = null
                        stateHolder.deleteVpn(id)
                    },
                ) {
                    Text("确认删除", color = colors.rose, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmTarget = null }) {
                    Text("取消", color = colors.textSecondary)
                }
            },
        )
    }

    // 全屏 VPN 编辑器抽屉
    if (editorOpen) {
        Dialog(
            onDismissRequest = { editorOpen = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            VpnEditorSheet(
                initialProtocol = editorProtocol,
                editingDetail = editingDetail,
                initialImportResult = initialImportResult,
                dialerProxySuggestions = dialerSuggestions,
                stateHolder = stateHolder,
                onSaved = { editorOpen = false },
                onDismiss = { editorOpen = false },
                initialTab = editorInitialTab,
            )
        }
    }
}

@Composable
private fun VpnProfileCard(
    profile: VPNProfileSummary,
    probing: Boolean,
    syncingPush: Boolean,
    loadingRouting: Boolean,
    loadingEdit: Boolean,
    onToggle: (Boolean) -> Unit,
    onProbe: () -> Unit,
    onSyncPush: () -> Unit,
    onPromoteRoutes: () -> Unit,
    onOpenRouting: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onOpenAuthUrl: (String) -> Unit,
    onCopyText: (label: String, text: String) -> Unit,
) {
    val colors = MihomoTheme.colors
    val protocol = VpnMeta.normalizeProtocol(profile.protocol)
    val meta = VpnMeta.getProtocolMeta(protocol)
    val protoColors = meta.tone.resolveColors()
    val statusDisplay = VpnMeta.getStatusDisplay(profile.runtime.state, profile.enabled)
    val routeMode = VpnMeta.normalizeRouteMode(profile.routing.routeMode)
    val staticRoutes = remember(profile.routing.staticRoutes, profile.routing.intranetCidrs) {
        VpnMeta.effectiveStaticRoutes(profile.routing)
    }
    val enabledVpnRouteCount = remember(staticRoutes) {
        staticRoutes.count { it.enabled && VpnMeta.normalizeRouteAction(it.action) == VpnRouteAction.Vpn }
    }
    val enabledDirectRouteCount = remember(staticRoutes) {
        staticRoutes.count { it.enabled && VpnMeta.normalizeRouteAction(it.action) == VpnRouteAction.Direct }
    }
    val assignedIps = remember(profile.runtime.assignedIps, profile.cachedPush) {
        profile.runtime.assignedIps.ifEmpty { profile.cachedPush?.assignedIps.orEmpty() }
    }
    val pushedRoutes = remember(profile.runtime.pushedRoutes, profile.cachedPush) {
        profile.runtime.pushedRoutes.ifEmpty { profile.cachedPush?.routes.orEmpty() }
    }
    val pushedDns = remember(profile.runtime.pushedDns, profile.cachedPush) {
        profile.runtime.pushedDns.ifEmpty { profile.cachedPush?.dns.orEmpty() }
    }
    val redirectGateway = profile.runtime.pushedRedirectGateway || (profile.cachedPush?.redirectGateway == true)
    val ruleCount = if (profile.ruleCount > 0) {
        profile.ruleCount
    } else {
        enabledVpnRouteCount + enabledDirectRouteCount + profile.routing.intranetDomains.size
    }

    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
    ) {
        // 顶行：协议图标 + 名称/端点 + 启用开关
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val iconShape = RoundedCornerShape(9.dp)
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(iconShape)
                    .background(protoColors.background, iconShape)
                    .border(1.dp, protoColors.border, iconShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = meta.icon,
                    contentDescription = meta.title,
                    tint = protoColors.foreground,
                    modifier = Modifier.size(18.dp),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = profile.name.ifBlank { meta.defaultName },
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    MihomoBadge(
                        text = meta.shortLabel,
                        tone = meta.tone,
                    )
                }

                if (profile.endpointSummary.isNotBlank()) {
                    Text(
                        text = profile.endpointSummary,
                        color = colors.textMuted,
                        style = MihomoTextStyles.monoCode,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            MihomoSwitch(
                checked = profile.enabled,
                onCheckedChange = onToggle,
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // 状态与元信息徽章行（含接管模式、静态/排除路由计数、OpenVPN 推送路由计数）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MihomoBadge(
                text = statusDisplay.label,
                tone = statusDisplay.tone,
                showDot = true,
            )
            MihomoBadge(
                text = routeMode.shortLabel,
                tone = routeMode.tone,
            )
            if (enabledVpnRouteCount > 0) {
                MihomoBadge(
                    text = "$enabledVpnRouteCount 条路由",
                    tone = SemanticTone.Neutral,
                )
            } else if (enabledDirectRouteCount == 0 && ruleCount > 0) {
                MihomoBadge(
                    text = "$ruleCount 条内网规则",
                    tone = SemanticTone.Neutral,
                )
            }
            if (enabledDirectRouteCount > 0) {
                MihomoBadge(
                    text = "排除 $enabledDirectRouteCount",
                    tone = SemanticTone.Amber,
                )
            }
            if (protocol == VpnProtocolId.OpenVpn && pushedRoutes.isNotEmpty()) {
                MihomoBadge(
                    text = "推送 ${pushedRoutes.size} 路由",
                    tone = if (profile.routing.acceptPushedRoutes) SemanticTone.Emerald else SemanticTone.Neutral,
                )
            }
            if (profile.runtime.lastProbeOk &&
                profile.runtime.lastProbeRttMs > 0 &&
                !profile.runtime.lastProbeMode.equals("wake", ignoreCase = true)
            ) {
                MihomoBadge(
                    text = "RTT ${profile.runtime.lastProbeRttMs} ms",
                    tone = SemanticTone.Emerald,
                )
            }
            if (profile.routing.autoProtocolDns && meta.supportsAutoDns) {
                MihomoBadge(
                    text = "内置 DNS",
                    tone = SemanticTone.Accent,
                )
            }
        }

        // OpenVPN 服务端推送紧凑状态条（分配 IP / 推送路由 / redirect-gateway）
        if (protocol == VpnProtocolId.OpenVpn &&
            (assignedIps.isNotEmpty() || pushedRoutes.isNotEmpty() || pushedDns.isNotEmpty() || redirectGateway)
        ) {
            Spacer(modifier = Modifier.height(8.dp))
            val stripShape = RoundedCornerShape(8.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(stripShape)
                    .background(colors.insetBg, stripShape)
                    .border(
                        1.dp,
                        if (redirectGateway && routeMode != VpnRouteMode.Global) colors.amberBorder else colors.border,
                        stripShape,
                    )
                    .clickable(role = Role.Button, onClick = onOpenRouting)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val parts = buildList {
                        if (assignedIps.isNotEmpty()) add("IP ${assignedIps.first()}")
                        if (pushedRoutes.isNotEmpty()) add("推送 ${pushedRoutes.size} 路由")
                        if (pushedDns.isNotEmpty()) add("${pushedDns.size} DNS")
                    }
                    if (parts.isNotEmpty()) {
                        Text(
                            text = parts.joinToString(" / "),
                            color = colors.textPrimary,
                            style = MihomoTextStyles.monoCode,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (redirectGateway) {
                        Text(
                            text = if (routeMode == VpnRouteMode.Global) {
                                "服务端推送全局网关（已处于全局接管）"
                            } else {
                                "服务端推送全局网关（保持${routeMode.shortLabel}，点此调整）"
                            },
                            color = colors.amber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else if (pushedRoutes.isNotEmpty()) {
                        val previewCidrs = pushedRoutes.take(2).joinToString(", ") +
                            if (pushedRoutes.size > 2) " 等" else ""
                        Text(
                            text = previewCidrs,
                            color = colors.textMuted,
                            style = MihomoTextStyles.monoCode,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                MihomoButton(
                    text = if (syncingPush) "拉取中" else "拉取",
                    onClick = onSyncPush,
                    variant = MihomoButtonVariant.Secondary,
                    leadingIcon = MihomoIcons.RefreshCw,
                    enabled = !syncingPush,
                    loading = syncingPush,
                    compact = true,
                )
            }
        }

        // 多隧道路由冲突提醒横幅
        if (profile.routingConflicts.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            MihomoInlineBanner(
                text = profile.routingConflicts.joinToString("；"),
                tone = SemanticTone.Amber,
                icon = MihomoIcons.AlertCircle,
                actionLabel = "调整路由",
                onAction = onOpenRouting,
                maxLines = 3,
            )
        }

        // 交互授权卡片：Tailscale / ZeroTier SSO 登录链接
        val authUrl = profile.runtime.authUrl.trim()
        if (authUrl.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            val amberColors = SemanticTone.Amber.resolveColors()
            val bannerShape = RoundedCornerShape(8.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(bannerShape)
                    .background(amberColors.background, bannerShape)
                    .border(1.dp, amberColors.border, bannerShape)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = MihomoIcons.ExternalLink,
                        contentDescription = null,
                        tint = amberColors.foreground,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "等待浏览器登录授权",
                        color = amberColors.foreground,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = authUrl,
                    color = colors.textSecondary,
                    style = MihomoTextStyles.monoCode,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MihomoButton(
                        text = "打开浏览器授权",
                        onClick = { onOpenAuthUrl(authUrl) },
                        variant = MihomoButtonVariant.Primary,
                        leadingIcon = MihomoIcons.ExternalLink,
                        compact = true,
                        modifier = Modifier.weight(1f),
                    )
                    MihomoButton(
                        text = "复制链接",
                        onClick = { onCopyText("授权链接", authUrl) },
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.Copy,
                        compact = true,
                    )
                }
            }
        }

        // ZeroTier 10 位节点 ID 胶囊
        val ztNodeId = profile.runtime.zeroTierNodeId.trim()
        if (ztNodeId.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.insetBg)
                    .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (statusDisplay.state == VpnRuntimeState.Connected) {
                            "ZeroTier 节点 ID（已授权）"
                        } else {
                            "ZeroTier 节点 ID（前往控制台勾选授权）"
                        },
                        color = colors.textMuted,
                        fontSize = 10.5.sp,
                    )
                    Text(
                        text = ztNodeId,
                        color = colors.textPrimary,
                        style = MihomoTextStyles.monoCode.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
                MihomoIconButton(
                    icon = MihomoIcons.Copy,
                    contentDescription = "复制 ZeroTier 节点 ID",
                    onClick = { onCopyText("ZeroTier 节点 ID", ztNodeId) },
                    size = 30.dp,
                    iconSize = 14.dp,
                )
            }
        }

        // ZeroTier 已分配 IP 与控制器托管网段紧凑信息条
        if (protocol == VpnProtocolId.ZeroTier && (assignedIps.isNotEmpty() || pushedRoutes.isNotEmpty())) {
            val hasUnaddedManagedRoutes = routeMode == VpnRouteMode.Split &&
                pushedRoutes.any { cidr -> staticRoutes.none { it.cidr.equals(cidr, ignoreCase = true) } }
            Spacer(modifier = Modifier.height(8.dp))
            val stripShape = RoundedCornerShape(8.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(stripShape)
                    .background(colors.insetBg, stripShape)
                    .border(1.dp, colors.border, stripShape)
                    .clickable(role = Role.Button, onClick = onOpenRouting)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val headerParts = buildList {
                        if (assignedIps.isNotEmpty()) add("IP ${assignedIps.first()}")
                        if (pushedRoutes.isNotEmpty()) add("托管 ${pushedRoutes.size} 网段")
                    }
                    if (headerParts.isNotEmpty()) {
                        Text(
                            text = headerParts.joinToString(" / "),
                            color = colors.textPrimary,
                            style = MihomoTextStyles.monoCode,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (pushedRoutes.isNotEmpty()) {
                        val previewCidrs = pushedRoutes.take(2).joinToString(", ") +
                            if (pushedRoutes.size > 2) " 等" else ""
                        Text(
                            text = previewCidrs,
                            color = colors.textMuted,
                            style = MihomoTextStyles.monoCode,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (hasUnaddedManagedRoutes) {
                    MihomoButton(
                        text = "添加路由",
                        onClick = onPromoteRoutes,
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.Plus,
                        compact = true,
                    )
                }
            }
        }

        // EasyTier 组网节点摘要
        val peerSummary = profile.runtime.peerSummary.trim()
        if (peerSummary.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            MihomoInlineBanner(
                text = peerSummary,
                tone = SemanticTone.Emerald,
                icon = MihomoIcons.Waypoints,
                maxLines = 2,
            )
        }

        // 最新探活结果、运行态提示或配置引导横幅
        val isWakeProbeOnly = profile.runtime.lastProbeOk &&
            profile.runtime.lastProbeMode.equals("wake", ignoreCase = true) &&
            profile.probe.target.isBlank()
        val feedbackBanner: VpnCardFeedback? = when {
            profile.runtime.lastProbeError.isNotBlank() && statusDisplay.state != VpnRuntimeState.AuthRequired -> {
                val errText = profile.runtime.lastProbeError
                val needsProbeConfig = errText.contains("探活目标") || errText.contains("托管路由")
                VpnCardFeedback(
                    text = errText,
                    tone = SemanticTone.Rose,
                    icon = MihomoIcons.AlertCircle,
                    actionLabel = if (needsProbeConfig) "探活设置" else null,
                    onAction = if (needsProbeConfig) onOpenDiagnostics else null,
                )
            }
            profile.runtime.lastMessage.isNotBlank() &&
                (statusDisplay.state == VpnRuntimeState.Error || statusDisplay.state == VpnRuntimeState.AuthRequired) -> {
                VpnCardFeedback(
                    text = profile.runtime.lastMessage,
                    tone = statusDisplay.tone,
                    icon = MihomoIcons.AlertCircle,
                )
            }
            isWakeProbeOnly -> {
                val connected = statusDisplay.state == VpnRuntimeState.Connected
                VpnCardFeedback(
                    text = profile.runtime.lastMessage.ifBlank {
                        "组网隧道已唤醒；配置内网设备探活目标可测量真实延迟"
                    },
                    tone = if (connected) SemanticTone.Emerald else SemanticTone.Accent,
                    icon = if (connected) MihomoIcons.Check else MihomoIcons.Info,
                    actionLabel = "设置目标",
                    onAction = onOpenDiagnostics,
                )
            }
            protocol == VpnProtocolId.ZeroTier &&
                statusDisplay.state == VpnRuntimeState.Connected &&
                routeMode == VpnRouteMode.Split &&
                enabledVpnRouteCount == 0 &&
                ruleCount == 0 &&
                pushedRoutes.isEmpty() -> {
                VpnCardFeedback(
                    text = "隧道已就绪，当前为分流模式且尚未配置内网网段",
                    tone = SemanticTone.Accent,
                    icon = MihomoIcons.Info,
                    actionLabel = "添加路由",
                    onAction = onOpenRouting,
                )
            }
            else -> null
        }
        if (feedbackBanner != null) {
            Spacer(modifier = Modifier.height(8.dp))
            MihomoInlineBanner(
                text = feedbackBanner.text,
                tone = feedbackBanner.tone,
                icon = feedbackBanner.icon,
                actionLabel = feedbackBanner.actionLabel,
                onAction = feedbackBanner.onAction,
                maxLines = 3,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        MihomoHairlineDivider()
        Spacer(modifier = Modifier.height(8.dp))

        // 底部操作行：连接/探活 + 路由 + 编辑 + 删除（360dp 宽零拥挤、零溢出）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MihomoButton(
                text = if (probing) "探活中..." else "连接 / 探活",
                onClick = onProbe,
                variant = MihomoButtonVariant.Primary,
                leadingIcon = MihomoIcons.Activity,
                enabled = profile.enabled,
                loading = probing,
                compact = true,
                modifier = Modifier.weight(1f),
            )
            MihomoButton(
                text = "路由",
                onClick = onOpenRouting,
                variant = MihomoButtonVariant.Secondary,
                leadingIcon = MihomoIcons.Route,
                loading = loadingRouting,
                compact = true,
            )
            MihomoButton(
                text = "编辑",
                onClick = onEdit,
                variant = MihomoButtonVariant.Secondary,
                loading = loadingEdit,
                compact = true,
            )
            MihomoIconButton(
                icon = MihomoIcons.Trash2,
                contentDescription = "删除隧道",
                onClick = onDelete,
                tone = SemanticTone.Rose,
                size = 32.dp,
                iconSize = 15.dp,
            )
        }
    }
}

@Composable
private fun VpnProtocolCatalogCards(
    onSelectProtocol: (VpnProtocolId) -> Unit,
) {
    val colors = MihomoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        VpnMeta.categories.forEach { category ->
            val protocols = VpnMeta.getProtocolsByCategory(category.id)
            MihomoSurfaceCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
            ) {
                MihomoSectionHeader(
                    title = category.title,
                    subtitle = category.subtitle,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    protocols.forEach { meta ->
                        val toneColors = meta.tone.resolveColors()
                        val rowShape = RoundedCornerShape(9.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(rowShape)
                                .background(colors.insetBg, rowShape)
                                .border(1.dp, colors.border, rowShape)
                                .clickable(role = Role.Button) { onSelectProtocol(meta.id) }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val iconShape = RoundedCornerShape(8.dp)
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(iconShape)
                                    .background(toneColors.background, iconShape)
                                    .border(1.dp, toneColors.border, iconShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = meta.icon,
                                    contentDescription = null,
                                    tint = toneColors.foreground,
                                    modifier = Modifier.size(16.dp),
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = meta.title,
                                        color = colors.textPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    MihomoBadge(
                                        text = meta.shortLabel,
                                        tone = meta.tone,
                                    )
                                }
                                Text(
                                    text = meta.description,
                                    color = colors.textMuted,
                                    fontSize = 11.5.sp,
                                    lineHeight = 15.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Icon(
                                imageVector = MihomoIcons.ChevronRight,
                                contentDescription = null,
                                tint = colors.textMuted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VpnProtocolPickerDialog(
    onSelect: (VpnProtocolId) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MihomoTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.modalSurface,
        title = {
            Text(
                text = "选择 VPN 协议",
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VpnMeta.categories.forEach { category ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = category.title,
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        VpnMeta.getProtocolsByCategory(category.id).forEach { meta ->
                            val toneColors = meta.tone.resolveColors()
                            val itemShape = RoundedCornerShape(8.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(itemShape)
                                    .background(colors.insetBg, itemShape)
                                    .border(1.dp, colors.border, itemShape)
                                    .clickable(role = Role.Button) { onSelect(meta.id) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                            ) {
                                Icon(
                                    imageVector = meta.icon,
                                    contentDescription = null,
                                    tint = toneColors.foreground,
                                    modifier = Modifier.size(16.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = meta.title,
                                        color = colors.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = meta.description,
                                        color = colors.textMuted,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                MihomoBadge(text = meta.shortLabel, tone = meta.tone)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = colors.textSecondary)
            }
        },
    )
}

@Composable
private fun FilterProtocolPill(
    label: String,
    active: Boolean,
    tone: SemanticTone,
    onClick: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val toneColors = tone.resolveColors()
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(colors.cardBg, shape)
            .then(if (active) Modifier.background(toneColors.background, shape) else Modifier)
            .border(1.dp, if (active) toneColors.border else colors.cardSpecularBorder, shape)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = if (active) toneColors.foreground else colors.textSecondary,
            fontSize = 11.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

private data class VpnCardFeedback(
    val text: String,
    val tone: SemanticTone,
    val icon: ImageVector,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
)
