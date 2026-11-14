package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.feature.flow.R

// 标题与全宽按钮保留表单排版；点击后派发公共预设选择弹层。
@Composable
internal fun FlowPresetField(value: String, presets: List<TavernPreset>, onSelect: (String) -> Unit) {
    var opened by remember { mutableStateOf(false) }
    val session = stringResource(R.string.flow_preset_session)
    val untitled = stringResource(R.string.flow_preset_untitled)
    val label = if (value.isBlank()) session else presets.firstOrNull { it.id == value }?.name?.ifBlank { untitled } ?: value
    Column {
        Text(stringResource(R.string.flow_field_preset), style = MaterialTheme.typography.labelLarge)
        OutlinedButton(onClick = { opened = true }, modifier = Modifier.fillMaxWidth()) { Text(label) }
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
