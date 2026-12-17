package com.mine.mio.core.browser.cdp

import com.mine.mio.core.browser.BrowserHistoryAction
import com.mine.mio.core.browser.BrowserLoadFailure
import com.mine.mio.core.browser.BrowserResult
import com.mine.mio.core.browser.BrowserSnapshot
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.browser.BrowserTextSample
import com.mine.mio.core.browser.awaitNewBrowserText
import com.mine.mio.core.browser.boolean
import com.mine.mio.core.browser.browserErrorPayload
import com.mine.mio.core.browser.formVerification
import com.mine.mio.core.browser.intValue
import com.mine.mio.core.browser.normalizeThousandCoord
import com.mine.mio.core.browser.samePageUrl
import com.mine.mio.core.browser.string
import com.mine.mio.core.browser.withScrollMeasurement
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

// CDP 导航等待、页面动作（act）、历史跳转（navigate）、等待条件（waitFor）与键鼠触控实现（自 CdpBrowserBackend 拆出）。
internal object CdpBrowserActions {

    suspend fun navigateAndAwait(tab: CdpTabBridge, url: String, successStatus: String): BrowserResult {
        tab.prepareForNavigation(url)
        val nav = tab.connection.send("Page.navigate", buildJsonObject { put("url", url) }, sessionId = tab.rootSessionId)
        val errText = nav.string("errorText")
        if (!errText.isNullOrBlank()) {
            val failure = BrowserLoadFailure.network(url, -1, errText)
            tab.loadFailure = failure
            tab.status = BrowserStatus.Failed
            return failure.toResult()
        }
        return awaitPageReady(tab, successStatus)
    }

    suspend fun awaitPageReady(tab: CdpTabBridge, successStatus: String): BrowserResult {
        withTimeoutOrNull(12_000L) {
            tab.snapshotSignal.first { tab.loadFailure != null || tab.snapshot != null }
            if (tab.loadFailure == null && tab.snapshot != null && tab.loadProgress < 100) {
                withTimeoutOrNull(1_500L) {
                    tab.snapshotSignal.first { tab.loadFailure != null || tab.loadProgress >= 100 }
                }
            }
        }
        tab.loadFailure?.let { return it.toResult() }
        val snap = tab.snapshot ?: return BrowserResult("page_loading", url = tab.url)
        return BrowserResult(successStatus, snap)
    }

    suspend fun performHistoryNavigation(tab: CdpTabBridge, action: BrowserHistoryAction): BrowserResult {
        val hist = tab.connection.send("Page.getNavigationHistory", sessionId = tab.rootSessionId)
        val curIdx = hist.intValue("currentIndex") ?: 0
        val entries = hist["entries"]?.jsonArray.orEmpty()
        when (action) {
            BrowserHistoryAction.Reload -> {
                tab.prepareForNavigation(tab.url)
                tab.connection.send("Page.reload", sessionId = tab.rootSessionId)
            }
            BrowserHistoryAction.Back, BrowserHistoryAction.Forward -> {
                val targetIdx = curIdx + action.offset
                if (targetIdx !in entries.indices) {
                    return BrowserResult("no_history", tab.snapshot, url = tab.url)
                }
                val targetObj = entries[targetIdx].jsonObject
                val entryId = targetObj.intValue("id") ?: return BrowserResult("no_history", tab.snapshot, url = tab.url)
                tab.prepareForNavigation(targetObj.string("url").orEmpty())
                tab.connection.send(
                    "Page.navigateToHistoryEntry",
                    buildJsonObject { put("entryId", entryId) },
                    sessionId = tab.rootSessionId,
                )
            }
        }
        return awaitPageReady(tab, "navigation_observed")
    }

    suspend fun performAct(tab: CdpTabBridge, command: JsonObject, waitText: String): BrowserResult {
        val previous = tab.snapshot ?: return BrowserResult("page_loading")
        val startGen = tab.navigationGeneration
        val click = command.string("action") == "click"
        val req = buildJsonObject {
            command.forEach { (k, v) -> put(k, v) }
            if (waitText.isNotEmpty()) put("waitText", waitText)
            if (click) put("nativeTap", true)
        }
        val receipt = tab.request(req, timeoutMs = 4_000L)
        val rawAck = receipt?.string("status")
        val ack = if (rawAck == "native_tap_ready") {
            val pt = receipt["point"] as? JsonArray
            val u = (pt?.getOrNull(0) as? JsonPrimitive)?.floatOrNull
            val v = (pt?.getOrNull(1) as? JsonPrimitive)?.floatOrNull
            val tapped = u != null && v != null && CdpInputDispatcher.clickNormalized(
                tab.connection, tab.rootSessionId, tab.viewportWidth, tab.viewportHeight, u, v,
            )
            if (tapped) "dispatched" else tab.request(command)?.string("status")
        } else rawAck

        if (ack != null && ack != "dispatched" && !(click && ack == "result_unconfirmed")) {
            val content = tab.request(buildJsonObject { put("op", "observe") })?.string("text")
            return BrowserResult(ack, tab.snapshot, content)
        }
        val form = receipt?.formVerification()
        if (form != null && (waitText.isEmpty() || !form.verified)) {
            return BrowserResult(form.status, tab.snapshot, form = form)
        }
        val expectsNav = receipt?.boolean("topNavigationExpected") == true
        val observed = observeActionOutcome(
            tab = tab,
            previous = previous,
            startGen = startGen,
            click = click,
            expectsNav = expectsNav,
            dispatched = ack == "dispatched",
            measuredScroll = receipt?.string("scrollDocument") == previous.documentId,
        )
        val finalRes = if (waitText.isNotEmpty()) {
            val evidence = awaitNewBrowserText(receipt?.boolean("waitTextPresentBefore"), active = { true }) {
                val reply = tab.request(buildJsonObject {
                    put("op", "observe")
                    put("waitText", waitText)
                    receipt?.get("frameWait")?.let { put("frameWait", it) }
                })
                BrowserTextSample(reply?.boolean("waitTextPresent"), tab.snapshot, reply?.string("text"))
            }
            if (evidence.status == "expected_text_observed") evidence.copy(form = form) else observed.copy(form = form)
        } else observed
        return tab.loadFailure?.toResult() ?: finalRes.withScrollMeasurement(previous, receipt)
    }

