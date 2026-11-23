package com.mine.mio.infra

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.mine.mio.core.domain.tool.DaemonState
import com.mine.mio.core.domain.tool.KeepAliveControl
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.flow.StateFlow

// Android 后台保活与系统权限引导实现（app/infra，供 feature:tools 通过 KeepAliveControl 消费）。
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
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        if (tryStart(direct)) return
        val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        tryStart(fallback)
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
        if (!tryStart(intent)) {
            openAppDetails()
        }
    }

    override fun openAutoStartSettings() {
        for ((pkg, cls) in OEM_AUTOSTART_TARGETS) {
            val intent = Intent().apply {
                component = ComponentName(pkg, cls)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            if (tryStart(intent)) return
        }
        openAppDetails()
    }

    override fun syncDaemonState() {
        MioDaemonService.sync(context, activeChannelCount())
    }

    private fun openAppDetails() {
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        tryStart(details)
    }

    private fun tryStart(intent: Intent): Boolean = runCatching {
        val resolved = context.packageManager.resolveActivity(intent, 0) ?: return false
        if (!resolved.activityInfo.exported) return false
        context.startActivity(intent)
        true
    }.getOrElse { e ->
        MineLog.w("KeepAliveControl", "跳转权限页失败：${intent.component ?: intent.action}", e)
        false
    }

    companion object {
        // 常见国产与国际 ROM 自启动 / 后台运行权限入口清单（按顺序探测，命中即跳转）。
        private val OEM_AUTOSTART_TARGETS = listOf(
            "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
            "com.oplus.safecenter" to "com.oplus.safecenter.permission.startup.StartupAppListActivity",
            "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
            "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
            "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
            "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
            "com.oneplus.security" to "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
            "com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity",
        )
    }
}
