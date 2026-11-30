package com.mine.mio.core.domain.context

import com.mine.mio.core.domain.task.CompressConfig
import com.mine.mio.core.domain.task.CompressionBudget
import com.mine.mio.core.domain.task.CompressionPlanner
import com.mine.mio.core.domain.task.Decision
import com.mine.mio.core.domain.task.Trigger
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ContextViewProjectorTest {

    private fun msg(id: String, text: String, role: ChatRole = ChatRole.Assistant) =
        ChatMessage(id = id, role = role, parts = listOf(ChatMessagePart.Text(text)))

    @Test
    fun `project hides messages, collapses spans, and keeps pinned messages protected`() {
        val window = listOf(
            msg("m1", "constraint", ChatRole.User),
            msg("m2", "bad attempt 1"),
            msg("m3", "bad attempt 2"),
            msg("m4", "good answer"),
            msg("m5", "noise"),
        )
        val view = ContextViewState(
            hiddenIds = setOf("m1", "m5"),
            collapsedSpans = listOf(ContextCollapseSpan("sp1", "m2", "m3", "已定位根因")),
            pinnedIds = setOf("m1"),
            revision = 3L,
        )

        val projected = ContextViewProjector.project(window, view)
        // m1 钉选优先生效（不被 hide）；m2..m3 折为 1 条摘要；m4 保留；m5 被隐藏
        assertEquals(3, projected.size)
        assertEquals("m1", projected[0].id)
        assertTrue(projected[1].id.startsWith("ctx-collapse:sp1"))
        assertTrue(ContextViewProjector.plainTextOf(projected[1]).contains("已定位根因"))
        assertEquals("m4", projected[2].id)
    }

    @Test
    fun `extractCodeBlocks and extractLineRange accurately parse fenced code blocks`() {
        val md = """
            先看第一段：
            ```kotlin
            fun a() = 1
            fun b() = 2
            ```
            再看第二段：
            ```python
            print("hi")
            ```
        """.trimIndent()
        val blocks = ContextViewProjector.extractCodeBlocks(md)
        assertEquals(2, blocks.size)
        assertEquals("kotlin", blocks[0].language)
        assertEquals("fun a() = 1\nfun b() = 2", blocks[0].content)
        assertEquals("python", blocks[1].language)
        assertEquals("print(\"hi\")", blocks[1].content)
        assertEquals("fun b() = 2", ContextViewProjector.extractLineRange(blocks[0].content, 2, 2))
    }

    @Test
    fun `CompressionPlanner stops fold boundary before pinned message`() {
        val chain = (0 until 10).map { i ->
            val text = "啊".repeat(100 - CompressionBudget.PER_MESSAGE_OVERHEAD_TOKENS)
            msg("m$i", text, if (i % 2 == 0) ChatRole.User else ChatRole.Assistant)
        }
        val cfg = CompressConfig(modelId = "m1", windowTokens = 200, triggerPercent = 10, keepPercent = 30, ratio = 100)
        val dec = CompressionPlanner.decide(chain, cfg, Trigger.Manual, budgetTokens = 1_000, pinnedMessageIds = setOf("m4"))
        assertTrue(dec is Decision.Compress)
        val plan = (dec as Decision.Compress).plan
        assertTrue(plan.foldedMessages.none { it.id == "m4" }, "钉选消息 m4 不得被吞入折叠区")
        assertEquals("m3", plan.foldedToId)
    }
}
