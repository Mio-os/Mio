package com.mine.minechat.feature.regex

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.feature.regex.R
import com.mine.minechat.feature.regex.component.BasicInfoSection
import com.mine.minechat.feature.regex.component.DepthSection
import com.mine.minechat.feature.regex.component.OptionsSection
import com.mine.minechat.feature.regex.component.PlacementChipGrid
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

/**
 * 正则脚本编辑器：基本信息 / 影响范围 chips / 深度过滤 / 选项四段 + 底部保存按钮
 * （表单分段拆在 component/RegexEditorSections.kt）。
 * scriptId 空串 = 新建（ownerAssistantId 决定 GLOBAL/SCOPED）；
 * 保存按钮与返回路径同走「save 落库 → 出栈」，无脏数据丢失。
 */
@Composable
fun RegexDetailScreen(
    scriptId: String,
    ownerAssistantId: String? = null,
    viewModel: RegexDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    LaunchedEffect(scriptId, ownerAssistantId) { viewModel.load(scriptId, ownerAssistantId) }

    val saveAndBack: () -> Unit = {
        scope.launch {
            viewModel.save()
            onBack()
        }
    }
    // 栈顶门（2026-10-16 手势被吞根治）：push 子页转场期间本页仍组合中，手势会被无条件
    // enabled 的 BackHandler 抢去吞掉——以 [LocalNavForeground] 加门，非栈顶时禁用
    BackHandler(enabled = LocalNavForeground.current) { saveAndBack() }

    RegexDetailContent(
        uiState = uiState,
        onBack = saveAndBack,
        onSave = saveAndBack,
        onNameChange = viewModel::onNameChange,
        onFindRegexChange = viewModel::onFindRegexChange,
        onReplaceStringChange = viewModel::onReplaceStringChange,
        onTrimStringsTextChange = viewModel::onTrimStringsTextChange,
        onTogglePlacement = viewModel::onTogglePlacement,
        onMinDepthTextChange = viewModel::onMinDepthTextChange,
        onMaxDepthTextChange = viewModel::onMaxDepthTextChange,
        onRunOnEditChange = viewModel::onRunOnEditChange,
        onMarkdownOnlyChange = viewModel::onMarkdownOnlyChange,
        onPromptOnlyChange = viewModel::onPromptOnlyChange,
        onSubstituteRegexChange = viewModel::onSubstituteRegexChange,
    )
}

/**
 * 编辑器主体（2026-09-26 ④ A批拆包）：主件只留缺失态门卫 + SettingsPage 骨架 + 四分段挂载；
 * 缺失态整页拆 [RegexMissingPage]、底部保存钮拆 [RegexSaveButton]（14 参签名占比大，主体只容这两刀）。
 */
@Composable
private fun RegexDetailContent(
    uiState: RegexDetailUiState,
    onBack: () -> Unit,
    onSave: () -> Unit,
    onNameChange: (String) -> Unit,
    onFindRegexChange: (String) -> Unit,
    onReplaceStringChange: (String) -> Unit,
    onTrimStringsTextChange: (String) -> Unit,
    onTogglePlacement: (RegexPlacement) -> Unit,
    onMinDepthTextChange: (String) -> Unit,
    onMaxDepthTextChange: (String) -> Unit,
    onRunOnEditChange: (Boolean) -> Unit,
    onMarkdownOnlyChange: (Boolean) -> Unit,
    onPromptOnlyChange: (Boolean) -> Unit,
    onSubstituteRegexChange: (Boolean) -> Unit,
) {
    // 编辑模式但脚本已被删 → 空态提示页
    if (uiState.loaded && !uiState.exists && !uiState.isCreateMode) {
        RegexMissingPage(onBack = onBack)
        return
    }

    SettingsPage(
        title = uiState.name.ifBlank {
            stringResource(
                if (uiState.isCreateMode) R.string.regex_detail_new_title else R.string.regex_detail_title
            )
        },
        onBack = onBack,
    ) {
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

        SectionLabel(stringResource(R.string.regex_section_options))
        OptionsSection(
            uiState = uiState,
            onRunOnEditChange = onRunOnEditChange,
            onMarkdownOnlyChange = onMarkdownOnlyChange,
            onPromptOnlyChange = onPromptOnlyChange,
            onSubstituteRegexChange = onSubstituteRegexChange,
        )

        RegexSaveButton(onSave = onSave, enabled = uiState.canSave)
    }
}

/** 缺失态提示页：SettingsPage 骨架 + 灰字提示（2026-09-26 ④ A批拆包自 RegexDetailContent）。 */
@Composable
private fun RegexMissingPage(onBack: () -> Unit) {
    SettingsPage(title = stringResource(R.string.regex_detail_title), onBack = onBack) {
        Text(
            text = stringResource(R.string.regex_missing),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = Dimens.spacingXl),
        )
    }
}

/** 底部保存按钮：canSave 不满足置灰；与返回路径同走「save 落库 → 出栈」。 */
@Composable
private fun RegexSaveButton(onSave: () -> Unit, enabled: Boolean) {
    Button(
        onClick = onSave,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Dimens.spacingS),
    ) {
        Text(stringResource(R.string.regex_save))
    }
}

/** 分段小标题（基本信息 / 影响范围 / 深度过滤 / 选项）。 */
@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Preview(showBackground = true)
@Composable
private fun RegexDetailScreenPreview() {
    MineChatTheme {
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
                runOnEdit = true,
                substituteRegex = true,
            ),
            onBack = {},
            onSave = {},
            onNameChange = {},
            onFindRegexChange = {},
            onReplaceStringChange = {},
            onTrimStringsTextChange = {},
            onTogglePlacement = {},
            onMinDepthTextChange = {},
            onMaxDepthTextChange = {},
            onRunOnEditChange = {},
            onMarkdownOnlyChange = {},
            onPromptOnlyChange = {},
            onSubstituteRegexChange = {},
        )
    }
}
