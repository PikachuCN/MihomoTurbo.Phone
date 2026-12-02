package com.mihomoturbo.phone.ui.settings

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.mihomoturbo.phone.ui.components.MihomoBadge
import com.mihomoturbo.phone.ui.components.MihomoButton
import com.mihomoturbo.phone.ui.components.MihomoButtonVariant
import com.mihomoturbo.phone.ui.components.MihomoEmptyState
import com.mihomoturbo.phone.ui.components.MihomoHairlineDivider
import com.mihomoturbo.phone.ui.components.MihomoInlineBanner
import com.mihomoturbo.phone.ui.components.MihomoSearchBar
import com.mihomoturbo.phone.ui.components.MihomoSegmentedControl
import com.mihomoturbo.phone.ui.components.MihomoSurfaceCard
import com.mihomoturbo.phone.ui.components.MihomoSwitch
import com.mihomoturbo.phone.ui.components.SegmentOption
import com.mihomoturbo.phone.ui.components.SemanticTone
import com.mihomoturbo.phone.ui.icons.MihomoIcons
import com.mihomoturbo.phone.ui.theme.MihomoSkinBackdrop
import com.mihomoturbo.phone.ui.theme.MihomoTextStyles
import com.mihomoturbo.phone.ui.theme.MihomoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

private const val SELF_PACKAGE_NAME = "com.mihomoturbo.phone"

@Immutable
private data class InstalledAppItem(
    val packageName: String,
    val appName: String,
    val isSystemApp: Boolean,
)

private val PerAppModeOptions: List<SegmentOption<String>> = listOf(
    SegmentOption(value = "all", label = "全部代理"),
    SegmentOption(value = "allow", label = "仅选中走代理"),
    SegmentOption(value = "disallow", label = "绕过选中应用"),
)

private fun normalizePerAppMode(raw: String): String {
    return when (raw.trim().lowercase()) {
        "allow" -> "allow"
        "disallow" -> "disallow"
        else -> "all"
    }
}

/**
 * 分应用代理配置页（Android TUN 按包名白名单/黑名单分流，对应桌面版进程代理）。
 */
