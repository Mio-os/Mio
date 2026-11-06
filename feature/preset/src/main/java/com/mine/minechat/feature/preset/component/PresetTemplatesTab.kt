package com.mine.minechat.feature.preset.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CursorFollowTextField
import com.mine.minechat.core.designsystem.component.editorFieldColors
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.feature.preset.R

// 模板字段多行框行数上限（到顶后框内部滚）
private const val TemplateFieldMaxLines = 12

// 「模板」页签：格式模板 ×5 + 实用提示词 ×7；留空 = null，回落 ST 默认模板
@Composable
internal fun PresetTemplatesTab(
    params: PresetModelParams,
    onParamsChange: (PresetModelParams) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = Dimens.pageSideInset, end = Dimens.pageSideInset, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        ParamCard(title = stringResource(R.string.preset_template_group_format)) {
            TemplateHint()
            FormatTemplateFields(params, onParamsChange)
        }
        ParamCard(title = stringResource(R.string.preset_template_group_utility)) {
            TemplateHint()
            UtilityPromptFields(params, onParamsChange)
        }
    }
}

// 卡组头提示：留空 = 用 ST 默认模板
@Composable
private fun TemplateHint() {
    Text(
        text = stringResource(R.string.preset_template_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.textColors.secondary,
        modifier = Modifier.padding(bottom = Dimens.spacingS),
    )
}

// 格式模板 ×5：包装角色卡/世界书槽位内容的模板，{{变量}} 为 ST 宏占位
@Composable
private fun FormatTemplateFields(
    params: PresetModelParams,
    onParamsChange: (PresetModelParams) -> Unit,
) {
    TemplateField(
        label = stringResource(R.string.preset_template_description), variable = "{{description}}",
        placeholder = PresetModelParams.DEFAULT_DESCRIPTION_FORMAT, value = params.descriptionFormat,
        onUpdate = { onParamsChange(params.copy(descriptionFormat = it)) },
    )
    CompactDivider()
    TemplateField(
        label = stringResource(R.string.preset_template_persona), variable = "{{persona}}",
        placeholder = PresetModelParams.DEFAULT_PERSONA_FORMAT, value = params.personaFormat,
        onUpdate = { onParamsChange(params.copy(personaFormat = it)) },
    )
    CompactDivider()
    TemplateField(
        label = stringResource(R.string.preset_template_personality), variable = "{{personality}}",
        placeholder = PresetModelParams.DEFAULT_PERSONALITY_FORMAT, value = params.personalityFormat,
        onUpdate = { onParamsChange(params.copy(personalityFormat = it)) },
    )
    CompactDivider()
    TemplateField(
        label = stringResource(R.string.preset_template_scenario), variable = "{{scenario}}",
        placeholder = PresetModelParams.DEFAULT_SCENARIO_FORMAT, value = params.scenarioFormat,
        onUpdate = { onParamsChange(params.copy(scenarioFormat = it)) },
    )
    CompactDivider()
    TemplateField(
        label = stringResource(R.string.preset_template_wi), variable = "{0}",
        placeholder = PresetModelParams.DEFAULT_WI_FORMAT, value = params.wiFormat,
        onUpdate = { onParamsChange(params.copy(wiFormat = it)) },
    )
}

// 实用提示词 ×7：ST 各功能场景的引导词
@Composable
private fun UtilityPromptFields(
    params: PresetModelParams,
    onParamsChange: (PresetModelParams) -> Unit,
) {
    TemplateField(
        label = stringResource(R.string.preset_template_impersonation),
        placeholder = PresetModelParams.DEFAULT_IMPERSONATION_PROMPT, value = params.impersonationPrompt,
        onUpdate = { onParamsChange(params.copy(impersonationPrompt = it)) },
    )
    CompactDivider()
    TemplateField(
        label = stringResource(R.string.preset_template_group_nudge),
        placeholder = PresetModelParams.DEFAULT_GROUP_NUDGE_PROMPT, value = params.groupNudgePrompt,
        onUpdate = { onParamsChange(params.copy(groupNudgePrompt = it)) },
    )
    CompactDivider()
    TemplateField(
        label = stringResource(R.string.preset_template_new_chat),
        placeholder = PresetModelParams.DEFAULT_NEW_CHAT_PROMPT, value = params.newChatPrompt,
        onUpdate = { onParamsChange(params.copy(newChatPrompt = it)) },
    )
    CompactDivider()
    TemplateField(
        label = stringResource(R.string.preset_template_new_group_chat),
        placeholder = PresetModelParams.DEFAULT_NEW_GROUP_CHAT_PROMPT, value = params.newGroupChatPrompt,
        onUpdate = { onParamsChange(params.copy(newGroupChatPrompt = it)) },
    )
    CompactDivider()
    TemplateField(
        label = stringResource(R.string.preset_template_new_example_chat),
        placeholder = PresetModelParams.DEFAULT_NEW_EXAMPLE_CHAT_PROMPT, value = params.newExampleChatPrompt,
        onUpdate = { onParamsChange(params.copy(newExampleChatPrompt = it)) },
    )
    CompactDivider()
    TemplateField(
        label = stringResource(R.string.preset_template_continue_nudge),
        placeholder = PresetModelParams.DEFAULT_CONTINUE_NUDGE_PROMPT, value = params.continueNudgePrompt,
        onUpdate = { onParamsChange(params.copy(continueNudgePrompt = it)) },
    )
    CompactDivider()
    TemplateField(
        label = stringResource(R.string.preset_template_send_if_empty),
        placeholder = stringResource(R.string.preset_template_send_if_empty_hint),
        value = params.sendIfEmptyPrompt,
        onUpdate = { onParamsChange(params.copy(sendIfEmptyPrompt = it)) },
    )
}

// 模板字段：小标题 + 可选变量提示 + 多行输入；留空 = null
@Composable
private fun TemplateField(
    label: String,
    placeholder: String,
    value: String?,
    onUpdate: (String?) -> Unit,
    variable: String? = null,
) {
    var input by remember(value) { mutableStateOf(value ?: "") }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(text = label, style = MaterialTheme.typography.titleSmall)
        if (variable != null) {
            Text(
                text = variable,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.link,
            )
        }
        CursorFollowTextField(
            value = input,
            onValueChange = { text ->
                input = text
                onUpdate(text.ifBlank { null })
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Dimens.spacingS),
            minLines = 2,
            maxLines = TemplateFieldMaxLines,
            placeholder = placeholder,
            shape = RoundedCornerShape(Dimens.editorFieldCorner),
            colors = editorFieldColors(),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PresetTemplatesTabPreview() {
    MineChatTheme {
        PresetTemplatesTab(
            params = PresetModelParams(descriptionFormat = "{{description}}（自定义包装）"),
            onParamsChange = {},
        )
    }
}
