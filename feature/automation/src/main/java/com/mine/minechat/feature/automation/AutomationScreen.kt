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
import com.mine.minechat.core.model.ChatSession
import kotlinx.coroutines.flow.map
import org.koin.androidx.compose.koinViewModel

// 自动化列表页（2026-11-09 UI 统一）：与提供商列表同款——SettingsPage + EntityCard 气泡 + 三点动作层。
// 开关收进详情页（列表不再带 Switch）；右上角只有「+」新建；onOpenTask 带整任务（详情页首帧兜底快照）。
@Composable
fun AutomationScreen(
    onBack: () -> Unit = {},
    onOpenTask: (AutomationTask) -> Unit = {},
    onCreateTask: () -> Unit = {},
    viewModel: AutomationViewModel = koinViewModel(),
    anchorSessionId: String? = null,
) {
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val sessionState by remember(viewModel, anchorSessionId) {
        viewModel.observeSession(anchorSessionId).map(::SessionLookup)
    }.collectAsStateWithLifecycle(initialValue = null)
    val session = sessionState?.session
    val shown = remember(tasks, anchorSessionId, session) {
        if (anchorSessionId == null) tasks else session?.let { sessionRules(tasks, it) }.orEmpty()
    }
    var menuFor by remember { mutableStateOf<AutomationTask?>(null) }
    var deleteTarget by remember { mutableStateOf<AutomationTask?>(null) }

    SettingsPage(
        title = stringResource(if (anchorSessionId == null) R.string.automation_title else R.string.automation_session_title),
        onBack = onBack,
        topBarActions = {
            if (anchorSessionId == null || session != null) {
                IconButton(onClick = onCreateTask) {
                    Icon(imageVector = AppIcons.Add, contentDescription = stringResource(R.string.automation_create))
                }
            }
        },
        contentScrollable = false,
    ) {
        when {
            anchorSessionId != null && sessionState == null -> Unit
            anchorSessionId != null && session == null ->
                EmptyStateHint(text = stringResource(R.string.automation_session_missing))
            shown.isEmpty() -> EmptyStateHint(
                text = stringResource(if (anchorSessionId == null) R.string.automation_empty else R.string.automation_session_empty),
            )
            else -> TaskCardList(shown, anchorSessionId, viewModel, onOpenTask) { menuFor = it }
        }
    }

    TaskActionSheet(
        menuFor = menuFor,
        tasks = shown,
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

private data class SessionLookup(val session: ChatSession?)

// 任务气泡列表：每任务一卡（图标 + 标题 + 类型·范围·触发 + 三点），点卡进详情。
@Composable
private fun TaskCardList(
    tasks: List<AutomationTask>,
    anchorSessionId: String?,
    viewModel: AutomationViewModel,
    onOpenTask: (AutomationTask) -> Unit,
    onMore: (AutomationTask) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        items(tasks, key = { it.id }) { task ->
            val boundId = task.anchorId.takeIf { anchorSessionId == null && task.anchorType == "SESSION" }
            val bound by remember(viewModel, boundId) { viewModel.observeSession(boundId) }
                .collectAsStateWithLifecycle(initialValue = null)
            val summary = taskSummary(task)
            val target = bound?.let {
                stringResource(R.string.automation_session_anchor, it.title.ifBlank { stringResource(R.string.automation_session_unnamed) })
            }
            val state = if (task.enabled) null else stringResource(R.string.automation_rule_disabled)
            EntityCard(
                title = task.title,
                subtitle = listOfNotNull(state, target, summary).joinToString(" · "),
                badge = taskBadge(task, anchorSessionId),
                onClick = { onOpenTask(task) },
                onMore = if (task.kind == AutomationKind.USER && (anchorSessionId == null || task.belongsTo(anchorSessionId))) {
                    { onMore(task) }
                } else null,
            )
        }
    }
}

@Composable
private fun taskBadge(task: AutomationTask, sessionId: String?): String? = when {
    sessionId != null && task.belongsTo(sessionId) -> stringResource(R.string.automation_source_session)
    sessionId != null && task.anchorType == "ASSISTANT" -> stringResource(R.string.automation_source_assistant)
    sessionId != null && task.anchorType == "GLOBAL" -> stringResource(R.string.automation_source_global)
    task.kind == AutomationKind.SYSTEM -> stringResource(R.string.automation_system_badge)
    else -> null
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
    val task = tasks.firstOrNull { it.id == menuFor.id && it.kind == AutomationKind.USER } ?: return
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
