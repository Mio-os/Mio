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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EntityIconSpec
import com.mine.mio.core.designsystem.component.EntityOptionRow
import com.mine.mio.core.designsystem.component.LoadableListContent
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.model.Assistant
import com.mine.mio.feature.automation.component.scopeAssistantIcon
import com.mine.mio.feature.automation.navigation.AutomationScopeSessionRoute
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
fun AutomationScopeSessionScreen(
    route: AutomationScopeSessionRoute,
    onBack: () -> Unit,
    onSelect: suspend (String) -> AutomationScopeResult,
    viewModel: AutomationScopePickerViewModel = koinViewModel(),
) {
    val assistants by viewModel.assistants.collectAsStateWithLifecycle(initialValue = emptyList())
    val sessions by viewModel.mainSessions.collectAsStateWithLifecycle(initialValue = null)
    val untitled = stringResource(R.string.automation_scope_untitled_session)
    val rows = remember(sessions, untitled) { sessions?.let { scopeSessionRows(it, untitled) } }
    val assistantMap = remember(assistants) { assistants.associateBy { it.id } }
    val coroutine = rememberCoroutineScope()
    ScopeSessionContent(
        assistants = assistantMap,
        rows = rows,
        selectedId = route.selectedSessionId,
        feedback = viewModel.feedback,
        onBack = onBack,
        onSelect = { id -> coroutine.launch { viewModel.submit { onSelect(id) } } },
    )
}

@Composable
private fun ScopeSessionContent(
    assistants: Map<String, Assistant>,
    rows: List<AutomationScopeSessionRow>?,
    selectedId: String?,
    feedback: AutomationScopeFeedback,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
) {
    ScopePickerPage(R.string.automation_scope_pick_session, feedback, onBack) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LoadableListContent(
                loaded = rows != null,
                isEmpty = rows.isNullOrEmpty(),
                emptyText = stringResource(R.string.automation_scope_no_sessions),
            ) {
                val list = rows.orEmpty()
                val listTopInset = if (feedback.error == null) LocalSettingsTabsTopInset.current else 0.dp
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = listTopInset),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
                ) {
                    items(list, key = { it.id }) { row ->
                        val assistant = assistants[row.assistantId]
                        val icon = assistant?.let { scopeAssistantIcon(it) } ?: EntityIconSpec(
                            name = row.title.take(1).ifBlank { "M" },
                            image = "",
                            style = entityAvatarStyle(MaterialTheme.mioBaselines.avatarCompactSize),
                        )
                        val timeText = row.creationTime?.let {
                            stringResource(R.string.automation_scope_session_dates, row.activityTime, it)
                        } ?: row.activityTime
                        val subtitle = if (assistant != null) "${assistant.name} · $timeText" else timeText
                        EntityOptionRow(
                            name = row.title,
                            subtitle = subtitle,
                            icon = icon,
                            selected = row.id == selectedId,
                            onClick = { onSelect(row.id) },
                        )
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
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(enabled = feedback.saving && LocalNavForeground.current) {}
    SettingsPage(
        title = stringResource(title),
        onBack = { if (!feedback.saving) onBack() },
        contentScrollable = false,
        collapsible = false,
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
private fun ScopeSessionPreview() {
    MioTheme {
        ScopeSessionContent(
            assistants = mapOf("a1" to Assistant("a1", "阿澄", "")),
            rows = listOf(
                AutomationScopeSessionRow("s1", "周报整理", "2026-11-18 10:24", assistantId = "a1"),
                AutomationScopeSessionRow("s2", "架构讨论", "2026-11-18 09:00"),
            ),
            selectedId = "s1",
            feedback = AutomationScopeFeedback(),
            onBack = {},
            onSelect = {},
        )
    }
}
