package com.mine.minechat.feature.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.feature.assistant.component.ThinkingLevelsSection
import com.mine.minechat.feature.assistant.component.ThinkingPreviewSection
import com.mine.minechat.feature.assistant.component.ThinkingSelectSection
import com.mine.minechat.feature.assistant.component.ThinkingTemplateSection
import java.util.Locale
import org.koin.androidx.compose.koinViewModel

/**
 * 思考子页（模型配置·参数设置入口）：请求体模板 / 档位映射 / 当前档位滑条 / 请求体片段预览
 * 四分区竖排。每助手一份 [ThinkingConfig]，所有编辑即时 upsert（无保存按钮），
 * 复用 [AssistantEditViewModel] 的 onThinking* 系列方法。
 */
@Composable
fun AssistantThinkingScreen(
    assistantId: String,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    val thinking = assistant?.thinking ?: ThinkingConfig()
    // 新增档位默认名「档位N」：格式串取资源、序号由 UI 计算（ViewModel 不碰中文文案）
    val levelNameFormat = stringResource(R.string.assistant_thinking_level_default_name)

    SettingsPage(title = stringResource(R.string.assistant_thinking), onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
            ThinkingTemplateSection(
                template = thinking.template,
                onTemplateChange = viewModel::onThinkingTemplateChange,
                onReset = viewModel::onThinkingTemplateReset,
            )
            ThinkingLevelsSection(
                levels = thinking.levels,
                selectedIndex = thinking.selectedIndex,
                onLabelChange = viewModel::onThinkingLevelLabelChange,
                onValueChange = viewModel::onThinkingLevelValueChange,
                onSelect = viewModel::onThinkingSelect,
                onAdd = {
                    viewModel.onThinkingAddLevel(
                        String.format(Locale.getDefault(), levelNameFormat, thinking.levels.size + 1)
                    )
                },
                onDelete = viewModel::onThinkingDeleteLevel,
                onReset = viewModel::onThinkingLevelsReset,
            )
            ThinkingSelectSection(
                labels = thinking.levels.map { it.label },
                selectedIndex = thinking.selectedIndex,
                onSelect = viewModel::onThinkingSelect,
            )
            ThinkingPreviewSection(body = thinking.renderBody())
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AssistantThinkingScreenPreview() {
    MineChatTheme {
        val thinking = ThinkingConfig(selectedIndex = 1)
        Column(
            modifier = Modifier,
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            ThinkingTemplateSection(template = thinking.template, onTemplateChange = {}, onReset = {})
            ThinkingLevelsSection(
                levels = thinking.levels,
                selectedIndex = thinking.selectedIndex,
                onLabelChange = { _, _ -> },
                onValueChange = { _, _ -> },
                onSelect = {},
                onAdd = {},
                onDelete = {},
                onReset = {},
            )
            ThinkingSelectSection(
                labels = thinking.levels.map { it.label },
                selectedIndex = thinking.selectedIndex,
                onSelect = {},
            )
            ThinkingPreviewSection(body = thinking.renderBody())
        }
    }
}
