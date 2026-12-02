package com.mihomoturbo.phone.ui.subscriptions

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mihomoturbo.phone.core.SubscriptionSource
import com.mihomoturbo.phone.data.AppStateHolder
import com.mihomoturbo.phone.data.AppUiState
import com.mihomoturbo.phone.ui.components.MihomoBadge
import com.mihomoturbo.phone.ui.components.MihomoButton
import com.mihomoturbo.phone.ui.components.MihomoButtonVariant
import com.mihomoturbo.phone.ui.components.MihomoEmptyState
import com.mihomoturbo.phone.ui.components.MihomoHairlineDivider
import com.mihomoturbo.phone.ui.components.MihomoIconButton
import com.mihomoturbo.phone.ui.components.MihomoInlineBanner
import com.mihomoturbo.phone.ui.components.MihomoSectionHeader
import com.mihomoturbo.phone.ui.components.MihomoSegmentedControl
import com.mihomoturbo.phone.ui.components.MihomoSurfaceCard
import com.mihomoturbo.phone.ui.components.MihomoTextField
import com.mihomoturbo.phone.ui.components.SegmentOption
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SubImportTab {
    Url,
    Text,
    File,
    Qr,
}

private val SubImportTabOptions: List<SegmentOption<SubImportTab>> = listOf(
    SegmentOption(SubImportTab.Url, "链接"),
    SegmentOption(SubImportTab.Text, "文本"),
    SegmentOption(SubImportTab.File, "文件"),
    SegmentOption(SubImportTab.Qr, "扫码"),
)

private val GroupStrategyOptions: List<SegmentOption<String>> = listOf(
    SegmentOption("smart", "智能纯手动分组"),
    SegmentOption("subscription", "订阅原始分组"),
)

/**
 * 订阅管理页：支持 URL、文本/URI/Base64、本地 YAML 文件、二维码扫码导入，以及分组策略切换与订阅源管理。
 */
