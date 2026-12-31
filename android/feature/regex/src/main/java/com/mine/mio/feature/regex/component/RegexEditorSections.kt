package com.mine.mio.feature.regex.component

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
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.regex.R
import com.mine.mio.feature.regex.RegexDetailUiState
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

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
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
    ) {
        EditorTextField(
            label = stringResource(R.string.regex_field_name),
            value = uiState.name,
            onValueChange = onNameChange,
            isError = uiState.nameError != null,
            supportingText = uiState.nameError,
        )
        EditorTextField(
            label = stringResource(R.string.regex_field_find),
            value = uiState.findRegex,
            onValueChange = onFindRegexChange,
            placeholder = stringResource(R.string.regex_field_find_placeholder),
            isError = uiState.findRegexError != null,
            supportingText = uiState.findRegexError,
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

@Composable
internal fun DepthSection(
    uiState: RegexDetailUiState,
    onMinDepthTextChange: (String) -> Unit,
    onMaxDepthTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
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

@Preview(showBackground = true)
@Composable
private fun RegexEditorSectionsPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(MaterialTheme.mioSpacing.l),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
        ) {
            val uiState = RegexDetailUiState(
                loaded = true,
                name = "去思维链",
                findRegex = "<think>.*?</think>",
                minDepthText = "2",
            )
            BasicInfoSection(uiState, {}, {}, {}, {})
            DepthSection(uiState, {}, {})
        }
    }
}
