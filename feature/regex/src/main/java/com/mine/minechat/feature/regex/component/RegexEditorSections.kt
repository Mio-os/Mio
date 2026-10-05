package com.mine.minechat.feature.regex.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.EditorToggleField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.regex.R
import com.mine.minechat.feature.regex.RegexDetailUiState

/**
 * 正则编辑器表单分段（自 RegexDetailScreen 拆出，守 Screen 200 行软上限）：
 * 基本信息四字段 / 深度过滤两字段 / 选项四开关；分段小标题留在 Screen。
 */

/** 基本信息：脚本名称 / 查找正则（单行）/ 替换为（多行）/ 修剪字符串（每行一个）。 */
@Composable
internal fun BasicInfoSection(
    uiState: RegexDetailUiState,
    onNameChange: (String) -> Unit,
    onFindRegexChange: (String) -> Unit,
    onReplaceStringChange: (String) -> Unit,
    onTrimStringsTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        EditorTextField(
            label = stringResource(R.string.regex_field_name),
            value = uiState.name,
            onValueChange = onNameChange,
        )
        EditorTextField(
            label = stringResource(R.string.regex_field_find),
            value = uiState.findRegex,
            onValueChange = onFindRegexChange,
        )
        EditorTextField(
            label = stringResource(R.string.regex_field_replace),
            value = uiState.replaceString,
            onValueChange = onReplaceStringChange,
            minLines = 3,
        )
        EditorTextField(
            label = stringResource(R.string.regex_field_trim),
            value = uiState.trimStringsText,
            onValueChange = onTrimStringsTextChange,
            minLines = 2,
            placeholder = stringResource(R.string.regex_field_trim_placeholder),
        )
    }
}

/** 深度过滤：最小 / 最大深度并排（空串 = 不限，落库为 null）。 */
@Composable
internal fun DepthSection(
    uiState: RegexDetailUiState,
    onMinDepthTextChange: (String) -> Unit,
    onMaxDepthTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        EditorTextField(
            label = stringResource(R.string.regex_field_min_depth),
            value = uiState.minDepthText,
            onValueChange = onMinDepthTextChange,
            keyboardType = KeyboardType.Number,
            modifier = Modifier.weight(1f),
        )
        EditorTextField(
            label = stringResource(R.string.regex_field_max_depth),
            value = uiState.maxDepthText,
            onValueChange = onMaxDepthTextChange,
            keyboardType = KeyboardType.Number,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 选项四开关：编辑时运行 / 仅格式显示 / 仅格式提示 / 替换串中的宏。 */
@Composable
internal fun OptionsSection(
    uiState: RegexDetailUiState,
    onRunOnEditChange: (Boolean) -> Unit,
    onMarkdownOnlyChange: (Boolean) -> Unit,
    onPromptOnlyChange: (Boolean) -> Unit,
    onSubstituteRegexChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        EditorToggleField(
            label = stringResource(R.string.regex_option_run_on_edit),
            checked = uiState.runOnEdit,
            onCheckedChange = onRunOnEditChange,
        )
        EditorToggleField(
            label = stringResource(R.string.regex_option_markdown_only),
            checked = uiState.markdownOnly,
            onCheckedChange = onMarkdownOnlyChange,
        )
        EditorToggleField(
            label = stringResource(R.string.regex_option_prompt_only),
            checked = uiState.promptOnly,
            onCheckedChange = onPromptOnlyChange,
        )
        EditorToggleField(
            label = stringResource(R.string.regex_option_substitute_regex),
            checked = uiState.substituteRegex,
            onCheckedChange = onSubstituteRegexChange,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun RegexEditorSectionsPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            val uiState = RegexDetailUiState(
                loaded = true,
                name = "去思维链",
                findRegex = "<think>.*?</think>",
                minDepthText = "2",
                runOnEdit = true,
                substituteRegex = true,
            )
            BasicInfoSection(uiState, {}, {}, {}, {})
            DepthSection(uiState, {}, {})
            OptionsSection(uiState, {}, {}, {}, {})
        }
    }
}
