package com.mine.mio.core.browser

import com.mine.mio.core.browser.cdp.CdpBrowserActions
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.HostPlatform
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * JVM `core:browser-core` 契约单测（BUG-0018 & BUG-0019）：
 * 验证 `resolveNewTabUrl`、`parseStrictBrowserWaitTimeoutMs`、`BrowserTabsTool`、`BrowserWaitTool` 与 `CdpBrowserActions.waitFor`。
 */
class BrowserTabsAndWaitContractTest {
    private suspend fun invokeTool(tool: Tool, args: JsonObject) = tool.invoke(
        args,
        ToolCallContext(
            tool = tool,
            name = tool.definition.name,
            arguments = args,
            sessionId = "sess-1",
            callId = "call-1",
        ),
    )

    private class RecordingBackend : BrowserBackend {
        override val platform: HostPlatform = HostPlatform.WINDOWS
        val newTabUrls = mutableListOf<String?>()
        val waitCalls = mutableListOf<Triple<String, String, Long>>()
        var tabSeq = 1

        override suspend fun sessionStatus(): JsonObject = buildJsonObject { put("status", "ready") }
        override suspend fun sessionStart(sessionId: String, rawUrl: String?, desktop: Boolean?, reveal: Boolean): JsonObject =
            buildJsonObject { put("status", "ready") }
        override suspend fun sessionClose(): JsonObject = buildJsonObject { put("status", "closed") }
        override suspend fun tabsList(): JsonObject = buildJsonObject { put("status", "ready") }
        override suspend fun tabNew(sessionId: String, rawUrl: String?, desktop: Boolean?): BrowserResult {
            newTabUrls += rawUrl
            val resolved = resolveNewTabUrl(rawUrl) ?: return BrowserResult("invalid_url")
            val id = "tab-${++tabSeq}"
            return BrowserResult("ready", url = resolved, content = buildJsonObject { put("tab_id", id) })
        }
        override suspend fun tabSwitch(tabId: String): JsonObject = buildJsonObject { put("status", "ready") }
        override suspend fun tabClose(tabId: String): JsonObject = buildJsonObject { put("status", "ready") }
        override suspend fun open(sessionId: String, rawUrl: String, newTab: Boolean, desktop: Boolean?, trace: BrowserTraceCall?): BrowserResult =
            BrowserResult("ready")
        override suspend fun observe(sessionId: String, arguments: JsonObject, trace: BrowserTraceCall?): BrowserResult =
            BrowserResult("ready")
        override suspend fun readPageContent(sessionId: String, request: BrowserReadRequest): Pair<String, BrowserReadOutcome> =
            "" to BrowserReadOutcome.Fail("unused", "unused")
        override suspend fun captureScreenshot(sessionId: String, grid: Boolean, numbers: Boolean, quality: Int): Pair<JsonObject, String?> =
            buildJsonObject { put("status", "ready") } to null
        override suspend fun waitFor(sessionId: String, condition: String, value: String, timeoutMs: Long): JsonObject {
            waitCalls += Triple(condition, value, timeoutMs)
            return buildJsonObject { put("status", "condition_met"); put("elapsed_ms", timeoutMs) }
        }
        override suspend fun act(sessionId: String, command: JsonObject, waitText: String, trace: BrowserTraceCall?): BrowserResult =
            BrowserResult("dispatched")
        override suspend fun navigate(sessionId: String, action: BrowserHistoryAction, trace: BrowserTraceCall?): BrowserResult =
            BrowserResult("dispatched")
        override suspend fun pressKey(sessionId: String, keyName: String): JsonObject = buildJsonObject { put("status", "dispatched") }
        override suspend fun touch(sessionId: String, action: String, x: Int?, y: Int?, fromX: Int?, fromY: Int?, toX: Int?, toY: Int?, durationMs: Long?): JsonObject =
            buildJsonObject { put("status", "dispatched") }
        override suspend fun evalJs(sessionId: String, expression: String, timeoutMs: Long): JsonObject =
            buildJsonObject { put("status", "ready") }
        override suspend fun cookies(sessionId: String, action: String, domain: String?): JsonObject =
            buildJsonObject { put("status", "ready") }
        override suspend fun handoff(sessionId: String, reason: String, kind: String): JsonObject =
            buildJsonObject { put("status", "handoff_requested") }
    }

    @Test
    fun `resolveNewTabUrl accepts blank variants and valid http urls, rejects dangerous schemes`() {
        for (blank in listOf(null, "", "   ", "about:blank", "ABOUT:BLANK", "  About:Blank  ")) {
            assertEquals("", resolveNewTabUrl(blank), "expected blank for '$blank'")
        }
        assertEquals("https://example.com/a", resolveNewTabUrl("https://example.com/a"))
        for (bad in listOf("javascript:alert(1)", "file:///etc/passwd", "data:text/html,hi")) {
            assertNull(resolveNewTabUrl(bad), "expected null for '$bad'")
        }
    }

