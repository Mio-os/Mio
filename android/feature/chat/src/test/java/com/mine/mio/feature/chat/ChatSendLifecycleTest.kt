package com.mine.mio.feature.chat

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.greeting.GreetingSeeder
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.domain.session.*
import com.mine.mio.core.model.*
import com.mine.mio.feature.chat.pipeline.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.viewstate.SavedScrollRegistry
import com.mine.mio.feature.chat.pipeline.FinalMarkdownCache
import com.mine.mio.core.contentui.cache.FinalMarkdownDiskStore
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentHost
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatSendLifecycleTest {
    private class Fixture(scope: CoroutineScope) {
        val photo = ChatMessagePart.Image("file:///a.png")
        val draft = ChatUiState(sessionId = "A", draft = "draft A", attachments = listOf(photo))
        val state = MutableStateFlow(draft)
        val timelineStore = ChatTimelineStore(state) { it() }
        val accepted = CompletableDeferred<SendChatResult>()
        val regenerate = CompletableDeferred<String?>()
        var regenCalls = 0
        val errors = MutableSharedFlow<String>(replay = 1)
        private val commands = object : AgentCommands by unused<AgentCommands>() {
            override fun busy(sessionId: String) = false
            override suspend fun regenerate(sessionId: String, messageId: String, replyId: String): String? {
                regenCalls++
                return regenerate.await()
            }
        }
        private val send = object : SessionSendCommands by unused<SessionSendCommands>() {
            override suspend fun send(input: SendChat) = accepted.await()
        }
        private val store = object : SelectionStore by unused<SelectionStore>() {
            override fun startupSnapshot() = StartupSnapshot(assistantId = "assistant", sessionId = "A")
        }
        private val sessionsRepo = unused<SessionRepository>()
        val selection = ChatSelection(store, sessionsRepo)
        private val assistant = unused<AssistantRepository>()
        private val settings = unused<SettingsRepository>()
        private val messages = unused<MessageRepository>()
        private val context = RuntimeEnvironment.getApplication()
        private val skins = DisplaySkinSnapshotStore(context.cacheDir.resolve("skins"), scope)
        private val finalMarkdown = FinalMarkdownCache(FinalMarkdownDiskStore(context.cacheDir.resolve("markdown")))
        private val greetings = ChatGreetingSeeder(timelineStore, selection, GreetingSeeder(settings, messages), assistant,
            unused<ModelRepository>(), settings, finalMarkdown, skins)
        val sessions = ChatSessionManager(timelineStore, selection, assistant, sessionsRepo, messages, greetings,
            SavedScrollRegistry({ null }, { _, _ -> }, scope), skins,
            finalMarkdown, scope, send)
        private val steer = ChatSteerController(state, commands, scope, sessions.sessionDrafts) { error(it) }
        val sender = ChatSendCoordinator(scope, timelineStore.uiState, selection, sessions, greetings, timelineStore, send, errors,
            steer, timelineStore::isGenerating, { false })
        val regenerator = ChatRegenerator(scope, timelineStore.uiState, selection, greetings, timelineStore,
            { timelineStore.isGenerating(it) || commands.busy(it) }, commands::regenerate, { errors.tryEmit(it) })
    }

    @Test fun rejectedSendAfterSwitchRestoresOnlyItsSavedText() = runTest {
        for (saved in listOf("", "edited in A", null)) {
            val f = Fixture(backgroundScope)
            f.sender.send()
            testScheduler.runCurrent()
            assertTrue(f.timelineStore.isGenerating("A"))
            if (saved != null) f.sessions.sessionDrafts["A"] = saved
            val other = ChatUiState(sessionId = "B", attachments = listOf(ChatMessagePart.Image("file:///b.png")))
            f.state.value = other
            f.accepted.complete(SendChatResult.Rejected("offline"))
            testScheduler.runCurrent()

            assertEquals(other, f.state.value)
            assertEquals(if (saved == "") f.draft.draft else saved, f.sessions.sessionDrafts["A"])
            assertEquals(listOf("offline"), f.errors.replayCache)
            assertFalse(f.timelineStore.isGenerating("A"))
        }
    }

    @Test fun rejectedSendInCurrentSessionPreservesNewDraftAndBothAttachments() = runTest {
        val f = Fixture(backgroundScope)
        f.sender.send()
        // 单源 Store：发送瞬间只追用户行 + awaitingFirstToken=true，不再塞空壳假助手气泡
        assertEquals(1, f.state.value.messages.size)
        assertEquals(f.state.value.messages.first().id, f.state.value.sentMessageId)
        assertEquals(ChatRole.User, f.state.value.messages.first().role)
        assertTrue(f.state.value.generating)
        assertTrue(f.state.value.awaitingFirstToken)
        val newPhoto = ChatMessagePart.Image("file:///later.png")
        f.state.value = f.state.value.copy(draft = "next", attachments = listOf(newPhoto))
        f.accepted.complete(SendChatResult.Rejected("offline"))
        testScheduler.runCurrent()
        assertEquals(f.draft.copy(draft = "next", attachments = listOf(f.photo, newPhoto)), f.state.value)
    }

    @Test fun repeatedRegenerationWhileCommandAwaitsAcceptanceUsesOneRegistration() = runTest {
        val f = Fixture(backgroundScope)
        f.timelineStore.applyWindow(
            "A",
            SessionCache(
                listOf(
                    ChatMessage("u", ChatRole.User, listOf(ChatMessagePart.Text("hi"))),
                    ChatMessage("m", ChatRole.Assistant, emptyList()),
                ),
                emptyMap(),
            ),
        )
        repeat(2) { f.regenerator.regenerate("m") }
        testScheduler.runCurrent()
        assertEquals(1, f.regenCalls)
        assertTrue(f.timelineStore.isGenerating("A"))
        f.regenerate.complete(null)
        testScheduler.runCurrent()
        assertFalse(f.timelineStore.isGenerating("A"))
    }

    @Test fun failedRegenerationReleasesRegistrationAndReportsTheFailure() = runTest {
        val f = Fixture(backgroundScope)
        f.timelineStore.applyWindow(
            "A",
            SessionCache(
                listOf(
                    ChatMessage("u", ChatRole.User, listOf(ChatMessagePart.Text("hi"))),
                    ChatMessage("m", ChatRole.Assistant, emptyList()),
                ),
                emptyMap(),
            ),
        )
        f.regenerator.regenerate("m")
        f.regenerate.completeExceptionally(IllegalStateException("unavailable"))
        testScheduler.runCurrent()
        assertFalse(f.timelineStore.isGenerating("A"))
        assertEquals(listOf("unavailable"), f.errors.replayCache)
    }

    @Test fun cancelledRegenerationReleasesItsRegistrationSilently() = runTest {
        val f = Fixture(backgroundScope)
        f.timelineStore.applyWindow(
            "A",
            SessionCache(
                listOf(
                    ChatMessage("u", ChatRole.User, listOf(ChatMessagePart.Text("hi"))),
                    ChatMessage("m", ChatRole.Assistant, emptyList()),
                ),
                emptyMap(),
            ),
        )
        f.regenerator.regenerate("m")
        f.regenerate.cancel()
        testScheduler.runCurrent()
        assertFalse(f.timelineStore.isGenerating("A"))
        assertTrue(f.errors.replayCache.isEmpty())
    }

    @Test fun pureGreetingRegenerationIsRejectedWithoutCallingRuntime() = runTest {
        val f = Fixture(backgroundScope)
        f.timelineStore.applyWindow("A", SessionCache(listOf(ChatMessage("greet", ChatRole.Assistant, emptyList())), emptyMap()))
        f.regenerator.regenerate("greet")
        testScheduler.runCurrent()
        assertEquals(0, f.regenCalls)
        assertFalse(f.timelineStore.isGenerating("A"))
    }

    @Test fun staleSendAndRegenerateResponsesAfterNodeSwitchAreDiscarded() = runTest {
        val f = Fixture(backgroundScope)
        f.state.value = ChatUiState(sessionId = null, draft = "hello old node")
        f.sender.send()
        testScheduler.runCurrent()

        // 在发送回包到达前切换到新节点
        f.selection.reloadFrom(StartupSnapshot(assistantId = "assistant", sessionId = ""), nodeId = "remote-2")
        f.sessions.resetForBackendSwitch("remote-2")
        f.state.value = ChatUiState(sessionId = null, draft = "fresh new node")

        f.accepted.complete(SendChatResult.Accepted(sessionId = "old-node-sid", runId = "run-old", queued = false))
        testScheduler.runCurrent()
        assertNull("stale old-node session must not be selected on new node", f.selection.selectedSessionId.value)
        assertEquals("fresh new node", f.state.value.draft)
        assertTrue(f.errors.replayCache.isEmpty())

        // 同样验证重生成在途切节点后，旧节点异常不会污染新节点错误横幅
        f.timelineStore.applyWindow(
            "S2",
            SessionCache(
                listOf(
                    ChatMessage("u", ChatRole.User, listOf(ChatMessagePart.Text("hi"))),
                    ChatMessage("m", ChatRole.Assistant, emptyList()),
                ),
                emptyMap(),
            ),
        )
        f.state.value = f.state.value.copy(sessionId = "S2")
        f.regenerator.regenerate("m")
        testScheduler.runCurrent()
        f.selection.reloadFrom(StartupSnapshot(assistantId = "assistant", sessionId = ""), nodeId = "remote-3")
        f.sessions.resetForBackendSwitch("remote-3")
        f.regenerate.completeExceptionally(IllegalStateException("old node failed"))
        testScheduler.runCurrent()
        assertTrue("stale old-node regenerate error must not pollute new node", f.errors.replayCache.isEmpty())
    }

    private companion object {
        inline fun <reified T> unused(): T =
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
                error("Unexpected " + T::class.simpleName + "." + method.name)
            } as T
    }
}
