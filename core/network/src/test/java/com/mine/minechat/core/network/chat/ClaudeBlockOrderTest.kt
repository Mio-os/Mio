package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.BlockKind
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.NativeBlock
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ToolCall
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/**
 * Claude **块序保真**回归（2026-10-13）。
 *
 * 官方原文（Thinking 页「Preserving thinking blocks」）：
 *   "Within the latest assistant message, the sequence of consecutive thinking blocks must match
 *    what the model generated in the original request: you can't rearrange, edit, or partially
 *    drop them. This includes redacted_thinking blocks."
 *   "Pass every thinking block back to the API complete and unmodified, alongside the tool_use
 *    block it accompanied."
 *
 * 事故：初版实现把 assistant content **按类型分组输出**（专有块 → 正文 → 工具），
 * 在 `text, thinking, tool_use` 这类交错回合下会把序列改写成 `thinking, text, tool_use`
 * —— 正是官方明禁的「rearrange」⇒ 400。本测试钉住「原序回放」。
 *
 * 与 `ClaudeThinkingBlockTest` 的分工：那个管**块内容**（签名字节、形态、协议隔离），
 * 这个只管**块序列**。两者独立失效，故独立成文件。
 */
class ClaudeBlockOrderTest {

    private val provider = Provider(
        id = "p1",
        name = "测试",
        type = ProviderType.Claude,
        baseUrls = emptyMap(),
        apiKey = "k",
    )

    private val json = Json { ignoreUnknownKeys = true }

    private fun bodyOf(messages: List<PromptMessage>): JsonObject {
        val raw = ClaudeStreamFormat.buildRequest(
            ChatStreamRequest(messages = messages, modelId = "claude-opus-4-8", provider = provider),
        ).body!!.let { b ->
            val buf = Buffer()
            b.writeTo(buf)
            buf.readUtf8()
        }
        return json.parseToJsonElement(raw).jsonObject
    }

    private fun typesOf(body: JsonObject, index: Int = 0): List<String> =
        body["messages"]!!.jsonArray[index].jsonObject["content"]!!.jsonArray
            .map { it.jsonObject["type"]!!.jsonPrimitive.content }

    private fun contentOf(body: JsonObject, index: Int = 0) =
        body["messages"]!!.jsonArray[index].jsonObject["content"]!!.jsonArray

    /** 按到达序喂 content_block_start，产出块序（模拟真实 SSE）。 */
    private fun orderOf(vararg blockTypes: String): List<BlockKind> {
        val order = mutableMapOf<Int, BlockKind>()
        blockTypes.forEachIndexed { i, t ->
            ClaudeStreamFormat.accumulateBlockOrder(
                """{"type":"content_block_start","index":$i,"content_block":{"type":"$t"}}""",
                order,
            )
        }
        return order.toSortedMap().values.toList()
    }

    private fun thinkingBlock(sig: String) = NativeBlock(
        ProviderType.Claude,
        buildJsonObject { put("type", "thinking"); put("thinking", sig); put("signature", sig) },
    )

    @Test
    fun `块序按 content_block_start 到达序记录`() {
        assertEquals(
            listOf(BlockKind.NATIVE, BlockKind.TEXT, BlockKind.TOOL),
            orderOf("thinking", "text", "tool_use"),
        )
    }

    @Test
    fun `交错回合的块序不被重排`() {
        // 核心回归：text, thinking, tool_use 的交错必须原样保留。
        // 按类型分组输出会变成 thinking, text, tool_use ⇒ 官方判「重排」⇒ 400。
        val order = orderOf("text", "thinking", "tool_use")
        assertEquals(listOf(BlockKind.TEXT, BlockKind.NATIVE, BlockKind.TOOL), order)

        val body = bodyOf(
            listOf(
                PromptMessage(
                    "assistant",
                    listOf("先说一句"),
                    toolCalls = listOf(ToolCall("t1", "f", buildJsonObject { })),
                    nativeBlocks = listOf(thinkingBlock("S")),
                    blockOrder = order,
                ),
            ),
        )
        assertEquals(listOf("text", "thinking", "tool_use"), typesOf(body))
    }

    @Test
    fun `多段思考与工具交错全部保序`() {
        // thinking, tool_use, thinking, tool_use —— 交错的思考块序列必须逐位一致。
        val order = orderOf("thinking", "tool_use", "thinking", "tool_use")
        assertEquals(
            listOf(BlockKind.NATIVE, BlockKind.TOOL, BlockKind.NATIVE, BlockKind.TOOL),
            order,
        )
        val body = bodyOf(
            listOf(
                PromptMessage(
                    "assistant",
                    emptyList(),
                    toolCalls = listOf(
                        ToolCall("t1", "f1", buildJsonObject { }),
                        ToolCall("t2", "f2", buildJsonObject { }),
                    ),
                    nativeBlocks = listOf(thinkingBlock("A"), thinkingBlock("B")),
                    blockOrder = order,
                ),
            ),
        )
        assertEquals(listOf("thinking", "tool_use", "thinking", "tool_use"), typesOf(body))
        // 两个思考块的签名各自归位（A 在前、B 在后，不得互换）
        val content = contentOf(body)
        assertEquals("A", content[0].jsonObject["signature"]!!.jsonPrimitive.content)
        assertEquals("B", content[2].jsonObject["signature"]!!.jsonPrimitive.content)
    }

