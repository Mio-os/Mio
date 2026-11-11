package com.mine.minechat.core.tools.local.google

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// GoogleUrl 契约测试：URL 拼装、参数钳制、时间过滤映射。
class GoogleUrlTest {

    @Test
    fun `网页搜索基础拼装`() {
        val url = GoogleUrl.searchUrl("kotlin flow", 5)
        assertTrue(url.startsWith("https://www.google.com/search?q="))
        assertTrue(url.contains("num=10"), "num 应为请求数+5（抓取冗余），实际：$url")
        assertTrue(url.contains("hl=en"))
        assertFalse(url.contains("start="), "第 1 页不应带 start")
        assertFalse(url.contains("tbs="))
    }

    @Test
    fun `关键词被 URL 编码`() {
        val url = GoogleUrl.searchUrl("安卓 开发", 5)
        assertFalse(url.contains("安卓"), "关键词必须编码，实际：$url")
        assertTrue(url.contains("+") || url.contains("%"))
    }

    @Test
    fun `site 限定拼进查询词`() {
        val url = GoogleUrl.searchUrl("coroutine", 5, site = "github.com")
        assertTrue(url.contains("site%3Agithub.com") || url.contains("site:github.com".replace(":", "%3A")), "site: 前缀应进 q，实际：$url")
    }

    @Test
    fun `时间过滤映射到 tbs`() {
        val url = GoogleUrl.searchUrl("q", 5, timeRange = "past_week")
        assertTrue(url.contains("tbs=qdr:w"), "past_week → qdr:w，实际：$url")
    }

    @Test
    fun `翻页映射到 start`() {
        val url = GoogleUrl.searchUrl("q", 5, page = 2)
        assertTrue(url.contains("start=5"), "第 2 页 start 应为 5，实际：$url")
    }

    @Test
    fun `语言与地区参数`() {
        val url = GoogleUrl.searchUrl("q", 5, language = "ja", region = "jp")
        assertTrue(url.contains("hl=ja"))
        assertTrue(url.contains("lr=lang_ja"))
        assertTrue(url.contains("gl=jp"))
    }

    @Test
    fun `条数与页码钳制`() {
        assertEquals(1, GoogleUrl.clampResults(0))
        assertEquals(10, GoogleUrl.clampResults(99))
        assertEquals(5, GoogleUrl.clampResults(5))
        assertEquals(1, GoogleUrl.clampPage(0))
        assertEquals(10, GoogleUrl.clampPage(99))
    }

    @Test
    fun `新闻与图搜走各自 tbm`() {
        assertTrue(GoogleUrl.newsUrl("q", 5).contains("tbm=nws"))
        assertTrue(GoogleUrl.imagesUrl("q").contains("tbm=isch"))
    }

    @Test
    fun `Lens URL 通道编码图片地址`() {
        val url = GoogleUrl.lensByUrl("https://example.com/a b.jpg")
        assertFalse(url.contains(" a"), "图片 URL 必须整体编码，实际：$url")
        assertTrue(url.startsWith("https://lens.google.com/uploadbyurl?url="))
    }

    @Test
    fun `时间过滤表覆盖五档`() {
        assertEquals(setOf("past_hour", "past_day", "past_week", "past_month", "past_year"), GoogleUrl.TIME_RANGES.keys)
    }
}
