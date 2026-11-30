package com.mine.mio.core.device

import com.mine.mio.core.model.HostPlatform

/**
 * 平台设备能力快照：决定挂载哪些 device_* 工具以及工具描述文案。
 * - headless=true（例如 Linux 无头服务器）：无图形桌面环境，不挂载图形设备工具。
 */
data class DeviceCapabilities(
    val platform: HostPlatform,
    val headless: Boolean = false,
    val supportsUiTree: Boolean = !headless,
    val supportsScreenshot: Boolean = !headless,
    val supportsNotifications: Boolean = false,
    val supportsAdbShell: Boolean = false,
    val supportsRightClick: Boolean = platform.isWindows,
    val supportsHotkeys: Boolean = platform.isWindows,
)

data class DeviceScreenSize(val width: Int, val height: Int)

data class DeviceElementHit(
    val index: Int,
    val text: String = "",
    val desc: String = "",
    val id: String = "",
    val bounds: IntArray = intArrayOf(0, 0, 0, 0),
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
) {
    val centerX: Int get() = (bounds[0] + bounds[2]) / 2
    val centerY: Int get() = (bounds[1] + bounds[3]) / 2
}

data class DeviceScreenshot(
    val fileUri: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val imageWidth: Int,
    val imageHeight: Int,
)

data class DeviceForegroundApp(
    val appId: String,
    val activityOrProcess: String = "-",
    val windowTitle: String = "",
)

data class DeviceAppEntry(
    val label: String,
    val id: String,
)

data class DeviceNotification(
    val timestamp: Long,
    val source: String,
    val text: String,
)

data class DeviceShellResult(
    val exitCode: Int,
    val output: String,
)

sealed interface DeviceOpResult<out T> {
    data class Ok<T>(val value: T) : DeviceOpResult<T>
    data class Err(val message: String) : DeviceOpResult<Nothing>
}

/**
 * 跨平台统一设备操控后端端口（纯 JVM，零 Android 依赖）：
 * - Android 平台由 core:mobile 的 AndroidDeviceBackend 实现（无障碍 + 截屏 + Shizuku ADB）；
 * - Windows 平台由 WindowsDeviceBackend 实现（DPI-aware 截屏 + UI Automation + Win32 键鼠/窗口/剪贴板）；
 * - Linux 无头平台由 HeadlessDeviceBackend 承接，明确声明无图形界面。
 */
interface DeviceBackend {
    val capabilities: DeviceCapabilities

    suspend fun dumpUi(full: Boolean = false, viaAdb: Boolean = false): DeviceOpResult<String>
    suspend fun findElements(
        text: String?,
        id: String?,
        desc: String?,
        exact: Boolean = false,
        limit: Int = 5,
    ): DeviceOpResult<Pair<List<DeviceElementHit>, List<DeviceElementHit>>>

    suspend fun clickElement(
        text: String?,
        id: String?,
        desc: String?,
        exact: Boolean = false,
    ): DeviceOpResult<String>

    suspend fun screenshot(): DeviceOpResult<DeviceScreenshot>

    suspend fun tap(
        x: Int,
        y: Int,
        button: String = "left",
        doubleClick: Boolean = false,
    ): DeviceOpResult<String>

    suspend fun longPress(x: Int, y: Int, durationMs: Long = 800L): DeviceOpResult<String>

    suspend fun swipe(direction: String, distance: Float = 0.5f): DeviceOpResult<String>

    suspend fun systemAction(action: String, hotkey: String? = null): DeviceOpResult<String>

    suspend fun inputText(
        text: String,
        targetText: String? = null,
        targetId: String? = null,
        targetDesc: String? = null,
    ): DeviceOpResult<String>

    suspend fun scrollToElement(
        text: String,
        id: String? = null,
        desc: String? = null,
        direction: String = "up",
        maxSwipes: Int = 6,
    ): DeviceOpResult<String>

    suspend fun getCurrentApp(): DeviceOpResult<DeviceForegroundApp>

    suspend fun listApps(filter: String? = null, limit: Int = 50): DeviceOpResult<List<DeviceAppEntry>>

    suspend fun getAppInfo(appId: String): DeviceOpResult<String>

    suspend fun launchApp(appId: String): DeviceOpResult<String>

    suspend fun openUrl(url: String): DeviceOpResult<String>

    suspend fun clipboardGet(): DeviceOpResult<String?>

    suspend fun clipboardSet(text: String): DeviceOpResult<String>

    suspend fun waitFor(
        element: String? = null,
        appId: String? = null,
        durationMs: Int? = null,
        timeoutMs: Int = 10_000,
    ): DeviceOpResult<String>

    suspend fun readNotifications(limit: Int = 10, onlyToast: Boolean = false): DeviceOpResult<List<DeviceNotification>> =
        DeviceOpResult.Err("当前平台（${capabilities.platform.displayName}）不支持读取通知/Toast")

    suspend fun runAdbShell(command: String, timeoutMs: Long = 15_000L): DeviceOpResult<DeviceShellResult> =
        DeviceOpResult.Err("当前平台（${capabilities.platform.displayName}）不支持 ADB 通道")
}