    @Test
    fun `redacted_thinking 参与块序`() {
        // 官方明示「This includes redacted_thinking blocks」——它也必须占位、不得被跳过。
        assertEquals(
            listOf(BlockKind.NATIVE, BlockKind.TEXT, BlockKind.NATIVE),
            orderOf("redacted_thinking", "text", "thinking"),
        )
    }

    @Test
    fun `块序缺失时退回专有块-正文-工具`() {
        // 历史消息 / 非流式来源没有块序：退回 Claude 典型产出序，仍不得丢块。
        val body = bodyOf(
            listOf(
                PromptMessage(
                    "assistant",
                    listOf("说"),
                    toolCalls = listOf(ToolCall("t1", "f", buildJsonObject { })),
                    nativeBlocks = listOf(thinkingBlock("S")),
                ),
            ),
        )
        assertEquals(listOf("thinking", "text", "tool_use"), typesOf(body))
    }

    @Test
    fun `块序未覆盖的尾块仍被发出不得丢弃`() {
        // 兜底：顺序表漏了某类块时不能静默丢（「partially drop」同样违规）。
        val body = bodyOf(
            listOf(
                PromptMessage(
                    "assistant",
                    listOf("说"),
                    toolCalls = listOf(ToolCall("t1", "f", buildJsonObject { })),
                    nativeBlocks = listOf(thinkingBlock("S")),
                    blockOrder = listOf(BlockKind.TEXT), // 只声明了正文
                ),
            ),
        )
        assertEquals(listOf("text", "thinking", "tool_use"), typesOf(body))
    }

    @Test
    fun `多段正文槽位共享同一份合并正文且内容不丢`() {
        // 编排侧把一轮的正文增量合并为**一个** text 条目（无法从增量流还原正文块边界）。
        // 故多个 TEXT 槽位只有第一个吐出内容、后续为空——**内容不丢**（全在首块），
        // 仅正文块边界被合并。官方禁止的是 **thinking 块**的序列重排，正文合并不违规。
        val body = bodyOf(
            listOf(
                PromptMessage(
                    "assistant",
                    listOf("合并后的正文"),
                    toolCalls = listOf(ToolCall("t1", "f", buildJsonObject { })),
                    nativeBlocks = listOf(thinkingBlock("S")),
                    blockOrder = listOf(
                        BlockKind.TEXT,
                        BlockKind.NATIVE,
                        BlockKind.TEXT,
                        BlockKind.TOOL,
                    ),
                ),
            ),
        )
        assertEquals(listOf("text", "thinking", "tool_use"), typesOf(body))
        val content = contentOf(body)
        assertEquals("合并后的正文", content[0].jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `非 Claude 协议的块不参与块序回放`() {
        // 并集口径的前提：各家只取自己那份。别家块既不入序也不出现在请求体。
        val foreign = NativeBlock(
            ProviderType.Google,
            buildJsonObject { put("type", "thinking"); put("thinking", "x"); put("signature", "S") },
        )
        val body = bodyOf(
            listOf(
                PromptMessage(
                    "assistant",
                    listOf("说"),
                    nativeBlocks = listOf(foreign),
                    blockOrder = listOf(BlockKind.NATIVE, BlockKind.TEXT),
                ),
            ),
        )
        // 别家块被过滤 ⇒ 只剩一条正文，无块时退回字符串 content 形态；关键是别家块绝不出现
        val content = body["messages"]!!.jsonArray[0].jsonObject["content"]!!
        assertEquals("说", content.jsonPrimitive.content)
        assertFalse(body.toString().contains("signature"))
    }

    @Test
    fun `重复的 content_block_start 不重复计入块序`() {
        // 异常流可能对同一 index 重发 start；块序是「块边界」而非「事件数」，不应因此膨胀。
        val order = mutableMapOf<Int, BlockKind>()
        val evt = """{"type":"content_block_start","index":0,"content_block":{"type":"thinking"}}"""
        ClaudeStreamFormat.accumulateBlockOrder(evt, order)
        ClaudeStreamFormat.accumulateBlockOrder(evt, order)
        assertEquals(mapOf(0 to BlockKind.NATIVE), order)
    }

    @Test
    fun `块 start 乱序到达仍按 index 还原真实位次`() {
        // index 是权威位次：即使事件乱序到达，回放也必须按协议位次而非到达序。
        val order = mutableMapOf<Int, BlockKind>()
        ClaudeStreamFormat.accumulateBlockOrder(
            """{"type":"content_block_start","index":2,"content_block":{"type":"tool_use"}}""",
            order,
        )
        ClaudeStreamFormat.accumulateBlockOrder(
            """{"type":"content_block_start","index":0,"content_block":{"type":"thinking"}}""",
            order,
        )
        ClaudeStreamFormat.accumulateBlockOrder(
            """{"type":"content_block_start","index":1,"content_block":{"type":"text"}}""",
            order,
        )
        assertEquals(
            listOf(BlockKind.NATIVE, BlockKind.TEXT, BlockKind.TOOL),
            order.toSortedMap().values.toList(),
        )
    }
}