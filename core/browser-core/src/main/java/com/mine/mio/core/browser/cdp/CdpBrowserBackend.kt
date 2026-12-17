package com.mine.mio.core.browser.cdp

import com.mine.mio.core.browser.BrowserBackend
import com.mine.mio.core.browser.BrowserCookieHelper
import com.mine.mio.core.browser.BrowserHistoryAction
import com.mine.mio.core.browser.BrowserReadOutcome
import com.mine.mio.core.browser.BrowserReadRequest
import com.mine.mio.core.browser.BrowserResult
import com.mine.mio.core.browser.BrowserTraceCall
import com.mine.mio.core.browser.DEFAULT_BROWSER_ID
import com.mine.mio.core.browser.browserErrorPayload
import com.mine.mio.core.browser.browserUrl
import com.mine.mio.core.browser.resolveNewTabUrl
import com.mine.mio.core.browser.observeContentCommand
import com.mine.mio.core.browser.samePageUrl
import com.mine.mio.core.browser.string
import com.mine.mio.core.model.HostPlatform
import java.io.File
import java.net.URI
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Windows / Linux 跨平台无头 Chromium CDP 浏览器后端（实现统一 `BrowserBackend` 12 工具契约）。
 * 默认无头运行（`--headless=new` / `chrome-headless-shell`），零桌面弹窗、不抢焦点、保留持久 Cookie。
 */
