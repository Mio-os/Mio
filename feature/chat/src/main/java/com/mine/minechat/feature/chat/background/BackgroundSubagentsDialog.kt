package com.mine.minechat.feature.chat.background

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.feature.chat.R
import org.koin.androidx.compose.koinViewModel

// 子代理行私有尺寸（集中声明）：行内边距 / 运行中小圆点
private val subagentRowCorner = 10.dp
private val subagentRowStartPadding = 12.dp
private val subagentRowEndPadding = 12.dp
private val subagentRowVerticalPadding = 10.dp
private val subagentRunningDotSize = 8.dp
private val subagentRunningDotGap = 12.dp

// 子代理列表：侧边栏行式——单行「会话名（左） + 运行中小圆点（右）」，点行进子代理会话页。
// 长按只留「删除」（先弹确认）：不再堆第二行状态与短 id，行高与侧边栏会话行同档。
@Composable
internal fun BackgroundSubagentsDialog(
    onOpen: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val viewModel: BackgroundCenterViewModel = koinViewModel()
    val children by viewModel.children.collectAsStateWithLifecycle()
    val runningIds by viewModel.runningSubagentIds.collectAsStateWithLifecycle()
    // 长按菜单目标 / 待确认删除目标
    var menuTarget by remember { mutableStateOf<ChatSession?>(null) }
    var deleteTarget by remember { mutableStateOf<ChatSession?>(null) }

    BackgroundDialogScaffold(
        title = stringResource(R.string.chat_subagent_title),
        onDismiss = onDismiss,
    ) {
        if (children.isEmpty()) {
            EmptyLine(text = stringResource(R.string.chat_subagent_empty))
        } else {
            children.forEach { session ->
                SubagentRow(
                    session = session,
                    running = session.id in runningIds,
                    onClick = { onDismiss(); onOpen(session.id) },
                    onLongClick = { menuTarget = session },
                    menuExpanded = menuTarget?.id == session.id,
                    onMenuDismiss = { menuTarget = null },
                    onDeleteClick = {
                        menuTarget = null
                        deleteTarget = session
                    },
                )
            }
        }
    }

    // 删除确认（删子会话连带消息与附属数据，两级：长按菜单 → 确认弹窗）
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.chat_subagent_delete_title)) },
            text = { Text(stringResource(R.string.chat_subagent_delete_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteSubagent(target.id)
                        deleteTarget = null
                    },
                ) {
                    Text(stringResource(R.string.drawer_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.chat_config_dialog_cancel))
                }
            },
        )
    }
}

// 单行子代理行：会话名（左，单行省略）+ 运行中小圆点（右）；长按弹「删除」菜单
@Composable
private fun SubagentRow(
    session: ChatSession,
    running: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    menuExpanded: Boolean,
    onMenuDismiss: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(subagentRowCorner))
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(
                    start = subagentRowStartPadding,
                    end = subagentRowEndPadding,
                    top = subagentRowVerticalPadding,
                    bottom = subagentRowVerticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = session.title.ifBlank { stringResource(R.string.chat_new_chat_title) },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (running) {
                Box(
                    modifier = Modifier
                        .padding(start = subagentRunningDotGap)
                        .size(subagentRunningDotSize)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                )
            }
        }
        DropdownMenu(expanded = menuExpanded, onDismissRequest = onMenuDismiss) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.drawer_delete)) },
                onClick = onDeleteClick,
            )
        }
    }
}