package com.mine.minechat.feature.automation

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.KeyboardType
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
    EditorTextField(label = "用户输入", value = recipe.userInput, onValueChange = { text -> update { it.copy(userInput = text) } })
    Text("子代理执行结果")
    SegmentedChoiceRow(options = DispatchMode.entries, selected = recipe.mode.takeIf { selected },
        onSelect = { mode -> select(); update { it.copy(mode = mode) } },
        label = { it.label() })
    Text("历史范围")
    SegmentedChoiceRow(options = AutomationHistory.entries, selected = recipe.history,
        onSelect = { history -> update { it.copy(history = history) } },
        label = { when (it) {
            AutomationHistory.NONE -> "无历史"
            AutomationHistory.RECENT -> "最近 N 轮"
            AutomationHistory.EFFECTIVE -> "全部有效上下文"
        } })
    if (recipe.history == AutomationHistory.RECENT) {
        var text by remember(task.id, recipe.recentTurns) { mutableStateOf(recipe.recentTurns.toString()) }
        EditorTextField(label = "最近轮数", value = text, onValueChange = { value ->
            val count = value.toIntOrNull()
            if (value.isEmpty() || count != null && count > 0) text = value
            if (count != null && count > 0) update { it.copy(recentTurns = count) }
        }, modifier = Modifier.onFocusChanged { if (!it.isFocused && text.isEmpty()) text = recipe.recentTurns.toString() },
            keyboardType = KeyboardType.Number, maxLines = 1)
    }
    if (task.hasTimeTrigger() && task.anchorType != "SESSION") {
        val sessions: SessionRepository = koinInject()
        val name = if (recipe.timerSessionId.isBlank()) "选择" else remember(recipe.timerSessionId) {
            sessions.observeById(recipe.timerSessionId)
        }.collectAsStateWithLifecycle(null).value?.title ?: "会话不可用"
        TextButton(onClick = pickTimerSession) { Text("定时宿主会话 · $name") }
        if (recipe.timerSessionId.isNotEmpty()) TextButton(onClick = { update { it.copy(timerSessionId = "") } }) { Text("清除定时宿主") }
    }
}
