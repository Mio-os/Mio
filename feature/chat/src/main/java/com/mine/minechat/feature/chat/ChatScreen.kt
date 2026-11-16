package com.mine.minechat.feature.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.editor.source.LocalEditorSessions
import com.mine.minechat.core.editor.source.EditorSessionRegistry
import com.mine.minechat.feature.chat.message.MessageTextEditorSource
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.task.TaskModelResolver
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.core.model.chatSelectable
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.providerTypeOf
import com.mine.minechat.feature.chat.component.ChatScaffoldContent
import com.mine.minechat.feature.chat.component.LocalFlowRuns
import com.mine.minechat.feature.chat.component.LocalFlowTranscriptDisplay
import com.mine.minechat.feature.chat.component.rememberSessionFlowRuns
import com.mine.minechat.feature.chat.component.ChatScreenFrame
import com.mine.minechat.feature.chat.composer.ChatPermissions
import com.mine.minechat.feature.chat.composer.ContextRingData
import com.mine.minechat.feature.chat.composer.ComposerTaskBar
import com.mine.minechat.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.minechat.feature.chat.message.displaySkinHandle
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichContentActivator
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichContentCoordinator
import com.mine.minechat.feature.chat.navigation.SessionConfigRoute
import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.feature.chat.composer.SessionConfigViewModel
import com.mine.minechat.feature.chat.voice.LocalTtsPlayback
import com.mine.minechat.feature.chat.voice.rememberVoiceInputWiring
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichStreamingMessageId
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentActivationLayer
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.minechat.feature.chat.notify.rememberChatNotificationGate
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

