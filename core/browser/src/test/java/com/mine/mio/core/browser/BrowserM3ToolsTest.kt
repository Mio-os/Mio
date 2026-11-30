package com.mine.mio.core.browser

import android.view.KeyEvent
import com.mine.mio.core.domain.tool.BROWSER_TOOL_ID
import com.mine.mio.core.tools.local.webgrab.WebGrabTextFormat
import com.mine.mio.core.tools.local.webgrab.WebGrabTextPipeline
import com.mine.mio.core.tools.local.webgrab.WebGrabTextResult
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BrowserM3ToolsTest {

    @Test
    fun `unified toolset registers all 12 tools under single BROWSER_TOOL_ID`() {
        val fakeBackend = object : BrowserBackend {
            override val platform = com.mine.mio.core.model.HostPlatform.ANDROID
            private fun stub() = browserErrorPayload("unavailable")
            override suspend fun sessionStatus() = stub()
            override suspend fun sessionStart(sessionId: String, rawUrl: String?, desktop: Boolean?, reveal: Boolean) = stub()
            override suspend fun sessionClose() = stub()
            override suspend fun tabsList() = stub()
            override suspend fun tabNew(sessionId: String, rawUrl: String?, desktop: Boolean?) = BrowserResult("unavailable")
            override suspend fun tabSwitch(tabId: String) = stub()
            override suspend fun tabClose(tabId: String) = stub()
            override suspend fun open(sessionId: String, rawUrl: String, newTab: Boolean, desktop: Boolean?, trace: BrowserTraceCall?) = BrowserResult("unavailable")
            override suspend fun observe(sessionId: String, arguments: kotlinx.serialization.json.JsonObject, trace: BrowserTraceCall?) = BrowserResult("unavailable")
            override suspend fun readPageContent(sessionId: String, request: BrowserReadRequest) = "" to BrowserReadOutcome.Fail("unavailable", "unavailable")
            override suspend fun captureScreenshot(sessionId: String, grid: Boolean, numbers: Boolean, quality: Int) = stub() to null
            override suspend fun waitFor(sessionId: String, condition: String, value: String, timeoutMs: Long) = stub()
            override suspend fun act(sessionId: String, command: kotlinx.serialization.json.JsonObject, waitText: String, trace: BrowserTraceCall?) = BrowserResult("unavailable")
            override suspend fun navigate(sessionId: String, action: BrowserHistoryAction, trace: BrowserTraceCall?) = BrowserResult("unavailable")
            override suspend fun pressKey(sessionId: String, keyName: String) = stub()
            override suspend fun touch(sessionId: String, action: String, x: Int?, y: Int?, fromX: Int?, fromY: Int?, toX: Int?, toY: Int?, durationMs: Long?) = stub()
            override suspend fun evalJs(sessionId: String, expression: String, timeoutMs: Long) = stub()
            override suspend fun cookies(sessionId: String, action: String, domain: String?) = stub()
            override suspend fun handoff(sessionId: String, reason: String, kind: String) = stub()
        }
        val tools = browserTools(fakeBackend)
        val expected = setOf(
            "browser_session", "browser_tabs", "browser_open", "browser_handoff",
            "browser_observe", "browser_read", "browser_screenshot", "browser_wait",
            "browser_act", "browser_touch", "browser_eval", "browser_cookies",
        )
        assertEquals(expected, tools.map { it.definition.name }.toSet())
        assertTrue(tools.all { it.definition.group == BROWSER_TOOL_ID })
        assertTrue(tools.all { it.definition.inputSchema["properties"]?.jsonObject?.containsKey("browser_id") == true })
    }

    @Test
    fun `validateBrowserId accepts omitted or default and rejects unknown`() {
        assertNull(validateBrowserId(buildJsonObject {}))
        assertNull(validateBrowserId(buildJsonObject { put("browser_id", "default") }))
        val err = validateBrowserId(buildJsonObject { put("browser_id", "instance-2") })
        assertNotNull(err)
        assertTrue(err!!.isError)
        assertTrue(err.text.contains("unknown_browser_id"))
    }

    @Test
    fun `buildBrowserActCommand accepts Playwright locator, clear, hover, and scroll_to`() {
        val locCmd = buildBrowserActCommand(buildJsonObject {
            put("action", "click")
            putJsonObject("locator") {
                put("by", "role")
                put("role", "button")
                put("value", "Sign in")
            }
        })
        assertNotNull(locCmd)
        assertEquals("click", locCmd!!.string("action"))
        assertEquals("role", locCmd["locator"]?.jsonObject?.string("by"))

        val clearCmd = buildBrowserActCommand(buildJsonObject {
            put("action", "clear")
            put("target", "doc-1:5")
        })
        assertNotNull(clearCmd)
        assertEquals("clear", clearCmd!!.string("action"))

        val hoverCmd = buildBrowserActCommand(buildJsonObject {
            put("action", "hover")
            putJsonObject("locator") { put("by", "text"); put("value", "Menu") }
        })
        assertNotNull(hoverCmd)

        val scrollTopCmd = buildBrowserActCommand(buildJsonObject {
            put("action", "scroll_to")
            put("direction", "top")
        })
        assertNotNull(scrollTopCmd)
        assertEquals("top", scrollTopCmd!!.string("direction"))

        // click 既无 target 也无 locator 必须拒绝
        assertNull(buildBrowserActCommand(buildJsonObject { put("action", "click") }))
    }

    @Test
    fun `observeContentCommand forwards text_offset alongside table and json cursors`() {
        val cmd = observeContentCommand(buildJsonObject {
            put("text_offset", 3600)
            put("table_index", 1)
        })
        assertEquals(3600, cmd["textOffset"]?.jsonPrimitive?.content?.toInt())
        assertEquals(1, cmd["content"]?.jsonObject?.get("table_index")?.jsonPrimitive?.content?.toInt())
    }

    @Test
    fun `key resolution and 0-1000 coordinate normalization cover edge cases`() {
        assertEquals(KeyEvent.KEYCODE_ENTER, resolveAndroidKeyCode("Enter"))
        assertEquals(KeyEvent.KEYCODE_ESCAPE, resolveAndroidKeyCode("esc"))
        assertEquals(KeyEvent.KEYCODE_DEL, resolveAndroidKeyCode("Backspace"))
        assertNull(resolveAndroidKeyCode("UnknownMagicKey"))
        assertEquals(0f, normalizeThousandCoord(-50))
        assertEquals(0.5f, normalizeThousandCoord(500))
        assertEquals(1f, normalizeThousandCoord(1500))
    }

    @Test
    fun `cookie domain normalization and masking protect sensitive tokens`() {
        assertEquals("github.com", BrowserEvalAndCookies.normalizeCookieDomain("https://GitHub.com/octocat"))
        assertEquals("example.com", BrowserEvalAndCookies.normalizeCookieDomain("example.com:8443/path"))
        assertNull(BrowserEvalAndCookies.normalizeCookieDomain("   "))
        assertNull(BrowserEvalAndCookies.normalizeCookieDomain("null"))
        assertNull(BrowserEvalAndCookies.normalizeCookieDomain("NONE"))
        assertNull(BrowserEvalAndCookies.normalizeCookieDomain("undefined"))
        assertEquals("***", BrowserEvalAndCookies.maskCookieValue("123456"))
        assertEquals("gho…9z", BrowserEvalAndCookies.maskCookieValue("gho_secret_token_9z"))
        val parsed = BrowserEvalAndCookies.parseCookieHeader("session=abcdef123456; theme=dark")
        assertEquals(2, parsed.size)
        assertEquals("session", parsed[0].jsonObject.string("name"))
        assertEquals("abc…56", parsed[0].jsonObject.string("value_preview"))
    }

    @Test
    fun `shared WebGrabTextPipeline supports markdown, slice, line range and regex search`() {
        val raw = "# Title\n\n\nline alpha\nline beta 42\nline gamma"
        val res = WebGrabTextPipeline.compose(
            raw = raw,
            format = WebGrabTextFormat.MARKDOWN,
            sliceSpec = null,
            script = "/beta\\s+\\d+/",
            maxChars = 4000,
        )
        assertTrue(res is WebGrabTextResult.Ok)
        val ok = res as WebGrabTextResult.Ok
        assertEquals("beta 42", ok.text)
        assertFalse(ok.truncated)

        val lineRes = WebGrabTextPipeline.compose(
            raw = raw,
            format = WebGrabTextFormat.TEXT,
            sliceSpec = "0-60",
            script = "line:4-5",
            maxChars = 4000,
        )
        assertTrue(lineRes is WebGrabTextResult.Ok)
        assertTrue((lineRes as WebGrabTextResult.Ok).text.contains("line alpha"))
    }

    @Test
    fun `sanitizeReadSelector drops blank and placeholder whole-page selectors`() {
        for (raw in listOf(null, "", "  ", "null", "NONE", "undefined", "*", "body", "HTML", "document")) {
            assertNull(sanitizeReadSelector(raw), "expected null for '$raw'")
        }
        assertEquals("#readme", sanitizeReadSelector("  #readme  "))
    }

    @Test
    fun `toToolResult falls back to offscreen controls when scope is omitted and viewport is empty`() {
        val page = BrowserSnapshot(
            url = "https://example.com/",
            title = "Example Domain",
            documentId = "doc-1",
            revision = 1,
            elements = listOf(
                BrowserElement(1, "link", "Learn more", "main", "offscreen", disabled = false, manual = false),
            ),
        )
        val omitted = kotlinx.serialization.json.Json.parseToJsonElement(
            BrowserResult("ready", page).toToolResult(null).text,
        ).jsonObject
        assertEquals(1, omitted["matched"]?.jsonPrimitive?.content?.toInt())

        val strictViewport = kotlinx.serialization.json.Json.parseToJsonElement(
            BrowserResult("ready", page).toToolResult(buildJsonObject { put("scope", "viewport") }).text,
        ).jsonObject
        assertEquals(0, strictViewport["matched"]?.jsonPrimitive?.content?.toInt())
    }
}
