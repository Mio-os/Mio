package com.mine.mio.feature.automation.component

import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.EntityIconSpec
import com.mine.mio.core.designsystem.component.SegmentedChoiceRow
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.feature.automation.AutomationScopeSessionState
import com.mine.mio.feature.automation.AutomationScopeUiState
import com.mine.mio.feature.automation.R
import com.mine.mio.feature.automation.navigation.AutomationScopePickerMode
import com.mine.mio.feature.automation.scopeLabel

private val ScopeTypes = listOf("GLOBAL", "ASSISTANT", "SESSION")

@Composable
internal fun AutomationScopeSection(
    state: AutomationScopeUiState,
    onSetGlobal: () -> Unit,
    onPick: (AutomationScopePickerMode) -> Unit,
) {
    val mode = when (state.type) {
        "ASSISTANT" -> AutomationScopePickerMode.ASSISTANT
        "SESSION" -> AutomationScopePickerMode.SESSION
        else -> null
    }
    val target = if (mode == null) null else scopeTargetText(state)
    val onChoose = if (state.fixed || mode == null) null else { { onPick(mode) } }
    CardGroup(title = { Text(stringResource(R.string.automation_scope_label)) }) {
        if (!state.fixed) item(headlineContent = {
            SegmentedChoiceRow(
                options = ScopeTypes,
                selected = state.type,
                label = { scopeLabel(it) },
                onSelect = { type ->
                    when (type) {
                        "GLOBAL" -> onSetGlobal()
                        "ASSISTANT" -> onPick(AutomationScopePickerMode.ASSISTANT)
                        "SESSION" -> onPick(AutomationScopePickerMode.SESSION)
                    }
                },
            )
        })
        if (target != null) item(
            onClick = onChoose,
            leadingContent = state.assistant?.let { { ScopeAssistantAvatar(it) } },
            headlineContent = { Text(stringResource(scopeTargetLabel(state))) },
            supportingContent = { Text(target) },
            trailingContent = onChoose?.let { {
                Icon(AppIcons.Chevron_Right, contentDescription = null, modifier = Modifier.size(Dimens.entityIconSize))
            } },
        )
    }
}

private fun scopeTargetLabel(state: AutomationScopeUiState): Int = when {
    state.fixed -> R.string.automation_source_session
    state.type == "SESSION" -> R.string.automation_anchor_session_label
    else -> R.string.automation_anchor_assistant_label
}

@Composable
private fun scopeTargetText(state: AutomationScopeUiState): String {
    if (state.type == "ASSISTANT") {
        return state.assistant?.name ?: stringResource(R.string.automation_scope_assistant_missing)
    }
    val session = when (val record = state.sessionState) {
        AutomationScopeSessionState.Loading -> return stringResource(R.string.automation_scope_sessions_loading)
        is AutomationScopeSessionState.Loaded -> record.session ?: return stringResource(R.string.automation_session_missing)
    }
    val name = session.title.ifBlank { stringResource(R.string.automation_scope_untitled_session) }
    val assistant = state.assistant
    return if (state.fixed || assistant == null) name
        else stringResource(R.string.automation_scope_session_summary, assistant.name, name)
}

@Composable
internal fun scopeAssistantIcon(assistant: Assistant) = EntityIconSpec(
    name = assistant.name,
    image = assistant.avatar,
    style = entityAvatarStyle(Dimens.entityOptionRowAvatarSize),
)

@Composable
internal fun ScopeAssistantAvatar(assistant: Assistant) {
    val icon = scopeAssistantIcon(assistant)
    EntityIcon(name = icon.name, image = icon.image, style = icon.style)
}

@Preview(showBackground = true)
@Composable
private fun AutomationScopeSectionPreview() {
    MioTheme {
        AutomationScopeSection(
            AutomationScopeUiState(
                type = "SESSION",
                assistant = Assistant("assistant", "阿澄", "", ""),
                sessionState = AutomationScopeSessionState.Loaded(ChatSession("session", "周报整理")),
            ),
            onSetGlobal = {},
            onPick = {},
        )
    }
}
