package com.mihomoturbo.phone.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.mihomoturbo.phone.MihomoApplication
import com.mihomoturbo.phone.R
import com.mihomoturbo.phone.core.CoreBridge
import com.mihomoturbo.phone.core.MobileConfig
import com.mihomoturbo.phone.data.AppUiState
import com.mihomoturbo.phone.ui.components.cleanNodeDisplayName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

/**
 * 单进程内嵌 Mihomo 代理与虚拟网卡 (TUN) 前台服务。
 *
 * 支持两种运行形态：
 * 1. 全局虚拟网卡模式（tunEnabled = true）：通过 [VpnService.Builder] 建立 TUN，
 *    绑定 [CoreBridge.socketProtector] 至 [protect] 杜绝回环，并将 detached FD 交由 Go gVisor 栈接管；
 * 2. 纯本地代理模式（tunEnabled = false）：不建立 TUN，仅常驻前台保活并调用 `startCore(0)` 监听 MixedPort。
 */
class MihomoVpnService : VpnService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val opMutex = Mutex()

    private var notificationJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastObservedNetwork: Network? = null

    private var lastNotificationTimeMs: Long = 0L
    private var lastNotificationSignature: String = ""

    private val app: MihomoApplication
        get() = MihomoApplication.from(this)

    override fun onCreate() {
        super.onCreate()
        isServiceActive = true
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                serviceScope.launch {
                    opMutex.withLock {
                        stopInternal(revoked = false)
                    }
                }
            }

            ACTION_RELOAD -> {
                enterForeground(buildNotification(app.stateHolder.uiState.value, forceConnecting = true))
                serviceScope.launch {
                    opMutex.withLock {
                        reloadInternal()
                    }
                }
            }

            ACTION_START, SERVICE_INTERFACE, null -> {
                enterForeground(buildNotification(app.stateHolder.uiState.value, forceConnecting = true))
                serviceScope.launch {
                    opMutex.withLock {
                        startInternal()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        serviceScope.launch {
            opMutex.withLock {
                stopInternal(revoked = true)
            }
        }
        super.onRevoke()
    }

    override fun onDestroy() {
        isServiceActive = false
        unregisterNetworkMonitor()
        notificationJob?.cancel()
        notificationJob = null
        CoreBridge.socketProtector = null

        val stateHolder = runCatching { app.stateHolder }.getOrNull()
        if (stateHolder != null && stateHolder.uiState.value.status.running) {
            // 兜底停止内核，防止进程存活但服务已销毁时残留监听
            CoroutineScope(Dispatchers.IO).launch {
                stateHolder.stopCoreFromService()
            }
        }
        MihomoTileService.requestTileSync(this)
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun startInternal() {
        val stateHolder = app.stateHolder
        if (!stateHolder.ensureInitialized()) {
            teardownService()
            return
        }

        if (stateHolder.uiState.value.status.running) {
            startNotificationUpdater()
            registerNetworkMonitor()
            MihomoTileService.requestTileSync(this)
            return
        }

        val config = stateHolder.uiState.value.config
        if (config.tunEnabled) {
            startWithTun(config)
        } else {
            startPureProxy()
        }
    }

    private suspend fun reloadInternal() {
        val stateHolder = app.stateHolder
        if (!stateHolder.ensureInitialized()) {
            teardownService()
            return
        }
        unregisterNetworkMonitor()
        stopNotificationUpdater()
        stateHolder.stopCoreFromService()
        CoreBridge.socketProtector = null

        val config = stateHolder.uiState.value.config
        if (config.tunEnabled) {
            startWithTun(config)
        } else {
            startPureProxy()
        }
    }

    private suspend fun startWithTun(config: MobileConfig) {
        val stateHolder = app.stateHolder
        val prepareIntent = runCatching { prepare(this) }.getOrNull()
        if (prepareIntent != null) {
            stateHolder.notifyServiceError(getString(R.string.vpn_permission_denied))
            teardownService()
            return
        }

        val pfd = try {
            buildTunInterface(config).establish()
        } catch (t: Throwable) {
            stateHolder.notifyServiceError("创建虚拟网卡接口异常: ${t.message ?: t.javaClass.simpleName}")
            teardownService()
            return
        }

        if (pfd == null) {
            stateHolder.notifyServiceError("无法建立虚拟网卡 (TUN)，请检查系统 VPN 权限")
            teardownService()
            return
        }

        CoreBridge.socketProtector = { fd -> protect(fd) }
        val tunFd = pfd.detachFd()
        val result = stateHolder.startCoreFromService(tunFd)
        if (result.isFailure) {
            CoreBridge.socketProtector = null
            // 若并非在 TUN 已开启后因端口冲突触发关闭，则由 Android 侧显式回收 TUN FD，避免状态栏残留 VPN 图标
            val errMsg = result.exceptionOrNull()?.message.orEmpty()
            if (!errMsg.contains("混合代理端口")) {
                runCatching { ParcelFileDescriptor.adoptFd(tunFd).close() }
            }
            teardownService()
            return
        }

        registerNetworkMonitor()
        startNotificationUpdater()
        refreshNotificationNow(stateHolder.uiState.value)
        MihomoTileService.requestTileSync(this)
    }

    private suspend fun startPureProxy() {
        val stateHolder = app.stateHolder
        CoreBridge.socketProtector = null
        val result = stateHolder.startCoreFromService(0)
        if (result.isFailure) {
            teardownService()
            return
        }

        registerNetworkMonitor()
        startNotificationUpdater()
        refreshNotificationNow(stateHolder.uiState.value)
        MihomoTileService.requestTileSync(this)
    }

    private suspend fun stopInternal(revoked: Boolean) {
        unregisterNetworkMonitor()
        stopNotificationUpdater()
        app.stateHolder.stopCoreFromService()
        CoreBridge.socketProtector = null
        if (revoked) {
            app.stateHolder.showToast("系统已断开虚拟网卡连接")
        }
        teardownService()
    }

    private fun teardownService() {
        isServiceActive = false
        unregisterNetworkMonitor()
        stopNotificationUpdater()
        CoreBridge.socketProtector = null
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        MihomoTileService.requestTileSync(this)
        stopSelf()
    }

    private fun buildTunInterface(config: MobileConfig): Builder {
        val builder = Builder()
            .setSession(TUN_SESSION_NAME)
            .setMtu(TUN_MTU)
            .addAddress(TUN_IPV4_ADDRESS, TUN_IPV4_PREFIX)
            .addRoute(TUN_IPV4_ROUTE, 0)
            .addDnsServer(TUN_DNS_SERVER)

        if (config.ipv6) {
            builder
                .addAddress(TUN_IPV6_ADDRESS, TUN_IPV6_PREFIX)
                .addRoute(TUN_IPV6_ROUTE, 0)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        applyPerAppRules(builder, config)
        return builder
    }

    private fun applyPerAppRules(builder: Builder, config: MobileConfig) {
        val selfPkg = packageName
        when (config.perAppMode.lowercase(Locale.US)) {
            "allow" -> {
                var addedCount = 0
                for (pkg in config.perAppPackages) {
                    val trimmed = pkg.trim()
                    if (trimmed.isEmpty() || trimmed == selfPkg) continue
                    try {
                        builder.addAllowedApplication(trimmed)
                        addedCount++
                    } catch (_: PackageManager.NameNotFoundException) {
                        // 忽略已卸载包名
                    }
                }
                // 白名单为空时回退至默认排除自身，杜绝流量回环
                if (addedCount == 0) {
                    runCatching { builder.addDisallowedApplication(selfPkg) }
                }
            }

            "disallow" -> {
                runCatching { builder.addDisallowedApplication(selfPkg) }
                for (pkg in config.perAppPackages) {
                    val trimmed = pkg.trim()
                    if (trimmed.isEmpty() || trimmed == selfPkg) continue
                    try {
                        builder.addDisallowedApplication(trimmed)
                    } catch (_: PackageManager.NameNotFoundException) {
                        // 忽略已卸载包名
                    }
                }
            }

            else -> {
                runCatching { builder.addDisallowedApplication(selfPkg) }
            }
        }
    }

    // =========================================================================
    // 网络切换监听（Wi-Fi / 蜂窝网络切换时触发内核 reset_network）
    // =========================================================================

    private fun registerNetworkMonitor() {
        if (networkCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        lastObservedNetwork = cm.activeNetwork

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val prev = lastObservedNetwork
                lastObservedNetwork = network
                if (prev != null && prev != network) {
                    app.stateHolder.resetNetwork()
                }
            }

            override fun onLost(network: Network) {
                if (lastObservedNetwork == network) {
                    lastObservedNetwork = null
                    app.stateHolder.resetNetwork()
                }
            }
        }

        runCatching {
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        }
    }

    private fun unregisterNetworkMonitor() {
        val callback = networkCallback ?: return
        networkCallback = null
        lastObservedNetwork = null
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    // =========================================================================
    // 前台常驻通知（零表情符号，1 秒节流刷新）
    // =========================================================================

    private fun ensureNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            getString(R.string.notification_channel_vpn_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_vpn_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    private fun enterForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startNotificationUpdater() {
        if (notificationJob?.isActive == true) return
        notificationJob = serviceScope.launch {
            app.stateHolder.uiState.collectLatest { state ->
                val signature = "${state.status.running}|${state.status.starting}|${state.status.mode}|${state.status.selectedNode}|${state.status.tunActive}"
                val now = SystemClock.elapsedRealtime()
                val structureChanged = signature != lastNotificationSignature
                if (structureChanged || (now - lastNotificationTimeMs) >= NOTIFICATION_THROTTLE_MS) {
                    lastNotificationSignature = signature
                    lastNotificationTimeMs = now
                    refreshNotificationNow(state)
                }
            }
        }
    }

    private fun stopNotificationUpdater() {
        notificationJob?.cancel()
        notificationJob = null
        lastNotificationTimeMs = 0L
        lastNotificationSignature = ""
    }

    private fun refreshNotificationNow(state: AppUiState) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            nm.notify(NOTIFICATION_ID, buildNotification(state, forceConnecting = false))
        }
    }

    private fun buildNotification(state: AppUiState, forceConnecting: Boolean): Notification {
        val status = state.status
        val isConnecting = forceConnecting || (status.starting && !status.running)

        val modeLabel = when (status.mode.lowercase(Locale.US)) {
            "global" -> "全局模式"
            "direct" -> "直连模式"
            else -> "规则模式"
        }

        val title = if (isConnecting) {
            getString(R.string.notification_vpn_title_connecting)
        } else {
            "${getString(R.string.app_name)} · $modeLabel"
        }

        val speedText = "↑ ${formatSpeed(state.latestTraffic.upBps)}  ↓ ${formatSpeed(state.latestTraffic.downBps)}"
        val nodeLabel = resolveNotificationNodeText(
            selectedNode = status.selectedNode,
            tunActive = status.tunActive,
            mixedPort = status.mixedPort,
        )
        val nodeLineText = if (isConnecting) {
            NOTIFICATION_CONNECTING_TEXT
        } else {
            nodeLabel
        }
        val fallbackContent = if (isConnecting) {
            NOTIFICATION_CONNECTING_TEXT
        } else {
            "$nodeLabel · $speedText"
        }

        val views = RemoteViews(packageName, R.layout.notification_vpn_single_line).apply {
            setTextViewText(R.id.notification_title, title)
            setTextViewText(R.id.notification_node, nodeLineText)
            if (isConnecting) {
                setViewVisibility(R.id.notification_speed, View.GONE)
                setTextViewText(R.id.notification_speed, "")
            } else {
                setViewVisibility(R.id.notification_speed, View.VISIBLE)
                setTextViewText(R.id.notification_speed, speedText)
            }
        }

        val openAppIntent = (packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent().setClassName(packageName, "$packageName.MainActivity")).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_OPEN_APP,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val disconnectIntent = Intent(this, MihomoVpnService::class.java).apply {
            action = ACTION_STOP
        }
        val disconnectPendingIntent = PendingIntent.getService(
            this,
            REQUEST_DISCONNECT,
            disconnectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mihomo)
            .setContentTitle(title)
            .setContentText(fallbackContent)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(views)
            .setCustomBigContentView(views)
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                0,
                getString(R.string.notification_action_disconnect),
                disconnectPendingIntent,
            )
            .build()
    }

    private fun formatSpeed(bps: Long): String {
        val safe = if (bps < 0L) 0L else bps
        return when {
            safe < 1024L -> "$safe B/s"
            safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB/s", safe / 1024.0)
            safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB/s", safe / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB/s", safe / (1024.0 * 1024.0 * 1024.0))
        }
    }

    companion object {
        const val ACTION_START = "com.mihomoturbo.phone.action.VPN_START"
        const val ACTION_STOP = "com.mihomoturbo.phone.action.VPN_STOP"
        const val ACTION_RELOAD = "com.mihomoturbo.phone.action.VPN_RELOAD"

        private const val NOTIFICATION_CHANNEL_ID = "mihomo_vpn_runtime"
        private const val NOTIFICATION_ID = 1001
        private const val NOTIFICATION_THROTTLE_MS = 1000L
        private const val NOTIFICATION_CONNECTING_TEXT = "正在初始化代理路由与加密隧道"
        private const val REQUEST_OPEN_APP = 101
        private const val REQUEST_DISCONNECT = 102

        private const val TUN_SESSION_NAME = "MihomoTurbo"
        private const val TUN_MTU = 9000
        private const val TUN_IPV4_ADDRESS = "172.19.0.1"
        private const val TUN_IPV4_PREFIX = 30
        private const val TUN_IPV4_ROUTE = "0.0.0.0"
        private const val TUN_DNS_SERVER = "172.19.0.2"
        private const val TUN_IPV6_ADDRESS = "fdfe:dcba:9876::1"
        private const val TUN_IPV6_PREFIX = 126
        private const val TUN_IPV6_ROUTE = "::"

        @Volatile
        var isServiceActive: Boolean = false
            private set

        fun start(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, MihomoVpnService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(appCtx, intent)
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            if (isServiceActive) {
                val intent = Intent(appCtx, MihomoVpnService::class.java).apply {
                    action = ACTION_STOP
                }
                val delivered = runCatching { appCtx.startService(intent) }.isSuccess
                if (delivered) {
                    return
                }
            }
            // 服务未处于活动态时的安全兜底停止
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { MihomoApplication.from(appCtx).stateHolder.stopCoreFromService() }
            }
        }

        fun reload(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, MihomoVpnService::class.java).apply {
                action = ACTION_RELOAD
            }
            ContextCompat.startForegroundService(appCtx, intent)
        }
    }
}

