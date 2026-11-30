package com.mine.mio.core.browser

import com.mine.mio.core.model.HostPlatform
import kotlinx.serialization.json.JsonObject

/**
 * 跨平台浏览器操控统一端口：
 * - Android：`core:browser` 的 `AndroidBrowserBackend`（委托全局多标签 WebView `BrowserSession`）；
 * - Windows / Linux：`core:browser-core` 的 `CdpBrowserBackend`（无头 Chromium + CDP 隔离世界）。
 */
interface BrowserBackend {
    val platform: HostPlatform

    suspend fun sessionStatus(): JsonObject
    suspend fun sessionStart(sessionId: String, rawUrl: String?, desktop: Boolean?, reveal: Boolean): JsonObject
    suspend fun sessionClose(): JsonObject

    suspend fun tabsList(): JsonObject
    suspend fun tabNew(sessionId: String, rawUrl: String?, desktop: Boolean?): BrowserResult
    suspend fun tabSwitch(tabId: String): JsonObject
    suspend fun tabClose(tabId: String): JsonObject

    suspend fun open(
        sessionId: String,
        rawUrl: String,
        newTab: Boolean,
        desktop: Boolean?,
        trace: BrowserTraceCall?,
    ): BrowserResult

    suspend fun observe(sessionId: String, arguments: JsonObject, trace: BrowserTraceCall?): BrowserResult

    suspend fun readPageContent(sessionId: String, request: BrowserReadRequest): Pair<String, BrowserReadOutcome>

    suspend fun captureScreenshot(
        sessionId: String,
        grid: Boolean,
        numbers: Boolean,
        quality: Int,
    ): Pair<JsonObject, String?>

    suspend fun waitFor(sessionId: String, condition: String, value: String, timeoutMs: Long): JsonObject

    suspend fun act(
        sessionId: String,
        command: JsonObject,
        waitText: String,
        trace: BrowserTraceCall?,
    ): BrowserResult

    suspend fun navigate(
        sessionId: String,
        action: BrowserHistoryAction,
        trace: BrowserTraceCall?,
    ): BrowserResult

    suspend fun pressKey(sessionId: String, keyName: String): JsonObject

    suspend fun touch(
        sessionId: String,
        action: String,
        x: Int?,
        y: Int?,
        fromX: Int?,
        fromY: Int?,
        toX: Int?,
        toY: Int?,
        durationMs: Long?,
    ): JsonObject

    suspend fun evalJs(sessionId: String, expression: String, timeoutMs: Long): JsonObject

    suspend fun cookies(sessionId: String, action: String, domain: String?): JsonObject

    suspend fun handoff(sessionId: String, reason: String, kind: String): JsonObject
}

/**
 * 跨平台浏览器后端统一分流路由器（按 `HostPlatform` 集中路由）。
 */
object BrowserBackendRouter {
    fun resolve(
        platform: HostPlatform,
        androidBackend: (() -> BrowserBackend)? = null,
        cdpBackend: (() -> BrowserBackend)? = null,
    ): BrowserBackend = when (platform) {
        HostPlatform.ANDROID -> requireNotNull(androidBackend) {
            "Android 平台必须注入 AndroidBrowserBackend"
        }.invoke()
        HostPlatform.WINDOWS, HostPlatform.LINUX -> requireNotNull(cdpBackend) {
            "${platform.wire} 平台必须注入 CdpBrowserBackend"
        }.invoke()
    }
}
