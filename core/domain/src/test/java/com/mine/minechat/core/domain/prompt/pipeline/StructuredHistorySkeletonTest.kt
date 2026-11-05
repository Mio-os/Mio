package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.ToolCall
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 结构化历史骨架契约测试：预设展开/正则/宏/squash 不吞不碰 segments 结构，
// 落 wire 时按段展开——「高缓存 + 原样回传」的地基。
class StructuredHistorySkeletonTest {

    private val config = PipelineConfig(cardRequire = listOf("name"))

    private fun arg(name: String) = buildJsonObject { put("q", name) }

    // 一条带「思考→工具→正文」的历史（工具 use/result 立即配对）。
    private fun toolHistory(): PipelineHistoryMessage {
        val call = ToolCall(id = "c1", name = "web_search", arguments = arg("x"))
        return PipelineHistoryMessage(
            role = "assistant",
            content = "查完了，结果是 42。",
            segments = listOf(
                HistorySegment(role = "assistant", text = "我先查一下。"),
                HistorySegment(role = "assistant", toolCalls = listOf(call)),
                HistorySegment(role = "tool", text = "{\"answer\":42}", toolCallId = "c1", toolName = "web_search"),
                HistorySegment(role = "assistant", text = "查完了，结果是 42。"),
            ),
        )
    }

    // ── ① 预设展开保结构 ──

    @Test
    fun `预设展开后段载荷逐字不变`() {
        val r = PromptBuilder.build(
            card = PipelineCard(name = "角", description = "描述"),
            preset = null,
            history = listOf(toolHistory()),
            config = config,
        )
        val line = r.messages.first { it.slot == "chatHistory·assistant" }
        assertEquals(4, line.segments.size, "段必须原样穿过（不被压成一条）")
        assertEquals("c1", line.segments[1].toolCalls.single().id)
        assertEquals("web_search", line.segments[2].toolName)
        assertEquals("c1", line.segments[2].toolCallId)
    }

    // ── ② 正则 / 宏 / squash 不碰结构 ──

    @Test
    fun `聊天正则不改写带工具结构的历史行`() {
        val r = PromptBuilder.build(
            card = PipelineCard(name = "角", description = "描述"),
            preset = null,
            regexScripts = listOf(
                RegexScriptStub(
                    find = "/(.*)/s",
                    replace = "«$1»",
                    placement = listOf(RegexPlacement.AI_OUTPUT, RegexPlacement.USER_INPUT),
                ),
            ),
            history = listOf(toolHistory()),
            config = config.copy(regexExecute = true),
        )
        val line = r.messages.first { it.slot == "chatHistory·assistant" }
        assertEquals("查完了，结果是 42。", line.content, "正文不得被正则包壳")
        assertEquals(4, line.segments.size, "段数不得变化")
    }

    @Test
    fun `squash 不吞结构化行`() {
        val r = PromptBuilder.build(
            card = PipelineCard(name = "角", description = "描述"),
            preset = null,
            history = listOf(toolHistory()),
            config = config.copy(squashSystem = true),
        )
        val line = r.messages.first { it.slot == "chatHistory·assistant" }
        assertEquals(4, line.segments.size, "结构化行必须作为断链点，不被并入 system 串")
    }

    @Test
    fun `丢空不丢纯工具行`() {
        // 正文为空但带工具段（纯工具任务）⇒ 必须保留，否则工具轨迹蒸发
        val call = ToolCall(id = "c1", name = "t", arguments = JsonObject(emptyMap()))
        val pure = PipelineHistoryMessage(
            role = "assistant",
            content = "",
            segments = listOf(
                HistorySegment(role = "assistant", toolCalls = listOf(call)),
                HistorySegment(role = "tool", text = "r", toolCallId = "c1", toolName = "t"),
            ),
        )
        val r = PromptBuilder.build(
            card = PipelineCard(name = "角", description = "描述"),
            preset = null,
            history = listOf(pure),
            config = config,
        )
        assertTrue(
            r.messages.any { it.segments.isNotEmpty() },
            "纯工具历史行不得被 dropEmpty 丢掉",
        )
    }

    // ── ③ 落 wire 时按段展开 ──

    @Test
    fun `toPromptMessages 按段展开为 tool_use 加配对结果`() {
        val msgs = listOf(
            PipelineMessage("assistant", "查完了，结果是 42。", "chatHistory·assistant", toolHistory().segments),
        )
        val wire = ChatInputMapper.toPromptMessages(msgs)
        assertEquals(listOf("assistant", "assistant", "tool", "assistant"), wire.map { it.role })
        assertEquals("c1", wire[1].toolCalls.single().id)
        assertEquals("c1", wire[2].toolCallId)
        assertEquals("web_search", wire[2].toolName)
    }

    @Test
    fun `无段的行照旧单条发送`() {
        val wire = ChatInputMapper.toPromptMessages(
            listOf(PipelineMessage("assistant", "喵", "chatHistory·assistant")),
        )
        assertEquals(1, wire.size)
        assertEquals(listOf("喵"), wire.single().texts)
        assertTrue(wire.single().toolCalls.isEmpty())
    }

    // 最小正则脚本替身（只关心改写与否）。
    private fun RegexScriptStub(
        find: String,
        replace: String,
        placement: List<RegexPlacement>,
    ) = com.mine.minechat.core.model.RegexScript(
        id = "s1",
        name = "s1",
        findRegex = find,
        replaceString = replace,
        placement = placement,
    )
}