@Composable
fun SubscriptionsScreen(
    uiState: AppUiState,
    stateHolder: AppStateHolder,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MihomoTheme.colors
    val scope = rememberCoroutineScope()

    var importTab by remember { mutableStateOf(SubImportTab.Url) }
    var urlInput by remember { mutableStateOf("") }
    var urlNameInput by remember { mutableStateOf("") }
    var textNameInput by remember { mutableStateOf("") }
    var textContentInput by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }

    var showQrScanner by remember { mutableStateOf(false) }
    var deleteConfirmTarget by remember { mutableStateOf<SubscriptionSource?>(null) }

    val openYamlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            submitting = true
            val loaded = withContext(Dispatchers.IO) { readSubscriptionFile(context, uri) }
            if (loaded == null) {
                submitting = false
                stateHolder.showToast("无法读取所选本地配置文件", isError = true)
                return@launch
            }
            val (fileName, content) = loaded
            val derivedName = fileName
                .substringBeforeLast('.')
                .trim()
                .ifBlank { "本地配置文件" }
            stateHolder.importSubscriptionText(
                content = content,
                name = derivedName,
                onResult = {
                    submitting = false
                },
            )
        }
    }

    val isBusy = submitting || uiState.busyAction != null
    val groupStrategy = if (uiState.config.groupStrategy == "subscription") "subscription" else "smart"
    val selectedTemplateId = uiState.config.groupTemplateSourceId
    val urlSubCount = remember(uiState.subscriptions) {
        uiState.subscriptions.count { it.type == "url" }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(colors.rootBg),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 顶部概览与全量刷新条
        item(key = "sub_header") {
            MihomoSurfaceCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "订阅管理",
                            color = colors.textPrimary,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "${uiState.subscriptions.size} 个订阅源",
                                color = colors.textMuted,
                                style = MihomoTextStyles.tabularSmall,
                            )
                            Text(
                                text = "${uiState.totalNodeCount} 个有效节点",
                                color = colors.textMuted,
                                style = MihomoTextStyles.tabularSmall,
                            )
                            if (uiState.dedupRemovedCount > 0) {
                                MihomoBadge(
                                    text = "已去重 ${uiState.dedupRemovedCount}",
                                    tone = SemanticTone.Emerald,
                                )
                            }
                        }
                    }

                    MihomoButton(
                        text = "全部刷新",
                        onClick = { stateHolder.refreshAllSubscriptions() },
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.RefreshCw,
                        enabled = !isBusy && urlSubCount > 0,
                        loading = uiState.busyAction == "正在刷新全部订阅",
                        compact = true,
                    )
                }
            }
        }

        // 导入订阅卡片（4 种方式切换）
        item(key = "sub_import_card") {
            MihomoSurfaceCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
            ) {
                MihomoSectionHeader(
                    title = "导入订阅或节点",
                    subtitle = "支持 Clash / Mihomo YAML、Base64 订阅及多协议节点链接",
                )
                Spacer(modifier = Modifier.height(10.dp))

                MihomoSegmentedControl(
                    options = SubImportTabOptions,
                    selectedValue = importTab,
                    onSelect = { importTab = it },
                    equalWidth = true,
                    compact = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(12.dp))

                when (importTab) {
                    SubImportTab.Url -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            MihomoTextField(
                                value = urlInput,
                                onValueChange = { urlInput = it },
                                label = "订阅链接（URL）",
                                placeholder = "https://example.com/sub?token=...",
                                monospace = true,
                                trailingContent = {
                                    MihomoIconButton(
                                        icon = MihomoIcons.ClipboardPaste,
                                        contentDescription = "粘贴剪贴板链接",
                                        onClick = {
                                            val clip = readClipboard(context)
                                            if (!clip.isNullOrBlank()) {
                                                urlInput = clip.trim()
                                            } else {
                                                stateHolder.showToast("剪贴板暂无内容", isError = true)
                                            }
                                        },
                                        size = 26.dp,
                                        iconSize = 14.dp,
                                    )
                                },
                            )
                            MihomoTextField(
                                value = urlNameInput,
                                onValueChange = { urlNameInput = it },
                                label = "订阅名称（可选）",
                                placeholder = "留空自动从响应头或域名识别",
                            )
                            MihomoButton(
                                text = "拉取并导入",
                                onClick = {
                                    val cleanUrl = urlInput.trim()
                                    if (cleanUrl.isEmpty()) {
                                        stateHolder.showToast("请输入有效的订阅链接", isError = true)
                                        return@MihomoButton
                                    }
                                    submitting = true
                                    stateHolder.importSubscriptionUrl(
                                        url = cleanUrl,
                                        name = urlNameInput.trim(),
                                        onResult = { result ->
                                            submitting = false
                                            if (result.isSuccess) {
                                                urlInput = ""
                                                urlNameInput = ""
                                            }
                                        },
                                    )
                                },
                                variant = MihomoButtonVariant.Primary,
                                leadingIcon = MihomoIcons.Link2,
                                enabled = !isBusy && urlInput.isNotBlank(),
                                loading = submitting || uiState.busyAction == "正在拉取订阅链接",
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    SubImportTab.Text -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            MihomoTextField(
                                value = textNameInput,
                                onValueChange = { textNameInput = it },
                                label = "订阅名称（可选）",
                                placeholder = "例如 剪贴板导入节点",
                            )
                            MihomoTextField(
                                value = textContentInput,
                                onValueChange = { textContentInput = it },
                                label = "节点文本 / YAML / Base64",
                                placeholder = "粘贴 vless:// / hysteria2:// / ss:// / trojan:// 链接或完整 Clash YAML...",
                                singleLine = false,
                                minLines = 4,
                                maxLines = 8,
                                monospace = true,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                MihomoButton(
                                    text = "粘贴剪贴板",
                                    onClick = {
                                        val clip = readClipboard(context)
                                        if (!clip.isNullOrBlank()) {
                                            textContentInput = clip
                                        } else {
                                            stateHolder.showToast("剪贴板暂无文本内容", isError = true)
                                        }
                                    },
                                    variant = MihomoButtonVariant.Secondary,
                                    leadingIcon = MihomoIcons.ClipboardPaste,
                                    compact = true,
                                    modifier = Modifier.weight(1f),
                                )
                                MihomoButton(
                                    text = "解析并导入",
                                    onClick = {
                                        val content = textContentInput.trim()
                                        if (content.isEmpty()) {
                                            stateHolder.showToast("请先输入或粘贴节点内容", isError = true)
                                            return@MihomoButton
                                        }
                                        submitting = true
                                        stateHolder.importSubscriptionText(
                                            content = content,
                                            name = textNameInput.trim(),
                                            onResult = { result ->
                                                submitting = false
                                                if (result.isSuccess) {
                                                    textNameInput = ""
                                                    textContentInput = ""
                                                }
                                            },
                                        )
                                    },
                                    variant = MihomoButtonVariant.Primary,
                                    leadingIcon = MihomoIcons.Plus,
                                    enabled = !isBusy && textContentInput.isNotBlank(),
                                    loading = submitting || uiState.busyAction == "正在解析订阅内容",
                                    compact = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }

                    SubImportTab.File -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MihomoInlineBanner(
                                text = "支持从手机存储选择 Clash/Mihomo .yaml / .yml 配置文件或纯节点 .txt 文本，导入后自动解析去重并提取策略模板。",
                                tone = SemanticTone.Neutral,
                                icon = MihomoIcons.Info,
                                maxLines = 3,
                            )
                            MihomoButton(
                                text = "选择本地 YAML / 文本文件",
                                onClick = { openYamlLauncher.launch(arrayOf("*/*")) },
                                variant = MihomoButtonVariant.Primary,
                                leadingIcon = MihomoIcons.FileUp,
                                enabled = !isBusy,
                                loading = submitting,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    SubImportTab.Qr -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MihomoInlineBanner(
                                text = "支持扫描机场订阅 URL 二维码或单节点 URI 二维码（vless / vmess / hy2 / ss / trojan 等），同时支持从相册选图识别。",
                                tone = SemanticTone.Accent,
                                icon = MihomoIcons.QrCode,
                                maxLines = 3,
                            )
                            MihomoButton(
                                text = "打开扫一扫",
                                onClick = { showQrScanner = true },
                                variant = MihomoButtonVariant.Primary,
                                leadingIcon = MihomoIcons.QrCode,
                                enabled = !isBusy,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }

        // 分组策略卡片
        item(key = "sub_strategy_card") {
            MihomoSurfaceCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
            ) {
                MihomoSectionHeader(
                    title = "节点分组策略",
                    subtitle = "控制代理页策略组与分流规则的编译方式",
                )
                Spacer(modifier = Modifier.height(10.dp))

                MihomoSegmentedControl(
                    options = GroupStrategyOptions,
                    selectedValue = groupStrategy,
                    onSelect = { nextStrategy ->
                        if (nextStrategy != groupStrategy) {
                            val defaultTemplateId = if (nextStrategy == "subscription") {
                                selectedTemplateId.ifBlank { uiState.subTemplates.firstOrNull()?.sourceId.orEmpty() }
                            } else {
                                ""
                            }
                            stateHolder.setGroupStrategy(nextStrategy, defaultTemplateId)
                        }
                    },
                    enabled = !isBusy,
                    equalWidth = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(10.dp))

                if (groupStrategy == "smart") {
                    MihomoInlineBanner(
                        text = "智能纯手动分组：自动按中文地区聚合生成纯手动 select 策略组（节点选择、VPN 出口、AI 专用、流媒体解锁等），绝不使用 url-test 自动切换，杜绝出口 IP 漂移触发风控。",
                        tone = SemanticTone.Emerald,
                        icon = MihomoIcons.Shield,
                        maxLines = 4,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MihomoInlineBanner(
                            text = "订阅原始分组：保留订阅源原有分组与离线安全规则，并自动前置注入已启用的 VPN 内网分流规则与「VPN 出口」。",
                            tone = SemanticTone.Accent,
                            icon = MihomoIcons.Layers,
                            maxLines = 3,
                        )

                        if (uiState.subTemplates.isEmpty()) {
                            MihomoInlineBanner(
                                text = "当前暂无可用订阅策略模板，请先导入或刷新 Clash/Mihomo YAML 格式订阅，暂自动回退至智能分组。",
                                tone = SemanticTone.Amber,
                                icon = MihomoIcons.AlertCircle,
                                maxLines = 3,
                            )
                        } else {
                            Text(
                                text = "选择生效的订阅模板",
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            val activeTemplateId = selectedTemplateId.ifBlank {
                                uiState.subTemplates.first().sourceId
                            }
                            uiState.subTemplates.forEach { tpl ->
                                val selected = tpl.sourceId == activeTemplateId
                                val rowShape = RoundedCornerShape(8.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(rowShape)
                                        .background(if (selected) colors.rowSelected else colors.insetBg, rowShape)
                                        .border(
                                            1.dp,
                                            if (selected) colors.accentBorder else colors.border,
                                            rowShape,
                                        )
                                        .clickable(enabled = !isBusy, role = Role.RadioButton) {
                                            if (!selected) {
                                                stateHolder.setGroupStrategy("subscription", tpl.sourceId)
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(if (selected) colors.accent else colors.cardBg)
                                            .border(
                                                1.dp,
                                                if (selected) colors.accent else colors.borderStrong,
                                                CircleShape,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (selected) {
                                            Icon(
                                                imageVector = MihomoIcons.Check,
                                                contentDescription = null,
                                                tint = colors.accentText,
                                                modifier = Modifier.size(10.dp),
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = tpl.sourceName.ifBlank { "订阅模板" },
                                            color = colors.textPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${tpl.groupCount} 个策略组 · ${tpl.ruleCount} 条规则",
                                            color = colors.textMuted,
                                            style = MihomoTextStyles.tabularSmall,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 订阅源列表分区标题
        item(key = "sub_list_header") {
            MihomoSectionHeader(
                title = "已导入订阅源（${uiState.subscriptions.size}）",
                subtitle = if (uiState.subscriptions.isEmpty()) null else "自动对多订阅重复节点执行指纹去重",
            )
        }

        if (uiState.subscriptions.isEmpty()) {
            item(key = "sub_empty") {
                MihomoEmptyState(
                    title = "尚未导入任何订阅",
                    description = "可通过上方链接拉取、剪贴板粘贴、本地 YAML 文件或二维码扫码快速添加代理节点",
                    icon = MihomoIcons.Layers,
                    actionLabel = "打开扫一扫",
                    actionIcon = MihomoIcons.QrCode,
                    onAction = { showQrScanner = true },
                )
            }
        } else {
            items(
                items = uiState.subscriptions,
                key = { it.id },
            ) { sub ->
                SubscriptionSourceCard(
                    source = sub,
                    busy = isBusy,
                    onRefresh = { stateHolder.refreshSubscription(sub.id) },
                    onDelete = { deleteConfirmTarget = sub },
                )
            }
        }

        item(key = "sub_bottom_spacer") {
            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    // 删除确认弹窗
    val pendingDelete = deleteConfirmTarget
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { deleteConfirmTarget = null },
            containerColor = colors.modalSurface,
            title = {
                Text(
                    text = "删除订阅源？",
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            text = {
                Text(
                    text = "确定要删除订阅「${pendingDelete.name.ifBlank { "未命名订阅" }}」及其包含的 ${pendingDelete.nodeCount} 个节点吗？",
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = pendingDelete.id
                        deleteConfirmTarget = null
                        stateHolder.deleteSubscription(id)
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

    // 全屏二维码扫码页覆盖
    if (showQrScanner) {
        Dialog(
            onDismissRequest = { showQrScanner = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            QrScannerScreen(
                onCodeScanned = { code ->
                    showQrScanner = false
                    val trimmed = code.trim()
                    if (trimmed.isEmpty()) return@QrScannerScreen
                    val isHttpUrl = trimmed.startsWith("http://", ignoreCase = true) ||
                        trimmed.startsWith("https://", ignoreCase = true)
                    submitting = true
                    if (isHttpUrl) {
                        stateHolder.importSubscriptionUrl(
                            url = trimmed,
                            name = "",
                            onResult = { submitting = false },
                        )
                    } else {
                        stateHolder.importSubscriptionText(
                            content = trimmed,
                            name = "扫码导入",
                            onResult = { submitting = false },
                        )
                    }
                },
                onClose = { showQrScanner = false },
            )
        }
    }
}

@Composable
private fun SubscriptionSourceCard(
    source: SubscriptionSource,
    busy: Boolean,
    onRefresh: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val (typeLabel, typeTone) = when (source.type.lowercase()) {
        "url" -> "链接" to SemanticTone.Accent
        "file" -> "文件" to SemanticTone.Emerald
        else -> "文本" to SemanticTone.Violet
    }
    val dedupCount = (source.rawNodeCount - source.nodeCount).coerceAtLeast(0)

    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = source.name.ifBlank { "未命名订阅" },
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    MihomoBadge(text = typeLabel, tone = typeTone)
                    if (source.hasTemplate) {
                        MihomoBadge(text = "含模板", tone = SemanticTone.Neutral)
                    }
                }

                if (source.url.isNotBlank()) {
                    Text(
                        text = source.url,
                        color = colors.textMuted,
                        style = MihomoTextStyles.monoCode,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "${source.nodeCount} 节点",
                    color = colors.textSecondary,
                    style = MihomoTextStyles.tabularSmall,
                )
                if (dedupCount > 0) {
                    Text(
                        text = "去重 $dedupCount",
                        color = colors.emerald,
                        style = MihomoTextStyles.tabularSmall,
                    )
                }
                val formattedTime = formatIsoTimeCompact(source.lastUpdated)
                if (formattedTime.isNotEmpty()) {
                    Text(
                        text = "更新于 $formattedTime",
                        color = colors.textMuted,
                        style = MihomoTextStyles.tabularSmall,
                    )
                }
            }
        }

        if (source.lastError.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            MihomoInlineBanner(
                text = source.lastError,
                tone = SemanticTone.Rose,
                icon = MihomoIcons.AlertCircle,
                maxLines = 2,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        MihomoHairlineDivider()
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (source.type == "url") {
                MihomoButton(
                    text = "刷新订阅",
                    onClick = onRefresh,
                    variant = MihomoButtonVariant.Secondary,
                    leadingIcon = MihomoIcons.RefreshCw,
                    enabled = !busy,
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }

            MihomoButton(
                text = "删除",
                onClick = onDelete,
                variant = MihomoButtonVariant.Danger,
                leadingIcon = MihomoIcons.Trash2,
                enabled = !busy,
                compact = true,
            )
        }
    }
}

private fun readClipboard(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = cm.primaryClip ?: return null
    if (clip.itemCount <= 0) return null
    return clip.getItemAt(0)?.coerceToText(context)?.toString()
}

private fun readSubscriptionFile(context: Context, uri: Uri): Pair<String, String>? {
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

internal fun formatIsoTimeCompact(raw: String): String {
    val clean = raw.trim()
    if (clean.isEmpty()) return ""
    // 例如 2026-12-02T14:25:10+08:00 -> 12-02 14:25
    val tIdx = clean.indexOf('T')
    if (tIdx >= 10 && clean.length >= tIdx + 6) {
        val datePart = clean.substring(5, 10)
        val timePart = clean.substring(tIdx + 1, tIdx + 6)
        return "$datePart $timePart"
    }
    return clean.take(16)
}
