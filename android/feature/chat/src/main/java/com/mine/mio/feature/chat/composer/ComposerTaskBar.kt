package com.mine.mio.feature.chat.composer

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.tweenSpec
import com.mine.mio.core.designsystem.theme.style.withFocusedStroke
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.tool.SessionTodoSource
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.TodoStatus
import com.mine.mio.feature.chat.ChatViewModel
import com.mine.mio.feature.chat.R
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import org.koin.compose.koinInject

private val chipMaxWidth = 148.dp
private val chipHeight = 34.dp
private val chipSelectedBorderWidth = 1.dp
private val contentPadding = 12.dp
private val headerVerticalPadding = 8.dp
private val detailMaxHeight = 180.dp
private const val detailHeightFraction = 0.34f
private const val panelExpandMs = 240
private const val panelCollapseMs = 200
private const val panelSwitchFadeInMs = 160
private const val panelSwitchFadeOutMs = 110
private const val panelSwitchSizeMs = 220
private const val chipColorAnimMs = 160
private const val surfaceFadeThreshold = 0.2f
private const val contentFadeDelay = 0.15f

internal class ComposerTaskBarState(
    val sessionId: String,
    val tasks: List<TaskItem>,
    val expandedKey: String?,
    val onSelect: (String?) -> Unit,
)

@Composable
internal fun rememberComposerTaskBarState(
    sessionId: String?,
    viewModel: ChatViewModel,
    activeRunId: String?,
    canPromote: Boolean,
): ComposerTaskBarState? {
    val sid = sessionId?.takeIf { it.isNotBlank() } ?: return null
    val api = koinInject<com.mine.mio.core.domain.api.MioApi>()
    val selection = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.mine.mio.core.domain.ChatSelection>() }
    val activeNodeId = selection?.activeNodeId?.collectAsStateWithLifecycle()?.value.orEmpty()
    val todos: SessionTodoSource = api.agent.todos
    // 目标工具把主会话和子代理目标都按会话 ID 写入应用内核。
    val presentation: AgentPresentation = api.agent.presentation
    return key(activeNodeId, sid) {
        val pending by remember(viewModel, activeNodeId, sid) { viewModel.pendingOf(sid) }.collectAsStateWithLifecycle(initialValue = emptyList())
        val goal by remember(presentation, activeNodeId, sid) { presentation.observeGoal(sid) }.collectAsStateWithLifecycle()
        val checklist by remember(todos, activeNodeId, sid) {
            flow {
                todos.preload(sid)
                emitAll(todos.list(sid))
            }
        }.collectAsStateWithLifecycle(initialValue = emptyList())

        val pendingTasks = pendingTaskItems(
            pending = pending,
            activeRunId = activeRunId,
            onPromote = if (canPromote) ({ id -> viewModel.onPromoteQueued(sid, id) }) else null,
            onStopAndSend = { runId, id -> viewModel.onStopAndSendPending(sid, runId, id) },
            onEdit = { viewModel.onEditQueued(sid, it) },
            onRemove = { viewModel.onRemoveQueued(sid, it) },
        )
        val goalTitle = stringResource(R.string.chat_task_goal)
        val todoTitle = stringResource(
            R.string.chat_task_todo, checklist.count { it.status == TodoStatus.COMPLETED }, checklist.size,
        )
        var expandedKey by remember(activeNodeId, sid) { mutableStateOf<String?>(null) }
        val tasks = buildList {
            addAll(pendingTasks)
            goal?.let { current -> add(TaskItem("goal", goalTitle, "$goalTitle · ${current.text}") { GoalDetails(current) }) }
            if (checklist.isNotEmpty()) add(TaskItem("todo", todoTitle) { TodoDetails(checklist) })
        }
        val activeTask = tasks.firstOrNull { it.key == expandedKey }
        LaunchedEffect(expandedKey, activeTask) {
            if (expandedKey != null && activeTask == null) expandedKey = null
        }
        ComposerTaskBarState(
            sessionId = sid,
            tasks = tasks,
            expandedKey = activeTask?.key,
            onSelect = { expandedKey = it },
        )
    }
}

