package com.mine.mio.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.feature.chat.notify.ChatRunNotificationRouter
import com.mine.mio.feature.chat.notify.VisibleSessionPromptHost
import org.koin.core.context.GlobalContext
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.RunMode
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.chat.composer.ComposerBindings
import com.mine.mio.feature.chat.composer.PermissionControls
import com.mine.mio.feature.chat.navigation.SessionConfigTarget
import com.mine.mio.feature.chat.voice.VoiceInputWiring
import com.mine.mio.feature.chat.composer.ContextRingData
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.messageModelIndex
import dev.chrisbanes.haze.HazeState
import org.koin.compose.koinInject
import androidx.compose.runtime.key

// ChatScreen 薄壳的装配车间：展示三合一（rememberChatDisplayBundles）、输入栏捆绑包（buildComposerBindings）、
// 提示条（rememberChatSnackbar）三处装配整体迁出壳层；壳只留收集与接线。
internal class ChatDisplayBundles(
    val displayConfig: MessageDisplayConfig,
    val macroEvaluator: DisplayMacroEvaluator,
    val currentAssistant: Assistant?,
    val currentAssistantId: String,
)

@Composable
internal fun rememberSessionConfig(owner: SessionConfigOwner): SessionConfig? = key(owner) {
    val access: SessionConfigAccess = koinInject()
    val config = remember(access, owner) { access.observe(owner) }
    config.collectAsStateWithLifecycle(initialValue = null).value
}

// 展示三合一装配：消息渲染配置 + 显示宏上下文 + 当前助手。自收仅渲染配置消费的四条流，
// models + currentModelId 由壳层传入（单一收集点不重复订阅）；DisplayMacroEvaluator 为身份稳定
// 单实例作气泡换肤 remember 键，每次重组刷新上下文（身份不变 → 不扰动全列）。
@Composable
internal fun rememberChatDisplayBundles(
    settingsRepository: SettingsRepository,
    assistantRepo: AssistantRepository,
    selection: ChatSelection,
    hazeState: HazeState,
    effectSettings: EffectSettings,
    uiState: ChatUiState,
    models: List<ModelInfo>,
    currentModelId: String,
): ChatDisplayBundles {
    val preferenceSettings by settingsRepository.preferenceSettings.collectAsStateWithLifecycle(
        // 首帧同步快照：默认值起步会把 html/mermaid 围栏闪成一帧源码卡、真值到位才翻快照卡
        initialValue = remember { settingsRepository.preferenceSettingsSnapshot() },
    )
    val userProfile by settingsRepository.userProfile.collectAsStateWithLifecycle(
        // 首帧同步快照：用户消息头头像与共享元素同源，默认值起步会闪「Mine」兜底首字母
        initialValue = remember { settingsRepository.userProfileSnapshot() },
    )
    val assistants by assistantRepo.assistants.collectAsStateWithLifecycle(
        // 首帧同步快照：冷启首组合宏指纹的助手名分量不闪空表（否则与皮快照条目指纹错配 ⇒ 开场白原文先上屏一帧）
        initialValue = remember { assistantRepo.assistantsSnapshot() },
    )
    val currentAssistantId by selection.currentAssistantId.collectAsStateWithLifecycle()
    val currentAssistant = assistants.firstOrNull { it.id == currentAssistantId }
    val currentModel = models.firstOrNull { it.id == currentModelId }
    // 消息头按条取模型：键 = 库主键（message.modelId 落的就是它），历史气泡因此恒显示「当时那轮」的
    // 图标与名称，切模型只影响之后的新消息。只随模型表重建（messages 每帧换实例，绝不拿它当键）。
    val modelIndex = remember(models) { messageModelIndex(models) }
    // 消息列表渲染配置：渲染/展示开关 + 身份（用户/助手/模型）一次性打包，替代逐项透传。
    // 必须 remember：本函数跟流式 delta 每帧重组，config 每次新建实例会让列表/气泡跳过失效。
    // 键 = 全部取值来源的原子量（primitive/String/枚举），不含整个 Settings 对象（避免每帧深比较）。
    // ⚠ modelIndex / modelWireName 是「当前模型」的键，不是「内容」的键：切模型必须让 config 换新，
    // 但历史气泡的图标由各自 modelId 查表得到 ⇒ 换新也不会改写它们。
    val displayConfig = remember(
        hazeState,
        preferenceSettings.markdown,
        preferenceSettings.latex,
        preferenceSettings.html,
        preferenceSettings.mermaid,
        effectSettings.avatarSurge,
        preferenceSettings.userAvatar,
        preferenceSettings.messageBubble,
        preferenceSettings.assistantHeader,
        preferenceSettings.dateTime,
        preferenceSettings.tokenStats,
        preferenceSettings.autoScroll,
        preferenceSettings.pinUserMessage,
        userProfile.name,
        userProfile.avatar,
        currentAssistant?.name,
        currentAssistant?.avatar,
        currentModel?.displayName,
        currentModel?.wireId,
        modelIndex,
    ) {
        MessageDisplayConfig(
            hazeState = hazeState,
            markdownEnabled = preferenceSettings.markdown,
            latexEnabled = preferenceSettings.latex,
            htmlEnabled = preferenceSettings.html,
            // 富内容渲染两门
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
            modelName = currentModel?.displayName.orEmpty(),
            modelWireName = currentModel?.wireId.orEmpty(),
            modelIndex = modelIndex,
        )
    }
    // 显示端正则的宏上下文（ST substituteParams 等价）：身份稳定单实例作气泡换肤 remember 键；每次重组刷新上下文
    val macroEvaluator = remember { DisplayMacroEvaluator() }
    macroEvaluator.update(
        assistantName = currentAssistant?.name.orEmpty(),
        userName = userProfile.name,
        persona = userProfile.persona,
        modelName = displayConfig.modelName,
        chatId = uiState.sessionId.orEmpty(),
        messages = uiState.messages,
    )
    return ChatDisplayBundles(displayConfig, macroEvaluator, currentAssistant, currentAssistantId)
}

