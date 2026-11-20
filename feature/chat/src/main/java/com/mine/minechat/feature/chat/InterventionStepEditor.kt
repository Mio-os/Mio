package com.mine.minechat.feature.chat

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.*
import com.mine.minechat.core.designsystem.theme.Dimens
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
    val steps = config?.runInterventions?.find { it.phase == route.phase }?.steps
    val step = steps?.find { it.id == route.stepId }
    val removed = config != null && step == null
    LaunchedEffect(removed) { if (removed) onBack() }
    val index = steps?.indexOfFirst { it.id == route.stepId } ?: -1
    val title = if (route.tools) "工具" else if (index >= 0) "步骤 ${index + 1}" else "步骤"
    SettingsPage(title, onBack) {
        val host = config ?: return@SettingsPage
        if (step == null) return@SettingsPage
        if (route.tools) {
            toolsBody(step.enabledGroups(host.localTools, choices)) { group, checked ->
                vm.updateStep(route.phase, step.id) { saved, current ->
                    saved.toggleGroup(group, checked, current.localTools, choices)
                }
            }
        } else {
            InterventionStepFields(route.phase, step, host, choices, { onOpenTools(host) }) { edit ->
                vm.updateStep(route.phase, step.id) { saved, _ -> edit(saved) }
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
    choices: InterventionChoices, tools: () -> Unit, change: ((InterventionStep) -> InterventionStep) -> Unit) {
    var picker by rememberSaveable { mutableStateOf("") }
    val preset = step.presetId.ifEmpty { host?.presetId.orEmpty() }
    val model = step.modelId.ifEmpty { host?.chatModelId.orEmpty() }
    val modelName = choices.models.find { it.id == model }?.displayName
    ConfigField("预设", "组织本步的提示词和上下文", { picker = "preset" },
        if (step.presetId.isEmpty()) null else ({ change { it.copy(presetId = "") } })) {
        WideCapsule(choices.presets.find { it.id == preset }?.label, if (preset.isEmpty()) "沿用" else "未找到")
    }
    AppPopover(expanded = picker == "model", onDismiss = { picker = "" }) {
        ConfigField("聊天模型", "执行本步的模型", { picker = "model" },
            if (step.modelId.isEmpty()) null else ({ change { it.copy(modelId = "") } })) {
            ModelCapsule(modelName, if (model.isEmpty()) "沿用" else "未找到")
        }
        ModelSelectMenu(choices.models, model, { id -> change { it.copy(modelId = id) }; picker = "" },
            { picker = "" }, expanded = picker == "model",
            onDeselect = if (step.modelId.isEmpty()) null else ({ change { it.copy(modelId = "") }; picker = "" }))
    }
    ConfigField("读取上下文", "当前分支的消息，本轮输入计为一条", { picker = "context" }) {
        WideCapsule(step.contextLabel(), "全部")
    }
    ConfigField("工具", "本步可调用的工具", tools,
        if (step.toolGroups == null && step.toolNames == null) null else ({ change { it.copy(toolNames = null, toolGroups = null) } })) {
        val groups = step.toolGroups
        val names = step.toolNames
        val summary = when {
            names != null -> "${names.size} 个工具"
            groups != null -> "${groups.size} 个工具组"
            else -> null
        }
        WideCapsule(summary, "沿用")
    }
    if (phase == RunPhase.BEFORE_COMMIT) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("用步骤结果更新回复", Modifier.weight(1f))
        Switch(step.updateReply, { checked -> change { it.copy(updateReply = checked) } })
    }
    if (step.instruction.isNotBlank()) {
        Text(step.instruction)
        TextButton(onClick = { change { it.copy(instruction = "") } }) { Text("清除旧版指令") }
    }
    when (picker) {
        "preset" -> SingleOptionPickerDialog("预设", choices.presets, preset,
            { id -> change { it.copy(presetId = id) } }, { picker = "" }, emptyMessage = stringResource(R.string.chat_intervention_empty))
        "context" -> ContextWheel(step, { count ->
            change { it.copy(context = if (count == 0) StepContext.BRANCH else StepContext.MESSAGES, messageCount = count.coerceAtLeast(1)) }
        }) { picker = "" }
    }
}

@Composable
private fun ConfigField(title: String, description: String, click: () -> Unit, reset: (() -> Unit)? = null,
    capsule: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().combinedClickable(onClick = click, onLongClick = reset, onLongClickLabel = "沿用")
        .padding(vertical = Dimens.spacingS), verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        ConfigurationValue(description, capsule)
    }
}

@Composable
private fun ContextWheel(step: InterventionStep, select: (Int) -> Unit, close: () -> Unit) {
    val count = when (step.context) {
        StepContext.CURRENT -> 1
        StepContext.BRANCH -> 0
        StepContext.MESSAGES -> step.messageCount
        else -> -1
    }
    val values = remember(count) { ((0..200).toList() + count).distinct().sorted() }
    val entries = remember(values, step.context, step.recentTurns) {
        values.map { when (it) { -1 -> step.contextLabel(); 0 -> "全部"; else -> "$it 条" } }
    }
    WheelSheet("读取上下文", entries, values.indexOf(count), { index ->
        if (values[index] >= 0) select(values[index])
        close()
    }, close)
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
            null, InterventionChoices(), {}, {})
    }
}
