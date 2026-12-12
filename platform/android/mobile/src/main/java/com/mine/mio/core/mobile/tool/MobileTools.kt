package com.mine.mio.core.mobile.tool

import com.mine.mio.core.device.DeviceBackendRouter
import com.mine.mio.core.device.tool.deviceTools
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.workenv.PrivilegedShellExecutor
import com.mine.mio.core.mobile.AndroidDeviceBackend
import com.mine.mio.core.mobile.MobileAdb
import com.mine.mio.core.mobile.MobileBridge
import com.mine.mio.core.mobile.MobileCapture
import com.mine.mio.core.mobile.VirtualDisplayController
import com.mine.mio.core.model.HostPlatform
import java.io.File

/**
 * Android 设备操控工具聚合口：委托给 core:device 的统一分流器与 deviceTools。
 */
fun mobileTools(
    bridge: MobileBridge,
    capture: MobileCapture,
    adb: MobileAdb,
    shotDir: File,
    privilegedShell: PrivilegedShellExecutor? = null,
    virtualDisplay: VirtualDisplayController? = null,
): List<Tool> {
    val backend = DeviceBackendRouter.resolve(
        platform = HostPlatform.ANDROID,
        shotDir = shotDir,
        androidBackend = AndroidDeviceBackend(bridge, capture, adb, shotDir, privilegedShell, virtualDisplay),
    )
    return deviceTools(backend)
}
