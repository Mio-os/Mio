package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.pipeline.ChainStep
import com.mine.mio.feature.chat.pipeline.MessagePartBlock
import com.mine.mio.feature.chat.pipeline.groupMessageParts
import com.mine.mio.feature.chat.pipeline.pairToolImages
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProcessFoldHookTest {

    @Test
    fun `hook parts group with thinking and tool inside one process block and preserve chronological order`() {
        val parts = listOf(
            ChatMessagePart.Hook("plugin.review", "turn/before", "并行分析", "注入 1 段上下文", "completed", 45L, running = false),
            ChatMessagePart.Thinking("先梳理要点", createdAt = 1000L, finishedAt = 3000L),
            ChatMessagePart.Tool("read_file", "ok", arguments = "{}", running = false, toolCallId = "c1"),
            ChatMessagePart.Text("最终回复"),
            ChatMessagePart.Hook("plugin.audit", "turn/after", "审校回复", "追加 1 项内容", "completed", 20L, running = false),
        )

        val blocks = parts.groupMessageParts()
        assertEquals(3, blocks.size)
        val first = blocks[0] as MessagePartBlock.ThinkingBlock
        assertEquals(3, first.steps.size)
        assertTrue(first.steps[0] is ChatMessagePart.Hook)
        assertTrue(blocks[1] is MessagePartBlock.ContentBlock)
        val trailing = blocks[2] as MessagePartBlock.ThinkingBlock
        assertEquals(1, trailing.steps.size)
        assertTrue(trailing.steps.single() is ChatMessagePart.Hook)

        val chain = pairToolImages(first.steps)
        assertEquals(3, chain.size)
        assertTrue(chain[0] is ChainStep.Hook)
        assertTrue(chain[1] is ChainStep.Think)
        assertTrue(chain[2] is ChainStep.Tool)
        assertTrue(chain.all { it.hasTimelineNode() })
    }

    @Test
    fun `segmentActivityOf prioritizes running hook and counts completed hooks`() {
        val running = segmentActivityOf(
            listOf(
                ChatMessagePart.Hook("plugin.review", "turn/before", "并行分析 1/2", status = "running", running = true),
            ),
        )
        assertEquals(SegmentActivity.Hooking("并行分析 1/2"), running)

        val doneOnlyHooks = segmentActivityOf(
            listOf(
                ChatMessagePart.Hook("plugin.review", "turn/before", "并行分析", "注入上下文", "completed", 60L, running = false),
            ),
        )
        assertEquals(SegmentActivity.Done(0f, tools = 0, hooks = 1), doneOnlyHooks)

        val doneMixed = segmentActivityOf(
            listOf(
                ChatMessagePart.Hook("plugin.review", "turn/before", "并行分析", "注入上下文", "completed", 60L, running = false),
                ChatMessagePart.Thinking("思考", createdAt = 1000L, finishedAt = 2500L),
                ChatMessagePart.Tool("web_search", "结果", running = false),
            ),
        )
        assertEquals(SegmentActivity.Done(1.5f, tools = 1, hooks = 1), doneMixed)
    }
}
