package com.mine.mio.core.device

import com.mine.mio.core.device.windows.WindowsDeviceBackend
import com.mine.mio.core.model.HostPlatform
import java.io.File

/**
 * 跨平台设备操控分流器（单一真相）：
 * - ANDROID：使用 Android 适配层注入的后端（无障碍 + 截屏 + Shizuku ADB）；
 * - WINDOWS：使用内置 Windows 桌面操控后端；
 * - LINUX：当前统一分流至无头模式（HeadlessDeviceBackend），不挂载图形界面工具。
 */
object DeviceBackendRouter {

    fun resolve(
        platform: HostPlatform = HostPlatform.detectJvm(),
        shotDir: File? = null,
        androidBackend: DeviceBackend? = null,
        windowsBackendOverride: DeviceBackend? = null,
        linuxBackendOverride: DeviceBackend? = null,
    ): DeviceBackend = when (platform) {
        HostPlatform.ANDROID -> androidBackend ?: HeadlessDeviceBackend(HostPlatform.ANDROID)
        HostPlatform.WINDOWS -> windowsBackendOverride
            ?: WindowsDeviceBackend(shotDir = shotDir ?: File(System.getProperty("java.io.tmpdir"), "mio-device-shots"))
        HostPlatform.LINUX -> linuxBackendOverride ?: HeadlessDeviceBackend(HostPlatform.LINUX)
    }
}
