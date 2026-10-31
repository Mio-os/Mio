package com.mine.minechat.feature.chat.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.agent.InboxTurn
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.chat.ChatViewModel
import kotlinx.coroutines.flow.emptyFlow
import org.koin.androidx.compose.koinViewModel

/**
 * 「排队中」提示条（输入框上方，与 [TodoCard] 同一位置、同一视觉语言）：
 * 显示「N 条排队消息」+ 每条的预览与撤回入口。
 *
 * 为什么在这里而不是消息流里：对齐 DSH——**排队消息不进 Chat**，只活在输入区；
 * 只有插话（steer）才会立刻出现在消息流里。
 */
@Composable
internal fun QueueCard(viewModel: ChatViewModel = koinViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val sid = state.sessionId
    val flow = remember(sid) { viewModel.queuedOf(sid) }
    val items: List<InboxTurn> by (flow ?: emptyFlow())
        .collectAsStateWithLifecycle(initialValue = emptyList())

    AnimatedVisibility(
        visible = items.isNotEmpty(),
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
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${items.size} 条排队消息",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = item.preview,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        IconButton(
                            onClick = { viewModel.onRemoveQueued(item.id) },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = "撤回排队消息",
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}