    suspend fun waitFor(tab: CdpTabBridge?, condition: String, value: String, timeoutMs: Long): JsonObject {
        val start = System.currentTimeMillis()
        if (condition == "ms") {
            delay(timeoutMs.coerceIn(50L, 15_000L))
            return buildJsonObject {
                put("status", "condition_met")
                put("elapsed_ms", System.currentTimeMillis() - start)
                tab?.let { put("url", it.url); put("title", it.title) }
            }
        }
        val active = tab ?: return browserErrorPayload("no_page")
        val deadline = start + timeoutMs.coerceIn(50L, 15_000L)
        while (System.currentTimeMillis() <= deadline) {
            val matched = if (condition == "url_contains") {
                active.url.contains(value, ignoreCase = true)
            } else {
                active.request(buildJsonObject {
                    put("op", "wait_check")
                    put("condition", condition)
                    put("value", value)
                })?.boolean("matched") == true
            }
            if (matched) {
                return buildJsonObject {
                    put("status", "condition_met")
                    put("elapsed_ms", System.currentTimeMillis() - start)
                    put("url", active.url)
                    put("title", active.title)
                }
            }
            delay(150L)
        }
        return buildJsonObject {
            put("status", "timeout")
            put("elapsed_ms", System.currentTimeMillis() - start)
            put("url", active.url)
            put("title", active.title)
        }
    }

    suspend fun touch(
        tab: CdpTabBridge,
        action: String,
        x: Int?,
        y: Int?,
        fromX: Int?,
        fromY: Int?,
        toX: Int?,
        toY: Int?,
        durationMs: Long?,
    ): JsonObject {
        val beforeUrl = tab.url
        val ok = when (action) {
            "tap" -> x != null && y != null && CdpInputDispatcher.clickNormalized(
                tab.connection, tab.rootSessionId, tab.viewportWidth, tab.viewportHeight,
                normalizeThousandCoord(x), normalizeThousandCoord(y),
            )
            "double_tap" -> x != null && y != null && CdpInputDispatcher.doubleClickNormalized(
                tab.connection, tab.rootSessionId, tab.viewportWidth, tab.viewportHeight,
                normalizeThousandCoord(x), normalizeThousandCoord(y),
            )
            "long_press" -> x != null && y != null && CdpInputDispatcher.clickNormalized(
                tab.connection, tab.rootSessionId, tab.viewportWidth, tab.viewportHeight,
                normalizeThousandCoord(x), normalizeThousandCoord(y), holdMs = durationMs ?: 600L,
            )
            "swipe" -> fromX != null && fromY != null && toX != null && toY != null && CdpInputDispatcher.swipeNormalized(
                tab.connection, tab.rootSessionId, tab.viewportWidth, tab.viewportHeight,
                normalizeThousandCoord(fromX), normalizeThousandCoord(fromY),
                normalizeThousandCoord(toX), normalizeThousandCoord(toY), durationMs ?: 320L,
            )
            else -> return browserErrorPayload("invalid_action")
        }
        if (!ok) return browserErrorPayload("invalid_coordinates")
        delay(280L)
        return buildJsonObject {
            put("status", "dispatched")
            put("action", action)
            put("url", tab.url)
            put("title", tab.title)
            put("navigated", !samePageUrl(beforeUrl, tab.url))
        }
    }

    private suspend fun observeActionOutcome(
        tab: CdpTabBridge,
        previous: BrowserSnapshot,
        startGen: Long,
        click: Boolean,
        expectsNav: Boolean,
        dispatched: Boolean,
        measuredScroll: Boolean,
    ): BrowserResult {
        val start = System.currentTimeMillis()
        val deadline = start + 9_000L
        while (System.currentTimeMillis() < deadline) {
            tab.loadFailure?.let { return it.toResult() }
            val snap = tab.snapshot
            val nativeNav = tab.navigationGeneration != startGen
            val newPage = snap != null && (snap.documentId != previous.documentId || !samePageUrl(snap.url, previous.url))
            if (newPage && (!nativeNav || tab.loadProgress >= 100)) {
                delay(180L)
                val text = tab.request(buildJsonObject { put("op", "observe") })?.string("text")
                return BrowserResult("navigation_observed", tab.snapshot, text)
            }
            val pending = nativeNav || expectsNav || newPage
            val changed = snap != null && (snap.elements != previous.elements || snap.revision != previous.revision)
            if (!pending && (System.currentTimeMillis() - start >= 500L || (!click && (changed || measuredScroll)))) {
                val status = when {
                    changed -> "page_changed"
                    dispatched -> "dispatched"
                    else -> "result_unconfirmed"
                }
                val text = if (status == "page_changed") tab.request(buildJsonObject { put("op", "observe") })?.string("text") else null
                return BrowserResult(status, snap, text)
            }
            delay(60L)
        }
        return BrowserResult(if (tab.navigationGeneration != startGen) "page_loading" else "result_unconfirmed", tab.snapshot, url = tab.url)
    }
}
