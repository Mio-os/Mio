package com.mine.mio.core.browser

import android.app.Activity
import android.webkit.WebSettings
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 实例生命周期、多标签与人工交接操作（自 BrowserSession 拆出守 300 行硬门）。
internal suspend fun BrowserSession.sessionStatus(): JsonObject = runSerialized {
    buildSessionPayload(status = "ready")
}

internal suspend fun BrowserSession.sessionStart(
    sessionId: String,
    rawUrl: String?,
    desktop: Boolean?,
    reveal: Boolean,
): JsonObject = runSerialized {
    val owner = core.activity?.takeIf { core.foreground } ?: return@runSerialized browserErrorPayload("needs_foreground")
    if (core.manual && !rawUrl.isNullOrBlank()) return@runSerialized browserErrorPayload("manual_control")
    core.ownerSessionId = sessionId
    val resolved = resolveNewTabUrl(rawUrl)
        ?: return@runSerialized browserErrorPayload("invalid_url")
    val targetUrl = resolved.takeIf { it.isNotEmpty() }
    if (reveal) core.revealSequence++
    var createdNewTab = false
    val tab = core.activeTab() ?: run {
        createdNewTab = true
        core.createTab(owner, targetUrl.orEmpty(), desktop == true).also(core::activateTab)
    }
    if (desktop != null && tab.desktopMode != desktop) applyDesktopSetting(tab, desktop)
    if (targetUrl != null) {
        val navResult = loadInTab(tab, owner, targetUrl, rollbackTabOnNoBridge = createdNewTab)
        if (navResult.status == "manual_only") {
            return@runSerialized buildSessionPayload(status = "manual_only")
        }
        if (reveal) awaitPanelLaidOut(tab)
        return@runSerialized buildSessionPayload(status = navResult.status)
    }
    core.publishState()
    if (reveal) awaitPanelLaidOut(tab)
    buildSessionPayload(status = "ready")
}

private suspend fun BrowserSession.awaitPanelLaidOut(tab: BrowserTabRuntime) {
    repeat(12) {
        val v = tab.view
        if (core.pauseGate.isPanelVisible && v != null && v.width > 0 && v.height > 0) return
        delay(25L)
    }
}

internal suspend fun BrowserSession.sessionClose(): JsonObject = runSerialized {
    core.release()
    buildJsonObject {
        put("status", "closed")
        put("browser_id", DEFAULT_BROWSER_ID)
        put("running", false)
        put("cookies_preserved", true)
    }
}

internal suspend fun BrowserSession.tabsList(): JsonObject = runSerialized {
    buildSessionPayload(status = "ready")
}

internal suspend fun BrowserSession.tabNew(
    sessionId: String,
    rawUrl: String?,
    desktop: Boolean?,
): BrowserResult = runSerialized {
    val owner = core.activity?.takeIf { core.foreground } ?: return@runSerialized BrowserResult("needs_foreground")
    if (core.manual) return@runSerialized BrowserResult("manual_control")
    core.ownerSessionId = sessionId
    val targetUrl = resolveNewTabUrl(rawUrl)
        ?: return@runSerialized BrowserResult("invalid_url")
    val tab = core.createTab(owner, targetUrl, desktop == true)
    core.activateTab(tab)
    if (targetUrl.isBlank()) {
        return@runSerialized BrowserResult("ready", url = "", content = buildTabMeta(tab))
    }
    val res = loadInTab(tab, owner, targetUrl, rollbackTabOnNoBridge = true)
    if (res.status == "manual_only") return@runSerialized res
    res.copy(content = buildTabMeta(tab))
}

internal suspend fun BrowserSession.tabSwitch(tabId: String): JsonObject = runSerialized {
    val target = core.tabs.firstOrNull { it.id == tabId }
        ?: return@runSerialized browserErrorPayload("tab_not_found")
    core.activateTab(target)
    buildSessionPayload(status = "ready")
}

internal suspend fun BrowserSession.tabClose(tabId: String): JsonObject = runSerialized {
    if (tabId == "all") {
        core.release()
        return@runSerialized buildSessionPayload(status = "ready")
    }
    if (core.tabs.none { it.id == tabId }) return@runSerialized browserErrorPayload("tab_not_found")
    core.closeTab(tabId)
    buildSessionPayload(status = "ready")
}

