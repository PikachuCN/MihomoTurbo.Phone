package com.mihomoturbo.phone.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/**
 * 封装 Android 8.0+（minSdk 26）未知应用安装权限检查与 FileProvider 系统安装器拉起。
 */
object AppInstaller {
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

    /**
     * 检查当前应用是否已获得系统「允许安装未知应用」权限。
     */
    fun canRequestPackageInstalls(context: Context): Boolean {
        return runCatching {
            context.packageManager.canRequestPackageInstalls()
        }.getOrDefault(false)
    }

    /**
     * 构造跳转本应用「安装未知应用」系统授权设置页的 Intent。
     */
    fun createInstallPermissionIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        )
    }

    /**
     * 通过 FileProvider 为位于 `cacheDir/updates/` 的已校验 APK 生成只读授权 Intent 以拉起系统安装器。
     */
    fun createInstallApkIntent(context: Context, apkFile: File): Intent {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
