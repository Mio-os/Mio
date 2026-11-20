package com.mine.minechat.feature.automation

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.domain.repository.SessionRepository
import org.koin.compose.koinInject
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.model.*

@Composable
internal fun AutomationRecipeFields(
    task: AutomationTask, selected: Boolean, select: () -> Unit,
    change: ((AutomationTask) -> AutomationTask) -> Unit,
    pickTimerSession: () -> Unit,
) {
    val recipe = requireNotNull(task.recipe)
    fun update(f: (AutomationRecipe) -> AutomationRecipe) = change { current ->
        current.copy(recipe = f(requireNotNull(current.recipe)))
    }
    EditorTextField(label = "任务说明", value = recipe.instruction, onValueChange = { text -> update { it.copy(instruction = text) } })
    Text("子代理执行结果")
    SegmentedChoiceRow(options = DispatchMode.entries, selected = recipe.mode.takeIf { selected },
        onSelect = { mode -> select(); update { it.copy(mode = mode) } },
        label = { it.label() })
    Text("任务输入")
    SegmentedChoiceRow(options = AutomationInput.entries, selected = recipe.input,
        onSelect = { input -> update { it.copy(input = input, requireWindowCommit = it.requireWindowCommit && input == AutomationInput.INCREMENTAL) } },
        label = { when (it) { AutomationInput.INSTRUCTION -> "仅说明"; AutomationInput.TRIGGER_TURN -> "触发轮"
            AutomationInput.RECENT -> "最近对话"; AutomationInput.INCREMENTAL -> "未处理增量" } })
    if (recipe.input == AutomationInput.INCREMENTAL) {
        com.mine.minechat.core.designsystem.component.PlainToggleRow(
            label = "要求工具确认处理本批输入", checked = recipe.requireWindowCommit,
            onCheckedChange = { checked -> update { it.copy(requireWindowCommit = checked) } },
        )
    }
    if (recipe.input == AutomationInput.RECENT) EditorTextField(label = "最近完成轮数", value = recipe.recentTurns.toString(),
        onValueChange = { it.toIntOrNull()?.takeIf { n -> n > 0 }?.let { n -> update { r -> r.copy(recentTurns = n) } } }, maxLines = 1)
    if (task.hasTimeTrigger() && task.anchorType != "SESSION") {
        val sessions: SessionRepository = koinInject()
        val name = if (recipe.timerSessionId.isBlank()) "选择" else remember(recipe.timerSessionId) {
            sessions.observeById(recipe.timerSessionId)
        }.collectAsStateWithLifecycle(null).value?.title ?: "会话不可用"
        TextButton(onClick = pickTimerSession) { Text("定时宿主会话 · $name") }
        if (recipe.timerSessionId.isNotEmpty()) TextButton(onClick = { update { it.copy(timerSessionId = "") } }) { Text("清除定时宿主") }
    }
}
