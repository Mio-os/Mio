package com.mine.mio.feature.provider.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CompactTextField
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioOutlinedButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ThinkingLevel
import com.mine.mio.feature.provider.R
import kotlinx.coroutines.launch

// 档位行私有尺寸（集中声明）
private val LevelRowCorner = 12.dp
private val LevelIndexWidth = 16.dp
private val LevelDeleteButtonSize = 32.dp
private val LevelDeleteIconSize = 16.dp

// 拒绝删除的 shake 动画参数
private val ShakeOffsets = listOf(-14f, 14f, -9f, 9f, -4f, 4f, 0f)
private const val ShakeStepMillis = 45

// 档位映射分区：档位行列表 + 添加按钮；仅剩 1 档时删除被拒绝并 shake 提示。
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
    val shakeSpec = mioTween<Float>(ShakeStepMillis)
    var shakeIndex by remember { mutableIntStateOf(-1) }

    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        ThinkingSectionTitle(
            title = stringResource(R.string.model_thinking_levels_section),
            actionLabel = stringResource(R.string.model_thinking_levels_reset),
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
                                ShakeOffsets.forEach { shake.animateTo(it, shakeSpec) }
                            }
                        } else {
                            onDelete(i)
                        }
                    },
                )
            }
        }
        MioOutlinedButton(
            onClick = onAdd,
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.mioShapes.shapeFor(LevelRowCorner),
        ) {
            Text(stringResource(R.string.model_thinking_level_add))
        }
    }
}

// 单条档位行：序号 + 名称框 + 值框 + 删除钮；整行可点选。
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
    val rowShape = LocalMioStyleKit.current.shapes.shapeFor(LevelRowCorner)
    val rowStyle = LocalSurfaceEngine.current.surface(
        if (selected) SurfaceSlot.CardSelected else SurfaceSlot.Card,
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { translationX = shakeOffset }
            .surface(rowStyle, rowShape),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            modifier = Modifier
                .fillMaxWidth()
                .clip(rowShape)
                .clickable(onClick = onSelect)
                .padding(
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

@Composable
private fun LevelIndexLabel(index: Int, selected: Boolean) {
    Text(
        text = "${index + 1}",
        style = MaterialTheme.typography.labelMedium,
        color = if (selected) {
            MaterialTheme.textColors.link
        } else {
            MaterialTheme.textColors.secondary
        },
        textAlign = TextAlign.Center,
        modifier = Modifier.width(LevelIndexWidth),
    )
}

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
        placeholder = stringResource(R.string.model_thinking_level_label_hint),
        onFocus = onSelect,
        modifier = fieldModifier,
    )
    CompactTextField(
        value = level.value,
        onValueChange = onValueChange,
        placeholder = stringResource(R.string.model_thinking_level_value_hint),
        monospace = true,
        onFocus = onSelect,
        modifier = fieldModifier,
    )
}

@Composable
private fun LevelDeleteButton(onDelete: () -> Unit) {
    MioIconButton(onClick = onDelete, modifier = Modifier.size(LevelDeleteButtonSize)) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.Close),
            contentDescription = stringResource(R.string.model_thinking_level_delete),
            tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(LevelDeleteIconSize),
        )
    }
}
