package com.mine.mio.core.domain.repository

// 厂商自启动 / 关联启动跳转结果：Direct = 成功拉起厂商页；SystemSettingsFallback = 系统签名限制直达，已打开系统设置。
enum class AutoStartJumpResult {
    DIRECT,
    SYSTEM_SETTINGS_FALLBACK,
}

// 应用已声明并使用的系统权限实时快照（只包含现有业务依赖项）。
data class SystemPermissionSnapshot(
    val notificationAllowed: Boolean = false,
    val promotedNotificationSupported: Boolean = false,
    val promotedNotificationAllowed: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
    val overlayGranted: Boolean = false,
    val allFilesGranted: Boolean = false,
    val cameraGranted: Boolean = false,
    val recordAudioGranted: Boolean = false,
    val locationGranted: Boolean = false,
    val hasAssociatedStart: Boolean = false,
    val autoStartDirectSupported: Boolean = false,
    val autoStartPathHint: String? = null,
    val associatedStartDirectSupported: Boolean = false,
    val associatedStartPathHint: String? = null,
    val shizukuInstalled: Boolean = false,
)

// 全局系统权限查询与跳转端口（app/infra 实现，feature:settings 消费）。
interface SystemPermissionGateway {
    fun snapshot(): SystemPermissionSnapshot
    fun openNotificationSettings()
    fun openPromotedNotificationSettings() = openNotificationSettings()
    fun requestBatteryOptimization()
    fun openAutoStartSettings(): AutoStartJumpResult
    fun openAssociatedStartSettings(): AutoStartJumpResult
    fun openOverlaySettings()
    fun openAllFilesSettings()
    fun openAccessibilitySettings()
    fun openShizukuApp(): Boolean
    fun openAppDetailsSettings()
}
