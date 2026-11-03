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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.core.designsystem.component.ModelSelectSheet
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.task.TaskModelResolver
import com.mine.minechat.core.domain.tool.ToolApprovalGate
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.SidebarMode
import com.mine.minechat.core.model.chatSelectable
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.providerTypeOf
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.chat.component.ChatScaffoldContent
import com.mine.minechat.feature.chat.component.ChatScreenFrame
import com.mine.minechat.feature.chat.component.ShellApprovalDialog
import com.mine.minechat.feature.chat.composer.ContextRingData
import com.mine.minechat.feature.chat.composer.QueueCard
import com.mine.minechat.feature.chat.composer.TodoCard
import com.mine.minechat.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.minechat.feature.chat.message.displaySkinHandle
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichContentActivator
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichContentCoordinator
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

/**
 * 聊天页薄壳：DI 收集（uiState/模型/设置/显示脚本流）→ 展示三合一 + 输入栏捆绑包 + 提示条装配
 * 移至 [ChatScreenData.kt]（[rememberChatDisplayBundles] / [buildComposerBindings] / [rememberChatSnackbar]）
 * → 抽屉宿主框 [ChatScreenFrame] 包内容骨架 [ChatScaffoldContent]（component/）。
 * ④ B批拆包：本壳只留收集与接线（有效 135 → ~57）。
 * M2·T18：+ Shell 审批卡挂载（[ShellApprovalMount]，collect 进程级 gate 的 pending 队首）。
 */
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
    // 配置栏跳转（app 壳接线到助手 feature 路由；参数 = 当前助手 id，红线：feature 不认识别家路由）
    onTavernBindingClick: (String) -> Unit = {},
    // 工具页内容（配置弹窗内左滑进，0 = 本地工具 / 1 = MCP）：工具内容住 feature:tools，
    // 本 feature 不依赖它 ⇒ 由 app 薄壳注入
    sessionToolsContent: @Composable (Int, SessionConfig?) -> Unit = { _, _ -> },
    /** 会话记忆页内容（app 薄壳注入：记忆内容住 feature:memory，禁止 feature 互依赖）。 */
    sessionMemoryPage: @Composable (onBack: () -> Unit, onOpenFile: (String, String, MemoryCategory) -> Unit) -> Unit = { _, _ -> },
    /** 记忆文件编辑页内容。 */
    sessionMemoryEditPage: @Composable (String, MemoryCategory, String, () -> Unit) -> Unit = { _, _, _, _ -> },
    // 点子代理行 → 子代理会话页（app 壳接线到本 feature 路由，同 chat 家族）
    onOpenSubagent: (String) -> Unit = {},
    // 会话作用域页（子代理）覆写：切会话/新建/选模型不落全局 selection，而由入口页接管。
    onSessionSelect: ((String) -> Unit)? = null,
    onNewChatClick: (() -> Unit)? = null,
    onModelSelect: ((String) -> Unit)? = null,
    todoCard: @Composable () -> Unit = { TodoCard() },
    queueCard: @Composable () -> Unit = { QueueCard() },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // 进程级接线（定时唤醒/事件喂回）懒启动：首个聊天页进场才构造宿主整张图，冷启动不再付。
    LaunchedEffect(Unit) { ChatWiring.ensureStarted() }
    // 有可撤回的插话 ⇒ 输入区按钮显示「↓ 取消插话」（现取：生成期重组频繁，消费后自动收回）
    val steerUndoable = viewModel.canUndoSteer()
    // 首帧同步快照（夜十四）：冷启宏指纹的模型名分量不闪空（见 ChatScreenData 同病注记）
    val models by modelRepo.models.collectAsStateWithLifecycle(initialValue = remember { modelRepo.modelsSnapshot() })
    val providers by providerRepo.providers.collectAsStateWithLifecycle(initialValue = emptyList())
    val currentModelId by selection.currentModelId.collectAsStateWithLifecycle()
    // 显示端正则脚本（方案 B 临时换肤）：任一绑定脚本编辑/增删/启停 → Room Flow 重发射 → 列表即时重组
    val displayScripts by chatDisplayScripts.scripts.collectAsStateWithLifecycle(initialValue = emptyList())
    // 换肤上下文柄（快照层）：脚本表 + 全值指纹（一次算整树复用）+ 快照仓 + 会话键；指纹是持久值
    // ⇒ Home 往返/重启命中缓存与磁盘快照（显示换肤快照方案 §3.5）。新聊天虚拟期（sessionId=null）
    // 用合成键 newchat 落盘：开场白皮肤冷启动不再重算闪原文，条目失效指纹照常护栏。
    val skinStore: DisplaySkinSnapshotStore = koinInject()
    val displaySkin = remember(displayScripts, uiState.sessionId, skinStore) {
        displaySkinHandle(displayScripts, uiState.sessionId ?: DisplaySkinSnapshotStore.NEW_CHAT_SESSION_KEY, skinStore)
    }
    val effectSettings by settingsRepository.effectSettings.collectAsStateWithLifecycle(
        // 首帧同步快照：重进首帧若以默认值起步，毛玻璃/涌动/侧边栏模式会闪一帧
        // 默认态再翻真值（真机取证「毛玻璃关→开」两帧翻转 2/2 复现；见 core:datastore EffectMirror）
        initialValue = remember { settingsRepository.effectSettingsSnapshot() },
    )
    // 毛玻璃采样源：标在独立背景层 AssistantBackground 上（[ChatScreenFrame] 内），供输入框 / 气泡的 hazeBlur 采样
    val hazeState = rememberHazeState()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val pushSidebar = effectSettings.sidebarMode == SidebarMode.Push
    val scope = rememberCoroutineScope()
    var showModelPicker by rememberSaveable { mutableStateOf(false) }
    // 通知接线（Phase 2）：维护「聊天页在屏」+ 首次点发送时申请通知权限（详见其 KDoc）
    val notifyGate = rememberChatNotificationGate(viewModel.notifier)
    // 输入栏胶囊显示名（唯一口径 ModelInfo.displayName：无名回退 wire 名）；id 是库主键（UUID）不可读
    val modelName = models.firstOrNull { it.id == currentModelId }?.displayName.orEmpty()
    // 当前生效协议：`currentModelId → 模型 → 提供商 → 类型`，
    // 与请求侧（ChatGenerationRunner）/ 助手思考子页同一解析口径；null = 未选或已删 ⇒ 配置区按 OpenAI 兜底
    val providerType = providerTypeOf(currentModelId, models, providers)
    // 思考是模型资源属性：当前模型没配 = 跟随协议默认；面板显示并可弹窗快捷切档（写回模型）。
    val thinking = models.firstOrNull { it.id == currentModelId }?.thinking
        ?: providerType?.defaultThinking()
        ?: com.mine.minechat.core.model.ThinkingConfig()
    // 展示三合一（渲染配置/宏上下文/当前助手）+ 提示条 + 输入栏捆绑包：装配细节见各自 KDoc
    val bundles = rememberChatDisplayBundles(settingsRepository, assistantRepo, selection, hazeState,
        effectSettings, uiState, models, currentModelId)
    // 发送按钮上下文环：分母 = 当前生效聊天模型的窗口（默认 262000）；分子 = 当前链最后一条
    // 带「最后一轮 usage」的助手消息（不是任务累计——多轮工具循环取末轮）。窗口未知 → 不画。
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
    // 提示条：错误/通知只负责发条，宿主在 app 根层 `AppSnackbarRoot`
    // （导航容器之外的唯一一处）——本页不再把它往下传，页面壳不持有宿主知识
    val snackbarState = rememberChatSnackbar(viewModel)

    // 语音输入：长按胶囊录音 → 松手识别 → 追加进草稿（权限闸在 wiring 里，见其 KDoc）
    val voiceWiring = rememberVoiceInputWiring(
        controller = viewModel.voiceInput,
        snackbar = snackbarState,
        onResult = viewModel::onVoiceResult,
    )

    val composer = buildComposerBindings(viewModel, notifyGate, modelName, thinking, contextRing, hazeState,
        effectSettings, bundles.currentAssistantId, { showModelPicker = true },
        onHomeClick, onTavernBindingClick, sessionToolsContent, sessionMemoryPage, sessionMemoryEditPage,
        // 压缩模型候选
        models.chatSelectable(),
        onOpenSubagent,
        voiceWiring,
        steerUndoable = steerUndoable)

    // 侧边栏打开时返回键优先关抽屉，避免落到返回栈把根页 Chat pop 掉退出 App（对齐 MR）。
    // 栈顶门：push 配置子页的转场期间若抽屉开着，手势会抢给
    // 关抽屉——以 [LocalNavForeground] 加门，非栈顶时禁用（机制见 LocalNavForeground KDoc）。
    BackHandler(enabled = drawerState.isOpen && LocalNavForeground.current) { scope.launch { drawerState.close() } }

    // ===== 富内容宿主穿线（方案 §3.2/§3.4，T6）：协调器 + 激活器两个 Local 盖住整棵会话树 =====
    // （不捅穿五层参数链；缺省开关关 ⇒ 路由全走源码卡，宿主完全惰性——现网行为不变，T8 开闸）
    val richHost: RichContentHost = koinInject()
    val richColorScheme = MaterialTheme.colorScheme
    val richDark = isSystemInDarkTheme()
    LaunchedEffect(richColorScheme, richDark) { richHost.updateTheme(richDark, richColorScheme) }
    // 首渲成型信号：生成中的末尾消息 id——流式期富内容卡挂起首渲，Done 后一次性渲完整块
    // （settle 去抖是弱代理：模型打 HTML 块间停顿 > 150ms 窗即泄半成品渲染，真机实证）。
    val richStreamingMessageId = if (uiState.generating) uiState.messages.lastOrNull()?.id else null
    // 消息朗读错误 → 全局提示条（一次性，消费后清空）——与语音输入同一通道
    val ttsState by viewModel.ttsPlayback.state.collectAsStateWithLifecycle()
    LaunchedEffect(ttsState.error) {
        ttsState.error?.let {
            snackbarState.show(it, AppSnackbarType.Error)
            viewModel.ttsPlayback.clearError()
        }
    }
    CompositionLocalProvider(
        LocalRichContentCoordinator provides richHost.coordinator,
        LocalRichContentActivator provides richHost::requestActivation,
        LocalRichStreamingMessageId provides richStreamingMessageId,
        LocalTtsPlayback provides viewModel.ttsPlayback,
    ) {
        ChatScreenFrame(
            currentAssistant = bundles.currentAssistant, hazeState = hazeState,
            drawerState = drawerState, pushSidebar = pushSidebar,
            onSessionClick = { id ->
                // 走 VM 入口而非直连 selection：切会话**继续生成**（旧「走开即停」已按用户
                // 裁定删除），入口仍统一收在宿主——切会话后的重载/顶栏刷新由宿主的收集器统一驱动
                if (onSessionSelect != null) onSessionSelect(id) else viewModel.onSessionSelect(id)
                scope.launch { drawerState.close() }
            },
        ) {
            ChatScaffoldContent(
                uiState = uiState, composer = composer,
                displayConfig = bundles.displayConfig, skin = displaySkin,
                macroEvaluator = bundles.macroEvaluator, savedScroll = viewModel.sessionScrolls,
                onMenuClick = { scope.launch { drawerState.open() } },
                onNewChatClick = onNewChatClick ?: viewModel::onNewChat, onRegenerate = viewModel::onRegenerate,
                onSwipeVersion = viewModel::onSwipeVersion, onDeleteMessage = viewModel::onDeleteMessage,
                onEditMessage = viewModel::onEditMessage,
                onLoadOlder = viewModel::onLoadOlder,
                // 顶栏布局（设置·布局·主页面）：简洁 = 悬浮圆按钮 / 普通 = 标题顶栏
                chatHeaderStyle = effectSettings.chatHeaderStyle,
                todoCard = todoCard,
                queueCard = queueCard,
            )
        }
    }

    if (showModelPicker) {
        // 弹层只列 CHAT 类型；上方 modelName 解析仍吃全量 models
        ModelSelectSheet(models = remember(models) { models.chatSelectable() }, currentModelId = currentModelId,
            onSelect = { id ->
                // 主聊天 = 会话级写（viewModel → 宿主分流写）；子代理页传自己的 onModelSelect 覆写
                if (onModelSelect != null) onModelSelect(id) else viewModel.onModelSelect(id)
                showModelPicker = false
            },
            onDismiss = { showModelPicker = false })
    }

    // Shell 审批卡（M2 · T18）：pending 队首弹窗，三选回落 gate resolve（口径见 ShellApprovalMount）
    ShellApprovalMount()

    // 富内容激活层（T6）：全局唯一活 WebView 全屏覆盖，挂根处随激活态显隐
    RichContentActivationLayer(host = richHost)
}

/**
 * Shell 审批卡挂载点（M2方案 §3.5，T18 接线）：collect 进程级 [ToolApprovalGate] 的 pending 队列
 * （Koin 单例 = core:workenv `WorkEnvApprovalGate`，与 workenv_shell 工具挂起点**同一实例**），
 * 队首 = 展示项，resolve 一张自动顶上下一张。不按会话过滤 = 方案知情项（任何会话触发 shell，
 * 当前前台聊天页都弹）。dismiss 语义归弹窗本体：back/外点禁用、必须显式三选一
 * （工具 invoke 正挂在 CompletableDeferred 上等，见 [ShellApprovalDialog] KDoc）。
 */
@Composable
private fun ShellApprovalMount(gate: ToolApprovalGate = koinInject()) {
    val pending by gate.pending.collectAsStateWithLifecycle(initialValue = emptyList())
    pending.firstOrNull()?.let { request ->
        ShellApprovalDialog(
            request = request,
            onDecision = { decision -> gate.resolve(request.id, decision) },
        )
    }
}
