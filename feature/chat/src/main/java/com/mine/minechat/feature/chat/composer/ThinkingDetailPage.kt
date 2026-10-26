package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.component.CursorFollowTextField
import com.mine.minechat.core.designsystem.component.ThinkingLevelSlider
import com.mine.minechat.core.designsystem.component.editorFieldColors
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.ThinkingLevel
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.feature.chat.R

// 详情页私有尺寸（集中声明，design/claude/ui-rules.md §3.7）
private val ThinkingMonoFontSize = 13.sp
private val ThinkingTemplateCorner = 12.dp

/**
 * 思考详情页（配置弹窗「思考」块**长按**进入；短按仍是档位弹窗）：
 * 四分区 = 档位滑条 / 档位表 / 请求体模板 / 片段预览，全部编辑**本会话快照**那一份（按当前协议取）。
 *
 * 为什么能在这里配：会话快照 `SessionConfig.thinking` 本来就是整包（`template + levels + selectedIndex`），
 * 只是此前 UI 只暴露了选中位；本页把整包一次性交回 [onChange]（一次 `copy` 落库，不露中间态）。
 * 「重置模板 / 重置档位」回到**当前协议**默认（不是 OpenAI 那份），与助手页 `defaultThinking(type)` 同源。
 */
@Composable
internal fun ThinkingDetailPage(
    thinking: ThinkingConfig,
    type: ProviderType,
    onChange: (ThinkingConfig) -> Unit,
    onBack: () -> Unit,
) {
    val levelNameFormat = stringResource(R.string.chat_config_thinking_level_name)

    ConfigDetailPage(title = stringResource(R.string.chat_config_thinking), onBack = onBack) {
        ConfigDetailSection(title = stringResource(R.string.chat_config_thinking_section_level)) {
            Text(
                text = thinking.selectedLabel().ifEmpty { stringResource(R.string.chat_config_thinking_off) },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ThinkingLevelSlider(
                labels = thinking.levels.map { it.label },
                selectedIndex = thinking.selectedIndex,
                onSelect = { index ->
                    val clamped = index.coerceIn(0, thinking.levels.lastIndex.coerceAtLeast(0))
                    if (clamped != thinking.selectedIndex) onChange(thinking.copy(selectedIndex = clamped))
                },
            )
        }

        ConfigDetailSection(
            title = stringResource(R.string.chat_config_thinking_section_levels),
            actionLabel = stringResource(R.string.chat_config_thinking_reset_levels),
            onAction = { onChange(thinking.withLevels(type.defaultThinking().levels, selected = 0)) },
        ) {
            ThinkingLevelEditor(
                levels = thinking.levels,
                selectedIndex = thinking.selectedIndex,
                onLabelChange = { index, label ->
                    onChange(thinking.withLevel(index) { it.copy(label = label) })
                },
                onValueChange = { index, value ->
                    onChange(thinking.withLevel(index) { it.copy(value = value) })
                },
                onSelect = { index ->
                    val clamped = index.coerceIn(0, thinking.levels.lastIndex.coerceAtLeast(0))
                    if (clamped != thinking.selectedIndex) onChange(thinking.copy(selectedIndex = clamped))
                },
                onAdd = {
                    val levels = thinking.levels + ThinkingLevel(
                        levelNameFormat.format(thinking.levels.size + 1),
                        "",
                    )
                    // 新增档位即选中它（与助手页 onThinkingAddLevel 同语义）
                    onChange(thinking.withLevels(levels, selected = levels.lastIndex))
                },
                onDelete = { index ->
                    if (index in thinking.levels.indices) {
                        val levels = thinking.levels.filterIndexed { i, _ -> i != index }
                        val selected = when {
                            thinking.selectedIndex >= levels.size -> levels.lastIndex
                            index < thinking.selectedIndex -> thinking.selectedIndex - 1
                            else -> thinking.selectedIndex
                        }
                        onChange(thinking.withLevels(levels, selected = selected))
                    }
                },
            )
            Text(
                text = stringResource(R.string.chat_config_thinking_levels_hint),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        ConfigDetailSection(
            title = stringResource(R.string.chat_config_thinking_section_template),
            actionLabel = stringResource(R.string.chat_config_thinking_reset_template),
            onAction = { onChange(thinking.copy(template = type.defaultThinking().template)) },
        ) {
            CursorFollowTextField(
                value = thinking.template,
                onValueChange = { onChange(thinking.copy(template = it)) },
                minLines = 3,
                maxLines = 10,
                shape = RoundedCornerShape(ThinkingTemplateCorner),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = ThinkingMonoFontSize,
                ),
                colors = editorFieldColors(),
            )
            Text(
                text = stringResource(R.string.chat_config_thinking_template_hint),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        ConfigDetailSection(title = stringResource(R.string.chat_config_thinking_section_preview)) {
            Text(
                text = thinking.renderBody(),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = ThinkingMonoFontSize,
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.chat_config_thinking_preview_hint),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 整表替换并把选中位收进新表范围（[selected] 非 null 时采用之）。 */
private fun ThinkingConfig.withLevels(levels: List<ThinkingLevel>, selected: Int? = null): ThinkingConfig {
    if (levels.isEmpty()) return copy(levels = levels, selectedIndex = 0)
    val index = (selected ?: selectedIndex).coerceIn(0, levels.lastIndex)
    return copy(levels = levels, selectedIndex = index)
}

/** 改指定下标的档位（越界不动）。 */
private fun ThinkingConfig.withLevel(
    index: Int,
    transform: (ThinkingLevel) -> ThinkingLevel,
): ThinkingConfig =
    if (index !in levels.indices) this
    else copy(levels = levels.toMutableList().also { it[index] = transform(it[index]) })

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ThinkingDetailPagePreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            ThinkingDetailPage(
                thinking = ProviderType.OpenAI.defaultThinking(),
                type = ProviderType.OpenAI,
                onChange = {},
                onBack = {},
            )
        }
    }
}
