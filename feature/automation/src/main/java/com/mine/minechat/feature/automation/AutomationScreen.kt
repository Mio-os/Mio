package com.mine.minechat.feature.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationTask
import org.koin.androidx.compose.koinViewModel

// 自动化列表页（2026-11-09 UI 统一）：与提供商列表同款——SettingsPage + EntityCard 气泡 + 三点动作层。
// 开关收进详情页（列表不再带 Switch）；右上角只有「+」新建；onOpenTask 带整任务（详情页首帧兜底快照）。
@Composable
fun AutomationScreen(
    onBack: () -> Unit = {},
    onOpenTask: (AutomationTask) -> Unit = {},
    onCreateTask: () -> Unit = {},
    viewModel: AutomationViewModel = koinViewModel(),
) {
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    var menuFor by remember { mutableStateOf<AutomationTask?>(null) }
    var deleteTarget by remember { mutableStateOf<AutomationTask?>(null) }

    SettingsPage(
        title = stringResource(R.string.automation_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onCreateTask) {
                Icon(imageVector = AppIcons.Add, contentDescription = stringResource(R.string.automation_create))
            }
        },
        contentScrollable = false,
    ) {
        if (tasks.isEmpty()) {
            EmptyStateHint(text = stringResource(R.string.automation_empty))
        } else {
            TaskCardList(tasks = tasks, onOpenTask = onOpenTask, onMore = { menuFor = it })
        }
    }

    TaskActionSheet(
        menuFor = menuFor,
        tasks = tasks,
        onDeleteRequest = { deleteTarget = it },
        onDismiss = { menuFor = null },
    )
    deleteTarget?.let { task ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.automation_delete),
            message = stringResource(R.string.automation_delete_message, task.title),
            onDismiss = { deleteTarget = null },
            onConfirm = {
                viewModel.delete(task)
                deleteTarget = null
            },
        )
    }
}

// 任务气泡列表：每任务一卡（图标 + 标题 + 类型·范围·触发 + 三点），点卡进详情。
@Composable
private fun TaskCardList(
    tasks: List<AutomationTask>,
    onOpenTask: (AutomationTask) -> Unit,
    onMore: (AutomationTask) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        items(tasks, key = { it.id }) { task ->
            EntityCard(
                title = task.title,
                subtitle = taskSummary(task),
                // 内置任务挂徽标；三点对全部任务开（内置 = 空动作层，观感一致；删除口只对用户任务）
                badge = if (task.kind == AutomationKind.SYSTEM) stringResource(R.string.automation_system_badge) else null,
                onClick = { onOpenTask(task) },
                onMore = { onMore(task) },
            )
        }
    }
}

// 三点动作层：取列表实时项，避免旧快照失效。
@Composable
private fun TaskActionSheet(
    menuFor: AutomationTask?,
    tasks: List<AutomationTask>,
    onDeleteRequest: (AutomationTask) -> Unit,
    onDismiss: () -> Unit,
) {
    menuFor ?: return
    val task = tasks.firstOrNull { it.id == menuFor.id } ?: menuFor
    EntityActionSheet(
        title = task.title,
        // 内置任务 = 空动作层（三点留着观感一致，层里无删除）
        actions = if (task.kind == AutomationKind.USER) {
            listOf(
                SheetAction(
                    icon = AppIcons.Settings_Delete,
                    label = stringResource(R.string.automation_delete),
                    destructive = true,
                    onClick = {
                        onDeleteRequest(task)
                        onDismiss()
                    },
                ),
            )
        } else {
            emptyList()
        },
        onDismiss = onDismiss,
    )
}

@Preview(showBackground = true)
@Composable
private fun AutomationScreenPreview() {
    MineChatTheme {
        SettingsPage(title = "自动化", onBack = {}) {
            EntityCard(
                title = "记忆沉淀",
                subtitle = "子代理 · 全部 · 每 6 轮",
                badge = "内置",
                onClick = {},
                onMore = {},
            )
        }
    }
}