class CdpBrowserBackend(
    override val platform: HostPlatform,
    private val processManager: CdpBrowserProcessManager,
    private val shotDir: File,
) : BrowserBackend {

    private val ops = Mutex()
    private val tabs = mutableListOf<CdpTabBridge>()
    private var activeTabId: String? = null
    private var nextTabSeq = 0

    private fun activeTab(): CdpTabBridge? = tabs.firstOrNull { it.id == activeTabId } ?: tabs.lastOrNull()

    private fun sessionPayload(status: String): JsonObject =
        CdpBrowserHelpers.buildSessionPayload(status, processManager.isRunning, tabs, activeTab())

    override suspend fun sessionStatus(): JsonObject = ops.withLock { sessionPayload("ready") }

    override suspend fun sessionStart(
        sessionId: String,
        rawUrl: String?,
        desktop: Boolean?,
        reveal: Boolean,
    ): JsonObject = ops.withLock {
        val resolved = resolveNewTabUrl(rawUrl)
            ?: return@withLock browserErrorPayload("invalid_url")
        val targetUrl = resolved.takeIf { it.isNotEmpty() }
        val tab = runCatching { ensureActiveTabLocked(desktop ?: true) }
            .getOrElse { return@withLock browserLaunchError(it) }
        if (desktop != null && tab.desktopMode != desktop) {
            tab.applyEmulation(desktop, processManager.browserUserAgent)
        }
        if (targetUrl != null) {
            val res = CdpBrowserActions.navigateAndAwait(tab, targetUrl, "ready")
            return@withLock sessionPayload(res.status)
        }
        sessionPayload("ready")
    }

    override suspend fun sessionClose(): JsonObject = ops.withLock {
        closeAllTabsLocked()
        processManager.shutdownBrowser()
        buildJsonObject {
            put("status", "closed")
            put("browser_id", DEFAULT_BROWSER_ID)
            put("running", false)
            put("cookies_preserved", true)
        }
    }

    override suspend fun tabsList(): JsonObject = ops.withLock { sessionPayload("ready") }

    override suspend fun tabNew(sessionId: String, rawUrl: String?, desktop: Boolean?): BrowserResult = ops.withLock {
        val targetUrl = resolveNewTabUrl(rawUrl)
            ?: return@withLock BrowserResult("invalid_url")
        val tab = runCatching { createTabLocked(desktop ?: true) }
            .getOrElse { return@withLock BrowserResult("unavailable", url = it.message) }
        activeTabId = tab.id
        val meta = buildJsonObject {
            put("browser_id", DEFAULT_BROWSER_ID)
            put("tab_id", tab.id)
        }
        if (targetUrl.isBlank()) return@withLock BrowserResult("ready", url = "", content = meta)
        CdpBrowserActions.navigateAndAwait(tab, targetUrl, "ready").copy(content = meta)
    }

    override suspend fun tabSwitch(tabId: String): JsonObject = ops.withLock {
        val target = tabs.firstOrNull { it.id == tabId } ?: return@withLock browserErrorPayload("tab_not_found")
        activeTabId = target.id
        runCatching {
            target.connection.send("Target.activateTarget", buildJsonObject { put("targetId", target.targetId) })
        }
        sessionPayload("ready")
    }

    override suspend fun tabClose(tabId: String): JsonObject = ops.withLock {
        if (tabId == "all") {
            closeAllTabsLocked()
            return@withLock sessionPayload("ready")
        }
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx < 0) return@withLock browserErrorPayload("tab_not_found")
        val removed = tabs.removeAt(idx)
        removed.close()
        runCatching {
            removed.connection.send("Target.closeTarget", buildJsonObject { put("targetId", removed.targetId) })
        }
        if (activeTabId == tabId) activeTabId = tabs.getOrNull(idx.coerceAtMost(tabs.lastIndex))?.id
        sessionPayload("ready")
    }

    override suspend fun open(
        sessionId: String,
        rawUrl: String,
        newTab: Boolean,
        desktop: Boolean?,
        trace: BrowserTraceCall?,
    ): BrowserResult = ops.withLock {
        val url = browserUrl(rawUrl) ?: return@withLock BrowserResult("invalid_url")
        if (newTab) {
            val tab = runCatching { createTabLocked(desktop ?: true) }
                .getOrElse { return@withLock BrowserResult("unavailable", url = it.message) }
            activeTabId = tab.id
            return@withLock CdpBrowserHelpers.withHistoryTrace(trace, tab) {
                CdpBrowserActions.navigateAndAwait(tab, url, "ready").copy(
                    content = buildJsonObject { put("browser_id", DEFAULT_BROWSER_ID); put("tab_id", tab.id) },
                )
            }
        }
        val tab = runCatching { ensureActiveTabLocked(desktop ?: true) }
            .getOrElse { return@withLock BrowserResult("unavailable", url = it.message) }
        if (desktop != null && tab.desktopMode != desktop) {
            tab.applyEmulation(desktop, processManager.browserUserAgent)
        }
        CdpBrowserHelpers.withHistoryTrace(trace, tab) {
            if (samePageUrl(tab.snapshot?.url, url)) return@withHistoryTrace BrowserResult("ready", tab.snapshot)
            CdpBrowserActions.navigateAndAwait(tab, url, "ready")
        }
    }

    override suspend fun observe(sessionId: String, arguments: JsonObject, trace: BrowserTraceCall?): BrowserResult =
        ops.withLock {
            val tab = activeTab() ?: return@withLock BrowserResult("no_page")
            CdpBrowserHelpers.withHistoryTrace(trace, tab) {
                tab.loadFailure?.let { return@withHistoryTrace it.toResult() }
                if (tab.snapshot == null) {
                    tab.requestSnapshot()
                    withTimeoutOrNull(1_500L) { tab.snapshotSignal.first { tab.snapshot != null || tab.loadFailure != null } }
                }
                tab.loadFailure?.let { return@withHistoryTrace it.toResult() }
                val docId = tab.snapshot?.documentId ?: return@withHistoryTrace BrowserResult("page_loading", url = tab.url)
                val reply = tab.request(observeContentCommand(arguments))
                    ?: return@withHistoryTrace BrowserResult("page_loading", tab.snapshot, url = tab.url)
                if (tab.snapshot?.documentId != docId) {
                    return@withHistoryTrace BrowserResult("page_loading", tab.snapshot, url = tab.url)
                }
                BrowserResult("ready", tab.snapshot, reply.string("text"), tab.url, content = reply)
            }
        }

    override suspend fun readPageContent(
        sessionId: String,
        request: BrowserReadRequest,
    ): Pair<String, BrowserReadOutcome> = ops.withLock {
        val tab = activeTab() ?: return@withLock "" to BrowserReadOutcome.Fail("no_page", "no_page")
        CdpBrowserHelpers.readPage(tab, request)
    }

    override suspend fun captureScreenshot(
        sessionId: String,
        grid: Boolean,
        numbers: Boolean,
        quality: Int,
    ): Pair<JsonObject, String?> = ops.withLock {
        val tab = activeTab() ?: return@withLock browserErrorPayload("no_page") to null
        if (numbers) {
            tab.sendDisplay(numbers = true)
            delay(80L)
        }
        val b64 = try {
            val res = tab.connection.send(
                "Page.captureScreenshot",
                buildJsonObject {
                    put("format", "jpeg")
                    put("quality", quality.coerceIn(40, 95))
                },
                sessionId = tab.rootSessionId,
                timeoutMs = 10_000L,
            )
            res.string("data")
        } finally {
            if (numbers) tab.sendDisplay(numbers = false)
        }
        if (b64.isNullOrBlank()) return@withLock browserErrorPayload("screenshot_failed") to null
        val saved = CdpScreenshotProcessor.saveFromBase64(
            base64Data = b64,
            shotDir = shotDir,
            viewportWidth = tab.viewportWidth,
            viewportHeight = tab.viewportHeight,
            grid = grid,
            quality = quality,
        ) ?: return@withLock browserErrorPayload("screenshot_failed") to null
        val payload = buildJsonObject {
            put("status", "ready")
            put("browser_id", DEFAULT_BROWSER_ID)
            put("url", tab.url)
            put("title", tab.title)
            put("coordinate_space", "0..1000")
            put("grid", grid)
            put("viewport_width", saved.viewportWidth)
            put("viewport_height", saved.viewportHeight)
        }
        payload to "file://${saved.file.absolutePath}"
    }

    override suspend fun waitFor(sessionId: String, condition: String, value: String, timeoutMs: Long): JsonObject =
        ops.withLock { CdpBrowserActions.waitFor(activeTab(), condition, value, timeoutMs) }

    override suspend fun act(
        sessionId: String,
        command: JsonObject,
        waitText: String,
        trace: BrowserTraceCall?,
    ): BrowserResult = ops.withLock {
        val tab = activeTab() ?: return@withLock BrowserResult("no_page")
        CdpBrowserHelpers.withHistoryTrace(trace, tab) { CdpBrowserActions.performAct(tab, command, waitText) }
    }

    override suspend fun navigate(
        sessionId: String,
        action: BrowserHistoryAction,
        trace: BrowserTraceCall?,
    ): BrowserResult = ops.withLock {
        val tab = activeTab() ?: return@withLock BrowserResult("no_page")
        CdpBrowserHelpers.withHistoryTrace(trace, tab) { CdpBrowserActions.performHistoryNavigation(tab, action) }
    }

    override suspend fun pressKey(sessionId: String, keyName: String): JsonObject = ops.withLock {
        val tab = activeTab() ?: return@withLock browserErrorPayload("no_page")
        val beforeUrl = tab.url
        if (!CdpInputDispatcher.pressKey(tab.connection, tab.rootSessionId, keyName)) {
            return@withLock browserErrorPayload("unsupported_key")
        }
        delay(220L)
        buildJsonObject {
            put("status", "dispatched")
            put("key", keyName)
            put("url", tab.url)
            put("title", tab.title)
            put("navigated", !samePageUrl(beforeUrl, tab.url))
        }
    }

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
    ): JsonObject = ops.withLock {
        val tab = activeTab() ?: return@withLock browserErrorPayload("no_page")
        CdpBrowserActions.touch(tab, action, x, y, fromX, fromY, toX, toY, durationMs)
    }

    override suspend fun evalJs(sessionId: String, expression: String, timeoutMs: Long): JsonObject = ops.withLock {
        val tab = activeTab() ?: return@withLock browserErrorPayload("no_page")
        CdpBrowserHelpers.evalJs(tab, expression, timeoutMs)
    }

    override suspend fun cookies(sessionId: String, action: String, domain: String?): JsonObject = ops.withLock {
        val tab = activeTab()
        val resolvedDomain = domain?.let(BrowserCookieHelper::normalizeCookieDomain)
            ?: tab?.url?.let { runCatching { URI(it).host }.getOrNull() }?.let(BrowserCookieHelper::normalizeCookieDomain)
            ?: return@withLock buildJsonObject {
                put("status", "domain_required")
                put("browser_id", DEFAULT_BROWSER_ID)
                put("error", "当前无可用活跃页域名，请显式传入 domain（如 github.com）或先打开目标网页。")
            }
        val active = tab ?: runCatching { ensureActiveTabLocked(desktop = true) }
            .getOrElse { return@withLock browserLaunchError(it) }
        CdpBrowserHelpers.handleCookies(active, action, resolvedDomain)
    }

    override suspend fun handoff(sessionId: String, reason: String, kind: String): JsonObject = ops.withLock {
        val tab = activeTab()
        buildJsonObject {
            put("status", "handoff_requested")
            put("browser_id", DEFAULT_BROWSER_ID)
            put("headless", true)
            put("manual", true)
            put("kind", kind)
            put("reason", reason)
            put("url", tab?.url.orEmpty())
            put("title", tab?.title.orEmpty())
            put("instruction", "当前服务端运行在无头浏览器模式，无法弹出本地交互窗口。请告知用户需人工完成该步骤，切勿尝试绕过验证码。")
        }
    }

    private suspend fun ensureActiveTabLocked(desktop: Boolean): CdpTabBridge {
        val existing = activeTab()
        if (existing != null && !existing.connection.isClosed && processManager.isRunning) return existing
        closeAllTabsLocked()
        return createTabLocked(desktop).also { activeTabId = it.id }
    }

    private suspend fun createTabLocked(desktop: Boolean): CdpTabBridge {
        if (tabs.size >= MAX_TABS) {
            throw CdpProtocolException("浏览器标签页已达上限（$MAX_TABS），请先关闭不再使用的标签页。")
        }
        val conn = processManager.ensureConnected()
        val created = conn.send("Target.createTarget", buildJsonObject { put("url", "about:blank") })
        val targetId = created.string("targetId") ?: throw CdpProtocolException("Target.createTarget 未返回 targetId")
        val attached = conn.send(
            "Target.attachToTarget",
            buildJsonObject { put("targetId", targetId); put("flatten", true) },
        )
        val sid = attached.string("sessionId") ?: throw CdpProtocolException("Target.attachToTarget 未返回 sessionId")
        val tab = CdpTabBridge("tab-${++nextTabSeq}", targetId, sid, conn, desktopMode = desktop)
        tab.initialize(processManager.browserUserAgent)
        tabs += tab
        return tab
    }

    private fun closeAllTabsLocked() {
        tabs.forEach { it.close() }
        tabs.clear()
        activeTabId = null
    }

    private fun browserLaunchError(t: Throwable): JsonObject = buildJsonObject {
        put("status", "unavailable")
        put("browser_id", DEFAULT_BROWSER_ID)
        put("error", t.message ?: "浏览器不可用")
    }

    private companion object {
        const val MAX_TABS = 12
    }
}
