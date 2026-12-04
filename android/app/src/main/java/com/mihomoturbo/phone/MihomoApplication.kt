package com.mihomoturbo.phone

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import com.mihomoturbo.phone.core.CoreBridge
import com.mihomoturbo.phone.core.VaultKeyManager
import com.mihomoturbo.phone.data.AppStateHolder
import com.mihomoturbo.phone.data.CoreServiceController
import com.mihomoturbo.phone.data.SharedPrefsAppearanceCache
import com.mihomoturbo.phone.service.MihomoTileService
import com.mihomoturbo.phone.service.MihomoVpnService
import com.mihomoturbo.phone.update.HttpAppUpdateClient
import com.mihomoturbo.phone.update.KeystoreUpdateTokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * MihomoTurbo 单进程 Android 应用入口。
 *
 * 职责：
 * 1. 首次启动将内置轻量 CN+Private `assets/geo/Country.mmdb` 解压至 `filesDir/geo/Country.mmdb`；
 * 2. 持有 [VaultKeyManager]（Android Keystore 硬件封装 32 字节密库主密钥）；
 * 3. 提供全应用共享的单一状态源 [stateHolder]，供 MainActivity、MihomoVpnService 与 MihomoTileService 协同工作。
 */
class MihomoApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var vaultKeyManager: VaultKeyManager
        private set

    lateinit var stateHolder: AppStateHolder
        private set

    val coreDataDir: File
        get() = File(filesDir, "data")

    val bundledGeoFile: File
        get() = File(File(filesDir, "geo"), GEO_FILE_NAME)

    override fun onCreate() {
        super.onCreate()
        instance = this

        vaultKeyManager = VaultKeyManager(this)
        stateHolder = AppStateHolder(
            gateway = CoreBridge.nativeGateway,
            dataDirProvider = {
                coreDataDir.apply { if (!exists()) mkdirs() }.absolutePath
            },
            bundledGeoPathProvider = {
                ensureBundledGeoExtracted().absolutePath
            },
            masterKeyProvider = {
                withContext(Dispatchers.IO) {
                    vaultKeyManager.getOrCreateMasterKey()
                }
            },
            serviceController = AndroidCoreServiceController(this),
            scope = appScope,
            appearanceCache = SharedPrefsAppearanceCache(this),
            updateClient = HttpAppUpdateClient(),
            updateTokenStore = KeystoreUpdateTokenStore(this),
            updateCacheDirProvider = { cacheDir },
            appVersionCode = BuildConfig.VERSION_CODE,
            appVersionName = BuildConfig.VERSION_NAME,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
        )

        // 后台异步启动核心初始化与快照加载，不阻塞主线程冷启动
        stateHolder.initialize()
    }

    /**
     * 原子解压内置 `assets/geo/Country.mmdb` 到私有目录 `filesDir/geo/Country.mmdb`。
     */
    private fun ensureBundledGeoExtracted(): File {
        val target = bundledGeoFile
        if (target.exists() && target.length() > 0L) {
            return target
        }
        runCatching {
            val parent = target.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val tmp = File(parent, "${target.name}.tmp")
            assets.open(BUNDLED_GEO_ASSET_PATH).use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                    output.flush()
                }
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
        return target
    }

    private class AndroidCoreServiceController(
        private val appContext: Context,
    ) : CoreServiceController {

        override fun prepareVpnIntent(): Intent? {
            return runCatching { VpnService.prepare(appContext) }.getOrNull()
        }

        override fun startService() {
            MihomoVpnService.start(appContext)
        }

        override fun stopService() {
            MihomoVpnService.stop(appContext)
        }

        override fun reloadService() {
            MihomoVpnService.reload(appContext)
        }

        override fun syncTile() {
            MihomoTileService.requestTileSync(appContext)
        }
    }

    companion object {
        private const val BUNDLED_GEO_ASSET_PATH = "geo/Country.mmdb"
        private const val GEO_FILE_NAME = "Country.mmdb"

        @Volatile
        lateinit var instance: MihomoApplication
            private set

        fun from(context: Context): MihomoApplication {
            return context.applicationContext as MihomoApplication
        }
    }
}
