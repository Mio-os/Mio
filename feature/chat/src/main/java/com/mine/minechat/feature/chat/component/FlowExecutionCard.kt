package com.mine.minechat.feature.chat.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.domain.repository.FlowExecutionRepository
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.FlowExecution
import com.mine.minechat.core.model.FlowExecutionStatus
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.core.model.FlowNodePhase
import com.mine.minechat.core.model.FlowNodeProgress
import com.mine.minechat.core.model.FlowTaskExecution
import com.mine.minechat.feature.chat.R
import kotlinx.coroutines.flow.flowOf
import org.koin.compose.koinInject

internal val LocalFlowRuns = compositionLocalOf<State<List<FlowExecution>>> { mutableStateOf(emptyList()) }

@Composable
internal fun rememberSessionFlowRuns(
    sessionId: String?, repository: FlowExecutionRepository = koinInject(),
): State<List<FlowExecution>> {
    val source = remember(sessionId, repository) {
        if (sessionId == null) flowOf(emptyList()) else repository.observe(sessionId)
    }
    val observed = source.collectAsStateWithLifecycle(initialValue = emptyList())
    return remember(observed, sessionId) {
        androidx.compose.runtime.derivedStateOf {
            observed.value.filter { it.sessionId == sessionId }
        }
    }
}

internal fun flowRunsByMessage(runs: List<FlowExecution>, messages: List<ChatMessage>): Map<String, FlowExecution> {
    if (runs.isEmpty()) return emptyMap()
    val visibleIds = messages.mapTo(HashSet()) { it.id }
    return buildMap {
        runs.forEach { run ->
            val anchor = when {
                run.replyId in visibleIds -> run.replyId
                run.status == FlowExecutionStatus.SUCCEEDED -> null
                run.replacedReplyId != null && run.replacedReplyId in visibleIds -> run.replacedReplyId
                else -> run.userMessageId?.takeIf { it in visibleIds }
            }
            if (anchor != null) putIfAbsent(anchor, run)
        }
    }
}

internal data class FlowNodeActivity(
    val node: FlowNode,
    val progress: FlowNodeProgress?,
    val children: List<FlowChildActivity>,
    val main: FlowTaskExecution?,
) {
    val completed: Int get() = children.count { it.task?.status == FlowExecutionStatus.SUCCEEDED }
    val failed: FlowChildActivity? get() = children.firstOrNull { it.task?.status == FlowExecutionStatus.FAILED }
}

internal data class FlowChildActivity(val name: String, val task: FlowTaskExecution?)

internal fun FlowExecution.activities(): List<FlowNodeActivity> {
    val nodeIds = if (nodes.isEmpty()) tasks.map { it.nodeId }.distinct() else nodes.map { it.nodeId }
    val graphNodes = graph.nodes.associateBy { it.id }
    val progress = nodes.associateBy { it.nodeId }
    val taskById = tasks.associateBy { it.id }
    return nodeIds.map { nodeId ->
        val node = graphNodes.getValue(nodeId)
        val prefix = "$id/$nodeId/"
        val children = node.parallelTasks.map { FlowChildActivity(it.name, taskById[prefix + it.id]) }
        FlowNodeActivity(node, progress[nodeId], children, taskById[prefix + "main"])
    }
}

@Composable
internal fun flowRunLabel(run: FlowExecution, last: FlowNodeActivity?): String {
    if (last == null) return flowStatus(run.status)
    val name = last.node.name
    val failed = last.failed
    if (run.status == FlowExecutionStatus.FAILED && failed != null) {
        return stringResource(R.string.chat_flow_child_failed, name, failed.name)
    }
    if (run.status == FlowExecutionStatus.SUCCEEDED && last.children.isNotEmpty()) {
        return stringResource(R.string.chat_flow_parallel_done, name, last.completed, last.children.size)
    }
    return if (run.status == FlowExecutionStatus.RUNNING) flowNodeLabel(run, last)
    else stringResource(R.string.chat_flow_node_status, name, flowStatus(run.status))
}

@Composable
internal fun flowNodeLabel(run: FlowExecution, activity: FlowNodeActivity): String {
    val name = activity.node.name
    val progress = activity.progress
    val next = run.graph.nodes.firstOrNull { it.id == progress?.nextNodeId }?.name.orEmpty()
    return when (progress?.phase) {
        FlowNodePhase.PARALLEL -> stringResource(R.string.chat_flow_parallel_progress, name, activity.completed, activity.children.size)
        FlowNodePhase.MAIN -> stringResource(R.string.chat_flow_main_progress, name)
        FlowNodePhase.ADVANCING -> stringResource(R.string.chat_flow_advancing, name, next)
        FlowNodePhase.ROUTED -> stringResource(R.string.chat_flow_routed, name,
            progress.routeLabel?.takeIf { it.isNotBlank() } ?: stringResource(R.string.chat_flow_default_route), next)
        FlowNodePhase.DONE -> stringResource(R.string.chat_flow_node_status, name, flowStatus(FlowExecutionStatus.SUCCEEDED))
        null -> stringResource(R.string.chat_flow_node_status, name, flowStatus(activity.main?.status ?: run.status))
    }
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
