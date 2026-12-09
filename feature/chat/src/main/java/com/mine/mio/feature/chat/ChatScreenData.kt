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
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.chat.composer.ComposerBindings
import com.mine.mio.feature.chat.composer.PermissionControls
import com.mine.mio.feature.chat.navigation.SessionConfigTarget
import com.mine.mio.feature.chat.voice.VoiceInputWiring
import com.mine.mio.feature.chat.composer.ContextRingData
import dev.chrisbanes.haze.HazeState
import org.koin.compose.koinInject
import androidx.compose.runtime.key

// ChatScreen 薄壳的纯 UI 接线工具：会话配置订阅、输入栏捆绑包（rememberComposerBindings）与提示条（rememberChatSnackbar）。
@Composable
internal fun rememberSessionConfig(owner: SessionConfigOwner): SessionConfig? = key(owner) {
    val access: SessionConfigAccess = koinInject()
    val config = remember(access, owner) { access.observe(owner) }
    config.collectAsStateWithLifecycle(initialValue = null).value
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
    assistants: List<Assistant> = emptyList(),
    currentAssistant: Assistant? = null,
    onMountAssistant: (String?) -> Unit = {},
    onHomeClick: () -> Unit,
    chatModels: List<ModelInfo>,
    currentModelId: String,
    onModelSelect: (String) -> Unit,
    onOpenSessionConfig: (SessionConfigTarget, SessionConfig?) -> Unit,
    onOpenSessionMemory: (String) -> Unit,
    onOpenSessionAutomation: ((String) -> Unit)?,
    voice: VoiceInputWiring,
    slashCommands: List<com.mine.mio.core.domain.command.SlashCommand> = emptyList(),
    onSlashCommandClick: (com.mine.mio.core.domain.command.SlashCommand, String) -> Unit = { _, _ -> },
): ComposerBindings = remember(
    viewModel, notifyGate, modelName, permissions, thinking, contextRing, hazeState,
    effectSettings.surfaceStyleMode, effectSettings.messageAnimation, sessionId,
    assistants, currentAssistant, onMountAssistant, onHomeClick,
    chatModels, currentModelId, onModelSelect, onOpenSessionConfig, onOpenSessionMemory,
    onOpenSessionAutomation, voice, slashCommands, onSlashCommandClick,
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
        assistants = assistants,
        currentAssistant = currentAssistant,
        onMountAssistant = onMountAssistant,
        chatModels = chatModels,
        currentModelId = currentModelId,
        onModelSelect = onModelSelect,
        onThinkingLevelSelect = viewModel::onThinkingLevelSelect,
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