internal data class TaskItem(
    val key: String,
    val title: String,
    val summary: String = title,
    val details: @Composable () -> Unit,
)

// 输入栏上方常驻小胶囊条：只承接 5 类小气泡，展开详情卡不在这里占位，避免撑高 bottomBar 顶起聊天记录。
@Composable
internal fun ComposerTaskChipRail(
    tasks: List<TaskItem>,
    expandedKey: String?,
    onSelect: (String?) -> Unit,
) {
    if (tasks.isEmpty()) return
    val railScroll = rememberScrollState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ComposerDimens.barMargin)
            .padding(bottom = ComposerDimens.cardBottomGap)
            .horizontalScroll(railScroll),
        horizontalArrangement = Arrangement.spacedBy(ComposerDimens.cardBottomGap),
    ) {
        tasks.forEach { task ->
            key(task.key) {
                val isSelected = task.key == expandedKey
                TaskChip(task.summary, isSelected) { onSelect(if (isSelected) null else task.key) }
            }
        }
    }
}

// 独立上层详情浮卡：叠放在聊天内容之上（不参与 bottomBar 高度测量），展开/收起不顶起消息列表。
@Composable
internal fun ComposerTaskOverlayPanel(
    sessionId: String,
    tasks: List<TaskItem>,
    expandedKey: String?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeTask = tasks.firstOrNull { it.key == expandedKey }
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = ComposerDimens.barMargin)) {
        val bodyHeight = (maxHeight * detailHeightFraction).coerceAtMost(detailMaxHeight)
        AnimatedTaskPanel(sessionId, activeTask, bodyHeight, onClose = onClose)
    }
}

@Composable
internal fun ComposerTaskBarContent(
    sessionId: String, tasks: List<TaskItem>, expandedKey: String?, onSelect: (String?) -> Unit,
) {
    val activeTask = tasks.firstOrNull { it.key == expandedKey }
    val expanded = activeTask?.key
    LaunchedEffect(expandedKey, expanded) {
        if (expandedKey != null && expanded == null) onSelect(null)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val imeHeight = with(density) { WindowInsets.ime.getBottom(density).toDp() }
        val bodyHeight = ((maxHeight - imeHeight).coerceAtLeast(0.dp) * detailHeightFraction)
            .coerceAtMost(detailMaxHeight)
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = ComposerDimens.barMargin)) {
                AnimatedTaskPanel(sessionId, activeTask, bodyHeight, onClose = { onSelect(null) })
            }
            ComposerTaskChipRail(tasks = tasks, expandedKey = expanded, onSelect = onSelect)
        }
    }
}

// 独立满宽详情卡：高度动画放在圆角 Surface 内侧，展开/收起零宽度拉伸、零折行重排、四角圆角全程完整。
@Composable
private fun AnimatedTaskPanel(
    sessionId: String,
    panel: TaskItem?,
    bodyHeight: Dp,
    onClose: () -> Unit,
) {
    val selection = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.mine.mio.core.domain.ChatSelection>() }
    val activeNodeId = selection?.activeNodeId?.collectAsStateWithLifecycle()?.value.orEmpty()
    var lastPanel by remember(activeNodeId, sessionId) { mutableStateOf(panel) }
    if (panel != null) lastPanel = panel

    val progress by animateFloatAsState(
        targetValue = if (panel != null) 1f else 0f,
        animationSpec = mioTween(if (panel != null) panelExpandMs else panelCollapseMs, easing = FastOutSlowInEasing),
        label = "taskPanelReveal",
    )
    val shown = panel ?: lastPanel
    if (shown == null || progress <= 0f) return

    val surfaceAlpha = (progress / surfaceFadeThreshold).coerceIn(0f, 1f)
    val contentAlpha = ((progress - contentFadeDelay) / (1f - contentFadeDelay)).coerceIn(0f, 1f)
    val settled = progress >= 0.999f
    val motion = MaterialTheme.mioMotion
    val reducedMotion = LocalReducedMotion.current

    Box(Modifier.fillMaxWidth().padding(bottom = ComposerDimens.cardBottomGap * progress).graphicsLayer { alpha = surfaceAlpha }) {
        TaskSurface(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().revealHeight(progress)) {
                AnimatedContent(
                    targetState = shown,
                    contentKey = { it.key },
                    transitionSpec = {
                        (fadeIn(motion.tweenSpec(panelSwitchFadeInMs, easing = FastOutSlowInEasing, reducedMotion = reducedMotion)) togetherWith
                            fadeOut(motion.tweenSpec(panelSwitchFadeOutMs, easing = FastOutSlowInEasing, reducedMotion = reducedMotion)))
                            .using(
                                SizeTransform(clip = true) { _, _ ->
                                    motion.tweenSpec(panelSwitchSizeMs, easing = FastOutSlowInEasing, reducedMotion = reducedMotion)
                                },
                            )
                    },
                    label = "taskPanelContent",
                ) { current ->
                    TaskPanelContent(current, bodyHeight, contentAlpha, settled, onClose)
                }
            }
        }
    }
}