// 聊天页薄壳：本壳只留 DI 收集与接线；展示三合一/输入栏捆绑包/提示条装配在 ChatScreenData.kt，
// 抽屉宿主框 ChatScreenFrame 包内容骨架 ChatScaffoldContent；含 Shell 审批卡挂载。
@Composable
fun ChatScreen(
    viewModel: ChatViewModel = koinViewModel(),
    selection: ChatSelection = koinInject(),
    modelRepo: ModelRepository = koinInject(),
    providerRepo: ProviderRepository = koinInject(),
    assistantRepo: AssistantRepository = koinInject(),
    settingsRepository: SettingsRepository = koinInject(),
    chatDisplayScripts: ChatDisplayScripts = koinInject(),
    // 双击输入栏居中胶囊 → 主页（app 壳接线到 home feature 路由，红线：chat 不认识别家路由）
    onHomeClick: () -> Unit = {},
    // 配置盒整页路由（app 壳接线到本 feature 路由 SessionConfigRoute）；第二参 = 生效快照（配置子页首帧兜底）
    onOpenSessionConfig: (SessionConfigRoute, SessionConfig?) -> Unit = { _, _ -> },
    // 会话记忆整页路由（app 壳接线到 memory feature 路由；参数 = 会话 id）
    onOpenSessionMemory: (String) -> Unit = {},
    onOpenSessionAutomation: ((String) -> Unit)? = null,
    // 点子代理行 → 子代理会话页（app 壳接线到本 feature 路由，同 chat 家族）
    onOpenSubagent: (String) -> Unit = {},
    // 消息「编辑」→ 全屏编辑器。参数 = 消息 id + 预填文本；
    // 传了就直接跳编辑器，不传退回内置小弹窗（其它宿主不受影响）。
    // 消息「编辑」→ 全屏编辑器。本页自己注册编辑源（写口 = 本页 VM），
    // 只向 app 要一个「压这条编辑路由」的函数（app 侧 = backStack.add(TextEditorRoute(it))）。
    // 两个都传才启用；否则退回内置小弹窗。
    onPushTextEditorRoute: ((String) -> Unit)? = null,
    // 子代理页的切会话和新建由入口页接管。
    onSessionSelect: ((String) -> Unit)? = null,
    onNewChatClick: (() -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // 进程级接线（定时唤醒/事件喂回）懒启动：首个聊天页进场才构造宿主整张图，冷启动不再付。
    LaunchedEffect(Unit) { ChatWiring.ensureStarted() }
    // 首帧同步快照：冷启宏指纹的模型名分量不闪空
    val models by modelRepo.models.collectAsStateWithLifecycle(initialValue = remember { modelRepo.modelsSnapshot() })
    val providers by providerRepo.providers.collectAsStateWithLifecycle(initialValue = emptyList())
    val currentModelId by selection.currentModelId.collectAsStateWithLifecycle()
    // 显示端正则脚本（方案 B 临时换肤）：任一绑定脚本编辑/增删/启停 → Room Flow 重发射 → 列表即时重组
    val displayScripts by chatDisplayScripts.scripts.collectAsStateWithLifecycle(initialValue = emptyList())
    // 换肤上下文柄（快照层）：脚本表 + 全值指纹 + 快照仓 + 会话键；指纹是持久值 ⇒ Home 往返/重启命中缓存。
    // 新聊天虚拟期（sessionId=null）用合成键 newchat 落盘：开场白皮肤冷启动不闪原文。
    val skinStore: DisplaySkinSnapshotStore = koinInject()
    val displaySkin = remember(displayScripts, uiState.sessionId, skinStore) {
        displaySkinHandle(displayScripts, uiState.sessionId ?: DisplaySkinSnapshotStore.NEW_CHAT_SESSION_KEY, skinStore)
    }
    val effectSettings by settingsRepository.effectSettings.collectAsStateWithLifecycle(
        // 首帧同步快照：重进首帧若以默认值起步，毛玻璃/涌动/侧边栏模式会闪一帧默认态再翻真值
        initialValue = remember { settingsRepository.effectSettingsSnapshot() },
    )
    // 毛玻璃采样源：标在独立背景层 AssistantBackground 上（[ChatScreenFrame] 内），供输入框 / 气泡的 hazeBlur 采样
    val hazeState = rememberHazeState()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val pushSidebar = effectSettings.sidebarMode == SidebarMode.Push
    val scope = rememberCoroutineScope()
    // 消息「编辑」→ 全屏编辑器：本页注册编辑源（写口 = 本页 VM 的 onEditMessage），
    // app 只负责把路由压栈。app 未接线时保持 null ⇒ 消息面板退回内置小弹窗。
    val editorSessions = LocalEditorSessions.current
    val expandEditCallback: ((String, String) -> Unit)? =
        if (onPushTextEditorRoute != null && editorSessions != null) {
            { messageId, initialText ->
                val sessionId = "message:$messageId"
                editorSessions.register(
                    sessionId = sessionId,
                    source = MessageTextEditorSource(
                        initialText = initialText,
                        onCommit = { text -> viewModel.onEditMessage(messageId, text) },
                        title = null,
                    ),
                )
                onPushTextEditorRoute.invoke(sessionId)
            }
        } else {
            null
        }
    // 通知接线：维护「聊天页在屏」+ 首次点发送时申请通知权限
    val notifyGate = rememberChatNotificationGate(viewModel.notifier)
    // 输入栏胶囊显示名（唯一口径 ModelInfo.displayName：无名回退 wire 名）；id 是库主键（UUID）不可读
    val modelName = models.firstOrNull { it.id == currentModelId }?.displayName.orEmpty()
    // 当前生效协议：currentModelId → 模型 → 提供商 → 类型（与请求侧/助手思考子页同一解析口径）；null = 未选或已删 ⇒ 配置区按 OpenAI 兜底
    val providerType = providerTypeOf(currentModelId, models, providers)
    // 思考是模型资源属性：当前模型没配 = 跟随协议默认；面板显示并可弹窗快捷切档（写回模型）。
    val thinking = models.firstOrNull { it.id == currentModelId }?.thinking
        ?: providerType?.defaultThinking()
        ?: com.mine.minechat.core.model.ThinkingConfig()
    // 展示三合一（渲染配置/宏上下文/当前助手）+ 提示条 + 输入栏捆绑包
    val bundles = rememberChatDisplayBundles(settingsRepository, assistantRepo, selection, hazeState,
        effectSettings, uiState, models, currentModelId)
    // 发送按钮上下文环：分母 = 当前生效聊天模型窗口（默认 262000）；分子 = 当前链最后一条
    // 带「最后一轮 usage」的助手消息（不是任务累计）。窗口未知 → 不画。
    val ringWindow = TaskModelResolver.chatWindowTokens(
        models.firstOrNull { it.id == currentModelId.ifBlank { bundles.currentAssistant?.modelId.orEmpty() } },
    )
    val ringUsage = uiState.messages.lastOrNull { it.role == ChatRole.Assistant && it.lastUsage != null }?.lastUsage
    val contextRing = if (ringWindow > 0) {
        ContextRingData(
            inputTokens = ringUsage?.promptTokens ?: 0,
            outputTokens = ringUsage?.completionTokens ?: 0,
            windowTokens = ringWindow,
        )
    } else {
        null
    }
    // 提示条：错误/通知只负责发条，宿主在 app 根层 AppSnackbarRoot（导航容器之外的唯一一处）——本页不往下传
    val snackbarState = rememberChatSnackbar(viewModel)

    // 语音输入：长按胶囊录音 → 松手识别 → 追加进草稿（权限闸在 wiring 里，见其 KDoc）
    val voiceWiring = rememberVoiceInputWiring(
        controller = viewModel.voiceInput,
        snackbar = snackbarState,
        onResult = viewModel::onVoiceResult,
    )

    val selectedSessionId by selection.selectedSessionId.collectAsStateWithLifecycle()
    val configOwner = SessionConfigOwner(uiState.sessionId ?: selectedSessionId, bundles.currentAssistantId)
    val effectiveConfig = rememberSessionConfig(configOwner)
    val configViewModel: SessionConfigViewModel = koinViewModel()
    val composer = buildComposerBindings(viewModel, notifyGate, modelName, thinking, contextRing, hazeState,
        effectSettings, configOwner.sessionId.orEmpty(), onHomeClick,
        models.chatSelectable(), currentModelId,
        viewModel::onModelSelect,
        { target, config -> onOpenSessionConfig(SessionConfigRoute(target, configOwner), config) },
        onOpenSessionMemory, onOpenSessionAutomation, voiceWiring,
        onRunModeSelect = { configViewModel.selectRunMode(configOwner, it) })

    // 侧边栏打开时返回键优先关抽屉，避免落到返回栈把根页 Chat pop 掉退出 App。
    // 栈顶门：push 配置子页转场期间若抽屉开着，以 LocalNavForeground 加门，非栈顶时禁用。
    BackHandler(enabled = drawerState.isOpen && LocalNavForeground.current) { scope.launch { drawerState.close() } }

    // 抽屉打开（菜单钮或左缘手势）即收键盘：侧边栏是导航面，不该压在键盘底下继续显示；
    // 输入框焦点保留（不 clearFocus），关抽屉后点输入框照常唤起。
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(drawerState) {
        snapshotFlow { drawerState.targetValue }.collect { target ->
            if (target == DrawerValue.Open) keyboard?.hide()
        }
    }

    // ===== 富内容宿主穿线：协调器 + 激活器两个 Local 盖住整棵会话树（不捅穿五层参数链） =====
    val richHost: RichContentHost = koinInject()
    val richColorScheme = MaterialTheme.colorScheme
    val richDark = isSystemInDarkTheme()
    LaunchedEffect(richColorScheme, richDark) { richHost.updateTheme(richDark, richColorScheme) }
    // 首渲成型信号：生成中的末尾消息 id——流式期富内容卡挂起首渲，Done 后一次性渲完整块。
    val richStreamingMessageId = if (uiState.generating) uiState.messages.lastOrNull()?.id else null
    // 消息朗读错误 → 全局提示条（一次性，消费后清空）——与语音输入同一通道
    val ttsState by viewModel.ttsPlayback.state.collectAsStateWithLifecycle()
    LaunchedEffect(ttsState.error) {
        ttsState.error?.let {
            snackbarState.show(it, AppSnackbarType.Error)
            viewModel.ttsPlayback.clearError()
        }
    }
    val flowRuns = rememberSessionFlowRuns(uiState.sessionId)
    val permissions = ChatPermissions(uiState.sessionId.orEmpty(), enabled = onSessionSelect == null)
    CompositionLocalProvider(
        LocalFlowRuns provides flowRuns,
        LocalFlowTranscriptDisplay provides bundles.displayConfig,
        LocalRichContentCoordinator provides richHost.coordinator,
        LocalRichContentActivator provides richHost::requestActivation,
        LocalRichStreamingMessageId provides richStreamingMessageId,
        LocalTtsPlayback provides viewModel.ttsPlayback,
    ) {
        ChatScreenFrame(
            currentAssistant = bundles.currentAssistant, hazeState = hazeState,
            drawerState = drawerState, pushSidebar = pushSidebar,
            onSessionClick = { id ->
                // 走 VM 入口而非直连 selection：切会话继续生成，入口统一收在宿主（重载/顶栏刷新由宿主收集器驱动）
                if (onSessionSelect != null) onSessionSelect(id) else viewModel.onSessionSelect(id)
                scope.launch { drawerState.close() }
            },
        ) {
            ChatScaffoldContent(
                uiState = uiState, composer = composer.copy(permissions = permissions),
                effectiveConfig = effectiveConfig,
                displayConfig = bundles.displayConfig, skin = displaySkin,
                macroEvaluator = bundles.macroEvaluator, savedScroll = viewModel.sessionScrolls,
                onMenuClick = { scope.launch { drawerState.open() } },
                onNewChatClick = onNewChatClick ?: viewModel::onNewChat, onRegenerate = viewModel::onRegenerate,
                onSwipeVersion = viewModel::onSwipeVersion, onDeleteMessage = viewModel::onDeleteMessage,
                onEditMessage = viewModel::onEditMessage,
                onExpandEdit = expandEditCallback,
                onLoadOlder = viewModel::onLoadOlder,
                // 顶栏布局（设置·布局·主页面）：简洁 = 悬浮圆按钮 / 普通 = 标题顶栏
                chatHeaderStyle = effectSettings.chatHeaderStyle,
                // 后台中心子代理弹窗点行 → 进子代理会话页（app 壳接线；原配置区入口已退役）
                onOpenSubagent = onOpenSubagent,
                taskBar = {
                    uiState.sessionId?.takeIf { it.isNotBlank() }?.let { sid ->
                        ComposerTaskBar(sid, viewModel, canPromote = uiState.flowNode == null)
                    }
                },
            )
        }
    }

    // 模型提问卡（#72 M4）：QuestionBus pending 队首弹窗，作答回落 bus resolve
    AskUserMount()

    // A2UI 卡片交互挂载点（M2）：总线 action → 程序化一轮（EXTERNAL；生成中内核排队）
    A2uiActionMount(onSubmit = viewModel::onA2uiAction)

    // 富内容激活层：全局唯一活 WebView 全屏覆盖，挂根处随激活态显隐
    RichContentActivationLayer(host = richHost)
}

// 模型提问卡挂载点（#72 M4）：collect 进程级 QuestionBus 的 pending 队列，队首弹窗、作答自动顶上下一张；
// 不许 dismiss（挂起的工具在等）；取消传播由总线 finally 撤卡（用户点停止 = 问题作废）。
@Composable
private fun AskUserMount(bus: com.mine.minechat.core.domain.tool.QuestionBus = koinInject()) {
    val pending by bus.pending.collectAsStateWithLifecycle()
    pending.firstOrNull()?.let { question ->
        com.mine.minechat.feature.chat.component.AskUserDialog(
            question = question,
            onAnswer = { answer -> bus.answer(question.id, answer) },
        )
    }
}

// A2UI 卡片交互挂载点（M2）：collect A2uiActionBus（进程级单例，A2uiCardHost 拦截器在点击现场投递），
// action → 用户消息文本 → viewModel 程序化提交。总线在聊天页可见期才收听——点击只发生在屏上，零丢失窗口。
@Composable
private fun A2uiActionMount(bus: A2uiActionBus = koinInject(), onSubmit: (String) -> Unit) {
    LaunchedEffect(bus) {
        bus.actions.collect { action -> onSubmit(action.toUserText()) }
    }
}
