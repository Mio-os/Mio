package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 本地资产映射（[RichContentAssetMap]）单测（2026-10-12 P0）：
 * CDN URL → APK 内资产的前缀映射、域隔离（卡片域 ≠ 壳域）、Tailwind 就绪判据的触发条件。
 */
class RichContentAssetMapTest {

    @Test
    fun `Tailwind Play CDN 各种路径与查询串都映射到钉死版本`() {
        assertEquals("tailwind-3.4.16.js", RichContentAssetMap.assetPathOf("https://cdn.tailwindcss.com"))
        assertEquals("tailwind-3.4.16.js", RichContentAssetMap.assetPathOf("https://cdn.tailwindcss.com/"))
        assertEquals("tailwind-3.4.16.js", RichContentAssetMap.assetPathOf("https://cdn.tailwindcss.com/3.4.16"))
        assertEquals("tailwind-3.4.16.js", RichContentAssetMap.assetPathOf("http://cdn.tailwindcss.com/3.4.16"))
    }

    @Test
    fun `js-yaml 与 FontAwesome 命中本地资产`() {
        assertEquals(
            "js-yaml-4.1.0.min.js",
            RichContentAssetMap.assetPathOf("https://cdn.jsdelivr.net/npm/js-yaml@4.1.0/dist/js-yaml.min.js"),
        )
        assertEquals(
            "js-yaml-4.1.0.min.js",
            RichContentAssetMap.assetPathOf("https://unpkg.com/js-yaml@4.1.0/dist/js-yaml.min.js"),
        )
        assertEquals(
            "css/font-awesome-4.7.0.min.css",
            RichContentAssetMap.assetPathOf("https://cdn.jsdelivr.net/npm/font-awesome@4.7.0/css/font-awesome.min.css"),
        )
        assertEquals(
            "fonts/fontawesome-webfont.woff2",
            RichContentAssetMap.assetPathOf(
                "https://cdn.jsdelivr.net/npm/font-awesome@4.7.0/fonts/fontawesome-webfont.woff2?v=4.7.0",
            ),
        )
    }

    @Test
    fun `未映射的外链返回 null 不误伤`() {
        assertNull(RichContentAssetMap.assetPathOf("https://example.com/a.js"))
        // 跨大版本不冒充（3.x API 与 4.x 不同：safeLoad vs load）——宁缺勿假，照旧拦死 + 诊断
        assertNull(RichContentAssetMap.assetPathOf("https://cdn.jsdelivr.net/npm/js-yaml@3.14.1/dist/js-yaml.min.js"))
        assertNull(RichContentAssetMap.assetPathOf("https://cdn.jsdelivr.net/npm/js-yaml@3/x.js"))
        assertNull(RichContentAssetMap.assetPathOf("https://cdn.jsdelivr.net/npm/other@1.0.0/a.js"))
        // 未锁版本形（jsdelivr 无版本 = latest，语义不定）不接
        assertNull(RichContentAssetMap.assetPathOf("https://cdn.jsdelivr.net/npm/js-yaml/dist/js-yaml.min.js"))
    }

    @Test
    fun `js-yaml 同大版本浮动形接住（4 与 4_1_0）`() {
        assertEquals(
            "js-yaml-4.1.0.min.js",
            RichContentAssetMap.assetPathOf("https://cdn.jsdelivr.net/npm/js-yaml@4/dist/js-yaml.min.js"),
        )
        assertEquals(
            "js-yaml-4.1.0.min.js",
            RichContentAssetMap.assetPathOf("https://cdn.jsdelivr.net/npm/js-yaml@4.1.0/dist/js-yaml.min.js"),
        )
    }

