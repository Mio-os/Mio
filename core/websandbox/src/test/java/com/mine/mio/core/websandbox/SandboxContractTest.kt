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
    fun `外网策略默认全断并支持精确 HTTPS 白名单`() {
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
    fun `主题 CSS 变量生成合法明暗色块与注入脚本`() {
        val lightVars = SandboxThemeCss.variables(lightColorScheme(), dark = false)
        val darkVars = SandboxThemeCss.variables(darkColorScheme(), dark = true)
        assertEquals("light", lightVars["--mio-color-scheme"])
        assertEquals("dark", darkVars["--mio-color-scheme"])
        assertTrue(Regex("^#[0-9A-F]{6}$").matches(lightVars.getValue("--mio-primary")))
        assertTrue(SandboxThemeCss.styleTag(darkColorScheme(), dark = true).contains("color-scheme:dark"))
        assertTrue(SandboxThemeCss.applyScript(lightColorScheme(), dark = false).contains("setProperty('--mio-bg'"))
    }
}
