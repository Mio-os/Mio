package com.mine.mio.feature.chat

import androidx.compose.runtime.Immutable
import com.mine.mio.core.designsystem.theme.style.EffectiveEffectPreferences
import com.mine.mio.core.domain.chat.ChainWindow
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.domain.task.CompressionBudget
import com.mine.mio.core.domain.task.TaskModelResolver
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.NodeBackground
import com.mine.mio.core.model.PreferenceSettings
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.ThinkingConfig
import com.mine.mio.core.model.UserProfile
import com.mine.mio.core.model.chatSelectable
import com.mine.mio.core.model.defaultThinking
import com.mine.mio.core.model.providerTypeOf
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.feature.chat.composer.ContextRingData
import com.mine.mio.feature.chat.pipeline.DisplaySkinHandle
import com.mine.mio.feature.chat.pipeline.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.pipeline.displaySkinHandle
import com.mine.mio.feature.chat.message.messageModelIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 聊天页外壳汇总状态（纯 Kotlin，由 ChatViewModel 统一生产、ChatScreen 只读消费）：
 * 收口原散落于 ChatScreen / ChatScreenData 的 6 个仓库直连与派生计算，且不订阅流式 messages 文本（流式期间零重算）。
 */
@Immutable
internal data class ChatScreenShellState(
    val chatModels: List<ModelInfo>,
    val currentModelId: String,
    val modelName: String,
    val thinking: ThinkingConfig,
    val assistants: List<Assistant>,
    val currentAssistant: Assistant?,
    val currentAssistantId: String,
    val effectSettings: EffectSettings,
    val fontSettings: FontSettings,
    val chatBackground: ChatBackgroundSettings = ChatBackgroundSettings(),
    val nodeBackground: NodeBackground = NodeBackground(),
    val displayConfigBase: MessageDisplayConfig,
    val displaySkin: DisplaySkinHandle,
    val skinReady: Boolean,
    val ringWindow: Int,
    val configOwner: SessionConfigOwner,
    val userName: String,
    val persona: String,
)

/**
 * 聊天页高频外壳切片（不含 `messages` 正文与 `versions`，经 `distinctUntilChanged` 去重）：
 * 流式吐字期间除首字 `awaitingFirstToken` 翻一次外完全静默，彻底切断顶栏 / 输入栏 / 斜杠面板的逐帧陪跑重组。
 */
@Immutable
internal data class ChatChromeState(
    val sessionId: String? = null,
    val draft: String = "",
    val attachments: List<ChatMessagePart> = emptyList(),
    val generating: Boolean = false,
    val awaitingFirstToken: Boolean = false,
    val activityLabel: String? = null,
    val flowNode: String? = null,
    val activeRunId: String? = null,
    val retrying: com.mine.mio.core.domain.session.AgentRetry? = null,
    val sessionLoading: Boolean = false,
    val coldSessionRestore: Boolean = false,
    val loadingOlder: Boolean = false,
    val sentMessageId: String? = null,
    val hasMessages: Boolean = false,
    val contextRing: ContextRingData? = null,
)

internal fun computeContextRing(
    messages: List<ChatMessage>,
    ringWindow: Int,
    excludeMessageId: String? = null,
): ContextRingData? {
    if (ringWindow <= 0) return null
    val visible = if (excludeMessageId == null) messages else messages.filter { it.id != excludeMessageId }
    val window = ChainWindow.promptWindow(visible)
    val lastUsageMsg = visible.lastOrNull {
        it.role == ChatRole.Assistant && it.lastUsage != null
    }
    // 刚刚压缩落摘要行后（摘要生成时间晚于末条带账单的回复），旧回复上的 lastUsage 已过时：
    // 立刻切到当前发送窗口（新摘要 + 保留段）的实时估算，等下轮发完拿到真实账单再切回实测值。
    val hasFreshSummary = window.firstOrNull()?.parts?.any { it is ChatMessagePart.Summary } == true &&
        (lastUsageMsg == null || CompressionBudget.isUsageStaleAfterSummary(window, lastUsageMsg))
    if (hasFreshSummary) {
        val est = CompressionBudget.windowEstimateTokens(visible)
        return ContextRingData(inputTokens = est, outputTokens = 0, windowTokens = ringWindow)
    }
    val ringUsage = lastUsageMsg?.lastUsage
    return ContextRingData(ringUsage?.promptTokens ?: 0, ringUsage?.completionTokens ?: 0, ringWindow)
}

