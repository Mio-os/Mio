package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [decodeEvalJson] 单测（快照一屏化与手动定格 §3.3）：`evaluateJavascript` 回传是 **JSON 编码串**
 * ——换行/引号/非 ASCII 全转义过，`trim('"')` 对真实 HTML 必错；解码失败/null 字面量/非串值 ⇒ null
 * （调用方按无产物处理）。纯 JVM（org.json 在 JVM 单测是 stub，故走 kotlinx.serialization）。
 */
class RichFreezeCaptureTest {

    @Test
    fun `JSON编码串解码回文本`() {
        assertEquals("a\nb\"c", decodeEvalJson("\"a\\nb\\\"c\""), "换行/引号转义必须解开")
        assertEquals("<html>\n中文</html>", decodeEvalJson("\"<html>\\n中文</html>\""), "非 ASCII 原样保留")
    }

    @Test
    fun `unicode转义解码`() {
        assertEquals("中", decodeEvalJson("\"\\u4e2d\""))
    }

    @Test
    fun `null字面量归null`() {
        assertNull(decodeEvalJson("null"), "JS 侧无返回值 = null 字面量，不是文档")
    }

    @Test
    fun `非字符串值归null`() {
        assertNull(decodeEvalJson("123"))
        assertNull(decodeEvalJson("true"))
    }

    @Test
    fun `空入参与解码失败归null`() {
        assertNull(decodeEvalJson(null))
        assertNull(decodeEvalJson(""), "空串不是合法 JSON")
        assertNull(decodeEvalJson("\"未闭合"))
    }

    @Test
    fun `定格JS为自包含表达式语句`() {
        // 契约：evaluateJavascript 只收表达式——IIFE 必须自闭合且返回字符串；活页零突变（克隆路）。
        val js = RichFreezeCapture.FREEZE_CAPTURE_JS
        assertTrue(js.startsWith("(function(){") && js.endsWith("})()"), "IIFE 形态")
        assertTrue(js.contains("cloneNode(true)"), "克隆序列化——失败路径活页原样保留")
        assertTrue(js.contains("s[i].remove()"), "剥 script（恰好跑一遍原则 D3）")
        assertTrue(js.contains("document.doctype?'<!DOCTYPE html>':''"), "doctype 跟随（模式保持）")
    }

    @Test
    fun `解码路径与Json原语等价`() {
        // 防回归：decodeEvalJson 与直接 Json 原语解码语义一致（同一输入同一输出）
        val raw = Json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive("line1\nline2"))
        assertEquals("line1\nline2", decodeEvalJson(raw))
    }
}
