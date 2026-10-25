package com.mine.minechat.feature.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.domain.session.SessionTurnService
import com.mine.minechat.core.domain.tool.SubagentLiveBus
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.feature.chat.background.AssistantBackground
import com.mine.minechat.feature.chat.composer.ComposerBar
import com.mine.minechat.feature.chat.composer.ComposerBindings
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.MessageList
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * 子代理会话页：真会话 + 主聊天 MessageList/ComposerBar/背景；可发送/停止/切模型/带附件。
 */
@Composable
fun SubagentChatScreen(subagentId: String, onBack: () -> Unit) {
    val sessions: SessionRepository = koinInject()
    val messages: MessageRepository = koinInject()
    val modelRepo: ModelRepository = koinInject()
    val assistantRepo: AssistantRepository = koinInject()
    val settingsRepository: SettingsRepository = koinInject()
    val liveBus: SubagentLiveBus = koinInject()
    val turns: SessionTurnService = koinInject()
    val scope = rememberCoroutineScope()
    val session by produceState<com.mine.minechat.core.model.ChatSession?>(null, subagentId) {
        value = runCatching { sessions.getById(subagentId) }.getOrNull()
    }
    // 子会话的 assistantId = 父会话助手（openChild 时带入）→ 头部身份与主聊天同源
    val assistant by produceState<Assistant?>(null, session?.assistantId) {
        val aid = session?.assistantId ?: return@produceState
        value = runCatching { assistantRepo.getById(aid) }.getOrNull()
    }
    val runningIds by liveBus.runningIds.collectAsStateWithLifecycle()
    val running = subagentId in runningIds
    val models by modelRepo.models.collectAsStateWithLifecycle(initialValue = emptyList())
    var selectedModelId by remember(subagentId) { mutableStateOf<String?>(null) }
    var showModelPicker by remember { mutableStateOf(false) }
    LaunchedEffect(session?.modelId) { if (selectedModelId == null) selectedModelId = session?.modelId }
    // 时间线：打开读一次；运行态翻转（收尾落库）时重读——拿到最终 assistant 消息。
    // 起跑后 150ms 再补读一次：服务先落任务 user 行，首读可能赶在它前面。
    var reloadTick by remember { mutableStateOf(0) }
    val timeline by produceState(emptyList<ChatMessage>(), subagentId, running, reloadTick) {
        value = runCatching { messages.getTimeline(subagentId).messages }.getOrDefault(emptyList())
    }
    LaunchedEffect(running) {
        if (running) {
            delay(150)
            reloadTick++
        }
    }
    val lastReply = timeline.lastOrNull { it.role == ChatRole.Assistant }
    val modelName by produceState("", selectedModelId ?: session?.modelId) {
        val mid = selectedModelId ?: session?.modelId ?: return@produceState
        value = runCatching { modelRepo.getById(mid)?.displayName }.getOrNull() ?: ""
    }
    val effectSettings by settingsRepository.effectSettings.collectAsStateWithLifecycle(
        initialValue = remember { settingsRepository.effectSettingsSnapshot() },
    )
    val hazeState = rememberHazeState()
    // 渲染/展示偏好 + 用户档案（同 rememberChatDisplayBundles：首帧镜像快照防闪默认态）
    val preferenceSettings by settingsRepository.preferenceSettings.collectAsStateWithLifecycle(
        initialValue = remember { settingsRepository.preferenceSettingsSnapshot() },
    )
    val userProfile by settingsRepository.userProfile.collectAsStateWithLifecycle(
        initialValue = remember { settingsRepository.userProfileSnapshot() },
    )
    // 显示配置 = 主聊天同款打包（思考折叠/玻璃/身份/统计全走用户设置，不再默认值）
    val displayConfig = MessageDisplayConfig(
        glassBlur = effectSettings.glassBlur,
        hazeState = hazeState,
        markdownEnabled = preferenceSettings.markdown,
        latexEnabled = preferenceSettings.latex,
        htmlEnabled = preferenceSettings.html,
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
        assistantName = assistant?.name.orEmpty(),
        assistantAvatarImage = assistant?.avatar.orEmpty(),
        modelName = modelName,
    )
    val liveMap by liveBus.live.collectAsStateWithLifecycle()
    var draft by rememberSaveable { mutableStateOf("") }
    // 乐观 user 气泡（服务在后台落库；收尾 running 翻转时重读时间线，这里只负责生成期的可见性）
    var optimisticUser by remember(subagentId) { mutableStateOf<ChatMessage?>(null) }
    var attachments by remember(subagentId) { mutableStateOf<List<ChatMessagePart>>(emptyList()) }
    LaunchedEffect(running) { if (!running) optimisticUser = null }

    // 流式合成（真列表复用）：live 槽 = 已收尾步骤块 + 进行中思考/正文/工具——连续生长；
    // 落库行收尾原位接管。等待期 = 首响（无任何块/增量）或轮间（只有块、无增量）→ 转圈由 MessageList 承担
    val ls = liveMap[subagentId]
    val hasLiveContent = ls != null && (ls.parts.isNotEmpty() || ls.reasoning.isNotEmpty() || ls.text.isNotEmpty() || ls.runningTool != null)
    val liveMessage = if (running && hasLiveContent) {
        ChatMessage(
            id = "live-$subagentId",
            role = ChatRole.Assistant,
            parts = buildList {
                addAll(ls.parts)
                if (ls.reasoning.isNotEmpty()) {
                    add(
                        ChatMessagePart.Thinking(
                            content = ls.reasoning,
                            // 修一 2026-10-22：段起点（首 delta 时刻）——ReasoningStep 计时行同源；无则 0L（不显示计时）
                            createdAt = ls.reasoningStartedAt ?: 0L,
                            // 修一 2026-10-22：正文或工具已跟上 = 本段思考已结束 → ReasoningStep 自动收起
                            //（主聊天 appendPart「离开思考态结算」的同款语义；此前恒 null ⇒ 全程摊开到任务结束）
                            finishedAt = if (ls.text.isNotEmpty() || ls.runningTool != null) 1L else null,
                        ),
                    )
                }
                if (ls.text.isNotEmpty()) add(ChatMessagePart.Text(ls.text))
                ls.runningTool?.let { add(it) }
            },
        )
    } else {
        null
    }
    val chatMessages = remember(timeline, optimisticUser, liveMessage) {
        timeline + listOfNotNull(optimisticUser?.takeIf { u -> timeline.lastOrNull()?.let { it.role == ChatRole.User && it.parts == u.parts } != true }, liveMessage)
    }
    val awaitingFirstToken = running && !hasLiveContent
    val awaitingRound = running && hasLiveContent && ls.parts.isNotEmpty() && ls.reasoning.isEmpty() && ls.text.isEmpty() && ls.runningTool == null

    Box(Modifier.fillMaxSize()) {
        // 背景层 = 毛玻璃采样源（父会话助手的渐变/背景图与主聊天同源）
        AssistantBackground(
            assistant = assistant,
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(hazeState),
        )
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                CenterAlignedTopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(AppIcons.Chevron_Left, contentDescription = stringResource(R.string.chat_subagent_close))
                        }
                    },
                    title = {
                        Column(Modifier.fillMaxWidth()) {
                            Text(
                                text = session?.title ?: subagentId,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = subagentMeta(modelName, running, lastReply, subagentId),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { showModelPicker = true }) {
                            Icon(AppIcons.Settings_Model, contentDescription = stringResource(R.string.chat_subagent_model))
                        }
                    },
                )
            },
            bottomBar = {
                Column {
                    ComposerBar(
                        draft = draft,
                        attachments = attachments,
                        
                        generating = running,
                        awaitingFirstToken = awaitingFirstToken,
                        bindings = ComposerBindings(
                            onDraftChange = { draft = it },
                            onAddAttachments = { attachments = attachments + it },
                            onRemoveAttachment = { i -> attachments = attachments.filterIndexed { idx, _ -> idx != i } },
                            modelName = modelName,
                            hazeState = hazeState,
                            glassBlur = effectSettings.glassBlur,
                            messageAnimation = effectSettings.messageAnimation,
                            onSendClick = {
                                val text = draft.trim()
                                if (text.isNotEmpty() && !running) {
                                    val parts = listOf(ChatMessagePart.Text(text)) + attachments
                                    draft = ""
                                    optimisticUser = ChatMessage(
                                        id = "local-${System.nanoTime()}",
                                        role = ChatRole.User,
                                        parts = parts,
                                        swipeGroupId = "local",
                                    )
                                    liveBus.markRunning(subagentId)
                                    val accepted = turns.start(
                                        SessionTurnRequest(
                                            sessionId = subagentId,
                                            input = parts,
                                            onDelta = { p -> liveBus.pushSteps(subagentId, p) },
                                            onFinished = { liveBus.markEnded(subagentId) },
                                        ),
                                    )
                                    if (accepted) attachments = emptyList() else {
                                        liveBus.markEnded(subagentId)
                                        optimisticUser = null
                                        draft = text
                                    }
                                }
                            },
                            onCancelGenerate = { turns.cancel(subagentId) },
                        ),
                        readOnly = false,
                        enablePillGestures = false,
                    )
                }
            },
        ) { innerPadding ->
            
            MessageList(
                messages = chatMessages,
                generating = running,
                awaitingFirstToken = awaitingFirstToken,
                awaitingRound = awaitingRound,
                versions = emptyMap(),
                skin = null,
                macroEvaluator = null,
                onRegenerate = {},
                onSwipeVersion = { _, _ -> },
                onDelete = {},
                onEdit = { _, _ -> },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding()),
                innerPadding = PaddingValues(bottom = innerPadding.calculateBottomPadding()),
                config = displayConfig,
                sessionId = subagentId,
            )
        }
        SubagentModelPicker(
            show = showModelPicker,
            models = models,
            currentModelId = selectedModelId ?: session?.modelId,
            onSelect = { id ->
                selectedModelId = id
                showModelPicker = false
                scope.launch { session?.let { sessions.upsert(it.copy(modelId = id)) } }
            },
            onDismiss = { showModelPicker = false },
        )
    }
}
