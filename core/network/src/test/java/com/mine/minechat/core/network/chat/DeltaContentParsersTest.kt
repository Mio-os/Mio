package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamEvent
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// delta 内容路由注册表契约：OpenAI CC 兄弟字段与 Mistral 块、Responses 思考事件、Gemini thought 两形
class DeltaContentParsersTest {

    private fun obj(raw: String) = streamJson.parseToJsonElement(raw).jsonObject

    // ---- OpenAI Chat Completions ----

    @Test
    fun `reasoning_content 字符串映射 ThinkingDelta`() {
        val events = openAiDeltaEvents(obj("""{"reasoning_content":"想一下"}"""))
        assertEquals(listOf(ChatStreamEvent.ThinkingDelta("想一下")), events)
    }

    @Test
    fun `reasoning 是 reasoning_content 缺席时的兜底探测`() {
        val events = openAiDeltaEvents(obj("""{"reasoning":"兜底"}"""))
        assertEquals(listOf(ChatStreamEvent.ThinkingDelta("兜底")), events)
    }

    @Test
    fun `思考与正文同帧时思考先发正文后发`() {
        val events = openAiDeltaEvents(obj("""{"reasoning_content":"想","content":"答"}"""))
        assertEquals(listOf(ChatStreamEvent.ThinkingDelta("想"), ChatStreamEvent.TextDelta("答")), events)
    }

    @Test
    fun `content 字符串映射 TextDelta 空串不发`() {
        assertEquals(listOf(ChatStreamEvent.TextDelta("答")), openAiDeltaEvents(obj("""{"content":"答"}""")))
        assertEquals(emptyList<ChatStreamEvent>(), openAiDeltaEvents(obj("""{"content":""}""")))
    }

    @Test
    fun `Mistral 思考帧 content 数组 thinking 块取内层 text`() {
        val events = openAiDeltaEvents(
            obj("""{"content":[{"type":"thinking","thinking":[{"type":"text","text":"推"}]}]}"""),
        )
        assertEquals(listOf(ChatStreamEvent.ThinkingDelta("推")), events)
    }

    @Test
    fun `Mistral 过渡帧思考块与正文块同帧保序`() {
        val events = openAiDeltaEvents(
            obj(
                """{"content":[{"type":"thinking","thinking":[{"type":"text","text":"结"}]},""" +
                    """{"type":"text","text":"答"}]}""",
            ),
        )
        assertEquals(listOf(ChatStreamEvent.ThinkingDelta("结"), ChatStreamEvent.TextDelta("答")), events)
    }

    @Test
    fun `Mistral 未知块类型与非对象元素跳过`() {
        val events = openAiDeltaEvents(obj("""{"content":[{"type":"reference","text":"r"},"裸串"]}"""))
        assertEquals(emptyList<ChatStreamEvent>(), events)
    }

    @Test
    fun `content 缺省或 null 无事件`() {
        assertEquals(emptyList<ChatStreamEvent>(), openAiDeltaEvents(obj("""{}""")))
        assertEquals(emptyList<ChatStreamEvent>(), openAiDeltaEvents(obj("""{"content":null}""")))
    }

    @Test
    fun `OpenAiStreamFormat 整帧委托 Mistral 思考块`() {
        val events = OpenAiStreamFormat.parseDelta(
            """{"choices":[{"delta":{"content":[{"type":"thinking","thinking":[{"type":"text","text":"推"}]}]}}]}""",
        )
        assertEquals(listOf(ChatStreamEvent.ThinkingDelta("推")), events)
    }

    // ---- OpenAI Responses ----

    @Test
    fun `reasoning_summary_text 与 reasoning_text 事件映射 ThinkingDelta`() {
        assertEquals(
            listOf(ChatStreamEvent.ThinkingDelta("摘要")),
            openAiResponsesThinkingDelta(obj("""{"type":"response.reasoning_summary_text.delta","delta":"摘要"}""")),
        )
        assertEquals(
            listOf(ChatStreamEvent.ThinkingDelta("原文")),
            openAiResponsesThinkingDelta(obj("""{"type":"response.reasoning_text.delta","delta":"原文"}""")),
        )
    }

    @Test
    fun `Responses 非思考事件返回 null 空增量返回空表`() {
        assertNull(openAiResponsesThinkingDelta(obj("""{"type":"response.output_text.delta","delta":"答"}""")))
        assertEquals(
            emptyList<ChatStreamEvent>(),
            openAiResponsesThinkingDelta(obj("""{"type":"response.reasoning_text.delta","delta":""}""")),
        )
    }

    // ---- Gemini ----

    @Test
    fun `thought 字符串形即思考增量`() {
        val events = geminiPartEvents(obj("""{"text":"x","thought":"思考"}"""))
        assertEquals(listOf(ChatStreamEvent.ThinkingDelta("思考")), events)
    }

    @Test
    fun `thought 布尔形 text 本身是思考`() {
        val events = geminiPartEvents(obj("""{"text":"思考","thought":true}"""))
        assertEquals(listOf(ChatStreamEvent.ThinkingDelta("思考")), events)
    }

    @Test
    fun `无 thought 或 thought 为 false 时 text 是正文`() {
        assertEquals(listOf(ChatStreamEvent.TextDelta("答")), geminiPartEvents(obj("""{"text":"答"}""")))
        assertEquals(listOf(ChatStreamEvent.TextDelta("答")), geminiPartEvents(obj("""{"text":"答","thought":false}""")))
    }

    @Test
    fun `text 缺省无事件`() {
        assertEquals(emptyList<ChatStreamEvent>(), geminiPartEvents(obj("""{"thought":true}""")))
    }

    @Test
    fun `GeminiStreamFormat 整帧委托 part 路由`() {
        val events = GeminiStreamFormat.parseDelta(
            """{"candidates":[{"content":{"parts":[{"text":"思考","thought":true}]}}]}""",
        )
        assertEquals(listOf(ChatStreamEvent.ThinkingDelta("思考")), events)
    }
}
