package com.mine.mio.core.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 地址栏输入解析与 WebView UA 剥离契约测试（纯 JVM）。
class BrowserAddressAndUaTest {

    @Test
    fun `首次打开在创建标签前传递 desktop 设置，省略时使用移动版`() {
        for (requested in listOf(true, false, null)) {
            var createdWith: Boolean? = null
            val tab = selectBrowserOpenTab(null, requested) { desktop ->
                createdWith = desktop
                BrowserTabRuntime("new", view = null, bridge = null, desktopMode = desktop)
            }
            assertEquals(requested == true, createdWith)
            assertEquals(requested == true, tab.desktopMode)
        }
    }

    @Test
    fun `复用标签保留未指定的桌面模式并应用显式切换`() {
        val active = BrowserTabRuntime("existing", view = null, bridge = null, desktopMode = true)
        assertSame(active, selectBrowserOpenTab(active, null) { error("不应新建标签") })
        assertTrue(active.desktopMode)
        assertSame(active, selectBrowserOpenTab(active, false) { error("不应新建标签") })
        assertFalse(active.desktopMode)
    }

    @Test
    fun `地址栏识别完整 URL、裸域名、本地调试地址与关键词搜索`() {
        assertNull(resolveAddressInput("   "))
        assertEquals("https://github.com/octocat", resolveAddressInput("https://github.com/octocat"))
        assertEquals("http://example.com", resolveAddressInput("http://example.com"))
        assertEquals("https://github.com", resolveAddressInput("github.com"))
        assertEquals("http://localhost:8080/test", resolveAddressInput("localhost:8080/test"))
        assertEquals("http://192.168.1.5:8765", resolveAddressInput("192.168.1.5:8765"))
        val search = resolveAddressInput("kotlin coroutines flow")!!
        assertTrue(search.startsWith("https://www.google.com/search?q="))
        assertTrue(search.contains("kotlin"))
    }

    @Test
    fun `剥离 Android WebView 默认 UA 中的 wv 标记`() {
        val raw = "Mozilla/5.0 (Linux; Android 16; RMX3823 Build/BP2A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.200 Mobile Safari/537.36"
        val cleaned = stripWebViewUa(raw)
        assertFalse(cleaned.contains("; wv"))
        assertFalse(cleaned.contains("Version/4.0"))
        assertTrue(cleaned.contains("Chrome/131.0.6778.200"))
        assertTrue(cleaned.contains("Mobile Safari/537.36"))
    }
}
