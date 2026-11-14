package com.mine.minechat.feature.flow.component

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.component.WideCapsule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.feature.flow.R

// 与全局配置注入绑定一致：公共条目展示当前绑定，公共单选弹层负责选择。
@Composable
internal fun FlowPresetField(value: String, presets: List<TavernPreset>, onSelect: (String) -> Unit) {
    var opened by remember { mutableStateOf(false) }
    val session = stringResource(R.string.flow_preset_session)
    val untitled = stringResource(R.string.flow_preset_untitled)
    val label = if (value.isBlank()) session else presets.firstOrNull { it.id == value }?.name?.ifBlank { untitled } ?: value
    CardGroup {
        item(onClick = { opened = true },
            headlineContent = { Text(stringResource(R.string.flow_field_preset)) },
            supportingContent = { WideCapsule(text = label, noneText = session) })
    }
    if (opened) SingleOptionPickerDialog(
        title = stringResource(R.string.flow_pick_preset),
        options = listOf(OptionPickerItem("", session)) + presets.map { OptionPickerItem(it.id, it.name.ifBlank { untitled }) },
        selectedId = value,
        onSelect = onSelect,
        onDismiss = { opened = false },
    )
}

@Preview
@Composable
private fun FlowPresetFieldPreview() { MineChatTheme { FlowPresetField("", emptyList(), {}) } }
