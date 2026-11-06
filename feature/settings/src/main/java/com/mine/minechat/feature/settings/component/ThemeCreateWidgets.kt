package com.mine.minechat.feature.settings.component

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.settings.R

// 创建页私有尺寸（集中声明）
private val SwatchSize = 32.dp
private val ColorCircleSize = 44.dp
private val ColorCircleStrokeRadius = 22.dp
private val ColorCircleSelectedRadius = 18.dp
private val ColorCircleNormalRadius = 20.dp
private val ColorCircleStrokeWidth = 3.dp

// 六槽实时预览：按草稿色板渲染，跟随明暗模式切换
@Composable
internal fun ThemePreview(scheme: ColorScheme) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.settings_theme_preview),
            style = MaterialTheme.typography.titleSmall,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(scheme.surface)
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            ColorSwatch(scheme.primary, "P")
            ColorSwatch(scheme.secondary, "S")
            ColorSwatch(scheme.tertiary, "T")
            ColorSwatch(scheme.primaryContainer, "PC")
            ColorSwatch(scheme.secondaryContainer, "SC")
            ColorSwatch(scheme.surface, "Sf")
        }
    }
}

// 种子色圈行：按种子个数渲染 1/2/3 只圈，点击切换取色器编辑对象
@Composable
internal fun SeedColorRow(
    seeds: List<Long>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        seeds.forEachIndexed { index, seed ->
            ColorCircleButton(
                color = Color(seed.toInt()),
                label = stringResource(seedLabel(index)),
                isSelected = index == selectedIndex,
                onClick = { onSelect(index) },
            )
        }
    }
}

@StringRes
private fun seedLabel(index: Int): Int = when (index) {
    0 -> R.string.settings_theme_primary_color
    1 -> R.string.settings_theme_secondary_color
    else -> R.string.settings_theme_tertiary_color
}

@Composable
private fun ColorSwatch(color: Color, label: String) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Canvas(
            modifier = Modifier
                .size(SwatchSize)
                .clip(CircleShape),
        ) {
            drawCircle(color = color)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.textColors.secondary,
        )
    }
}

@Composable
private fun ColorCircleButton(
    color: Color,
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.size(ColorCircleSize)) {
                if (isSelected) {
                    drawCircle(
                        color = primaryColor,
                        radius = ColorCircleStrokeRadius.toPx(),
                        style = Stroke(ColorCircleStrokeWidth.toPx()),
                    )
                }
                drawCircle(
                    color = color,
                    radius = if (isSelected) ColorCircleSelectedRadius.toPx() else ColorCircleNormalRadius.toPx(),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (isSelected) primaryColor else onSurfaceVariant,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ThemePreviewPreview() {
    MineChatTheme {
        ThemePreview(MaterialTheme.colorScheme)
    }
}
