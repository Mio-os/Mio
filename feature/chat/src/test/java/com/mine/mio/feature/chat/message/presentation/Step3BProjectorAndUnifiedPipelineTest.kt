package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.document.ChatDocumentCompiler
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentBlock
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceStamp
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// Step 3-B/C (T08 / T11 / T19) 统一投影器回归：
// 1) 思考 + 31 个展开工具 + 正文 + 代码 + 表格在 live 与 terminal 下通过同一套 projectRows 生成一致竖序与稳定 RowKey；
// 2) 共享缓存受字符预算约束淘汰，且不污染流式草稿；
// 3) 多消费者（主聊天 / 只读详情 / 转场旧槽）各自持有独立 PresentationCursor 互不串扰。
class Step3BProjectorAndUnifiedPipelineTest {

    @Test
    fun `T08_思考加31个展开工具加正文代码表格在live与final下共享稳定RowKey与表面边界`() = runBlocking {
        val projector = ChatPresentationProjector()
        val opts = DisplayOptions()
        val bodyText = "分析结论如下：\n\n```kotlin\nfun ok() = 42\n```\n\n| K | V |\n| --- | --- |\n| a | 1 |"
        val liveParts = buildList {
            add(ChatMessagePart.Thinking("先梳理调用链"))
            repeat(31) { idx ->
                add(ChatMessagePart.Tool(name = "tool_$idx", arguments = """{"i":$idx}""", content = "ok-$idx", running = false, toolCallId = "call-$idx"))
            }
            add(ChatMessagePart.Text("   ")) // 流式期空白 Text（结算会被 PartFlow.finalParts 过滤）
            add(ChatMessagePart.Text(bodyText))
        }
        val finalParts = liveParts.filterNot { it is ChatMessagePart.Text && it.content.isBlank() }

        val liveMsg = ChatMessage("m-31", ChatRole.Assistant, liveParts)
        val finalMsg = ChatMessage("m-31", ChatRole.Assistant, finalParts)
        val docId = DocumentId("s1", "m-31", PartKey.Body(0))
        val doc = projector.prepareDocument(docId, bodyText, opts)

        val liveRows = projector.projectRows(listOf(liveMsg), mapOf(docId to doc), "s1", streamingMessageId = "m-31")
        val finalRows = projector.projectRows(listOf(finalMsg), mapOf(docId to doc), "s1", streamingMessageId = null)

        // live 无 FOOTER，final 多出 1 行 FOOTER；其余所有内容行（Header + 1 Thinking + 31 Tool + 3 DocumentBlock）键完全恒等！
        assertEquals(1 + 1 + 31 + 3, liveRows.size)
        assertEquals(liveRows.size + 1, finalRows.size)
        assertEquals(liveRows.map { it.key }, finalRows.dropLast(1).map { it.key })

        // 验证表面归属：Header/Footer 为 NONE，正文与工具连续段仅首尾置 isFirstInSurface/isLastInSurface
        assertEquals(SurfaceRole.NONE, finalRows.first().decoration.surfaceRole)
        assertEquals(SurfaceRole.NONE, finalRows.last().decoration.surfaceRole)
        val bodySegment = finalRows.subList(1, finalRows.lastIndex)
        assertTrue(bodySegment.first().decoration.isFirstInSurface)
        assertFalse(bodySegment.first().decoration.isLastInSurface)
        assertFalse(bodySegment.last().decoration.isFirstInSurface)
        assertTrue(bodySegment.last().decoration.isLastInSurface)
        assertEquals(
            listOf(RowContentType.PARAGRAPH, RowContentType.CODE_BLOCK, RowContentType.TABLE),
            bodySegment.takeLast(3).map { it.contentType },
        )
    }

