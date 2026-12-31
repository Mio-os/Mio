package com.mine.mio.feature.regex

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.SwipeDeleteCard
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript
import com.mine.mio.feature.regex.component.RegexCreateDialogHost
import com.mine.mio.feature.regex.component.regexSummary
import org.koin.androidx.compose.koinViewModel
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
fun RegexScreen(
    ownerAssistantId: String? = null,
    groupId: String? = null,
    viewModel: RegexViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onScriptClick: (RegexScript) -> Unit = {},
) {
    val snackbarState = rememberAppSnackbarState()
    LaunchedEffect(ownerAssistantId, groupId) {
        viewModel.load(ownerAssistantId, groupId)
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { snackbarState.show(it) }
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showCreateDialog by remember { mutableStateOf(false) }

    RegexScreenContent(
        uiState = uiState,
        onBack = onBack,
        onCreateClick = { showCreateDialog = true },
        onScriptClick = onScriptClick,
        onToggleDisabled = viewModel::onToggleDisabled,
        onDelete = viewModel::onDelete,
    )

    RegexCreateDialogHost(
        visible = showCreateDialog,
        onDismiss = { showCreateDialog = false },
        onCreate = { name -> viewModel.onCreate(name) { onScriptClick(it) } },
        onImport = { root, fallbackName -> viewModel.onImport(root, fallbackName) },
    )
}

@Composable
private fun RegexScreenContent(
    uiState: RegexUiState,
    onBack: () -> Unit,
    onCreateClick: () -> Unit,
    onScriptClick: (RegexScript) -> Unit,
    onToggleDisabled: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    SettingsPage(
        title = when (uiState.level) {
            RegexLevel.ASSISTANT -> stringResource(R.string.regex_title_assistant)
            RegexLevel.GROUP -> uiState.groupName.ifBlank { stringResource(R.string.regex_title) }
            RegexLevel.GLOBAL -> stringResource(R.string.regex_title)
        },
        onBack = onBack,
        topBarActions = {
            MioIconButton(onClick = onCreateClick) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Add),
                    contentDescription = stringResource(R.string.regex_create),
                )
            }
        },
        contentScrollable = false,
    ) {
        com.mine.mio.core.designsystem.component.LoadableListContent(
            loaded = uiState.loaded,
            isEmpty = uiState.scripts.isEmpty(),
            emptyText = stringResource(
                when (uiState.level) {
                    RegexLevel.ASSISTANT -> R.string.regex_empty_assistant
                    RegexLevel.GROUP, RegexLevel.GLOBAL -> R.string.regex_empty
                },
            ),
        ) {
            RegexScriptList(
                scripts = uiState.scripts,
                onScriptClick = onScriptClick,
                onToggleDisabled = onToggleDisabled,
                onDelete = onDelete,
            )
        }
    }
}

@Composable
private fun RegexScriptList(
    scripts: List<RegexScript>,
    onScriptClick: (RegexScript) -> Unit,
    onToggleDisabled: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = LocalSettingsTabsTopInset.current + MaterialTheme.mioSpacing.s),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
    ) {
        items(scripts, key = { it.id }) { script ->
            SwipeDeleteCard(onDelete = { onDelete(script.id) }) {
                EntityCard(
                    title = script.name.ifBlank { script.findRegex },
                    subtitle = regexSummary(script),
                    onClick = { onScriptClick(script) },
                    trailing = {
                        MioSwitch(
                            checked = !script.disabled,
                            onCheckedChange = { onToggleDisabled(script.id) },
                        )
                    },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RegexScreenPreview() {
    MioTheme {
        RegexScreenContent(
            uiState = RegexUiState(
                scripts = listOf(
                    RegexScript(
                        id = "r1",
                        name = "去思维链",
                        findRegex = "<think>.*?</think>",
                        placement = listOf(RegexPlacement.AI_OUTPUT),
                    ),
                    RegexScript(
                        id = "r2",
                        name = "推理块清洗",
                        findRegex = "^> ",
                        placement = listOf(RegexPlacement.USER_INPUT, RegexPlacement.REASONING),
                        disabled = true,
                    ),
                ),
            ),
            onBack = {},
            onCreateClick = {},
            onScriptClick = {},
            onToggleDisabled = {},
            onDelete = {},
        )
    }
}
