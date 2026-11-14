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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.agent.InboxSteer
import com.mine.minechat.core.agent.InboxTurn
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.chat.ChatViewModel
import com.mine.minechat.feature.chat.R
import kotlinx.coroutines.flow.emptyFlow
import org.koin.androidx.compose.koinViewModel

// 待发送条目栏（输入框正上方）：立即插话（已就绪）与排队两档合一张卡，顺序 = 送达顺序。
// 每条三操作：↑ 立即插话 / ✎ 修改 / ✕ 删除；排队条只活在输入区不上消息流。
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
        // 输入框同槽表面：玻璃开+采样在位 = 毛玻璃+发丝描边；关 = 颗粒+发丝描边（配置经 LocalComposerGlass 广播）
        val glass = LocalComposerGlass.current
        val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, glass.hazeState)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ComposerDimens.barMargin)
                .padding(bottom = ComposerDimens.cardBottomGap)
                .surface(surfaceStyle, RoundedCornerShape(ComposerDimens.cardCorner), glass.hazeState),
            shape = RoundedCornerShape(ComposerDimens.cardCorner),
            // 填充/描边全由 Modifier.surface 收口，Surface 只做壳
            color = Color.Transparent,
        ) {
            Column(
                modifier = Modifier
                    .animateContentSize()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    text = stringResource(R.string.chat_queue_title, total),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.textColors.secondary,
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
                        onPromote = if (state.flowNode == null) ({ viewModel.onPromoteQueued(item.id); Unit }) else null,
                        onEdit = { onEdit(item.id) },
                        onRemove = { viewModel.onRemoveQueued(item.id) },
                    )
                }
            }
        }
    }
}

// 一条待发输入：预览 +（排队时）↑ 立即 + ✎ 修改 + ✕ 删除。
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
                color = MaterialTheme.textColors.link,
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
