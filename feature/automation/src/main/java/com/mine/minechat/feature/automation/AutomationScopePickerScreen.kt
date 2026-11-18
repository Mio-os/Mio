package com.mine.minechat.feature.automation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.domain.repository.AutomationScopeResult
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.feature.automation.component.ScopeAssistantAvatar
import com.mine.minechat.feature.automation.component.scopeAssistantIcon
import com.mine.minechat.feature.automation.navigation.AutomationScopeAssistantRoute
import com.mine.minechat.feature.automation.navigation.AutomationScopeSessionRoute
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
        if (assistants.isNullOrEmpty()) {
            val message = if (assistants == null) R.string.automation_scope_assistants_loading
                else R.string.automation_scope_no_assistants
            EmptyStateHint(stringResource(message), Modifier.fillMaxSize())
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                items(assistants, key = { it.id }) { assistant ->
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
        if (assistant != null) {
            CardGroup {
                item(leadingContent = { ScopeAssistantAvatar(assistant) }, headlineContent = { Text(assistant.name) })
            }
        }
        val message = when {
            assistantLoaded && assistant == null -> R.string.automation_scope_assistant_missing
            assistant == null || rows == null -> R.string.automation_scope_sessions_loading
            rows.isEmpty() -> R.string.automation_scope_no_sessions
            else -> null
        }
        if (message != null) {
            EmptyStateHint(stringResource(message), Modifier.weight(1f))
        } else if (assistant != null && rows != null) {
            val icon = scopeAssistantIcon(assistant)
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                items(rows, key = { it.id }) { row ->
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
            Text(stringResource(it), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.textColors.danger)
        }
        content()
    }
}

@Preview(showBackground = true)
@Composable
private fun ScopeAssistantPreview() {
    MineChatTheme {
        ScopeAssistantContent(listOf(Assistant("a1", "阿澄", "", "")), null, AutomationScopeFeedback(), {}, {})
    }
}

@Preview(showBackground = true)
@Composable
private fun ScopeSessionPreview() {
    MineChatTheme {
        ScopeSessionContent(
            Assistant("a1", "阿澄", "", ""), listOf(AutomationScopeSessionRow("s1", "周报整理", "2026-11-18 10:24")),
            true, "s1", AutomationScopeFeedback(), {}, {}, {},
        )
    }
}
