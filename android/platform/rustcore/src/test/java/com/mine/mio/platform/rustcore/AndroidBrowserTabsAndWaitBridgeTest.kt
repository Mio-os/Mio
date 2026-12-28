package com.mine.mio.platform.rustcore

import com.mine.mio.core.browser.BrowserBackend
import com.mine.mio.core.browser.BrowserHistoryAction
import com.mine.mio.core.browser.BrowserReadOutcome
import com.mine.mio.core.browser.BrowserReadRequest
import com.mine.mio.core.browser.BrowserResult
import com.mine.mio.core.browser.BrowserTraceCall
import com.mine.mio.core.browser.resolveNewTabUrl
import com.mine.mio.core.model.HostPlatform
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * BUG-0018 & BUG-0019 Android 宿主桥回归单测：
 * - `browser/new_tab` 支持省略/null/空串/纯空白/about:blank（大小写不敏感）并拒绝危险 URL；
 * - `browser/wait` 严格解析 50..15000ms（杜绝 `optInt` 吞掉 64 位溢出 `99999999999` 与 `ms` 截断为 5000ms）。
 */
class AndroidBrowserTabsAndWaitBridgeTest {
    private val json = Json { ignoreUnknownKeys = true }

    private class StatefulMockBrowserBackend : BrowserBackend {
        override val platform: HostPlatform = HostPlatform.ANDROID
        val tabs = mutableListOf(
            mutableMapOf<String, Any>("id" to "tab-1", "url" to "https://init.test", "active" to true),
        )
        val waitCalls = mutableListOf<Triple<String, String, Long>>()
        var lastNewTabDesktop: Boolean? = null

        override suspend fun sessionStatus(): JsonObject = tabsList()
        override suspend fun sessionStart(sessionId: String, rawUrl: String?, desktop: Boolean?, reveal: Boolean): JsonObject = tabsList()
        override suspend fun sessionClose(): JsonObject = buildJsonObject { put("status", "closed") }
        override suspend fun tabsList(): JsonObject = buildJsonObject {
            put("status", "ready")
            put(
                "tabs",
                buildJsonArray {
                    for (t in tabs) {
                        add(
                            buildJsonObject {
                                put("tab_id", t["id"] as String)
                                put("url", t["url"] as String)
                                put("title", "")
                                put("active", t["active"] as Boolean)
                            },
                        )
                    }
                },
            )
        }

        override suspend fun tabNew(sessionId: String, rawUrl: String?, desktop: Boolean?): BrowserResult {
            lastNewTabDesktop = desktop
            val resolved = resolveNewTabUrl(rawUrl) ?: return BrowserResult("invalid_url")
            tabs.forEach { it["active"] = false }
            val newId = "tab-${tabs.size + 1}"
            tabs += mutableMapOf("id" to newId, "url" to resolved, "active" to true)
            return BrowserResult(
                status = "ready",
                url = resolved,
                content = buildJsonObject { put("tab_id", newId) },
            )
        }

        override suspend fun tabSwitch(tabId: String): JsonObject = buildJsonObject { put("status", "ready") }
        override suspend fun tabClose(tabId: String): JsonObject = buildJsonObject { put("status", "ready") }
        override suspend fun open(sessionId: String, rawUrl: String, newTab: Boolean, desktop: Boolean?, trace: BrowserTraceCall?): BrowserResult = BrowserResult("ready")
        override suspend fun observe(sessionId: String, arguments: JsonObject, trace: BrowserTraceCall?): BrowserResult = BrowserResult("ready")
        override suspend fun readPageContent(sessionId: String, request: BrowserReadRequest): Pair<String, BrowserReadOutcome> = error("unused")
        override suspend fun captureScreenshot(sessionId: String, grid: Boolean, numbers: Boolean, quality: Int): Pair<JsonObject, String?> = buildJsonObject {} to null
        override suspend fun waitFor(sessionId: String, condition: String, value: String, timeoutMs: Long): JsonObject {
            waitCalls += Triple(condition, value, timeoutMs)
            return buildJsonObject {
                put("status", "condition_met")
                put("elapsed_ms", timeoutMs)
            }
        }

