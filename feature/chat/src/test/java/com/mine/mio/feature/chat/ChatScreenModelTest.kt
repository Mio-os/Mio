package com.mine.mio.feature.chat

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.PreferenceSettings
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.UserProfile
import com.mine.mio.feature.chat.pipeline.DisplaySkinSnapshotStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

// 聊天页外壳汇总纯函数单测（零 Compose / 零 Android 依赖）。
class ChatScreenModelTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun buildShellStateDerivesDisplayConfigSkinReadyAndConfigOwner() {
        val store = DisplaySkinSnapshotStore(temp.newFolder())
        val model = ModelInfo(
            id = "m1",
            wireId = "gpt-5",
            name = "GPT-5",
            providerId = "p1",
            contextTokens = 128_000,
        )
        val assistant = Assistant(id = "a1", name = "Mio", avatar = "")
        val state = buildChatScreenShellState(
            models = listOf(model),
            providers = emptyList(),
            currentModelId = "m1",
            assistants = listOf(assistant),
            currentAssistantId = "a1",
            preferenceSettings = PreferenceSettings(markdown = false, latex = false, pinUserMessage = true),
            effectSettings = EffectSettings(avatarSurge = false),
            userProfile = UserProfile(name = "Alice", persona = "Dev"),
            fontSettings = FontSettings(),
            sessionId = null,
            selectedSessionId = "s-fallback",
            displayScripts = null,
            skinStore = store,
        )
        assertEquals("GPT-5", state.modelName)
        assertEquals("Mio", state.displayConfigBase.assistantName)
        assertEquals("Alice", state.displayConfigBase.userName)
        assertFalse(state.displayConfigBase.markdownEnabled)
        assertTrue(state.displayConfigBase.pinUserMessage)
        assertFalse(state.skinReady)
        assertEquals("s-fallback", state.configOwner.sessionId)
        assertEquals("a1", state.configOwner.assistantId)
        assertTrue(state.ringWindow > 0)
    }

    @Test
    fun computeContextRingUsesLatestAssistantUsage() {
        assertNull(computeContextRing(emptyList(), ringWindow = 0))
        val messages = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("hi"))),
            ChatMessage(
                "a1",
                ChatRole.Assistant,
                listOf(ChatMessagePart.Text("first")),
                lastUsage = TokenUsage(promptTokens = 100, completionTokens = 50),
            ),
            ChatMessage(
                "a2",
                ChatRole.Assistant,
                listOf(ChatMessagePart.Text("second")),
                lastUsage = TokenUsage(promptTokens = 320, completionTokens = 80),
            ),
            ChatMessage(
                "a3",
                ChatRole.Assistant,
                listOf(ChatMessagePart.Text("no lastUsage yet")),
                usage = TokenUsage(promptTokens = 999, completionTokens = 1),
            ),
        )
        val ring = computeContextRing(messages, ringWindow = 1000)!!
        assertEquals(320, ring.inputTokens)
        assertEquals(80, ring.outputTokens)
        assertEquals(1000, ring.windowTokens)
    }

    @Test
    fun chromeStateStaysEqualAcrossStreamingDeltasAndUpdatesOnCompletion() {
        val settled = ChatMessage(
            "a1",
            ChatRole.Assistant,
            listOf(ChatMessagePart.Text("done")),
            lastUsage = TokenUsage(promptTokens = 200, completionTokens = 40),
        )
        val live1 = ChatMessage(
            "a2",
            ChatRole.Assistant,
            listOf(ChatMessagePart.Text("hello")),
            lastUsage = TokenUsage(promptTokens = 300, completionTokens = 10),
        )
        val live2 = live1.copy(
            parts = listOf(ChatMessagePart.Text("hello world streaming more text")),
            lastUsage = TokenUsage(promptTokens = 300, completionTokens = 95),
        )
        val base = ChatUiState(
            sessionId = "s1",
            messages = listOf(settled, live1),
            liveReplyId = "a2",
            generating = true,
            awaitingFirstToken = false,
        )
        val chrome1 = base.toChromeState(ringWindow = 1000)
        val chrome2 = base.copy(messages = listOf(settled, live2)).toChromeState(ringWindow = 1000)
        // 流式吐字与实时 usage 波动下 ChatChromeState 必须完全相等，保证 ChatScreen 顶栏/输入栏零陪跑重组。
        assertEquals(chrome1, chrome2)
        assertEquals(200, chrome1.contextRing?.inputTokens)
        assertEquals(40, chrome1.contextRing?.outputTokens)

        // 完结升格后（generating = false, liveReplyId = null）立即切到最新完成回合的用量。
        val finished = base.copy(messages = listOf(settled, live2), liveReplyId = null, generating = false)
            .toChromeState(ringWindow = 1000)
        assertEquals(300, finished.contextRing?.inputTokens)
        assertEquals(95, finished.contextRing?.outputTokens)
    }

    @Test
    fun computeContextRingReflectsFreshSummaryImmediatelyWithoutNextTurn() {
        val oldUser = ChatMessage("u0", ChatRole.User, listOf(ChatMessagePart.Text("老问题")), createdAt = 1_000L)
        val freshSummary = ChatMessage(
            id = "sum-1",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Summary("简短摘要", "u0", "u0", createdAt = 5_000L)),
            createdAt = 5_000L,
        )
        val keptReplyWithOldUsage = ChatMessage(
            id = "a1",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Text("保留下来的最近回复")),
            lastUsage = TokenUsage(promptTokens = 110_000, completionTokens = 3_000),
            createdAt = 2_000L,
            finishedAt = 2_000L,
        )
        val ringAfterCompact = computeContextRing(listOf(oldUser, freshSummary, keptReplyWithOldUsage), ringWindow = 262_000)!!
        // 摘要晚于保留回复的旧账单：立即显示压后实时估算（< 100），不再停留在 110_000
        assertTrue("实际=${ringAfterCompact.inputTokens}", ringAfterCompact.inputTokens in 1..100)
        assertEquals(0, ringAfterCompact.outputTokens)

        // 下一轮新回复完成于摘要之后（6_000L > 5_000L），环切回服务商实测用量
        val nextReply = ChatMessage(
            id = "a2",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Text("新回复")),
            lastUsage = TokenUsage(promptTokens = 42_000, completionTokens = 1_500),
            createdAt = 6_000L,
            finishedAt = 6_000L,
        )
        val ringAfterNext = computeContextRing(
            listOf(oldUser, freshSummary, keptReplyWithOldUsage, nextReply),
            ringWindow = 262_000,
        )!!
        assertEquals(42_000, ringAfterNext.inputTokens)
        assertEquals(1_500, ringAfterNext.outputTokens)
    }
}
