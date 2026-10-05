package com.mine.minechat.feature.assistant.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.feature.assistant.R

// 入口行图标 20dp（对齐 MR AssistantPromptPage；原 AssistantPromptScreen.kt 私有 val，随分区件迁来）
private val CardEntryIconSize = 20.dp

/**
 * 角色卡「基础字段」分区（2026-09-26 ④ B批拆包自 AssistantPromptScreen 主件）：
 * 角色名称（= 助手名，同源，单行）/ 角色描述（3-6 行）/ 开场白（3-8 行）；无状态回调上抛。
 */
@Composable
internal fun PromptBasicFields(
    name: String,
    description: String,
    firstMessage: String,
    onNameChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onFirstMessageChange: (String) -> Unit,
) {
    CardField(
        title = stringResource(R.string.card_name),
        label = "name",
        value = name,
        onValueChange = onNameChange,
        singleLine = true,
    )
    CardField(
        title = stringResource(R.string.card_description),
        label = "description",
        value = description,
        onValueChange = onDescriptionChange,
        minLines = 3,
        maxLines = 6,
    )
    CardField(
        title = stringResource(R.string.card_first_message),
        label = "firstMessage",
        value = firstMessage,
        onValueChange = onFirstMessageChange,
        minLines = 3,
        maxLines = 8,
    )
}

/**
 * 「备用开场白 + 更多角色字段」气泡组（2026-09-26 ④ B批拆包自 AssistantPromptScreen 主件）：
 * 子页入口条目 + 可展开条目（CardGroup.expandableItem）；展开内容由调用方经 [advancedContent]
 * 槽位注入（PromptAdvancedFields），展开态上提主件持有（rememberSaveable 位置与拆前同层）。
 */
@Composable
internal fun PromptBubbleFieldsGroup(
    altGreetingCount: Int,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onAltGreetingsClick: () -> Unit,
    advancedContent: @Composable () -> Unit,
) {
    CardGroup {
        item(
            onClick = onAltGreetingsClick,
            leadingContent = {
                Icon(AppIcons.Settings_Feature, null, Modifier.size(CardEntryIconSize), tint = MaterialTheme.colorScheme.primary)
            },
            headlineContent = { Text(stringResource(R.string.card_alternate_greetings)) },
            supportingContent = {
                Text(stringResource(R.string.card_alternate_greetings_count, altGreetingCount))
            },
            trailingContent = { ArrowTrailing() },
        )
        expandableItem(
            expanded = expanded,
            onExpandedChange = onExpandedChange,
            leadingContent = {
                Icon(AppIcons.Settings_Feature, null, Modifier.size(CardEntryIconSize), tint = MaterialTheme.colorScheme.primary)
            },
            headlineContent = { Text(stringResource(R.string.card_more_fields)) },
            supportingContent = { Text(stringResource(R.string.card_more_fields_desc)) },
            trailingContent = {
                // 展开↑ / 收起↓：用 Chevron_Right 旋转近似（项目无专用上下箭头图标）
                Icon(
                    AppIcons.Chevron_Right, null,
                    Modifier.size(CardEntryIconSize).rotate(if (expanded) -90f else 90f),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
        ) {
            advancedContent()
        }
    }
}

/** 「更多角色字段」展开内容（就地展开不跳子页）：性格设定 / 背景故事 / 对话示例三张多行字段卡。 */
@Composable
internal fun PromptAdvancedFields(
    personality: String,
    scenario: String,
    mesExamples: String,
    onPersonalityChange: (String) -> Unit,
    onScenarioChange: (String) -> Unit,
    onMesExamplesChange: (String) -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = Dimens.spacingS, vertical = Dimens.spacingS),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        CardField(
            title = stringResource(R.string.card_personality),
            label = "personality",
            value = personality,
            onValueChange = onPersonalityChange,
            minLines = 3,
            maxLines = 6,
        )
        CardField(
            title = stringResource(R.string.card_scenario),
            label = "scenario",
            value = scenario,
            onValueChange = onScenarioChange,
            minLines = 3,
            maxLines = 6,
        )
        CardField(
            title = stringResource(R.string.card_examples),
            label = "mesExamples",
            value = mesExamples,
            onValueChange = onMesExamplesChange,
            minLines = 5,
            maxLines = 15,
            placeholder = stringResource(R.string.card_examples_placeholder),
        )
    }
}

/** 「更多设置」三入口（2026-09-26 ④ B批拆包）：扩展字段 / 系统指令 / 附加信息（各跳一子页，assistantId 由调用方绑定）。 */
@Composable
internal fun PromptMoreSettingsGroup(
    onExtensionsClick: () -> Unit,
    onSystemClick: () -> Unit,
    onMetaClick: () -> Unit,
) {
    Text(
        text = stringResource(R.string.card_more_settings),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.outline,
    )
    CardGroup {
        item(
            onClick = onExtensionsClick,
            leadingContent = {
                Icon(AppIcons.Settings_Feature, null, Modifier.size(CardEntryIconSize), tint = MaterialTheme.colorScheme.primary)
            },
            headlineContent = { Text(stringResource(R.string.card_extra_fields)) },
            supportingContent = { Text(stringResource(R.string.card_extra_fields_desc)) },
            trailingContent = { ArrowTrailing() },
        )
        item(
            onClick = onSystemClick,
            leadingContent = {
                Icon(AppIcons.Settings_Preference, null, Modifier.size(CardEntryIconSize), tint = MaterialTheme.colorScheme.primary)
            },
            headlineContent = { Text(stringResource(R.string.card_system_instructions)) },
            supportingContent = { Text(stringResource(R.string.card_system_instructions_desc)) },
            trailingContent = { ArrowTrailing() },
        )
        item(
            onClick = onMetaClick,
            leadingContent = {
                Icon(AppIcons.Settings_Assistant, null, Modifier.size(CardEntryIconSize), tint = MaterialTheme.colorScheme.primary)
            },
            headlineContent = { Text(stringResource(R.string.card_additional_info)) },
            supportingContent = { Text(stringResource(R.string.card_additional_info_desc)) },
            trailingContent = { ArrowTrailing() },
        )
    }
}

/** 入口行右侧箭头（原 AssistantPromptScreen.kt 私有件，随分区件迁来）。 */
@Composable
private fun ArrowTrailing() {
    Icon(
        imageVector = AppIcons.Chevron_Right,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(CardEntryIconSize),
    )
}