    @Test
    fun `共享稳定缓存遵守字符预算淘汰且消费者游标严格隔离`() = runBlocking {
        val projector = ChatPresentationProjector(maxEntries = 10, maxCachedChars = 200)
        val opts = DisplayOptions()
        val s1 = "a".repeat(120)
        val s2 = "b".repeat(120)
        projector.prepareDocument(DocumentId("s", "m1", PartKey.Body(0)), s1, opts)
        assertNotNull(projector.getCached(s1, opts))
        projector.prepareDocument(DocumentId("s", "m2", PartKey.Body(0)), s2, opts)
        // 总字符 240 > 200 预算 → 最旧的 s1 被驱逐，s2 保留
        assertNull(projector.getCached(s1, opts))
        assertNotNull(projector.getCached(s2, opts))

        // 多消费者游标独立
        val mainCursor = projector.cursorFor(ConsumerKey("main", 1L))
        val detailCursor = projector.cursorFor(ConsumerKey("detail", 1L))
        mainCursor.snapToBaseline(10)
        detailCursor.snapToBaseline(80)
        assertEquals(10, mainCursor.revealedChars)
        assertEquals(80, detailCursor.revealedChars)
        projector.releaseConsumer(ConsumerKey("detail", 1L))
        assertEquals(0, projector.cursorFor(ConsumerKey("detail", 1L)).revealedChars)
    }

    @Test
    fun `T11_冷历史预热prepareMessagesNow覆盖开场白多版本并立即可查`() = runBlocking {
        val projector = ChatPresentationProjector()
        val opts = DisplayOptions()
        val v1 = ChatMessage("vg", ChatRole.Assistant, listOf(ChatMessagePart.Text("# 欢迎\n\n第一版开场白")))
        val v2 = ChatMessage("vg", ChatRole.Assistant, listOf(ChatMessagePart.Text("# 你好\n\n第二版开场白")))
        projector.prepareMessagesNow("newchat", listOf(v1, v2), opts)
        val doc1 = projector.getCached("# 欢迎\n\n第一版开场白", opts)
        val doc2 = projector.getCached("# 你好\n\n第二版开场白", opts)
        assertNotNull(doc1)
        assertNotNull(doc2)
        assertTrue(doc1!!.blocks.first() is DocumentBlock.Heading)
        assertEquals(CompletionMode.TERMINAL, doc2!!.stamp.completionMode)
    }

    @Test
    fun `R05_R09_同文缓存保留请求身份与版本且布局桥跨消费者失效旧摆放`() = runBlocking {
        val projector = ChatPresentationProjector()
        val opts = DisplayOptions()
        val idA = DocumentId("session-a", "msg-a", PartKey.Body(0))
        val idB = DocumentId("session-b", "msg-b", PartKey.Body(0))
        projector.prepareDocument(idA, "Same answer.", opts)
        val docB = projector.prepareDocument(idB, "Same answer.", opts)
        assertEquals(idB, docB.id, "缓存命中必须保留请求方 DocumentId")

        val reqStamp = SourceStamp(99L, 100L, CompletionMode.TERMINAL)
        val synced = projector.compileTerminalSync(ChatDocumentCompiler(), idA, reqStamp, opts, "Same answer.")
        assertEquals(reqStamp, synced.stamp, "缓存命中必须携带请求方 SourceStamp")

        val bridge = ChatLayoutBridge(ConsumerKey("main", 1L))
        val row = RowKey("m1", PartKey.Body(0), "slot-0")
        bridge.beginRecovery("m1", 1L, 10L, 300, null, false, mapOf(row to 10L))
        bridge.onPresentationPublished(10L)
        bridge.beginLayoutPass(800)
        bridge.reportRowPlaced(PlacedRowFact(row, 10L, 0, 220, 220))
        assertNotNull(bridge.evaluateLayoutPass(800))

        bridge.updateConsumerEpoch(ConsumerKey("main", 2L))
        bridge.beginRecovery("m1", 1L, 10L, 300, null, false, mapOf(row to 10L))
        bridge.beginLayoutPass(800)
        assertNull(bridge.evaluateLayoutPass(800), "切换消费者后不得拿旧摆放事实确认新恢复")
    }
}