private val NOTIFICATION_WHITESPACE_REGEX = Regex("[\\r\\n\\t\\s\\u0085\\u2028\\u2029\\u00A0\\u3000]+")

/**
 * 清洗通知栏与快捷磁贴使用的节点名称：
 * 1. 先通过 [cleanNodeDisplayName] 剥离国旗 Emoji 与变体修饰符；
 * 2. 若输入仅含国旗/空白导致回退，则清为空串以便上层使用零表情默认文案；
 * 3. 将换行、制表符与连续空白折叠为单个空格并裁剪首尾空白，确保严格单行。
 */
internal fun sanitizeNotificationSingleLine(raw: String): String {
    if (raw.isBlank()) return ""
    val cleaned = cleanNodeDisplayName(raw)
    val withoutResidualFlags = stripResidualFlagCodePoints(cleaned)
    return withoutResidualFlags
        .replace(NOTIFICATION_WHITESPACE_REGEX, " ")
        .trim()
}

private fun stripResidualFlagCodePoints(text: String): String {
    if (text.isEmpty()) return ""
    val sb = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val charCount = Character.charCount(cp)
        val isFlagOrModifier = (cp in 0x1F1E6..0x1F1FF) ||
            cp == 0xFE0F ||
            cp == 0xFE0E ||
            cp == 0x200D ||
            (cp in 0xE0020..0xE007F)
        if (!isFlagOrModifier) {
            sb.appendCodePoint(cp)
        }
        i += charCount
    }
    return sb.toString()
}

/**
 * 解析通知栏第二行左侧的节点展示文本，空白时回退为零表情运行状态文案。
 */
internal fun resolveNotificationNodeText(
    selectedNode: String,
    tunActive: Boolean,
    mixedPort: Int,
): String {
    return sanitizeNotificationSingleLine(selectedNode).ifBlank {
        if (tunActive) "虚拟网卡运行中" else "本地代理 :$mixedPort"
    }
}
