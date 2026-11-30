package com.mine.mio.core.device

import com.mine.mio.core.model.HostPlatform

/**
 * 无头平台设备操控后端（Linux 无头服务端默认分流落点）：
 * 显式声明 headless=true，无图形桌面界面，工具编目自动跳过图形操控工具。
 */
class HeadlessDeviceBackend(
    platform: HostPlatform = HostPlatform.LINUX,
) : DeviceBackend {

    override val capabilities = DeviceCapabilities(
        platform = platform,
        headless = true,
        supportsUiTree = false,
        supportsScreenshot = false,
        supportsNotifications = false,
        supportsAdbShell = false,
        supportsRightClick = false,
        supportsHotkeys = false,
    )

    private fun unsupported(): DeviceOpResult.Err =
        DeviceOpResult.Err("当前运行于无头模式（${capabilities.platform.displayName}），无图形桌面环境")

    override suspend fun dumpUi(full: Boolean, viaAdb: Boolean) = unsupported()
    override suspend fun findElements(text: String?, id: String?, desc: String?, exact: Boolean, limit: Int) = unsupported()
    override suspend fun clickElement(text: String?, id: String?, desc: String?, exact: Boolean) = unsupported()
    override suspend fun screenshot() = unsupported()
    override suspend fun tap(x: Int, y: Int, button: String, doubleClick: Boolean) = unsupported()
    override suspend fun longPress(x: Int, y: Int, durationMs: Long) = unsupported()
    override suspend fun swipe(direction: String, distance: Float) = unsupported()
    override suspend fun systemAction(action: String, hotkey: String?) = unsupported()
    override suspend fun inputText(text: String, targetText: String?, targetId: String?, targetDesc: String?) = unsupported()
    override suspend fun scrollToElement(text: String, id: String?, desc: String?, direction: String, maxSwipes: Int) = unsupported()
    override suspend fun getCurrentApp() = unsupported()
    override suspend fun listApps(filter: String?, limit: Int) = unsupported()
    override suspend fun getAppInfo(appId: String) = unsupported()
    override suspend fun launchApp(appId: String) = unsupported()
    override suspend fun openUrl(url: String) = unsupported()
    override suspend fun clipboardGet() = unsupported()
    override suspend fun clipboardSet(text: String) = unsupported()
    override suspend fun waitFor(element: String?, appId: String?, durationMs: Int?, timeoutMs: Int) = unsupported()
}
