package com.mine.minechat.core.kernel

import com.mine.minechat.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ReceiptPlacement
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionTimeline
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.UserProfile
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow

// 验收 D 支撑假件一（仓库族）：ServiceTurnTest 的全假仓储——只真实现消费面，未触达成员 error("unused")。
class FakeSessions : SessionRepository {
    val rows = mutableMapOf<String, ChatSession>()
    var afterRead: ((String) -> Unit)? = null
    override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
    override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
    override fun observeMainSessions(): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
    override fun observeMemorySessions(parentSessionId: String?): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
    override fun observeMemorySessionsOfAssistant(assistantId: String): Flow<List<ChatSession>> = MutableStateFlow(emptyList())
    override suspend fun mainSessionIds(): List<String> = emptyList()
    override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
    override suspend fun getById(id: String): ChatSession? = rows[id].also { afterRead?.invoke(id) }
    override fun observeById(id: String): Flow<ChatSession?> = MutableStateFlow(rows[id])
    override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
    override suspend fun upsert(session: ChatSession) { rows[session.id] = session }
    override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) = Unit
    override suspend fun delete(id: String) { rows.remove(id) }
    override suspend fun delete(ids: List<String>) = ids.forEach { rows.remove(it) }
    override suspend fun setPinned(id: String, pinned: Boolean) = Unit
    override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
    override suspend fun rename(id: String, title: String) = Unit
    override suspend fun touch(id: String) { touched += id }
    val touched = mutableListOf<String>()
    override suspend fun sweepOrphanChildren() = Unit
    override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
    override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
}

class FakeAssistants : AssistantRepository {
    val rows = mutableMapOf<String, Assistant>()
    override val assistants: Flow<List<Assistant>> = MutableStateFlow(emptyList())
    override fun assistantsSnapshot(): List<Assistant> = emptyList()
    override suspend fun assistantsNow(): List<Assistant> = rows.values.toList()
    override suspend fun getById(id: String): Assistant? = rows[id]
    override suspend fun upsert(assistant: Assistant) { rows[assistant.id] = assistant }
    override suspend fun delete(id: String) { rows.remove(id) }
    override suspend fun copy(id: String): Assistant? = null
    override suspend fun assistantConfig(id: String): SessionConfig = SessionConfig()
    override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) = Unit
}

class FakeModels : ModelRepository {
    val rows = mutableMapOf<String, ModelInfo>()
    override val models: Flow<List<ModelInfo>> = MutableStateFlow(emptyList())
    override fun modelsSnapshot(): List<ModelInfo> = emptyList()
    override suspend fun getById(id: String): ModelInfo? = rows[id]
    override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
    override suspend fun upsert(model: ModelInfo) { rows[model.id] = model }
    override suspend fun delete(id: String) { rows.remove(id) }
}

class FakeProviders : ProviderRepository {
    val rows = mutableMapOf<String, Provider>()
    override val providers: Flow<List<Provider>> = MutableStateFlow(emptyList())
    override suspend fun getById(id: String): Provider? = rows[id]
    override suspend fun upsert(provider: Provider) { rows[provider.id] = provider }
    override suspend fun delete(id: String) { rows.remove(id) }
    override suspend fun reorder(orderedIds: List<String>) = Unit
}

// 内存消息表：线性链近似（测试只建直链）；appendUser/appendAssistant/regenerate/resetAfter 真实现。
class FakeMessages : MessageRepository {
    val rows = mutableListOf<ChatMessage>()
    var lastUserSource: String? = null
    val userSources = linkedMapOf<String, String>()
    var failUserAppendAtSize: Int? = null
    var resetAfterCalled: String? = null
    override suspend fun getWindow(
        sessionId: String,
        request: com.mine.minechat.core.model.TimelineWindowRequest,
    ): com.mine.minechat.core.model.TimelineWindow = error("Unexpected display window read")

