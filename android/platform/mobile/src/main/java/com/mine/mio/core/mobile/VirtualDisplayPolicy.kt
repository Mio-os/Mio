package com.mine.mio.core.mobile

/**
 * Android 后台虚拟副屏（VirtualDisplay）分级策略（纯逻辑、零系统依赖，可直接 JVM 单测）：
 * - API 29（Android 10）：使用 PUBLIC + OWN_CONTENT_ONLY + SUPPORTS_TOUCH，兼容无 TRUSTED/OWN_FOCUS 的老系统；
 * - API 30..33（Android 11-13）：叠加 TRUSTED 标志与 `AccessibilityService.windowsOnAllDisplays`；
 * - API 34+（Android 14-16）：完整叠加 TRUSTED + OWN_FOCUS + STEAL_TOP_FOCUS_DISABLED + DISPLAY_IME_POLICY_HIDE，
 *   实现后台副屏与物理主屏的焦点和输入法彻底隔离。
 */
object VirtualDisplayPolicy {
    const val VIRTUAL_DISPLAY_NAME = "MioVirtualDisplay"
    const val DEFAULT_WIDTH = 720
    const val DEFAULT_HEIGHT = 1280
    const val DEFAULT_DPI = 320

    // DisplayManager / Display 公开及隐藏常量位
    const val FLAG_PUBLIC = 1 shl 0
    const val FLAG_PRESENTATION = 1 shl 1
    const val FLAG_OWN_CONTENT_ONLY = 1 shl 3
    const val FLAG_SUPPORTS_TOUCH = 1 shl 6
    const val FLAG_TRUSTED = 1 shl 10
    const val FLAG_OWN_FOCUS = 1 shl 14
    const val FLAG_STEAL_TOP_FOCUS_DISABLED = 1 shl 16

    // WindowManager.DISPLAY_IME_POLICY_HIDE (API 31+)
    const val DISPLAY_IME_POLICY_HIDE = 2

    fun flagsForSdk(sdkInt: Int): Int {
        var flags = FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH
        if (sdkInt >= 30) {
            flags = flags or FLAG_TRUSTED
        }
        if (sdkInt >= 34) {
            flags = flags or FLAG_OWN_FOCUS or FLAG_STEAL_TOP_FOCUS_DISABLED
        }
        return flags
    }

    fun fallbackFlags(): Int = FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH

    fun supportsWindowsOnAllDisplays(sdkInt: Int): Boolean = sdkInt >= 30

    fun supportsDisplayImeHide(sdkInt: Int): Boolean = sdkInt >= 31

    fun supportsVirtualDisplayConfig(sdkInt: Int): Boolean = sdkInt >= 33

    fun isValidVirtualDisplayId(displayId: Int): Boolean = displayId > 0
}
