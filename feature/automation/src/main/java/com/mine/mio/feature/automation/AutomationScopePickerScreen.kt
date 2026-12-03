package com.mine.mio.feature.automation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityOptionRow
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.model.Assistant
import com.mine.mio.feature.automation.component.scopeAssistantIcon
import com.mine.mio.feature.automation.navigation.AutomationScopeAssistantRoute
import com.mine.mio.feature.automation.navigation.AutomationScopeSessionRoute
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

@Composable
fun AutomationScopeAssistantScreen(
    route: AutomationScopeAssistantRoute,
    onBack: () -> Unit,
    onSelect: suspend (String) -> AutomationScopeResult,
    viewModel: AutomationScopePickerViewModel = koinViewModel(),
) {
    val assistants by viewModel.assistants.collectAsStateWithLifecycle(initialValue = null)
    val sessionFlow = remember(viewModel, route) {
        route.selectedSessionId?.takeIf { route.selectedAssistantId == null }?.let(viewModel::observeSession)
    }
    val session = sessionFlow?.collectAsStateWithLifecycle(initialValue = null)?.value
    val coroutine = rememberCoroutineScope()
    ScopeAssistantContent(
        assistants, route.selectedAssistantId ?: session?.assistantId, viewModel.feedback, onBack,
        onSelect = { id -> coroutine.launch { viewModel.submit { onSelect(id) } } },
    )
}

@Composable
fun AutomationScopeSessionScreen(
    route: AutomationScopeSessionRoute,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    onSelect: suspend (String) -> AutomationScopeResult,
    viewModel: AutomationScopePickerViewModel = koinViewModel(),
) {
    val assistants by viewModel.assistants.collectAsStateWithLifecycle(initialValue = null)
    val sessionFlow = remember(viewModel, route.assistantId) { viewModel.observeSessions(route.assistantId) }
    val sessions by sessionFlow.collectAsStateWithLifecycle(initialValue = null)
    val untitled = stringResource(R.string.automation_scope_untitled_session)
    val rows = remember(sessions, untitled) { sessions?.let { scopeSessionRows(it, untitled) } }
    val coroutine = rememberCoroutineScope()
    ScopeSessionContent(
        assistant = assistants?.firstOrNull { it.id == route.assistantId },
        rows = rows,
        assistantLoaded = assistants != null,
        selectedId = route.assistantRoute.selectedSessionId,
        feedback = viewModel.feedback,
        onBack = onBack,
        onCancel = onCancel,
        onSelect = { id -> coroutine.launch { viewModel.submit { onSelect(id) } } },
    )
}

@Composable
private fun ScopeAssistantContent(
    assistants: List<Assistant>?,
    selectedId: String?,
    feedback: AutomationScopeFeedback,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
) {
    ScopePickerPage(R.string.automation_scope_pick_assistant, feedback, onBack) {
        com.mine.mio.core.designsystem.component.LoadableListContent(
            loaded = assistants != null,
            isEmpty = assistants.isNullOrEmpty(),
            emptyText = stringResource(R.string.automation_scope_no_assistants),
        ) {
            val list = assistants.orEmpty()
            val listTopInset = if (feedback.error == null) LocalSettingsTabsTopInset.current else 0.dp
            LazyColumn(
                contentPadding = PaddingValues(top = listTopInset),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                items(list, key = { it.id }) { assistant ->
                    EntityOptionRow(
                        name = assistant.name,
                        icon = scopeAssistantIcon(assistant),
                        selected = assistant.id == selectedId,
                        onClick = { onSelect(assistant.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ScopeSessionContent(
    assistant: Assistant?,
    rows: List<AutomationScopeSessionRow>?,
    assistantLoaded: Boolean,
    selectedId: String?,
    feedback: AutomationScopeFeedback,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    onSelect: (String) -> Unit,
) {
    ScopePickerPage(R.string.automation_scope_pick_session, feedback, onBack, onCancel) {
        if (assistantLoaded && assistant == null) {
            EmptyStateHint(stringResource(R.string.automation_scope_assistant_missing), Modifier.weight(1f))
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                com.mine.mio.core.designsystem.component.LoadableListContent(
                    loaded = assistant != null && rows != null,
                    isEmpty = rows.isNullOrEmpty(),
                    emptyText = stringResource(R.string.automation_scope_no_sessions),
                ) {
                    val targetAssistant = assistant ?: return@LoadableListContent
                    val list = rows.orEmpty()
                    val icon = scopeAssistantIcon(targetAssistant)
                    val listTopInset = if (feedback.error == null) LocalSettingsTabsTopInset.current else 0.dp
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = listTopInset),
                        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                    ) {
                        items(list, key = { it.id }) { row ->
                            val subtitle = row.creationTime?.let {
                                stringResource(R.string.automation_scope_session_dates, row.activityTime, it)
                            } ?: row.activityTime
                            EntityOptionRow(
                                name = row.title, subtitle = subtitle, icon = icon,
                                selected = row.id == selectedId, onClick = { onSelect(row.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScopePickerPage(
    title: Int,
    feedback: AutomationScopeFeedback,
    onBack: () -> Unit,
    onCancel: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(enabled = feedback.saving && LocalNavForeground.current) {}
    SettingsPage(
        title = stringResource(title),
        onBack = { if (!feedback.saving) onBack() },
        contentScrollable = false,
        collapsible = false,
        topBarActions = {
            if (onCancel != null) TextButton(enabled = !feedback.saving, onClick = onCancel) {
                Text(stringResource(R.string.automation_cancel))
            }
        },
    ) {
        feedback.error?.let {
            Text(
                stringResource(it),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = LocalSettingsTabsTopInset.current),
                color = MaterialTheme.textColors.danger,
            )
        }
        content()
    }
}

@Preview(showBackground = true)
@Composable
private fun ScopeAssistantPreview() {
    MioTheme {
        ScopeAssistantContent(listOf(Assistant("a1", "阿澄", "", "")), null, AutomationScopeFeedback(), {}, {})
    }
}

@Preview(showBackground = true)
@Composable
private fun ScopeSessionPreview() {
    MioTheme {
        ScopeSessionContent(
            Assistant("a1", "阿澄", "", ""), listOf(AutomationScopeSessionRow("s1", "周报整理", "2026-11-18 10:24")),
            true, "s1", AutomationScopeFeedback(), {}, {}, {},
        )
    }
}