        override suspend fun act(sessionId: String, command: JsonObject, waitText: String, trace: BrowserTraceCall?): BrowserResult = BrowserResult("dispatched")
        override suspend fun navigate(sessionId: String, action: BrowserHistoryAction, trace: BrowserTraceCall?): BrowserResult = BrowserResult("dispatched")
        override suspend fun pressKey(sessionId: String, keyName: String): JsonObject = buildJsonObject {}
        override suspend fun touch(sessionId: String, action: String, x: Int?, y: Int?, fromX: Int?, fromY: Int?, toX: Int?, toY: Int?, durationMs: Long?): JsonObject = buildJsonObject {}
        override suspend fun evalJs(sessionId: String, expression: String, timeoutMs: Long): JsonObject = buildJsonObject { put("status", "ready"); put("result", "null") }
        override suspend fun cookies(sessionId: String, action: String, domain: String?): JsonObject = buildJsonObject {}
        override suspend fun handoff(sessionId: String, reason: String, kind: String): JsonObject = buildJsonObject {}
    }

    @Test
    fun `browser new_tab supports blank tab variants and rejects dangerous URLs`() {
        val backend = StatefulMockBrowserBackend()
        val bridge = AndroidRustHostBridge(browserProvider = { backend })

        val blankPayloads = listOf(
            "{}",
            """{"url":null}""",
            """{"url":""}""",
            """{"url":"   "}""",
            """{"url":"about:blank"}""",
            """{"url":"ABOUT:BLANK"}""",
        )
        var expectedCount = 1
        for (payload in blankPayloads) {
            val resp = json.parseToJsonElement(bridge.dispatch("browser", "new_tab", payload)).jsonObject
            assertTrue(resp["ok"]!!.jsonPrimitive.boolean, "expected ok for $payload, got: $resp")
            expectedCount++
            val data = resp["data"]!!.jsonObject
            assertEquals("tab-$expectedCount", data["tabId"]!!.jsonPrimitive.content)
            assertEquals("about:blank", data["url"]!!.jsonPrimitive.content)
            assertTrue(data["active"]!!.jsonPrimitive.boolean)
        }

        val urlResp = json.parseToJsonElement(
            bridge.dispatch("browser", "new_tab", """{"url":"https://example.com/a","desktop":true}"""),
        ).jsonObject
        assertTrue(urlResp["ok"]!!.jsonPrimitive.boolean)
        expectedCount++
        assertEquals("https://example.com/a", urlResp["data"]!!.jsonObject["url"]!!.jsonPrimitive.content)
        assertEquals(true, backend.lastNewTabDesktop)

        val listed = json.parseToJsonElement(bridge.dispatch("browser", "list_tabs", "{}")).jsonObject
        assertEquals(expectedCount, listed["data"]!!.jsonArray.size)

        // 反例：危险协议 URL 必拒收且不泄露标签
        for (badUrl in listOf("javascript:alert(1)", "file:///etc/passwd", "data:text/html,hi")) {
            val err = json.parseToJsonElement(
                bridge.dispatch("browser", "new_tab", """{"url":"$badUrl"}"""),
            ).jsonObject
            assertFalse(err["ok"]!!.jsonPrimitive.boolean, "must reject $badUrl")
        }
        assertEquals(expectedCount, backend.tabs.size)
    }

