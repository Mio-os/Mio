package com.mine.mio.core.runtime

import com.mine.mio.core.domain.lifecycle.TurnActivity
import com.mine.mio.core.domain.lifecycle.TurnAfterContext
import com.mine.mio.core.domain.lifecycle.TurnAfterResult
import com.mine.mio.core.domain.lifecycle.TurnBeforeContext
import com.mine.mio.core.domain.lifecycle.TurnBeforeResult
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.kernel.KernelEvent
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.parts
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Fixture
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PluggableTurnAndFlowTest {

    @Test
    fun `custom turn hook can hot-plug, emit kernel activity, append illustration, and hot-unplug`() = runTest {
        val f = Fixture(backgroundScope, answers("once upon a time", "plain second reply"))
        val events = mutableListOf<KernelEvent>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            f.runtime.kernel.events.collect { events += it }
        }
        val reg = f.registry.registerTurnHook(object : TurnLifecycleHook {
            override val id = "plugin.illustrator"
            override suspend fun beforeTurn(context: TurnBeforeContext): TurnBeforeResult {
                context.turn.reportActivity(TurnActivity(id, "BEFORE", "检索设定"))
                return TurnBeforeResult.Continue(materials = listOf(ChatMessagePart.Text("[设定资料]")))
            }
            override suspend fun afterTurn(context: TurnAfterContext): TurnAfterResult {
                context.turn.reportActivity(TurnActivity(id, "AFTER", "正在生成配图"))
                return TurnAfterResult.Append(listOf(ChatMessagePart.Image("file:///story-art.png")))
            }
        })

        val first = f.send.send(SendChat("s", NewChat("a", "m"), parts("write story"), "req1", null)) as SendChatResult.Accepted
        val firstRun = requireNotNull(f.queries.awaitRun(first.runId))
        assertEquals(AgentRunView.State.COMPLETED, firstRun.state)
        assertTrue(f.stream.requests.first().messages.flatMap { it.texts }.any { "[设定资料]" in it })
        val persisted = f.messages.rows.single { it.id == firstRun.resultMessageId }.parts
        assertEquals(
            listOf(ChatMessagePart.Text("once upon a time"), ChatMessagePart.Image("file:///story-art.png")),
            persisted.filterNot { it is ChatMessagePart.Hook },
        )
        val hooks = persisted.filterIsInstance<ChatMessagePart.Hook>()
        assertEquals(listOf("检索设定", "正在生成配图"), hooks.map { it.title })
        assertEquals(listOf("turn/before", "turn/after"), hooks.map { it.stage })
        assertTrue(hooks.all { !it.running && it.status == "completed" })
        assertTrue(hooks[0].detail.contains("设定资料"))
        assertTrue(hooks[1].detail.contains("追加 1 项内容"))
        val labels = events.filterIsInstance<KernelEvent.ActivityStarted>().map { it.label }
        assertEquals(listOf("检索设定", "正在生成配图"), labels)
        assertEquals(2, events.filterIsInstance<KernelEvent.ActivityEnded>().size)

        // 热拔除后下一轮零干预
        reg.unregister()
        val second = f.send.send(SendChat("s", NewChat("a", "m"), parts("next"), "req2", null)) as SendChatResult.Accepted
        val secondRun = requireNotNull(f.queries.awaitRun(second.runId))
        assertEquals(listOf(ChatMessagePart.Text("plain second reply")), f.messages.rows.single { it.id == secondRun.resultMessageId }.parts)
        collector.cancel()
    }
}