internal fun ChatUiState.toChromeState(ringWindow: Int): ChatChromeState = ChatChromeState(
    sessionId = sessionId,
    draft = draft,
    attachments = attachments,
    generating = generating,
    awaitingFirstToken = awaitingFirstToken,
    activityLabel = activityLabel,
    flowNode = flowNode,
    activeRunId = activeRunId,
    retrying = retrying,
    sessionLoading = sessionLoading,
    coldSessionRestore = coldSessionRestore,
    loadingOlder = loadingOlder,
    sentMessageId = sentMessageId,
    hasMessages = messages.isNotEmpty(),
    // 流式生成中上下文环让位给四色描边，忽略在飞回复的实时 usage 波动，等完结一次性平滑扫弧。
    contextRing = computeContextRing(messages, ringWindow, excludeMessageId = liveReplyId.takeIf { generating }),
)

internal fun createChatChromeState(
    uiState: StateFlow<ChatUiState>,
    shellState: StateFlow<ChatScreenShellState>,
    scope: CoroutineScope,
): StateFlow<ChatChromeState> {
    val ringWindow = shellState.map { it.ringWindow }.distinctUntilChanged()
    val initial = uiState.value.toChromeState(shellState.value.ringWindow)
    return combine(uiState, ringWindow) { ui, window -> ui.toChromeState(window) }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, initial)
}

/** 非破坏性外置特效暂挂投影：仅作用于运行时展示配置，绝不修改用户持久化偏好。 */
internal fun applyEffectivePreferences(
    displayConfig: MessageDisplayConfig,
    effective: EffectiveEffectPreferences,
): MessageDisplayConfig = displayConfig.copy(
    avatarSurge = displayConfig.avatarSurge && effective.avatarSurge && !effective.suspensions.suspendAvatarSurge,
    messageBubble = displayConfig.messageBubble && effective.messageBubble && !effective.suspensions.suspendMessageBubble,
    userMessageBubblePreference = displayConfig.userMessageBubblePreference,
)

internal fun buildChatScreenShellState(
    models: List<ModelInfo>,
    providers: List<Provider>,
    currentModelId: String,
    assistants: List<Assistant>,
    currentAssistantId: String,
    preferenceSettings: PreferenceSettings,
    effectSettings: EffectSettings,
    userProfile: UserProfile,
    fontSettings: FontSettings,
    chatBackground: ChatBackgroundSettings = ChatBackgroundSettings(),
    nodeBackground: NodeBackground = NodeBackground(),
    sessionId: String?,
    selectedSessionId: String?,
    workspaceId: String = "",
    displayScripts: List<RegexScript>?,
    skinStore: DisplaySkinSnapshotStore,
): ChatScreenShellState {
    val chatModels = models.chatSelectable()
    val currentModel = models.firstOrNull { it.id == currentModelId }
    val modelName = currentModel?.displayName.orEmpty()
    val providerType = providerTypeOf(currentModelId, models, providers)
    val thinking = currentModel?.thinking ?: providerType?.defaultThinking() ?: ThinkingConfig()
    val currentAssistant = assistants.firstOrNull { it.id == currentAssistantId }
    val modelIndex = messageModelIndex(models)
    val displayConfigBase = MessageDisplayConfig(
        hazeState = null,
        markdownEnabled = preferenceSettings.markdown,
        latexEnabled = preferenceSettings.latex,
        htmlEnabled = preferenceSettings.html,
        mermaidEnabled = preferenceSettings.mermaid,
        avatarSurge = effectSettings.avatarSurge,
        userAvatar = preferenceSettings.userAvatar,
        messageBubble = preferenceSettings.messageBubble,
        assistantHeader = preferenceSettings.assistantHeader,
        dateTime = preferenceSettings.dateTime,
        tokenStats = preferenceSettings.tokenStats,
        autoScroll = preferenceSettings.autoScroll,
        pinUserMessage = preferenceSettings.pinUserMessage,
        userName = userProfile.name,
        userAvatarImage = userProfile.avatar,
        assistantName = currentAssistant?.name.orEmpty(),
        assistantAvatarImage = currentAssistant?.avatar.orEmpty(),
        modelName = modelName,
        modelWireName = currentModel?.wireId.orEmpty(),
        modelIndex = modelIndex,
    )
    val skinSessionKey = sessionId ?: skinStore.newChatSessionKey()
    val displaySkin = displaySkinHandle(displayScripts.orEmpty(), skinSessionKey, skinStore)
    val ringModelId = currentModelId
    val ringWindow = TaskModelResolver.chatWindowTokens(models.firstOrNull { it.id == ringModelId })
    val configOwner = SessionConfigOwner(
        sessionId = sessionId ?: selectedSessionId,
        assistantId = currentAssistantId,
        workspaceId = workspaceId,
    )
    return ChatScreenShellState(
        chatModels = chatModels,
        currentModelId = currentModelId,
        modelName = modelName,
        thinking = thinking,
        assistants = assistants,
        currentAssistant = currentAssistant,
        currentAssistantId = currentAssistantId,
        effectSettings = effectSettings,
        fontSettings = fontSettings,
        chatBackground = chatBackground,
        nodeBackground = nodeBackground,
        displayConfigBase = displayConfigBase,
        displaySkin = displaySkin,
        skinReady = displayScripts != null,
        ringWindow = ringWindow,
        configOwner = configOwner,
        userName = userProfile.name,
        persona = userProfile.persona,
    )
}

