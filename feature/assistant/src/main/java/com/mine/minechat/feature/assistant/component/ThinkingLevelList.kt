package com.mine.minechat.feature.assistant.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.CompactTextField
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ThinkingLevel
import com.mine.minechat.feature.assistant.R
import kotlinx.coroutines.launch

// 档位行私有尺寸（集中声明，design/claude/ui-rules.md §3.7；输入框已上提 designsystem `CompactTextField`，尺寸见 theme/Dimens.compactField*）
private val LevelRowCorner = 12.dp
private val LevelIndexWidth = 16.dp
private val LevelDeleteButtonSize = 32.dp
private val LevelDeleteIconSize = 16.dp

// 选中描边宽：本文件行选中用（持焦描边已随输入框迁 designsystem `CompactTextField` 自持）
internal val LevelSelectedBorderWidth = 1.dp

// 拒绝删除的 shake 动画参数（对齐原型：±位移衰减回零）
private val ShakeOffsets = listOf(-14f, 14f, -9f, 9f, -4f, 4f, 0f)
private const val ShakeStepMillis = 45

/**
 * ② 档位映射分区：档位行列表（选中高亮 + 点行/聚焦即选中）+ 添加按钮。
 * 仅剩 1 档时删除被拒绝并 shake 提示（对齐原型 removeItem 保护）；其余交互全部回调上抛，组件无状态。
 */
@Composable
internal fun ThinkingLevelsSection(
    levels: List<ThinkingLevel>,
    selectedIndex: Int,
    onLabelChange: (Int, String) -> Unit,
    onValueChange: (Int, String) -> Unit,
    onSelect: (Int) -> Unit,
    onAdd: () -> Unit,
    onDelete: (Int) -> Unit,
    onReset: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val shake = remember { Animatable(0f) }
    var shakeIndex by remember { mutableIntStateOf(-1) }

    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        ThinkingSectionTitle(
            title = stringResource(R.string.assistant_thinking_levels_section),
            actionLabel = stringResource(R.string.assistant_thinking_levels_reset),
            onAction = onReset,
        )
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            levels.forEachIndexed { i, level ->
                ThinkingLevelRow(
                    index = i,
                    level = level,
                    selected = i == selectedIndex,
                    shakeOffset = if (i == shakeIndex) shake.value else 0f,
                    onLabelChange = { onLabelChange(i, it) },
                    onValueChange = { onValueChange(i, it) },
                    onSelect = { onSelect(i) },
                    onDelete = {
                        if (levels.size <= 1) {
                            shakeIndex = i
                            scope.launch {
                                shake.snapTo(0f)
                                ShakeOffsets.forEach { shake.animateTo(it, tween(ShakeStepMillis)) }
                            }
                        } else {
                            onDelete(i)
                        }
                    },
                )
            }
        }
        OutlinedButton(
            onClick = onAdd,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(LevelRowCorner),
        ) {
            Text(stringResource(R.string.assistant_thinking_level_add))
        }
    }
}

/**
 * 单条档位行：序号 + 名称框 + 值框（等宽，空值显灰色斜体 null 占位）+ 删除钮；整行可点选。
 * 2026-09-26 ④ A批拆包：主件只留 Surface/Row 骨架；序号标 / 双输入框 / 删除钮各自内聚为私有子件
 * （等分 weight(1f) 属 RowScope 依赖，在骨架内一次求值后作 fieldModifier 下传）。
 */
@Composable
private fun ThinkingLevelRow(
    index: Int,
    level: ThinkingLevel,
    selected: Boolean,
    shakeOffset: Float,
    onLabelChange: (String) -> Unit,
    onValueChange: (String) -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { translationX = shakeOffset }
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
            LevelIndexLabel(index = index, selected = selected)
            LevelFields(
                level = level,
                onLabelChange = onLabelChange,
                onValueChange = onValueChange,
                onSelect = onSelect,
                fieldModifier = Modifier.weight(1f),
            )
            LevelDeleteButton(onDelete = onDelete)
        }
    }
}

/** 行序号标：选中 primary 色，居中定宽。 */
@Composable
private fun LevelIndexLabel(index: Int, selected: Boolean) {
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
}

/** 名称框 + 值框（值框等宽字体）；等分 weight 由行骨架经 [fieldModifier] 下传。 */
@Composable
private fun LevelFields(
    level: ThinkingLevel,
    onLabelChange: (String) -> Unit,
    onValueChange: (String) -> Unit,
    onSelect: () -> Unit,
    fieldModifier: Modifier,
) {
    CompactTextField(
        value = level.label,
        onValueChange = onLabelChange,
        placeholder = stringResource(R.string.assistant_thinking_level_label_hint),
        onFocus = onSelect,
        modifier = fieldModifier,
    )
    CompactTextField(
        value = level.value,
        onValueChange = onValueChange,
        placeholder = stringResource(R.string.assistant_thinking_level_value_hint),
        monospace = true,
        onFocus = onSelect,
        modifier = fieldModifier,
    )
}

/** 行尾删除钮。 */
@Composable
private fun LevelDeleteButton(onDelete: () -> Unit) {
    IconButton(onClick = onDelete, modifier = Modifier.size(LevelDeleteButtonSize)) {
        Icon(
            imageVector = AppIcons.Close,
            contentDescription = stringResource(R.string.assistant_thinking_level_delete),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(LevelDeleteIconSize),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ThinkingLevelsSectionPreview() {
    MineChatTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            ThinkingLevelsSection(
                levels = listOf(
                    ThinkingLevel("关闭", ""),
                    ThinkingLevel("低", "low"),
                    ThinkingLevel("中", "medium"),
                    ThinkingLevel("高", "high"),
                ),
                selectedIndex = 1,
                onLabelChange = { _, _ -> },
                onValueChange = { _, _ -> },
                onSelect = {},
                onAdd = {},
                onDelete = {},
                onReset = {},
            )
        }
    }
}
