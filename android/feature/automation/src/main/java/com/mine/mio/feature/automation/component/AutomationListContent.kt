package com.mine.mio.feature.automation.component

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.model.AutomationKind
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.feature.automation.AutomationViewModel
import com.mine.mio.feature.automation.R
import com.mine.mio.feature.automation.belongsTo
import com.mine.mio.feature.automation.taskSummary
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
internal fun AutomationListContent(
    tasks: List<AutomationTask>,
    anchorSessionId: String?,
    viewModel: AutomationViewModel,
    onOpenTask: (AutomationTask) -> Unit,
    bottomPadding: Dp = 0.dp,
    loaded: Boolean = true,
) {
    var menuTaskId by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<AutomationTask?>(null) }
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(message) {
        message?.let {
            snackbar.show(it)
            viewModel.consumeMessage()
        }
    }

    com.mine.mio.core.designsystem.component.LoadableListContent(
        loaded = loaded,
        isEmpty = tasks.isEmpty(),
        emptyText = stringResource(if (anchorSessionId == null) R.string.automation_empty else R.string.automation_session_empty),
        skeleton = {
            com.mine.mio.core.designsystem.component.EntityCardSkeletonList(
                scrollable = true,
                contentPadding = PaddingValues(top = MaterialTheme.mioSpacing.l),
            )
        },
    ) {
        TaskCardList(tasks, anchorSessionId, viewModel, onOpenTask, bottomPadding) { menuTaskId = it.id }
    }
    tasks.firstOrNull { it.id == menuTaskId }?.let { task ->
        val copyTitle = stringResource(R.string.automation_copy_title, task.title)
        val allowMutate = task.kind == AutomationKind.USER && task.showActionsIn(anchorSessionId)
        TaskActionSheet(
            task = task,
            allowMutate = allowMutate,
            onOpen = { onOpenTask(task) },
            onCopy = { viewModel.copyTask(task.id, copyTitle) },
            onDelete = { deleteTarget = task },
            onDismiss = { menuTaskId = null },
        )
    }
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

@Composable
private fun TaskCardList(
    tasks: List<AutomationTask>,
    anchorSessionId: String?,
    viewModel: AutomationViewModel,
    onOpenTask: (AutomationTask) -> Unit,
    bottomPadding: Dp,
    onMore: (AutomationTask) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = LocalSettingsTabsTopInset.current + MaterialTheme.mioSpacing.l, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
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
                onMore = { onMore(task) },
            )
        }
    }
}

private fun AutomationTask.showActionsIn(sessionId: String?): Boolean = sessionId == null || belongsTo(sessionId)

@Composable
private fun taskBadge(task: AutomationTask, sessionId: String?): String? = when {
    sessionId != null && task.belongsTo(sessionId) -> stringResource(R.string.automation_source_session)
    sessionId != null && task.anchorType == "GLOBAL" -> stringResource(R.string.automation_source_global)
    else -> null
}

@Composable
private fun TaskActionSheet(
    task: AutomationTask,
    allowMutate: Boolean,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    EntityActionSheet(
        title = task.title,
        actions = buildList {
            add(
                SheetAction(
                    icon = iconPack.resolve(MioIconKey.ToolSchedule),
                    label = "查看详情",
                    onClick = {
                        onDismiss()
                        onOpen()
                    },
                ),
            )
            if (allowMutate) {
                add(
                    SheetAction(
                        icon = iconPack.resolve(MioIconKey.Copy),
                        label = stringResource(R.string.automation_copy),
                        onClick = {
                            onDismiss()
                            onCopy()
                        },
                    ),
                )
                add(
                    SheetAction(
                        icon = iconPack.resolve(MioIconKey.Delete),
                        label = stringResource(R.string.automation_delete),
                        destructive = true,
                        onClick = {
                            onDismiss()
                            onDelete()
                        },
                    ),
                )
            }
        },
        onDismiss = onDismiss,
    )
}
