package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.CompactTextField
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.OPENAI_THINKING_LEVELS
import com.mine.minechat.core.model.ThinkingLevel
import com.mine.minechat.feature.chat.R

// 档位行私有尺寸（集中声明，design/claude/ui-rules.md §3.7）
private val LevelRowCorner = 12.dp
private val LevelIndexWidth = 16.dp
private val LevelDeleteButtonSize = 32.dp
private val LevelDeleteIconSize = 16.dp
private val LevelSelectedBorderWidth = 1.dp

/**
 * 档位表编辑器（思考详情页第二分区）：每行「序号 + 档名框 + 值框 + 删除」，整行可点选。
 *
 * 与助手思考子页的 `ThinkingLevelsSection` **同构不同件**（feature 间禁止互依赖）：
 * 语义差一处——本件编辑的是**本会话快照**那一份档位表（助手页编辑的是新会话出厂值）。
 * 只剩 1 档时删除被静默忽略（与助手页的 shake 拒绝同语义，弹窗内不引入额外动画态）。
 */
@Composable
internal fun ThinkingLevelEditor(
    levels: List<ThinkingLevel>,
    selectedIndex: Int,
    onLabelChange: (Int, String) -> Unit,
    onValueChange: (Int, String) -> Unit,
    onSelect: (Int) -> Unit,
    onAdd: () -> Unit,
    onDelete: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        levels.forEachIndexed { index, level ->
            ThinkingLevelRow(
                index = index,
                level = level,
                selected = index == selectedIndex,
                onLabelChange = { onLabelChange(index, it) },
                onValueChange = { onValueChange(index, it) },
                onSelect = { onSelect(index) },
                onDelete = { if (levels.size > 1) onDelete(index) },
            )
        }
        OutlinedButton(
            onClick = onAdd,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(LevelRowCorner),
        ) {
            Text(stringResource(R.string.chat_config_thinking_level_add))
        }
    }
}

/** 单条档位行（选中 = primaryContainer 底 + primary 描边）。 */
@Composable
private fun ThinkingLevelRow(
    index: Int,
    level: ThinkingLevel,
    selected: Boolean,
    onLabelChange: (String) -> Unit,
    onValueChange: (String) -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
        shape = RoundedCornerShape(LevelRowCorner),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceBright
        },
        border = if (selected) {
            BorderStroke(LevelSelectedBorderWidth, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            modifier = Modifier.padding(
                start = Dimens.spacingM,
                end = Dimens.spacingXs,
                top = Dimens.spacingS,
                bottom = Dimens.spacingS,
            ),
        ) {
            Text(
                text = "${index + 1}",
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                textAlign = TextAlign.Center,
                modifier = Modifier.width(LevelIndexWidth),
            )
            CompactTextField(
                placeholder = stringResource(R.string.chat_config_thinking_level_label_hint),
                value = level.label,
                onValueChange = {
                    onSelect()
                    onLabelChange(it)
                },
                modifier = Modifier.weight(1f),
            )
            CompactTextField(
                placeholder = stringResource(R.string.chat_config_thinking_level_value_hint),
                value = level.value,
                monospace = true,
                onValueChange = {
                    onSelect()
                    onValueChange(it)
                },
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDelete, modifier = Modifier.size(LevelDeleteButtonSize)) {
                Icon(
                    imageVector = AppIcons.Close,
                    contentDescription = stringResource(R.string.chat_config_thinking_level_delete),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(LevelDeleteIconSize),
                )
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ThinkingLevelEditorPreview() {
    MineChatTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            ThinkingLevelEditor(
                levels = OPENAI_THINKING_LEVELS,
                selectedIndex = 1,
                onLabelChange = { _, _ -> },
                onValueChange = { _, _ -> },
                onSelect = {},
                onAdd = {},
                onDelete = {},
            )
        }
    }
}
