package com.mine.minechat.feature.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.repository.SubagentSessionRepository
import com.mine.minechat.core.domain.tool.SubagentLiveBus
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.SubagentMessage
import com.mine.minechat.core.model.SubagentSession
import com.mine.minechat.core.model.SubagentStatus
import com.mine.minechat.feature.chat.background.AssistantBackground
import com.mine.minechat.feature.chat.composer.ComposerBar
import com.mine.minechat.feature.chat.composer.ComposerBindings
import com.mine.minechat.feature.chat.message.MessageBubble
import com.mine.minechat.feature.chat.message.listBottomSpacingAboveInput
import com.mine.minechat.feature.chat.message.toChatMessages
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import org.koin.compose.koinInject

/**
 * 子代理会话页（2026-10-22 真路由化，用户定义：**与主聊天同一个页面，只做三处减法**）：
 *  1. 去左上角（抽屉菜单）/ 右上角（新建会话）；
 *  2. 顶栏换成 返回 + 任务 + 模型·状态·用时·token·sub-id；
 *  3. ComposerBar 只读（发送/附件/模型/手势全丢弃，草稿本地）。
 * 其余与主聊天一致：**同一 Activity 窗口**（状态栏/IME/导航条走主窗口既有设置）+
 * **视觉三件套同款**（AssistantBackground 背景层挂 hazeSource + Scaffold/顶栏透明 +
 * ComposerBar 传 hazeState/glassBlur 走毛玻璃悬浮路线——输入条不再是「贴在板上」）+
 * 同一套 MessageBubble 渲染 + LiveBus 流式逐字。
 * 背景层取**父会话的助手**（渐变/背景图与主聊天完全一致）；数据 = subagent.db transcript。
 */
@Composable
fun SubagentChatScreen(subagentId: String, onBack: () -> Unit) {
    val repo: SubagentSessionRepository = koinInject()
    val liveBus: SubagentLiveBus = koinInject()
    val sessionRepo: SessionRepository = koinInject()
    val assistantRepo: AssistantRepository = koinInject()
    val modelRepo: ModelRepository = koinInject()
    val settingsRepository: SettingsRepository = koinInject()
    val session by produceState<SubagentSession?>(null, subagentId) {
        value = runCatching { repo.getById(subagentId) }.getOrNull()
    }
    val messages by produceState(emptyList<SubagentMessage>(), subagentId) {
        runCatching { repo.observeMessages(subagentId).collect { list -> value = list.sortedBy { it.seq } } }
    }
    // 背景层 = 父会话的助手（渐变/背景图与主聊天一致；haze 毛玻璃采样源）
    val parentAssistant by produceState<Assistant?>(null, session?.parentSessionId) {
        val parentSessionId = session?.parentSessionId ?: return@produceState
        value = runCatching {
            val parent = sessionRepo.getById(parentSessionId)
            parent?.let { assistantRepo.getById(it.assistantId) }
        }.getOrNull()
    }
    // 视觉设置（毛玻璃/涌动）与主聊天同一份（首帧镜像快照，不闪默认态）
    val effectSettings by settingsRepository.effectSettings.collectAsStateWithLifecycle(
        initialValue = remember { settingsRepository.effectSettingsSnapshot() },
    )
    // 子代理模型显示名（派发时锁定存库；底行左侧与顶栏 meta 共用，口径 = ModelInfo.displayName）
    val modelName by produceState("", session?.modelId) {
        val mid = session?.modelId ?: return@produceState
        value = runCatching { modelRepo.getById(mid)?.displayName }.getOrNull() ?: ""
    }
    val hazeState = rememberHazeState()
    val chatMessages = remember(messages, session?.usage) { messages.toChatMessages(usage = session?.usage) }
    val live by liveBus.live.collectAsStateWithLifecycle()
    val liveItem = live?.takeIf { it.subagentId == subagentId && (it.text.isNotEmpty() || it.reasoning.isNotEmpty()) }
    var draft by rememberSaveable { mutableStateOf("") }

    Box(Modifier.fillMaxSize()) {
        // 背景层 = 毛玻璃采样源（同 ChatScreenFrame：hazeSource 标背景层而非 Scaffold）
        AssistantBackground(
            assistant = parentAssistant,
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
                                text = session?.description ?: session?.task ?: subagentId,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = subagentMeta(session, modelName),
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
            LazyColumn(
                // 同主聊天 MessageListBody：top 走视口裁切；底部 inset 走 contentPadding ⇒ 视口全屏高，
                // 消息从输入条底下穿过、两侧边距相切滑过；末条停靠间距 = 主聊天同款常量
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding()),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 12.dp,
                    bottom = innerPadding.calculateBottomPadding() + listBottomSpacingAboveInput,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 流式并入轮消息（主聊天同款：在飞内容 = 当前消息的增量，不是独立气泡）；
                // 已有轮消息 → live parts 追加其末尾；尚无（首步在飞）→ live 即轮的开头
                val liveParts = if (liveItem == null) {
                    null
                } else {
                    buildList<ChatMessagePart> {
                        if (liveItem.reasoning.isNotEmpty()) add(ChatMessagePart.Thinking(liveItem.reasoning))
                        if (liveItem.text.isNotEmpty()) add(ChatMessagePart.Text(liveItem.text))
                    }
                }
                val displayMessages = if (liveParts == null) {
                    chatMessages
                } else {
                    val turnIndex = chatMessages.indexOfFirst { it.id == "turn" }
                    if (turnIndex >= 0) {
                        chatMessages.toMutableList().also {
                            it[turnIndex] = it[turnIndex].copy(parts = it[turnIndex].parts + liveParts)
                        }
                    } else {
                        chatMessages + ChatMessage(id = "live-$subagentId", role = ChatRole.Assistant, parts = liveParts)
                    }
                }
                items(displayMessages, key = { it.id }) { message ->
                    MessageBubble(
                        message = message,
                        versions = null,
                        onRegenerate = {},
                        onSwipeVersion = { _, _ -> },
                        onDelete = {},
                        onEdit = { _, _ -> },
                        streaming = liveItem != null && message.id in setOf("turn", "live-$subagentId"),
                    )
                }
            }
        }
    }
}

/** 顶栏 meta：模型 · 状态 · 用时 · token · sub-id（只读声明）。 */
private fun subagentMeta(session: SubagentSession?, modelName: String): String {
    if (session == null) return "读取中…"
    val state = when (session.status) {
        SubagentStatus.RUNNING -> "运行中…"
        SubagentStatus.FINISHED -> "完成"
        SubagentStatus.FAILED -> "失败" + (session.error?.let { "：$it" } ?: "")
        SubagentStatus.CANCELLED -> "已取消"
        SubagentStatus.INTERRUPTED -> "进程中断"
    }
    val duration = session.finishedAt?.let { " · ${(it - session.createdAt) / 1000} 秒" } ?: ""
    val tok = session.usage?.let { " · ${it.promptTokens + it.completionTokens} tok" } ?: ""
    return "模型 ${modelName.ifBlank { session.modelId ?: "默认" }} · $state$duration$tok · ${session.id}（只读）"
}