internal fun createChatScreenShellState(
    host: ChatGenerationHost,
    scope: CoroutineScope,
    displayScripts: ChatDisplayScripts?,
    uiState: StateFlow<ChatUiState>,
): StateFlow<ChatScreenShellState> {
    val initialModels = host.modelRepo.modelsSnapshot()
    val initialAssistants = host.assistantRepo.assistantsSnapshot()
    val initialPref = host.settingsRepo.preferenceSettingsSnapshot()
    val initialEffect = host.settingsRepo.effectSettingsSnapshot()
    val initialProfile = host.settingsRepo.userProfileSnapshot()
    val initialFont = host.settingsRepo.fontSettingsSnapshot()
    val initialBackground = host.settingsRepo.chatBackgroundSettingsSnapshot()
    val initialNodeBackground = host.settingsRepo.nodeBackgroundSnapshot()
    val initialSessionId = uiState.value.sessionId
    val initialScripts = displayScripts?.cachedFor(initialSessionId) ?: if (displayScripts == null) emptyList() else null

    val initial = buildChatScreenShellState(
        models = initialModels,
        providers = emptyList(),
        currentModelId = host.selection.currentModelId.value,
        assistants = initialAssistants,
        currentAssistantId = host.selection.currentAssistantId.value,
        preferenceSettings = initialPref,
        effectSettings = initialEffect,
        userProfile = initialProfile,
        fontSettings = initialFont,
        chatBackground = initialBackground,
        nodeBackground = initialNodeBackground,
        sessionId = initialSessionId,
        selectedSessionId = host.selection.selectedSessionId.value,
        workspaceId = host.selection.currentWorkspaceId.value,
        displayScripts = initialScripts,
        skinStore = host.skinSnapshots,
    )

    val providersFlow: Flow<List<Provider>> = flow {
        emit(emptyList())
        emitAll(host.providerRepo.value.providers)
    }.distinctUntilChanged()

    val modelsSlice = combine(
        host.modelRepo.models.onStart { emit(initialModels) },
        providersFlow,
        host.selection.currentModelId,
    ) { models, providers, currentModelId -> Triple(models, providers, currentModelId) }

    val settingsSlice = combine(
        host.settingsRepo.preferenceSettings.onStart { emit(initialPref) },
        host.settingsRepo.effectSettings.onStart { emit(initialEffect) },
        host.settingsRepo.userProfile.onStart { emit(initialProfile) },
        host.settingsRepo.fontSettings.onStart { emit(initialFont) },
        combine(
            host.settingsRepo.chatBackgroundSettings.onStart { emit(initialBackground) },
            host.settingsRepo.nodeBackground.onStart { emit(initialNodeBackground) },
        ) { localBg, nodeBg -> localBg to nodeBg },
    ) { pref, effect, profile, font, (bg, nodeBg) -> SettingsSlice(pref, effect, profile, font, bg, nodeBg) }

    val sessionIdFlow = uiState.map { it.sessionId }.distinctUntilChanged()
    val scriptsSnapshotFlow: Flow<DisplayScriptSnapshot?> =
        displayScripts?.snapshots?.map<DisplayScriptSnapshot, DisplayScriptSnapshot?> { it }?.onStart { emit(null) }
            ?: flowOf(null)

    val identitySlice = combine(
        host.assistantRepo.assistants.onStart { emit(initialAssistants) },
        host.selection.currentAssistantId,
        sessionIdFlow,
        host.selection.selectedSessionId,
        host.selection.currentWorkspaceId,
    ) { assistants, assistantId, sid, selectedSid, workspaceId ->
        IdentityCore(assistants, assistantId, sid, selectedSid, workspaceId)
    }.combine(scriptsSnapshotFlow) { core, liveSnap ->
        val resolvedScripts = when {
            displayScripts == null -> emptyList()
            liveSnap != null && liveSnap.session == core.sessionId -> liveSnap.scripts
            else -> displayScripts.cachedFor(core.sessionId)
        }
        IdentitySlice(core.assistants, core.assistantId, core.sessionId, core.selectedSessionId, core.workspaceId, resolvedScripts)
    }

    return combine(modelsSlice, settingsSlice, identitySlice) { (models, providers, modelId), settings, identity ->
        buildChatScreenShellState(
            models = models,
            providers = providers,
            currentModelId = modelId,
            assistants = identity.assistants,
            currentAssistantId = identity.assistantId,
            preferenceSettings = settings.pref,
            effectSettings = settings.effect,
            userProfile = settings.profile,
            fontSettings = settings.font,
            chatBackground = settings.background,
            nodeBackground = settings.nodeBackground,
            sessionId = identity.sessionId,
            selectedSessionId = identity.selectedSessionId,
            workspaceId = identity.workspaceId,
            displayScripts = identity.scripts,
            skinStore = host.skinSnapshots,
        )
    }.stateIn(scope, SharingStarted.Eagerly, initial)
}