// 内部按完整高度测量，只把外报高度乘以 fraction，使外层圆角 Surface 逐帧绘制完整圆角与描边。
private fun Modifier.revealHeight(fraction: Float): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val visibleHeight = (placeable.height * fraction).roundToInt().coerceAtLeast(0)
    layout(placeable.width, visibleHeight) {
        placeable.placeRelative(0, 0)
    }
}

@Composable
private fun TaskPanelContent(
    task: TaskItem, bodyHeight: Dp, alpha: Float, animateChanges: Boolean, onClose: () -> Unit,
) {
    val sizeMod = if (animateChanges) {
        Modifier.animateContentSize(mioTween(panelSwitchSizeMs, easing = FastOutSlowInEasing))
    } else {
        Modifier
    }
    Column(sizeMod.fillMaxWidth().graphicsLayer { this.alpha = alpha }) {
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

@Composable
private fun TaskChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val borderColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.styleColors.colorScheme.primary.copy(alpha = 0.72f) else Color.Transparent,
        animationSpec = mioTween(chipColorAnimMs, easing = FastOutSlowInEasing),
        label = "taskChipBorder",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.styleColors.colorScheme.primary else MaterialTheme.styleColors.colorScheme.onSurface,
        animationSpec = mioTween(chipColorAnimMs, easing = FastOutSlowInEasing),
        label = "taskChipText",
    )
    TaskSurface(
        modifier = Modifier.widthIn(max = chipMaxWidth).semantics { this.selected = selected },
        borderColor = borderColor.takeIf { it.alpha > 0f },
    ) {
        Row(
            Modifier.heightIn(min = chipHeight).clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = contentPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = textColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TaskSurface(modifier: Modifier, borderColor: Color? = null, content: @Composable () -> Unit) {
    val glass = LocalComposerGlass.current
    val kit = LocalMioStyleKit.current
    val baseStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, glass.hazeState)
    val style = if (borderColor != null) {
        baseStyle.withFocusedStroke(
            strokeColor = borderColor,
            minWidth = chipSelectedBorderWidth,
            fallbackHairline = kit.borders.hairline,
        )
    } else {
        baseStyle
    }
    val shape = kit.shapes.shapeFor(ComposerDimens.cardCorner)
    Box(modifier = modifier.surface(style, shape, glass.hazeState).clip(shape)) {
        content()
    }
}

@Preview
@Composable
private fun ComposerTaskBarPreview() {
    MioTheme {
        var expandedKey by remember { mutableStateOf<String?>(null) }
        ComposerTaskBarContent("preview", listOf(
            TaskItem("User", "我的待发 1") { Text("再检查一下结果") },
            TaskItem("Receipt", "子代理回执 1") { Text("文件整理完成") },
            TaskItem("goal", "目标", "目标 · 整理项目") { GoalDetails(Goal("整理项目")) },
            TaskItem("todo", "任务清单 8/12") { Text("检查文档") },
        ), expandedKey) { expandedKey = it }
    }
}
