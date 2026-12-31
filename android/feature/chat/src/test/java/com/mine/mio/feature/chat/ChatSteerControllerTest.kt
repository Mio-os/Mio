package com.mine.mio.feature.chat

import com.mine.mio.core.domain.session.AgentCommands
import com.mine.mio.core.model.ChatMessagePart
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatSteerControllerTest {
    @Test
    fun `接纳前保留正文及附件 重复点击只投递一次`() = runTest {
        val f = Fixture(backgroundScope)
        f.controller.queueNextTurn()
        f.controller.queueNextTurn()

        val send = f.sends.single()
        assertEquals("s", send.sessionId)
        assertEquals(listOf(f.image, ChatMessagePart.Text("你好")), send.parts)
        assertEquals(f.original, f.state.value)
        assertTrue(f.controller.hasWaiting("s"))
        send.ack.complete(true)
        testScheduler.runCurrent()
        assertEquals(f.original.copy(draft = "", attachments = emptyList()), f.state.value)
        assertFalse(f.controller.hasWaiting("s"))
    }

    @Test
    fun `改写后又输回相同内容 可发送第二次 首次接纳不清新草稿`() = runTest {
        val f = Fixture(backgroundScope)
        f.controller.queueNextTurn()
        f.controller.changeDraft { it.copy(draft = "改写中") }
        f.controller.changeDraft { it.copy(draft = f.original.draft) }
        f.controller.queueNextTurn()

        assertEquals(2, f.sends.size)
        assertEquals(f.sends[0].parts, f.sends[1].parts)
        f.sends[0].ack.complete(true)
        testScheduler.runCurrent()
        assertEquals(f.original, f.state.value)
        assertTrue(f.controller.hasWaiting("s"))
        f.sends[1].ack.complete(true)
        testScheduler.runCurrent()
        assertEquals("", f.state.value.draft)
        assertTrue(f.state.value.attachments.isEmpty())
    }

    @Test
    fun `改写正文使附件跨接纳留在草稿 移除时只保护已发送文件`() = runTest {
        val f = Fixture(backgroundScope)
        val newer = ChatMessagePart.Image("file:///new.png")
        f.controller.queueNextTurn()
        f.controller.changeDraft { it.copy(draft = "下一条", attachments = it.attachments + newer) }
        f.sends.single().ack.complete(true)
        testScheduler.runCurrent()

        assertFalse(f.controller.hasWaiting("s"))
        assertEquals(listOf(f.image, newer), f.state.value.attachments)
        assertTrue(f.controller.referencesAttachment("/test.png"))
        assertFalse(f.controller.referencesAttachment("/new.png"))
        f.controller.changeDraft { it.copy(attachments = listOf(newer)) }
        assertFalse(f.controller.referencesAttachment("/test.png"))
        assertEquals("下一条", f.state.value.draft)
    }

    @Test
    fun `切换会话后只清已接纳且仍匹配的原会话缓存`() = runTest {
        for (cached in listOf(" 你好 ", "另存的草稿")) {
            val f = Fixture(backgroundScope)
            f.controller.queueNextTurn()
            f.saved["s"] = cached
            val other = ChatUiState(sessionId = "other", draft = "别的会话")
            f.state.value = other

            f.sends.single().ack.complete(true)
            testScheduler.runCurrent()
            assertEquals(other, f.state.value)
            assertEquals(cached.takeUnless { it == f.original.draft }, f.saved["s"])
        }
    }

    @Test
    fun `接纳被拒保留草稿 已就绪后再次发送同步清空`() = runTest {
        val f = Fixture(backgroundScope)
        f.controller.queueNextTurn()
        f.sends.single().ack.complete(false)
        testScheduler.runCurrent()
        assertEquals(f.original, f.state.value)
        assertFalse(f.controller.hasWaiting("s"))

        f.ready = true
        f.controller.queueNextTurn()
        assertEquals(2, f.sends.size)
        assertEquals(f.original.copy(draft = "", attachments = emptyList()), f.state.value)
        assertFalse(f.controller.hasWaiting("s"))
    }

    private data class Send(val sessionId: String, val parts: List<ChatMessagePart>, val ack: CompletableDeferred<Boolean>)

    private class Fixture(scope: CoroutineScope) {
        val image = ChatMessagePart.Image("file:///test.png")
        val original = ChatUiState(sessionId = "s", draft = " 你好 ", attachments = listOf(image))
        val state = MutableStateFlow(original)
        val saved = com.mine.mio.feature.chat.viewstate.SessionDraftStore()
        val sends = mutableListOf<Send>()
        var ready = false
        private val unused = Proxy.newProxyInstance(AgentCommands::class.java.classLoader, arrayOf(AgentCommands::class.java)) {
            _, method, _ -> error("Unexpected command: ${method.name}")
        } as AgentCommands
        private val commands = object : AgentCommands by unused {
            override suspend fun enqueue(sessionId: String, parts: List<ChatMessagePart>): Boolean {
                val ack = CompletableDeferred<Boolean>()
                sends += Send(sessionId, parts, ack)
                if (ready) ack.complete(true)
                return ack.await()
            }
        }
        val controller = ChatSteerController(state, commands, scope, saved, ::error)
    }
}
