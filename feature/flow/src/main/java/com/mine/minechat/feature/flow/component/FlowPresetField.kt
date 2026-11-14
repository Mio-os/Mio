package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.feature.flow.R

// 就地展开选项，不在编辑弹窗上再叠加一个选择弹窗。
@Composable
internal fun FlowPresetField(value: String, presets: List<TavernPreset>, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val session = stringResource(R.string.flow_preset_session)
    val untitled = stringResource(R.string.flow_preset_untitled)
    val label = if (value.isBlank()) session else presets.firstOrNull { it.id == value }?.name?.ifBlank { untitled } ?: value
    Column {
        Text(stringResource(R.string.flow_field_preset), style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) { Text(label) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(text = { Text(session) }, onClick = { onSelect(""); expanded = false })
                presets.forEach { preset ->
                    DropdownMenuItem(text = { Text(preset.name.ifBlank { untitled }) },
                        onClick = { onSelect(preset.id); expanded = false })
                }
            }
        }
    }
}

@Preview
@Composable
private fun FlowPresetFieldPreview() { MineChatTheme { FlowPresetField("", emptyList(), {}) } }
