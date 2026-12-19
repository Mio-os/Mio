package com.mine.mio.feature.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.model.Assistant
import com.mine.mio.feature.assistant.component.PromptAdvancedFields
import com.mine.mio.feature.assistant.component.PromptBasicFields
import com.mine.mio.feature.assistant.component.PromptBubbleFieldsGroup
import org.koin.androidx.compose.koinViewModel

// 角色卡子页：基础字段 + 备用开场白/更多角色字段；即时 upsert。
// fallback = 详情页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管；
// 备用开场白子页回调带整对象（其编辑页首帧兜底快照）。
// 2026-11-11 用户令：扩展字段/系统指令/附加信息三子页已随卡字段退役，「更多设置」入口组撤除。
@Composable
fun AssistantPromptScreen(
    assistantId: String,
    fallback: Assistant? = null,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onAltGreetingsClick: (Assistant) -> Unit = {},
) {
    // 首帧兜底（先于 collect）：校验 id 一致后快照组合期一次种进 VM
    remember(viewModel, assistantId, fallback) {
        fallback?.takeIf { it.id == assistantId }?.let(viewModel::seed)
        true
    }
    val snackbarState = rememberAppSnackbarState()
    LaunchedEffect(viewModel) {
        viewModel.errors.collect { message ->
            snackbarState.show(message, AppSnackbarType.Error)
        }
    }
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
                onAltGreetingsClick = { onAltGreetingsClick(a) },
            ) {
                PromptAdvancedFields(
                    personality = a.personality, scenario = a.scenario, mesExamples = a.mesExamples,
                    onPersonalityChange = viewModel::onPersonalityChange,
                    onScenarioChange = viewModel::onScenarioChange,
                    onMesExamplesChange = viewModel::onMesExamplesChange,
                )
            }
        }
    }
}
