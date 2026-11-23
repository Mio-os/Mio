package com.mine.mio.feature.chat.background

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppPopover
import com.mine.mio.core.model.ChatSession
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.component.FocuslessScrimDialog
import org.koin.androidx.compose.koinViewModel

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
    val automationRuns by viewModel.activeAutomationRuns.collectAsStateWithLifecycle()
    // 长按菜单目标 / 待确认删除目标
    var menuTarget by remember { mutableStateOf<ChatSession?>(null) }
    var deleteTarget by remember { mutableStateOf<ChatSession?>(null) }

    BackgroundDialogScaffold(
        title = stringResource(R.string.chat_subagent_title),
        onDismiss = onDismiss,
    ) {
        if (children.isEmpty() && automationRuns.isEmpty()) {
            EmptyLine(text = stringResource(R.string.chat_subagent_empty))
        } else {
            if (automationRuns.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.chat_background_automation_section),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                automationRuns.forEach { run ->
                    BackgroundWorkRow(
                        title = run.title,
                        status = stringResource(R.string.chat_background_automation_running),
                        running = true,
                        onClick = { onDismiss(); onOpen(run.sessionId) },
                    )
                }
            }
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

    // 无焦点弹窗收不到返回键：确认在场时返回 = 先关确认
    androidx.activity.compose.BackHandler(enabled = deleteTarget != null) { deleteTarget = null }

    // 删除确认（删子会话连带消息与附属数据，两级：长按菜单 → 确认弹窗）；
    // 壳 = FocuslessScrimDialog：宿主弹窗已无焦点，确认同口径（键盘/焦点链全程不断）
    deleteTarget?.let { target ->
        FocuslessScrimDialog(onDismiss = { deleteTarget = null }) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.widthIn(min = 280.dp, max = 560.dp),
            ) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Text(
                        text = stringResource(R.string.chat_subagent_delete_title),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(
                        text = stringResource(R.string.chat_subagent_delete_message),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 16.dp, bottom = 24.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { deleteTarget = null }) {
                            Text(stringResource(R.string.chat_config_dialog_cancel))
                        }
                        TextButton(
                            onClick = {
                                viewModel.deleteSubagent(target.id)
                                deleteTarget = null
                            },
                        ) {
                            Text(stringResource(R.string.drawer_delete))
                        }
                    }
                }
            }
        }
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
    // 打开时补拦截层 + 返回键归属（无焦点菜单窗口自身收不到返回键/外点，见 AppPopover）
    AppPopover(expanded = menuExpanded, onDismiss = onMenuDismiss) {
        BackgroundWorkRow(
            title = session.title.ifBlank { stringResource(R.string.chat_new_chat_title) },
            running = running,
            onClick = onClick,
            onLongClick = onLongClick,
        )
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = onMenuDismiss,
            // 不抢焦点：宿主弹窗已无焦点，行菜单同口径（键盘/焦点链全程不断）；外点/返回归 AppPopover
            properties = PopupProperties(focusable = false, dismissOnClickOutside = false, dismissOnBackPress = false),
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.drawer_delete)) },
                onClick = onDeleteClick,
            )
        }
    }
}
