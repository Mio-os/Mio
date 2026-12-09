package com.mine.mio.core.designsystem.component

import androidx.annotation.StringRes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ModelInfo

enum class BindingSection(@StringRes val title: Int) {
    Prompt(R.string.binding_section_prompt),
    Calls(R.string.binding_section_calls),
    Agent(R.string.binding_section_agent),
}

enum class ConfigurationBinding(
    val section: BindingSection,
    @StringRes val title: Int,
    @StringRes val description: Int,
    val icon: ImageVector,
) {
    Assistant(BindingSection.Prompt, R.string.binding_assistant, R.string.binding_assistant_description, AppIcons.Assistant_CharacterCard),
    Preset(BindingSection.Prompt, R.string.binding_preset, R.string.binding_preset_description, AppIcons.Settings_Preset),
    Regex(BindingSection.Prompt, R.string.binding_regex, R.string.binding_regex_description, AppIcons.Settings_Regex),
    ImageModel(BindingSection.Calls, R.string.binding_image_model, R.string.binding_image_model_description, AppIcons.Composer_Image),
    AdvancedImage(BindingSection.Calls, R.string.binding_advanced_image, R.string.binding_advanced_image_description, AppIcons.Home_Generation),
    Video(BindingSection.Calls, R.string.binding_video, R.string.binding_video_description, AppIcons.Tool_Video),
    CompressModel(BindingSection.Calls, R.string.binding_compress_model, R.string.binding_compress_model_description, AppIcons.Settings_ContextCompress),
    Knowledge(BindingSection.Agent, R.string.binding_knowledge, R.string.binding_knowledge_description, AppIcons.Settings_Knowledge),
    Workspace(BindingSection.Agent, R.string.binding_workspace, R.string.binding_workspace_description, AppIcons.Settings_WorkEnv),
}

@Composable
fun BindingSectionCard(section: BindingSection, content: CardGroupScope.() -> Unit) {
    CardGroup(title = { Text(stringResource(section.title)) }, content = content)
}

fun CardGroupScope.configurationBindingItem(
    binding: ConfigurationBinding,
    value: String?,
    onClick: (() -> Unit)?,
    onClear: (() -> Unit)? = null,
    description: @Composable () -> String = { stringResource(binding.description) },
    noneText: @Composable () -> String = { stringResource(R.string.binding_none) },
) {
    bindingItem(
        title = { stringResource(binding.title) },
        boundName = value,
        noneText = noneText,
        onClick = onClick,
        onLongClick = onClear,
        description = description,
        leadingIcon = binding.icon,
    )
}

@Composable
fun rememberConfigurationBindingPicker(
    binding: ConfigurationBinding,
    selectedId: String,
    options: List<OptionPickerItem>,
    onSelect: (String) -> Unit,
): CardGroupScope.() -> Unit {
    var open by remember(binding) { mutableStateOf(false) }
    val value = selectedId.takeIf(String::isNotBlank)?.let { id ->
        remember(options, id) { options.firstOrNull { it.id == id }?.label }
            ?: stringResource(R.string.binding_unavailable)
    }
    if (open) {
        SingleOptionPickerDialog(
            title = stringResource(binding.title),
            options = options,
            selectedId = selectedId,
            onSelect = onSelect,
            onDismiss = { open = false },
        )
    }
    return {
        configurationBindingItem(binding, value, onClick = { open = true },
            onClear = if (selectedId.isNotBlank()) ({ onSelect("") }) else null)
    }
}

// 通用模型选择/绑定行：点击整行弹出或收起 ModelSelectMenu（选择/更换），
// 长按整行或菜单内当前项直接清除（写空串）；不设行尾清除叉号。
@Composable
fun rememberModelBinding(
    title: String,
    selectedId: String,
    models: List<ModelInfo>,
    onSelect: (String) -> Unit,
    description: String? = null,
    noneText: String = stringResource(R.string.binding_none),
    selectedModel: ModelInfo? = null,
): CardGroupScope.() -> Unit {
    var open by remember(title) { mutableStateOf(false) }
    val selected = selectedModel ?: remember(models, selectedId) {
        selectedId.takeIf(String::isNotBlank)?.let { id -> models.firstOrNull { it.id == id } }
    }
    return {
        item(
            onClick = { open = !open },
            onLongClick = if (selectedId.isNotBlank()) ({ onSelect("") }) else null,
            headlineContent = {
                AppPopover(expanded = open, onDismiss = { open = false }) {
                    Text(title)
                    ModelSelectMenu(
                        models = models,
                        currentModelId = selectedId,
                        expanded = open,
                        onSelect = { onSelect(it); open = false },
                        onDismissRequest = { open = false },
                        onDeselect = { onSelect(""); open = false },
                    )
                }
            },
            supportingContent = {
                val capsule: @Composable () -> Unit = {
                    ModelCapsule(
                        modelName = selected?.displayName,
                        noneText = noneText,
                        brandName = selected?.wireId,
                    )
                }
                if (description != null) ConfigurationValue(description, capsule) else capsule()
            },
        )
    }
}

@Composable
fun rememberConfigurationModelBinding(
    binding: ConfigurationBinding,
    selectedId: String,
    models: List<ModelInfo>,
    onSelect: (String) -> Unit,
): CardGroupScope.() -> Unit = rememberModelBinding(
    title = stringResource(binding.title),
    selectedId = selectedId,
    models = models,
    onSelect = onSelect,
    description = stringResource(binding.description),
)

@Preview(showBackground = true)
@Composable
private fun ConfigurationBindingPreview() {
    MioTheme {
        BindingSectionCard(BindingSection.Prompt) {
            configurationBindingItem(ConfigurationBinding.Preset, "默认预设", onClick = {})
        }
    }
}
