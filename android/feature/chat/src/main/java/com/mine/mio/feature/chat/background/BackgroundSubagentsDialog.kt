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
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.designsystem.component.AppDialogSurface
import com.mine.mio.core.designsystem.component.AppPopover
import com.mine.mio.core.designsystem.component.FocuslessScrimDialog
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.model.ChatSession
import com.mine.mio.feature.chat.R
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.mioControls
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine

// 子代理列表：侧边栏行式——单行「会话名（左） + 运行中小圆点（右）」，点行进子代理会话页。
// 长按只留「删除」（先弹确认）：严格只展示当前会话的直属子代理（含本会话派生的自动化子代理）。
@Composable
internal fun BackgroundSubagentsDialog(
    children: List<ChatSession>,
    runningIds: Set<String>,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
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

    // 无焦点弹窗收不到返回键：确认在场时返回 = 先关确认
    androidx.activity.compose.BackHandler(
        enabled = deleteTarget != null && com.mine.mio.core.designsystem.component.LocalNavForeground.current,
    ) { deleteTarget = null }

    // 删除确认（删子会话连带消息与附属数据，两级：长按菜单 → 确认弹窗）；
    // 壳 = FocuslessScrimDialog：宿主弹窗已无焦点，确认同口径（键盘/焦点链全程不断）
    deleteTarget?.let { target ->
        FocuslessScrimDialog(onDismiss = { deleteTarget = null }) {
            AppDialogSurface(
                modifier = Modifier
                    .padding(horizontal = Dimens.pageSideInset)
                    .widthIn(min = Dimens.dialogMinWidth, max = MaterialTheme.mioControls.dialogMaxWidthSm)
                    .fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(MaterialTheme.mioSpacing.xxl)) {
                    Text(
                        text = stringResource(R.string.chat_subagent_delete_title),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(
                        text = stringResource(R.string.chat_subagent_delete_message),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = MaterialTheme.mioSpacing.l, bottom = MaterialTheme.mioSpacing.xxl),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        MioTextButton(onClick = { deleteTarget = null }) {
                            Text(stringResource(R.string.chat_config_dialog_cancel))
                        }
                        MioTextButton(
                            onClick = {
                                onDelete(target.id)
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
            shape = MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.largeCorner),
            containerColor = LocalSurfaceEngine.current.dialogContainerColor(MenuDefaults.containerColor),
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