    @Test
    fun `browser wait enforces strict 50 to 15000ms bounds including 64-bit overflow rejection`() {
        val backend = StatefulMockBrowserBackend()
        val bridge = AndroidRustHostBridge(browserProvider = { backend })

        // 正例：ms 省略/null 默认 1000ms，50ms 与 15000ms 原样透传（不截断 5000ms）
        for ((payload, expectedMs) in listOf(
            """{"condition":"ms"}""" to 1_000L,
            """{"condition":"ms","timeoutMs":null}""" to 1_000L,
            """{"condition":"ms","timeoutMs":50}""" to 50L,
            """{"condition":"ms","timeoutMs":15000}""" to 15_000L,
        )) {
            val resp = json.parseToJsonElement(bridge.dispatch("browser", "wait", payload)).jsonObject
            assertTrue(resp["ok"]!!.jsonPrimitive.boolean, "expected ok for $payload, got: $resp")
            assertEquals(expectedMs, backend.waitCalls.last().third)
        }

        // 反例：ms 越界、0、负数、64 位整数溢出、超大整数、浮点、字符串、布尔、缺 condition 必拒收
        val callsBeforeBad = backend.waitCalls.size
        for (badPayload in listOf(
            """{"condition":"ms","timeoutMs":0}""",
            """{"condition":"ms","timeoutMs":-100}""",
            """{"condition":"ms","timeoutMs":49}""",
            """{"condition":"ms","timeoutMs":15001}""",
            """{"condition":"ms","timeoutMs":999999}""",
            """{"condition":"ms","timeoutMs":99999999999}""",
            """{"condition":"ms","timeoutMs":9999999999999999999999}""",
            """{"condition":"ms","timeoutMs":100.5}""",
            """{"condition":"ms","timeoutMs":"1000"}""",
            """{"condition":"ms","timeoutMs":true}""",
            """{}""",
            """{"condition":"unknown","value":"x"}""",
        )) {
            val resp = json.parseToJsonElement(bridge.dispatch("browser", "wait", badPayload)).jsonObject
            assertFalse(resp["ok"]!!.jsonPrimitive.boolean, "must reject $badPayload, got: $resp")
            if (badPayload.contains("timeoutMs")) {
                assertTrue(
                    resp["error"]!!.jsonPrimitive.content.contains("50..15000"),
                    "error for $badPayload must state 50..15000, got: ${resp["error"]}",
                )
            }
        }
        assertEquals(callsBeforeBad, backend.waitCalls.size, "rejected waits must not call backend")

        // 正例：条件等待 0 / null / 省略默认 5000ms，50 与 15000 合法
        for ((payload, expectedMs) in listOf(
            """{"condition":"text_appear","value":"Ready"}""" to 5_000L,
            """{"condition":"text_appear","value":"Ready","timeoutMs":null}""" to 5_000L,
            """{"condition":"text_appear","value":"Ready","timeoutMs":0}""" to 5_000L,
            """{"condition":"url_contains","value":"home","timeoutMs":50}""" to 50L,
            """{"condition":"url_contains","value":"home","timeoutMs":15000}""" to 15_000L,
        )) {
            val resp = json.parseToJsonElement(bridge.dispatch("browser", "wait", payload)).jsonObject
            assertTrue(resp["ok"]!!.jsonPrimitive.boolean, "expected ok for $payload, got: $resp")
            assertEquals(expectedMs, backend.waitCalls.last().third)
        }

        // 反例：条件等待负数、1..49、>15000、64 位溢出、缺 value 必拒收
        for (badCond in listOf(
            """{"condition":"text_appear","value":"Ready","timeoutMs":-1}""",
            """{"condition":"text_appear","value":"Ready","timeoutMs":1}""",
            """{"condition":"text_appear","value":"Ready","timeoutMs":49}""",
            """{"condition":"text_appear","value":"Ready","timeoutMs":15001}""",
            """{"condition":"url_contains","value":"home","timeoutMs":99999999999}""",
            """{"condition":"text_appear","timeoutMs":500}""",
        )) {
            val resp = json.parseToJsonElement(bridge.dispatch("browser", "wait", badCond)).jsonObject
            assertFalse(resp["ok"]!!.jsonPrimitive.boolean, "must reject $badCond, got: $resp")
        }
    }
}
