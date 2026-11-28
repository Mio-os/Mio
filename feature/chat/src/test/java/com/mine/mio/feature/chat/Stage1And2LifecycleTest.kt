package com.mine.mio.feature.chat

import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentTerminalEvent
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.Goal
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.feature.chat.message.HistoryBodyRows
import com.mine.mio.feature.chat.message.parts.MessagePhase
import com.mine.mio.feature.chat.message.parts.resolveMessagePhase
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.parts.richtext.PreparedMarkdown
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Stage1And2LifecycleTest {

    @Test
    fun `MessagePhase 四态解析与 HandingOff 硬退出保证`() {
        val pendingUser = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("hi")), createdAt = 0L)
        val settledUser = pendingUser.copy(createdAt = 1000L)
        val emptyAssistant = ChatMessage("a1", ChatRole.Assistant, emptyList(), createdAt = 1000L)
        val streamingAssistant = emptyAssistant.copy(parts = listOf(ChatMessagePart.Text("hello")))

        assertEquals(MessagePhase.Pending, resolveMessagePhase(pendingUser, isLast = true, generating = false, finishing = false))
        assertEquals(MessagePhase.Settled, resolveMessagePhase(settledUser, isLast = true, generating = false, finishing = false))
        assertEquals(MessagePhase.Pending, resolveMessagePhase(emptyAssistant, isLast = true, generating = true, finishing = false))
        assertEquals(MessagePhase.Streaming, resolveMessagePhase(streamingAssistant, isLast = true, generating = true, finishing = false))
        assertEquals(MessagePhase.HandingOff, resolveMessagePhase(streamingAssistant, isLast = true, generating = false, finishing = true))
        assertTrue(MessagePhase.Streaming.isActive)
        assertTrue(MessagePhase.HandingOff.isActive)

        // 硬退出：finishing=false 且 generating=false 时，必落入 Settled，绝不卡死隐藏快捷栏
        assertEquals(MessagePhase.Settled, resolveMessagePhase(streamingAssistant, isLast = true, generating = false, finishing = false))
        assertFalse(MessagePhase.Settled.isActive)
    }

    @Test
    fun `ChatTimelineWriter 收尾前 flush 保留尾帧、多段换棒清旧段、墓碑防复活、clearSession 解锁会话`() {
        val live = MutableStateFlow<Map<String, LiveGeneration>>(emptyMap())
        val scheduled = mutableListOf<() -> Unit>()
        val writer = ChatTimelineWriter(live) { scheduled += it }

        writer.register(LiveGeneration(replyId = "seg1", sessionId = "s1", createdAt = 1234L))
        writer.updateParts("seg1", listOf(ChatMessagePart.Text("尾巴最后三个字")))
        assertTrue(writer.live("seg1")!!.parts.isEmpty(), "窗口尚未到期不应先落屏")

        // A12: 收尾前强制刷出未落屏尾帧
        writer.flush("seg1")
        assertEquals(
            "尾巴最后三个字",
            (writer.live("seg1")!!.parts.single() as ChatMessagePart.Text).content,
        )
        assertTrue(writer.live("seg1")!!.createdAt == 1234L)

        // C3: 同会话开启新段 seg2 自动摘除旧段 seg1 并写入墓碑
        writer.register(LiveGeneration(replyId = "seg2", sessionId = "s1"))
        assertNull(writer.live("seg1"))
        assertTrue(writer.isFinished("seg1"))
        assertTrue(writer.isGenerating("s1"))

        // C2: 重连对账发现服务端已空闲，clearSession 清空该会话全部残留并解锁
        writer.clearSession("s1")
        assertFalse(writer.isGenerating("s1"))
        assertTrue(writer.isFinished("seg2"))
    }

    @Test
    fun `KernelEventProjection 迟到 Parts 不复活已终结气泡且异常不杀事件流`() = runTest(UnconfinedTestDispatcher()) {
        val live = MutableStateFlow<Map<String, LiveGeneration>>(emptyMap())
        val writer = ChatTimelineWriter(live) { /* 故意滞留窗口 */ }
        val events = MutableSharedFlow<AgentDisplayEvent>(extraBufferCapacity = 16)
        val errors = MutableSharedFlow<String>(extraBufferCapacity = 8)
        val presentation = object : AgentPresentation {
            override val events: Flow<AgentDisplayEvent> = events
            override val terminalEvents: Flow<AgentTerminalEvent> = emptyFlow()
            override fun running(sessionId: String): Flow<Boolean> = emptyFlow()
            override fun live(sessionId: String): Flow<AgentLiveView?> = emptyFlow()
            override fun observeGoal(sessionId: String): StateFlow<Goal?> = MutableStateFlow(null)
        }
        val endedCalls = mutableListOf<Pair<String, String?>>()
        var failOnce = true

        KernelEventProjection(presentation, writer, errors, backgroundScope) { sid, rid ->
            endedCalls += sid to rid
            if (failOnce) {
                failOnce = false
                error("模拟网络抖动")
            }
            rid?.let(writer::remove)
        }

        // 1. 正常开始 + 写入滞留帧 + Ended 回调抛异常（验证 flush 生效且异常被隔离不杀死 collector）
        events.tryEmit(AgentDisplayEvent.Started("s1", "r1"))
        events.tryEmit(AgentDisplayEvent.Parts("s1", "r1", listOf(ChatMessagePart.Text("尾字"))))
        events.tryEmit(AgentDisplayEvent.Ended("s1", "r1"))
        assertEquals("尾字", (writer.live("r1")!!.parts.single() as ChatMessagePart.Text).content)
        assertEquals(listOf("s1" to "r1"), endedCalls)

        // 2. 主动 remove 后，迟到 Parts 绝不复活 r1 幽灵（C10）
        writer.remove("r1")
        events.tryEmit(AgentDisplayEvent.Parts("s1", "r1", listOf(ChatMessagePart.Text("幽灵"))))
        assertNull(writer.live("r1"))

        // 3. collector 在经历上一次异常后仍然存活，能正常处理下一轮 r2（C11）
        events.tryEmit(AgentDisplayEvent.Started("s1", "r2"))
        events.tryEmit(AgentDisplayEvent.Ended("s1", "r2"))
        assertEquals(listOf("s1" to "r1", "s1" to "r2"), endedCalls)
        assertNull(writer.live("r2"))
    }

    @Test
    fun `HistoryBodyRows 在 splitHistory 由关转开时不劈分刚流式结束的首条长回复`() {
        val longText = "a".repeat(3000)
        val message = ChatMessage("r1", ChatRole.Assistant, listOf(ChatMessagePart.Text(longText)), createdAt = 1000L)
        val artifact = MarkdownArtifact(
            emptyList(),
            listOf(DocumentBlock.Paragraph("p0", listOf(InlineNode.Text(longText)))),
            sourceLength = longText.length,
        )
        val prepared = PreparedMarkdown(
            message,
            message.parts,
            mapOf(0 to artifact),
            depth = 0,
            inputs = MarkdownDisplayInputs(latex = false, skin = null, macro = null),
        )
        val rows = HistoryBodyRows()

        // 流式期：prepared 为空、splitHistory = false，记下 wasLive
        val livePlans = rows.update(
            messages = listOf(message),
            savedAnchor = null,
            restoredPart = null,
            liveId = "r1",
            latex = false,
            enabled = false,
            prepared = emptyMap(),
            coldTail = false,
        )
        assertTrue(livePlans.isEmpty())

        // T1 交接：generating=false，prepared 变非空、splitHistory 翻为 true，原实例不重建且保住 wasLive
        val settledPlans = rows.update(
            messages = listOf(message),
            savedAnchor = null,
            restoredPart = null,
            liveId = null,
            latex = false,
            enabled = true,
            prepared = mapOf("r1" to prepared),
            coldTail = false,
        )
        assertTrue(settledPlans.isEmpty(), "已流式展示过的首条长回复交接时不得被拆行")
    }
}
