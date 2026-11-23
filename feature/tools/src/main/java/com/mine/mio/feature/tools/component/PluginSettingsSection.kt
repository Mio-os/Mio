package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.solidStyle
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.plugin.PluginSettingSpec
import com.mine.mio.core.plugin.PluginSettingType
import com.mine.mio.feature.tools.PluginPickerOption
import com.mine.mio.feature.tools.R

private val PickerChevronSize = 18.dp
private val PickerValueMaxWidth = 140.dp

// 插件配置分区：文本/密文字段合并入单张配置卡，开关与绑定项入统一 CardGroup。
@Composable
internal fun PluginSettingsSection(
    settings: List<PluginSettingSpec>,
    values: Map<String, String>,
    assistants: List<PluginPickerOption>,
    sessions: List<PluginPickerOption>,
    onSettingChange: (key: String, value: String, immediate: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val textSpecs = settings.filter { it.type == PluginSettingType.TEXT || it.type == PluginSettingType.SECRET }
    val optionSpecs = settings.filterNot { it.type == PluginSettingType.TEXT || it.type == PluginSettingType.SECRET }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
        Text(
            text = stringResource(R.string.tools_plugin_section_config),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = Dimens.cardGroupTitleStart),
        )
        if (textSpecs.isNotEmpty()) {
            PluginTextSettingsCard(textSpecs, values, onSettingChange)
        }
        if (optionSpecs.isNotEmpty()) {
            PluginOptionSettingsGroup(optionSpecs, values, assistants, sessions, onSettingChange)
        }
    }
}

@Composable
private fun PluginTextSettingsCard(
    specs: List<PluginSettingSpec>,
    values: Map<String, String>,
    onSettingChange: (String, String, Boolean) -> Unit,
) {
    val shape = RoundedCornerShape(Dimens.cardGroupCorner)
    Surface(
        shape = shape,
        color = Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .surface(solidStyle(SchemeColorSlot.SurfaceContainerLow), shape),
    ) {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            specs.forEach { spec ->
                PluginTextSettingField(
                    spec = spec,
                    value = values[spec.key] ?: spec.default,
                    secret = spec.type == PluginSettingType.SECRET,
                    onValueChange = { onSettingChange(spec.key, it, false) },
                )
            }
        }
    }
}

@Composable
private fun PluginTextSettingField(
    spec: PluginSettingSpec,
    value: String,
    secret: Boolean,
    onValueChange: (String) -> Unit,
) {
    var revealed by remember(spec.key) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        EditorTextField(
            label = spec.displayLabel,
            value = value,
            onValueChange = onValueChange,
            minLines = 1,
            maxLines = 1,
            visualTransformation = if (secret && !revealed) PasswordVisualTransformation() else VisualTransformation.None,
            supportingText = spec.description.takeIf { it.isNotBlank() },
        )
        if (secret) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { revealed = !revealed }) {
                    Text(
                        stringResource(
                            if (revealed) R.string.tools_plugin_secret_hide else R.string.tools_plugin_secret_show,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginOptionSettingsGroup(
    specs: List<PluginSettingSpec>,
    values: Map<String, String>,
    assistants: List<PluginPickerOption>,
    sessions: List<PluginPickerOption>,
    onSettingChange: (String, String, Boolean) -> Unit,
) {
    var activePicker by remember { mutableStateOf<PluginSettingSpec?>(null) }
    CardGroup {
        specs.forEach { spec ->
            val current = values[spec.key] ?: spec.default
            if (spec.type == PluginSettingType.BOOLEAN) {
                item(
                    headlineContent = { Text(spec.displayLabel) },
                    supportingContent = spec.description.takeIf { it.isNotBlank() }?.let { { Text(it) } },
                    trailingContent = {
                        Switch(
                            checked = current.equals("true", ignoreCase = true),
                            onCheckedChange = { onSettingChange(spec.key, it.toString(), true) },
                        )
                    },
                )
            } else {
                val options = pickerOptionsFor(spec, assistants, sessions)
                val boundLabel = options.firstOrNull { it.id == current }?.label ?: current.takeIf { it.isNotBlank() }
                item(
                    onClick = { activePicker = spec },
                    onLongClick = if (current.isNotBlank()) ({ onSettingChange(spec.key, "", true) }) else null,
                    headlineContent = { Text(spec.displayLabel) },
                    supportingContent = spec.description.takeIf { it.isNotBlank() }?.let { { Text(it) } },
                    trailingContent = { PickerValueTrailing(boundLabel) },
                )
            }
        }
    }
    activePicker?.let { spec ->
        val current = values[spec.key] ?: spec.default
        SingleOptionPickerDialog(
            title = spec.displayLabel,
            options = pickerOptionsFor(spec, assistants, sessions),
            selectedId = current.takeIf { it.isNotBlank() },
            onSelect = { onSettingChange(spec.key, it, true) },
            onDismiss = { activePicker = null },
            emptyMessage = stringResource(R.string.tools_plugin_picker_empty),
        )
    }
}

@Composable
private fun PickerValueTrailing(label: String?) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label ?: stringResource(R.string.tools_binding_unset),
            style = MaterialTheme.typography.bodyMedium,
            color = if (label != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.textColors.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = PickerValueMaxWidth),
        )
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = null,
            modifier = Modifier.size(PickerChevronSize),
            tint = MaterialTheme.colorScheme.outline,
        )
    }
}

private fun pickerOptionsFor(
    spec: PluginSettingSpec,
    assistants: List<PluginPickerOption>,
    sessions: List<PluginPickerOption>,
): List<OptionPickerItem> = when (spec.type) {
    PluginSettingType.SELECT -> spec.options.map { OptionPickerItem(it, it) }
    PluginSettingType.ASSISTANT -> assistants.map { OptionPickerItem(it.id, it.label) }
    PluginSettingType.SESSION -> sessions.map { OptionPickerItem(it.id, it.label) }
    else -> emptyList()
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun PluginSettingsSectionPreview() {
    MioTheme {
        PluginSettingsSection(
            settings = listOf(
                PluginSettingSpec(key = "api_key", label = "Bot Token", type = PluginSettingType.SECRET, description = "鉴权令牌"),
                PluginSettingSpec(key = "api_base", label = "API 地址", type = PluginSettingType.TEXT, default = "https://api.telegram.org"),
                PluginSettingSpec(key = "assistant_id", label = "默认助手", type = PluginSettingType.ASSISTANT),
            ),
            values = mapOf("api_key" to "sk-demo", "assistant_id" to "a1"),
            assistants = listOf(PluginPickerOption("a1", "Mio 助手")),
            sessions = emptyList(),
            onSettingChange = { _, _, _ -> },
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
