package com.mine.minechat.core.tools.local.google

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// GoogleJson 契约测试：抽取回执解析、格式化输出、风控识别、兜底文案。
class GoogleJsonTest {

    @Test
    fun `SERP 结果格式化出标题链接摘要`() {
        val json = """
            {"results":[
              {"title":"Kotlin Flow","url":"https://example.com/1","snippet":"异步流","source":"","time":""},
              {"title":"Coroutines","url":"https://example.com/2","snippet":"","source":"","time":""}
            ]}
        """.trimIndent()
        val out = GoogleJson.formatSerpOrNull("flow", "网页", json)!!
        assertTrue(out.contains("谷歌网页结果：flow"))
        assertTrue(out.contains("1. Kotlin Flow"))
        assertTrue(out.contains("URL: https://example.com/1"))
        assertTrue(out.contains("异步流"))
        assertTrue(out.contains("2. Coroutines"))
    }

    @Test
    fun `新闻结果带来源与时间`() {
        val json = """
            {"results":[{"title":"大事","url":"https://n.example.com/1","snippet":"正文","source":"Reuters","time":"1 小时前"}]}
        """.trimIndent()
        val out = GoogleJson.formatSerpOrNull("大事", "新闻", json)!!
        assertTrue(out.contains("谷歌新闻结果"))
        assertTrue(out.contains("来源: Reuters - 1 小时前"))
    }

    @Test
    fun `空结果与坏 JSON 都回 null 走兜底`() {
        assertNull(GoogleJson.formatSerpOrNull("q", "网页", """{"results":[]}"""))
        assertNull(GoogleJson.formatSerpOrNull("q", "网页", "not json at all"))
        assertNull(GoogleJson.formatImagesOrNull("q", """{"results":[]}"""))
        assertNull(GoogleJson.formatLensOrNull("""{"ai_overview":"","visual_matches":[],"product_results":[]}"""))
    }

    @Test
    fun `图搜结果出缩略图与原图`() {
        val json = """
            {"results":[{"title":"风景","thumbnail":"https://t.example.com/1.jpg","url":"https://o.example.com/1.jpg"}]}
        """.trimIndent()
        val out = GoogleJson.formatImagesOrNull("风景", json)!!
        assertTrue(out.contains("谷歌图片结果：风景"))
        assertTrue(out.contains("缩略图: https://t.example.com/1.jpg"))
        assertTrue(out.contains("原图: https://o.example.com/1.jpg"))
    }

    @Test
    fun `Lens 结果出概览匹配与商品`() {
        val json = """
            {"ai_overview":"这是一台相机","visual_matches":[
              {"name":"Sony A7","url":"https://s.example.com/a7","source":"Sony"},
              {"name":"Canon R5","url":"https://s.example.com/r5","source":"Canon"}
            ],"product_results":[
              {"name":"Sony A7 IV","url":"https://s.example.com/buy","price":"$1,999"}
            ]}
        """.trimIndent()
        val out = GoogleJson.formatLensOrNull(json)!!
        assertTrue(out.contains("图像识别（AI 概览）：这是一台相机"))
        assertTrue(out.contains("视觉匹配"))
        assertTrue(out.contains("1. Sony A7"))
        assertTrue(out.contains("商品结果"))
        assertTrue(out.contains("价格: $1,999"))
    }

    @Test
    fun `风控识别 sorry 页与异常流量文本`() {
        val sorry = GoogleJson.blockedMessage("https://www.google.com/sorry/index?q=x", "")
        assertNotNull(sorry)
        assertTrue(sorry!!.contains("风控"))

        val traffic = GoogleJson.blockedMessage(
            "https://www.google.com/search?q=x",
            "Our systems have detected unusual traffic from your computer",
        )
        assertNotNull(traffic)

        assertNull(GoogleJson.blockedMessage("https://www.google.com/search?q=x", "正常搜索结果页文本"))
    }

    @Test
    fun `raw 兜底字段可取出并进兜底文案`() {
        val json = """{"results":[],"raw":"页面原文片段ABC"}"""
        val raw = GoogleJson.rawOf(json)
        assertTrue(raw.contains("ABC"))
        val fallback = GoogleJson.fallbackText(raw)
        assertTrue(fallback.contains("未抽到结构化结果"))
        assertTrue(fallback.contains("ABC"))
    }

    @Test
    fun `空 raw 的兜底文案如实说页面为空`() {
        val fallback = GoogleJson.fallbackText("")
        assertTrue(fallback.contains("正文为空"))
        assertFalse(fallback.contains("页面片段"))
    }
}
