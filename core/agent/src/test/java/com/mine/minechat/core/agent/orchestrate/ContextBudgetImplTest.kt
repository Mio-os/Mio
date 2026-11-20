package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.session.BudgetOutcome
import com.mine.minechat.core.domain.task.CompressionOutcome
import com.mine.minechat.core.domain.task.CompressionBudget
import com.mine.minechat.core.domain.task.FoldPlan
import com.mine.minechat.core.domain.task.SkipReason
import com.mine.minechat.core.domain.task.Trigger
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionTimeline
import com.mine.minechat.core.model.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 上下文压缩决策单测（服务化方案 T9.2）：判定接线（config 四件 + budget → decide）+ 执行（引擎 → 落摘要行 → 接缝）。
// 尺子取整数便于心算：窗口 200、链 10 条 × 100 token；手动档门禁④ 分母 = 压前估算 1000。
class ContextBudgetImplTest {

    private class FakeSessions : SessionRepository {
        val rows = mutableMapOf<String, ChatSession>()
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> =
            MutableStateFlow(rows.values.filter { it.assistantId == assistantId })
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
        override fun observeMemorySessions(parentSessionId: String?): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
        override fun observeMemorySessionsOfAssistant(assistantId: String): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
        override suspend fun mainSessionIds(): List<String> = emptyList()
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
        override suspend fun getById(id: String): ChatSession? = rows[id]
        override fun observeById(id: String): Flow<ChatSession?> = MutableStateFlow(rows[id])
        override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
        override suspend fun upsert(session: ChatSession) { rows[session.id] = session }
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) = Unit
        override suspend fun delete(id: String) { rows.remove(id) }
        override suspend fun delete(ids: List<String>) = ids.forEach { rows.remove(it) }
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun touch(id: String) = Unit
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    }

    private class FakeModels : ModelRepository {
        val rows = mutableMapOf<String, ModelInfo>()
        override val models: Flow<List<ModelInfo>> = MutableStateFlow(emptyList())
        override fun modelsSnapshot(): List<ModelInfo> = emptyList()
        override suspend fun getById(id: String): ModelInfo? = rows[id]
        override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
        override suspend fun upsert(model: ModelInfo) { rows[model.id] = model }
        override suspend fun delete(id: String) { rows.remove(id) }
    }

    private class FakeMessages : MessageRepository {
        var summary: ChatMessage? = null
        var summaryContent: String? = null
        override suspend fun insertSummary(
            sessionId: String,
            id: String,
            content: String,
            foldedFromId: String,
            foldedToId: String,
            modelId: String?,
        ): ChatMessage {
            summaryContent = content
            return ChatMessage(
                id = id,
                role = ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Summary(content, foldedFromId, foldedToId)),
            ).also { summary = it }
        }
        override suspend fun getWindow(
            sessionId: String,
            request: com.mine.minechat.core.model.TimelineWindowRequest,
        ): com.mine.minechat.core.model.TimelineWindow = error("Unexpected display window read")

        override suspend fun getTimeline(sessionId: String): SessionTimeline = SessionTimeline(emptyList(), emptyMap())
        override suspend fun hasAnyMessage(sessionId: String): Boolean = false
        override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, parentId: String?, source: String): ChatMessage = TODO()
        override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: com.mine.minechat.core.model.ReceiptPlacement?) = error("未使用")
        override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long): ChatMessage = TODO()
        override suspend fun appendAssistant(sessionId: String, id: String, parentId: String, parts: List<ChatMessagePart>, modelId: String?, usage: com.mine.minechat.core.model.TokenUsage?, lastUsage: com.mine.minechat.core.model.TokenUsage?, stats: com.mine.minechat.core.model.GenerationStats?, createdAt: Long, finishedAt: Long?): ChatMessage = TODO()
        override suspend fun regenerate(existingId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: com.mine.minechat.core.model.TokenUsage?, lastUsage: com.mine.minechat.core.model.TokenUsage?, stats: com.mine.minechat.core.model.GenerationStats?, createdAt: Long, finishedAt: Long?): ChatMessage = TODO()
        override suspend fun unfoldSummary(summaryId: String) = TODO()
        override suspend fun versionsOf(messageId: String): List<ChatMessage> = TODO()
        override suspend fun selectVersion(messageId: String) = TODO()
        override suspend fun delete(messageId: String) = TODO()
        override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage = TODO()
        override suspend fun resetAfter(messageId: String) = TODO()
    }

    private class FakeSettings(private val profile: UserProfile) : SettingsRepository {
        override val userProfile: Flow<UserProfile> = flow { emit(profile) }
        override fun userProfileSnapshot(): UserProfile = profile
        override val themeSettings: Flow<com.mine.minechat.core.model.ThemeSettings> get() = TODO()
        override fun themeSettingsSnapshot(): com.mine.minechat.core.model.ThemeSettings = TODO()
        override val effectSettings: Flow<com.mine.minechat.core.model.EffectSettings> get() = TODO()
        override fun effectSettingsSnapshot(): com.mine.minechat.core.model.EffectSettings = TODO()
        override val preferenceSettings: Flow<com.mine.minechat.core.model.PreferenceSettings> get() = TODO()
        override fun preferenceSettingsSnapshot(): com.mine.minechat.core.model.PreferenceSettings = TODO()
        override val fontSettings: Flow<com.mine.minechat.core.model.FontSettings> get() = TODO()
        override val crashAutoLogEnabled: Flow<Boolean> get() = TODO()
        override suspend fun setColorMode(mode: com.mine.minechat.core.model.ColorMode) = TODO()
        override suspend fun setThemeId(id: String) = TODO()
        override suspend fun setDynamicColor(enabled: Boolean) = TODO()
        override suspend fun createCustomTheme(theme: com.mine.minechat.core.model.CustomTheme): Unit = TODO()
        override suspend fun updateCustomTheme(theme: com.mine.minechat.core.model.CustomTheme): Boolean = TODO()
        override suspend fun deleteCustomTheme(id: String): Unit = TODO()
        override suspend fun setMessageAnimation(enabled: Boolean) = TODO()
        override suspend fun setGlassBlur(enabled: Boolean) = TODO()
        override suspend fun setSidebarMode(mode: com.mine.minechat.core.model.SidebarMode) = TODO()
        override suspend fun setChatHeaderStyle(style: com.mine.minechat.core.model.ChatHeaderStyle) = TODO()
        override suspend fun setScrollBounce(enabled: Boolean) = TODO()
        override suspend fun setAvatarSurge(enabled: Boolean) = TODO()
        override suspend fun setMarkdown(enabled: Boolean) = TODO()
        override suspend fun setLatex(enabled: Boolean) = TODO()
        override suspend fun setMermaid(enabled: Boolean) = TODO()
        override suspend fun setHtml(enabled: Boolean) = TODO()
        override suspend fun setAutoScroll(enabled: Boolean) = TODO()
        override suspend fun setHaptic(enabled: Boolean) = TODO()
        override suspend fun setNavButton(enabled: Boolean) = TODO()
        override suspend fun setRestoreLastSession(enabled: Boolean) = TODO()
        override suspend fun setUserAvatar(enabled: Boolean) = TODO()
        override suspend fun setMessageBubble(enabled: Boolean) = TODO()
        override suspend fun setAssistantHeader(display: com.mine.minechat.core.model.AssistantHeaderDisplay) = TODO()
        override suspend fun setDateTime(enabled: Boolean) = TODO()
        override suspend fun setTokenStats(enabled: Boolean) = TODO()
        override suspend fun setFoldThinking(enabled: Boolean) = TODO()
        override suspend fun setHttpBody(enabled: Boolean) = TODO()
        override suspend fun setProfileName(name: String) = TODO()
        override suspend fun setProfileAvatar(avatar: String) = TODO()
        override suspend fun setProfilePersona(persona: String) = TODO()
        override suspend fun setFontGroupId(id: String) = TODO()
        override suspend fun setCustomFontGroups(groups: List<com.mine.minechat.core.model.CustomFontGroup>) = TODO()
        override suspend fun setFontSize(size: Int) = TODO()
        override suspend fun setFontWeight(weight: Int) = TODO()
        override suspend fun setCrashAutoLogEnabled(enabled: Boolean) = TODO()
    }

    // ---- 夹具 ----

    private fun assistant() = Assistant(id = "a1", name = "助手", avatar = "", modelId = "chat")

    private fun session(config: SessionConfig) =
        ChatSession(id = "s1", title = "会话", assistantId = "a1", modelId = "chat", config = config)

    // 窗口 200 / 触发 10% = 触发线 20；压缩模型 m2；保留 30%；比 100:1（摘要目标最小）。
    private fun config(trigger: Int = 10) = SessionConfig().copy(
        compressModelId = "m2",
        compressTriggerPercent = trigger,
        compressKeepPercent = 30,
        compressRatio = 100,
    )

    // 10 条 × 100 token 的交替链（正文 = 96 个汉字）。
    private fun chain(): List<ChatMessage> =
        (0 until 10).map { i ->
            val text = "啊".repeat(100 - CompressionBudget.PER_MESSAGE_OVERHEAD_TOKENS)
            if (i % 2 == 0) ChatMessage(id = "u${i / 2}", role = ChatRole.User, parts = listOf(ChatMessagePart.Text(text)))
            else ChatMessage(id = "a${i / 2}", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text(text)))
        }

    private fun budget(
        sessions: FakeSessions,
        models: FakeModels = FakeModels(),
        messages: FakeMessages = FakeMessages(),
        window: Int = 200,
        compress: suspend (FoldPlan, MacroContext, String) -> CompressionOutcome,
    ): Pair<ContextBudgetImpl, FakeMessages> {
        models.rows["chat"] = ModelInfo(id = "chat", wireId = "w", name = "聊天", providerId = "p", contextTokens = window)
        return ContextBudgetImpl(
            sessionRepo = sessions,
            modelRepo = models,
            messageRepo = messages,
            settingsRepo = FakeSettings(UserProfile(name = "测试用户")),
            compress = compress,
        ) to messages
    }

    // ---- 用例 ----

    @Test
    fun `手动档越线：引擎成功落摘要行并接回缝上`() = runTest {
        val sessions = FakeSessions().apply { rows["s1"] = session(config()) }
        val (impl, messages) = budget(sessions, compress = { plan, _, _ ->
            CompressionOutcome.Success(" 摘要文本 ", plan.modelId, 1)
        })
        val chain = chain()

        val outcome = impl.fold(assistant(), "s1", chain, Trigger.Manual, "")

        assertTrue(outcome is BudgetOutcome.Compressed)
        outcome as BudgetOutcome.Compressed
        // 折叠区 = 前 7 条（保留 30% = 300 token = 链尾 3 条），摘要行插在第 7 位
        assertEquals(7, outcome.foldedCount)
        assertEquals(11, outcome.chain.size)
        assertTrue(outcome.chain[7].parts.any { it is ChatMessagePart.Summary })
        assertEquals(chain[7].id, outcome.chain[8].id)
        assertEquals(chain[9].id, outcome.chain[10].id)
        assertEquals(" 摘要文本 ", messages.summaryContent)
    }

    @Test
    fun `自动档未越线：Skipped 带原因`() = runTest {
        // 窗口 10000 × 触发 10% = 线 1000；链 10 × 100 = 1000 ≤ 线 ⇒ 不压
        val sessions = FakeSessions().apply { rows["s1"] = session(config()) }
        val (impl, _) = budget(sessions, window = 10_000, compress = { _, _, _ -> TODO("不应触达引擎") })
        val chain = chain()

        val outcome = impl.fold(assistant(), "s1", chain, Trigger.Auto, "")

        assertEquals(BudgetOutcome.Skipped(SkipReason.BelowThreshold), outcome)
    }

    @Test
    fun `引擎失败：Failed 带可读原因`() = runTest {
        val sessions = FakeSessions().apply { rows["s1"] = session(config()) }
        val (impl, _) = budget(sessions, compress = { _, _, _ -> CompressionOutcome.Failed("压缩模型没有返回内容") })

        val outcome = impl.fold(assistant(), "s1", chain(), Trigger.Manual, "")

        assertEquals(BudgetOutcome.Failed("压缩模型没有返回内容"), outcome)
    }

    @Test
    fun `引擎抛异常：Failed 不外抛`() = runTest {
        val sessions = FakeSessions().apply { rows["s1"] = session(config()) }
        val (impl, _) = budget(sessions, compress = { _, _, _ -> error("网络坏了") })

        val outcome = impl.fold(assistant(), "s1", chain(), Trigger.Manual, "")

        assertEquals(BudgetOutcome.Failed("网络坏了"), outcome)
    }

    @Test
    fun `会话行不在：Skipped 无原因（静默）`() = runTest {
        val (impl, _) = budget(FakeSessions(), compress = { _, _, _ -> TODO("不应触达引擎") })

        val outcome = impl.fold(assistant(), "不存在的", chain(), Trigger.Manual, "")

        assertEquals(BudgetOutcome.Skipped(null), outcome)
        assertNull((outcome as BudgetOutcome.Skipped).reason)
    }
}
