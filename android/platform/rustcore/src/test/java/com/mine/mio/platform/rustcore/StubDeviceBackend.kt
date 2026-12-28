package com.mine.mio.platform.rustcore

import com.mine.mio.core.device.DeviceAppEntry
import com.mine.mio.core.device.DeviceBackend
import com.mine.mio.core.device.DeviceCapabilities
import com.mine.mio.core.device.DeviceElementHit
import com.mine.mio.core.device.DeviceForegroundApp
import com.mine.mio.core.device.DeviceOpResult
import com.mine.mio.core.device.DeviceScreenshot
import com.mine.mio.core.model.HostPlatform

internal open class StubDeviceBackend(
    platform: HostPlatform = HostPlatform.ANDROID,
) : DeviceBackend {
    override val capabilities: DeviceCapabilities = DeviceCapabilities(platform = platform, headless = true)
    private fun unsupported(): DeviceOpResult<Nothing> = DeviceOpResult.Err("stub unsupported")

    override suspend fun dumpUi(full: Boolean, viaAdb: Boolean): DeviceOpResult<String> = unsupported()
    override suspend fun findElements(
        text: String?,
        id: String?,
        desc: String?,
        exact: Boolean,
        limit: Int,
    ): DeviceOpResult<Pair<List<DeviceElementHit>, List<DeviceElementHit>>> = unsupported()
    override suspend fun clickElement(text: String?, id: String?, desc: String?, exact: Boolean): DeviceOpResult<String> = unsupported()
    override suspend fun screenshot(): DeviceOpResult<DeviceScreenshot> = unsupported()
    override suspend fun tap(x: Int, y: Int, button: String, doubleClick: Boolean): DeviceOpResult<String> = unsupported()
    override suspend fun longPress(x: Int, y: Int, durationMs: Long): DeviceOpResult<String> = unsupported()
    override suspend fun swipe(direction: String, distance: Float): DeviceOpResult<String> = unsupported()
    override suspend fun systemAction(action: String, hotkey: String?): DeviceOpResult<String> = unsupported()
    override suspend fun inputText(text: String, targetText: String?, targetId: String?, targetDesc: String?): DeviceOpResult<String> = unsupported()
    override suspend fun scrollToElement(text: String, id: String?, desc: String?, direction: String, maxSwipes: Int): DeviceOpResult<String> = unsupported()
    override suspend fun getCurrentApp(): DeviceOpResult<DeviceForegroundApp> = unsupported()
    override suspend fun listApps(filter: String?, limit: Int): DeviceOpResult<List<DeviceAppEntry>> = unsupported()
    override suspend fun getAppInfo(appId: String): DeviceOpResult<String> = unsupported()
    override suspend fun launchApp(appId: String): DeviceOpResult<String> = unsupported()
    override suspend fun openUrl(url: String): DeviceOpResult<String> = unsupported()
    override suspend fun clipboardGet(): DeviceOpResult<String?> = unsupported()
    override suspend fun clipboardSet(text: String): DeviceOpResult<String> = unsupported()
    override suspend fun waitFor(element: String?, appId: String?, durationMs: Int?, timeoutMs: Int): DeviceOpResult<String> = unsupported()
}
