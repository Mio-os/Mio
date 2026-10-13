package com.mine.minechat.core.network.chat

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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Claude **思考块往返**回归（2026-10-13）。
 *
 * 官方契约：工具回环内，assistant 消息的 thinking / redacted_thinking 块必须**原样**回传；
 * 重建或丢弃即 400（`thinking or redacted_thinking blocks in the latest assistant message cannot be modified`）。
 * 我方此前把 Claude 归一到 OpenAI 形状（role/texts/toolCalls），专有块**无处安放、被静默丢弃**。
 *
 * 本测试钉两端（与 GeminiThoughtSignatureTest 同款口径：只钉一端会漏「收对了但发丢了」）：
 * ① 收侧 `accumulateNativeBlocks` 能否把三段式流（start + thinking_delta + signature_delta）拼成完整块；
 * ② 发侧 `buildRequest().body` 最终字节里，该块是否**原样**出现在 assistant 消息 content 数组、且**先于** tool_use。
 */
class ClaudeThinkingBlockTest {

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

    /** 取出第 [index] 条 messages 的 content 数组。 */
    private fun contentOf(body: JsonObject, index: Int) =
        body["messages"]!!.jsonArray[index].jsonObject["content"]!!.jsonArray

    /** 流式累积 thinking 块：start(起块) → thinking_delta(文本) → signature_delta(签名) → stop。 */
    private fun accumulateThinking(acc: MutableMap<Int, NativeBlockAcc>) {
        ClaudeStreamFormat.accumulateNativeBlocks(
            """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""",
            acc,
        )
        ClaudeStreamFormat.accumulateNativeBlocks(
            """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"先算 150*50"}}""",
            acc,
        )
        ClaudeStreamFormat.accumulateNativeBlocks(
            """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"SIG_ABC"}}""",
            acc,
        )
    }

    // ---- 收侧 ----

    @Test
    fun `三段式流拼出完整 thinking 块`() {
        val acc = mutableMapOf<Int, NativeBlockAcc>()
        accumulateThinking(acc)
        val slot = acc.getValue(0)
        assertEquals("thinking", slot.type)
        assertEquals("先算 150*50", slot.text.toString())
        assertEquals("SIG_ABC", slot.signature)
    }

    @Test
    fun `redacted_thinking 的密文在 start 一次性收下`() {
        // 加密思考内容不可见，但**同样必须回传**，漏了也是 400。
        val acc = mutableMapOf<Int, NativeBlockAcc>()
        ClaudeStreamFormat.accumulateNativeBlocks(
            """{"type":"content_block_start","index":0,"content_block":{"type":"redacted_thinking","data":"ENC_XYZ"}}""",
            acc,
        )
        val slot = acc.getValue(0)
        assertEquals("redacted_thinking", slot.type)
        assertEquals("ENC_XYZ", slot.signature)
    }

    @Test
    fun `tool_use 块不被误收为专有块`() {
        // 同一 index 空间里 tool_use 与 thinking 混流；专有块累积器必须只认 thinking 两型。
        val acc = mutableMapOf<Int, NativeBlockAcc>()
        ClaudeStreamFormat.accumulateNativeBlocks(
            """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"t1","name":"f"}}""",
            acc,
        )
        assertTrue(acc.isEmpty(), "tool_use 不得进专有块累积器")
    }

    @Test
    fun `正文的 text_delta 不建专有块空槽`() {
        // 真机回放发现（2026-10-13）：真实流里 thinking 与 text 分处不同 index，
        // 而 text 的 content_block_delta 同样带 index——若不先判 delta 类型就 getOrPut，
        // 会为每个正文块建一个 type=null 的空槽（被下游过滤掉、行为无害，但纯属浪费）。
        val acc = mutableMapOf<Int, NativeBlockAcc>()
        ClaudeStreamFormat.accumulateNativeBlocks(
            """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"正文"}}""",
            acc,
        )
        assertTrue(acc.isEmpty(), "text_delta 不得在专有块表里留下空槽")
        // 而思考类 delta 仍必须正常落槽
        ClaudeStreamFormat.accumulateNativeBlocks(
            """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"想"}}""",
            acc,
        )
        assertEquals(1, acc.size, "thinking_delta 必须落槽")
        assertEquals("想", acc[0]!!.text.toString())
    }

    @Test
    fun `正文块 start 不入专有块表`() {
        // 真实流中 text 块有 content_block_start；它同样不该进专有块表。
        val acc = mutableMapOf<Int, NativeBlockAcc>()
        ClaudeStreamFormat.accumulateNativeBlocks(
            """{"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}""",
            acc,
        )
        assertTrue(acc.isEmpty(), "text 块 start 不得进专有块累积器")
    }

    // ---- 发侧 ----

