package com.mine.mio.feature.chat.message

import com.mine.mio.feature.chat.pipeline.contentDocumentKey

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.feature.chat.message.parts.hasVisibleAssistantBody
import com.mine.mio.feature.chat.pipeline.PartKey
import com.mine.mio.feature.chat.pipeline.PartKeyMapper
import com.mine.mio.feature.chat.pipeline.ChainStep
import com.mine.mio.feature.chat.pipeline.MessagePartBlock
import com.mine.mio.feature.chat.pipeline.contentDocumentKeys
import com.mine.mio.feature.chat.pipeline.groupMessageParts
import com.mine.mio.feature.chat.pipeline.pairToolImages
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 聊天消息级 Key 稳定性契约测试：
 * 锁死流式→落库剥离空白 Text、联网来源卡重排、工具回显图归并后的身份零漂移。
 */
class ChatKeyStabilityContractTest {

    @Test
    fun `落库剥离前置与中间空白 Text 分片后所有可见段 PartKey、contentDocumentKey 与 entryKey 完全不变`() {
        val messageId = "msg-contract-1"
        val streamingParts = listOf(
            ChatMessagePart.Text(" \n "),
            ChatMessagePart.Thinking("思考一", createdAt = 100L, finishedAt = 200L),
            ChatMessagePart.Tool(name = "web_search", content = "ok", toolCallId = "call-1"),
            ChatMessagePart.Text("\t"),
            ChatMessagePart.Text("正文第一段"),
            ChatMessagePart.A2ui("{\"v\":1}"),
            ChatMessagePart.Text("   "),
            ChatMessagePart.Text("正文第二段"),
        )
        val settledParts = streamingParts.filterNot { it is ChatMessagePart.Text && it.content.isBlank() }

        val streamKeysByContent = PartKeyMapper.map(streamingParts)
            .filterNot { it.first is PartKey.TransientBlank }
            .map { it.first to contentDocumentKey(messageId, it.first) }
        val settledKeysByContent = PartKeyMapper.map(settledParts)
            .map { it.first to contentDocumentKey(messageId, it.first) }

        assertEquals(streamKeysByContent, settledKeysByContent)

        val streamEntryKeys = streamingParts.groupMessageParts().map { it::class to it.entryKey }
        val settledEntryKeys = settledParts.groupMessageParts().map { it::class to it.entryKey }
        assertEquals(streamEntryKeys, settledEntryKeys)
    }

    @Test
    fun `联网来源卡从正文前移到正文后时正文与思考块 entryKey 不偏移`() {
        val search = ChatMessagePart.WebSearch(NativeSearchReport(NativeWebSearch.OPENAI, running = false, used = true))
        val before = listOf(
            search,
            ChatMessagePart.Thinking("推理"),
            ChatMessagePart.Text("结论"),
        )
        val after = listOf(
            ChatMessagePart.Thinking("推理"),
            ChatMessagePart.Text("结论"),
            search,
        )

        fun nonSearchEntries(parts: List<ChatMessagePart>) = parts.groupMessageParts()
            .filterNot { (it as? MessagePartBlock.ContentBlock)?.part is ChatMessagePart.WebSearch }
            .map { it::class to it.entryKey }

        assertEquals(nonSearchEntries(before), nonSearchEntries(after))
    }

    @Test
    fun `工具回显图归并进紧邻工具步时不改变思考步与工具步的稳定顺序键`() {
        val think1 = ChatMessagePart.Thinking("步1", createdAt = 1L, finishedAt = 2L)
        val tool1 = ChatMessagePart.Tool("draw", "done", toolCallId = "t1")
        val img = ChatMessagePart.Image("file:///tmp/out.png")
        val think2 = ChatMessagePart.Thinking("步2", createdAt = 3L, finishedAt = 4L)

        fun stepKeys(steps: List<ChatMessagePart>): List<String> {
            var thinkOrd = 0
            val toolOrd = HashMap<String, Int>()
            return pairToolImages(steps).map { step ->
                when (step) {
                    is ChainStep.Think -> "think:${thinkOrd++}"
                    is ChainStep.Tool -> {
                        val ord = toolOrd[step.part.name] ?: 0
                        toolOrd[step.part.name] = ord + 1
                        "tool:${step.part.name}:$ord"
                    }
                    is ChainStep.Hook -> "hook:${step.part.hookId}:${step.part.stage}"
                    is ChainStep.StandaloneImage -> "img:${step.part.url}"
                }
            }
        }

        val beforeImage = stepKeys(listOf(think1, tool1, think2))
        val afterImage = stepKeys(listOf(think1, tool1, img, think2))
        assertEquals(beforeImage, afterImage)
    }