@Composable
fun PerAppProxyScreen(
    initialMode: String,
    initialPackages: Set<String>,
    onSave: (mode: String, packages: Set<String>) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MihomoTheme.colors
    val iconPx = with(LocalDensity.current) { 36.dp.roundToPx().coerceIn(48, 144) }

    SyncSettingsFullscreenDialogSystemBars(isDark = colors.isDark)

    val selfPackage = remember(context) { context.packageName.ifBlank { SELF_PACKAGE_NAME } }
    val normalizedInitialMode = remember(initialMode) { normalizePerAppMode(initialMode) }
    val sanitizedInitialPackages = remember(initialPackages, selfPackage) {
        initialPackages.filter { it.isNotBlank() && it != selfPackage && it != SELF_PACKAGE_NAME }.toSet()
    }

    var selectedMode by remember(normalizedInitialMode) { mutableStateOf(normalizedInitialMode) }
    var selectedPackages by remember(sanitizedInitialPackages) { mutableStateOf(sanitizedInitialPackages) }
    var searchQuery by remember { mutableStateOf("") }
    var showSystemApps by remember { mutableStateOf(false) }

    var loading by remember { mutableStateOf(true) }
    var installedApps by remember { mutableStateOf<List<InstalledAppItem>>(emptyList()) }
    var loadError by remember { mutableStateOf<String?>(null) }

    val iconCache = remember {
        object : LruCache<String, ImageBitmap>(140) {}
    }

    BackHandler(onBack = onBack)

    LaunchedEffect(context, selfPackage) {
        loading = true
        loadError = null
        val result = withContext(Dispatchers.IO) {
            runCatching {
                loadInstalledApps(
                    packageManager = context.packageManager,
                    excludedPackages = setOf(selfPackage, SELF_PACKAGE_NAME),
                    initialSelected = sanitizedInitialPackages,
                )
            }
        }
        result.onSuccess { apps ->
            installedApps = apps
        }.onFailure {
            loadError = "读取已安装应用列表失败，请确认应用权限后重试"
        }
        loading = false
    }

    val filteredApps by remember(installedApps, searchQuery, showSystemApps) {
        derivedStateOf {
            val q = searchQuery.trim().lowercase()
            installedApps.filter { app ->
                if (!showSystemApps && app.isSystemApp) return@filter false
                if (q.isEmpty()) return@filter true
                app.appName.lowercase().contains(q) || app.packageName.lowercase().contains(q)
            }
        }
    }

    val modeDescription = when (selectedMode) {
        "allow" -> "仅下方勾选的应用走代理隧道，其余未选中应用直连本地网络"
        "disallow" -> "下方勾选的应用将绕过代理直连，其余应用均通过代理隧道"
        else -> "全部应用流量均走代理隧道（MihomoTurbo 自身已自动排除防止回环）"
    }

    MihomoSkinBackdrop(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
        ) {
            // 顶栏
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
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.insetBg)
                            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button, onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = MihomoIcons.ChevronLeft,
                            contentDescription = "返回",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(17.dp),
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = "分应用代理",
                            color = colors.textPrimary,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "已选 ${selectedPackages.size} 项",
                            color = colors.textMuted,
                            style = MihomoTextStyles.tabularSmall,
                            maxLines = 1,
                        )
                    }

                    MihomoButton(
                        text = "保存",
                        onClick = { onSave(selectedMode, selectedPackages) },
                        variant = MihomoButtonVariant.Primary,
                        compact = true,
                    )
                }

                MihomoHairlineDivider()
            }

            // 顶部配置控制区
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MihomoSegmentedControl(
                    options = PerAppModeOptions,
                    selectedValue = selectedMode,
                    onSelect = { selectedMode = it },
                    equalWidth = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                MihomoInlineBanner(
                    text = modeDescription,
                    tone = if (selectedMode == "all") SemanticTone.Neutral else SemanticTone.Accent,
                    icon = MihomoIcons.Info,
                    maxLines = 2,
                )

                MihomoSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = "搜索应用名或包名...",
                    modifier = Modifier.fillMaxWidth(),
                )

                // 系统应用过滤开关 + 批量选择按钮
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MihomoSwitch(
                            checked = showSystemApps,
                            onCheckedChange = { showSystemApps = it },
                        )
                        Text(
                            text = "显示系统应用",
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MihomoButton(
                            text = "全选当前",
                            onClick = {
                                if (filteredApps.isNotEmpty()) {
                                    selectedPackages = selectedPackages + filteredApps.map { it.packageName }
                                }
                            },
                            variant = MihomoButtonVariant.Secondary,
                            enabled = !loading && filteredApps.isNotEmpty(),
                            compact = true,
                        )
                        MihomoButton(
                            text = "清空已选",
                            onClick = { selectedPackages = emptySet() },
                            variant = MihomoButtonVariant.Ghost,
                            enabled = selectedPackages.isNotEmpty(),
                            compact = true,
                        )
                    }
                }

                // 统计行
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (loading) "正在统计应用..." else "当前列表 ${filteredApps.size} 个应用",
                        color = colors.textMuted,
                        style = MihomoTextStyles.tabularSmall,
                    )
                    Text(
                        text = when (selectedMode) {
                            "allow" -> "白名单已选 ${selectedPackages.size} 项"
                            "disallow" -> "绕过名单已选 ${selectedPackages.size} 项"
                            else -> "已预选 ${selectedPackages.size} 项（切换模式后生效）"
                        },
                        color = if (selectedMode == "all") colors.textMuted else colors.accent,
                        style = MihomoTextStyles.tabularSmall,
                    )
                }
            }

            // 应用列表区域
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 16.dp),
            ) {
                when {
                    loading -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.dp,
                                color = colors.accent,
                            )
                            Text(
                                text = "正在加载本机已安装应用...",
                                color = colors.textMuted,
                                fontSize = 12.5.sp,
                            )
                        }
                    }

                    loadError != null -> {
                        MihomoEmptyState(
                            title = "无法读取应用列表",
                            description = loadError.orEmpty(),
                            icon = MihomoIcons.AlertCircle,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }

                    filteredApps.isEmpty() -> {
                        val hasSearch = searchQuery.isNotBlank()
                        MihomoEmptyState(
                            title = if (hasSearch) "未找到匹配应用" else "暂无可显示的用户应用",
                            description = if (hasSearch) {
                                "请尝试调整搜索关键词，或开启「显示系统应用」后查找"
                            } else {
                                "当前设备未检测到第三方安装应用，可开启「显示系统应用」选择系统内置应用"
                            },
                            icon = MihomoIcons.Smartphone,
                            actionLabel = if (!showSystemApps) "显示系统应用" else if (hasSearch) "清空搜索" else null,
                            onAction = {
                                if (!showSystemApps) {
                                    showSystemApps = true
                                } else if (hasSearch) {
                                    searchQuery = ""
                                }
                            },
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }

                    else -> {
                        MihomoSurfaceCard(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = 12.dp)
                                .alpha(if (selectedMode == "all") 0.84f else 1f),
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                itemsIndexed(
                                    items = filteredApps,
                                    key = { _, app -> app.packageName },
                                ) { index, app ->
                                    val isChecked = selectedPackages.contains(app.packageName)
                                    PerAppListRow(
                                        app = app,
                                        checked = isChecked,
                                        iconPx = iconPx,
                                        iconCache = iconCache,
                                        showDivider = index < filteredApps.lastIndex,
                                        onToggle = {
                                            selectedPackages = if (isChecked) {
                                                selectedPackages - app.packageName
                                            } else {
                                                selectedPackages + app.packageName
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PerAppListRow(
    app: InstalledAppItem,
    checked: Boolean,
    iconPx: Int,
    iconCache: LruCache<String, ImageBitmap>,
    showDivider: Boolean,
    onToggle: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MihomoTheme.colors

    var appIcon by remember(app.packageName) {
        mutableStateOf(iconCache.get(app.packageName))
    }

    LaunchedEffect(app.packageName, iconPx) {
        if (appIcon != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val drawable = context.packageManager.getApplicationIcon(app.packageName)
                drawable.toBitmap(
                    width = iconPx,
                    height = iconPx,
                    config = Bitmap.Config.ARGB_8888,
                ).asImageBitmap()
            }.getOrNull()
        }
        if (loaded != null) {
            iconCache.put(app.packageName, loaded)
            appIcon = loaded
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (checked) colors.rowSelected else Color.Transparent),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Checkbox, onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val iconShape = RoundedCornerShape(8.dp)
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(iconShape)
                    .background(colors.insetBg, iconShape)
                    .border(1.dp, colors.border, iconShape),
                contentAlignment = Alignment.Center,
            ) {
                val bitmap = appIcon
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(6.dp)),
                    )
                } else {
                    Icon(
                        imageVector = MihomoIcons.Smartphone,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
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
                        text = app.appName,
                        color = colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (app.isSystemApp) {
                        MihomoBadge(
                            text = "系统",
                            tone = SemanticTone.Neutral,
                            outlined = true,
                        )
                    }
                }
                Text(
                    text = app.packageName,
                    color = colors.textMuted,
                    style = MihomoTextStyles.monoCode,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            PerAppCheckbox(checked = checked)
        }

        if (showDivider) {
            MihomoHairlineDivider(
                modifier = Modifier.padding(start = 58.dp),
            )
        }
    }
}

@Composable
private fun PerAppCheckbox(
    checked: Boolean,
) {
    val colors = MihomoTheme.colors
    val shape = RoundedCornerShape(6.dp)

    Box(
        modifier = Modifier
            .size(20.dp)
            .clip(shape)
            .background(if (checked) colors.accent else colors.insetBg, shape)
            .border(
                width = 1.dp,
                color = if (checked) colors.accent else colors.borderStrong,
                shape = shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                imageVector = MihomoIcons.Check,
                contentDescription = "已选中",
                tint = colors.accentText,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

private fun loadInstalledApps(
    packageManager: PackageManager,
    excludedPackages: Set<String>,
    initialSelected: Set<String>,
): List<InstalledAppItem> {
    val appInfos: List<ApplicationInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        packageManager.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
    } else {
        @Suppress("DEPRECATION")
        packageManager.getInstalledApplications(0)
    }

    val collator = Collator.getInstance(Locale.CHINA).apply {
        strength = Collator.PRIMARY
    }

    return appInfos
        .asSequence()
        .filter { info ->
            val pkg = info.packageName
            !pkg.isNullOrBlank() && pkg !in excludedPackages
        }
        .map { info ->
            val label = runCatching {
                packageManager.getApplicationLabel(info)?.toString()?.trim().orEmpty()
            }.getOrDefault("")
            val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            InstalledAppItem(
                packageName = info.packageName,
                appName = label.ifEmpty { info.packageName },
                isSystemApp = isSystem,
            )
        }
        .distinctBy { it.packageName }
        .sortedWith { a, b ->
            val aSelected = a.packageName in initialSelected
            val bSelected = b.packageName in initialSelected
            when {
                aSelected != bSelected -> if (aSelected) -1 else 1
                a.isSystemApp != b.isSystemApp -> if (!a.isSystemApp) -1 else 1
                else -> {
                    val nameCmp = collator.compare(a.appName, b.appName)
                    if (nameCmp != 0) nameCmp else a.packageName.compareTo(b.packageName)
                }
            }
        }
        .toList()
}