internal fun bindDisplayMacroEvaluator(
    scope: CoroutineScope,
    evaluator: DisplayMacroEvaluator,
    shellState: StateFlow<ChatScreenShellState>,
    uiState: StateFlow<ChatUiState>,
) {
    fun apply(shell: ChatScreenShellState, ui: ChatUiState) {
        evaluator.update(
            assistantName = shell.currentAssistant?.name.orEmpty(),
            userName = shell.userName,
            persona = shell.persona,
            modelName = shell.modelName,
            chatId = ui.sessionId.orEmpty(),
            messages = ui.messages,
        )
    }
    apply(shellState.value, uiState.value)
    scope.launch(Dispatchers.Main.immediate) {
        combine(shellState, uiState) { shell, ui -> shell to ui }
            .collect { (shell, ui) -> apply(shell, ui) }
    }
}

private data class SettingsSlice(
    val pref: PreferenceSettings,
    val effect: EffectSettings,
    val profile: UserProfile,
    val font: FontSettings,
    val background: ChatBackgroundSettings,
    val nodeBackground: NodeBackground = NodeBackground(),
)

private data class IdentityCore(
    val assistants: List<Assistant>,
    val assistantId: String,
    val sessionId: String?,
    val selectedSessionId: String?,
    val workspaceId: String,
)

private data class IdentitySlice(
    val assistants: List<Assistant>,
    val assistantId: String,
    val sessionId: String?,
    val selectedSessionId: String?,
    val workspaceId: String,
    val scripts: List<RegexScript>?,
)
