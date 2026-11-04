package com.mine.minechat.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.EffectSettings
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.chat.composer.ComposerBindings
import com.mine.minechat.feature.chat.voice.VoiceInputWiring
import com.mine.minechat.feature.chat.composer.ContextRingData
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import dev.chrisbanes.haze.HazeState

/**
 * [ChatScreen] 薄壳的装配车间：
 * 展示三合一（[rememberChatDisplayBundles]）、输入栏捆绑包（[buildComposerBindings]）、
 * 提示条（[rememberChatSnackbar]）三处装配整体迁出壳层；壳只留收集与接线。
 */
internal class ChatDisplayBundles(
    val displayConfig: MessageDisplayConfig,
    val macroEvaluator: DisplayMacroEvaluator,
    val currentAssistant: Assistant?,
    val currentAssistantId: String,
)

/**
 * 展示三合一装配：消息渲染配置 + 显示宏上下文 + 当前助手。
 * 自收仅渲染配置消费的四条流（preference / userProfile / assistants / currentAssistantId），
 * 薄壳零派生留守；[models] + [currentModelId] 由壳层传入（模型选择弹层同源消费，**单一收集点**不重复订阅）。
 * DisplayMacroEvaluator 为**身份稳定的单实例**（remember 跨重组保身份）作气泡换肤 remember 键，
 * 每次重组刷新上下文（身份不变 → 不扰动全列，见 DisplayMacroEvaluator KDoc）；
 * 构造顺序与原薄壳逐字一致：先建 displayConfig（含 modelName 派生），再以 displayConfig.modelName 更新宏上下文。
 */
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
        // 首帧同步快照：重进首帧若以默认值起步，mermaid/richHtml 两门默认关 ⇒ 富路由
        // 先判「开关关」把 html/mermaid 围栏闪成一帧源码卡、约 36ms 后 DataStore 真值到位才翻快照卡
        //（真机取证 RichRepro 路由双判 3/3 复现；见 core:datastore PreferenceMirror）
        initialValue = remember { settingsRepository.preferenceSettingsSnapshot() },
    )
    val userProfile by settingsRepository.userProfile.collectAsStateWithLifecycle(
        // 首帧同步快照：用户消息头头像与共享元素两端同源，用默认值起步会在首帧闪
        // 「Mine」的兜底首字母（见 core:datastore ProfileMirror）
        initialValue = remember { settingsRepository.userProfileSnapshot() },
    )
    val assistants by assistantRepo.assistants.collectAsStateWithLifecycle(
        // 首帧同步快照：冷启首组合宏指纹的助手名分量不闪空表（否则与皮快照
        // 条目指纹错配 ⇒ L2 未命中 ⇒ 开场白原文先上屏一帧，真机 4 次冷启 1 次漏定罪）——对齐上方
        // preferenceSettings/userProfile 同病先例
        initialValue = remember { assistantRepo.assistantsSnapshot() },
    )
    val currentAssistantId by selection.currentAssistantId.collectAsStateWithLifecycle()
    val currentAssistant = assistants.firstOrNull { it.id == currentAssistantId }
    val currentModel = models.firstOrNull { it.id == currentModelId }
    // 消息列表渲染配置：把渲染 / 展示开关 + 身份（用户 / 助手 / 模型）一次性打包，替代逐项透传。
    // ⚠ 必须 remember（2026-11-01）：本函数跟着流式 delta 每帧重组，而 config 是列表/气泡的入参——
    // 每次新建实例会让跳过失效（未登记稳定前 `===` 必不等；即便登记了稳定，也白白多付一次 equals）。
    // 键 = 全部取值来源的原子量（primitive/String/枚举）；不含整个 Settings 对象（避免每帧深比较）。
    val displayConfig = remember(
        effectSettings.glassBlur,
        hazeState,
        preferenceSettings.markdown,
        preferenceSettings.latex,
        preferenceSettings.html,
        preferenceSettings.mermaid,
        preferenceSettings.richHtml,
        effectSettings.avatarSurge,
        preferenceSettings.userAvatar,
        preferenceSettings.messageBubble,
        preferenceSettings.assistantHeader,
        preferenceSettings.dateTime,
        preferenceSettings.tokenStats,
        preferenceSettings.foldThinking,
        userProfile.name,
        userProfile.avatar,
        currentAssistant?.name,
        currentAssistant?.avatar,
        currentModel?.displayName,
    ) {
        MessageDisplayConfig(
            glassBlur = effectSettings.glassBlur,
            hazeState = hazeState,
            markdownEnabled = preferenceSettings.markdown,
            latexEnabled = preferenceSettings.latex,
            htmlEnabled = preferenceSettings.html,
            // 富内容渲染两门
            mermaidEnabled = preferenceSettings.mermaid,
            richHtmlEnabled = preferenceSettings.richHtml,
            avatarSurge = effectSettings.avatarSurge,
            userAvatar = preferenceSettings.userAvatar,
            messageBubble = preferenceSettings.messageBubble,
            assistantHeader = preferenceSettings.assistantHeader,
            dateTime = preferenceSettings.dateTime,
            tokenStats = preferenceSettings.tokenStats,
            autoCollapseThinking = preferenceSettings.foldThinking,
            userName = userProfile.name,
            userAvatarImage = userProfile.avatar,
            assistantName = currentAssistant?.name.orEmpty(),
            assistantAvatarImage = currentAssistant?.avatar.orEmpty(),
            modelName = currentModel?.displayName.orEmpty(),
        )
    }
    // 显示端正则的宏上下文（ST engine.js:444/:460 substituteParams 等价）：身份稳定的单实例
    // 作气泡换肤 remember 键；每次重组刷新上下文（身份不变 → 不扰动全列，见 DisplayMacroEvaluator KDoc）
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

