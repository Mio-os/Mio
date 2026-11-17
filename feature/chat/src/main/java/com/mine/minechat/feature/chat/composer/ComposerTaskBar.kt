package com.mine.minechat.feature.chat.composer

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.domain.tool.TodoListStore
import com.mine.minechat.core.kernel.AgentKernel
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
internal fun ComposerTaskBar(sessionId: String, viewModel: ChatViewModel, canPromote: Boolean) {
    val todos: TodoListStore = koinInject()
    // 目标工具把主会话和子代理目标都按会话 ID 写入应用内核。
    val kernel: AgentKernel = koinInject()
    key(sessionId) {
        val pending by remember(viewModel, sessionId) { viewModel.pendingOf(sessionId) }.collectAsStateWithLifecycle()
        val goal by remember(kernel, sessionId) { kernel.observeGoal(sessionId) }.collectAsStateWithLifecycle()
        val checklist by remember(todos, sessionId) {
            flow {
                todos.preload(sessionId)
                emitAll(todos.list(sessionId))
            }
        }.collectAsStateWithLifecycle(initialValue = emptyList())

        val queueTitle = stringResource(R.string.chat_task_queue, pending.size)
        val goalTitle = stringResource(R.string.chat_task_goal)
        val todoTitle = stringResource(
            R.string.chat_task_todo, checklist.count { it.status == TodoStatus.COMPLETED }, checklist.size,
        )
        ComposerTaskBarContent(sessionId, buildList {
            if (pending.isNotEmpty()) add(TaskItem("queue", queueTitle) {
                QueueDetails(
                    pending = pending,
                    canPromote = canPromote,
                    onPromote = { viewModel.onPromoteQueued(sessionId, it) },
                    onEdit = { viewModel.onEditQueued(sessionId, it) },
                    onRemove = { viewModel.onRemoveQueued(sessionId, it) },
                )
            })
            goal?.let { current -> add(TaskItem("goal", goalTitle, "$goalTitle · ${current.text}") { GoalDetails(current) }) }
            if (checklist.isNotEmpty()) add(TaskItem("todo", todoTitle) { TodoDetails(checklist) })
        })
    }
}

private data class TaskItem(
    val key: String,
    val title: String,
    val summary: String = title,
    val details: @Composable () -> Unit,
)

@Composable
private fun ComposerTaskBarContent(sessionId: String, tasks: List<TaskItem>) {
    var expandedKey by remember { mutableStateOf<String?>(null) }
    val expanded = tasks.firstOrNull { it.key == expandedKey }?.key
    LaunchedEffect(expandedKey, expanded) {
        if (expanded == null) expandedKey = null
    }
    val scroll = rememberScrollState()
    SharedTransitionLayout {
        Column(Modifier.padding(horizontal = ComposerDimens.barMargin)) {
            AnimatedContent(
                targetState = expanded,
                transitionSpec = {
                    (fadeIn(tween(sharedAnimationMs)) togetherWith fadeOut(tween(sharedAnimationMs)))
                        .using(SizeTransform(clip = false) { _, _ -> tween(sharedAnimationMs, easing = LinearEasing) })
                },
                label = "Task details",
            ) { taskKey ->
                val latest = tasks.firstOrNull { it.key == taskKey }
                val memory = remember { TaskPanelMemory(latest) }
                if (latest != null) SideEffect { memory.item = latest }
                val task = latest ?: memory.item
                if (task != null) {
                    val shared = Modifier.padding(bottom = ComposerDimens.cardBottomGap).sharedBounds(
                        rememberSharedContentState(sessionId to task.key), this,
                        resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
                        boundsTransform = { _, _ -> tween(sharedAnimationMs) },
                    )
                    TaskPanel(task, shared, onClose = { expandedKey = null })
                }
            }
            Row(Modifier.horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(ComposerDimens.cardBottomGap)) {
                tasks.forEach { task ->
                    key(task.key) {
                        AnimatedVisibility(
                            visible = task.key != expanded,
                            enter = expandIn(tween(sharedAnimationMs), Alignment.TopStart, clip = false),
                            exit = shrinkOut(tween(sharedAnimationMs), Alignment.TopStart, clip = false),
                        ) {
                            val shared = Modifier.padding(bottom = ComposerDimens.cardBottomGap).sharedBounds(
                                rememberSharedContentState(sessionId to task.key), this,
                                resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
                                boundsTransform = { _, _ -> tween(sharedAnimationMs) },
                            )
                            TaskChip(task.summary, shared) { expandedKey = task.key }
                        }
                    }
                }
            }
        }
    }
}

private class TaskPanelMemory(var item: TaskItem?)

@Composable
private fun TaskPanel(task: TaskItem, modifier: Modifier, onClose: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val imeHeight = with(density) { WindowInsets.ime.getBottom(density).toDp() }
        val bodyHeight = ((maxHeight - imeHeight).coerceAtLeast(0.dp) * detailHeightFraction)
            .coerceAtMost(detailMaxHeight)
        TaskSurface(modifier.fillMaxWidth()) {
            Column(Modifier.animateContentSize(tween(panelAnimationMs, easing = LinearEasing))) {
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClose)
                        .padding(horizontal = contentPadding, vertical = headerVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(task.title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Text(stringResource(R.string.chat_task_collapse), style = MaterialTheme.typography.labelMedium)
                }
                key(task.key) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = bodyHeight).verticalScroll(rememberScrollState())
                            .padding(start = contentPadding, end = contentPadding, bottom = headerVerticalPadding),
                    ) { task.details() }
                }
            }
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
        ComposerTaskBarContent("preview", listOf(
            TaskItem("queue", "待发送 1") { Text("再检查一下结果") },
            TaskItem("goal", "目标", "目标 · 整理项目") { GoalDetails(Goal("整理项目")) },
            TaskItem("todo", "任务清单 8/12") { Text("检查文档") },
        ))
    }
}