    override suspend fun getTimeline(sessionId: String): SessionTimeline = SessionTimeline(rows.toList(), emptyMap())
    override suspend fun hasAnyMessage(sessionId: String): Boolean = rows.isNotEmpty()
    override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, parentId: String?, source: String): ChatMessage {
        check(rows.size != failUserAppendAtSize) { "injected append failure" }
        lastUserSource = source
        userSources[id] = source
        return ChatMessage(id = id, role = ChatRole.User, parts = parts, parentId = parentId, source = source).also { rows += it }
    }
    override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) {
        for (id in receiptIds) {
            val index = rows.indexOfFirst { it.id == id }
            rows[index] = rows[index].copy(receiptPlacement = placement)
        }
    }
    override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long): ChatMessage = error("unused")
    override suspend fun appendAssistant(sessionId: String, id: String, parentId: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?): ChatMessage =
        ChatMessage(id = id, role = ChatRole.Assistant, parts = parts, parentId = parentId,
            usage = usage, lastUsage = lastUsage, stats = stats).also { rows += it }
    override suspend fun regenerate(existingId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?): ChatMessage {
        val existing = rows.firstOrNull { it.id == existingId } ?: error("目标行不存在")
        return ChatMessage(id = id, role = existing.role, parts = parts, parentId = existing.parentId).also { rows += it }
    }
    override suspend fun insertSummary(sessionId: String, id: String, content: String, foldedFromId: String, foldedToId: String, modelId: String?): ChatMessage {
        val keptStart = rows.indexOfFirst { it.parentId == foldedToId }
        check(keptStart >= 0)
        val summary = ChatMessage(id, ChatRole.Assistant, listOf(ChatMessagePart.Summary(content, foldedFromId, foldedToId)),
            parentId = foldedToId, modelId = modelId)
        rows[keptStart] = rows[keptStart].copy(parentId = id)
        rows.add(keptStart, summary)
        return summary
    }
    override suspend fun unfoldSummary(summaryId: String) = error("unused")
    override suspend fun versionsOf(messageId: String): List<ChatMessage> = emptyList()
    override suspend fun selectVersion(messageId: String) = Unit
    override suspend fun delete(messageId: String) { rows.removeAll { it.id == messageId } }
    override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage = error("unused")
    override suspend fun resetAfter(messageId: String) {
        resetAfterCalled = messageId
        val idx = rows.indexOfFirst { it.id == messageId }
        if (idx >= 0) rows.subList(idx + 1, rows.size).clear()
    }
}

// 每次请求依次吐下一段脚本；用尽则吐「Done(null)」。
// requests = 逐次请求快照（只读留档）：{{hasTool::*}} 门禁的取值源必须与该步进请求体的
// toolDefinitions 同一份，这条断言只有拿到真实请求体才能做（2026-11-14）。
class ScriptedStream(scripts: List<List<ChatStreamEvent>>) : ChatStreamRepository {
    var calls = 0
    var onRequest: (Int) -> Unit = {}
    val requests = mutableListOf<ChatStreamRequest>()
    private val scripts = scripts
    override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
        requests += request
        val script = scripts.getOrElse(calls) { listOf(ChatStreamEvent.Done(null)) }
        calls++
        onRequest(calls)
        script.forEach { emit(it) }
    }
}

// 只真实现 userProfile（assemble 唯一消费面）；其余成员零消费即 error。
class FakeSettings : SettingsRepository {
    override val userProfile: Flow<UserProfile> = MutableStateFlow(UserProfile())
    override val themeSettings: Flow<com.mine.minechat.core.model.ThemeSettings> get() = error("unused")
    override fun themeSettingsSnapshot(): com.mine.minechat.core.model.ThemeSettings = error("unused")
    override val effectSettings: Flow<com.mine.minechat.core.model.EffectSettings> get() = error("unused")
    override fun effectSettingsSnapshot(): com.mine.minechat.core.model.EffectSettings = error("unused")
    override val preferenceSettings: Flow<com.mine.minechat.core.model.PreferenceSettings> get() = error("unused")
    override fun preferenceSettingsSnapshot(): com.mine.minechat.core.model.PreferenceSettings = error("unused")
    override fun userProfileSnapshot(): UserProfile = error("unused")
    override val fontSettings: Flow<com.mine.minechat.core.model.FontSettings> get() = error("unused")
    override val crashAutoLogEnabled: Flow<Boolean> get() = error("unused")
    override suspend fun setColorMode(mode: com.mine.minechat.core.model.ColorMode): Unit = error("unused")
    override suspend fun setThemeId(id: String): Unit = error("unused")
    override suspend fun setDynamicColor(enabled: Boolean): Unit = error("unused")
    override suspend fun createCustomTheme(theme: com.mine.minechat.core.model.CustomTheme): Unit = error("unused")
        override suspend fun updateCustomTheme(theme: com.mine.minechat.core.model.CustomTheme): Boolean = error("unused")
        override suspend fun deleteCustomTheme(id: String): Unit = error("unused")
    override suspend fun setMessageAnimation(enabled: Boolean): Unit = error("unused")
    override suspend fun setGlassBlur(enabled: Boolean): Unit = error("unused")
    override suspend fun setSidebarMode(mode: com.mine.minechat.core.model.SidebarMode): Unit = error("unused")
    override suspend fun setChatHeaderStyle(style: com.mine.minechat.core.model.ChatHeaderStyle): Unit = error("unused")
    override suspend fun setScrollBounce(enabled: Boolean): Unit = error("unused")
    override suspend fun setAvatarSurge(enabled: Boolean): Unit = error("unused")
    override suspend fun setMarkdown(enabled: Boolean): Unit = error("unused")
    override suspend fun setLatex(enabled: Boolean): Unit = error("unused")
    override suspend fun setMermaid(enabled: Boolean): Unit = error("unused")
    override suspend fun setHtml(enabled: Boolean): Unit = error("unused")
    override suspend fun setAutoScroll(enabled: Boolean): Unit = error("unused")
    override suspend fun setHaptic(enabled: Boolean): Unit = error("unused")
    override suspend fun setNavButton(enabled: Boolean): Unit = error("unused")
    override suspend fun setRestoreLastSession(enabled: Boolean): Unit = error("unused")
    override suspend fun setUserAvatar(enabled: Boolean): Unit = error("unused")
    override suspend fun setMessageBubble(enabled: Boolean): Unit = error("unused")
    override suspend fun setAssistantHeader(display: com.mine.minechat.core.model.AssistantHeaderDisplay): Unit = error("unused")
    override suspend fun setDateTime(enabled: Boolean): Unit = error("unused")
    override suspend fun setTokenStats(enabled: Boolean): Unit = error("unused")
    override suspend fun setFoldThinking(enabled: Boolean): Unit = error("unused")
    override suspend fun setHttpBody(enabled: Boolean): Unit = error("unused")
    override suspend fun setProfileName(name: String): Unit = error("unused")
    override suspend fun setProfileAvatar(avatar: String): Unit = error("unused")
    override suspend fun setProfilePersona(persona: String): Unit = error("unused")
    override suspend fun setFontGroupId(id: String): Unit = error("unused")
    override suspend fun setCustomFontGroups(groups: List<com.mine.minechat.core.model.CustomFontGroup>): Unit = error("unused")
    override suspend fun setFontSize(size: Int): Unit = error("unused")
    override suspend fun setFontWeight(weight: Int): Unit = error("unused")
    override suspend fun setCrashAutoLogEnabled(enabled: Boolean): Unit = error("unused")
}

