package com.mine.minechat.feature.chat

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.KeyboardType
import com.mine.minechat.core.designsystem.component.*
import com.mine.minechat.core.model.*

@Composable
internal fun InterventionStepEditor(edit: StepEdit, choices: InterventionChoices, count: Int, feedback: String, saving: Boolean, trace: StepExecutionSummary?,
    change: (StepEdit) -> Unit, close: () -> Unit, save: () -> Unit, remove: () -> Unit) {
    val step = edit.step
    fun update(next: InterventionStep) = change(edit.copy(step = next))
    var picker by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf(false) }
    var turns by rememberSaveable(step.id) { mutableStateOf(step.recentTurns.toString()) }
    val valid = step.context != StepContext.RECENT || (turns.toIntOrNull() ?: 0) > 0
    val hasOldInstruction = rememberSaveable(step.id) { edit.existing && step.instruction.isNotBlank() }
    SettingsPage(if (edit.existing) "编辑步骤" else "添加步骤", { if (!saving) close() }, topBarActions = {
        TextButton(onClick = save, enabled = valid && !saving) { Text("保存") }
    }) {
        if (edit.replaceLegacy) Text("保存后替换旧版动作")
        if (hasOldInstruction) EditorTextField("旧版指令", step.instruction, { update(step.copy(instruction = it)) }, minLines = 2)
        CardGroup(title = { Text("执行配置") }) {
            item(onClick = { picker = "preset" }, headlineContent = { Text("预设") },
                supportingContent = { Text(choices.presets.label(step.presetId, "沿用会话预设")) })
            item(onClick = { picker = "model" }, headlineContent = { Text("聊天模型") },
                supportingContent = { Text(choices.models.label(step.modelId, "沿用会话模型")) })
            item(onClick = { picker = "context" }, headlineContent = { Text("读取上下文") }, supportingContent = { Text(step.contextLabel()) })
            if (step.context == StepContext.RECENT) item(headlineContent = {
                EditorTextField("已完成的历史轮数", turns, { value ->
                    turns = value
                    value.toIntOrNull()?.takeIf { it > 0 }?.let { update(step.copy(recentTurns = it)) }
                }, keyboardType = KeyboardType.Number, maxLines = 1)
            })
            item(onClick = { picker = "tools" }, headlineContent = { Text("可用工具") },
                supportingContent = { Text(toolSummary(step.toolNames, choices, "沿用会话工具")) })
            item(onClick = { picker = "required" }, headlineContent = { Text("必须成功调用") },
                supportingContent = { Text(toolSummary(step.requiredTools, choices, "")) })
        }
        CardGroup(title = { Text(edit.phase.title) }) {
            item(onClick = { picker = "position" }, headlineContent = { Text("执行顺序") }, supportingContent = { Text("第 ${edit.index + 1} 步") })
            item(headlineContent = { Text("启用步骤") }, trailingContent = { Switch(step.enabled, { update(step.copy(enabled = it)) }) })
            if (edit.phase == RunPhase.BEFORE_COMMIT) item(headlineContent = { Text("用步骤结果更新回复") },
                trailingContent = { Switch(step.updateReply, { update(step.copy(updateReply = it)) }) })
        }
        if (trace != null) StepExecutionDetails(trace, choices)
        if (feedback.isNotEmpty()) Text(feedback, color = MaterialTheme.colorScheme.error)
        if (edit.existing) TextButton(onClick = { confirm = true }, enabled = !saving) { Text("删除步骤") }
    }
    if (picker.isNotEmpty()) StepPicker(picker, edit, choices, count, change) { picker = "" }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("删除这个步骤？") },
        confirmButton = { TextButton(onClick = { confirm = false; remove() }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
}

private fun toolSummary(names: Set<String>?, choices: InterventionChoices, inherited: String): String = when {
    names == null -> inherited
    names.isEmpty() -> "无"
    else -> names.joinToString("、") { name -> choices.tools.find { it.id == name }?.label ?: name }
}

@Composable
private fun StepPicker(kind: String, edit: StepEdit, choices: InterventionChoices, count: Int,
    change: (StepEdit) -> Unit, close: () -> Unit) {
    val step = edit.step
    fun update(next: InterventionStep) = change(edit.copy(step = next))
    val inherited = OptionPickerItem("", "沿用会话配置")
    when (kind) {
        "preset", "model" -> {
            val preset = kind == "preset"
            SingleOptionPickerDialog(if (preset) "选择预设" else "选择聊天模型",
                listOf(inherited) + if (preset) choices.presets else choices.models, if (preset) step.presetId else step.modelId,
                { update(if (preset) step.copy(presetId = it) else step.copy(modelId = it)) }, close)
        }
        "context" -> SingleOptionPickerDialog("读取上下文", StepContext.entries.filter {
            it != StepContext.REPLY || edit.phase == RunPhase.BEFORE_COMMIT
        }.map { OptionPickerItem(it.name, step.copy(context = it).contextLabel()) }, step.context.name,
            { update(step.copy(context = StepContext.valueOf(it))) }, close)
        "position" -> SingleOptionPickerDialog("执行顺序", List(if (edit.existing) count else count + 1) {
            OptionPickerItem(it.toString(), "第 ${it + 1} 步")
        }, edit.index.toString(), { change(edit.copy(index = it.toInt())) }, close)
        else -> {
            val available = step.toolNames ?: choices.inheritedTools
            val selecting = kind == "tools"
            val options = if (selecting) listOf(inherited) + choices.tools else choices.tools.filter { it.id in available || it.id in step.requiredTools }
            val checked = if (selecting) step.toolNames ?: setOf("") else step.requiredTools
            SingleOptionPickerDialog(if (selecting) "可用工具" else "必须成功调用", options, null, { id ->
                fun toggle(names: Set<String>) = if (id in names) names - id else names + id
                if (selecting) {
                    val selected = if (id.isEmpty()) null else toggle(step.toolNames.orEmpty())
                    update(step.copy(toolNames = selected, requiredTools = step.requiredTools.intersect(selected ?: choices.inheritedTools)))
                } else update(step.copy(requiredTools = toggle(step.requiredTools)))
            }, close, selectedIds = checked, emptyMessage = stringResource(R.string.chat_intervention_empty))
        }
    }
}

@Composable
private fun StepExecutionDetails(trace: StepExecutionSummary, choices: InterventionChoices) {
    val status = when (trace.status) {
        "completed" -> "已完成"
        "failed" -> "失败"
        "cancelled" -> "已取消"
        else -> "已开始，尚无完成记录"
    }
    CardGroup(title = { Text("最近一次执行") }) {
        item(headlineContent = { Text(status) }, supportingContent = {
            Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(trace.time)))
        })
        item(headlineContent = { Text(choices.models.label(trace.modelId, "会话模型")) },
            supportingContent = { Text(choices.presets.label(trace.presetId, "默认预设") + " · 历史 ${trace.historyMessages} 条") })
        if (trace.tools.isNotEmpty()) item(headlineContent = { Text("已调用工具") }, supportingContent = {
            Text(toolSummary(trace.tools.toSet(), choices, ""))
        })
        if (trace.status == "failed") item(headlineContent = { Text(trace.detail) })
    }
}
