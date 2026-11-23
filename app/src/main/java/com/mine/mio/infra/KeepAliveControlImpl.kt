package com.mine.mio.infra

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.mine.mio.core.domain.repository.AutoStartJumpResult
import com.mine.mio.core.domain.tool.DaemonState
import com.mine.mio.core.domain.tool.KeepAliveControl
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.flow.StateFlow

// Android 后台保活与系统权限引导实现（app/infra，供 KeepAliveControl 与 SystemPermissionGateway 复用）。
class KeepAliveControlImpl(
    private val context: Context,
    private val activeChannelCount: () -> Int,
) : KeepAliveControl {

    override val daemonState: StateFlow<DaemonState> = MioDaemonService.state

    override fun isBatteryOptimizationIgnored(): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    @SuppressLint("BatteryLife")
    override fun requestIgnoreBatteryOptimization() {
        if (!isBatteryOptimizationIgnored()) {
            val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            if (tryStart(direct)) return
        }
        val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        if (!tryStart(fallback)) openAppDetails()
    }

    override fun isNotificationAllowed(): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return true
        return nm.areNotificationsEnabled()
    }

    override fun openNotificationSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
        }
        if (!tryStart(intent)) openAppDetails()
    }

    override fun openAutoStartSettings() {
        openAutoStartWithResult()
    }

    fun openAutoStartWithResult(): AutoStartJumpResult {
        for ((pkg, cls) in OEM_AUTOSTART_TARGETS) {
            if (tryStart(componentIntent(pkg, cls))) return AutoStartJumpResult.DIRECT
        }
        if (hasColorOsAutoStartComponent()) {
            openSystemSettingsHome()
            return AutoStartJumpResult.SYSTEM_SETTINGS_FALLBACK
        }
        openAppDetails()
        return AutoStartJumpResult.SYSTEM_SETTINGS_FALLBACK
    }

    fun autoStartDirectSupported(): Boolean =
        OEM_AUTOSTART_TARGETS.any { (pkg, cls) -> canStart(componentIntent(pkg, cls)) }

    fun autoStartPathHint(): String? = when {
        autoStartDirectSupported() -> null
        hasColorOsAutoStartComponent() -> COLOROS_AUTOSTART_PATH
        else -> null
    }

    fun hasAssociatedStartSetting(): Boolean =
        OEM_ASSOCIATED_START_TARGETS.any { (pkg, cls) -> isComponentInstalled(pkg, cls) }

    fun associatedStartDirectSupported(): Boolean =
        OEM_ASSOCIATED_START_TARGETS.any { (pkg, cls) -> canStart(componentIntent(pkg, cls)) }

    fun associatedStartPathHint(): String? = when {
        !hasAssociatedStartSetting() -> null
        associatedStartDirectSupported() -> null
        else -> COLOROS_ASSOCIATED_PATH
    }

    fun openAssociatedStartWithResult(): AutoStartJumpResult {
        for ((pkg, cls) in OEM_ASSOCIATED_START_TARGETS) {
            if (tryStart(componentIntent(pkg, cls))) return AutoStartJumpResult.DIRECT
        }
        openSystemSettingsHome()
        return AutoStartJumpResult.SYSTEM_SETTINGS_FALLBACK
    }

    override fun syncDaemonState() {
        MioDaemonService.sync(context, activeChannelCount())
    }

    fun openAppDetails() {
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        tryStart(details)
    }

    private fun openSystemSettingsHome() {
        val settings = Intent(Settings.ACTION_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        if (!tryStart(settings)) openAppDetails()
    }

    private fun hasColorOsAutoStartComponent(): Boolean =
        COLOROS_AUTOSTART_TARGETS.any { (pkg, cls) -> isComponentInstalled(pkg, cls) }

    private fun componentIntent(pkg: String, cls: String): Intent = Intent().apply {
        component = ComponentName(pkg, cls)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK
    }

    private fun isComponentInstalled(pkg: String, cls: String): Boolean =
        runCatching { context.packageManager.resolveActivity(componentIntent(pkg, cls), 0) != null }
            .getOrDefault(false)

    private fun canStart(intent: Intent): Boolean {
        val resolved = context.packageManager.resolveActivity(intent, 0) ?: return false
        val info = resolved.activityInfo ?: return false
        if (!info.exported) return false
        val permission = info.permission
        if (!permission.isNullOrBlank() && context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        return true
    }

    private fun tryStart(intent: Intent): Boolean = runCatching {
        if (!canStart(intent)) return false
        context.startActivity(intent)
        true
    }.getOrElse { e ->
        MineLog.w("KeepAliveControl", "跳转权限页失败：${intent.component ?: intent.action}", e)
        false
    }

    companion object {
        private const val COLOROS_AUTOSTART_PATH = "设置 → 应用 → 应用自启动"
        private const val COLOROS_ASSOCIATED_PATH = "设置 → 应用 → 关联启动"

        // ColorOS 13+ 已将自启动迁入 com.oplus.battery（新版带系统签名锁，无法直达时退系统设置并提示路径）。
        private val COLOROS_AUTOSTART_TARGETS = listOf(
            "com.oplus.battery" to "com.oplus.startupapp.view.StartupAppListActivity",
            "com.oplus.battery" to "com.oplus.startupapp.view.OptimizationAutoStartActivity",
        )

        private val OEM_ASSOCIATED_START_TARGETS = listOf(
            "com.oplus.battery" to "com.oplus.startupapp.view.AssociateStartActivity",
        )

        // 常见国产与国际 ROM 自启动 / 后台运行权限入口清单（按顺序探测，命中且可直达即跳转）。
        private val OEM_AUTOSTART_TARGETS = COLOROS_AUTOSTART_TARGETS + listOf(
            "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
            "com.oplus.safecenter" to "com.oplus.safecenter.permission.startup.StartupAppListActivity",
            "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
            "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
            "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity",
            "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
            "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
            "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
            "com.oneplus.security" to "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
            "com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity",
            "com.meizu.safe" to "com.meizu.safe.permission.SmartBGActivity",
        )
    }
}