/**
 * [ComposerBindings] 一次性装配（纯推导，无组合期读取故非 @Composable）：
 * 字段取值自原 [ChatScreen] → ChatScaffoldContent 调用点实参**逐字平移**；
 * [notifyGate] = 首次点发送时申请通知权限的门（见 rememberChatNotificationGate KDoc），发送前先过闸。
 */
internal fun buildComposerBindings(
    viewModel: ChatViewModel,
    notifyGate: () -> Unit,
    modelName: String,
    /** 当前模型的思考配置（模型页拥有；聊天面板只读展示）。 */
    thinking: com.mine.minechat.core.model.ThinkingConfig,
    /** 发送按钮上下文环（最后一轮 usage + 生效窗口；null = 不画）。 */
    contextRing: ContextRingData?,
    hazeState: HazeState,
    effectSettings: EffectSettings,
    currentAssistantId: String,
    onModelClick: () -> Unit,
    onHomeClick: () -> Unit,
    onTavernBindingClick: (String) -> Unit,
    /** 工具页内容（配置弹窗内左滑进；app 薄壳注入，见 [ComposerBindings.sessionToolsContent]）。 */
    sessionToolsContent: @Composable (Int, SessionConfig?) -> Unit,
    /** 会话记忆页内容（app 薄壳注入）。 */
    sessionMemoryPage: @Composable (onBack: () -> Unit, onOpenFile: (String, String, MemoryCategory) -> Unit) -> Unit,
    /** 记忆文件编辑页内容（app 薄壳注入；参数 = 文件名 / 类别 / 会话 id / 返回）。 */
    sessionMemoryEditPage: @Composable (String, MemoryCategory, String, () -> Unit) -> Unit,
    /** 压缩模型候选。 */
    compressModels: List<ModelInfo>,
    onOpenSubagent: (String) -> Unit,
    /** 语音输入接线（长按胶囊录音 → 松手识别 → 回填草稿）。 */
    voice: VoiceInputWiring,
    /** 有可撤回的插话 = 输入区按钮显示「↓ 取消插话」。 */
    steerUndoable: Boolean = false,
): ComposerBindings = ComposerBindings(
    modelName = modelName,
    hazeState = hazeState,
    glassBlur = effectSettings.glassBlur,
    messageAnimation = effectSettings.messageAnimation,
    thinking = thinking,
    contextRing = contextRing,
    onSendClick = {
        notifyGate()
        viewModel.onSendClick()
    },
    onSteerClick = viewModel::onSteerClick,
    onUndoSteer = viewModel::onUndoSteer,
    steerUndoable = steerUndoable,
    onQueueNextTurn = viewModel::onQueueNextTurn,
    onCancelGenerate = viewModel::onCancelGenerate,
    onPillDoubleClick = onHomeClick,
    // 长按 = 语音输入起（按满 500ms 即开录），松手 = 停录并识别（见 ShortDoubleTapGestureLayer.onLongPressEnd）
    onPillLongClick = voice.onLongPressStart,
    onPillLongPressEnd = voice.onLongPressEnd,
    voiceState = voice.state,
    pillAmplitude = voice.amplitude,
    onDraftChange = viewModel::onDraftChange,
    onAddAttachments = viewModel::onAddAttachments,
    onLargePaste = viewModel::onAddPastedText,
    onRemoveAttachment = viewModel::onRemoveAttachment,
    onModelClick = onModelClick,
    onThinkingLevelSelect = viewModel::onThinkingLevelSelect,
    onCompressParamsChange = viewModel::onCompressParamsChange,
    onSamplingChange = viewModel::onSamplingChange,
    onCompressModelChange = viewModel::onCompressModelChange,
    compressModels = compressModels,
    onCompressNow = viewModel::onCompressNow,
    onBindingClick = { onTavernBindingClick(currentAssistantId) },
    sessionToolsContent = sessionToolsContent,
    sessionMemoryPage = sessionMemoryPage,
    sessionMemoryEditPage = sessionMemoryEditPage,
    onOpenSubagent = onOpenSubagent,
)

/**
 * 提示条事件接线（宿主 = app 根层 `AppSnackbarRoot` 的唯一一处，本页只负责发条）：
 * 抢占式 AppSnackbar（新提示立即顶掉旧条；绿条 3s 自消、红条留到点叉，固定条不被顶掉——
 * 存活策略见 `AppSnackbarEntry.shouldAutoDismiss`），报错/轻提示两路事件分流语义——
 * errorEvents 走 [AppSnackbarType.Error]（红条），noticeEvents 走默认 [AppSnackbarType.Success]（绿条）。
 * ④ B批拆包自 [ChatScreen]；全局单宿主化后本函数不再向下传状态。
 */
@Composable
internal fun rememberChatSnackbar(viewModel: ChatViewModel): AppSnackbarState {
    val snackbarState = rememberAppSnackbarState()
    LaunchedEffect(viewModel) {
        viewModel.errorEvents.collect { snackbarState.show(it, AppSnackbarType.Error) }
    }
    LaunchedEffect(viewModel) {
        viewModel.noticeEvents.collect { snackbarState.show(it) }
    }
    return snackbarState
}
