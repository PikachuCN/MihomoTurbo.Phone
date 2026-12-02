package com.mihomoturbo.phone.service

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.mihomoturbo.phone.MihomoApplication
import com.mihomoturbo.phone.R
import com.mihomoturbo.phone.VpnPermissionActivity
import com.mihomoturbo.phone.data.AppUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Android 下拉控制中心快捷磁贴服务。
 *
 * - 实时同步代理运行状态与当前主节点名（API 29+ 展示于 subtitle，零表情符号）；
 * - 点击时一键断开或拉起代理；当开启 TUN 且缺少系统 VPN 授权时，唤起透明 [VpnPermissionActivity]。
 */
class MihomoTileService : TileService() {

    private var listenScope: CoroutineScope? = null
    private var collectJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val stateHolder = runCatching { MihomoApplication.from(this).stateHolder }.getOrNull()
        if (stateHolder == null) {
            updateTileView(AppUiState())
            return
        }

        updateTileView(stateHolder.uiState.value)

        collectJob?.cancel()
        listenScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        listenScope = scope
        collectJob = scope.launch {
            stateHolder.uiState.collectLatest { state ->
                updateTileView(state)
            }
        }
    }

    override fun onStopListening() {
        collectJob?.cancel()
        collectJob = null
        listenScope?.cancel()
        listenScope = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            unlockAndRun { handleTileToggle() }
        } else {
            handleTileToggle()
        }
    }

    private fun handleTileToggle() {
        val stateHolder = runCatching { MihomoApplication.from(this).stateHolder }.getOrNull()
            ?: return
        val state = stateHolder.uiState.value

        if (state.status.running || state.status.starting) {
            MihomoVpnService.stop(this)
            return
        }

        if (!state.config.tunEnabled) {
            MihomoVpnService.start(this)
            return
        }

        val prepareIntent = runCatching { VpnService.prepare(this) }.getOrNull()
        if (prepareIntent == null) {
            MihomoVpnService.start(this)
        } else {
            launchVpnPermissionActivity()
        }
    }

    private fun launchVpnPermissionActivity() {
        val intent = Intent(this, VpnPermissionActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                REQUEST_TILE_VPN_PERMISSION,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun updateTileView(state: AppUiState) {
        val tile = qsTile ?: return
        val status = state.status
        val label = getString(R.string.tile_label)
        val subtitleText = when {
            status.starting && !status.running -> getString(R.string.tile_subtitle_connecting)
            status.running -> status.selectedNode.ifBlank { getString(R.string.tile_subtitle_running) }
            else -> getString(R.string.tile_subtitle_stopped)
        }

        tile.label = label
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_shield)
        tile.state = if (status.running || status.starting) {
            Tile.STATE_ACTIVE
        } else {
            Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitleText
        }
        tile.contentDescription = "$label：$subtitleText"
        tile.updateTile()
    }

    companion object {
        private const val REQUEST_TILE_VPN_PERMISSION = 201

        fun requestTileSync(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                requestListeningState(
                    appCtx,
                    ComponentName(appCtx, MihomoTileService::class.java),
                )
            }
        }
    }
}
