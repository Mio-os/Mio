package com.mine.minechat.feature.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.feature.assistant.component.PromptAdvancedFields
import com.mine.minechat.feature.assistant.component.PromptBasicFields
import com.mine.minechat.feature.assistant.component.PromptBubbleFieldsGroup
import com.mine.minechat.feature.assistant.component.PromptMoreSettingsGroup
import org.koin.androidx.compose.koinViewModel

// 角色卡子页：基础字段 + 备用开场白/更多角色字段 + 更多设置三入口；即时 upsert。
@Composable
fun AssistantPromptScreen(
    assistantId: String,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onAltGreetingsClick: (String) -> Unit = {},
    onExtensionsClick: (String) -> Unit = {},
    onSystemClick: (String) -> Unit = {},
    onMetaClick: (String) -> Unit = {},
) {
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    val a = assistant
    SettingsPage(
        title = stringResource(R.string.assistant_character_card),
        onBack = onBack,
    ) {
        if (a != null) {
            // ── 基础字段 ──
            PromptBasicFields(
                name = a.name, description = a.description, firstMessage = a.firstMessage,
                onNameChange = viewModel::onNameChange,
                onDescriptionChange = viewModel::onDescriptionChange,
                onFirstMessageChange = viewModel::onFirstMessageChange,
            )

            // ── 备用开场白 + 更多角色字段：同一气泡组 ──
            var showAdvanced by rememberSaveable { mutableStateOf(false) }
            PromptBubbleFieldsGroup(
                altGreetingCount = a.alternateGreetings.size,
                expanded = showAdvanced,
                onExpandedChange = { showAdvanced = it },
                onAltGreetingsClick = { onAltGreetingsClick(assistantId) },
            ) {
                PromptAdvancedFields(
                    personality = a.personality, scenario = a.scenario, mesExamples = a.mesExamples,
                    onPersonalityChange = viewModel::onPersonalityChange,
                    onScenarioChange = viewModel::onScenarioChange,
                    onMesExamplesChange = viewModel::onMesExamplesChange,
                )
            }

            // ── 更多设置入口 ──
            PromptMoreSettingsGroup(
                onExtensionsClick = { onExtensionsClick(assistantId) },
                onSystemClick = { onSystemClick(assistantId) },
                onMetaClick = { onMetaClick(assistantId) },
            )
        }
    }
}
