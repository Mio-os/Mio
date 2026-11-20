package com.mine.minechat.feature.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.*
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.core.model.*
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Serializable
internal data class StepEdit(val phase: RunPhase, val step: InterventionStep, val index: Int, val existing: Boolean, val replaceLegacy: Boolean = false)

@Composable
internal fun RunInterventionScreen(owner: SessionConfigOwner, onBack: () -> Unit) {
    val vm: RunInterventionViewModel = koinViewModel(key = owner.toString()) { parametersOf(owner) }
    val config by vm.config.collectAsStateWithLifecycle(null)
    val local by vm.local.collectAsStateWithLifecycle(false)
    val choices by vm.choices.collectAsStateWithLifecycle(InterventionChoices())
    var draft by rememberSaveable(owner) { mutableStateOf<String?>(null) }
    val edit = remember(draft) { draft?.let { Json.decodeFromString<StepEdit>(it) } }
    var feedback by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun launchSave(write: suspend () -> Unit) {
        if (saving) return
        saving = true
        scope.launch {
            try { write(); draft = null; feedback = "已保存，下次主会话运行时生效" }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { feedback = e.message ?: "保存失败" }
            finally { saving = false }
        }
    }
    fun open(next: StepEdit) { draft = Json.encodeToString(next); feedback = "" }
    val close = { draft = null; feedback = "" }
    BackHandler(enabled = edit != null) { if (!saving) close() }
    if (edit != null) {
        val count = config?.runInterventions?.find { it.phase == edit.phase }?.steps.orEmpty().size
        val trace by produceState<StepExecutionSummary?>(null, owner, edit.step.id) {
            value = vm.lastExecution(edit.step.id)
        }
        InterventionStepEditor(edit, choices, count, feedback, saving, trace, ::open, close,
            save = { launchSave { vm.change(edit.phase) { stage ->
                val steps = stage.steps.filterNot { it.id == edit.step.id }.toMutableList()
                steps.add(edit.index.coerceIn(0, steps.size), edit.step)
                if (edit.replaceLegacy) RunIntervention(stage.phase, steps = steps) else stage.copy(steps = steps)
            } } },
            remove = { launchSave { vm.change(edit.phase) { stage -> stage.copy(steps = stage.steps.filterNot { it.id == edit.step.id }) } } })
        return
    }
    SettingsPage("运行干预", onBack) {
        Text(when { owner.sessionId == null -> "应用到此助手今后创建的主会话"
            local -> "当前会话使用独立配置"
            else -> "当前会话沿用创建时的配置" }, style = MaterialTheme.typography.bodyMedium)
        config?.let { current -> RunPhase.entries.forEach { phase ->
            val stage = current.runInterventions.find { it.phase == phase } ?: RunIntervention(phase)
            StepList(stage, choices, ::open) { launchSave { vm.change(phase) { it.copy(actions = emptyList(), materials = emptyList(), result = null) } } }
        } }
        if (local) TextButton(onClick = { launchSave { vm.restore() } }, enabled = !saving) { Text("恢复会话创建时的配置") }
        if (feedback.isNotEmpty()) Text(feedback)
    }
}

internal val RunPhase.title get() = if (this == RunPhase.BEFORE_MAIN) "主任务开始前" else "主回复提交前"

@Composable
private fun StepList(stage: RunIntervention, choices: InterventionChoices, edit: (StepEdit) -> Unit, removeLegacy: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(stage.phase.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { edit(StepEdit(stage.phase, InterventionStep(UUID.randomUUID().toString()),
                stage.steps.size, false, stage.hasLegacyActions)) }) { Text(if (stage.hasLegacyActions) "改为步骤" else "添加步骤") }
        }
        if (stage.steps.isEmpty() && !stage.hasLegacyActions) EmptyStateHint(if (stage.phase == RunPhase.BEFORE_MAIN)
            "在这里准备主任务要用的资料或配图" else "在这里处理已经生成的回复")
        if (stage.hasLegacyActions) EntityCard("旧版动作配置", onClick = { confirm = true }, subtitle = if (stage.phase == RunPhase.BEFORE_MAIN && stage.result != null) "直接完成本轮 · 点按可移除" else "已保留运行方式 · 点按可移除")
        stage.steps.forEachIndexed { index, step ->
            EntityCard(title = step.instruction, onClick = { edit(StepEdit(stage.phase, step, index, true)) },
                leading = { Text((index + 1).toString(), style = MaterialTheme.typography.titleMedium) },
                subtitle = listOf(choices.presets.label(step.presetId, "会话预设"), step.contextLabel()).joinToString(" · "),
                badge = if (step.enabled) null else "停用")
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("移除此阶段的旧版动作？") },
        confirmButton = { TextButton(onClick = { confirm = false; removeLegacy() }) { Text("移除") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
}

internal fun List<OptionPickerItem>.label(id: String, fallback: String) =
    if (id.isEmpty()) fallback else find { it.id == id }?.label ?: "已失效的选择"

internal fun InterventionStep.contextLabel(): String = when (context) {
    StepContext.CURRENT -> "仅本轮"
    StepContext.RECENT -> "最近 ${recentTurns} 轮及本轮"
    StepContext.BRANCH -> "当前分支可用上下文"
    StepContext.REPLY -> "仅候选回复"
}

@Preview
@Composable
private fun InterventionPreview() {
    StepList(RunIntervention(RunPhase.BEFORE_MAIN, steps = listOf(InterventionStep("lookup", "查找项目资料"))),
        InterventionChoices(), {}, {})
}
