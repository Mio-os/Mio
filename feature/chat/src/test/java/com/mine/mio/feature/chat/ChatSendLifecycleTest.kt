package com.mine.mio.feature.chat

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.greeting.GreetingSeeder
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.domain.session.*
import com.mine.mio.core.model.*
import com.mine.mio.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.message.SavedScrollRegistry
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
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
        val live = MutableStateFlow<Map<String, LiveGeneration>>(emptyMap())
        val writer = ChatTimelineWriter(live) { it() }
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
        private val rich = RichContentPreheat(settings, RichContentHost(context))
        private val greetings = ChatGreetingSeeder(state, selection, GreetingSeeder(settings, messages), assistant,
            unused<ModelRepository>(), settings, ChatPresentationProjector(), rich, skins)
        val sessions = ChatSessionManager(state, selection, assistant, sessionsRepo, messages, greetings,
            SavedScrollRegistry({ null }, { _, _ -> }, scope), skins,
            FinalMarkdownCache(), rich, scope, send)
        private val steer = ChatSteerController(state, commands, scope, sessions.sessionDrafts) { error(it) }
        val sender = ChatSendCoordinator(scope, state, selection, sessions, greetings, writer, send, errors,
            steer, writer::isGenerating, { false })
        val regenerator = ChatRegenerator(scope, state, selection, greetings, writer,
            { writer.isGenerating(it) || commands.busy(it) }, commands::regenerate, { errors.tryEmit(it) })
    }

    @Test fun rejectedSendAfterSwitchRestoresOnlyItsSavedText() = runTest {
        for (saved in listOf("", "edited in A", null)) {
            val f = Fixture(backgroundScope)
            f.sender.send()
            testScheduler.runCurrent()
            assertTrue(f.writer.isGenerating("A"))
            if (saved != null) f.sessions.sessionDrafts["A"] = saved
            val other = ChatUiState(sessionId = "B", attachments = listOf(ChatMessagePart.Image("file:///b.png")))
            f.state.value = other
            f.accepted.complete(SendChatResult.Rejected("offline"))
            testScheduler.runCurrent()

            assertEquals(other, f.state.value)
            assertEquals(if (saved == "") f.draft.draft else saved, f.sessions.sessionDrafts["A"])
            assertEquals(listOf("offline"), f.errors.replayCache)
            assertFalse(f.writer.isGenerating("A"))
        }
    }

    @Test fun rejectedSendInCurrentSessionPreservesNewDraftAndBothAttachments() = runTest {
        val f = Fixture(backgroundScope)
        f.sender.send()
        val projected = f.state.value.messages.withLive(f.writer.liveFor("A"))
        assertEquals(projected.first().id, f.state.value.sentMessageId)
        assertEquals(ChatRole.Assistant, projected.last().role)
        val newPhoto = ChatMessagePart.Image("file:///later.png")
        f.state.value = f.state.value.copy(draft = "next", attachments = listOf(newPhoto))
        f.accepted.complete(SendChatResult.Rejected("offline"))
        testScheduler.runCurrent()
        assertEquals(f.draft.copy(draft = "next", attachments = listOf(f.photo, newPhoto)), f.state.value)
    }

    @Test fun repeatedRegenerationWhileCommandAwaitsAcceptanceUsesOneRegistration() = runTest {
        val f = Fixture(backgroundScope)
        f.state.value = f.draft.copy(messages = listOf(ChatMessage("m", ChatRole.Assistant, emptyList())))
        repeat(2) { f.regenerator.regenerate("m") }
        testScheduler.runCurrent()
        assertEquals(1, f.regenCalls)
        assertEquals(1, f.live.value.size)
        f.regenerate.complete(null)
        testScheduler.runCurrent()
        assertFalse(f.writer.isGenerating("A"))
    }

    @Test fun failedRegenerationReleasesRegistrationAndReportsTheFailure() = runTest {
        val f = Fixture(backgroundScope)
        f.state.value = f.draft.copy(messages = listOf(ChatMessage("m", ChatRole.Assistant, emptyList())))
        f.regenerator.regenerate("m")
        f.regenerate.completeExceptionally(IllegalStateException("unavailable"))
        testScheduler.runCurrent()
        assertFalse(f.writer.isGenerating("A"))
        assertEquals(listOf("unavailable"), f.errors.replayCache)
    }

    @Test fun cancelledRegenerationReleasesItsRegistrationSilently() = runTest {
        val f = Fixture(backgroundScope)
        f.state.value = f.draft.copy(messages = listOf(ChatMessage("m", ChatRole.Assistant, emptyList())))
        f.regenerator.regenerate("m")
        f.regenerate.cancel()
        testScheduler.runCurrent()
        assertFalse(f.writer.isGenerating("A"))
        assertTrue(f.errors.replayCache.isEmpty())
    }

    @Test fun switchSessionNullClearsDanglingSessionIdWhenAssistantMissing() = runTest {
        val f = Fixture(backgroundScope)
        val missingAssistant = object : AssistantRepository by unused<AssistantRepository>() {
            override suspend fun getById(id: String): Assistant? = null
        }
        val mgr = ChatSessionManager(
            f.state, f.selection, missingAssistant, unused(), unused(),
            ChatGreetingSeeder(f.state, f.selection, GreetingSeeder(unused(), unused()), missingAssistant,
                unused(), unused(), ChatPresentationProjector(),
                RichContentPreheat(unused(), RichContentHost(RuntimeEnvironment.getApplication())),
                DisplaySkinSnapshotStore(RuntimeEnvironment.getApplication().cacheDir.resolve("skins2"), backgroundScope)),
            SavedScrollRegistry({ null }, { _, _ -> }, backgroundScope),
            DisplaySkinSnapshotStore(RuntimeEnvironment.getApplication().cacheDir.resolve("skins2"), backgroundScope),
            FinalMarkdownCache(), RichContentPreheat(unused(), RichContentHost(RuntimeEnvironment.getApplication())),
            backgroundScope, unused(),
        )
        assertEquals("A", f.state.value.sessionId)
        mgr.switchSession(null, mainChat = true)
        assertNull(f.state.value.sessionId)
        assertTrue(f.state.value.messages.isEmpty())
    }

    private companion object {
        inline fun <reified T> unused(): T =
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
                error("Unexpected " + T::class.simpleName + "." + method.name)
            } as T
    }
}
