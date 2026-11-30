package com.mine.mio.core.browser

import android.content.Context
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.HostPlatform
import kotlinx.serialization.json.JsonObject

/**
 * Android 端浏览器后端适配壳：将统一 `BrowserBackend` 12 工具端口完整委托给全局多标签 WebView `BrowserSession`，零行为回退。
 */
class AndroidBrowserBackend(
    private val session: BrowserSession,
    private val context: Context,
) : BrowserBackend {

    override val platform: HostPlatform = HostPlatform.ANDROID

    override suspend fun sessionStatus(): JsonObject = session.sessionStatus()

    override suspend fun sessionStart(
        sessionId: String,
        rawUrl: String?,
        desktop: Boolean?,
        reveal: Boolean,
    ): JsonObject = session.sessionStart(sessionId, rawUrl, desktop, reveal)

    override suspend fun sessionClose(): JsonObject = session.sessionClose()

    override suspend fun tabsList(): JsonObject = session.tabsList()

    override suspend fun tabNew(sessionId: String, rawUrl: String?, desktop: Boolean?): BrowserResult =
        session.tabNew(sessionId, rawUrl, desktop)

    override suspend fun tabSwitch(tabId: String): JsonObject = session.tabSwitch(tabId)

    override suspend fun tabClose(tabId: String): JsonObject = session.tabClose(tabId)

    override suspend fun open(
        sessionId: String,
        rawUrl: String,
        newTab: Boolean,
        desktop: Boolean?,
        trace: BrowserTraceCall?,
    ): BrowserResult = session.openEnhanced(sessionId, rawUrl, newTab, desktop, trace)

    override suspend fun observe(sessionId: String, arguments: JsonObject, trace: BrowserTraceCall?): BrowserResult =
        session.observe(sessionId, arguments, trace)

    override suspend fun readPageContent(
        sessionId: String,
        request: BrowserReadRequest,
    ): Pair<String, BrowserReadOutcome> = session.readPageContent(context, sessionId, request)

    override suspend fun captureScreenshot(
        sessionId: String,
        grid: Boolean,
        numbers: Boolean,
        quality: Int,
    ): Pair<JsonObject, String?> = session.captureScreenshot(context, sessionId, grid, numbers, quality)

    override suspend fun waitFor(sessionId: String, condition: String, value: String, timeoutMs: Long): JsonObject =
        session.waitFor(sessionId, condition, value, timeoutMs)

    override suspend fun act(
        sessionId: String,
        command: JsonObject,
        waitText: String,
        trace: BrowserTraceCall?,
    ): BrowserResult = session.act(sessionId, command, waitText, trace)

    override suspend fun navigate(
        sessionId: String,
        action: BrowserHistoryAction,
        trace: BrowserTraceCall?,
    ): BrowserResult = session.navigate(sessionId, action, trace)

    override suspend fun pressKey(sessionId: String, keyName: String): JsonObject =
        session.pressKey(sessionId, keyName)

    override suspend fun touch(
        sessionId: String,
        action: String,
        x: Int?,
        y: Int?,
        fromX: Int?,
        fromY: Int?,
        toX: Int?,
        toY: Int?,
        durationMs: Long?,
    ): JsonObject = session.touch(sessionId, action, x, y, fromX, fromY, toX, toY, durationMs)

    override suspend fun evalJs(sessionId: String, expression: String, timeoutMs: Long): JsonObject =
        session.evalJs(sessionId, expression, timeoutMs)

    override suspend fun cookies(sessionId: String, action: String, domain: String?): JsonObject =
        session.cookies(sessionId, action, domain)

    override suspend fun handoff(sessionId: String, reason: String, kind: String): JsonObject =
        session.handoff(sessionId, reason, kind)
}

/**
 * Android 端浏览器工具组装配入口（兼容原签名，经统一 `BrowserBackendRouter` 分流至 `AndroidBrowserBackend`）。
 */
fun browserTools(session: BrowserSession, context: Context): List<Tool> {
    val backend = BrowserBackendRouter.resolve(
        platform = HostPlatform.ANDROID,
        androidBackend = { AndroidBrowserBackend(session, context) },
    )
    return browserTools(backend)
}
