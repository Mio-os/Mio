package com.mine.minechat.feature.chat.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.agent.InboxSteer
import com.mine.minechat.core.agent.InboxTurn
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.chat.ChatViewModel
import com.mine.minechat.feature.chat.R
import kotlinx.coroutines.flow.emptyFlow
import org.koin.androidx.compose.koinViewModel

/**
 * 待发送条目栏（输入框正上方，与 [TodoCard] 同槽、同视觉语言）。
 *
 * 两个档位合在一张卡里，**顺序 = 送达顺序**（立即档在前）：
 * - **立即插话**（`nextStep`）：标「已就绪」——当前轮的下一个步边界就生效；
 * - **排队**（`nextTurn`）：整轮完整收口后才发出。
 *
 * 每条三个操作（用户拍板 2026-11-04）：**↑ 立即插话**（排队 → 立即）、**✎ 修改**、**✕ 删除**。
 * 排队条不上消息流，只活在输入区（对齐 DSH：进 Chat 的是插话，排队只是输入队列）。
 *
 * **高度动画纪律（ui-rules §3.9）**：容器 animateContentSize，外层出现/消失走 expand/shrink，
 * 动画住在圆角 Surface 内侧，不遮挡、不幕布。
 */
@Composable
internal fun QueueCard(viewModel: ChatViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val sid = state.sessionId
    val turnsFlow = remember(sid) { viewModel.queuedOf(sid) }
    val turns: List<InboxTurn> by (turnsFlow ?: emptyFlow())
        .collectAsStateWithLifecycle(initialValue = emptyList())
    // 立即档：已就绪的那几条（同一张卡内排在排队项之前）
    val ready: List<InboxSteer> by (remember(sid) { viewModel.readyOf(sid) } ?: emptyFlow())
        .collectAsStateWithLifecycle(initialValue = emptyList())

    val total = ready.size + turns.size
    // 修改操作要回到输入框：撤下队列并把原文（含附件）填回草稿（改完再发即成为新条目）
    val onEdit by rememberUpdatedState<(String) -> Unit> { id -> viewModel.onEditQueued(id) }

    AnimatedVisibility(
        visible = total > 0,
        enter = expandVertically(animationSpec = tween(180)) + fadeIn(animationSpec = tween(180)),
        exit = shrinkVertically(animationSpec = tween(150)) + fadeOut(animationSpec = tween(150)),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(bottom = 6.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 1.dp,
        ) {
            Column(
                modifier = Modifier
                    .animateContentSize()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    text = stringResource(R.string.chat_queue_title, total),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ready.forEach { item ->
                    QueueRow(
                        preview = item.preview,
                        ready = true,
                        onPromote = null,
                        onEdit = { onEdit(item.id) },
                        onRemove = { viewModel.onRemoveQueued(item.id) },
                    )
                }
                turns.forEach { item ->
                    QueueRow(
                        preview = item.preview,
                        ready = false,
                        onPromote = { viewModel.onPromoteQueued(item.id) },
                        onEdit = { onEdit(item.id) },
                        onRemove = { viewModel.onRemoveQueued(item.id) },
                    )
                }
            }
        }
    }
}

/** 一条待发输入：预览 +（排队时）↑ 立即 + ✎ 修改 + ✕ 删除。 */
@Composable
private fun QueueRow(
    preview: String,
    ready: Boolean,
    onPromote: (() -> Unit)?,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = preview,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (ready) {
            Text(
                text = stringResource(R.string.chat_queue_ready),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(end = 4.dp),
            )
        } else if (onPromote != null) {
            // ↑ = 升级为立即插话（当前轮下一个步边界生效）
            IconButton(onClick = onPromote, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = AppIcons.Chat_Send,
                    contentDescription = stringResource(R.string.chat_queue_promote),
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        // ✎ 修改：文本回填输入框、该条撤下队列
        IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
            Icon(
                imageVector = AppIcons.Chat_Edit,
                contentDescription = stringResource(R.string.chat_queue_edit),
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(28.dp)) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = stringResource(R.string.chat_queue_remove),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
