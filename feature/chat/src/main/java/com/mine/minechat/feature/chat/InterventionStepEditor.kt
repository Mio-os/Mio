package com.mine.minechat.feature.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.*
import com.mine.minechat.core.model.*
import com.mine.minechat.feature.chat.navigation.InterventionStepRoute
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun InterventionStepScreen(route: InterventionStepRoute, fallback: SessionConfig?, onBack: () -> Unit, onOpenTools: (SessionConfig) -> Unit,
    toolsBody: @Composable (List<String>, (String, Boolean) -> Unit) -> Unit) {
    val vm: RunInterventionViewModel = koinViewModel(key = route.owner.toString()) { parametersOf(route.owner) }
    val config by vm.config.collectAsStateWithLifecycle(fallback)
    val choices by vm.choices.collectAsStateWithLifecycle(InterventionChoices())
    val error by vm.error.collectAsStateWithLifecycle()
    val steps = remember(config?.runInterventions) { config?.runInterventions.orEmpty().listedSteps() }
    val index = steps.indexOfFirst { it.id == route.stepId }
    val row = steps.getOrNull(index)
    val removed = config != null && row == null
    LaunchedEffect(removed) { if (removed) onBack() }
    val title = if (route.tools) "工具" else if (index >= 0) "步骤 ${index + 1}" else "步骤"
    SettingsPage(title, onBack) {
        val host = config ?: return@SettingsPage
        if (row == null) return@SettingsPage
        val step = row.step
        if (route.tools) {
            toolsBody(step.enabledGroups(host.localTools, choices)) { group, checked ->
                vm.updateStep(step.id) { saved, current ->
                    saved.toggleGroup(group, checked, current.localTools, choices)
                }
            }
        } else {
            InterventionStepFields(row.phase, step, host, choices, { vm.changePhase(step.id, it) }, { onOpenTools(host) }) { edit ->
                vm.updateStep(step.id) { saved, _ -> edit(saved) }
            }
            val trace by produceState<StepExecutionSummary?>(null, vm, step.id) { value = vm.lastExecution(step.id) }
            trace?.let { StepExecutionDetails(it, choices) }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

internal fun InterventionStep.enabledGroups(inherited: List<String>, choices: InterventionChoices): List<String> {
    val legacy = toolNames ?: return toolGroups ?: inherited
    return choices.namesByGroup.filterValues { names -> names.any { it in legacy } }.keys.toList()
}

internal fun InterventionStep.toggleGroup(group: String, checked: Boolean, inherited: List<String>,
    choices: InterventionChoices): InterventionStep {
    toolNames?.let { legacy ->
        val names = choices.namesByGroup[group].orEmpty()
        return copy(toolNames = if (checked) legacy + names else legacy - names)
    }
    val current = toolGroups ?: inherited
    return copy(toolGroups = if (checked) (current + group).distinct() else current - group)
}

@Composable
private fun InterventionStepFields(phase: RunPhase, step: InterventionStep, host: SessionConfig?,
    choices: InterventionChoices, changePhase: (RunPhase) -> Unit, tools: () -> Unit, change: ((InterventionStep) -> InterventionStep) -> Unit) {
    var picker by rememberSaveable { mutableStateOf("") }
    val preset = step.presetId.ifEmpty { host?.presetId.orEmpty() }
    val model = step.modelId.ifEmpty { host?.chatModelId.orEmpty() }
    val modelName = choices.models.find { it.id == model }?.displayName
    CardGroup(title = { Text("执行配置") }) {
        item(onClick = { picker = "phase" }, headlineContent = { Text("执行时机") },
            supportingContent = { WideCapsule(phase.title, "") })
        item(onClick = { picker = "preset" }, onLongClick = {
            if (step.presetId.isNotEmpty()) change { it.copy(presetId = "") }
        }, headlineContent = { Text("预设") }, supportingContent = {
            ConfigurationValue("组织本步的提示词和上下文") {
                WideCapsule(choices.presets.find { it.id == preset }?.label, if (preset.isEmpty()) "沿用会话" else "未找到")
            }
        })
        item(onClick = { picker = "model" }, onLongClick = {
            if (step.modelId.isNotEmpty()) change { it.copy(modelId = "") }
        }, headlineContent = {
            AppPopover(expanded = picker == "model", onDismiss = { picker = "" }) {
                Text("聊天模型")
                ModelSelectMenu(choices.models, model, { id ->
                    change { it.copy(modelId = id) }
                    picker = ""
                }, { picker = "" }, expanded = picker == "model")
            }
        }, supportingContent = {
            ConfigurationValue(if (step.modelId.isEmpty()) "沿用会话" else "执行本步的模型") {
                ModelCapsule(modelName, if (model.isEmpty()) "未选择" else "未找到")
            }
        })
        item(headlineContent = { Text("读取上下文") }, supportingContent = { StepContextField(step, change) })
        item(onClick = tools, onLongClick = {
            if (step.toolGroups != null || step.toolNames != null) change { it.copy(toolNames = null, toolGroups = null) }
        }, headlineContent = { Text("工具") }, supportingContent = {
            ConfigurationValue("本步可调用的工具") {
                val summary = step.toolNames?.let { "${it.size} 个工具" } ?: step.toolGroups?.let { "${it.size} 个工具组" }
                WideCapsule(summary, "沿用会话")
            }
        })
        if (phase == RunPhase.BEFORE_COMMIT) item(headlineContent = { Text("用步骤结果更新回复") }, trailingContent = {
            Switch(step.updateReply, { checked -> change { it.copy(updateReply = checked) } })
        })
    }
    if (step.instruction.isNotBlank()) {
        Text(step.instruction)
        TextButton(onClick = { change { it.copy(instruction = "") } }) { Text("清除旧版指令") }
    }
    if (picker == "phase") SingleOptionPickerDialog("执行时机", phaseOptions, phase.name,
        { id -> changePhase(RunPhase.valueOf(id)) }, { picker = "" })
    if (picker == "preset") SingleOptionPickerDialog("预设", choices.presets, preset,
        { id -> change { it.copy(presetId = id) } }, { picker = "" }, emptyMessage = stringResource(R.string.chat_intervention_empty))
}

private val RunPhase.title get() = if (this == RunPhase.BEFORE_MAIN) "主任务开始前" else "主回复提交前"
private val phaseOptions = RunPhase.entries.map { OptionPickerItem(it.name, it.title) }
private val contextOptions = listOf(StepContext.BRANCH, StepContext.NONE, StepContext.MESSAGES)
private val countLabels = INTERVENTION_MESSAGE_COUNTS.map { "$it 条" }

@Composable
private fun StepContextField(step: InterventionStep, change: ((InterventionStep) -> InterventionStep) -> Unit) {
    var showCount by rememberSaveable(step.id) { mutableStateOf(false) }
    val selected = if (step.context == StepContext.CURRENT) StepContext.MESSAGES else step.context
    val count = if (step.context == StepContext.CURRENT) 1 else step.effectiveMessageCount
    val description = when (selected) {
        StepContext.NONE -> "不读取会话消息"
        StepContext.REPLY, StepContext.RECENT -> step.contextLabel()
        else -> "当前分支的消息，本轮输入计为一条"
    }
    ConfigurationValue(description) {
        SegmentedChoiceRow(options = contextOptions, selected = selected, onSelect = { mode ->
            showCount = false
            change { it.copy(context = mode, messageCount = if (it.context == StepContext.CURRENT) 1 else it.effectiveMessageCount) }
        }, label = {
            when (it) {
                StepContext.BRANCH -> "全部"
                StepContext.NONE -> "空"
                else -> "指定"
            }
        })
        AnimatedVisibility(visible = selected == StepContext.MESSAGES) {
            WideCapsule("$count 条", "", Modifier.clip(CircleShape).clickable { showCount = true })
        }
    }
    if (showCount && selected == StepContext.MESSAGES) {
        WheelSheet("消息条数", countLabels, INTERVENTION_MESSAGE_COUNTS.indexOf(count), { index ->
            val value = INTERVENTION_MESSAGE_COUNTS.first + index
            change { it.copy(context = StepContext.MESSAGES, messageCount = value) }
            showCount = false
        }, { showCount = false })
    }
}

@Composable
private fun StepExecutionDetails(trace: StepExecutionSummary, choices: InterventionChoices) {
    val status = when (trace.status) {
        "completed" -> "已完成"
        "failed" -> "失败"
        "cancelled" -> "已取消"
        else -> "已开始"
    }
    Text("最近一次执行", style = MaterialTheme.typography.titleMedium)
    val time = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(trace.time))
    Text("$status · $time")
    val model = choices.models.find { it.id == trace.modelId }?.displayName ?: "会话模型"
    Text("$model · ${choices.presets.label(trace.presetId, "默认预设")} · 历史 ${trace.historyMessages} 条")
    if (trace.tools.isNotEmpty()) Text(trace.tools.joinToString("、") { name -> choices.tools.find { it.id == name }?.label ?: name })
    if (trace.status == "failed") Text(trace.detail)
}

@Preview
@Composable
private fun StepEditorPreview() {
    SettingsPage("步骤 1", {}) {
        InterventionStepFields(RunPhase.BEFORE_MAIN, InterventionStep("one", context = StepContext.BRANCH),
            null, InterventionChoices(), {}, {}, {})
    }
}
