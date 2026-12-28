package com.mine.mio.core.browser

import android.view.KeyEvent
import com.mine.mio.core.tools.local.webgrab.WebGrabTextFormat
import com.mine.mio.core.tools.local.webgrab.WebGrabTextPipeline
import com.mine.mio.core.tools.local.webgrab.WebGrabTextResult
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BrowserM3ToolsTest {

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
