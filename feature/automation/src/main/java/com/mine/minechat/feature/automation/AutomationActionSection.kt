package com.mine.minechat.feature.automation

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.STORY_PRESET_ID
import com.mine.minechat.core.model.TavernPreset

@Composable
internal fun actionLabel(action: AutomationAction): String = stringResource(when (action) {
    AutomationAction.PROMPT -> R.string.automation_action_prompt
    AutomationAction.MEMORY_CONSOLIDATE -> R.string.automation_action_memory
    AutomationAction.KNOWLEDGE_RETRIEVE -> R.string.automation_action_knowledge
    AutomationAction.REPLY_IMAGE -> R.string.automation_action_image
    AutomationAction.STORY_SCENE -> R.string.automation_action_story
})

@Composable
internal fun ActionSection(action: AutomationAction, onPick: (AutomationAction) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val title = stringResource(R.string.automation_action)
    CardGroup(title = { Text(title) }) {
        item(onClick = { open = true }, headlineContent = { Text(actionLabel(action)) })
    }
    if (open) SingleOptionPickerDialog(
        title = title,
        options = AutomationAction.entries.map { OptionPickerItem(it.name, actionLabel(it)) },
        selectedId = action.name,
        onSelect = { onPick(AutomationAction.valueOf(it)) },
        onDismiss = { open = false },
    )
}

@Composable
internal fun StoryPresetSection(presetId: String, onPick: (String) -> Unit, presets: List<TavernPreset>) {
    val selected = presetId.ifBlank { STORY_PRESET_ID }
    var open by remember { mutableStateOf(false) }
    val title = stringResource(R.string.automation_story_preset)
    CardGroup(title = { Text(title) }) {
        item(
            onClick = { open = true },
            headlineContent = { Text(presets.firstOrNull { it.id == selected }?.name ?: title) },
            supportingContent = { Text(stringResource(R.string.automation_story_preset_help)) },
        )
    }
    if (open) SingleOptionPickerDialog(
        title = title,
        options = presets.map { OptionPickerItem(it.id, it.name) },
        selectedId = selected,
        onSelect = onPick,
        onDismiss = { open = false },
    )
}
