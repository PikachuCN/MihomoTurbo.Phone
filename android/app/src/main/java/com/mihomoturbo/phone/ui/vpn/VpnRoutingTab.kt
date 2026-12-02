package com.mihomoturbo.phone.ui.vpn

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mihomoturbo.phone.core.VPNPushedState
import com.mihomoturbo.phone.core.VPNRoutingConfig
import com.mihomoturbo.phone.core.VPNRuntimeInfo
import com.mihomoturbo.phone.core.VPNStaticRoute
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
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme

/**
 * VPN 编辑器「路由与 DNS」分页签。
 * 承接流量接管模式、OpenVPN 服务端推送同步、结构化静态路由表（LPM）、内网域名/DNS 策略与底层出站选项。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VpnRoutingTab(
    protocol: VpnProtocolId,
    meta: VpnProtocolMeta,
    profileId: String,
    isEditing: Boolean,
    routing: VPNRoutingConfig,
    cachedPush: VPNPushedState?,
    runtime: VPNRuntimeInfo?,
    syncingPush: Boolean,
    dialerProxySuggestions: List<String>,
    onUpdateRouting: (VPNRoutingConfig) -> Unit,
    onSyncPushedRoutes: () -> Unit,
    onPromotePushedRoutes: (includeDns: Boolean) -> Unit,
    onShowToast: (message: String, isError: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MihomoTheme.colors

    val routeMode = VpnMeta.normalizeRouteMode(routing.routeMode)
    val staticRoutes = remember(routing.staticRoutes, routing.intranetCidrs) {
        VpnMeta.effectiveStaticRoutes(routing)
    }
    val sortedRoutes = remember(staticRoutes) {
        VpnMeta.sortStaticRoutesByLpm(staticRoutes)
    }

    // 静态路由输入草稿
    var routeAction by remember { mutableStateOf(VpnRouteAction.Vpn) }
    var routeTargetDraft by remember { mutableStateOf("") }
    var routeNoteDraft by remember { mutableStateOf("") }
    var routeError by remember { mutableStateOf<String?>(null) }
    var routeWarning by remember { mutableStateOf<String?>(null) }

    // 批量粘贴草稿
    var showBatchBox by remember { mutableStateOf(false) }
    var batchDraft by remember { mutableStateOf("") }
    var batchErrorSummary by remember { mutableStateOf<String?>(null) }

    // 域名与 DNS 草稿
    var domainDraft by remember { mutableStateOf("") }
    var domainError by remember { mutableStateOf<String?>(null) }
    var dnsDraft by remember { mutableStateOf("") }
    var dnsError by remember { mutableStateOf<String?>(null) }

    fun updateStaticRoutes(nextRoutes: List<VPNStaticRoute>) {
        onUpdateRouting(VpnMeta.syncRoutingStaticRoutes(routing, nextRoutes))
    }

    fun upsertStaticRoutes(incoming: List<VPNStaticRoute>): Int {
        if (incoming.isEmpty()) return 0
        val mutable = staticRoutes.toMutableList()
        var addedOrUpdated = 0
        for (item in incoming) {
            val key = item.cidr.trim().lowercase()
            if (key.isEmpty()) continue
            val existingIdx = mutable.indexOfFirst { it.cidr.trim().lowercase() == key }
            if (existingIdx >= 0) {
                val prev = mutable[existingIdx]
                mutable[existingIdx] = prev.copy(
                    action = item.action,
                    enabled = true,
                    note = item.note.ifBlank { prev.note },
                )
            } else {
                mutable.add(item)
            }
            addedOrUpdated++
        }
        updateStaticRoutes(mutable)
        return addedOrUpdated
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. 流量接管模式卡
        TrafficTakeoverModeCard(
            routeMode = routeMode,
            onSelectMode = { nextMode ->
                onUpdateRouting(routing.copy(routeMode = nextMode.id))
            },
        )

        // 2. OpenVPN 服务端推送同步卡（仅 OpenVPN 显示）
        if (protocol == VpnProtocolId.OpenVpn) {
            OpenVpnPushedRoutesCard(
                isSavedProfile = isEditing && profileId.isNotBlank(),
                routeMode = routeMode,
                routing = routing,
                cachedPush = cachedPush,
                runtime = runtime,
                syncingPush = syncingPush,
                onSwitchToGlobal = {
                    onUpdateRouting(routing.copy(routeMode = VpnRouteMode.Global.id))
                },
                onToggleAcceptPushedRoutes = {
                    onUpdateRouting(routing.copy(acceptPushedRoutes = it))
                },
                onToggleAcceptPushedDns = {
                    onUpdateRouting(routing.copy(acceptPushedDns = it))
                },
                onSyncPushedRoutes = onSyncPushedRoutes,
                onPromotePushedRoutes = { onPromotePushedRoutes(true) },
            )
        }

        // 3. 附加静态路由表卡
        MihomoSurfaceCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
        ) {
            val enabledVpnCount = staticRoutes.count {
                it.enabled && VpnMeta.normalizeRouteAction(it.action) == VpnRouteAction.Vpn
            }
            val enabledDirectCount = staticRoutes.count {
                it.enabled && VpnMeta.normalizeRouteAction(it.action) == VpnRouteAction.Direct
            }

            MihomoSectionHeader(
                title = "附加静态路由表",
                subtitle = "支持 CIDR、传统掩码、单 IP 及排除直连；按最长前缀优先（LPM）匹配",
                trailing = {
                    if (staticRoutes.isNotEmpty()) {
                        val badgeText = when {
                            enabledDirectCount > 0 -> "$enabledVpnCount 走隧道 / $enabledDirectCount 排除"
                            else -> "$enabledVpnCount 条生效"
                        }
                        MihomoBadge(
                            text = badgeText,
                            tone = if (enabledDirectCount > 0) SemanticTone.Amber else SemanticTone.Accent,
                        )
                    }
                },
            )
            Spacer(modifier = Modifier.height(10.dp))

            // 动作切换：走此隧道 / 排除直连
            MihomoSegmentedControl(
                options = listOf(
                    SegmentOption(VpnRouteAction.Vpn, VpnRouteAction.Vpn.label),
                    SegmentOption(VpnRouteAction.Direct, VpnRouteAction.Direct.label),
                ),
                selectedValue = routeAction,
                onSelect = {
                    routeAction = it
                    routeError = null
                    routeWarning = null
                },
                equalWidth = true,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(8.dp))

            // 目标输入框
            MihomoTextField(
                value = routeTargetDraft,
                onValueChange = {
                    routeTargetDraft = it
                    routeError = null
                    routeWarning = null
                },
                label = "目标网段或主机 IP（支持 CIDR / 掩码 / route 指令）",
                placeholder = if (routeAction == VpnRouteAction.Direct) {
                    "如 192.168.1.0/24 或 192.168.1.1"
                } else {
                    "如 172.20.0.0/16 或 192.168.50.0 255.255.255.0"
                },
                isError = routeError != null,
                supportingText = routeError ?: routeWarning,
                monospace = true,
            )
            Spacer(modifier = Modifier.height(8.dp))

            // 备注 + 添加按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MihomoTextField(
                    value = routeNoteDraft,
                    onValueChange = { routeNoteDraft = it },
                    label = "备注（可选）",
                    placeholder = if (routeAction == VpnRouteAction.Direct) {
                        "如 本地路由器直连"
                    } else {
                        "如 公司研发内网"
                    },
                    modifier = Modifier.weight(1f),
                )
                MihomoButton(
                    text = "添加",
                    onClick = {
                        val parsed = VpnMeta.parseStaticRouteInput(
                            raw = routeTargetDraft,
                            defaultAction = routeAction,
                            noteOverride = routeNoteDraft.trim().ifEmpty { null },
                        )
                        if (!parsed.valid || parsed.route == null) {
                            routeError = parsed.error ?: "静态路由格式无效"
                            return@MihomoButton
                        }
                        upsertStaticRoutes(listOf(parsed.route))
                        routeTargetDraft = ""
                        routeNoteDraft = ""
                        routeError = null
                        routeWarning = parsed.warning
                    },
                    variant = MihomoButtonVariant.Primary,
                    leadingIcon = MihomoIcons.Plus,
                    compact = true,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 折叠式批量粘贴导入
            val batchToggleShape = RoundedCornerShape(8.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(batchToggleShape)
                    .background(colors.insetBg, batchToggleShape)
                    .border(1.dp, colors.border, batchToggleShape)
                    .clickable(role = Role.Button) { showBatchBox = !showBatchBox }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = MihomoIcons.ClipboardPaste,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = if (showBatchBox) "收起批量粘贴" else "批量粘贴路由（支持 .ovpn route / !排除 / #备注）",
                    color = colors.textPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (showBatchBox) MihomoIcons.ChevronDown else MihomoIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(14.dp),
                )
            }

            AnimatedVisibility(visible = showBatchBox) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MihomoTextField(
                        value = batchDraft,
                        onValueChange = {
                            batchDraft = it
                            batchErrorSummary = null
                        },
                        label = "批量路由文本（每行一条或逗号分隔）",
                        placeholder = "172.20.0.0/16 # 公司内网\n192.168.50.0 255.255.255.0\n!192.168.1.0/24 # 本地局域网直连\nroute 10.30.0.0 255.255.0.0",
                        singleLine = false,
                        minLines = 3,
                        maxLines = 7,
                        monospace = true,
                    )
                    if (!batchErrorSummary.isNullOrBlank()) {
                        MihomoInlineBanner(
                            text = batchErrorSummary.orEmpty(),
                            tone = SemanticTone.Rose,
                            icon = MihomoIcons.AlertCircle,
                            maxLines = 4,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MihomoButton(
                            text = "粘贴剪贴板",
                            onClick = {
                                val clip = readClipboardText(context)
                                if (!clip.isNullOrBlank()) {
                                    batchDraft = clip
                                    batchErrorSummary = null
                                } else {
                                    onShowToast("剪贴板暂无文本内容", true)
                                }
                            },
                            variant = MihomoButtonVariant.Secondary,
                            compact = true,
                            modifier = Modifier.weight(1f),
                        )
                        MihomoButton(
                            text = "解析并导入",
                            onClick = {
                                if (batchDraft.isBlank()) {
                                    onShowToast("请先粘贴至少一条路由规则", true)
                                    return@MihomoButton
                                }
                                val parsed = VpnMeta.parseStaticRoutesBatch(
                                    raw = batchDraft,
                                    defaultAction = routeAction,
                                )
                                if (parsed.routes.isNotEmpty()) {
                                    val count = upsertStaticRoutes(parsed.routes)
                                    if (parsed.errors.isEmpty()) {
                                        batchDraft = ""
                                        batchErrorSummary = null
                                        showBatchBox = false
                                        onShowToast("已导入 $count 条静态路由", false)
                                    } else {
                                        batchErrorSummary = parsed.errors.take(3).joinToString("；") {
                                            "第 ${it.lineNumber} 行：${it.error}"
                                        }
                                        onShowToast("已导入 $count 条，另有 ${parsed.errors.size} 行解析失败", true)
                                    }
                                    if (parsed.warnings.isNotEmpty()) {
                                        routeWarning = parsed.warnings.joinToString("；")
                                    }
                                } else {
                                    batchErrorSummary = parsed.errors.take(3).joinToString("；") {
                                        "第 ${it.lineNumber} 行：${it.error}"
                                    }.ifBlank { "未识别到有效的静态路由条目" }
                                }
                            },
                            variant = MihomoButtonVariant.Primary,
                            compact = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 常用内网预设与常见排除预设芯片
            Text(
                text = "常用私网预设（走隧道）",
                color = colors.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.height(5.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                VpnMeta.intranetCidrPresets.forEach { preset ->
                    val exists = staticRoutes.any {
                        it.cidr.equals(preset.cidr, ignoreCase = true) &&
                            VpnMeta.normalizeRouteAction(it.action) == VpnRouteAction.Vpn
                    }
                    PresetChip(
                        text = if (exists) "${preset.label} 已添加" else "+ ${preset.label}",
                        active = exists,
                        onClick = {
                            if (!exists) {
                                upsertStaticRoutes(
                                    listOf(
                                        VPNStaticRoute(
                                            cidr = preset.cidr,
                                            action = VpnRouteAction.Vpn.id,
                                            enabled = true,
                                            note = preset.description,
                                        ),
                                    ),
                                )
                            }
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "常见本地局域网排除预设（直连）",
                color = colors.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.height(5.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                VpnMeta.excludeCidrPresets.forEach { preset ->
                    val exists = staticRoutes.any {
                        it.cidr.equals(preset.cidr, ignoreCase = true) &&
                            VpnMeta.normalizeRouteAction(it.action) == VpnRouteAction.Direct
                    }
                    PresetChip(
                        text = if (exists) "${preset.label} 已添加" else "+ ${preset.label}",
                        active = exists,
                        onClick = {
                            if (!exists) {
                                upsertStaticRoutes(
                                    listOf(
                                        VPNStaticRoute(
                                            cidr = preset.cidr,
                                            action = VpnRouteAction.Direct.id,
                                            enabled = true,
                                            note = preset.description,
                                        ),
                                    ),
                                )
                            }
                        },
                    )
                }
            }

            // 结构化路由列表（按 LPM 前缀降序展示）
            if (sortedRoutes.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                MihomoHairlineDivider()
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "已配置路由（按最长前缀优先排序，同前缀排除优先）",
                    color = colors.textMuted,
                    fontSize = 11.sp,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    sortedRoutes.forEach { entry ->
                        StaticRouteItemRow(
                            route = entry,
                            onToggleEnabled = { checked ->
                                val next = staticRoutes.map { cur ->
                                    if (cur.cidr.equals(entry.cidr, ignoreCase = true) &&
                                        cur.action == entry.action
                                    ) {
                                        cur.copy(enabled = checked)
                                    } else {
                                        cur
                                    }
                                }
                                updateStaticRoutes(next)
                            },
                            onToggleAction = {
                                val nextAction = if (VpnMeta.normalizeRouteAction(entry.action) == VpnRouteAction.Direct) {
                                    VpnRouteAction.Vpn.id
                                } else {
                                    VpnRouteAction.Direct.id
                                }
                                val next = staticRoutes.map { cur ->
                                    if (cur.cidr.equals(entry.cidr, ignoreCase = true) &&
                                        cur.action == entry.action
                                    ) {
                                        cur.copy(action = nextAction)
                                    } else {
                                        cur
                                    }
                                }
                                updateStaticRoutes(next)
                            },
                            onDelete = {
                                val next = staticRoutes.filterNot { cur ->
                                    cur.cidr.equals(entry.cidr, ignoreCase = true) &&
                                        cur.action == entry.action
                                }
                                updateStaticRoutes(next)
                            },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            MihomoHairlineDivider()
            Spacer(modifier = Modifier.height(10.dp))

            CompactSwitchRow(
                title = "允许域名解析后匹配静态路由（关闭 no-resolve）",
                subtitle = "默认跳过 DNS 解析仅匹配纯 IP（no-resolve）；若内网域名解析到上方网段且未配置域名后缀，可开启此项",
                checked = routing.resolveRoutes,
                onCheckedChange = { onUpdateRouting(routing.copy(resolveRoutes = it)) },
            )
        }

        // 4. 内网域名与 DNS 策略卡
        MihomoSurfaceCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
        ) {
            MihomoSectionHeader(
                title = "内网域名与 DNS 策略",
                subtitle = meta.fieldHints.dns,
            )
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MihomoTextField(
                    value = domainDraft,
                    onValueChange = {
                        domainDraft = it
                        domainError = null
                    },
                    label = "内网域名后缀",
                    placeholder = "如 corp.local、ts.net 或 et.net",
                    isError = domainError != null,
                    supportingText = domainError,
                    monospace = true,
                    modifier = Modifier.weight(1f),
                )
                MihomoButton(
                    text = "添加",
                    onClick = {
                        val res = VpnMeta.validateDomain(domainDraft)
                        if (!res.valid) {
                            domainError = res.error
                            return@MihomoButton
                        }
                        val norm = res.normalized.orEmpty()
                        if (norm !in routing.intranetDomains) {
                            onUpdateRouting(routing.copy(intranetDomains = routing.intranetDomains + norm))
                        }
                        domainDraft = ""
                        domainError = null
                    },
                    variant = MihomoButtonVariant.Secondary,
                    compact = true,
                )
            }

            if (routing.intranetDomains.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                RemovableTagFlow(
                    items = routing.intranetDomains,
                    tone = SemanticTone.Violet,
                    onRemove = { target ->
                        onUpdateRouting(routing.copy(intranetDomains = routing.intranetDomains - target))
                    },
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            CompactSwitchRow(
                title = "内网域名绕过 Fake-IP",
                subtitle = "推荐开启：将内网域名自动写入 fake-ip-filter，避免内网服务获取虚假 IP 导致握手失败",
                checked = routing.bypassFakeIp,
                onCheckedChange = { onUpdateRouting(routing.copy(bypassFakeIp = it)) },
            )

            Spacer(modifier = Modifier.height(12.dp))
            MihomoHairlineDivider()
            Spacer(modifier = Modifier.height(10.dp))

            if (meta.supportsAutoDns) {
                CompactSwitchRow(
                    title = meta.autoDnsLabel,
                    subtitle = meta.autoDnsDescription,
                    checked = routing.autoProtocolDns,
                    onCheckedChange = { onUpdateRouting(routing.copy(autoProtocolDns = it)) },
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MihomoTextField(
                    value = dnsDraft,
                    onValueChange = {
                        dnsDraft = it
                        dnsError = null
                    },
                    label = "自定义内网 DNS（可选）",
                    placeholder = "如 10.0.0.53 或 192.168.1.1:53",
                    isError = dnsError != null,
                    supportingText = dnsError,
                    monospace = true,
                    modifier = Modifier.weight(1f),
                )
                MihomoButton(
                    text = "添加",
                    onClick = {
                        val res = VpnMeta.validateDnsServer(dnsDraft)
                        if (!res.valid) {
                            dnsError = res.error
                            return@MihomoButton
                        }
                        val norm = res.normalized.orEmpty()
                        if (norm !in routing.intranetDns) {
                            onUpdateRouting(routing.copy(intranetDns = routing.intranetDns + norm))
                        }
                        dnsDraft = ""
                        dnsError = null
                    },
                    variant = MihomoButtonVariant.Secondary,
                    compact = true,
                )
            }

            if (routing.intranetDns.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                RemovableTagFlow(
                    items = routing.intranetDns,
                    tone = SemanticTone.Emerald,
                    onRemove = { target ->
                        onUpdateRouting(routing.copy(intranetDns = routing.intranetDns - target))
                    },
                )
            }
        }

        // 5. 策略组与底层出站卡
        MihomoSurfaceCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
        ) {
            MihomoSectionHeader(
                title = "策略组与底层出站",
                subtitle = "配置「VPN 出口」策略组、链式前置拨号代理与出站 IP 版本偏好",
            )
            Spacer(modifier = Modifier.height(10.dp))

            CompactSwitchRow(
                title = "加入「VPN 出口」策略组",
                subtitle = "开启后可在代理页「VPN 出口」策略组手动切换使用此隧道",
                checked = routing.includeInVpnGroup,
                onCheckedChange = { onUpdateRouting(routing.copy(includeInVpnGroup = it)) },
            )

            Spacer(modifier = Modifier.height(10.dp))

            MihomoTextField(
                value = routing.dialerProxy,
                onValueChange = { onUpdateRouting(routing.copy(dialerProxy = it)) },
                label = "前置拨号代理（dialer-proxy，可选）",
                placeholder = "留空直连；可填 节点选择 或具体节点名实现链式转发",
            )

            if (dialerProxySuggestions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PresetChip(
                        text = "直连（留空）",
                        active = routing.dialerProxy.isBlank(),
                        onClick = { onUpdateRouting(routing.copy(dialerProxy = "")) },
                    )
                    dialerProxySuggestions.take(6).forEach { suggestion ->
                        PresetChip(
                            text = suggestion,
                            active = routing.dialerProxy == suggestion,
                            onClick = { onUpdateRouting(routing.copy(dialerProxy = suggestion)) },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            MihomoHairlineDivider()
            Spacer(modifier = Modifier.height(10.dp))

            val selectedIpVersion = VpnMeta.getIpVersionOption(routing.ipVersion)
            Text(
                text = "出站 IP 偏好（ip-version）",
                color = colors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                VpnMeta.ipVersionOptions.forEach { option ->
                    PresetChip(
                        text = option.label,
                        active = selectedIpVersion.value == option.value,
                        onClick = { onUpdateRouting(routing.copy(ipVersion = option.value)) },
                    )
                }
            }
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = selectedIpVersion.description,
                color = colors.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
}

@Composable
private fun TrafficTakeoverModeCard(
    routeMode: VpnRouteMode,
    onSelectMode: (VpnRouteMode) -> Unit,
) {
    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
    ) {
        MihomoSectionHeader(
            title = "流量接管模式",
            subtitle = "VPN 路由规则优先于全局「绕过局域网」与订阅分流规则",
            trailing = {
                MihomoBadge(
                    text = routeMode.shortLabel,
                    tone = routeMode.tone,
                )
            },
        )
        Spacer(modifier = Modifier.height(10.dp))

        MihomoSegmentedControl(
            options = listOf(
                SegmentOption(VpnRouteMode.Split, VpnRouteMode.Split.label),
                SegmentOption(VpnRouteMode.Private, VpnRouteMode.Private.label),
                SegmentOption(VpnRouteMode.Global, VpnRouteMode.Global.label),
            ),
            selectedValue = routeMode,
            onSelect = onSelectMode,
            equalWidth = true,
            compact = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(8.dp))

        val tone = when (routeMode) {
            VpnRouteMode.Split -> SemanticTone.Accent
            VpnRouteMode.Private -> SemanticTone.Violet
            VpnRouteMode.Global -> SemanticTone.Amber
        }
        val extraHint = when (routeMode) {
            VpnRouteMode.Split -> "仅匹配下方静态路由、服务端推送网段与内网域名；日常上网不受影响。"
            VpnRouteMode.Private -> "适合公司内网跨多个私网段场景；若需访问本地路由器，可添加对应「排除直连」路由。"
            VpnRouteMode.Global -> "已内置安全护栏：回环、链路本地、组播、localhost 及排除路由始终直连，杜绝断网回环。"
        }
        MihomoInlineBanner(
            text = "${routeMode.description}。$extraHint",
            tone = tone,
            icon = if (routeMode == VpnRouteMode.Global) MihomoIcons.AlertCircle else MihomoIcons.Info,
            maxLines = 4,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OpenVpnPushedRoutesCard(
    isSavedProfile: Boolean,
    routeMode: VpnRouteMode,
    routing: VPNRoutingConfig,
    cachedPush: VPNPushedState?,
    runtime: VPNRuntimeInfo?,
    syncingPush: Boolean,
    onSwitchToGlobal: () -> Unit,
    onToggleAcceptPushedRoutes: (Boolean) -> Unit,
    onToggleAcceptPushedDns: (Boolean) -> Unit,
    onSyncPushedRoutes: () -> Unit,
    onPromotePushedRoutes: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val assignedIps = remember(runtime, cachedPush) {
        runtime?.assignedIps.orEmpty().ifEmpty { cachedPush?.assignedIps.orEmpty() }
    }
    val pushedRoutes = remember(runtime, cachedPush) {
        runtime?.pushedRoutes.orEmpty().ifEmpty { cachedPush?.routes.orEmpty() }
    }
    val pushedDns = remember(runtime, cachedPush) {
        runtime?.pushedDns.orEmpty().ifEmpty { cachedPush?.dns.orEmpty() }
    }
    val redirectGateway = (runtime?.pushedRedirectGateway == true) || (cachedPush?.redirectGateway == true)
    val hasAnyPush = assignedIps.isNotEmpty() || pushedRoutes.isNotEmpty() || pushedDns.isNotEmpty() || redirectGateway

    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
    ) {
        MihomoSectionHeader(
            title = "OpenVPN 服务端推送同步",
            subtitle = "自动捕获 PUSH_REPLY 下发的内网网段与 DNS，并持久化缓存防重载循环",
            trailing = {
                if (pushedRoutes.isNotEmpty()) {
                    MihomoBadge(
                        text = "推送 ${pushedRoutes.size} 路由",
                        tone = if (routing.acceptPushedRoutes) SemanticTone.Emerald else SemanticTone.Neutral,
                    )
                }
            },
        )
        Spacer(modifier = Modifier.height(10.dp))

        if (hasAnyPush) {
            val boxShape = RoundedCornerShape(8.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(boxShape)
                    .background(colors.insetBg, boxShape)
                    .border(1.dp, colors.border, boxShape)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (assignedIps.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "分配虚拟 IP",
                            color = colors.textMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = assignedIps.joinToString(", "),
                            color = colors.textPrimary,
                            style = MihomoTextStyles.monoCode,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (pushedRoutes.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            text = "服务端推送网段（${if (routing.acceptPushedRoutes) "已自动并入规则" else "未启用自动生效"}）",
                            color = colors.textMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            pushedRoutes.forEach { cidr ->
                                ReadOnlyMonoTag(
                                    text = cidr,
                                    tone = if (routing.acceptPushedRoutes) SemanticTone.Accent else SemanticTone.Neutral,
                                )
                            }
                        }
                    }
                }

                if (pushedDns.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            text = "服务端推送 DNS（${if (routing.acceptPushedDns) "已自动并入解析" else "未启用自动生效"}）",
                            color = colors.textMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            pushedDns.forEach { dns ->
                                ReadOnlyMonoTag(
                                    text = dns,
                                    tone = if (routing.acceptPushedDns) SemanticTone.Emerald else SemanticTone.Neutral,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        } else {
            Text(
                text = "尚未捕获服务端推送路由或 DNS；保存后可点击下方按钮主动握手拉取，或连接后自动记录。",
                color = colors.textMuted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (redirectGateway) {
            val isAlreadyGlobal = routeMode == VpnRouteMode.Global
            MihomoInlineBanner(
                text = if (isAlreadyGlobal) {
                    "服务端推送了全局网关重定向（redirect-gateway），当前已处于「全局接管」模式。"
                } else {
                    "服务端推送了全局网关重定向（redirect-gateway）；为保护常规上网已保持当前分流模式，可按需手动切换全局。"
                },
                tone = SemanticTone.Amber,
                icon = MihomoIcons.AlertCircle,
                actionLabel = if (isAlreadyGlobal) null else "一键切全局",
                onAction = if (isAlreadyGlobal) null else onSwitchToGlobal,
                maxLines = 3,
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        CompactSwitchRow(
            title = "自动生效服务端推送路由",
            subtitle = "握手捕获到推送网段后自动并入分流表（手动排除路由始终优先生效）",
            checked = routing.acceptPushedRoutes,
            onCheckedChange = onToggleAcceptPushedRoutes,
        )
        Spacer(modifier = Modifier.height(8.dp))
        CompactSwitchRow(
            title = "自动生效服务端推送 DNS",
            subtitle = "自动使用服务端推送的 DNS 服务器执行隧道内远程解析",
            checked = routing.acceptPushedDns,
            onCheckedChange = onToggleAcceptPushedDns,
        )

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MihomoButton(
                text = if (syncingPush) "拉取中..." else "拉取推送路由",
                onClick = onSyncPushedRoutes,
                variant = MihomoButtonVariant.Primary,
                leadingIcon = MihomoIcons.RefreshCw,
                enabled = isSavedProfile && !syncingPush,
                loading = syncingPush,
                compact = true,
                modifier = Modifier.weight(1f),
            )
            MihomoButton(
                text = "转为手动静态路由",
                onClick = onPromotePushedRoutes,
                variant = MihomoButtonVariant.Secondary,
                enabled = pushedRoutes.isNotEmpty() || pushedDns.isNotEmpty(),
                compact = true,
                modifier = Modifier.weight(1f),
            )
        }

        if (!isSavedProfile) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "请先点击右上角「保存」创建隧道，随后即可立即拉取服务端推送路由。",
                color = colors.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
}

@Composable
private fun StaticRouteItemRow(
    route: VPNStaticRoute,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleAction: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val actionEnum = VpnMeta.normalizeRouteAction(route.action)
    val rowShape = RoundedCornerShape(8.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(colors.insetBg, rowShape)
            .border(1.dp, colors.border, rowShape)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .alpha(if (route.enabled) 1f else 0.5f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .clickable(role = Role.Button, onClick = onToggleAction),
                ) {
                    MihomoBadge(
                        text = actionEnum.shortLabel,
                        tone = actionEnum.tone,
                    )
                }
                Text(
                    text = route.cidr,
                    color = colors.textPrimary,
                    style = MihomoTextStyles.monoCode.copy(fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (route.note.isNotBlank()) {
                Text(
                    text = route.note,
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        MihomoSwitch(
            checked = route.enabled,
            onCheckedChange = onToggleEnabled,
        )
        MihomoIconButton(
            icon = MihomoIcons.Trash2,
            contentDescription = "删除静态路由",
            onClick = onDelete,
            tone = SemanticTone.Rose,
            size = 28.dp,
            iconSize = 13.dp,
        )
    }
}

@Composable
private fun ReadOnlyMonoTag(
    text: String,
    tone: SemanticTone,
) {
    val toneColors = tone.resolveColors()
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(toneColors.background, shape)
            .border(1.dp, toneColors.border, shape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            color = toneColors.foreground,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}
