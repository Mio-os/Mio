package com.mine.minechat.feature.assistant

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.entityAvatarStyle
import com.mine.minechat.core.designsystem.component.sharedBoundsTransition
import com.mine.minechat.core.designsystem.component.sharedElementTransition
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.feature.assistant.R
import com.mine.minechat.feature.assistant.navigation.assistantAvatarSharedKey
import com.mine.minechat.feature.assistant.navigation.assistantNameSharedKey
import org.koin.androidx.compose.koinViewModel

// 助手详情中枢页私有尺寸
private val DetailAvatarSize = 96.dp

/**
 * 助手详情＝导航中枢：头（头像+名字）+「基础设定」[助手设定/模型配置/Tavern 绑定]
 * +「功能配置」[本地工具/MCP]
 * +「提示工程」[系统提示（简单路线）/ 角色卡 / 助手级世界书 / 助手级正则表达式]，无保存按钮。
 * 各入口进入对应子页即时编辑（子页各自 upsert），本页仅展示 + 跳转。
 */
@Composable
fun AssistantDetailScreen(
    assistantId: String? = null,
    viewModel: AssistantDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onModelConfigClick: (String) -> Unit = {},
    onSettingsClick: (String) -> Unit = {},
    onTavernBindingClick: (String) -> Unit = {},
    onSystemPromptClick: (String) -> Unit = {},
    onCardClick: (String) -> Unit = {},
    onWorldBookClick: (String) -> Unit = {},
    onRegexClick: (String) -> Unit = {},
    onToolsClick: (String) -> Unit = {},
    onMcpClick: (String) -> Unit = {},
    onMemoryClick: (String) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    AssistantDetailContent(
        uiState = uiState,
        onBack = onBack,
        onModelConfigClick = onModelConfigClick,
        onSettingsClick = onSettingsClick,
        onTavernBindingClick = onTavernBindingClick,
        onSystemPromptClick = onSystemPromptClick,
        onCardClick = onCardClick,
        onWorldBookClick = onWorldBookClick,
        onRegexClick = onRegexClick,
        onToolsClick = onToolsClick,
        onMcpClick = onMcpClick,
        onMemoryClick = onMemoryClick,
    )
}

/**
 * ④ A批拆包：主件只留共享元素 Modifier 解析 + SettingsPage 骨架挂载；
 * 头部与三个 CardGroup 各自内聚为私有子件（CardGroupScope DSL 在各组自身 lambda 内，无需扩展函数）。
 */
@Composable
private fun AssistantDetailContent(
    uiState: AssistantDetailUiState,
    onBack: () -> Unit,
    onModelConfigClick: (String) -> Unit,
    onSettingsClick: (String) -> Unit,
    onTavernBindingClick: (String) -> Unit,
    onSystemPromptClick: (String) -> Unit,
    onCardClick: (String) -> Unit,
    onWorldBookClick: (String) -> Unit,
    onRegexClick: (String) -> Unit,
    onToolsClick: (String) -> Unit,
    onMcpClick: (String) -> Unit,
    onMemoryClick: (String) -> Unit,
) {
    val id = uiState.id
    // 共享元素（与列表页同 key 配对飞行）；新建流 id=null 无来源页，不挂 key 走普通转场
    val avatarShared = id?.let { Modifier.sharedElementTransition(assistantAvatarSharedKey(it)) } ?: Modifier
    val nameShared = id?.let { Modifier.sharedBoundsTransition(assistantNameSharedKey(it)) } ?: Modifier
    SettingsPage(
        title = stringResource(if (id == null) R.string.assistant_create else R.string.assistant_detail_title),
        onBack = onBack,
    ) {
        DetailHeader(
            uiState = uiState,
            avatarShared = avatarShared,
            nameShared = nameShared,
        )
        BasicSettingsGroup(
            id = id,
            onSettingsClick = onSettingsClick,
            onModelConfigClick = onModelConfigClick,
            onTavernBindingClick = onTavernBindingClick,
        )
        FeatureConfigGroup(
            id = id,
            onToolsClick = onToolsClick,
            onMcpClick = onMcpClick,
            onMemoryClick = onMemoryClick,
        )
        PromptEngineeringGroup(
            id = id,
            onSystemPromptClick = onSystemPromptClick,
            onCardClick = onCardClick,
            onWorldBookClick = onWorldBookClick,
            onRegexClick = onRegexClick,
        )
    }
}

/** 详情头部：头像 + 名字（共享元素 Modifier 由主件解析后下传，飞行配对 key 不变）。 */
@Composable
private fun DetailHeader(
    uiState: AssistantDetailUiState,
    avatarShared: Modifier,
    nameShared: Modifier,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        EntityIcon(
            name = uiState.name.trim().take(1).ifBlank { "A" },
            image = uiState.avatar.takeIf { it.isNotBlank() },
            style = entityAvatarStyle(DetailAvatarSize),
            modifier = avatarShared,
        )
        if (uiState.name.isNotBlank()) {
            Text(
                text = uiState.name,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                // padding 留在共享边界之外：飞行的是文字本身，不含上边距
                modifier = Modifier
                    .padding(top = Dimens.spacingS)
                    .then(nameShared),
            )
        }
    }
}

