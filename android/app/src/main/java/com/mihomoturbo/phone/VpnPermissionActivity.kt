package com.mihomoturbo.phone

import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.mihomoturbo.phone.service.MihomoTileService
import com.mihomoturbo.phone.service.MihomoVpnService

/**
 * 供下拉快捷磁贴在未授予系统 VPN 权限时拉起的透明授权引导页。
 *
 * 用户同意后自动启动 [MihomoVpnService] 并立即关闭自身，无任务栏残留。
 */
class VpnPermissionActivity : ComponentActivity() {

    private lateinit var vpnPermissionLauncher: ActivityResultLauncher<Intent>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        vpnPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == RESULT_OK) {
                MihomoVpnService.start(this)
            } else {
                MihomoApplication.from(this).stateHolder.showToast(
                    getString(R.string.vpn_permission_denied),
                    isError = true,
                )
                MihomoTileService.requestTileSync(this)
            }
            finishSilently()
        }

        val prepareIntent = runCatching { VpnService.prepare(this) }.getOrNull()
        if (prepareIntent == null) {
            MihomoVpnService.start(this)
            finishSilently()
        } else {
            vpnPermissionLauncher.launch(prepareIntent)
        }
    }

    private fun finishSilently() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
