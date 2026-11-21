package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ProviderType
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 思考回传（2026-11-10 提供商级开关）契约测试：
// 开 = 思考原文/签名随历史行透传到 wire 消息；关 = 载荷一律不进请求（工具配对照常，只剥思考）。
class ThinkingPassbackTest {

    // 纯文本轮：思考 + 签名 + 正文
    private fun plainHistory() = listOf(
        ChatMessage(
            "m1", ChatRole.User, listOf(ChatMessagePart.Text("9.11 和 9.8 哪个大？")),
        ),
        ChatMessage(
            "m2", ChatRole.Assistant, listOf(
                ChatMessagePart.Thinking("先比十分位。", createdAt = 1L, finishedAt = 2L, signature = "SIG_A"),
                ChatMessagePart.Text("9.8 更大。"),
            ),
        ),
    )

    // 工具轮：思考 → 工具 → 正文
    private fun toolHistory() = listOf(
        ChatMessage(
            "m3", ChatRole.Assistant, listOf(
                ChatMessagePart.Thinking("查一下。", createdAt = 1L, finishedAt = 2L, signature = "SIG_B"),
                ChatMessagePart.Tool("web_search", content = "42", arguments = "{}", toolCallId = "c1"),
                ChatMessagePart.Text("查完了。"),
            ),
        ),
    )

    @Test
    fun `开时纯文本轮思考原文与签名随行透传`() {
        val rows = ChatInputMapper.historyOf(plainHistory(), thinkingPassback = true)
        val assistant = rows[1]
        assertEquals("先比十分位。", assistant.reasoning)
        assertEquals(listOf("SIG_A"), assistant.thinkingSignatures)
    }

    @Test
    fun `开时纯文本轮落 wire 带 reasoning 与 Claude 签名块`() {
        val wire = ChatInputMapper.toPromptMessages(
            listOf(
                PipelineMessage(
                    "assistant", "9.8 更大。", "chatHistory·assistant",
                    reasoning = "先比十分位。", thinkingSignatures = listOf("SIG_A"),
                ),
            ),
        )
        val m = wire.single()
        assertEquals("先比十分位。", m.reasoning, "OpenAI 消费：reasoning_content 的取值源")
        val block = m.nativeBlocks.single()
        assertEquals(ProviderType.Claude, block.protocol)
        assertEquals("thinking", block.payload["type"]!!.jsonPrimitive.content)
        assertEquals("", block.payload["thinking"]!!.jsonPrimitive.content)
        assertEquals("SIG_A", block.payload["signature"]!!.jsonPrimitive.content)
    }

    @Test
    fun `关时思考载荷一律不进请求`() {
        val rows = ChatInputMapper.historyOf(plainHistory(), thinkingPassback = false)
        val assistant = rows[1]
        assertEquals("", assistant.reasoning, "关 = 思考原文不透传")
        assertTrue(assistant.thinkingSignatures.isEmpty(), "关 = 签名不透传")
        // 落 wire 同样干净：无 reasoning、无专有块
        val wire = ChatInputMapper.toPromptMessages(
            listOf(PipelineMessage("assistant", "9.8 更大。", "chatHistory·assistant")),
        )
        assertEquals("", wire.single().reasoning)
        assertTrue(wire.single().nativeBlocks.isEmpty())
    }

    @Test
    fun `关时工具段照常配对只剥思考`() {
        val rows = ChatInputMapper.historyOf(toolHistory(), thinkingPassback = false)
        val segments = rows[0].segments
        assertEquals(3, segments.size, "assistant(tool_use) + tool(result) + assistant(text) 配对不变")
        assertTrue(segments.all { it.nativeBlocks.isEmpty() }, "关 = 签名块不随段回传")
        assertTrue(segments.all { it.reasoning.isEmpty() }, "关 = 思考原文不随段回传")
    }

    @Test
    fun `开时工具段思考载荷搭在段上回传`() {
        val rows = ChatInputMapper.historyOf(toolHistory(), thinkingPassback = true)
        val segments = rows[0].segments
        // 思考先于工具调用 ⇒ 载荷落在 tool_use 段
        val callSeg = segments.first { it.toolCalls.isNotEmpty() }
        assertEquals("查一下。", callSeg.reasoning)
        assertEquals("SIG_B", callSeg.nativeBlocks.single().payload["signature"]!!.jsonPrimitive.content)
        // 正文段的载荷已被 drain 干净
        val textSeg = segments.last { it.text.isNotBlank() }
        assertEquals("", textSeg.reasoning)
        assertTrue(textSeg.nativeBlocks.isEmpty())
    }

    @Test
    fun `管线全程透传思考载荷不被预设改写`() {
        // 预设路线：reasoning/签名必须随行穿到最终消息（正则/宏/squash 不碰）
        val r = PromptBuilder.build(
            card = PipelineCard(name = "角", description = "描述"),
            preset = null,
            history = listOf(
                PipelineHistoryMessage(
                    role = "assistant",
                    content = "9.8 更大。",
                    reasoning = "先比十分位。",
                    thinkingSignatures = listOf("SIG_A"),
                ),
            ),
            config = PipelineConfig(cardRequire = listOf("name")),
        )
        val line = r.messages.first { it.slot == "chatHistory·assistant" }
        assertEquals("先比十分位。", line.reasoning)
        assertEquals(listOf("SIG_A"), line.thinkingSignatures)
    }

    @Test
    fun `丢空不丢纯思考行`() {
        // 正文空但带思考载荷（极端形态）⇒ 必须保留，否则回传蒸发
        val r = PromptBuilder.build(
            card = PipelineCard(name = "角", description = "描述"),
            preset = null,
            history = listOf(
                PipelineHistoryMessage(role = "assistant", content = "", reasoning = "只剩思考"),
            ),
            config = PipelineConfig(cardRequire = listOf("name")),
        )
        assertTrue(
            r.messages.any { it.reasoning == "只剩思考" },
            "纯思考历史行不得被 dropEmpty 丢掉",
        )
    }

    @Test
    fun `无思考的历史行载荷为空不引入噪声`() {
        val rows = ChatInputMapper.historyOf(
            listOf(ChatMessage("m1", ChatRole.User, listOf(ChatMessagePart.Text("你好")))),
            thinkingPassback = true,
        )
        assertEquals("", rows[0].reasoning)
        assertTrue(rows[0].thinkingSignatures.isEmpty())
        assertNull(rows[0].segments.firstOrNull()?.reasoning)
    }
}
