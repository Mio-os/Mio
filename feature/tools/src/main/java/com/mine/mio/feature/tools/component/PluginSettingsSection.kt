package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.BindingBubble
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.PlainToggleRow
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.plugin.PluginSettingSpec
import com.mine.mio.core.plugin.PluginSettingType
import com.mine.mio.feature.tools.PluginPickerOption
import com.mine.mio.feature.tools.R

// 插件详情页配置分区：根据 manifest.settings 自动渲染文本、密文、开关、单选与助手/会话绑定器。
@Composable
internal fun PluginSettingsSection(
    settings: List<PluginSettingSpec>,
    values: Map<String, String>,
    assistants: List<PluginPickerOption>,
    sessions: List<PluginPickerOption>,
    onSettingChange: (key: String, value: String, immediate: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        settings.forEach { spec ->
            val current = values[spec.key] ?: spec.default
            when (spec.type) {
                PluginSettingType.TEXT -> PluginTextSettingCard(
                    spec = spec,
                    value = current,
                    secret = false,
                    onValueChange = { onSettingChange(spec.key, it, false) },
                )
                PluginSettingType.SECRET -> PluginTextSettingCard(
                    spec = spec,
                    value = current,
                    secret = true,
                    onValueChange = { onSettingChange(spec.key, it, false) },
                )
                PluginSettingType.BOOLEAN -> PlainToggleRow(
                    label = spec.displayLabel,
                    checked = current.equals("true", ignoreCase = true),
                    onCheckedChange = { onSettingChange(spec.key, it.toString(), true) },
                )
                PluginSettingType.SELECT -> PluginPickerSettingItem(
                    spec = spec,
                    value = current,
                    options = spec.options.map { OptionPickerItem(it, it) },
                    emptyMessage = stringResource(R.string.tools_plugin_picker_empty),
                    onSelect = { onSettingChange(spec.key, it, true) },
                )
                PluginSettingType.ASSISTANT -> PluginPickerSettingItem(
                    spec = spec,
                    value = current,
                    options = assistants.map { OptionPickerItem(it.id, it.label) },
                    emptyMessage = stringResource(R.string.tools_plugin_picker_empty),
                    onSelect = { onSettingChange(spec.key, it, true) },
                )
                PluginSettingType.SESSION -> PluginPickerSettingItem(
                    spec = spec,
                    value = current,
                    options = sessions.map { OptionPickerItem(it.id, it.label) },
                    emptyMessage = stringResource(R.string.tools_plugin_picker_empty),
                    onSelect = { onSettingChange(spec.key, it, true) },
                )
            }
        }
    }
}

@Composable
private fun PluginTextSettingCard(
    spec: PluginSettingSpec,
    value: String,
    secret: Boolean,
    onValueChange: (String) -> Unit,
) {
    var revealed by remember(spec.key) { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(text = spec.displayLabel, style = MaterialTheme.typography.titleMedium)
                if (secret) {
                    TextButton(onClick = { revealed = !revealed }) {
                        Text(
                            stringResource(
                                if (revealed) R.string.tools_plugin_secret_hide else R.string.tools_plugin_secret_show,
                            ),
                        )
                    }
                }
            }
            if (spec.description.isNotBlank()) {
                Text(
                    text = spec.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                )
            }
            EditorTextField(
                label = spec.displayLabel,
                value = value,
                onValueChange = onValueChange,
                minLines = 1,
                maxLines = 1,
                visualTransformation = if (secret && !revealed) PasswordVisualTransformation() else VisualTransformation.None,
                labelStyle = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun PluginPickerSettingItem(
    spec: PluginSettingSpec,
    value: String,
    options: List<OptionPickerItem>,
    emptyMessage: String,
    onSelect: (String) -> Unit,
) {
    var pickerOpen by remember(spec.key) { mutableStateOf(false) }
    val boundLabel = options.firstOrNull { it.id == value }?.label ?: value.takeIf { it.isNotBlank() }
    BindingBubble(
        title = spec.displayLabel,
        boundName = boundLabel,
        noneText = stringResource(R.string.tools_binding_unset),
        onClick = { pickerOpen = true },
        onLongClick = if (value.isNotBlank()) ({ onSelect("") }) else null,
        description = spec.description.takeIf { it.isNotBlank() },
    )
    if (pickerOpen) {
        SingleOptionPickerDialog(
            title = spec.displayLabel,
            options = options,
            selectedId = value.takeIf { it.isNotBlank() },
            onSelect = onSelect,
            onDismiss = { pickerOpen = false },
            emptyMessage = emptyMessage,
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun PluginSettingsSectionPreview() {
    MioTheme {
        PluginSettingsSection(
            settings = listOf(
                PluginSettingSpec(key = "api_key", label = "API Key", type = PluginSettingType.SECRET, description = "服务鉴权密钥"),
                PluginSettingSpec(key = "assistant_id", label = "默认助手", type = PluginSettingType.ASSISTANT),
                PluginSettingSpec(key = "auto_sync", label = "自动同步", type = PluginSettingType.BOOLEAN, default = "true"),
            ),
            values = mapOf("api_key" to "sk-demo", "assistant_id" to "a1"),
            assistants = listOf(PluginPickerOption("a1", "Mio 助手")),
            sessions = emptyList(),
            onSettingChange = { _, _, _ -> },
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
