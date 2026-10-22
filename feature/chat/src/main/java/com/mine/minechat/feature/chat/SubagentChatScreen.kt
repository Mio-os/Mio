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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import org.koin.compose.koinInject

/**
 * 子代理会话页（真会话化 2026-10-22 + 流式修复）：子代理 = **主库真会话**——本页 = 主聊天同窗同壳
 * 只做三减法（去左上/右上、顶栏 = 返回 + 标题 + 模型·状态·用量、ComposerBar 只读）。数据 = 主消息树
 * （getTimeline 原生 ChatMessage，无映射层）；列表 = **真 MessageList**（跟随/钉底/回底 FAB/IME 补偿
 * 全套继承）；流式 = LiveBus 结构化 parts 分槽推送（步边界连续生长不闪断、并发不抢占）+ 轮间转圈。
 */
@Composable
fun SubagentChatScreen(subagentId: String, onBack: () -> Unit) {
    val sessions: SessionRepository = koinInject()
    val messages: MessageRepository = koinInject()
    val modelRepo: ModelRepository = koinInject()
    val assistantRepo: AssistantRepository = koinInject()
    val settingsRepository: SettingsRepository = koinInject()
    val liveBus: SubagentLiveBus = koinInject()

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
    // 时间线：打开读一次；运行态翻转（收尾落库）时重读——拿到最终 assistant 消息
    val timeline by produceState(emptyList<ChatMessage>(), subagentId, running) {
        value = runCatching { messages.getTimeline(subagentId).messages }.getOrDefault(emptyList())
    }
    val lastReply = timeline.lastOrNull { it.role == ChatRole.Assistant }
    val modelName by produceState("", session?.modelId) {
        val mid = session?.modelId ?: return@produceState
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
                // 修三 2026-10-22：工具执行期即时行（running 呼吸高亮→结果落地转完成；步边界由快照真 part 接管）
                ls.runningTool?.let { add(it) }
            },
        )
    } else {
        null
    }
    val chatMessages = remember(timeline, liveMessage) { timeline + listOfNotNull(liveMessage) }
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
                )
            },
            bottomBar = {
                Column {
                    ComposerBar(
                        draft = draft,
                        // 修二 2026-10-22：生成周期动效接线（胶囊呼吸/旋转 + 按钮箭头↔停止切换）——
                        // 主聊天同款两段式：等首响呼吸闪烁、流式旋转；readOnly 下按钮为纯指示（点击全吞）。
                        generating = running,
                        awaitingFirstToken = awaitingFirstToken,
                        bindings = ComposerBindings(
                            onDraftChange = { draft = it },
                            modelName = modelName,
                            hazeState = hazeState,
                            glassBlur = effectSettings.glassBlur,
                            messageAnimation = effectSettings.messageAnimation,
                        ),
                        readOnly = true,
                        enablePillGestures = false,
                    )
                }
            },
        ) { innerPadding ->
            // 真列表复用（流式修复）：主聊天同款 MessageList——滚动跟随/钉底/回底 FAB/IME 补偿全套继承；
            // 视口策略同前：top 走裁切；底部 inset 走 innerPadding ⇒ 消息从输入条底下穿过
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
    }
}

/** 顶栏 meta：模型 · 状态 · token · sub-id（只读声明；用量取自终稿 assistant 消息）。 */
private fun subagentMeta(
    modelName: String,
    running: Boolean,
    lastReply: ChatMessage?,
    subagentId: String,
): String {
    val state = when {
        running -> "运行中…"
        lastReply != null -> "完成"
        else -> "无回复"
    }
    val usage = lastReply?.usage
    val tok = usage?.let { " · ${it.promptTokens + it.completionTokens} tok" } ?: ""
    return "模型 ${modelName.ifBlank { "默认" }} · $state$tok · $subagentId（只读）"
}
