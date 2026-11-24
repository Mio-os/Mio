package com.mine.mio.infra

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.net.toUri
import com.mine.mio.core.domain.repository.AutoStartJumpResult
import com.mine.mio.core.domain.repository.SystemPermissionGateway
import com.mine.mio.core.domain.repository.SystemPermissionSnapshot
import com.mine.mio.core.model.log.MineLog

// 全局系统权限查询与跳转实现（app/infra，聚合保活/悬浮窗/全文件/无障碍/Shizuku/常用运行时权限）。
class SystemPermissionGatewayImpl(
    private val context: Context,
    private val keepAlive: KeepAliveControlImpl,
) : SystemPermissionGateway {

    override fun snapshot(): SystemPermissionSnapshot = SystemPermissionSnapshot(
        notificationAllowed = keepAlive.isNotificationAllowed(),
        batteryOptimizationIgnored = keepAlive.isBatteryOptimizationIgnored(),
        overlayGranted = Settings.canDrawOverlays(context),
        allFilesGranted = isAllFilesGranted(),
        cameraGranted = hasRuntimePermission(Manifest.permission.CAMERA),
        recordAudioGranted = hasRuntimePermission(Manifest.permission.RECORD_AUDIO),
        locationGranted = hasRuntimePermission(Manifest.permission.ACCESS_COARSE_LOCATION) ||
            hasRuntimePermission(Manifest.permission.ACCESS_FINE_LOCATION),
        hasAssociatedStart = keepAlive.hasAssociatedStartSetting(),
        autoStartDirectSupported = keepAlive.autoStartDirectSupported(),
        autoStartPathHint = keepAlive.autoStartPathHint(),
        associatedStartDirectSupported = keepAlive.associatedStartDirectSupported(),
        associatedStartPathHint = keepAlive.associatedStartPathHint(),
        shizukuInstalled = isShizukuInstalled(),
    )

    override fun openNotificationSettings() = keepAlive.openNotificationSettings()

    override fun requestBatteryOptimization() = keepAlive.requestIgnoreBatteryOptimization()

    override fun openAutoStartSettings(): AutoStartJumpResult = keepAlive.openAutoStartWithResult()

    override fun openAssociatedStartSettings(): AutoStartJumpResult = keepAlive.openAssociatedStartWithResult()

    override fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            "package:${context.packageName}".toUri(),
        ).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
        if (!tryStart(intent)) keepAlive.openAppDetails()
    }

    override fun openAllFilesSettings() {
        val packageUri = "package:${context.packageName}".toUri()
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri))
                add(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
            add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
        }
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (tryStart(intent)) return
        }
    }

    override fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        if (!tryStart(intent)) keepAlive.openAppDetails()
    }

    override fun openShizukuApp(): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return tryStart(launch)
    }

    override fun openAppDetailsSettings() = keepAlive.openAppDetails()

    private fun isAllFilesGranted(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            hasRuntimePermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }

    private fun hasRuntimePermission(permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun isShizukuInstalled(): Boolean =
        context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) != null

    private fun tryStart(intent: Intent): Boolean = runCatching {
        if (intent.resolveActivity(context.packageManager) == null) return false
        context.startActivity(intent)
        true
    }.getOrElse { e ->
        MineLog.w("SystemPermissions", "跳转系统权限页失败：${intent.action ?: intent.component}", e)
        false
    }

    companion object {
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    }
}