    @Test
    fun `Google Fonts 归入已知未本地化族（诊断可读）`() {
        assertTrue(RichContentAssetMap.isKnownUnmapped("https://fonts.googleapis.com/css2?family=Nunito"))
        assertTrue(RichContentAssetMap.isKnownUnmapped("https://fonts.gstatic.com/s/nunito/v32/x.woff2"))
        assertFalse(RichContentAssetMap.isKnownUnmapped("https://example.com/a.js"))
        // 未本地化族仍不映射（回落系统字，不假装成功）
        assertNull(RichContentAssetMap.assetPathOf("https://fonts.googleapis.com/css2?family=Nunito"))
    }

    @Test
    fun `卡片域与壳域不同源——存储隔离与桥白名单的前提`() {
        assertNotEquals(RichContentAssetMap.CARD_ORIGIN, RichContentAssetMap.SHELL_ORIGIN)
        assertNotEquals(RichContentAssetMap.CARD_HOST, RichContentAssetMap.SHELL_HOST)
        assertTrue(RichContentAssetMap.CARD_ORIGIN.startsWith("https://"), "卡片域必须是 https 有效源")
        assertTrue(RichContentAssetMap.CARD_URL.startsWith(RichContentAssetMap.CARD_ORIGIN))
    }

    @Test
    fun `快照与激活的卡片页同源异径——事件路由可辨且 storage 共享`() {
        // 同一 WebView 实例服务两条路：同 URL 会让 onPageFinished 互相唤醒（快照截错文档）
        assertNotEquals(RichContentAssetMap.CARD_URL, RichContentAssetMap.CARD_PANEL_URL)
        // 但必须同源：storage 共享（主题状态跨快照/激活延续），且桥白名单一个域就够
        assertTrue(RichContentAssetMap.CARD_PANEL_URL.startsWith(RichContentAssetMap.CARD_ORIGIN))
    }

    @Test
    fun `Tailwind 就绪判据只在源码确实引用时触发`() {
        assertTrue(RichContentAssetMap.needsTailwindCompile("<script src=\"https://cdn.tailwindcss.com\"></script>"))
        assertFalse(RichContentAssetMap.needsTailwindCompile("<html><body>纯静态页</body></html>"))
        assertFalse(RichContentAssetMap.needsTailwindCompile("<script src=\"https://cdn.jsdelivr.net/npm/js-yaml@4\"></script>"))
    }

    @Test
    fun `字体资产不许退回 text-plain——woff2 必须报 font-woff2`() {
        // 真机 bug（2026-10-12）：WebViewAssetLoader 的扩展名表没有 woff2 ⇒ 兜底 text/plain
        // ⇒ Chromium 拒收 @font-face ⇒ Font Awesome 图标全变叉框。此测钉死我们自己的判定。
        assertEquals("font/woff2", RichContentAssetMap.mimeOfAsset("fonts/fontawesome-webfont.woff2"))
        assertEquals("font/woff", RichContentAssetMap.mimeOfAsset("x.woff"))
        assertEquals("font/ttf", RichContentAssetMap.mimeOfAsset("x.ttf"))
        assertEquals("font/otf", RichContentAssetMap.mimeOfAsset("x.otf"))
        // 带查询串的路径也要认（CDN 常带 ?v=，path 已剥查询串但双保险）
        assertEquals("font/woff2", RichContentAssetMap.mimeOfAsset("fonts/fontawesome-webfont.woff2?v=4.7.0"))
    }

    @Test
    fun `资产 MIME 的兜底不是 text-plain`() {
        assertEquals("text/css", RichContentAssetMap.mimeOfAsset("css/font-awesome-4.7.0.min.css"))
        assertEquals("application/javascript", RichContentAssetMap.mimeOfAsset("tailwind-3.4.16.js"))
        assertEquals("application/javascript", RichContentAssetMap.mimeOfAsset("js-yaml-4.1.0.min.js"))
        // 未知扩展名必须**明确**为八位组流（可嗅探/可诊断），不能是 text/plain（本 bug 的形态）
        val unknown = RichContentAssetMap.mimeOfAsset("weird.bin")
        assertEquals("application/octet-stream", unknown)
        assertNotEquals("text/plain", unknown)
    }
}