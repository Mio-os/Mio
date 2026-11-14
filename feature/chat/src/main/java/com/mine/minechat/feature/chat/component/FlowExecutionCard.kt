package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.FlowExecutionRepository
import com.mine.minechat.core.model.*
import com.mine.minechat.feature.chat.R
import org.koin.compose.koinInject

// 始终从数据库快照读取，换页/重启仍可回看；不把四路流式内容混进主回复。
@Composable
internal fun FlowExecutionCard(sessionId: String?, repository: FlowExecutionRepository = koinInject()) {
    if (sessionId == null) return
    val source = remember(sessionId, repository) { repository.observe(sessionId) }
    val runs by source.collectAsStateWithLifecycle(initialValue = emptyList())
    val latest = runs.firstOrNull { it.graph.nodes.any { n -> n.parallelTasks.isNotEmpty() } } ?: return
    var opened by remember(sessionId) { mutableStateOf(false) }
    TextButton(onClick = { opened = true }) {
        Text(stringResource(R.string.chat_flow_record_summary, latest.graph.name, flowStatus(latest.status),
            latest.tasks.count { it.status == FlowExecutionStatus.SUCCEEDED }, latest.tasks.size))
    }
    if (opened) FlowExecutionRecords(runs, onDismiss = { opened = false })
}

@Composable
private fun FlowExecutionRecords(runs: List<FlowExecution>, onDismiss: () -> Unit) {
    var selected by remember { mutableStateOf<String?>(null) }
    var taskId by remember { mutableStateOf<String?>(null) }
    val run = runs.firstOrNull { it.id == selected } ?: runs.firstOrNull() ?: return
    val task = run.tasks.firstOrNull { it.id == taskId }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.chat_flow_records)) }, text = {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            items(runs, key = { it.id }) { item ->
                TextButton(onClick = { selected = item.id; taskId = null }) {
                    Text("${item.graph.name} · ${flowStatus(item.status)} · ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.startedAt))}")
                }
            }
            item { Text(run.error ?: stringResource(R.string.chat_flow_task_list)) }
            items(run.tasks, key = { it.id }) { item ->
                EntityCard(title = item.name, subtitle = flowStatus(item.status), onClick = { taskId = item.id })
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.chat_flow_close)) } })
    if (task != null) FlowTaskResultDialog(task, onDismiss = { taskId = null })
}

@Composable
internal fun flowStatus(status: FlowExecutionStatus): String = stringResource(when (status) {
    FlowExecutionStatus.QUEUED -> R.string.chat_flow_queued
    FlowExecutionStatus.RUNNING -> R.string.chat_flow_running
    FlowExecutionStatus.SUCCEEDED -> R.string.chat_flow_succeeded
    FlowExecutionStatus.FAILED -> R.string.chat_flow_failed
    FlowExecutionStatus.CANCELLED -> R.string.chat_flow_cancelled
    FlowExecutionStatus.INTERRUPTED -> R.string.chat_flow_interrupted
})

@Preview
@Composable
private fun FlowExecutionRecordsPreview() {
    MineChatTheme {
        FlowExecutionRecords(listOf(FlowExecution("r", "s", "m", FlowGraph(name = "信息提取"), "任务", 0)), {})
    }
}