    @Test
    fun `NativeState 在身份映射、分块、气泡可见性、复制文本与回合呈现中完全隐身`() {
        val messageId = "msg-native-1"
        val nativeState = ChatMessagePart.NativeState(
            protocol = "claude",
            originProviderId = "p1",
            originModelId = "claude-sonnet-4-6",
            payload = buildJsonObject { put("signature", "SECRET_UI_NEVER_SHOW") },
            blockOrder = listOf("native", "text"),
        )
        val baseParts = listOf(
            ChatMessagePart.Thinking("思考一", createdAt = 10L, finishedAt = 20L),
            ChatMessagePart.Tool(name = "web_search", content = "ok", toolCallId = "call-1"),
            ChatMessagePart.Text("可见正文"),
        )
        val withNativeParts = listOf(
            ChatMessagePart.Thinking("思考一", createdAt = 10L, finishedAt = 20L),
            nativeState,
            ChatMessagePart.Tool(name = "web_search", content = "ok", toolCallId = "call-1"),
            ChatMessagePart.Text("可见正文"),
            nativeState,
        )

        // 1. PartKey 与 contentDocumentKeys 保持等长且不偏移任何可见段身份
        assertEquals(withNativeParts.size, contentDocumentKeys(messageId, withNativeParts).size)
        val baseVisibleKeys = PartKeyMapper.map(baseParts)
            .filterNot { it.first is PartKey.TransientBlank }
            .map { it.first to contentDocumentKey(messageId, it.first) }
        val withNativeVisibleKeys = PartKeyMapper.map(withNativeParts)
            .filterNot { it.first is PartKey.TransientBlank }
            .map { it.first to contentDocumentKey(messageId, it.first) }
        assertEquals(baseVisibleKeys, withNativeVisibleKeys)

        // 2. groupMessageParts：插在 Thinking 与 Tool 之间的 NativeState 绝不打断 ThinkingBlock，尾插也不生成 ContentBlock
        val grouped = withNativeParts.groupMessageParts()
        assertEquals(2, grouped.size)
        assertTrue(grouped[0] is MessagePartBlock.ThinkingBlock)
        assertEquals(2, (grouped[0] as MessagePartBlock.ThinkingBlock).steps.size)
        assertTrue(grouped[1] is MessagePartBlock.ContentBlock)
        assertEquals(ChatMessagePart.Text("可见正文"), (grouped[1] as MessagePartBlock.ContentBlock).part)

        // 3. 仅含 NativeState 的消息：不可见、零分块、零复制文本、不升级 assistant_rich、回合呈现 renderRow=false
        val nativeOnlyMsg = ChatMessage(id = "a-native-only", role = ChatRole.Assistant, parts = listOf(nativeState))
        assertFalse(hasVisibleAssistantBody(nativeOnlyMsg.parts))
        assertTrue(nativeOnlyMsg.parts.groupMessageParts().isEmpty())
        assertEquals("", nativeOnlyMsg.parts.copyableText())
        assertEquals("assistant_short", messageRowContentType(nativeOnlyMsg))
        val presentations = computeTurnPresentations(listOf(nativeOnlyMsg))
        assertEquals(1, presentations.size)
        assertFalse(presentations.single().renderRow)
        assertFalse(presentations.single().hasVisibleBody)
    }
}
