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
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.tool.SubagentLiveBus
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.feature.chat.background.AssistantBackground
import com.mine.minechat.feature.chat.composer.ComposerBar
import com.mine.minechat.feature.chat.composer.ComposerBindings
import com.mine.minechat.feature.chat.message.MessageBubble
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import org.koin.compose.koinInject

/**
 * 子代理会话页（真会话化 2026-10-22）：子代理 = **主库真会话**——本页 = 主聊天同窗同壳只做三减法
 * （去左上/右上、顶栏 = 返回 + 标题 + 模型·状态·用量、ComposerBar 只读）。数据 = 主消息树
 * （getTimeline：任务 user 消息 + 整轮 assistant 消息 parts——与主聊天同一套存储与渲染，
 * **无映射层**）；流式 = LiveBus 追加在末位（运行中逐字；收尾落库后自动消失）。
 */
@Composable
fun SubagentChatScreen(subagentId: String, onBack: () -> Unit) {
    val sessions: SessionRepository = koinInject()
    val messages: MessageRepository = koinInject()
    val modelRepo: ModelRepository = koinInject()
    val settingsRepository: SettingsRepository = koinInject()
    val liveBus: SubagentLiveBus = koinInject()

    val session by produceState<com.mine.minechat.core.model.ChatSession?>(null, subagentId) {
        value = runCatching { sessions.getById(subagentId) }.getOrNull()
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
    val live by liveBus.live.collectAsStateWithLifecycle()
    val liveItem = live?.takeIf { it.subagentId == subagentId && (it.text.isNotEmpty() || it.reasoning.isNotEmpty()) }
    var draft by rememberSaveable { mutableStateOf("") }

    Box(Modifier.fillMaxSize()) {
        // 背景层 = 毛玻璃采样源（父会话背景随子会话模型/助手；真会话化：与主聊天同一背景层）
        AssistantBackground(
            assistant = null,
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
            // 主聊天同款视口策略：top 走裁切；底部 inset 走 contentPadding ⇒ 消息从输入条底下穿过
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding()),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 12.dp,
                    bottom = innerPadding.calculateBottomPadding() + 32.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(timeline, key = { it.id }) { message ->
                    MessageBubble(
                        message = message,
                        versions = null,
                        onRegenerate = {},
                        onSwipeVersion = { _, _ -> },
                        onDelete = {},
                        onEdit = { _, _ -> },
                    )
                }
                // 流式 = 末位在飞气泡（运行中逐字；步末/收尾落库后 live 清空、落库行原位接管）
                if (liveItem != null) {
                    item(key = "live") {
                        val parts = buildList<ChatMessagePart> {
                            if (liveItem.reasoning.isNotEmpty()) add(ChatMessagePart.Thinking(liveItem.reasoning))
                            if (liveItem.text.isNotEmpty()) add(ChatMessagePart.Text(liveItem.text))
                        }
                        MessageBubble(
                            message = ChatMessage(
                                id = "live-$subagentId",
                                role = ChatRole.Assistant,
                                parts = parts,
                            ),
                            versions = null,
                            onRegenerate = {},
                            onSwipeVersion = { _, _ -> },
                            onDelete = {},
                            onEdit = { _, _ -> },
                            streaming = true,
                        )
                    }
                }
            }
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
