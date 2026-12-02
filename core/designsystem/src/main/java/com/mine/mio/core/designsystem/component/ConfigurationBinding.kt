package com.mine.mio.core.designsystem.component

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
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
) {
    Preset(BindingSection.Prompt, R.string.binding_preset, R.string.binding_preset_description),
    WorldBook(BindingSection.Prompt, R.string.binding_world_book, R.string.binding_world_book_description),
    Regex(BindingSection.Prompt, R.string.binding_regex, R.string.binding_regex_description),
    ImageModel(BindingSection.Calls, R.string.binding_image_model, R.string.binding_image_model_description),
    AdvancedImage(BindingSection.Calls, R.string.binding_advanced_image, R.string.binding_advanced_image_description),
    Video(BindingSection.Calls, R.string.binding_video, R.string.binding_video_description),
    CompressModel(BindingSection.Calls, R.string.binding_compress_model, R.string.binding_compress_model_description),
    Flow(BindingSection.Agent, R.string.binding_flow, R.string.binding_flow_description),
    Knowledge(BindingSection.Agent, R.string.binding_knowledge, R.string.binding_knowledge_description),
    Workspace(BindingSection.Agent, R.string.binding_workspace, R.string.binding_workspace_description),
}

@Composable
fun BindingSectionCard(section: BindingSection, content: CardGroupScope.() -> Unit) {
    CardGroup(title = { Text(stringResource(section.title)) }, content = content)
}

fun CardGroupScope.configurationBindingItem(
    binding: ConfigurationBinding,
    value: String?,
    onClick: () -> Unit,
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

@Composable
fun rememberConfigurationModelBinding(
    binding: ConfigurationBinding,
    selectedId: String,
    models: List<ModelInfo>,
    onSelect: (String) -> Unit,
): CardGroupScope.() -> Unit {
    var open by remember(binding) { mutableStateOf(false) }
    val selected = remember(models, selectedId) { models.firstOrNull { it.id == selectedId } }
    return {
        item(
            onClick = { open = !open },
            onLongClick = if (selectedId.isNotBlank()) ({ onSelect("") }) else null,
            headlineContent = {
                AppPopover(expanded = open, onDismiss = { open = false }) {
                    Text(stringResource(binding.title))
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
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    Text(stringResource(binding.description), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.secondary)
                    ModelCapsule(
                        modelName = selected?.displayName,
                        noneText = stringResource(R.string.binding_none),
                        brandName = selected?.wireId,
                    )
                }
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ConfigurationBindingPreview() {
    MioTheme {
        BindingSectionCard(BindingSection.Prompt) {
            configurationBindingItem(ConfigurationBinding.Preset, "默认预设", onClick = {})
        }
    }
}
