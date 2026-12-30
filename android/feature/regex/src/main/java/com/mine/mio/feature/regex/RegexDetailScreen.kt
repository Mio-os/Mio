package com.mine.mio.feature.regex

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript
import com.mine.mio.feature.regex.component.BasicInfoSection
import com.mine.mio.feature.regex.component.DepthSection
import com.mine.mio.feature.regex.component.PlacementChipGrid
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

@Composable
fun RegexDetailScreen(
    scriptId: String,
    ownerAssistantId: String? = null,
    groupId: String? = null,
    initialName: String = "",
    fallback: RegexScript? = null,
    viewModel: RegexDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(scriptId, ownerAssistantId, groupId, initialName) {
        viewModel.load(scriptId, ownerAssistantId, groupId, initialName)
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { snackbarState.show(it) }
    }

    val saveAndBack: () -> Unit = {
        scope.launch {
            if (viewModel.save()) {
                onBack()
            }
        }
    }
    BackHandler(enabled = LocalNavForeground.current) { saveAndBack() }

    RegexDetailContent(
        uiState = uiState,
        onBack = saveAndBack,
        onSave = saveAndBack,
        onDiscard = onBack,
        onNameChange = viewModel::onNameChange,
        onFindRegexChange = viewModel::onFindRegexChange,
        onReplaceStringChange = viewModel::onReplaceStringChange,
        onTrimStringsTextChange = viewModel::onTrimStringsTextChange,
        onTogglePlacement = viewModel::onTogglePlacement,
        onMinDepthTextChange = viewModel::onMinDepthTextChange,
        onMaxDepthTextChange = viewModel::onMaxDepthTextChange,
    )
}

@Composable
private fun RegexDetailContent(
    uiState: RegexDetailUiState,
    onBack: () -> Unit,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onNameChange: (String) -> Unit,
    onFindRegexChange: (String) -> Unit,
    onReplaceStringChange: (String) -> Unit,
    onTrimStringsTextChange: (String) -> Unit,
    onTogglePlacement: (RegexPlacement) -> Unit,
    onMinDepthTextChange: (String) -> Unit,
    onMaxDepthTextChange: (String) -> Unit,
) {
    if (uiState.loaded && !uiState.exists && !uiState.isCreateMode) {
        RegexMissingPage(onBack = onDiscard)
        return
    }

    SettingsPage(
        title = uiState.name.ifBlank {
            stringResource(
                if (uiState.isCreateMode) R.string.regex_detail_new_title else R.string.regex_detail_title,
            )
        },
        onBack = onBack,
        topBarActions = {
            if (uiState.hasSaveError || uiState.isCreateMode) {
                MioTextButton(onClick = onDiscard, enabled = !uiState.saving) {
                    Text(stringResource(R.string.regex_discard))
                }
            }
            MioTextButton(onClick = onSave, enabled = !uiState.saving) {
                Text(stringResource(R.string.regex_save))
            }
        },
    ) {
        val generalError = uiState.errorMessage
            ?.takeIf { it != uiState.findRegexError && it != uiState.nameError }
        if (generalError != null) {
            Text(
                text = generalError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.danger,
            )
        }

        SectionLabel(stringResource(R.string.regex_section_basic))
        BasicInfoSection(
            uiState = uiState,
            onNameChange = onNameChange,
            onFindRegexChange = onFindRegexChange,
            onReplaceStringChange = onReplaceStringChange,
            onTrimStringsTextChange = onTrimStringsTextChange,
        )

        SectionLabel(stringResource(R.string.regex_section_placement))
        PlacementChipGrid(selected = uiState.placements, onToggle = onTogglePlacement)

        SectionLabel(stringResource(R.string.regex_section_depth))
        DepthSection(
            uiState = uiState,
            onMinDepthTextChange = onMinDepthTextChange,
            onMaxDepthTextChange = onMaxDepthTextChange,
        )
    }
}

@Composable
private fun RegexMissingPage(onBack: () -> Unit) {
    SettingsPage(title = stringResource(R.string.regex_detail_title), onBack = onBack) {
        Text(
            text = stringResource(R.string.regex_missing),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.textColors.secondary,
            modifier = Modifier.padding(vertical = Dimens.spacingXl),
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.styleColors.colorScheme.primary,
    )
}

@Preview(showBackground = true)
@Composable
private fun RegexDetailScreenPreview() {
    MioTheme {
        RegexDetailContent(
            uiState = RegexDetailUiState(
                loaded = true,
                exists = true,
                scriptId = "r1",
                name = "去思维链",
                findRegex = "<think>.*?</think>",
                replaceString = "",
                placements = setOf(RegexPlacement.AI_OUTPUT, RegexPlacement.REASONING),
                minDepthText = "2",
            ),
            onBack = {},
            onSave = {},
            onDiscard = {},
            onNameChange = {},
            onFindRegexChange = {},
            onReplaceStringChange = {},
            onTrimStringsTextChange = {},
            onTogglePlacement = {},
            onMinDepthTextChange = {},
            onMaxDepthTextChange = {},
        )
    }
}
