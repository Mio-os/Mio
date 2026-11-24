package com.mine.mio.core.network.chat

import com.mine.mio.core.model.BlockKind
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ToolCall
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

// Claude 块序保真回归：assistant content 必须按原序回放（官方禁 rearrange/partially drop）；只管块序列
class ClaudeBlockOrderTest {

    private val provider = Provider(
        id = "p1",
        name = "测试",
        type = ProviderType.Claude,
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

    // 按到达序喂 content_block_start，产出块序（模拟真实 SSE）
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
        // 核心回归：交错块序必须原样保留，按类型分组输出即官方判「重排」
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
        // 交错的思考块序列必须逐位一致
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
        // 官方明示 redacted_thinking 也必须占位、不得跳过
        assertEquals(
            listOf(BlockKind.NATIVE, BlockKind.TEXT, BlockKind.NATIVE),
            orderOf("redacted_thinking", "text", "thinking"),
        )
    }

    @Test
    fun `块序缺失时退回专有块-正文-工具`() {
        // 历史消息 / 非流式来源没有块序：退回典型产出序，仍不得丢块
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
        // 兜底：顺序表漏了某类块时不能静默丢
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
        // 编排侧把一轮正文增量合并为一个 text 条目：多个 TEXT 槽位只有第一个吐内容，内容不丢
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
        // 各家只取自己那份：别家块既不入序也不出现在请求体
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
        // 别家块被过滤：无块时退回字符串 content 形态，关键是别家块绝不出现
        val content = body["messages"]!!.jsonArray[0].jsonObject["content"]!!
        assertEquals("说", content.jsonPrimitive.content)
        assertFalse(body.toString().contains("signature"))
    }

    @Test
    fun `重复的 content_block_start 不重复计入块序`() {
        // 异常流可能对同一 index 重发 start；块序不应因此膨胀
        val order = mutableMapOf<Int, BlockKind>()
        val evt = """{"type":"content_block_start","index":0,"content_block":{"type":"thinking"}}"""
        ClaudeStreamFormat.accumulateBlockOrder(evt, order)
        ClaudeStreamFormat.accumulateBlockOrder(evt, order)
        assertEquals(mapOf(0 to BlockKind.NATIVE), order)
    }

    @Test
    fun `块 start 乱序到达仍按 index 还原真实位次`() {
        // index 是权威位次：事件乱序到达也按协议位次还原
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

    @Test
    fun `工具结果后紧跟视觉通道user消息时合并为单条user避免连续user报400`() {
        val body = bodyOf(
            listOf(
                PromptMessage("tool", listOf("shot"), toolCallId = "t1", toolName = "browser_screenshot"),
                PromptMessage("tool", listOf("tabs"), toolCallId = "t2", toolName = "browser_tabs"),
                PromptMessage("user", listOf("（browser_screenshot 返回的图片）")),
            ),
        )
        val messages = body["messages"]!!.jsonArray
        assertEquals(1, messages.size, "两条 tool_result 与紧随的 user 提示必须合并进同一条 user 消息")
        assertEquals("user", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
        val types = messages[0].jsonObject["content"]!!.jsonArray.map {
            it.jsonObject["type"]!!.jsonPrimitive.content
        }
        assertEquals(listOf("tool_result", "tool_result", "text"), types)
    }
}