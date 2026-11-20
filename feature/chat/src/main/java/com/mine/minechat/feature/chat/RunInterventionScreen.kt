package com.mine.minechat.feature.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionConfigAccess
import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.residentTools
import com.mine.minechat.core.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import org.koin.compose.koinInject

@Serializable
private data class ActionDraft(
    val action: String, val output: String, val parameters: String, val enabled: Boolean = true,
) {
    fun binding() = RunActionBinding(action, output, Json.parseToJsonElement(parameters).jsonObject, enabled)
}

@Serializable
private data class StageDraft(
    val phase: RunPhase, val actions: List<ActionDraft> = emptyList(),
    val materials: String = "", val result: String = "",
) {
    fun config() = RunIntervention(phase, actions.map { it.binding() },
        materials.split(',').map { it.trim() }.filter { it.isNotEmpty() }, result.trim().ifEmpty { null })
}

@Composable
internal fun RunInterventionScreen(owner: SessionConfigOwner, onBack: () -> Unit) {
    val access: SessionConfigAccess = koinInject()
    val sessions: SessionRepository = koinInject()
    val catalog: ToolCatalog = koinInject()
    val config by remember(owner) { access.observe(owner) }.collectAsStateWithLifecycle(null)
    val local by remember(owner) { owner.sessionId?.let(sessions::observesLocalInterventions) ?: flowOf(false) }
        .collectAsStateWithLifecycle(false)
    val scope = rememberCoroutineScope()
    SettingsPage(title = "运行干预", onBack = onBack) {
        config?.let { current ->
            var options by remember { mutableStateOf(listOf("model")) }
            LaunchedEffect(current.localTools) {
                options = listOf("model") + residentTools(catalog.currentTools().filter { it.isAvailable() }, current.localTools)
                    .map { it.definition.name }.distinct().sorted()
            }
            var feedback by remember { mutableStateOf("") }
            val sid = owner.sessionId
            Text(if (sid == null) "用于此助手今后创建的主会话" else if (local) "当前采用本会话覆盖" else "当前采用会话创建时的配置")
            InterventionEditor(current.runInterventions, options, save = { next ->
                scope.launch {
                    try {
                        if (sid == null) access.update(owner) { it.copy(runInterventions = next) }
                        else sessions.setLocalInterventions(sid, next)
                        feedback = "已保存，下次主会话发送或重生成时生效"
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { feedback = e.message ?: "保存失败" }
                }
            })
            if (local && sid != null) TextButton(onClick = {
                scope.launch { sessions.setLocalInterventions(sid, null); feedback = "已恢复会话创建时的配置" }
            }) { Text("撤销本会话覆盖") }
            if (feedback.isNotBlank()) Text(feedback)
        }
    }
}

@Composable
private fun InterventionEditor(initial: List<RunIntervention>, choices: List<String>, save: (List<RunIntervention>) -> Unit) {
    val original = remember(initial) { Json.encodeToString(RunPhase.entries.map { phase ->
        val stage = initial.find { it.phase == phase }
        StageDraft(phase, stage?.actions.orEmpty().map { ActionDraft(it.action, it.output, it.input.toString(), it.enabled) },
            stage?.materials.orEmpty().joinToString(", "), stage?.result.orEmpty())
    }) }
    var encoded by rememberSaveable(original) { mutableStateOf(original) }
    val stages = remember(encoded) { Json.decodeFromString<List<StageDraft>>(encoded) }
    var error by remember { mutableStateOf("") }
    stages.forEachIndexed { index, stage ->
        StageEditor(stage, choices) { updated ->
            encoded = Json.encodeToString(stages.toMutableList().apply { set(index, updated) })
            error = ""
        }
    }
    TextButton(onClick = {
        runCatching { stages.map { it.config() }.filter { it.actions.isNotEmpty() || it.materials.isNotEmpty() || it.result != null }
            .also { it.validateInterventions() } }.onSuccess(save).onFailure { error = it.message ?: "请检查动作参数和输出引用" }
    }) { Text("保存运行干预") }
    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun StageEditor(stage: StageDraft, choices: List<String>, change: (StageDraft) -> Unit) {
    val before = stage.phase == RunPhase.BEFORE_MAIN
    Text(if (before) "主任务开始前" else "主回复提交前", style = MaterialTheme.typography.titleMedium)
    stage.actions.forEachIndexed { index, action ->
        fun mutate(block: MutableList<ActionDraft>.() -> Unit) = change(stage.copy(actions = stage.actions.toMutableList().apply(block)))
        Row {
            TextButton(onClick = { mutate { set(index, action.copy(enabled = !action.enabled)) } }) { Text(if (action.enabled) "已启用" else "已停用") }
            TextButton(enabled = index > 0, onClick = { mutate { add(index - 1, removeAt(index)) } }) { Text("上移") }
            TextButton(onClick = { mutate { removeAt(index) } }) { Text("移除") }
        }
        ActionChoice(action.action, choices) { mutate { set(index, action.copy(action = it)) } }
        EditorTextField(label = "输出名", value = action.output, onValueChange = { mutate { set(index, action.copy(output = it)) } })
        EditorTextField(label = "参数 JSON，可引用 \$run.input、\$输出名" + if (before) "" else "、\$run.reply",
            value = action.parameters, onValueChange = { mutate { set(index, action.copy(parameters = it)) } })
    }
    TextButton(onClick = { change(stage.copy(actions = stage.actions + ActionDraft("", "", "{}"))) }) { Text("添加动作") }
    if (before) EditorTextField(label = "带入主任务的输出名，多个用逗号分隔", value = stage.materials,
        onValueChange = { change(stage.copy(materials = it)) })
    EditorTextField(label = if (before) "直接完成的输出名，留空继续主任务" else "替换回复的输出名，留空保留候选回复",
        value = stage.result, onValueChange = { change(stage.copy(result = it)) })
}

@Composable
private fun ActionChoice(action: String, choices: List<String>, select: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        TextButton(onClick = { open = true }) { Text(if (action == "model") "调用模型" else action.ifBlank { "选择动作" }) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { name -> DropdownMenuItem(text = { Text(if (name == "model") "调用模型" else name) },
                onClick = { open = false; select(name) }) }
        }
    }
}

@Preview
@Composable
private fun InterventionPreview() {
    Column { InterventionEditor(emptyList(), listOf("model")) {} }
}
