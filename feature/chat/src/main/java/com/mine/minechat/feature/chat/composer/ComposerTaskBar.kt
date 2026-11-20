package com.mine.minechat.feature.chat.composer

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.domain.tool.TodoListStore
import com.mine.minechat.core.domain.session.AgentPresentation
import com.mine.minechat.core.model.Goal
import com.mine.minechat.core.model.TodoStatus
import com.mine.minechat.feature.chat.ChatViewModel
import com.mine.minechat.feature.chat.R
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import org.koin.compose.koinInject

private val chipMaxWidth = 148.dp
private val chipHeight = 34.dp
private val contentPadding = 12.dp
private val headerVerticalPadding = 8.dp
private val detailMaxHeight = 180.dp
private const val detailHeightFraction = 0.34f
private const val panelAnimationMs = 480
private const val sharedAnimationMs = 360

@Composable
internal fun ComposerTaskBar(sessionId: String, viewModel: ChatViewModel, activeRunId: String?, canPromote: Boolean) {
    val todos: TodoListStore = koinInject()
    // 目标工具把主会话和子代理目标都按会话 ID 写入应用内核。
    val presentation: AgentPresentation = koinInject()
    key(sessionId) {
        val pending by remember(viewModel, sessionId) { viewModel.pendingOf(sessionId) }.collectAsStateWithLifecycle(initialValue = emptyList())
        val goal by remember(presentation, sessionId) { presentation.observeGoal(sessionId) }.collectAsStateWithLifecycle()
        val checklist by remember(todos, sessionId) {
            flow {
                todos.preload(sessionId)
                emitAll(todos.list(sessionId))
            }
        }.collectAsStateWithLifecycle(initialValue = emptyList())

        val pendingTasks = pendingTaskItems(
            pending = pending,
            activeRunId = activeRunId,
            onPromote = if (canPromote) ({ id -> viewModel.onPromoteQueued(sessionId, id) }) else null,
            onStopAndSend = { runId, id -> viewModel.onStopAndSendPending(sessionId, runId, id) },
            onEdit = { viewModel.onEditQueued(sessionId, it) },
            onRemove = { viewModel.onRemoveQueued(sessionId, it) },
        )
        val goalTitle = stringResource(R.string.chat_task_goal)
        val todoTitle = stringResource(
            R.string.chat_task_todo, checklist.count { it.status == TodoStatus.COMPLETED }, checklist.size,
        )
        var expandedKey by remember { mutableStateOf<String?>(null) }
        ComposerTaskBarContent(sessionId, buildList {
            addAll(pendingTasks)
            goal?.let { current -> add(TaskItem("goal", goalTitle, "$goalTitle · ${current.text}") { GoalDetails(current) }) }
            if (checklist.isNotEmpty()) add(TaskItem("todo", todoTitle) { TodoDetails(checklist) })
        }, expandedKey) { expandedKey = it }
    }
}

internal data class TaskItem(
    val key: String,
    val title: String,
    val summary: String = title,
    val details: @Composable () -> Unit,
)

@Composable
internal fun ComposerTaskBarContent(
    sessionId: String, tasks: List<TaskItem>, expandedKey: String?, onSelect: (String?) -> Unit,
) {
    val expanded = tasks.firstOrNull { it.key == expandedKey }?.key
    LaunchedEffect(expandedKey, expanded) {
        if (expandedKey != null && expanded == null) onSelect(null)
    }
    val railPosition = remember { TaskRailPosition() }
    val motion = updateTransition(expanded, label = "Task cards")
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val imeHeight = with(density) { WindowInsets.ime.getBottom(density).toDp() }
        val bodyHeight = ((maxHeight - imeHeight).coerceAtLeast(0.dp) * detailHeightFraction)
            .coerceAtMost(detailMaxHeight)
        SharedTransitionLayout {
            motion.AnimatedContent(
                contentAlignment = Alignment.BottomStart,
                transitionSpec = {
                    (fadeIn(tween(sharedAnimationMs)) togetherWith fadeOut(tween(sharedAnimationMs)))
                        .using(SizeTransform(clip = false) { _, _ -> tween(sharedAnimationMs, easing = LinearEasing) })
                },
            ) { layoutKey ->
                TaskBarLayout(
                    sessionId, tasks, layoutKey, bodyHeight, railPosition, this,
                    isCurrent = layoutKey == motion.targetState,
                    animatePanelChanges = motion.currentState == motion.targetState,
                    onSelect = onSelect,
                )
            }
        }
    }
}

private class TaskRailPosition(var offset: Int = 0)