    @Test
    fun `回传时 thinking 块原样出现在 assistant content 且先于 tool_use`() {
        // 官方要求顺序与生成时一致：思考块在 tool_use 之前。
        val block = NativeBlock(
            ProviderType.Claude,
            buildJsonObject {
                put("type", "thinking")
                put("thinking", "先算 150*50")
                put("signature", "SIG_ABC")
            },
        )
        val call = ToolCall("t1", "calc", buildJsonObject { put("expr", "150*50") })
        val body = bodyOf(
            listOf(PromptMessage("assistant", emptyList(), toolCalls = listOf(call), nativeBlocks = listOf(block))),
        )
        val content = contentOf(body, 0)
        assertEquals("thinking", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("SIG_ABC", content[0].jsonObject["signature"]!!.jsonPrimitive.content)
        assertEquals("tool_use", content[1].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `签名逐字节原样不改写`() {
        // 签名是加密串，任何再序列化/字段重排都可能破坏它 ⇒ 只搬运、不解析。
        val weird = """BDaL4VrbR2Oj0hO4XpJxT28J5T+/=a b"c\d"""
        val block = NativeBlock(
            ProviderType.Claude,
            buildJsonObject {
                put("type", "thinking")
                put("thinking", "")
                put("signature", weird)
            },
        )
        val body = bodyOf(listOf(PromptMessage("assistant", emptyList(), nativeBlocks = listOf(block))))
        assertEquals(weird, contentOf(body, 0)[0].jsonObject["signature"]!!.jsonPrimitive.content)
    }

    @Test
    fun `别家协议的专有块不串进 Claude 请求体`() {
        // 并集口径的前提：各家只取自己那一份。串味即未知字段 400。
        val foreign = NativeBlock(
            ProviderType.Google,
            buildJsonObject { put("type", "thinking"); put("thinking", "x"); put("signature", "S") },
        )
        val call = ToolCall("t1", "f", buildJsonObject { })
        val body = bodyOf(
            listOf(PromptMessage("assistant", emptyList(), toolCalls = listOf(call), nativeBlocks = listOf(foreign))),
        )
        val content = contentOf(body, 0)
        assertEquals(1, content.size, "只有 tool_use，别家块不得出现")
        assertEquals("tool_use", content[0].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `同轮正文随工具调用一起回传且序为 思考-正文-工具`() {
        // 官方要求 assistant 消息原样回传；漏正文即「重建消息」，与丢思考块同属被禁的改写。
        val block = NativeBlock(
            ProviderType.Claude,
            buildJsonObject { put("type", "thinking"); put("thinking", "想"); put("signature", "S") },
        )
        val call = ToolCall("t1", "f", buildJsonObject { })
        val body = bodyOf(
            listOf(
                PromptMessage("assistant", listOf("我先查一下"), toolCalls = listOf(call), nativeBlocks = listOf(block)),
            ),
        )
        val content = contentOf(body, 0)
        assertEquals("thinking", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("text", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("我先查一下", content[1].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("tool_use", content[2].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `无专有块时 content 只有 tool_use`() {
        val call = ToolCall("t1", "f", buildJsonObject { })
        val body = bodyOf(listOf(PromptMessage("assistant", emptyList(), toolCalls = listOf(call))))
        assertEquals(1, contentOf(body, 0).size)
    }

    // ---- 中间环节：封块（收 → 存 → 发 链路的中间一环，两端测试都盖不到） ----

    @Test
    fun `thinking 块封成 type-thinking-signature 三键`() {
        val acc = NativeBlockAcc().apply {
            type = "thinking"
            text.append("先算 150*50")
            signature = "SIG_ABC"
        }
        val block = claudeNativeBlockOf(acc)!!
        assertEquals(ProviderType.Claude, block.protocol)
        assertEquals(
            """{"type":"thinking","thinking":"先算 150*50","signature":"SIG_ABC"}""",
            block.payload.toString(),
        )
    }

    @Test
    fun `redacted_thinking 封成 type-data 两键`() {
        // 形态与 thinking **不同**：密文在 data，不得写出 thinking/signature 键（否则字段非法）。
        val acc = NativeBlockAcc().apply { type = "redacted_thinking"; signature = "ENC_XYZ" }
        val block = claudeNativeBlockOf(acc)!!
        assertEquals("""{"type":"redacted_thinking","data":"ENC_XYZ"}""", block.payload.toString())
    }

    @Test
    fun `无签名的块封块时丢弃`() {
        // 无签名回传无意义且会 400 ⇒ 直接不产出块。
        assertNull(claudeNativeBlockOf(NativeBlockAcc().apply { type = "thinking"; text.append("只有文本") }))
        assertNull(claudeNativeBlockOf(NativeBlockAcc()))
    }

    @Test
    fun `完整块经收发两端往返后逐键一致`() {
        // 不只看签名字符串，要看**完整块**往返（签名字段对但整块字段/值变了同样违规）。
        val acc = NativeBlockAcc().apply {
            type = "thinking"
            text.append("多行\n思考 \"含引号\" 与反斜杠\\")
            signature = """BDaL4VrbR2Oj0hO4XpJxT28J5T+/=a b"c\d"""
        }
        val block = claudeNativeBlockOf(acc)!!
        val body = bodyOf(listOf(PromptMessage("assistant", emptyList(), nativeBlocks = listOf(block))))
        val sent = contentOf(body, 0)[0].jsonObject
        assertEquals(block.payload, sent, "块经发侧序列化后必须与原 payload 逐键一致")
        assertEquals(acc.text.toString(), sent["thinking"]!!.jsonPrimitive.content)
        assertEquals(acc.signature, sent["signature"]!!.jsonPrimitive.content)
    }

    @Test
    fun `纯对话消息不受专有块逻辑影响`() {
        // 单文本无块 ⇒ 仍走字符串 content（省一层数组，且与既有行为一致）。
        val body = bodyOf(listOf(PromptMessage("user", listOf("你好"))))
        val content = body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content
        assertEquals("你好", content)
        assertFalse(body.toString().contains("signature"))
    }

    @Test
    fun `纯对话带思考块时走数组且块在前`() {
        // 思考块出现在**无工具调用**的 assistant 消息上（adaptive 下常见）：也必须能装下。
        val block = NativeBlock(
            ProviderType.Claude,
            buildJsonObject { put("type", "thinking"); put("thinking", "想"); put("signature", "S") },
        )
        val body = bodyOf(listOf(PromptMessage("assistant", listOf("答"), nativeBlocks = listOf(block))))
        val content = contentOf(body, 0)
        assertEquals("thinking", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("text", content[1].jsonObject["type"]!!.jsonPrimitive.content)
    }
}