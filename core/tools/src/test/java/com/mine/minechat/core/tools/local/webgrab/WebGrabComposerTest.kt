package com.mine.minechat.core.tools.local.webgrab

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [WebGrabComposer] 契约测试：钉死四参的处理顺序（抓 → 格式 → 截取 → 脚本）、
 * HTML 档不清洗、空内容/无命中的可读失败文案。
 */
class WebGrabComposerTest {

    private fun compose(
        raw: String,
        format: GrabFormat = GrabFormat.MARKDOWN,
        slice: String? = null,
        script: String? = null,
        truncated: Boolean = false,
    ) = WebGrabComposer.compose(
        raw = raw,
        format = format,
        slice = WebGrabFilter.parseSlice(slice),
        script = script,
        finalUrl = "https://example.com/a",
        truncated = truncated,
    )

    @Test
    fun `成功时头部带格式与最终地址`() {
        val r = compose("正文") as WebGrabComposer.Result.Ok
        assertTrue(r.text.startsWith("【markdown】https://example.com/a"))
        assertTrue(r.text.endsWith("正文"))
    }

    @Test
    fun `Markdown 档走排版修正 —— 连续空行被折叠`() {
        val r = compose("a\n\n\n\nb") as WebGrabComposer.Result.Ok
        assertTrue(r.text.endsWith("a\n\nb"))
    }

    @Test
    fun `HTML 档逐字保留 —— 不清洗不折叠`() {
        val raw = "<div>\n\n\n\n  <p>x</p>\n</div>\n"
        val r = compose(raw, format = GrabFormat.HTML) as WebGrabComposer.Result.Ok
        assertTrue(r.text.endsWith(raw))
    }

    @Test
    fun `截取生效时头部标注总字数`() {
        val r = compose("abcdefghij", slice = "4") as WebGrabComposer.Result.Ok
        assertTrue(r.text.contains("页面共 10 字符"))
        assertTrue(r.text.contains("已按 slice 截取"))
        assertTrue(r.text.endsWith("abcd"))
    }

    @Test
    fun `未截取且未触顶时不加说明行`() {
        val r = compose("abc") as WebGrabComposer.Result.Ok
        assertTrue(!r.text.contains("页面共"))
    }

    @Test
    fun `引擎触顶也标注`() {
        val r = compose("abc", truncated = true) as WebGrabComposer.Result.Ok
        assertTrue(r.text.contains("超过单次上限已截断"))
    }

    @Test
    fun `脚本在截取之后执行`() {
        // 截到 7 字符 "l1\nl2\nl"，再取第 2 行 = "l2"
        val r = compose("l1\nl2\nl3", slice = "7", script = "line:2") as WebGrabComposer.Result.Ok
        assertTrue(r.text.endsWith("l2"))
    }

    @Test
    fun `空内容给可读失败并提示换 html`() {
        val f = compose("   \n\n ") as WebGrabComposer.Result.Fail
        assertTrue(f.reason.contains("内容为空"))
        assertTrue(f.reason.contains("format=html"))
    }

    @Test
    fun `脚本无命中给可读失败并报参与匹配长度`() {
        val f = compose("abc", script = "zzz") as WebGrabComposer.Result.Fail
        assertTrue(f.reason.contains("未匹配"))
        assertTrue(f.reason.contains("3 字符"))
    }

    @Test
    fun `坏正则转可读失败而非抛异常`() {
        val f = compose("abc", script = "/[unclosed/") as WebGrabComposer.Result.Fail
        assertTrue(f.reason.contains("正则无法编译"))
    }

    @Test
    fun `空脚本等于不筛选`() {
        val r = compose("abc", script = "   ") as WebGrabComposer.Result.Ok
        assertEquals(true, r.text.endsWith("abc"))
    }
}
