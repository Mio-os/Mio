package com.mine.minechat.feature.chat.background

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.FlowExecution
import com.mine.minechat.core.model.FlowExecutionStatus
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.FlowNodePhase
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.component.*
import com.mine.minechat.feature.chat.message.parts.FlowRunSteps

@Composable
internal fun BackgroundFlowsDialog(onDismiss: () -> Unit) {
    FlowRunBrowser(LocalFlowRuns.current.value, onDismiss)
}

@Composable
private fun FlowRunBrowser(runs: List<FlowExecution>, onDismiss: () -> Unit) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var taskId by rememberSaveable(selectedId) { mutableStateOf<String?>(null) }
    val selected = runs.firstOrNull { it.id == selectedId }
    val activities = remember(selected) { selected?.activities().orEmpty() }
    val title = selected?.graph?.name ?: stringResource(R.string.chat_flow_runs)
    androidx.activity.compose.BackHandler(enabled = selected != null && taskId == null) { selectedId = null }
    BackgroundDialogScaffold(title = title, onDismiss = onDismiss) {
        if (selected == null) {
            FlowRunList(runs, onSelect = { selectedId = it.id })
        } else {
            TextButton(onClick = { selectedId = null }) { Text(stringResource(R.string.chat_flow_back_to_runs)) }
            Text(flowRunLabel(selected, activities.lastOrNull()))
            val time = remember(selected.startedAt) {
                java.text.DateFormat.getDateTimeInstance().format(java.util.Date(selected.startedAt))
            }
            Text(time, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
            FlowRunSteps(selected, activities, onSelectTask = { taskId = it.id }, showMain = true)
        }
    }
    selected?.tasks?.firstOrNull { it.id == taskId }?.let { task ->
        FlowTaskResultDialog(task, onDismiss = { taskId = null })
    }
}

@Composable
private fun FlowRunList(runs: List<FlowExecution>, onSelect: (FlowExecution) -> Unit) {
    if (runs.isEmpty()) {
        Text(stringResource(R.string.chat_flow_empty_runs))
        return
    }
    val ordered = remember(runs) { runs.sortedBy { it.status != FlowExecutionStatus.RUNNING } }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        ordered.forEach { run ->
            key(run.id) {
                val last = remember(run) { run.activities().lastOrNull() }
                val running = run.status == FlowExecutionStatus.RUNNING
                val status = if (running && last?.progress?.phase == FlowNodePhase.PARALLEL) {
                    stringResource(R.string.chat_flow_short_progress, last.completed, last.children.size)
                } else flowStatus(run.status)
                BackgroundWorkRow(run.graph.name, onClick = { onSelect(run) }, running = running, status = status)
            }
        }
    }
}

@Preview
@Composable
private fun FlowRunBrowserPreview() {
    MineChatTheme { FlowRunBrowser(listOf(FlowExecution("r", "s", "reply", FlowGraph(name = "整理资料"), "开始", 0)), {}) }
}
