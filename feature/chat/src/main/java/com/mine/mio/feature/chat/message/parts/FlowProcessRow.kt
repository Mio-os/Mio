package com.mine.mio.feature.chat.message.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.*
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.background.BackgroundWorkRow
import com.mine.mio.feature.chat.component.*
import com.mine.mio.feature.chat.message.LocalListAnchor
import com.mine.mio.feature.chat.message.rememberReadingToken

@Composable
internal fun FlowProcessRow(run: FlowExecution) {
    var expanded by rememberSaveable(run.id) { mutableStateOf(false) }
    var userToggled by remember(run.id) { mutableStateOf(false) }
    var taskId by rememberSaveable(run.id) { mutableStateOf<String?>(null) }
    val activities = remember(run) { run.activities() }
    val running = run.status == FlowExecutionStatus.RUNNING
    rememberReadingToken(active = expanded && userToggled, listAnchor = LocalListAnchor.current)
    Column(Modifier.fillMaxWidth()) {
        ProcessFoldHeader(flowRunLabel(run, activities.lastOrNull()), AppIcons.Settings_Flow,
            running, expanded) { userToggled = true; expanded = !expanded }
        RevealBox(visible = expanded) {
            FlowRunSteps(run, activities, onSelectTask = { taskId = it.id })
        }
    }
    run.tasks.firstOrNull { it.id == taskId }?.let { task ->
        FlowTaskResultDialog(task, onDismiss = { taskId = null })
    }
}

@Composable
internal fun FlowRunSteps(
    run: FlowExecution, activities: List<FlowNodeActivity>, onSelectTask: (FlowTaskExecution) -> Unit,
    showMain: Boolean = false,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        activities.forEach { activity ->
            key(activity.node.id) {
                Text(flowNodeLabel(run, activity), style = MaterialTheme.typography.labelMedium)
                activity.children.forEach { child ->
                    val task = child.task
                    if (task == null) {
                        Text(stringResource(R.string.chat_flow_node_status, child.name, flowStatus(FlowExecutionStatus.QUEUED)),
                            style = MaterialTheme.typography.bodySmall)
                    } else FlowTaskLink(task, onSelectTask)
                }
                if (showMain) activity.main?.let { FlowTaskLink(it, onSelectTask) }
            }
        }
        run.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun FlowTaskLink(task: FlowTaskExecution, onSelectTask: (FlowTaskExecution) -> Unit) {
    BackgroundWorkRow(task.name, onClick = { onSelectTask(task) },
        running = task.status == FlowExecutionStatus.RUNNING, status = flowStatus(task.status))
}

@Preview
@Composable
private fun FlowProcessRowPreview() {
    val node = FlowNode("n", "分析", parallelTasks = listOf(FlowInfoTask("a", "整理"), FlowInfoTask("b", "检查")))
    MioTheme {
        FlowProcessRow(FlowExecution("r", "s", "reply", FlowGraph(nodes = listOf(node)), "开始", 0,
            nodes = listOf(FlowNodeProgress("n", FlowNodePhase.PARALLEL))))
    }
}