/** 「基础设定」组：助手设定 / 模型配置 / Tavern 绑定（新建流 id=null 时全部不可点）。 */
@Composable
private fun BasicSettingsGroup(
    id: String?,
    onSettingsClick: (String) -> Unit,
    onModelConfigClick: (String) -> Unit,
    onTavernBindingClick: (String) -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.assistant_basic_settings)) }) {
        item(
            onClick = id?.let { i -> { onSettingsClick(i) } },
            leadingContent = { DetailItemIcon(AppIcons.Settings_Assistant) },
            headlineContent = { Text(stringResource(R.string.assistant_settings)) },
            supportingContent = { Text(stringResource(R.string.assistant_settings_desc)) },
        )
        item(
            onClick = id?.let { i -> { onModelConfigClick(i) } },
            leadingContent = { DetailItemIcon(AppIcons.Settings_Model) },
            headlineContent = { Text(stringResource(R.string.assistant_model_config)) },
            supportingContent = { Text(stringResource(R.string.assistant_model_config_desc)) },
        )
        item(
            onClick = id?.let { i -> { onTavernBindingClick(i) } },
            leadingContent = { DetailItemIcon(AppIcons.Assistant_TavernBinding) },
            headlineContent = { Text(stringResource(R.string.assistant_tavern_binding)) },
            supportingContent = { Text(stringResource(R.string.assistant_tavern_binding_desc)) },
        )
    }
}

/** 「功能配置」组：本地工具 / MCP / 记忆（M3-4 第三项，进该助手的记忆页）。 */
@Composable
private fun FeatureConfigGroup(
    id: String?,
    onToolsClick: (String) -> Unit,
    onMcpClick: (String) -> Unit,
    onMemoryClick: (String) -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.assistant_feature_section)) }) {
        item(
            onClick = id?.let { i -> { onToolsClick(i) } },
            leadingContent = { DetailItemIcon(AppIcons.Settings_Tools) },
            headlineContent = { Text(stringResource(R.string.assistant_local_tools)) },
            supportingContent = { Text(stringResource(R.string.assistant_local_tools_desc)) },
        )
        item(
            onClick = id?.let { i -> { onMcpClick(i) } },
            leadingContent = { DetailItemIcon(AppIcons.Settings_Mcp) },
            headlineContent = { Text(stringResource(R.string.assistant_mcp)) },
            supportingContent = { Text(stringResource(R.string.assistant_mcp_desc)) },
        )
        item(
            onClick = id?.let { i -> { onMemoryClick(i) } },
            leadingContent = { DetailItemIcon(AppIcons.Settings_Memory) },
            headlineContent = { Text(stringResource(R.string.assistant_memory)) },
            supportingContent = { Text(stringResource(R.string.assistant_memory_desc)) },
        )
    }
}

/** 提示工程组：系统提示（简单路线）/ 角色卡 / 助手级世界书 / 助手级正则（同气泡四行）。 */
@Composable
private fun PromptEngineeringGroup(
    id: String?,
    onSystemPromptClick: (String) -> Unit,
    onCardClick: (String) -> Unit,
    onWorldBookClick: (String) -> Unit,
    onRegexClick: (String) -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.assistant_prompt_section)) }) {
        item(
            onClick = id?.let { i -> { onSystemPromptClick(i) } },
            leadingContent = { DetailItemIcon(AppIcons.Assistant_SystemPrompt) },
            headlineContent = { Text(stringResource(R.string.assistant_simple_prompt)) },
            supportingContent = { Text(stringResource(R.string.assistant_simple_prompt_desc)) },
        )
        item(
            onClick = id?.let { i -> { onCardClick(i) } },
            leadingContent = { DetailItemIcon(AppIcons.Assistant_CharacterCard) },
            headlineContent = { Text(stringResource(R.string.assistant_card_entry)) },
            supportingContent = { Text(stringResource(R.string.assistant_card_desc)) },
        )
        item(
            onClick = id?.let { i -> { onWorldBookClick(i) } },
            leadingContent = { DetailItemIcon(AppIcons.Settings_WorldBook) },
            headlineContent = { Text(stringResource(R.string.assistant_worldbook)) },
            supportingContent = { Text(stringResource(R.string.assistant_worldbook_desc)) },
        )
        item(
            onClick = id?.let { i -> { onRegexClick(i) } },
            leadingContent = { DetailItemIcon(AppIcons.Settings_Regex) },
            headlineContent = { Text(stringResource(R.string.assistant_regex)) },
            supportingContent = { Text(stringResource(R.string.assistant_regex_desc)) },
        )
    }
}

/** 条目前置图标：primary 色 24dp（样式对齐设置页 settingsEntryItem 的左图标） */
@Composable
private fun DetailItemIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(Dimens.iconMedium),
        tint = MaterialTheme.colorScheme.primary,
    )
}

@Preview(showBackground = true)
@Composable
private fun AssistantDetailPreview() {
    MineChatTheme {
        AssistantDetailContent(
            uiState = AssistantDetailUiState(
                id = "a1",
                assistant = Assistant("a1", "默认助手", "", "你好", "claude-sonnet"),
            ),
            onBack = {},
            onModelConfigClick = {},
            onSettingsClick = {},
            onTavernBindingClick = {},
            onSystemPromptClick = {},
            onCardClick = {},
            onWorldBookClick = {},
            onRegexClick = {},
            onToolsClick = {},
            onMcpClick = {},
            onMemoryClick = {},
        )
    }
}