// 内置默认预设回落（BUILTIN_PRESET_ID 由 core:model 常量提供）。
class FakePresets(
    // 可注入自定义预设（缺省 = 内置地板）：门禁端到端测试要放带 {{hasTool}} 条目的预设。
    private val custom: TavernPreset? = null,
) : PresetRepository {
    override val presets: Flow<List<TavernPreset>> =
        MutableStateFlow(listOf(custom ?: DefaultPresetFactory.createMinimal()))
    override suspend fun getById(id: String): TavernPreset? = when {
        custom != null && id == custom.id -> custom
        id == com.mine.minechat.core.model.BUILTIN_PRESET_ID -> DefaultPresetFactory.createMinimal()
        else -> null
    }
    override suspend fun upsert(preset: TavernPreset): Unit = error("unused")
    override suspend fun delete(id: String): Unit = error("unused")
}

class FakeWorldBooks : WorldBookRepository {
    override val globalWorldBooks: Flow<List<WorldBook>> get() = error("unused")
    override suspend fun ensurePrivateBook(assistantId: String): String = error("unused")
    override suspend fun getById(id: String): WorldBook? = error("unused")
    override suspend fun getByIds(ids: List<String>): List<WorldBook> = emptyList()
    override suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook> = emptyList()
    override suspend fun upsert(worldBook: WorldBook): Unit = error("unused")
    override suspend fun delete(id: String): Unit = error("unused")
}

class FakeRegexes : RegexRepository {
    override val globalScripts: Flow<List<RegexScript>> get() = error("unused")
    override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = error("unused")
    override fun observeByPreset(presetId: String): Flow<List<RegexScript>> = error("unused")
    override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = error("unused")
    override suspend fun getByPreset(presetId: String): List<RegexScript> = emptyList()
    override suspend fun getById(id: String): RegexScript? = error("unused")
    override suspend fun getByIds(ids: List<String>): List<RegexScript> = emptyList()
    override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = emptyList()
    override suspend fun upsert(script: RegexScript): Unit = error("unused")
    override suspend fun delete(id: String): Unit = error("unused")
}

class FakeDescRepo : ToolDescriptionRepository {
    override val overrides: Flow<Map<String, String>> = MutableStateFlow(emptyMap())
    override suspend fun setOverride(toolName: String, description: String) = Unit
}

class FakeMcpRepo : McpServerRepository {
    override val servers: Flow<List<McpServer>> = MutableStateFlow(emptyList())
    override suspend fun getById(id: String): McpServer? = null
    override suspend fun upsert(server: McpServer) = Unit
    override suspend fun delete(id: String) = Unit
}
