package com.mine.mio.core.websandbox

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 沙箱隔离红线、外网策略、视口契约与主题 CSS 变量测试。
class SandboxContractTest {

    @Test
    fun `沙箱 Profile 与内置浏览器 MioBrowser 严格隔离`() {
        assertEquals("MioSandbox", SANDBOX_WEBVIEW_PROFILE)
        assertNotEquals("MioBrowser", SANDBOX_WEBVIEW_PROFILE)
    }

    @Test
    fun `外网策略支持全放行与离线及精确 HTTPS 白名单`() {
        assertTrue(SandboxNetworkPolicy.AllowAllExternal.allowsExternal("https", "cdn.jsdelivr.net"))
        assertTrue(SandboxNetworkPolicy.AllowAllExternal.allowsExternal("http", "example.com"))
        assertFalse(SandboxNetworkPolicy.AllowAllExternal.allowsExternal("file", "localhost"))
        assertFalse(SandboxNetworkPolicy.AllowAllExternal.allowsExternal("content", "media"))
        assertFalse(SandboxNetworkPolicy.AllowAllExternal.allowsExternal("https", ""))

        assertFalse(SandboxNetworkPolicy.Offline.allowsExternal("https", "example.com"))
        assertFalse(SandboxNetworkPolicy.Offline.allowsExternal("http", "example.com"))

        val csp = SandboxNetworkPolicy.AllowHttpsHosts(setOf("api.excalidraw.com"))
        assertTrue(csp.allowsExternal("https", "api.excalidraw.com"))
        assertTrue(csp.allowsExternal("HTTPS", "API.EXCALIDRAW.COM"))
        assertFalse(csp.allowsExternal("http", "api.excalidraw.com"))
        assertFalse(csp.allowsExternal("https", "evil.excalidraw.com"))
    }

    @Test
    fun `viewport meta 与 head 注入契约`() {
        val raw = "<html><head><title>x</title></head><body>hi</body></html>"
        val patched = ensureViewportMeta(raw)
        assertTrue(patched.contains("""<head><meta name="viewport" content="width=device-width, initial-scale=1"><title>"""))
        assertEquals(patched, ensureViewportMeta(patched))

        val pinned = pinBodyHeightAtSource(raw, 720)
        assertTrue(pinned.contains("body{height:720px!important}"))
    }

    @Test
    fun `主题 CSS 变量严格对齐官方 MCP Apps 标准键并生成注入脚本`() {
        val lightVars = SandboxThemeCss.variables(lightColorScheme())
        val darkVars = SandboxThemeCss.variables(darkColorScheme())
        assertTrue(lightVars.keys.none { it.startsWith("--mio-") }, "不得输出私有 --mio-* 键，须全量落在官方 McpUiStyleVariableKey 白名单内")
        assertTrue(Regex("^#[0-9A-F]{6}$").matches(lightVars.getValue("--color-background-primary")))
        assertTrue(Regex("^#[0-9A-F]{6}$").matches(darkVars.getValue("--color-text-primary")))
        assertTrue(Regex("^#[0-9A-F]{6}$").matches(lightVars.getValue("--color-ring-primary")))
        assertEquals("12px", lightVars["--border-radius-md"])
        assertNotEquals(lightVars["--color-background-primary"], darkVars["--color-background-primary"])
        assertTrue(SandboxThemeCss.styleTag(darkColorScheme(), dark = true).contains("color-scheme:dark"))
        assertTrue(SandboxThemeCss.applyScript(lightColorScheme(), dark = false).contains("setProperty('--color-background-primary'"))
    }
}
