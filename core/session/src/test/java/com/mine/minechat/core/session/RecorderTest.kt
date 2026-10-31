package com.mine.minechat.core.session

import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.session.SessionEventTypes
import com.mine.minechat.core.model.session.TurnEndReason
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** 编码器 + 记录器 5 例：编码稳定 / 事件序列 / 大结果不内联 / 空实现零副作用。 */
class RecorderTest {

    @TempDir
    lateinit var root: File

    private val messages = listOf(
        PromptMessage("system", listOf("预设正文")),
        PromptMessage("user", listOf("你好")),
    )

    @Test
    fun `编码稳定且覆盖协议无关列`() {
        val a = PromptCodec.encode(messages)
        val b = PromptCodec.encode(messages)
        assertEquals(a, b, "同一批消息必须逐字节稳定")
        assertTrue(a.contains("\"role\":\"system\""))
        assertTrue(a.contains("预设正文"))
        assertTrue(a.contains("\"images\":0"))
        assertTrue(a.contains("\"blockOrder\":\"\""))
    }

    @Test
    fun `一轮完整流程产出方案 §2 的事件序列`() {
        val sink = JsonlSessionLog(root, CoroutineScope(Dispatchers.Unconfined))
        val rec = JsonlSessionRecorder(sink, PromptSnapshotStore(root))

        rec.turnStart("s1", "a1", "gpt-4o")
        rec.stepStart("s1", 1)
        rec.promptAssembled("s1", 1, "gpt-4o", messages)
        rec.toolCall("s1", 1, "call_1", "read_file", "{\"path\":\"a\"}")
        rec.toolResult("s1", 1, "call_1", false, "ok")
        rec.assistantMessage("s1", 1, "正文", listOf("call_1"))
        rec.stepEnd("s1", 1, TokenUsage(promptTokens = 10, completionTokens = 5))
        rec.turnEnd("s1", TurnEndReason.COMPLETED, "m1")
        sink.flush()

        val events = FileSessionLogSource(root).read("s1")
        assertEquals(
            listOf(
                SessionEventTypes.TURN_START,
                SessionEventTypes.STEP_START,
                SessionEventTypes.PROMPT_ASSEMBLED,
                SessionEventTypes.TOOL_CALL,
                SessionEventTypes.TOOL_RESULT,
                SessionEventTypes.ASSISTANT_MESSAGE,
                SessionEventTypes.STEP_END,
                SessionEventTypes.TURN_END,
            ),
            events.map { it.type },
        )
        val assembled = events.first { it.type == SessionEventTypes.PROMPT_ASSEMBLED }
        val hash = assembled.payload["hash"]!!.jsonPrimitive.content
        assertEquals(PromptCodec.encode(messages), FileSessionLogSource(root).promptSnapshot(hash))
        assertEquals(TurnEndReason.COMPLETED, events.last().payload["reason"]!!.jsonPrimitive.content)
        sink.close() // Windows 下不关句柄，@TempDir 清理会失败
    }

    @Test
    fun `大工具结果不内联只留摘要`() {
        val sink = JsonlSessionLog(root, CoroutineScope(Dispatchers.Unconfined))
        val rec = JsonlSessionRecorder(sink, PromptSnapshotStore(root))
        rec.toolResult("s1", 1, "c1", false, "x".repeat(5_000))
        sink.flush()

        val e = FileSessionLogSource(root).read("s1").single()
        assertEquals("", e.payload["text"]!!.jsonPrimitive.content)
        assertTrue(e.payload["truncated"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("5000", e.payload["bytes"]!!.jsonPrimitive.content)
        sink.close()
    }

    @Test
    fun `空实现在磁盘上零副作用`() {
        SessionRecorder.Noop.turnStart("s1", "a1", "m")
        SessionRecorder.Noop.turnEnd("s1", TurnEndReason.COMPLETED, null)
        assertFalse(File(root, "s1.jsonl").exists())
    }
}