    @Test
    fun `browser_tabs tool validates missing action, unknown args, blank new tabs, and dangerous urls`() = runTest {
        val backend = RecordingBackend()
        val tabsTool = browserTools(backend).first { it.definition.name == "browser_tabs" }

        for (payload in listOf(
            buildJsonObject { put("action", "new") },
            buildJsonObject { put("action", "new"); put("url", JsonNull) },
            buildJsonObject { put("action", "new"); put("url", "") },
            buildJsonObject { put("action", "new"); put("url", "   ") },
            buildJsonObject { put("action", "new"); put("url", "ABOUT:BLANK") },
        )) {
            val res = invokeTool(tabsTool, payload)
            assertFalse(res.isError, "expected ok for $payload: ${res.text}")
        }

        // 反例：缺少 action、未知参数、危险 URL 必红灯
        assertTrue(invokeTool(tabsTool, buildJsonObject {}).isError)
        assertTrue(invokeTool(tabsTool, buildJsonObject { put("action", "list"); put("bogus", 1) }).isError)
        assertTrue(invokeTool(tabsTool, buildJsonObject { put("action", "new"); put("url", "javascript:alert(1)") }).isError)

        // 同类工具回归：browser_open 入口必拒收危险协议与未知参数并放行合法 https URL
        val openTool = browserTools(backend).first { it.definition.name == "browser_open" }
        for (bad in listOf("javascript:alert(1)", "file:///etc/passwd", "data:text/html,hi", "vbscript:msgbox(1)", "")) {
            assertTrue(invokeTool(openTool, buildJsonObject { put("url", bad) }).isError, "browser_open must reject '$bad'")
        }
        assertTrue(invokeTool(openTool, buildJsonObject { put("url", "https://example.com"); put("foo", 1) }).isError)
        assertFalse(invokeTool(openTool, buildJsonObject { put("url", "https://example.com/ok") }).isError)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `browser_wait tool and CdpBrowserActions align on strict 50 to 15000ms bounds`() = runTest {
        val backend = RecordingBackend()
        val waitTool = browserTools(backend).first { it.definition.name == "browser_wait" }

        // 正例：ms 省略/null -> 1000，50 -> 50，15000 -> 15000
        for ((payload, expected) in listOf(
            buildJsonObject { put("condition", "ms") } to 1_000L,
            buildJsonObject { put("condition", "ms"); put("timeout_ms", JsonNull) } to 1_000L,
            buildJsonObject { put("condition", "ms"); put("timeout_ms", 50) } to 50L,
            buildJsonObject { put("condition", "ms"); put("timeout_ms", 15_000) } to 15_000L,
        )) {
            val res = invokeTool(waitTool, payload)
            assertFalse(res.isError, "expected ok for $payload: ${res.text}")
            assertEquals(expected, backend.waitCalls.last().third)
        }

        // 反例：ms 0 / 负数 / <50 / >15000 / 64 位溢出 / 浮点 / 字符串 / 未知参数
        val countBeforeBad = backend.waitCalls.size
        for (bad in listOf(
            buildJsonObject { put("condition", "ms"); put("timeout_ms", 0) },
            buildJsonObject { put("condition", "ms"); put("timeout_ms", -100) },
            buildJsonObject { put("condition", "ms"); put("timeout_ms", 49) },
            buildJsonObject { put("condition", "ms"); put("timeout_ms", 15_001) },
            buildJsonObject { put("condition", "ms"); put("timeout_ms", 99_999_999_999L) },
            buildJsonObject { put("condition", "ms"); put("timeout_ms", 100.5) },
            buildJsonObject { put("condition", "ms"); put("timeout_ms", "1000") },
            buildJsonObject { put("condition", "ms"); put("timeout_ms", true) },
            buildJsonObject { put("condition", "ms"); put("ms", 500) },
            buildJsonObject { put("condition", "ms"); put("unknown", 1) },
            buildJsonObject {},
        )) {
            val res = invokeTool(waitTool, bad)
            assertTrue(res.isError, "must reject $bad: ${res.text}")
            if (bad.containsKey("timeout_ms")) {
                assertTrue(res.text.contains("50..15000"), "must state 50..15000 for $bad: ${res.text}")
            }
        }
        assertEquals(countBeforeBad, backend.waitCalls.size)

        // 正例/反例：条件等待 0 -> 5000ms，50 与 15000 合法；-1 / 1 / 49 / 15001 拒绝
        assertFalse(invokeTool(waitTool, buildJsonObject { put("condition", "text_appear"); put("value", "OK"); put("timeout_ms", 0) }).isError)
        assertEquals(5_000L, backend.waitCalls.last().third)
        assertFalse(invokeTool(waitTool, buildJsonObject { put("condition", "url_contains"); put("value", "a"); put("timeout_ms", 50) }).isError)
        assertEquals(50L, backend.waitCalls.last().third)
        assertFalse(invokeTool(waitTool, buildJsonObject { put("condition", "url_contains"); put("value", "a"); put("timeout_ms", 15_000) }).isError)
        assertEquals(15_000L, backend.waitCalls.last().third)

        for (badVal in listOf(-1L, 1L, 49L, 15_001L, 99_999_999_999L)) {
            val err = invokeTool(
                waitTool,
                buildJsonObject { put("condition", "text_appear"); put("value", "OK"); put("timeout_ms", badVal) },
            )
            assertTrue(err.isError, "must reject condition timeout_ms=$badVal")
        }

        // CdpBrowserActions.waitFor(ms) 验证快速 50ms 边界不抛错（虚拟时间下 15000ms 亦完整等待而非截断为 5000ms）
        val res50 = CdpBrowserActions.waitFor(null, "ms", "", 50L)
        assertEquals("condition_met", res50["status"]?.jsonPrimitive?.content)
        val tBefore = testScheduler.currentTime
        val res15k = CdpBrowserActions.waitFor(null, "ms", "", 15_000L)
        val virtualElapsed = testScheduler.currentTime - tBefore
        assertEquals("condition_met", res15k["status"]?.jsonPrimitive?.content)
        assertEquals(15_000L, virtualElapsed, "CdpBrowserActions.waitFor(ms) must wait full 15000ms without 5000ms truncation")
    }
}
