package com.mine.mio.feature.settings.component

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.settings.R

private val ColorCircleSize = 44.dp
private val ColorCircleStrokeRadius = 22.dp
private val ColorCircleSelectedRadius = 18.dp
private val ColorCircleNormalRadius = 20.dp
private val ColorCircleStrokeWidth = 3.dp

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
private fun ColorCircleButton(
    color: Color,
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val primaryColor = MaterialTheme.styleColors.colorScheme.primary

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
            color = if (isSelected) MaterialTheme.textColors.link else MaterialTheme.textColors.secondary,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SeedColorRowPreview() {
    MioTheme {
        SeedColorRow(listOf(0xFF6750A4L, 0xFF7D5260L), selectedIndex = 0, onSelect = {})
    }
}