@Composable
private fun SharedTransitionScope.TaskBarLayout(
    sessionId: String,
    tasks: List<TaskItem>,
    layoutKey: String?,
    bodyHeight: Dp,
    railPosition: TaskRailPosition,
    visibility: AnimatedVisibilityScope,
    isCurrent: Boolean,
    animatePanelChanges: Boolean,
    onSelect: (String?) -> Unit,
) {
    val latest = tasks.firstOrNull { it.key == layoutKey }
    val memory = remember(layoutKey) { TaskPanelMemory(latest) }
    if (latest != null) SideEffect { memory.item = latest }
    val panel = latest ?: memory.item
    val scroll = rememberScrollState(railPosition.offset)
    LaunchedEffect(scroll, isCurrent) {
        if (isCurrent) snapshotFlow { scroll.value.takeIf { scroll.isScrollInProgress } }.collect { offset ->
            if (offset != null) railPosition.offset = offset
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = ComposerDimens.barMargin)) {
        if (panel != null) {
            val bounds = taskBounds(sessionId, panel.key, visibility)
            TaskPanel(panel, bounds, bodyHeight, animatePanelChanges, onClose = { onSelect(null) })
        }
        Row(Modifier.horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(ComposerDimens.cardBottomGap)) {
            tasks.forEach { task ->
                if (task.key != layoutKey) key(task.key) {
                    TaskChip(task.summary, taskBounds(sessionId, task.key, visibility)) { onSelect(task.key) }
                }
            }
        }
    }
}

@Composable
private fun SharedTransitionScope.taskBounds(sessionId: String, taskKey: String, visibility: AnimatedVisibilityScope) =
    Modifier.padding(bottom = ComposerDimens.cardBottomGap).sharedBounds(
        rememberSharedContentState(sessionId to taskKey), visibility,
        resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
        boundsTransform = { _, _ -> tween(sharedAnimationMs, easing = LinearEasing) },
    )

private class TaskPanelMemory(var item: TaskItem?)

@Composable
private fun TaskPanel(
    task: TaskItem, modifier: Modifier, bodyHeight: Dp, animateChanges: Boolean, onClose: () -> Unit,
) {
    val contentSize = if (animateChanges) Modifier.animateContentSize(tween(panelAnimationMs, easing = LinearEasing))
        else Modifier
    TaskSurface(modifier.fillMaxWidth()) {
        Column(contentSize) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClose)
                    .padding(horizontal = contentPadding, vertical = headerVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(task.title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Text(stringResource(R.string.chat_task_collapse), style = MaterialTheme.typography.labelMedium)
            }
            Column(
                Modifier.fillMaxWidth().heightIn(max = bodyHeight).verticalScroll(rememberScrollState())
                    .padding(start = contentPadding, end = contentPadding, bottom = headerVerticalPadding),
            ) { task.details() }
        }
    }
}

@Composable
private fun TaskChip(label: String, modifier: Modifier, onClick: () -> Unit) {
    TaskSurface(modifier.widthIn(max = chipMaxWidth)) {
        Row(
            Modifier.heightIn(min = chipHeight).clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = contentPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TaskSurface(modifier: Modifier, content: @Composable () -> Unit) {
    val glass = LocalComposerGlass.current
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, glass.hazeState)
    val shape = RoundedCornerShape(ComposerDimens.cardCorner)
    Surface(modifier.surface(style, shape, glass.hazeState), shape = shape, color = Color.Transparent, content = content)
}

@Composable
private fun GoalDetails(goal: Goal) {
    val status = when (goal.status) {
        Goal.Status.ACTIVE -> R.string.chat_goal_active
        Goal.Status.COMPLETED -> R.string.chat_goal_completed
        Goal.Status.STOPPED -> R.string.chat_goal_stopped
        Goal.Status.EXHAUSTED -> R.string.chat_goal_exhausted
    }
    Text(goal.text, style = MaterialTheme.typography.bodyMedium)
    Text(
        stringResource(R.string.chat_goal_progress, stringResource(status), goal.turnCount.coerceAtMost(goal.maxTurns), goal.maxTurns),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Preview
@Composable
private fun ComposerTaskBarPreview() {
    MineChatTheme {
        var expandedKey by remember { mutableStateOf<String?>(null) }
        ComposerTaskBarContent("preview", listOf(
            TaskItem("User", "我的待发 1") { Text("再检查一下结果") },
            TaskItem("Receipt", "子代理回执 1") { Text("文件整理完成") },
            TaskItem("goal", "目标", "目标 · 整理项目") { GoalDetails(Goal("整理项目")) },
            TaskItem("todo", "任务清单 8/12") { Text("检查文档") },
        ), expandedKey) { expandedKey = it }
    }
}
