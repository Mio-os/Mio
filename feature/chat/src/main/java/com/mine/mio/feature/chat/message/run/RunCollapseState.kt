package com.mine.mio.feature.chat.message.run

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable

/**
 * 会话级折叠状态单一真源（外层 Run 折叠 / 过程区折叠 / 单步详情折叠三层完全独立）：
 * - 外层 Run 默认展开；用户折叠后，流式推进与完结绝不自动展开；
 * - 过程区（思考+工具步骤表）默认收成 1 行；点击展开平铺；
 * - 单步思考/工具详情默认收起；点击行内展开。
 */
@Stable
internal class RunCollapseState(
    private val collapsedRunsState: MutableState<List<String>> = mutableStateOf(emptyList()),
    private val expandedProcessesState: MutableState<List<String>> = mutableStateOf(emptyList()),
    private val expandedStepsState: MutableState<List<String>> = mutableStateOf(emptyList()),
) {
    private val stepAdapters = HashMap<String, MutableState<Boolean>>()

    fun isRunCollapsed(runId: String): Boolean = runId in collapsedRunsState.value

    fun toggleRun(runId: String) {
        val current = collapsedRunsState.value
        collapsedRunsState.value = if (runId in current) current - runId else current + runId
    }

    fun setRunCollapsed(runId: String, collapsed: Boolean) {
        val current = collapsedRunsState.value
        if (collapsed && runId !in current) {
            collapsedRunsState.value = current + runId
        } else if (!collapsed && runId in current) {
            collapsedRunsState.value = current - runId
        }
    }

    fun isProcessExpanded(processKey: String): Boolean = processKey in expandedProcessesState.value

    fun toggleProcess(processKey: String) {
        val current = expandedProcessesState.value
        expandedProcessesState.value = if (processKey in current) current - processKey else current + processKey
    }

    fun stepState(stepKey: String): MutableState<Boolean> = stepAdapters.getOrPut(stepKey) {
        object : MutableState<Boolean> {
            override var value: Boolean
                get() = stepKey in expandedStepsState.value
                set(next) {
                    val cur = expandedStepsState.value
                    expandedStepsState.value = if (next) {
                        if (stepKey in cur) cur else cur + stepKey
                    } else {
                        cur - stepKey
                    }
                }

            override fun component1(): Boolean = value
            override fun component2(): (Boolean) -> Unit = { value = it }
        }
    }
}

@Composable
internal fun rememberRunCollapseState(sessionId: String): RunCollapseState {
    val collapsedRuns = rememberSaveable(sessionId) { mutableStateOf(emptyList<String>()) }
    val expandedProcesses = rememberSaveable(sessionId) { mutableStateOf(emptyList<String>()) }
    val expandedSteps = rememberSaveable(sessionId) { mutableStateOf(emptyList<String>()) }
    return remember(sessionId) { RunCollapseState(collapsedRuns, expandedProcesses, expandedSteps) }
}
