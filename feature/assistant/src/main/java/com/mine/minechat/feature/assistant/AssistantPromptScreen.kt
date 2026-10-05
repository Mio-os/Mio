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

/**
 * 角色卡子页（提示工程双路线之一，对齐 MR AssistantPromptPage 排版）：
 *  - 基础区：角色名称（= 助手名，同源）/ 角色描述 / 开场白（多行）；
 *  - 同一气泡组：备用开场白（子页入口）+「更多角色字段」可展开条目
 *    （性格设定 / 背景故事 / 对话示例，就地展开不跳子页，CardGroup.expandableItem）；
 *  - 「更多设置」三入口：扩展字段 / 系统指令 / 附加信息（各一子页）。
 * 系统提示词**不在本页**——那是另一条路线（助手级简单提示设计），在助手详情中枢页单独入口。
 * 角色卡导入**不在本页**——在助手列表页右上角 + 的新建弹窗里（PNG/JSON 解析即建助手）。
 * 即时 upsert，无保存按钮。
 * 2026-09-26 ④ B批拆包：主件只留收集/加载 + 展开态 + 四个分区调用（有效 139 → ~44）；
 * 长段 UI 全迁 component/（Screen 200 行门：文件有效 254 → ~60）；CardField 按两次法则
 * （AssistantCardSubPages 三张子页 10 处消费）整件迁 component/CardField.kt。
 */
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

            // ── 备用开场白 + 更多角色字段：同一气泡组（可展开条目走 CardGroup.expandableItem，与下方「更多设置」同视觉） ──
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
