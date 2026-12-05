package com.mihomoturbo.phone.ui.subscriptions

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import com.mihomoturbo.phone.core.SubscriptionSource
import com.mihomoturbo.phone.core.SubscriptionTemplateSummary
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
import com.mihomoturbo.phone.ui.components.resolveColors
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SubscriptionTab(val label: String) {
    SOURCES("订阅列表"),
    IMPORT("导入订阅"),
    STRATEGY("分组策略"),
}

private val SubscriptionTabOptions: List<SegmentOption<SubscriptionTab>> = SubscriptionTab.entries.map { tab ->
    SegmentOption(tab, tab.label)
}

private enum class SubImportTab(
    val label: String,
    val icon: ImageVector,
) {
    Url("链接", MihomoIcons.Link2),
    Text("文本", MihomoIcons.ClipboardPaste),
    File("文件", MihomoIcons.FileUp),
    Qr("扫码", MihomoIcons.QrCode),
}

/**
 * 订阅管理页：顶部固定 3 选项卡分区（订阅列表 / 导入订阅 / 分组策略），
 * 支持 URL、文本/URI/Base64、本地 YAML 文件、二维码扫码导入，以及 5 套分组策略管理与分流顺序链路预览。
 */
@Composable
fun SubscriptionsScreen(
    uiState: AppUiState,
    stateHolder: AppStateHolder,
    modifier: Modifier = Modifier,
    requestedTab: SubscriptionTab? = null,
    onConsumedRequestedTab: () -> Unit = {},
) {
    val context = LocalContext.current
    val colors = MihomoTheme.colors
    val scope = rememberCoroutineScope()

    var selectedTabName by rememberSaveable { mutableStateOf(SubscriptionTab.SOURCES.name) }
    val selectedTab = remember(selectedTabName) {
        SubscriptionTab.entries.firstOrNull { it.name == selectedTabName } ?: SubscriptionTab.SOURCES
    }
    LaunchedEffect(requestedTab) {
        if (requestedTab != null) {
            selectedTabName = requestedTab.name
            onConsumedRequestedTab()
        }
    }

    var importTabName by rememberSaveable { mutableStateOf(SubImportTab.Url.name) }
    val importTab = remember(importTabName) {
        SubImportTab.entries.firstOrNull { it.name == importTabName } ?: SubImportTab.Url
    }

    var urlInput by rememberSaveable { mutableStateOf("") }
    var urlNameInput by rememberSaveable { mutableStateOf("") }
    var textNameInput by rememberSaveable { mutableStateOf("") }
    var textContentInput by rememberSaveable { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }

    var showQrScanner by remember { mutableStateOf(false) }
    var deleteConfirmTarget by remember { mutableStateOf<SubscriptionSource?>(null) }

    val sourcesListState = rememberLazyListState()
    val importScrollState = rememberScrollState()
    val strategyScrollState = rememberScrollState()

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
                onResult = { result ->
                    submitting = false
                    if (result.isSuccess) {
                        selectedTabName = SubscriptionTab.SOURCES.name
                    }
                },
            )
        }
    }

    val isBusy = submitting || uiState.busyAction != null
    val groupStrategy = normalizeGroupStrategy(uiState.config.groupStrategy)
    val selectedTemplateId = uiState.config.groupTemplateSourceId
    val urlSubCount = remember(uiState.subscriptions) {
        uiState.subscriptions.count { it.type == "url" }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 顶部固定 3 等宽选项卡栏（对齐设置页与诊断页固定顶栏风格）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.barBg)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            MihomoSegmentedControl(
                options = SubscriptionTabOptions,
                selectedValue = selectedTab,
                onSelect = { selectedTabName = it.name },
                equalWidth = true,
                compact = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        MihomoHairlineDivider()

        // 各选项卡独立滚动区（无 rootBg 遮挡，自然透出全局光学光场）
        when (selectedTab) {
            SubscriptionTab.SOURCES -> {
                SubscriptionSourcesTab(
                    uiState = uiState,
                    listState = sourcesListState,
                    isBusy = isBusy,
                    urlSubCount = urlSubCount,
                    groupStrategy = groupStrategy,
                    refreshingAll = uiState.busyAction == "正在刷新全部订阅",
                    onRefreshAll = { stateHolder.refreshAllSubscriptions() },
                    onRefreshSource = { id -> stateHolder.refreshSubscription(id) },
                    onCopyUrl = { url ->
                        copyToClipboard(context, "订阅链接", url)
                        stateHolder.showToast("已复制订阅链接")
                    },
                    onDeleteRequest = { source -> deleteConfirmTarget = source },
                    onOpenImportTab = { selectedTabName = SubscriptionTab.IMPORT.name },
                    onOpenStrategyTab = { selectedTabName = SubscriptionTab.STRATEGY.name },
                    onOpenQrScanner = { showQrScanner = true },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            }

            SubscriptionTab.IMPORT -> {
                SubscriptionImportTab(
                    scrollState = importScrollState,
                    importTab = importTab,
                    onSelectImportTab = { importTabName = it.name },
                    urlInput = urlInput,
                    onUrlInputChange = { urlInput = it },
                    urlNameInput = urlNameInput,
                    onUrlNameInputChange = { urlNameInput = it },
                    textNameInput = textNameInput,
                    onTextNameInputChange = { textNameInput = it },
                    textContentInput = textContentInput,
                    onTextContentInputChange = { textContentInput = it },
                    isBusy = isBusy,
                    submitting = submitting,
                    busyAction = uiState.busyAction,
                    onPasteUrl = {
                        val clip = readClipboard(context)
                        if (!clip.isNullOrBlank()) {
                            urlInput = clip.trim()
                        } else {
                            stateHolder.showToast("剪贴板暂无内容", isError = true)
                        }
                    },
                    onSubmitUrl = {
                        val cleanUrl = urlInput.trim()
                        if (cleanUrl.isEmpty()) {
                            stateHolder.showToast("请输入有效的订阅链接", isError = true)
                            return@SubscriptionImportTab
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
                                    selectedTabName = SubscriptionTab.SOURCES.name
                                }
                            },
                        )
                    },
                    onPasteText = {
                        val clip = readClipboard(context)
                        if (!clip.isNullOrBlank()) {
                            textContentInput = clip
                        } else {
                            stateHolder.showToast("剪贴板暂无文本内容", isError = true)
                        }
                    },
                    onSubmitText = {
                        val content = textContentInput.trim()
                        if (content.isEmpty()) {
                            stateHolder.showToast("请先输入或粘贴节点内容", isError = true)
                            return@SubscriptionImportTab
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
                                    selectedTabName = SubscriptionTab.SOURCES.name
                                }
                            },
                        )
                    },
                    onPickLocalFile = { openYamlLauncher.launch(arrayOf("*/*")) },
                    onOpenQrScanner = { showQrScanner = true },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            }

            SubscriptionTab.STRATEGY -> {
                SubscriptionStrategyTab(
                    scrollState = strategyScrollState,
                    groupStrategy = groupStrategy,
                    selectedTemplateId = selectedTemplateId,
                    templates = uiState.subTemplates,
                    geoReady = uiState.geoStatus.ready,
                    isBusy = isBusy,
                    onSelectStrategy = { nextStrategy ->
                        if (nextStrategy != groupStrategy) {
                            val defaultTemplateId = if (nextStrategy == GROUP_STRATEGY_SUBSCRIPTION) {
                                selectedTemplateId.ifBlank { uiState.subTemplates.firstOrNull()?.sourceId.orEmpty() }
                            } else {
                                ""
                            }
                            stateHolder.setGroupStrategy(nextStrategy, defaultTemplateId)
                        }
                    },
                    onSelectTemplate = { sourceId ->
                        stateHolder.setGroupStrategy(GROUP_STRATEGY_SUBSCRIPTION, sourceId)
                    },
                    onOpenImportTab = { selectedTabName = SubscriptionTab.IMPORT.name },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            }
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
                            onResult = { result ->
                                submitting = false
                                if (result.isSuccess) {
                                    selectedTabName = SubscriptionTab.SOURCES.name
                                }
                            },
                        )
                    } else {
                        stateHolder.importSubscriptionText(
                            content = trimmed,
                            name = "扫码导入",
                            onResult = { result ->
                                submitting = false
                                if (result.isSuccess) {
                                    selectedTabName = SubscriptionTab.SOURCES.name
                                }
                            },
                        )
                    }
                },
                onClose = { showQrScanner = false },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubscriptionSourcesTab(
    uiState: AppUiState,
    listState: LazyListState,
    isBusy: Boolean,
    urlSubCount: Int,
    groupStrategy: String,
    refreshingAll: Boolean,
    onRefreshAll: () -> Unit,
    onRefreshSource: (String) -> Unit,
    onCopyUrl: (String) -> Unit,
    onDeleteRequest: (SubscriptionSource) -> Unit,
    onOpenImportTab: () -> Unit,
    onOpenStrategyTab: () -> Unit,
    onOpenQrScanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 顶部概览与快捷刷新/扫码条
        item(key = "sub_overview_card") {
            MihomoSurfaceCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "订阅概览",
                        color = colors.textPrimary,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )

                    MihomoIconButton(
                        icon = MihomoIcons.QrCode,
                        contentDescription = "扫码导入",
                        onClick = onOpenQrScanner,
                        enabled = !isBusy,
                        size = 32.dp,
                        iconSize = 15.dp,
                    )

                    MihomoButton(
                        text = "全部刷新",
                        onClick = onRefreshAll,
                        variant = MihomoButtonVariant.Secondary,
                        leadingIcon = MihomoIcons.RefreshCw,
                        enabled = !isBusy && urlSubCount > 0,
                        loading = refreshingAll,
                        compact = true,
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "${uiState.subscriptions.size} 个订阅源",
                        color = colors.textSecondary,
                        style = MihomoTextStyles.tabularSmall,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                    Text(
                        text = "·",
                        color = colors.textMuted,
                        style = MihomoTextStyles.tabularSmall,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                    Text(
                        text = "${uiState.totalNodeCount} 个有效节点",
                        color = colors.textSecondary,
                        style = MihomoTextStyles.tabularSmall,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                    if (uiState.dedupRemovedCount > 0) {
                        MihomoBadge(
                            text = "已去重 ${uiState.dedupRemovedCount}",
                            tone = SemanticTone.Emerald,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                    val strategySpec = groupStrategySpecOf(groupStrategy)
                    MihomoBadge(
                        text = strategySpec.shortLabel,
                        tone = strategySpec.badgeTone,
                        showDot = true,
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .clip(RoundedCornerShape(5.dp))
                            .clickable(role = Role.Button, onClick = onOpenStrategyTab),
                    )
                }
            }
        }

        if (uiState.subscriptions.isEmpty()) {
            item(key = "sub_empty") {
                MihomoEmptyState(
                    title = "尚未导入任何订阅",
                    description = "支持机场链接、剪贴板节点文本、本地 YAML 文件或二维码扫码导入，多源节点自动指纹去重",
                    icon = MihomoIcons.Layers,
                    actionLabel = "前往导入订阅",
                    actionIcon = MihomoIcons.Plus,
                    onAction = onOpenImportTab,
                )
            }
        } else {
            item(key = "sub_list_header") {
                MihomoSectionHeader(
                    title = "已导入订阅源（${uiState.subscriptions.size}）",
                    subtitle = "自动对多订阅重复节点执行指纹去重",
                    trailing = {
                        MihomoButton(
                            text = "导入",
                            onClick = onOpenImportTab,
                            variant = MihomoButtonVariant.Ghost,
                            leadingIcon = MihomoIcons.Plus,
                            compact = true,
                        )
                    },
                )
            }

            items(
                items = uiState.subscriptions,
                key = { it.id },
            ) { sub ->
                SubscriptionSourceCard(
                    source = sub,
                    busy = isBusy,
                    onRefresh = { onRefreshSource(sub.id) },
                    onCopyUrl = { onCopyUrl(sub.url) },
                    onDelete = { onDeleteRequest(sub) },
                )
            }
        }

        item(key = "sub_bottom_spacer") {
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SubscriptionImportTab(
    scrollState: ScrollState,
    importTab: SubImportTab,
    onSelectImportTab: (SubImportTab) -> Unit,
    urlInput: String,
    onUrlInputChange: (String) -> Unit,
    urlNameInput: String,
    onUrlNameInputChange: (String) -> Unit,
    textNameInput: String,
    onTextNameInputChange: (String) -> Unit,
    textContentInput: String,
    onTextContentInputChange: (String) -> Unit,
    isBusy: Boolean,
    submitting: Boolean,
    busyAction: String?,
    onPasteUrl: () -> Unit,
    onSubmitUrl: () -> Unit,
    onPasteText: () -> Unit,
    onSubmitText: () -> Unit,
    onPickLocalFile: () -> Unit,
    onOpenQrScanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 4 种导入方式图标瓷砖切换栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SubImportTab.entries.forEach { method ->
                ImportMethodTile(
                    icon = method.icon,
                    label = method.label,
                    selected = method == importTab,
                    onClick = { onSelectImportTab(method) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // 当前方式主表单卡片
        MihomoSurfaceCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
        ) {
            when (importTab) {
                SubImportTab.Url -> {
                    MihomoSectionHeader(
                        title = "订阅链接导入",
                        subtitle = "拉取远程 Clash / Mihomo YAML 或 Base64 订阅链接",
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MihomoTextField(
                            value = urlInput,
                            onValueChange = onUrlInputChange,
                            label = "订阅链接（URL）",
                            placeholder = "https://example.com/sub?token=...",
                            monospace = true,
                            trailingContent = {
                                if (urlInput.isNotEmpty()) {
                                    MihomoIconButton(
                                        icon = MihomoIcons.Close,
                                        contentDescription = "清空链接",
                                        onClick = { onUrlInputChange("") },
                                        size = 26.dp,
                                        iconSize = 13.dp,
                                    )
                                }
                                MihomoIconButton(
                                    icon = MihomoIcons.ClipboardPaste,
                                    contentDescription = "粘贴剪贴板链接",
                                    onClick = onPasteUrl,
                                    size = 26.dp,
                                    iconSize = 14.dp,
                                )
                            },
                        )
                        MihomoTextField(
                            value = urlNameInput,
                            onValueChange = onUrlNameInputChange,
                            label = "订阅名称（可选）",
                            placeholder = "留空自动从响应头或域名识别",
                        )
                        MihomoButton(
                            text = "拉取并导入",
                            onClick = onSubmitUrl,
                            variant = MihomoButtonVariant.Primary,
                            leadingIcon = MihomoIcons.Link2,
                            enabled = !isBusy && urlInput.isNotBlank(),
                            loading = submitting || busyAction == "正在拉取订阅链接",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                SubImportTab.Text -> {
                    MihomoSectionHeader(
                        title = "文本与节点链接导入",
                        subtitle = "粘贴多协议 URI 链接、Base64 内容或完整 Clash YAML",
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MihomoTextField(
                            value = textNameInput,
                            onValueChange = onTextNameInputChange,
                            label = "订阅名称（可选）",
                            placeholder = "例如 剪贴板导入节点",
                        )
                        MihomoTextField(
                            value = textContentInput,
                            onValueChange = onTextContentInputChange,
                            label = "节点文本 / YAML / Base64",
                            placeholder = "粘贴 vless:// / hysteria2:// / ss:// / trojan:// 链接或完整 Clash YAML...",
                            singleLine = false,
                            minLines = 6,
                            maxLines = 10,
                            monospace = true,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MihomoButton(
                                text = "粘贴剪贴板",
                                onClick = onPasteText,
                                variant = MihomoButtonVariant.Secondary,
                                leadingIcon = MihomoIcons.ClipboardPaste,
                                compact = true,
                                modifier = Modifier.weight(1f),
                            )
                            MihomoButton(
                                text = "解析并导入",
                                onClick = onSubmitText,
                                variant = MihomoButtonVariant.Primary,
                                leadingIcon = MihomoIcons.Plus,
                                enabled = !isBusy && textContentInput.isNotBlank(),
                                loading = submitting || busyAction == "正在解析订阅内容",
                                compact = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                SubImportTab.File -> {
                    MihomoSectionHeader(
                        title = "本地配置文件导入",
                        subtitle = "从手机存储选择 YAML 配置或纯节点文本文件",
                    )
                    Spacer(modifier = Modifier.height(12.dp))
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
                            onClick = onPickLocalFile,
                            variant = MihomoButtonVariant.Primary,
                            leadingIcon = MihomoIcons.FileUp,
                            enabled = !isBusy,
                            loading = submitting,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                SubImportTab.Qr -> {
                    MihomoSectionHeader(
                        title = "二维码扫码导入",
                        subtitle = "支持相机实时扫码与相册图片识别",
                    )
                    Spacer(modifier = Modifier.height(12.dp))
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
                            onClick = onOpenQrScanner,
                            variant = MihomoButtonVariant.Primary,
                            leadingIcon = MihomoIcons.QrCode,
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        // 轻量协议兼容性说明条
        MihomoInlineBanner(
            text = "兼容 Clash / Mihomo YAML、Base64、proxy-providers 及常见多协议节点链接，导入成功后自动指纹去重并展示于「订阅列表」。",
            tone = SemanticTone.Neutral,
            icon = MihomoIcons.Info,
            maxLines = 3,
        )

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun ImportMethodTile(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(10.dp)
    val bgColor by animateColorAsState(
        targetValue = if (selected) colors.accentBg else colors.cardBg,
        animationSpec = tween(durationMillis = 140),
        label = "importTileBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) colors.accentBorder else colors.cardSpecularBorder,
        animationSpec = tween(durationMillis = 140),
        label = "importTileBorder",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) colors.accent else colors.textSecondary,
        animationSpec = tween(durationMillis = 140),
        label = "importTileContent",
    )

    Column(
        modifier = modifier
            .height(56.dp)
            .clip(shape)
            .background(bgColor, shape)
            .border(1.dp, borderColor, shape)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = label,
            color = contentColor,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubscriptionStrategyTab(
    scrollState: ScrollState,
    groupStrategy: String,
    selectedTemplateId: String,
    templates: List<SubscriptionTemplateSummary>,
    geoReady: Boolean,
    isBusy: Boolean,
    onSelectStrategy: (String) -> Unit,
    onSelectTemplate: (String) -> Unit,
    onOpenImportTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MihomoTheme.colors
    val activeSpec = groupStrategySpecOf(groupStrategy)

    Column(
        modifier = modifier
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 策略模式选择卡片（5 套互补预设，内置 4 套均严格纯手动 select 防跳 IP）
        MihomoSurfaceCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
        ) {
            MihomoSectionHeader(
                title = "节点分组策略",
                subtitle = "选择代理页策略组形态与规则分流顺序（内置策略全员纯手动 select 防跳 IP）",
            )
            Spacer(modifier = Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AllGroupStrategySpecs.forEach { spec ->
                    val isSub = spec.id == GROUP_STRATEGY_SUBSCRIPTION
                    val badgeText = if (isSub) {
                        if (templates.isEmpty()) "待导入模板" else "模板 ${templates.size}"
                    } else {
                        spec.badgeText
                    }
                    val badgeTone = if (isSub) {
                        if (templates.isEmpty()) SemanticTone.Neutral else SemanticTone.Accent
                    } else {
                        spec.badgeTone
                    }
                    StrategyOptionCard(
                        title = spec.title,
                        badgeText = badgeText,
                        badgeTone = badgeTone,
                        description = spec.description,
                        selected = activeSpec.id == spec.id,
                        enabled = !isBusy,
                        onClick = { onSelectStrategy(spec.id) },
                    )
                }
            }
        }

        // 当前策略详情预览或订阅模板选择
        if (activeSpec.id != GROUP_STRATEGY_SUBSCRIPTION) {
            // 1. 分流匹配顺序链路卡片
            MihomoSurfaceCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
            ) {
                MihomoSectionHeader(
                    title = "分流匹配顺序",
                    subtitle = "连接按以下优先级自上而下依次判定",
                    trailing = {
                        MihomoBadge(
                            text = activeSpec.shortLabel,
                            tone = activeSpec.badgeTone,
                            showDot = true,
                        )
                    },
                )
                Spacer(modifier = Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    activeSpec.routingSteps.forEachIndexed { idx, step ->
                        RoutingStepRow(
                            step = step,
                            isLast = idx == activeSpec.routingSteps.lastIndex,
                        )
                    }
                }

                if (activeSpec.usesGeoIP && !geoReady) {
                    Spacer(modifier = Modifier.height(10.dp))
                    MihomoInlineBanner(
                        text = "当前离线 GeoIP 数据库未就绪，中国 IP (GEOIP,CN) 自动直连暂未生效，请在「设置 -> 内核」联网更新或导入 Country.mmdb。",
                        tone = SemanticTone.Amber,
                        icon = MihomoIcons.AlertCircle,
                        maxLines = 3,
                    )
                }
            }

            // 2. 纯手动策略组结构预览卡片
            MihomoSurfaceCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
            ) {
                MihomoSectionHeader(
                    title = "生成的纯手动策略组",
                    subtitle = "全部采用手动 select，保障单会话出口 IP 稳定一致",
                )
                Spacer(modifier = Modifier.height(10.dp))

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    activeSpec.groupBadges.forEach { spec ->
                        MihomoBadge(
                            text = spec.label,
                            tone = spec.tone,
                            showDot = true,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                MihomoInlineBanner(
                    text = "导入或刷新订阅后自动按中文地区归类节点；若已启用 VPN 隧道，将自动前置注入内网分流与「VPN 出口」。",
                    tone = SemanticTone.Emerald,
                    icon = MihomoIcons.Shield,
                    maxLines = 3,
                )
            }
        } else {
            MihomoSurfaceCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
            ) {
                MihomoSectionHeader(
                    title = "生效的订阅模板",
                    subtitle = "选择用于生成代理策略组与分流规则的 YAML 模板",
                )
                Spacer(modifier = Modifier.height(10.dp))

                if (templates.isEmpty()) {
                    MihomoInlineBanner(
                        text = "当前暂无可用订阅策略模板，请先导入或刷新 Clash/Mihomo YAML 格式订阅，暂自动回退至智能分流。",
                        tone = SemanticTone.Amber,
                        icon = MihomoIcons.AlertCircle,
                        actionLabel = "去导入",
                        onAction = onOpenImportTab,
                        maxLines = 3,
                    )
                } else {
                    val activeTemplateId = selectedTemplateId.ifBlank {
                        templates.first().sourceId
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        templates.forEach { tpl ->
                            val selected = tpl.sourceId == activeTemplateId
                            val rowShape = RoundedCornerShape(8.dp)
                            val updatedText = formatIsoTimeCompact(tpl.updatedAt)
                            val metaLine = buildString {
                                append("${tpl.groupCount} 个策略组 · ${tpl.ruleCount} 条规则")
                                if (updatedText.isNotEmpty()) {
                                    append(" · $updatedText")
                                }
                            }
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
                                            onSelectTemplate(tpl.sourceId)
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SelectionRadioDot(selected = selected)
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = tpl.sourceName.ifBlank { "订阅模板" },
                                        color = colors.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = metaLine,
                                        color = colors.textMuted,
                                        style = MihomoTextStyles.tabularSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun RoutingStepRow(
    step: RoutingFlowStep,
    isLast: Boolean,
) {
    val colors = MihomoTheme.colors
    val stepShape = RoundedCornerShape(8.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(stepShape)
            .background(colors.insetBg, stepShape)
            .border(1.dp, colors.border, stepShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .padding(top = 1.dp)
                .size(20.dp)
                .clip(CircleShape)
                .background(if (isLast) colors.accentBg else colors.cardBg)
                .border(
                    1.dp,
                    if (isLast) colors.accentBorder else colors.borderStrong,
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = step.stepNumber.toString(),
                color = if (isLast) colors.accent else colors.textSecondary,
                style = MihomoTextStyles.tabularSmall.copy(
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = step.title,
                    color = colors.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                MihomoBadge(
                    text = step.actionLabel,
                    tone = step.actionTone,
                )
            }
            Text(
                text = step.detail,
                color = colors.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
}

@Composable
private fun StrategyOptionCard(
    title: String,
    badgeText: String,
    badgeTone: SemanticTone,
    description: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(9.dp)
    val bgColor = if (selected) colors.rowSelected else colors.insetBg
    val borderColor = if (selected) colors.accentBorder else colors.border

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgColor, shape)
            .border(1.dp, borderColor, shape)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .alpha(if (enabled) 1f else 0.6f),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(modifier = Modifier.padding(top = 2.dp)) {
            SelectionRadioDot(selected = selected)
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    color = colors.textPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                MihomoBadge(text = badgeText, tone = badgeTone)
            }
            Text(
                text = description,
                color = colors.textMuted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
private fun SelectionRadioDot(selected: Boolean) {
    val colors = MihomoTheme.colors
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubscriptionSourceCard(
    source: SubscriptionSource,
    busy: Boolean,
    onRefresh: () -> Unit,
    onCopyUrl: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = MihomoTheme.colors
    val normalizedType = source.type.lowercase()
    val (typeLabel, typeTone, typeIcon) = when (normalizedType) {
        "url" -> Triple("链接", SemanticTone.Accent, MihomoIcons.Link2)
        "file" -> Triple("文件", SemanticTone.Emerald, MihomoIcons.FileUp)
        else -> Triple("文本", SemanticTone.Violet, MihomoIcons.Layers)
    }
    val typeToneColors = typeTone.resolveColors()
    val dedupCount = (source.rawNodeCount - source.nodeCount).coerceAtLeast(0)
    val iconShape = RoundedCornerShape(8.dp)

    MihomoSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(iconShape)
                    .background(typeToneColors.background, iconShape)
                    .border(1.dp, typeToneColors.border, iconShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = typeIcon,
                    contentDescription = null,
                    tint = typeToneColors.foreground,
                    modifier = Modifier.size(16.dp),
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

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "${source.nodeCount} 节点",
                color = colors.textSecondary,
                style = MihomoTextStyles.tabularSmall,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
            if (dedupCount > 0) {
                Text(
                    text = "去重 $dedupCount",
                    color = colors.emerald,
                    style = MihomoTextStyles.tabularSmall,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
            }
            val formattedTime = formatIsoTimeCompact(source.lastUpdated)
            if (formattedTime.isNotEmpty()) {
                Text(
                    text = "更新于 $formattedTime",
                    color = colors.textMuted,
                    style = MihomoTextStyles.tabularSmall,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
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
            if (normalizedType == "url") {
                MihomoButton(
                    text = "刷新订阅",
                    onClick = onRefresh,
                    variant = MihomoButtonVariant.Secondary,
                    leadingIcon = MihomoIcons.RefreshCw,
                    enabled = !busy,
                    compact = true,
                    modifier = Modifier.weight(1f),
                )
                if (source.url.isNotBlank()) {
                    MihomoIconButton(
                        icon = MihomoIcons.Copy,
                        contentDescription = "复制订阅链接",
                        onClick = onCopyUrl,
                        enabled = !busy,
                        size = 32.dp,
                        iconSize = 14.dp,
                    )
                }
            } else {
                Text(
                    text = if (normalizedType == "file") "本地配置文件源" else "本地文本导入源",
                    color = colors.textMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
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

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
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
