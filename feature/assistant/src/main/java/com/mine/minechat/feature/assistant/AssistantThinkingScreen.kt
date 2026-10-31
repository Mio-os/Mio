package com.mine.minechat.feature.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.forType
import com.mine.minechat.core.model.providerTypeOf
import com.mine.minechat.feature.assistant.component.ThinkingLevelsSection
import com.mine.minechat.feature.assistant.component.ThinkingPreviewSection
import com.mine.minechat.feature.assistant.component.ThinkingSectionCard
import com.mine.minechat.feature.assistant.component.ThinkingSelectSection
import com.mine.minechat.feature.assistant.component.ThinkingTemplateSection
import java.util.Locale
import org.koin.androidx.compose.koinViewModel

/** 四页签顺序（= 协议展示顺序，与提供商页类型顺序同序）。 */
private val ThinkingTabs = listOf(
    ProviderType.OpenAI, ProviderType.OpenAIResponses, ProviderType.Google, ProviderType.Claude,
)

/**
 * 思考子页（模型配置·参数设置入口）：**按 API 协议分三个页签**（OpenAI / Gemini / Claude），
 * 每页一套「请求体模板 / 档位映射 / 当前档位 / 请求体片段预览」四分区。
 *
 * 为什么按协议分页：三家「思考强度」的 wire 表示互不兼容——一份模板喂三家
 * 必有一家 400（真机实证：Gemini 收到顶层 `reasoning_effort` 被 proto-JSON 解析器硬拒）。
 * **请求时按当前模型所属协议读对应那一份**（`feature:chat` 侧会话快照优先、无会话才回退助手），
 * 本页编辑的是**新会话默认值**（助手行），不回溯已有会话。
 *
 * 每助手一份 `Assistant.thinking: Map<ProviderType, ThinkingConfig>`；所有编辑即时 upsert（无保存按钮）；
 * **等于该协议默认 = 不落键**（见 `AssistantEditViewModel.updateThinking`），故「重置模板 / 重置默认档位」
 * 是回到「跟随默认」而非把当前默认冻结进库。顶部标注「当前生效协议」（由助手绑定模型解析）。
 */
@Composable
fun AssistantThinkingScreen(
    assistantId: String,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    val models by viewModel.models.collectAsStateWithLifecycle()
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    // 当前生效协议（助手绑定模型 → 提供商 → 类型）；null = 未选模型 / 已删 ⇒ 标注为「未知」并放行编辑
    val activeType = providerTypeOf(assistant?.modelId.orEmpty(), models, providers)

    ThinkingContent(
        assistant = assistant,
        activeType = activeType,
        selectedTab = selectedTab,
        onTabSelect = { selectedTab = it },
        onBack = onBack,
        viewModel = viewModel,
    )
}

/** 思考页内容（自薄壳拆出守 60 行闸）：三页签 + 生效协议标注 + 四分区。[activeType] 只作标注，**不限制编辑**。 */
@Composable
private fun ThinkingContent(
    assistant: Assistant?,
    activeType: ProviderType?,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    viewModel: AssistantEditViewModel,
) {
    // 新增档位默认名「档位N」：格式串取资源、序号在 UI 算（ViewModel 不碰中文文案）
    val levelNameFormat = stringResource(R.string.assistant_thinking_level_default_name)

    SettingsTabsPage(
        title = stringResource(R.string.assistant_thinking),
        tabs = ThinkingTabs.map { providerTabLabel(it) },
        selectedTab = selectedTab,
        onTabSelect = onTabSelect,
        onBack = onBack,
        horizontalPadding = true,
    ) { animatedTab ->
        // 每个动画副本按自己的字号取协议与那一份配置（离场副本 = 旧协议，进场副本 = 新协议）
        val tabType = ThinkingTabs[animatedTab.coerceIn(ThinkingTabs.indices)]
        ThinkingTabBody(
            type = tabType,
            activeType = activeType,
            levelNameFormat = levelNameFormat,
            thinking = assistant?.thinking?.forType(tabType) ?: tabType.defaultThinking(),
            viewModel = viewModel,
        )
    }
}

/** 单页签主体：生效提示 + 四分区（竖排，随页签内容滚动）。 */
@Composable
private fun ColumnScope.ThinkingTabBody(
    type: ProviderType,
    activeType: ProviderType?,
    levelNameFormat: String,
    thinking: ThinkingConfig,
    viewModel: AssistantEditViewModel,
) {
    Column(
        modifier = Modifier
            .weight(1f)
            .verticalScroll(rememberScrollState())
            // 骨架规约：悬浮页签条覆盖型，滚动容器自持底距，否则末项永久压在条下够不着
            .padding(bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        ThinkingActiveHint(active = activeType == type, activeType = activeType)
        ThinkingTemplateSection(
            template = thinking.template,
            onTemplateChange = { viewModel.onThinkingTemplateChange(type, it) },
            onReset = { viewModel.onThinkingTemplateReset(type) },
        )
        ThinkingLevelsSection(
            levels = thinking.levels,
            selectedIndex = thinking.selectedIndex,
            onLabelChange = { i, v -> viewModel.onThinkingLevelLabelChange(type, i, v) },
            onValueChange = { i, v -> viewModel.onThinkingLevelValueChange(type, i, v) },
            onSelect = { viewModel.onThinkingSelect(type, it) },
            onAdd = {
                viewModel.onThinkingAddLevel(
                    type,
                    String.format(Locale.getDefault(), levelNameFormat, thinking.levels.size + 1),
                )
            },
            onDelete = { viewModel.onThinkingDeleteLevel(type, it) },
            onReset = { viewModel.onThinkingLevelsReset(type) },
        )
        ThinkingSelectSection(
            labels = thinking.levels.map { it.label },
            selectedIndex = thinking.selectedIndex,
            onSelect = { viewModel.onThinkingSelect(type, it) },
        )
        ThinkingPreviewSection(body = thinking.renderBody())
    }
}

/** 页签名 = 协议展示名（feature 间禁止互依赖，故此处本地映射，文案与提供商页一致）。 */
private fun providerTabLabel(type: ProviderType): String = when (type) {
    ProviderType.OpenAI -> "OpenAI"
    ProviderType.OpenAIResponses -> "OpenAI Responses"
    ProviderType.Google -> "Gemini"
    ProviderType.Claude -> "Claude"
}

/** 生效协议提示条：本页可编三份，只有「当前生效协议」那份进请求——不标出来用户会以为改哪页都立刻生效。 */
@Composable
private fun ThinkingActiveHint(active: Boolean, activeType: ProviderType?) {
    val text = when {
        active -> stringResource(R.string.assistant_thinking_tab_active)
        activeType == null -> stringResource(R.string.assistant_thinking_tab_no_model)
        else -> stringResource(R.string.assistant_thinking_tab_inactive, providerTabLabel(activeType))
    }
    ThinkingSectionCard {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ThinkingTabBodyPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            val thinking = ProviderType.Google.defaultThinking()
            ThinkingTemplateSection(template = thinking.template, onTemplateChange = {}, onReset = {})
            ThinkingSelectSection(labels = thinking.levels.map { it.label }, selectedIndex = 0, onSelect = {})
            ThinkingPreviewSection(body = thinking.renderBody())
        }
    }
}