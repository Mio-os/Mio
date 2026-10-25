package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.domain.tool.SubagentLiveBus
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.feature.chat.R
import org.koin.compose.koinInject

/**
 * 子代理面板（真会话化 2026-10-22）：当前会话名下的子代理**真会话**列表（observeChildren）；
 * 点行 → 收面板 + 导航进子代理会话页（真路由）。状态行 = 运行中（LiveBus.runningIds）/ 已结束。
 */
@Composable
internal fun SubagentSheet(
    show: Boolean,
    viewModel: SubagentViewModel = org.koin.androidx.compose.koinViewModel(),
    onDismiss: () -> Unit,
    /** 点行 → 进子代理会话页（真路由页；调用方先收 sheet 再导航） */
    onOpenSubagent: (String) -> Unit = {},
) {
    if (!show) return
    val children by viewModel.children.collectAsStateWithLifecycle()
    val liveBus: SubagentLiveBus = koinInject()
    val runningIds by liveBus.runningIds.collectAsStateWithLifecycle()

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.chat_subagent_title), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                if (children.isNotEmpty()) {
                    Text(
                        text = "${children.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            if (children.isEmpty()) {
                Text(
                    text = stringResource(R.string.chat_subagent_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline,
                )
            } else {
                CardGroup {
                    children.forEach { session ->
                        item(
                            onClick = { onDismiss(); onOpenSubagent(session.id) },
                            leadingContent = { EntityIcon(name = "子") },
                            headlineContent = {
                                Text(session.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = {
                                Text(
                                    text = if (session.id in runningIds) "运行中…" else "已结束",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingContent = {
                                Text(
                                    // 仅列表短显示；完整 UUID 在库与事件字段里
                                    text = session.id.take(8),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(12.dp))
        }
    }
}