internal suspend fun BrowserSession.openEnhanced(
    sessionId: String,
    rawUrl: String,
    newTab: Boolean,
    desktop: Boolean?,
    trace: BrowserTraceCall?,
): BrowserResult {
    if (newTab) return tabNew(sessionId, rawUrl, desktop)
    return open(sessionId, rawUrl, trace, desktop)
}

internal fun selectBrowserOpenTab(
    active: BrowserTabRuntime?,
    desktop: Boolean?,
    create: (Boolean) -> BrowserTabRuntime,
): BrowserTabRuntime {
    val tab = active ?: create(desktop == true)
    if (desktop != null && tab.desktopMode != desktop) applyDesktopSetting(tab, desktop)
    return tab
}

internal suspend fun BrowserSession.handoff(sessionId: String, reason: String, kind: String): JsonObject = runSerialized {
    val owner = core.activity ?: return@runSerialized browserErrorPayload("needs_foreground")
    core.ownerSessionId = sessionId
    val tab = core.activeTab() ?: core.createTab(owner, "").also(core::activateTab)
    core.manual = true
    core.picking = false
    core.selection = null
    tab.status = BrowserStatus.Manual
    core.revealSequence++
    core.publishState(pushDisplay = true)
    buildJsonObject {
        put("status", "handoff_requested")
        put("browser_id", DEFAULT_BROWSER_ID)
        put("manual", true)
        put("kind", kind)
        put("reason", reason)
        put("url", tab.url)
        put("title", tab.title)
        put("instruction", "已展开浏览器并切换为手动接管。请暂停调用浏览器写工具，并告知用户完成操作后通知你继续。")
    }
}

private suspend fun BrowserSession.loadInTab(
    tab: BrowserTabRuntime,
    owner: Activity,
    url: String,
    rollbackTabOnNoBridge: Boolean = false,
): BrowserResult {
    val view = tab.view ?: createBrowserView(owner, core.navigation, tab.desktopMode).also {
        tab.view = it; tab.bridge = core.attachBridge(tab, it); core.pauseGate.attach(it)
    }
    failIfBridgeMissing(tab, url, createdNewTab = rollbackTabOnNoBridge)?.let { return it }
    val before = checkNotNull(mutableState.value)
    tab.loadProgress = 10
    core.invalidateTab(tab, url, navigation = true)
    view.loadUrl(url)
    return state.awaitBrowserPage(before, "ready") { core.foreground }
}

private fun applyDesktopSetting(tab: BrowserTabRuntime, desktop: Boolean) {
    tab.desktopMode = desktop
    val view = tab.view ?: return
    val defaultUa = runCatching { WebSettings.getDefaultUserAgent(view.context) }
        .getOrDefault(view.settings.userAgentString.orEmpty())
    applyBrowserUserAgent(view.settings, desktop, defaultUa)
}

private fun buildTabMeta(tab: BrowserTabRuntime) = buildJsonObject {
    put("browser_id", DEFAULT_BROWSER_ID)
    put("tab_id", tab.id)
}

private fun BrowserSession.buildSessionPayload(status: String): JsonObject {
    val active = core.activeTab()
    return buildJsonObject {
        put("status", status)
        put("browser_id", DEFAULT_BROWSER_ID)
        put("running", core.tabs.isNotEmpty())
        val viewSized = active?.view?.let { it.width > 0 && it.height > 0 } == true
        put("visible", core.tabs.isNotEmpty() && core.pauseGate.isPanelVisible && viewSized)
        put("tab_count", core.tabs.size)
        active?.let {
            put("active_tab_id", it.id)
            put("url", it.url)
            put("title", it.title)
            put("desktop", it.desktopMode)
        }
        put("manual", core.manual)
        put("tabs", buildJsonArray {
            for (tab in core.tabs) add(buildJsonObject {
                put("tab_id", tab.id)
                put("title", tab.title)
                put("url", tab.url)
                put("active", tab.id == active?.id)
                put("loading", tab.status == BrowserStatus.Loading)
                put("progress", tab.loadProgress)
                put("desktop", tab.desktopMode)
            })
        })
    }
}