// ComposerBindings 记忆化装配：流式每帧重组期间，只要输入栏依赖的原子量与回调键未变，
// 直接复用同一实例，使 ComposerBar / ChatTopBar 跳过无效重组。
@Composable
internal fun rememberComposerBindings(
    viewModel: ChatViewModel,
    notifyGate: () -> Unit,
    modelName: String,
    permissions: PermissionControls?,
    thinking: com.mine.mio.core.model.ThinkingConfig,
    contextRing: ContextRingData?,
    hazeState: HazeState,
    effectSettings: EffectSettings,
    sessionId: String,
    onHomeClick: () -> Unit,
    chatModels: List<ModelInfo>,
    currentModelId: String,
    onModelSelect: (String) -> Unit,
    onOpenSessionConfig: (SessionConfigTarget, SessionConfig?) -> Unit,
    onOpenSessionMemory: (String) -> Unit,
    onOpenSessionAutomation: ((String) -> Unit)?,
    voice: VoiceInputWiring,
    onRunModeSelect: (RunMode) -> Unit,
    slashCommands: List<com.mine.mio.core.domain.command.SlashCommand> = emptyList(),
    onSlashCommandClick: (com.mine.mio.core.domain.command.SlashCommand, String) -> Unit = { _, _ -> },
): ComposerBindings = remember(
    viewModel, notifyGate, modelName, permissions, thinking, contextRing, hazeState,
    effectSettings.surfaceStyleMode, effectSettings.messageAnimation, sessionId, onHomeClick,
    chatModels, currentModelId, onModelSelect, onOpenSessionConfig, onOpenSessionMemory,
    onOpenSessionAutomation, voice, onRunModeSelect, slashCommands, onSlashCommandClick,
) {
    ComposerBindings(
        modelName = modelName,
        permissions = permissions,
        hazeState = hazeState,
        surfaceStyleMode = effectSettings.surfaceStyleMode,
        messageAnimation = effectSettings.messageAnimation,
        thinking = thinking,
        contextRing = contextRing,
        onSendClick = {
            notifyGate()
            viewModel.onSendClick()
        },
        onCancelGenerate = viewModel::onCancelGenerate,
        onCompressNow = { viewModel.onCompressNow(sessionId.ifBlank { null }) },
        onPillDoubleClick = onHomeClick,
        onPillLongClick = voice.onLongPressStart,
        onPillLongPressEnd = voice.onLongPressEnd,
        voiceState = voice.state,
        pillAmplitude = voice.amplitude,
        onDraftChange = viewModel::onDraftChange,
        onAddAttachments = viewModel::onAddAttachments,
        onLargePaste = viewModel::onAddPastedText,
        onRemoveAttachment = viewModel::onRemoveAttachment,
        sessionId = sessionId,
        chatModels = chatModels,
        currentModelId = currentModelId,
        onModelSelect = onModelSelect,
        onThinkingLevelSelect = viewModel::onThinkingLevelSelect,
        onRunModeSelect = onRunModeSelect,
        onOpenSessionConfig = onOpenSessionConfig,
        onOpenSessionMemory = onOpenSessionMemory,
        onOpenSessionAutomation = onOpenSessionAutomation,
        slashCommands = slashCommands,
        onSlashCommandClick = onSlashCommandClick,
    )
}

// 提示条事件接线（宿主 = app 根层 AppSnackbarRoot 的唯一一处，本页只负责发条）：抢占式 AppSnackbar
// （新提示立即顶掉旧条）；errorEvents 走红条（Error），noticeEvents 走绿条（Success）。
// 同时仅在栈顶前台期间向 ChatRunNotificationRouter 登记当前可见会话，用于主线程同步决定走 Snackbar 还是系统通知。
@Composable
internal fun rememberChatSnackbar(
    viewModel: ChatViewModel,
    sessionId: String?,
): AppSnackbarState {
    val router = remember { GlobalContext.getOrNull()?.getOrNull<ChatRunNotificationRouter>() }
    val snackbarState = rememberAppSnackbarState()
    val isForeground = LocalNavForeground.current
    val currentSessionId by rememberUpdatedState(sessionId)
    val currentSnackbar by rememberUpdatedState(snackbarState)
    DisposableEffect(router, isForeground) {
        if (router != null && isForeground) {
            val host = object : VisibleSessionPromptHost {
                override val sessionId: String? get() = currentSessionId
                override fun showError(message: String): Boolean {
                    currentSnackbar.show(message, AppSnackbarType.Error)
                    return true
                }
            }
            router.attachHost(host)
            onDispose { router.detachHost(host) }
        } else {
            onDispose { }
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.errorEvents.collect { snackbarState.show(it, AppSnackbarType.Error) }
    }
    LaunchedEffect(viewModel) {
        viewModel.noticeEvents.collect { snackbarState.show(it, AppSnackbarType.Success) }
    }
    return snackbarState
}
