package com.mine.minechat.feature.chat

import androidx.activity.compose.BackHandler
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.mine.minechat.feature.chat.component.ChatScreenFrame
import com.mine.minechat.feature.chat.composer.ChatPermissions
import com.mine.minechat.feature.chat.composer.ContextRingData
import com.mine.minechat.feature.chat.composer.ComposerTaskBar
import com.mine.minechat.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.minechat.feature.chat.message.displaySkinHandle
import com.mine.minechat.feature.chat.navigation.SessionConfigRoute
import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.feature.chat.composer.SessionConfigViewModel
import com.mine.minechat.feature.chat.voice.rememberVoiceInputWiring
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
    onHomeClick: () -> Unit = {},
    onOpenSessionConfig: (SessionConfigRoute, SessionConfig?) -> Unit = { _, _ -> },
    onOpenSessionMemory: (String) -> Unit = {},
    onOpenSessionAutomation: ((String) -> Unit)? = null,
    onOpenSubagent: (String) -> Unit = {},
    onPushTextEditorRoute: ((String) -> Unit)? = null,
    onSessionSelect: ((String) -> Unit)? = null,
    onNewChatClick: (() -> Unit)? = null,
    browserPane: (@Composable (String, Modifier, (String) -> Unit) -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // 进程级接线（定时唤醒/事件喂回）懒启动：首个聊天页进场才构造宿主整张图，冷启动不再付。
    LaunchedEffect(Unit) { ChatWiring.ensureStarted() }
    // 首帧同步快照：冷启宏指纹的模型名分量不闪空
    val models by modelRepo.models.collectAsStateWithLifecycle(initialValue = remember { modelRepo.modelsSnapshot() })
    val providers by providerRepo.providers.collectAsStateWithLifecycle(initialValue = emptyList())
    val currentModelId by selection.currentModelId.collectAsStateWithLifecycle()
    // 显示端正则脚本（方案 B 临时换肤）：任一绑定脚本编辑/增删/启停 → Room Flow 重发射 → 列表即时重组
    val displayScripts = chatDisplayScripts.currentFor(viewModel, uiState.sessionId)
    val returning = remember(viewModel, uiState.sessionId) { viewModel.homeDeparture }
    val foreground = LocalNavForeground.current
    LaunchedEffect(foreground) { if (foreground) viewModel.finishHomeReturn() }
    // 换肤上下文柄（快照层）：脚本表 + 全值指纹 + 快照仓 + 会话键；指纹是持久值 ⇒ Home 往返/重启命中缓存。
    // 新聊天虚拟期（sessionId=null）用合成键 newchat 落盘：开场白皮肤冷启动不闪原文。
    val skinStore: DisplaySkinSnapshotStore = koinInject()
    val displaySkin = remember(displayScripts, uiState.sessionId, skinStore) {
        displaySkinHandle(displayScripts.orEmpty(), uiState.sessionId ?: DisplaySkinSnapshotStore.NEW_CHAT_SESSION_KEY, skinStore)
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
    val expandEditCallback = chatMessageEditor(viewModel, onPushTextEditorRoute)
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
        effectSettings, configOwner.sessionId.orEmpty(), { viewModel.openHome(onHomeClick) },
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

    val permissions = ChatPermissions(uiState.sessionId.orEmpty(), enabled = onSessionSelect == null)
    ChatScreenMounts(uiState, viewModel, bundles.displayConfig, snackbarState, settingsRepository.fontSettings) {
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
                skinReady = displayScripts != null, homeWindow = viewModel.homeWindow, returning = returning,
                macroEvaluator = bundles.macroEvaluator, savedScroll = viewModel.sessionScrolls,
                onMenuClick = { scope.launch { drawerState.open() } },
                onNewChatClick = onNewChatClick ?: viewModel::onNewChat, onRegenerate = viewModel::onRegenerate,
                onSwipeVersion = viewModel::onSwipeVersion, onDeleteMessage = viewModel::onDeleteMessage,
                onEditMessage = viewModel::onEditMessage,
                onExpandEdit = expandEditCallback,
                onLoadPage = viewModel::onLoadPage, onWarmPages = viewModel::onWarmPages, onJumpToLatest = { viewModel.onJumpToLatest() },
                // 顶栏布局（设置·布局·主页面）：简洁 = 悬浮圆按钮 / 普通 = 标题顶栏
                chatHeaderStyle = effectSettings.chatHeaderStyle,
                // 后台中心子代理弹窗点行 → 进子代理会话页（app 壳接线；原配置区入口已退役）
                onOpenSubagent = onOpenSubagent,
                browserPane = browserPane?.let { pane ->
                    { modifier ->
                        uiState.sessionId?.let { sessionId ->
                            pane(sessionId, modifier) { target -> viewModel.onBrowserTarget(target) }
                        }
                    }
                },
                taskBar = {
                    uiState.sessionId?.takeIf { it.isNotBlank() }?.let { sid ->
                        ComposerTaskBar(sid, viewModel, uiState.activeRunId, canPromote = uiState.flowNode == null)
                    }
                },
            )
        }
    }
}
